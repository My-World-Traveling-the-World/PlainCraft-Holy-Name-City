package local.plaincraft.acnailong1;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.level.ServerLevel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.DigestInputStream;
import java.time.Instant;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

public final class VoxyLodSnapshotInstaller {
    public static final String FORMAT = "erdtree_voxy_snapshot_v1";
    public static final String DIRECTORY = "voxy_lod";
    public static final String MARKER_FILE = "plaincraft_ac_nailong_1_voxy_snapshot.json";
    private static final String GOLDEN_MARKER = "plaincraft_erdtree_voxy_snapshot.json";
    public static final String DISABLE_FLAG = "disable_voxy_snapshot_injection.flag";
    private static final String SNAPSHOT_CONFIG_DIRECTORY = "plaincraft_ac_nailong_1_snapshot";
    private static final String MANIFEST_FILE = "manifest.json";
    private static final int MAPPINGS_MAGIC = 0x45564D31;
    private static final int SECTIONS_MAGIC = 0x45565331;
    private static final int FILE_VERSION = 1;
    private static final int LOD_LEVELS = 5;
    private static final int MAX_VALUE_BYTES = 8 * 1024 * 1024;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Logger LOGGER = LoggerFactory.getLogger(
        GoldenErdtreeSanctuaryMod.MOD_ID + "/voxy_lod_snapshot"
    );

    private VoxyLodSnapshotInstaller() {
    }

    public static Path snapshotDirectory() {
        return FabricLoader.getInstance().getConfigDir()
            .resolve(SNAPSHOT_CONFIG_DIRECTORY)
            .resolve("active")
            .resolve(DIRECTORY);
    }

    public static SnapshotMetadata snapshotMetadata() {
        // 联机服也要遵守禁用标记，避免通知客户端加载仍在提取中的旧远景。
        if (injectionDisabled()) {
            return SnapshotMetadata.unavailable();
        }
        Path manifestPath = snapshotDirectory().resolve(MANIFEST_FILE);
        if (!Files.isRegularFile(manifestPath)) {
            return SnapshotMetadata.unavailable();
        }
        try {
            Manifest manifest = GSON.fromJson(Files.readString(manifestPath, StandardCharsets.UTF_8), Manifest.class);
            if (manifest == null || !FORMAT.equals(manifest.format) || manifest.file_version != FILE_VERSION
                    || manifest.mappings == null || manifest.sections == null
                    || manifest.mappings.sha256 == null || manifest.sections.sha256 == null) {
                return SnapshotMetadata.unavailable();
            }
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            verifyTerrain(manifestPath.getParent(), manifest);
            String identity = manifest.format + ':' + manifest.file_version + ':'
                + manifest.mappings.sha256.toUpperCase() + ':' + manifest.sections.sha256.toUpperCase();
            String identityHash = HexFormat.of().withUpperCase().formatHex(
                digest.digest(identity.getBytes(StandardCharsets.UTF_8))
            );
            return new SnapshotMetadata(
                true, manifest.format, identityHash, manifest.voxy, manifest.radius,
                manifest.mapping_count, manifest.section_count
            );
        } catch (Exception exception) {
            LOGGER.warn("Unable to read Sanctuary of the Holy Name Voxy snapshot metadata from {}.", manifestPath, exception);
            return SnapshotMetadata.unavailable();
        }
    }

    public static Result install(ServerLevel level, SanctuaryLayout layout, Path snapshotRoot, Path worldRoot) {
        if (injectionDisabled()) {
            System.setProperty(ErdtreeSnapshotInstaller.VOXY_IMPORT_STATE_PROPERTY, "disabled");
            LOGGER.info("圣名城已暂停 Voxy 远景直写与 MCA 批量导入，地形快照正常加载。标记 {}", disableFlagPath());
            return Result.DISABLED;
        }
        if (!FabricLoader.getInstance().isModLoaded("voxy")) {
            System.setProperty(ErdtreeSnapshotInstaller.VOXY_IMPORT_STATE_PROPERTY, "none");
            return Result.MOD_MISSING;
        }
        Path directory = snapshotRoot.resolve(DIRECTORY);
        Path manifestPath = directory.resolve(MANIFEST_FILE);
        if (!Files.isRegularFile(manifestPath)) {
            return Result.SNAPSHOT_MISSING;
        }
        Path staging = null;
        try {
            Manifest manifest = GSON.fromJson(Files.readString(manifestPath, StandardCharsets.UTF_8), Manifest.class);
            validateManifest(layout, directory, manifest);
            verifyTerrain(directory, manifest);
            ClassLoader loader = VoxyLodSnapshotInstaller.class.getClassLoader();
            validateVoxyRuntime(loader, manifest);
            String worldId = worldId(loader, level);
            Path worldIdRoot = worldRoot.resolve("voxy").resolve(worldId).toAbsolutePath().normalize();
            Path target = worldIdRoot.resolve("storage");
            Files.createDirectories(worldIdRoot);
            cleanupOldStaging(worldIdRoot);
            // 首次建库用临时目录。合装时只追加本城分区，已有映射必须与本批快照一致。
            if (Files.isDirectory(target) && isDirectoryEmpty(target)) Files.delete(target);
            boolean merge = Files.exists(target);
            final Path writeTarget;
            if (merge) {
                if (!Files.isDirectory(target) || !canAppend(worldRoot, worldId, layout, manifest)) {
                    LOGGER.warn("现有 Voxy 库与圣名城快照未确认共用映射及独立区域，转入串行 MCA 导入。");
                    return Result.TARGET_OCCUPIED;
                }
                writeTarget = target;
            } else {
                staging = worldIdRoot.resolve("storage.plaincraft-staging-" + UUID.randomUUID()).normalize();
                requireChild(worldIdRoot, staging);
                writeTarget = staging;
            }
            System.setProperty(ErdtreeSnapshotInstaller.VOXY_IMPORT_STATE_PROPERTY, "active");
            long started = System.nanoTime();
            long transformedBytes;
            try (VoxyDatabaseWriter writer = new VoxyDatabaseWriter(loader, writeTarget, merge)) {
                if (!merge) writeMappings(directory.resolve(manifest.mappings.name), manifest, writer);
                transformedBytes = writeSections(
                    directory.resolve(manifest.sections.name), manifest, layout, writer
                );
            }
            if (!merge) {
                moveDirectory(staging, target);
                staging = null;
            }
            Marker marker = new Marker(
                FORMAT, worldId, layout.centerX(), layout.centerZ(), manifest.radius,
                manifest.mapping_count, manifest.section_count, Instant.now().toString(), manifest.mappings.sha256
            );
            Files.writeString(worldRoot.resolve(MARKER_FILE), GSON.toJson(marker), StandardCharsets.UTF_8);
            System.setProperty(ErdtreeSnapshotInstaller.VOXY_IMPORT_STATE_PROPERTY, "completed");
            double seconds = (System.nanoTime() - started) / 1_000_000_000.0;
            LOGGER.info(
                "Sanctuary of the Holy Name center-relative Voxy LOD snapshot installed: sourceCenter=({}, {}), targetCenter=({}, {}), mappings={}, sections={}, transformedMiB={}, seconds={}.",
                manifest.source_center_x, manifest.source_center_z, layout.centerX(), layout.centerZ(),
                manifest.mapping_count, manifest.section_count,
                String.format("%.1f", transformedBytes / 1048576.0), String.format("%.2f", seconds)
            );
            return Result.INSTALLED;
        } catch (Throwable throwable) {
            System.setProperty(ErdtreeSnapshotInstaller.VOXY_IMPORT_STATE_PROPERTY, "failed");
            LOGGER.error("Sanctuary of the Holy Name Voxy LOD snapshot injection failed; MCA importer fallback will be used.", throwable);
            if (staging != null) {
                try {
                    deleteTree(staging);
                } catch (IOException cleanupException) {
                    LOGGER.warn("Unable to remove incomplete Voxy LOD staging database {}", staging, cleanupException);
                }
            }
            return Result.FAILED;
        }
    }

    private static boolean canAppend(Path worldRoot, String worldId, SanctuaryLayout layout, Manifest manifest)
            throws IOException {
        Path marker = worldRoot.resolve(GOLDEN_MARKER);
        if (!Files.isRegularFile(marker)) return false;
        Marker tree = GSON.fromJson(Files.readString(marker, StandardCharsets.UTF_8), Marker.class);
        if (tree == null || !FORMAT.equals(tree.format) || !worldId.equals(tree.worldId)
                || tree.radius <= 0 || tree.mappings != manifest.mapping_count
                || !manifest.mappings.sha256.equalsIgnoreCase(tree.mappingSha256)) return false;
        // 最高层的分区每边 512 格。两中心已对齐，半径向外取整后任一轴分离即可。
        int size = 32 << (LOD_LEVELS - 1);
        long extent = (Math.ceilDiv((long) tree.radius, size) + Math.ceilDiv(manifest.radius, size)) * size;
        return Math.abs((long) layout.centerX() - tree.centerX) >= extent
                || Math.abs((long) layout.centerZ() - tree.centerZ) >= extent;
    }

    // 旧快照两边都没有地形标识。新版由提取器复制 MCA 清单中的标识，防止复用另一轮的远景。
    private static void verifyTerrain(Path directory, Manifest lod) throws IOException {
        Path path = directory.getParent().resolve(MANIFEST_FILE);
        var terrain = Files.isRegularFile(path)
            ? com.google.gson.JsonParser.parseString(Files.readString(path)).getAsJsonObject()
            : new com.google.gson.JsonObject();
        String expected = terrain.has("terrain_id") ? terrain.get("terrain_id").getAsString() : null;
        if (!java.util.Objects.equals(expected, lod.terrain_id)) {
            throw new IOException("Voxy 远景与当前地形版本不一致，改用 MCA 导入");
        }
    }

    private static void validateManifest(SanctuaryLayout layout, Path directory, Manifest manifest) throws Exception {
        if (manifest == null || !FORMAT.equals(manifest.format) || manifest.file_version != FILE_VERSION) {
            throw new IOException("Unsupported Sanctuary of the Holy Name Voxy LOD snapshot format");
        }
        if (!"1.21.1".equals(manifest.minecraft) || manifest.storage_version != 0) {
            throw new IOException("Sanctuary of the Holy Name Voxy LOD snapshot runtime version mismatch");
        }
        if (manifest.radius != SanctuaryLayout.TRANSITION_OUTER_RADIUS || manifest.template_center_x != 0 || manifest.template_center_z != 0) {
            throw new IOException("Sanctuary of the Holy Name Voxy LOD snapshot geometry mismatch");
        }
        if (!aligned(manifest.source_center_x) || !aligned(manifest.source_center_z)
                || !aligned(layout.centerX()) || !aligned(layout.centerZ())) {
            throw new IOException("Sanctuary of the Holy Name Voxy LOD center is not aligned to all LOD levels");
        }
        if (manifest.mapping_count <= 0 || manifest.section_count <= 0
                || manifest.level_sections == null || manifest.level_sections.size() != LOD_LEVELS) {
            throw new IOException("Sanctuary of the Holy Name Voxy LOD snapshot counts are invalid");
        }
        long levelTotal = 0L;
        for (Long count : manifest.level_sections) {
            if (count == null || count < 0L) {
                throw new IOException("Sanctuary of the Holy Name Voxy LOD level count is invalid");
            }
            levelTotal += count;
        }
        if (levelTotal != manifest.section_count) {
            throw new IOException("Sanctuary of the Holy Name Voxy LOD level counts do not match the section total");
        }
        validateFile(directory, manifest.mappings);
        validateFile(directory, manifest.sections);
    }

    private static void validateVoxyRuntime(ClassLoader loader, Manifest manifest) throws Exception {
        String actualVersion = FabricLoader.getInstance().getModContainer("voxy").orElseThrow()
            .getMetadata().getVersion().getFriendlyString();
        if (!actualVersion.equals(manifest.voxy)) {
            throw new IOException("Voxy version mismatch: snapshot=" + manifest.voxy + ", runtime=" + actualVersion);
        }
        Class<?> saveLoadSystem = Class.forName("me.cortex.voxy.common.world.SaveLoadSystem3", false, loader);
        int storageVersion = saveLoadSystem.getField("STORAGE_VERSION").getInt(null);
        if (storageVersion != manifest.storage_version) {
            throw new IOException(
                "Voxy storage version mismatch: snapshot=" + manifest.storage_version + ", runtime=" + storageVersion
            );
        }
    }

    private static String worldId(ClassLoader loader, ServerLevel level) throws Exception {
        Class<?> identifierClass = Class.forName("me.cortex.voxy.commonImpl.WorldIdentifier", false, loader);
        Object identifier = method(identifierClass, "of", 1).invoke(null, level);
        if (identifier == null) {
            throw new IllegalStateException("Voxy world identifier is unavailable for the Overworld");
        }
        return (String) method(identifierClass, "getWorldId", 0).invoke(identifier);
    }

    private static void writeMappings(Path path, Manifest manifest, VoxyDatabaseWriter writer) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (DataInputStream input = new DataInputStream(new BufferedInputStream(
                new DigestInputStream(Files.newInputStream(path), digest), 8 * 1024 * 1024))) {
            if (input.readInt() != MAPPINGS_MAGIC || input.readInt() != FILE_VERSION) {
                throw new IOException("Invalid Sanctuary of the Holy Name Voxy mapping file header");
            }
            int count = input.readInt();
            if (count != manifest.mapping_count) {
                throw new IOException("Sanctuary of the Holy Name Voxy mapping count mismatch");
            }
            for (int index = 0; index < count; index++) {
                int id = input.readInt();
                byte[] value = readValue(input, "mapping");
                writer.putMapping(id, value);
            }
            if (input.read() != -1) {
                throw new IOException("Unexpected trailing data in Sanctuary of the Holy Name Voxy mapping file");
            }
        }
        verifyDigest(path, manifest.mappings, digest.digest());
    }

    private static long writeSections(Path path, Manifest manifest, SanctuaryLayout layout,
                                      VoxyDatabaseWriter writer) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        long[] levelCounts = new long[LOD_LEVELS];
        long transformedBytes = 0L;
        try (DataInputStream input = new DataInputStream(new BufferedInputStream(
                new DigestInputStream(Files.newInputStream(path), digest), 16 * 1024 * 1024))) {
            if (input.readInt() != SECTIONS_MAGIC || input.readInt() != FILE_VERSION) {
                throw new IOException("Invalid Sanctuary of the Holy Name Voxy section file header");
            }
            long count = input.readLong();
            if (count != manifest.section_count) {
                throw new IOException("Sanctuary of the Holy Name Voxy section count mismatch");
            }
            SnapshotProgress.count("写入远景小节", 0, count);
            for (long index = 0; index < count; index++) {
                int level = input.readUnsignedByte();
                int relativeX = input.readInt();
                int y = input.readByte();
                int relativeZ = input.readInt();
                byte[] compressed = readValue(input, "section");
                if (level < 0 || level >= LOD_LEVELS) {
                    throw new IOException("Invalid Sanctuary of the Holy Name Voxy LOD level " + level);
                }
                int sectionSize = 32 << level;
                int extent = Math.ceilDiv(manifest.radius, sectionSize);
                if (relativeX < -extent || relativeX >= extent || relativeZ < -extent || relativeZ >= extent) {
                    throw new IOException("圣名城远景分区越过模板范围，取消本次写入");
                }
                int sourceX = Math.floorDiv(manifest.source_center_x, sectionSize) + relativeX;
                int sourceZ = Math.floorDiv(manifest.source_center_z, sectionSize) + relativeZ;
                int targetX = Math.floorDiv(layout.centerX(), sectionSize) + relativeX;
                int targetZ = Math.floorDiv(layout.centerZ(), sectionSize) + relativeZ;
                long sourceKey = sectionKey(level, sourceX, y, sourceZ);
                long targetKey = sectionKey(level, targetX, y, targetZ);
                byte[] relocated = writer.relocateSection(compressed, sourceKey, targetKey);
                writer.putSection(targetKey, relocated);
                levelCounts[level]++;
                transformedBytes += relocated.length;
                if ((index + 1) % 1024 == 0 || index + 1 == count) {
                    SnapshotProgress.count("写入远景小节", index + 1, count);
                }
                if ((index + 1) % 25000L == 0L || index + 1 == count) {
                    LOGGER.info("Sanctuary of the Holy Name Voxy LOD injection: {}/{} sections.", index + 1, count);
                }
            }
            SnapshotProgress.stage("校验并提交远景");
            if (input.read() != -1) {
                throw new IOException("Unexpected trailing data in Sanctuary of the Holy Name Voxy section file");
            }
        }
        verifyDigest(path, manifest.sections, digest.digest());
        for (int level = 0; level < LOD_LEVELS; level++) {
            if (levelCounts[level] != manifest.level_sections.get(level)) {
                throw new IOException("Sanctuary of the Holy Name Voxy LOD level " + level + " count mismatch");
            }
        }
        // 共用黄金树的数据库时，校验通过后再一次提交本城分区。失败关闭只丢弃未提交批次。
        writer.flushBatch();
        return transformedBytes;
    }

    private static byte[] readValue(DataInputStream input, String kind) throws IOException {
        int length = input.readInt();
        if (length <= 0 || length > MAX_VALUE_BYTES) {
            throw new IOException("Invalid Sanctuary of the Holy Name Voxy " + kind + " value length " + length);
        }
        byte[] value = input.readNBytes(length);
        if (value.length != length) {
            throw new IOException("Truncated Sanctuary of the Holy Name Voxy " + kind + " value");
        }
        return value;
    }

    private static long sectionKey(int level, int x, int y, int z) throws IOException {
        if (level < 0 || level > 15 || y < -128 || y > 127
                || x < -8388608 || x > 8388607 || z < -8388608 || z > 8388607) {
            throw new IOException("Sanctuary of the Holy Name Voxy section coordinate is out of range");
        }
        return (long) level << 60
            | (long) (y & 0xFF) << 52
            | (long) (z & 0xFFFFFF) << 28
            | (long) (x & 0xFFFFFF) << 4;
    }

    private static boolean aligned(int coordinate) {
        return coordinate % (32 << (LOD_LEVELS - 1)) == 0;
    }

    public static boolean injectionDisabled() {
        return Files.isRegularFile(disableFlagPath());
    }

    public static Path disableFlagPath() {
        return FabricLoader.getInstance().getConfigDir()
            .resolve(SNAPSHOT_CONFIG_DIRECTORY)
            .resolve(DISABLE_FLAG);
    }

    private static void validateFile(Path directory, FileEntry entry) throws IOException {
        if (entry == null || entry.name == null || entry.name.isBlank() || entry.bytes <= 0L
                || entry.sha256 == null || entry.sha256.length() != 64) {
            throw new IOException("Sanctuary of the Holy Name Voxy LOD file metadata is invalid");
        }
        Path path = directory.resolve(entry.name).normalize();
        if (!path.getParent().equals(directory.normalize()) || !Files.isRegularFile(path)) {
            throw new IOException("Sanctuary of the Holy Name Voxy LOD file is missing: " + entry.name);
        }
        if (Files.size(path) != entry.bytes) {
            throw new IOException("Sanctuary of the Holy Name Voxy LOD file size mismatch: " + entry.name);
        }
    }

    private static void verifyDigest(Path path, FileEntry entry, byte[] digest) throws IOException {
        String actual = HexFormat.of().withUpperCase().formatHex(digest);
        if (!actual.equalsIgnoreCase(entry.sha256)) {
            throw new IOException("Sanctuary of the Holy Name Voxy LOD SHA-256 mismatch: " + path);
        }
    }

    private static boolean isDirectoryEmpty(Path directory) throws IOException {
        try (var stream = Files.list(directory)) {
            return stream.findAny().isEmpty();
        }
    }

    private static void cleanupOldStaging(Path worldIdRoot) throws IOException {
        try (var stream = Files.list(worldIdRoot)) {
            for (Path path : stream.filter(Files::isDirectory)
                    .filter(candidate -> candidate.getFileName().toString().startsWith("storage.plaincraft-staging-"))
                    .toList()) {
                requireChild(worldIdRoot, path);
                deleteTree(path);
            }
        }
    }

    private static void moveDirectory(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException exception) {
            Files.move(source, target);
        }
    }

    /**
     * 把已有 Voxy 数据库整棵复制到 staging，供「合并」写入使用。
     *
     * <p>复制而非原地写入是安全前提：staging 是副本，追加过程中任何异常都不会破坏原库；
     * 只有全部写入成功后才用 {@link #moveDirectory} 原子替换回 storage。</p>
     */
    private static void copyTree(Path source, Path destination) throws IOException {
        Files.createDirectories(destination);
        try (var walk = Files.walk(source)) {
            for (Path path : walk.toList()) {
                Path relative = source.relativize(path);
                Path copy = destination.resolve(relative.toString());
                if (Files.isDirectory(path)) {
                    Files.createDirectories(copy);
                } else {
                    Path parent = copy.getParent();
                    if (parent != null) {
                        Files.createDirectories(parent);
                    }
                    Files.copy(path, copy, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    private static void requireChild(Path parent, Path child) throws IOException {
        Path normalizedParent = parent.toAbsolutePath().normalize();
        Path normalizedChild = child.toAbsolutePath().normalize();
        if (!normalizedChild.getParent().equals(normalizedParent)) {
            throw new IOException("Unsafe Voxy LOD staging path " + normalizedChild);
        }
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (var stream = Files.walk(root)) {
            for (Path path : stream.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    private static Method method(Class<?> owner, String name, int parameterCount) throws NoSuchMethodException {
        Class<?> current = owner;
        while (current != null) {
            for (Method method : current.getDeclaredMethods()) {
                if (method.getName().equals(name) && method.getParameterCount() == parameterCount) {
                    method.setAccessible(true);
                    return method;
                }
            }
            current = current.getSuperclass();
        }
        throw new NoSuchMethodException(owner.getName() + "." + name);
    }

    private static Field field(Class<?> owner, String name) throws NoSuchFieldException {
        Class<?> current = owner;
        while (current != null) {
            try {
                Field field = current.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException ignored) {
                current = current.getSuperclass();
            }
        }
        throw new NoSuchFieldException(owner.getName() + "." + name);
    }

    public enum Result {
        INSTALLED,
        DISABLED,
        MOD_MISSING,
        SNAPSHOT_MISSING,
        TARGET_OCCUPIED,
        FAILED;

        public boolean installed() {
            return this == INSTALLED;
        }

        public boolean fallbackImporterRecommended() {
            // 主动暂停时，缺少预制远景也不能改从 MCA 启动一次性导入。
            return this == SNAPSHOT_MISSING || this == TARGET_OCCUPIED || this == FAILED;
        }
    }

    private static final class VoxyDatabaseWriter implements AutoCloseable {
        private static final int BATCH_RECORDS = 2048;
        private static final long BATCH_BYTES = 32L * 1024L * 1024L;
        private final boolean appendToSharedDatabase;
        private final Object backend;
        private final Object database;
        private final Object worldSections;
        private final Object idMappings;
        private final Object writeBatch;
        private final Object writeOptions;
        private final Object compressor;
        private final Constructor<?> memoryBufferConstructor;
        private final Method batchPut;
        private final Method batchClear;
        private final Method databaseWrite;
        private final Method backendClose;
        private final Method compressorCompress;
        private final Method compressorDecompress;
        private final Method compressorClose;
        private final Method bufferAsByteBuffer;
        private final Method bufferFree;
        private final Method bufferReference;
        private final Field bufferAddress;
        private final Field bufferSize;
        private Object compressedInputStorage;
        private Object stableStorage;
        private int queuedRecords;
        private long queuedBytes;

        private VoxyDatabaseWriter(ClassLoader loader, Path path, boolean merge) throws Exception {
            appendToSharedDatabase = merge;
            Class<?> backendClass = Class.forName(
                "me.cortex.voxy.common.config.storage.rocksdb.RocksDBStorageBackend", true, loader
            );
            this.backend = backendClass.getConstructor(String.class).newInstance(path.toString());
            this.database = field(backendClass, "db").get(backend);
            this.worldSections = field(backendClass, "worldSections").get(backend);
            this.idMappings = field(backendClass, "idMappings").get(backend);
            Class<?> writeBatchClass = Class.forName("org.rocksdb.WriteBatch", true, loader);
            Class<?> writeOptionsClass = Class.forName("org.rocksdb.WriteOptions", true, loader);
            this.writeBatch = writeBatchClass.getConstructor().newInstance();
            this.writeOptions = writeOptionsClass.getConstructor().newInstance();
            this.batchPut = findBatchPut(writeBatchClass, worldSections);
            this.batchClear = method(writeBatchClass, "clear", 0);
            this.databaseWrite = findDatabaseWrite(database.getClass(), writeOptions, writeBatch);
            this.backendClose = method(backendClass, "close", 0);
            Class<?> compressorClass = Class.forName(
                "me.cortex.voxy.common.config.compressors.ZSTDCompressor", true, loader
            );
            this.compressor = compressorClass.getConstructor(int.class).newInstance(1);
            this.compressorCompress = method(compressorClass, "compress", 1);
            this.compressorDecompress = method(compressorClass, "decompress", 1);
            this.compressorClose = method(compressorClass, "close", 0);
            Class<?> memoryBufferClass = Class.forName("me.cortex.voxy.common.util.MemoryBuffer", true, loader);
            this.memoryBufferConstructor = memoryBufferClass.getConstructor(long.class);
            this.bufferAsByteBuffer = method(memoryBufferClass, "asByteBuffer", 0);
            this.bufferFree = method(memoryBufferClass, "free", 0);
            this.bufferReference = memoryBufferClass.getMethod(
                "createUntrackedUnfreeableRawFrom", long.class, long.class
            );
            this.bufferAddress = memoryBufferClass.getField("address");
            this.bufferSize = memoryBufferClass.getField("size");
        }

        private void putMapping(int id, byte[] value) throws Exception {
            queue(idBytes(id), value, idMappings);
        }

        private void putSection(long key, byte[] value) throws Exception {
            queue(longBytes(key), value, worldSections);
        }

        private void queue(byte[] key, byte[] value, Object columnFamily) throws Exception {
            batchPut.invoke(writeBatch, columnFamily, key, value);
            queuedRecords++;
            queuedBytes += key.length + value.length;
            if (!appendToSharedDatabase && (queuedRecords >= BATCH_RECORDS || queuedBytes >= BATCH_BYTES)) {
                flushBatch();
            }
        }

        private byte[] relocateSection(byte[] compressed, long sourceKey, long targetKey) throws Exception {
            compressedInputStorage = ensureStorage(compressedInputStorage, compressed.length);
            ByteBuffer inputBuffer = ((ByteBuffer) bufferAsByteBuffer.invoke(compressedInputStorage))
                .order(ByteOrder.nativeOrder());
            inputBuffer.clear();
            inputBuffer.put(compressed);
            Object inputReference = reference(compressedInputStorage, compressed.length);
            Object decompressed = compressorDecompress.invoke(compressor, inputReference);
            long decompressedSize = bufferSize.getLong(decompressed);
            if (decompressedSize < Long.BYTES || decompressedSize > MAX_VALUE_BYTES) {
                throw new IOException("Voxy section payload has invalid decompressed size " + decompressedSize);
            }
            stableStorage = ensureStorage(stableStorage, decompressedSize);
            ByteBuffer decompressedBuffer = ((ByteBuffer) bufferAsByteBuffer.invoke(decompressed))
                .order(ByteOrder.nativeOrder());
            ByteBuffer stableBuffer = ((ByteBuffer) bufferAsByteBuffer.invoke(stableStorage))
                .order(ByteOrder.nativeOrder());
            decompressedBuffer.position(0).limit((int) decompressedSize);
            stableBuffer.clear();
            stableBuffer.put(decompressedBuffer);
            long embeddedKey = stableBuffer.getLong(0);
            if (embeddedKey != sourceKey) {
                throw new IOException(
                    "Voxy embedded section key mismatch: expected=" + sourceKey + ", actual=" + embeddedKey
                );
            }
            stableBuffer.putLong(0, targetKey);
            Object relocated = compressorCompress.invoke(compressor, reference(stableStorage, decompressedSize));
            long relocatedSize = bufferSize.getLong(relocated);
            if (relocatedSize <= 0L || relocatedSize > MAX_VALUE_BYTES) {
                throw new IOException("Relocated Voxy section payload has invalid size " + relocatedSize);
            }
            byte[] output = new byte[(int) relocatedSize];
            ByteBuffer outputBuffer = ((ByteBuffer) bufferAsByteBuffer.invoke(relocated)).order(ByteOrder.nativeOrder());
            outputBuffer.position(0).limit((int) relocatedSize);
            outputBuffer.get(output);
            return output;
        }

        private Object ensureStorage(Object storage, long requiredSize) throws Exception {
            if (storage != null && bufferSize.getLong(storage) >= requiredSize) {
                return storage;
            }
            freeQuietly(storage);
            return memoryBufferConstructor.newInstance(requiredSize + 1024L);
        }

        private Object reference(Object storage, long size) throws Exception {
            return bufferReference.invoke(null, bufferAddress.getLong(storage), size);
        }

        private void flushBatch() throws Exception {
            if (queuedRecords == 0) {
                return;
            }
            databaseWrite.invoke(database, writeOptions, writeBatch);
            batchClear.invoke(writeBatch);
            queuedRecords = 0;
            queuedBytes = 0L;
        }

        @Override
        public void close() throws Exception {
            Exception failure = closeObject(compressor, compressorClose, null);
            freeQuietly(stableStorage);
            stableStorage = null;
            freeQuietly(compressedInputStorage);
            compressedInputStorage = null;
            failure = closeObject(writeBatch, null, failure);
            failure = closeObject(writeOptions, null, failure);
            failure = closeObject(backend, backendClose, failure);
            if (failure != null) {
                throw failure;
            }
        }

        private void freeQuietly(Object buffer) {
            if (buffer == null) {
                return;
            }
            try {
                bufferFree.invoke(buffer);
            } catch (ReflectiveOperationException exception) {
                LOGGER.warn("Unable to free temporary Voxy memory buffer", exception);
            }
        }

        private static Method findBatchPut(Class<?> batchClass, Object columnFamily) throws NoSuchMethodException {
            for (Method method : batchClass.getMethods()) {
                Class<?>[] parameters = method.getParameterTypes();
                if (method.getName().equals("put") && parameters.length == 3
                        && parameters[0].isInstance(columnFamily)
                        && parameters[1] == byte[].class && parameters[2] == byte[].class) {
                    method.setAccessible(true);
                    return method;
                }
            }
            throw new NoSuchMethodException(batchClass.getName() + ".put(ColumnFamilyHandle, byte[], byte[])");
        }

        private static Method findDatabaseWrite(Class<?> databaseClass, Object options, Object batch)
                throws NoSuchMethodException {
            for (Method method : databaseClass.getMethods()) {
                Class<?>[] parameters = method.getParameterTypes();
                if (method.getName().equals("write") && parameters.length == 2
                        && parameters[0].isInstance(options) && parameters[1].isInstance(batch)) {
                    method.setAccessible(true);
                    return method;
                }
            }
            throw new NoSuchMethodException(databaseClass.getName() + ".write(WriteOptions, WriteBatch)");
        }

        private static Exception closeObject(Object object, Method explicitClose, Exception failure) {
            if (object == null) {
                return failure;
            }
            try {
                if (explicitClose != null) {
                    explicitClose.invoke(object);
                } else if (object instanceof AutoCloseable closeable) {
                    closeable.close();
                }
            } catch (Exception exception) {
                if (failure == null) {
                    return exception;
                }
                failure.addSuppressed(exception);
            }
            return failure;
        }

        private static byte[] idBytes(int id) {
            return ByteBuffer.allocate(Integer.BYTES).putInt(id).array();
        }

        private static byte[] longBytes(long key) {
            return ByteBuffer.allocate(Long.BYTES).putLong(key).array();
        }
    }

    private static final class Manifest {
        private String terrain_id;
        String format;
        int file_version;
        String minecraft;
        String voxy;
        int storage_version;
        int template_center_x;
        int template_center_z;
        int source_center_x;
        int source_center_z;
        int radius;
        long mapping_count;
        long section_count;
        List<Long> level_sections;
        FileEntry mappings;
        FileEntry sections;
    }

    private static final class FileEntry {
        String name;
        long bytes;
        String sha256;
    }

    public record SnapshotMetadata(
        boolean available,
        String format,
        String identityHash,
        String voxyVersion,
        int radius,
        long mappingCount,
        long sectionCount
    ) {
        private static SnapshotMetadata unavailable() {
            return new SnapshotMetadata(false, "", "", "", 0, 0L, 0L);
        }
    }

    private record Marker(
        String format,
        String worldId,
        int centerX,
        int centerZ,
        int radius,
        long mappings,
        long sections,
        String installedAt,
        String mappingSha256
    ) {
    }
}
