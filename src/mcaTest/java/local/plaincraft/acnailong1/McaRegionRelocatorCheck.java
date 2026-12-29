package local.plaincraft.acnailong1;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import java.util.zip.InflaterInputStream;

/** 只在构建临时目录内生成 MCA，独立解码核对每个槽的内容和扇区边界。 */
public final class McaRegionRelocatorCheck {
    private static final int VERSION = 3955;
    private static final int SECTOR = 4096;

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory(Path.of("."), "mca-check-");
        Path source = root.resolve("source.mca");
        Path target = root.resolve("target.mca");
        try {
            for (boolean largeRecords : new boolean[]{false, true}) {
                createRegion(source, largeRecords);
                var result = McaRegionRelocator.relocate(source, target, 0, 0, -32, 64, VERSION);
                if (result.chunks() != 1024 || result.copied()) throw new AssertionError("区块数量错误");
                verifyRegion(target, largeRecords);
                if (McaRegionRelocator.validate(target, -1, 2, VERSION).chunks() != 1024) {
                    throw new AssertionError("重定位自检失败");
                }
                Files.delete(target);
            }
            try (var file = new RandomAccessFile(source.toFile(), "rw")) {
                file.seek(2 * SECTOR);
                file.writeInt(Integer.MAX_VALUE);
                expectRejected(source, target);
                file.seek(2 * SECTOR);
                file.writeInt(10);
                file.writeByte(0x82);
                expectRejected(source, target);
            }
            checkLimits(source, target);
            checkPublication(root);
            System.out.println("PASS publication: manifest identity, failed copies, changed targets, "
                    + "unowned files, old manifest, staged counts and prepared recovery");
            System.out.println("PASS MCA: 2 x 1024 chunks, gzip/zlib/raw, buffer growth, offsets, padding, "
                    + "invalid size, external data, 255-sector retry, 16 MiB limit and partial locations");
        } finally {
            Files.deleteIfExists(McaRegionRelocator.temporaryPath(target));
            Files.deleteIfExists(target);
            Files.deleteIfExists(source);
            Files.delete(root);
        }
    }

    private static void checkPublication(Path root) throws Exception {
        Path manifest = root.resolve("manifest.json");
        String original = "{\"name\":\"原清单\"}\r\n";
        Files.writeString(manifest, original);
        String digest = SnapshotPublication.digest(manifest);
        var first = SnapshotPublication.readManifest(manifest);
        Files.writeString(manifest, "{\"name\":\"替换清单\"}");
        var second = SnapshotPublication.readManifest(manifest);
        if (!first.json().equals(original) || !first.sha256().equals(digest) || digest.equals(second.sha256())) {
            throw new AssertionError("清单与原始字节摘要不一致");
        }
        Path wal = root.resolve("test.wal");
        var world = new SnapshotPublication.World("test", 17L, 0, 0);
        var publication = SnapshotPublication.begin(wal, world, true);
        Path a = root.resolve("r.0.0.mca");
        Path b = root.resolve("r.1.0.mca");
        Path c = root.resolve("r.2.0.mca");
        if (publication.resume(List.of(a, b), first.sha256())) throw new AssertionError("新事务已提交");
        Path stagedA = publication.staged(a);
        Path stagedB = publication.staged(b);
        Path extra = publication.staged(root.resolve("r.9.9.mca"));
        Files.writeString(extra, "保留");
        Path archive = root.resolve("snapshot.zip");
        // ZIP 文件系统没有可用的源 RandomAccessFile，计数和校验只能读取普通暂存副本。
        try (var zip = FileSystems.newFileSystem(archive, Map.of("create", "true"))) {
            Path input = zip.getPath("/r.0.0.mca");
            Path invalid = zip.getPath("/r.1.0.mca");
            Path next = zip.getPath("/r.2.0.mca");
            writeSingleChunk(input, 0);
            writeSingleChunk(invalid, 0);
            writeSingleChunk(next, 64);
            var stored = new HashMap<String, String>();
            var copied = copy(input, stagedA, Files.size(input), SnapshotPublication.digest(input), stored);
            if (copied.chunks() != 1 || copied.copiedRegions() != 1 || copied.outputBytes() != Files.size(input)) {
                throw new AssertionError("直拷统计错误");
            }
            expectFailedCopy(invalid, stagedB, Files.size(invalid), "0".repeat(64));
            expectFailedCopy(invalid, stagedB, Files.size(invalid), null);
            expectFailedCopy(next, stagedB, Files.size(next) + 1, null);
            Files.writeString(McaRegionRelocator.temporaryPath(stagedB), "模拟中断");
            // 换源删除 A、B，模拟上轮已有成功输出和一个未完成的临时文件。
            publication = SnapshotPublication.begin(wal, world, false);
            if (publication.resume(List.of(c), second.sha256()) || Files.exists(stagedA)
                    || Files.exists(McaRegionRelocator.temporaryPath(stagedB))
                    || !Files.readString(extra).equals("保留")) throw new AssertionError("换源暂存清理错误");
            Files.delete(extra);
            stored.clear();
            var legacy = copy(next, publication.staged(c), -1L, null, stored);
            if (legacy.chunks() != 1 || !stored.equals(Map.of("r.2.0.mca", SnapshotPublication.digest(next)))) {
                throw new AssertionError("无摘要旧清单核验错误");
            }
            publication.prepared(second.sha256(), legacy.chunks(), stored);
            publication = SnapshotPublication.begin(wal, world, false);
            try {
                publication.resume(List.of(c), first.sha256());
                throw new AssertionError("已准备的事务接受了另一份清单");
            } catch (IOException expected) {
                if (Files.exists(c)) throw new AssertionError("已发布冲突清单");
            }
            if (!publication.resume(List.of(c), second.sha256())) throw new AssertionError("事务未恢复");
            publication.publish(List.of(c));
            SnapshotPublication.finish(wal, world, publication.transaction());
            if (Files.exists(wal) || Files.exists(stagedA.getParent()) || Files.exists(a) || Files.exists(b)
                    || Files.mismatch(c, next) != -1) throw new AssertionError("发布或收尾错误");
        }
        Files.delete(archive);
        Files.delete(c);
        Files.delete(manifest);
    }

    private static void writeSingleChunk(Path path, int x) throws IOException {
        byte[] raw = chunk(0, x, 0, false);
        int sectors = Math.ceilDiv(raw.length + 5, SECTOR);
        try (var data = new DataOutputStream(Files.newOutputStream(path))) {
            data.writeInt(2 << 8 | sectors);
            data.write(new byte[2 * SECTOR - 4]);
            data.writeInt(raw.length + 1);
            data.writeByte(3);
            data.write(raw);
            data.write(new byte[sectors * SECTOR - raw.length - 5]);
        }
    }

    private static ErdtreeSnapshotInstaller.RewriteSummary copy(Path source, Path target, long size,
                                                                 String digest, Map<String, String> saved) throws Exception {
        var entry = new ErdtreeSnapshotInstaller.RegionSource(source, size, digest);
        var item = new ErdtreeSnapshotInstaller.RegionTarget(entry, target);
        return ErdtreeSnapshotInstaller.rewriteRegions(List.of(item), 0, 0, VERSION, saved);
    }

    private static void expectFailedCopy(Path source, Path target, long size, String sha) throws Exception {
        var saved = new HashMap<String, String>();
        try {
            copy(source, target, size, sha, saved);
            throw new AssertionError("直拷接受了错误的清单或区块");
        } catch (IOException expected) {
            if (!saved.isEmpty() || Files.exists(target) || Files.exists(McaRegionRelocator.temporaryPath(target))) {
                throw new AssertionError("校验失败后遗留文件或发布摘要");
            }
        }
    }

    private static void checkLimits(Path source, Path target) throws IOException {
        // 第一槽已有 65,500 字节随机数据，追加后补零。JDK 21 快压超过 255 扇区，普通压缩可内联。
        for (int type : new int[]{1, 2}) {
            writeLargeRecord(source, type, 6 * 1024 * 1024, 969_500);
            verifyLargeRecord(source, target, 6 * 1024 * 1024);
        }
        int limit = 16 * 1024 * 1024;
        writeLargeRecord(source, 1, limit, 0);
        verifyLargeRecord(source, target, limit);
        try (var file = new RandomAccessFile(source.toFile(), "rw")) {
            // 第一槽仍有效，第二槽仅写扇区数或仅写偏移，均须拒收。
            for (int partial : new int[]{1, 2 << 8}) {
                file.seek(4);
                file.writeInt(partial);
                expectRejected(source, target);
            }
        }
        writeLargeRecord(source, 1, limit + 1, 0);
        expectRejected(source, target);
    }

    private static void writeLargeRecord(Path path, int type, int rawLength, int noiseBytes) throws IOException {
        var payload = new ByteArrayOutputStream();
        try (var data = new DataOutputStream(type == 1
                ? new GZIPOutputStream(payload) : new DeflaterOutputStream(payload))) {
            byte[] base = chunk(0, 0, 0, false);
            data.write(base, 0, base.length - 1);
            data.writeByte(7);
            data.writeUTF("extra");
            int length = rawLength - data.size() - Integer.BYTES - 1;
            data.writeInt(length);
            byte[] noise = new byte[noiseBytes];
            new Random(42).nextBytes(noise);
            data.write(noise);
            byte[] zeros = new byte[64 * 1024];
            for (int left = length - noiseBytes; left > 0; left -= zeros.length) {
                data.write(zeros, 0, Math.min(left, zeros.length));
            }
            data.writeByte(0);
        }
        int sectors = Math.ceilDiv(payload.size() + 5, SECTOR);
        if (sectors > 255) throw new AssertionError("源夹具无法内联");
        try (var file = new RandomAccessFile(path.toFile(), "rw")) {
            file.setLength(0);
            file.writeInt(2 << 8 | sectors);
            file.seek(2 * SECTOR);
            file.writeInt(payload.size() + 1);
            file.writeByte(type);
            file.write(payload.toByteArray());
            file.setLength((long) (2 + sectors) * SECTOR);
        }
    }

    private static void verifyLargeRecord(Path source, Path target, int expectedBytes) throws IOException {
        McaRegionRelocator.relocate(source, target, 0, 0, -32, 64, VERSION);
        var result = McaRegionRelocator.validate(target, -1, 2, VERSION);
        if (result.chunks() != 1 || result.rawBytes() != expectedBytes) {
            throw new AssertionError("大区块重定位后长度错误");
        }
        Files.delete(target);
    }

    private static void createRegion(Path path, boolean largeRecords) throws IOException {
        try (var file = new RandomAccessFile(path.toFile(), "rw")) {
            int sector = 2;
            // 物理顺序与槽位顺序相反，且含未分配的扇区。
            for (int slot = 1023; slot >= 0; slot--) {
                byte[] raw = chunk(slot, 0, 0, largeRecords);
                int type = slot % 3 + 1;
                var payload = new ByteArrayOutputStream();
                try (var stream = switch (type) {
                    case 1 -> new GZIPOutputStream(payload);
                    case 2 -> new DeflaterOutputStream(payload);
                    default -> payload;
                }) {
                    stream.write(raw);
                }
                int sectors = Math.ceilDiv(payload.size() + 5, SECTOR);
                file.seek(slot * 4L);
                file.writeInt(sector << 8 | sectors);
                file.seek((long) sector * SECTOR);
                file.writeInt(payload.size() + 1);
                file.writeByte(type);
                file.write(payload.toByteArray());
                sector += sectors;
                if (slot % 64 == 0) sector++;
            }
            file.setLength((long) sector * SECTOR);
        }
    }

    private static byte[] chunk(int slot, int dx, int dz, boolean largeRecords) throws IOException {
        var buffer = new ByteArrayOutputStream();
        try (var data = new DataOutputStream(buffer)) {
            data.writeByte(10);
            data.writeUTF("");
            for (String name : new String[]{"xPos", "zPos", "DataVersion"}) {
                data.writeByte(3);
                data.writeUTF(name);
                data.writeInt(switch (name) {
                    case "xPos" -> (slot & 31) + dx;
                    case "zPos" -> (slot >>> 5) + dz;
                    default -> VERSION;
                });
            }
            data.writeByte(8);
            data.writeUTF("Status");
            data.writeUTF("minecraft:full");
            int length = slot % 9 == 0 ? 7050 : 514 + slot;
            if (slot % 97 == 0) length = largeRecords ? 131500 : 65500;
            byte[] bytes = new byte[length];
            new Random(slot).nextBytes(bytes);
            // 首次 gzip 和 zlib 先后触发解压缓冲区扩容，后续随机区块触发压缩缓冲区扩容。
            if (largeRecords && slot == 1023) bytes = Arrays.copyOf(bytes, 610_000);
            if (largeRecords && slot == 1021) bytes = Arrays.copyOf(bytes, 1_180_000);
            data.writeByte(7);
            data.writeUTF("fixture");
            data.writeInt(bytes.length);
            data.write(bytes);
            data.writeByte(0);
        }
        return buffer.toByteArray();
    }

    private static void verifyRegion(Path path, boolean largeRecords) throws IOException {
        try (var file = new RandomAccessFile(path.toFile(), "r")) {
            int sector = 2;
            for (int slot = 1023; slot >= 0; slot--) {
                file.seek(slot * 4L);
                int location = file.readInt();
                if (location >>> 8 != sector) throw new AssertionError("输出扇区错位 " + slot);
                file.seek((long) sector * SECTOR);
                int length = file.readInt();
                int type = file.readUnsignedByte();
                if (type != slot % 3 + 1) throw new AssertionError("压缩类型改变 " + slot);
                byte[] payload = new byte[length - 1];
                file.readFully(payload);
                var stream = new ByteArrayInputStream(payload);
                try (var decoded = switch (type) {
                    case 1 -> new GZIPInputStream(stream);
                    case 2 -> new InflaterInputStream(stream);
                    default -> stream;
                }) {
                    if (!Arrays.equals(decoded.readAllBytes(), chunk(slot, -32, 64, largeRecords))) {
                        throw new AssertionError("重定位内容错误 " + slot);
                    }
                }
                int sectors = location & 255;
                byte[] padding = new byte[sectors * SECTOR - length - 4];
                file.readFully(padding);
                for (byte b : padding) if (b != 0) throw new AssertionError("填充区残留数据 " + slot);
                sector += sectors;
            }
            if (file.length() != (long) sector * SECTOR) throw new AssertionError("文件长度错误");
        }
    }

    private static void expectRejected(Path source, Path target) {
        try {
            McaRegionRelocator.relocate(source, target, 0, 0, -32, 64, VERSION);
            throw new AssertionError("接受了损坏的 MCA");
        } catch (IOException expected) {
            if (Files.exists(target) || Files.exists(McaRegionRelocator.temporaryPath(target))) {
                throw new AssertionError("异常后残留输出文件");
            }
        }
    }
}
