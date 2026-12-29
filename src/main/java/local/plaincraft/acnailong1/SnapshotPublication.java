package local.plaincraft.acnailong1;

import com.google.gson.Gson;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 只在独占的临时目录中改写 MCA。世界的 region 目录只接收新文件，绝不回删或覆盖。 */
final class SnapshotPublication {
    private static final Gson JSON = new Gson();
    private static final String VERSION = "snapshot_publication_v2";
    private final Path wal;
    private final Path stage;
    private final Set<Path> alreadyPublished = new HashSet<>();
    private Journal journal;

    record World(String module, long seed, int centerX, int centerZ) {}

    private record Journal(String version, World world, UUID transaction, String manifest,
                           long chunks, Map<String, String> regions, Set<String> staging) {}

    record ManifestSnapshot(String json, String sha256) {}

    /** 清单可被整份替换，解析和事务摘要必须使用同一次读取的原始字节。 */
    static ManifestSnapshot readManifest(Path path) throws IOException, NoSuchAlgorithmException {
        byte[] bytes = Files.readAllBytes(path);
        String json = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        String sha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        return new ManifestSnapshot(json, sha256);
    }

    private SnapshotPublication(Path wal, Journal journal) {
        this.wal = wal;
        this.journal = journal;
        this.stage = wal.resolveSibling(wal.getFileName() + ".stage-" + journal.transaction());
    }

    /** 旧 WAL 只有路径，没有归属和内容证明，不能据此删除任何文件。 */
    static SnapshotPublication begin(Path wal, World world, boolean newWorld) throws IOException {
        Journal journal;
        if (Files.notExists(wal, LinkOption.NOFOLLOW_LINKS)) {
            if (!newWorld) throw new IOException("当前世界没有可恢复的巨构安装记录");
            journal = new Journal(VERSION, world, UUID.randomUUID(), null, 0L, Map.of(), Set.of());
            writeAtomic(wal, JSON.toJson(journal), false);
        } else {
            journal = read(wal);
            if (!world.equals(journal.world())) throw new IOException("巨构安装记录与种子或选址不匹配");
        }
        return new SnapshotPublication(wal, journal);
    }

    private static Journal read(Path wal) throws IOException {
        if (!Files.isRegularFile(wal, LinkOption.NOFOLLOW_LINKS)) throw new IOException("无效安装记录 " + wal);
        Journal result = JSON.fromJson(Files.readString(wal), Journal.class);
        if (result == null || !VERSION.equals(result.version()) || result.transaction() == null
                || result.regions() == null || (result.manifest() == null) != result.regions().isEmpty()) {
            throw new IOException("无法核实巨构安装记录 " + wal);
        }
        return result;
    }

    /** 只有同一世界的事务已实际移交过区域文件时，才为续装保留位置。 */
    static boolean hasPublishedRegion(Path wal, World world) throws IOException, NoSuchAlgorithmException {
        if (Files.notExists(wal, LinkOption.NOFOLLOW_LINKS)) return false;
        Journal journal = read(wal);
        if (!world.equals(journal.world()) || journal.regions().isEmpty()) return false;
        SnapshotPublication publication = new SnapshotPublication(wal, journal);
        Path region = wal.resolveSibling("region");
        for (var file : journal.regions().entrySet()) {
            if (!file.getKey().matches("r\\.-?\\d+\\.-?\\d+\\.mca")) continue;
            Path target = region.resolve(file.getKey());
            if (Files.notExists(publication.staged(target), LinkOption.NOFOLLOW_LINKS)
                    && Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)
                    && digest(target).equals(file.getValue())) return true;
        }
        return false;
    }

    UUID transaction() {
        return journal.transaction();
    }

    long chunks() {
        return journal.chunks();
    }

    Path staged(Path target) {
        return stage.resolve(target.getFileName());
    }

    /**
     * 返回 true 时完整改写已完成，只需继续发布。所有目标都从当前清单重新推导，
     * 先核对完全部已有文件和待发布文件，遇到世界已改写的区块立即停止。
     */
    boolean resume(List<Path> targets, String manifest) throws IOException, NoSuchAlgorithmException {
        alreadyPublished.clear();
        boolean prepared = journal.manifest() != null;
        if (prepared && (!manifest.equals(journal.manifest()) || targets.size() != journal.regions().size())) {
            throw new IOException("发布中的巨构快照已经更换");
        }
        if (Files.notExists(stage, LinkOption.NOFOLLOW_LINKS)) Files.createDirectory(stage);
        if (!Files.isDirectory(stage, LinkOption.NOFOLLOW_LINKS)) throw new IOException("无效临时目录 " + stage);
        if (!prepared) prepareStage(targets);
        for (Path target : targets) {
            if (!Files.isDirectory(target.getParent(), LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("无效区块目录 " + target.getParent());
            }
            Path file = staged(target);
            boolean occupied = !Files.notExists(target, LinkOption.NOFOLLOW_LINKS);
            if (occupied && (!prepared || !Files.notExists(file, LinkOption.NOFOLLOW_LINKS))) {
                throw new FileAlreadyExistsException(target.toString());
            }
            if (!prepared) continue;
            String expected = journal.regions().get(target.getFileName().toString());
            Path current = occupied ? target : file;
            if (expected == null || !Files.isRegularFile(current, LinkOption.NOFOLLOW_LINKS)
                    || !expected.equals(digest(current))) {
                throw new IOException("快照区块缺失或已被世界修改，保留现场 " + current);
            }
            if (occupied) alreadyPublished.add(target);
        }
        return prepared;
    }

    /** 先记录本轮临时文件的归属。换源缩小范围时也能找回上次中断留下的区域。 */
    private void prepareStage(List<Path> targets) throws IOException {
        Set<String> names = new HashSet<>();
        for (Path target : targets) names.add(target.getFileName().toString());
        // 旧事务没有清单，沿用旧规则，只处理本轮同名的暂存文件。
        Set<String> previous = journal.staging() == null ? names : journal.staging();
        for (String name : previous) {
            if (!name.matches("r\\.-?\\d+\\.-?\\d+\\.mca")) throw new IOException("无效暂存区域名 " + name);
            Path file = stage.resolve(name);
            discardStaged(file);
            discardStaged(McaRegionRelocator.temporaryPath(file));
        }
        if (names.equals(journal.staging())) return;
        for (String name : names) {
            Path file = stage.resolve(name);
            if (!Files.notExists(file, LinkOption.NOFOLLOW_LINKS)
                    || !Files.notExists(McaRegionRelocator.temporaryPath(file), LinkOption.NOFOLLOW_LINKS)) {
                throw new FileAlreadyExistsException(file.toString());
            }
        }
        Journal pending = new Journal(VERSION, journal.world(), transaction(), null, 0L, Map.of(), names);
        writeAtomic(wal, JSON.toJson(pending), true);
        journal = pending;
    }

    private static void discardStaged(Path file) throws IOException {
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return;
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException("无效暂存文件 " + file);
        Files.delete(file);
    }

    void prepared(String manifest, long chunks, Map<String, String> regions) throws IOException {
        Journal complete = new Journal(VERSION, journal.world(), transaction(), manifest, chunks, Map.copyOf(regions), null);
        writeAtomic(wal, JSON.toJson(complete), true);
        journal = complete;
    }

    void publish(List<Path> targets) throws IOException {
        if (journal.regions().size() != targets.size()) throw new IOException("巨构区块数量不匹配");
        for (Path target : targets) {
            Path source = staged(target);
            if (!alreadyPublished.contains(target)) {
                if (!Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IOException("缺少待发布区块 " + source);
                }
                // 禁用覆盖选项，即便预检之后新生成了区块也要保留。
                Files.move(source, target);
            } else if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("缺少待发布区块 " + source);
            }
        }
    }

    /** 只清理已提交事务的空临时目录和日志。成功标记与区块文件都不参与清理。 */
    static void finish(Path wal, World world, UUID transaction) throws IOException {
        if (Files.notExists(wal, LinkOption.NOFOLLOW_LINKS)) return;
        Journal journal = read(wal);
        if (world.equals(journal.world()) && transaction.equals(journal.transaction())) {
            Files.deleteIfExists(new SnapshotPublication(wal, journal).stage);
            Files.deleteIfExists(wal);
        }
    }

    static String digest(Path path) throws IOException, NoSuchAlgorithmException {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = Files.newInputStream(path)) {
            byte[] buffer = new byte[128 * 1024];
            for (int n; (n = input.read(buffer)) != -1;) digest.update(buffer, 0, n);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    static void writeAtomic(Path target, String text, boolean update) throws IOException {
        Path temporary = Files.createTempFile(target.getParent(), target.getFileName().toString(), ".pending");
        try {
            try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                ByteBuffer bytes = StandardCharsets.UTF_8.encode(text);
                while (bytes.hasRemaining()) channel.write(bytes);
                channel.force(true);
            }
            if (update) {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } else {
                Files.move(temporary, target);
            }
        } catch (IOException failure) {
            Files.deleteIfExists(temporary);
            throw failure;
        }
    }
}
