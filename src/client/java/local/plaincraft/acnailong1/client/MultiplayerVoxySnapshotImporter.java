package local.plaincraft.acnailong1.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import local.plaincraft.acnailong1.SanctuaryLayout;
import local.plaincraft.acnailong1.SanctuarySnapshotPayload;
import local.plaincraft.acnailong1.VoxyLodSnapshotInstaller;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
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
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.DigestInputStream;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

final class MultiplayerVoxySnapshotImporter {
    private static final Logger LOGGER = LoggerFactory.getLogger(
        "ac_nailong_1/multiplayer_voxy_import"
    );
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final int MAPPINGS_MAGIC = 0x45564D31;
    private static final int SECTIONS_MAGIC = 0x45565331;
    private static final int FILE_VERSION = 1;
    private static final int LOD_LEVELS = 5;
    private static final int MAX_VALUE_BYTES = 8 * 1024 * 1024;
    private static final int SECTION_INDEX_BYTES = 32768 * Short.BYTES;
    private static final int SECTION_HEADER_BYTES = Long.BYTES * 2;
    private static final int BLOCK_ID_LIMIT = 1 << 20;
    private static final int BIOME_ID_LIMIT = 1 << 9;

    private MultiplayerVoxySnapshotImporter() {
    }

    static void importSnapshot(Minecraft client, ClientLevel world, SanctuarySnapshotPayload payload,
                               BooleanSupplier sessionValid) throws Exception {
        Path directory = VoxyLodSnapshotInstaller.snapshotDirectory();
        Path manifestPath = directory.resolve("manifest.json");
        SnapshotManifest manifest = readAndValidateManifest(manifestPath, directory, payload);
        // 标记目录或写盘失败时也要归还世界引用，重复导入只由同一个作用域关闭。
        try (VoxyAccess access = awaitVoxy(world, sessionValid)) {
            Path markerPath = markerPath(access.worldId());
            ClientMarker existing = readMarker(markerPath);
            if (existing != null && existing.matches(access.worldId(), payload)) {
                throw new AlreadyImportedException();
            }
            long started = System.nanoTime();
            writeMarker(markerPath, ClientMarker.active(access.worldId(), payload));
            // 先核对两份文件，再注册映射和写分区。复用已校验的句柄，避免途中替换文件后读到另一套数据。
            try (FileChannel mappings = FileChannel.open(directory.resolve(manifest.mappings.name));
                 FileChannel sections = FileChannel.open(directory.resolve(manifest.sections.name))) {
                ByteBuffer buffer = ByteBuffer.allocate(1024 * 1024);
                verifyBeforeImport(mappings, manifest.mappings, buffer, sessionValid);
                verifyBeforeImport(sections, manifest.sections, buffer, sessionValid);
                access.awaitServicesDrained(sessionValid);
                MappingRemap remap = mergeMappings(mappings, manifest, access, world, sessionValid);
                long transformed = writeSections(sections, manifest, payload, remap, access, sessionValid);
                access.flush();
                writeMarker(markerPath, ClientMarker.completed(access.worldId(), payload));
                double seconds = (System.nanoTime() - started) / 1_000_000_000.0;
                LOGGER.info(
                    "Sanctuary of the Holy Name multiplayer Voxy snapshot import completed: worldId={}, center=({}, {}), "
                        + "blockMappings={}, biomeMappings={}, sections={}, transformedMiB={}, seconds={}.",
                    access.worldId(), payload.centerX(), payload.centerZ(), remap.blockIds.size(), remap.biomeIds.size(),
                    manifest.section_count, String.format("%.1f", transformed / 1048576.0), String.format("%.2f", seconds)
                );
            } catch (Throwable throwable) {
                writeMarker(markerPath, ClientMarker.failed(access.worldId(), payload, throwable));
                throw throwable;
            }
        }
    }

    private static SnapshotManifest readAndValidateManifest(Path path, Path directory,
                                                            SanctuarySnapshotPayload payload) throws Exception {
        if (!Files.isRegularFile(path)) {
            throw new IOException("Sanctuary of the Holy Name Voxy snapshot manifest is missing: " + path);
        }
        SnapshotManifest manifest = GSON.fromJson(Files.readString(path, StandardCharsets.UTF_8), SnapshotManifest.class);
        VoxyLodSnapshotInstaller.SnapshotMetadata metadata = VoxyLodSnapshotInstaller.snapshotMetadata();
        if (manifest == null || !metadata.available() || !metadata.format().equals(payload.snapshotFormat())
                || !metadata.identityHash().equalsIgnoreCase(payload.snapshotHash())) {
            throw new IOException(
                "Sanctuary of the Holy Name Voxy snapshot identity mismatch: server=" + payload.snapshotFormat() + '/'
                    + abbreviated(payload.snapshotHash()) + ", client=" + metadata.format() + '/'
                    + abbreviated(metadata.identityHash())
            );
        }
        if (!VoxyLodSnapshotInstaller.FORMAT.equals(manifest.format) || manifest.file_version != FILE_VERSION
                || !"1.21.1".equals(manifest.minecraft) || manifest.storage_version != 0
                || manifest.radius != SanctuaryLayout.TRANSITION_OUTER_RADIUS || manifest.template_center_x != 0 || manifest.template_center_z != 0
                || manifest.mapping_count <= 0 || manifest.mapping_count > Integer.MAX_VALUE
                || manifest.section_count <= 0 || manifest.level_sections == null
                || manifest.level_sections.size() != LOD_LEVELS) {
            throw new IOException("Sanctuary of the Holy Name Voxy snapshot manifest is incompatible");
        }
        String runtimeVoxy = FabricLoader.getInstance().getModContainer("voxy").orElseThrow()
            .getMetadata().getVersion().getFriendlyString();
        if (!runtimeVoxy.equals(manifest.voxy)) {
            throw new IOException("Voxy version mismatch: snapshot=" + manifest.voxy + ", runtime=" + runtimeVoxy);
        }
        long levelTotal = 0L;
        for (Long count : manifest.level_sections) {
            if (count == null || count < 0L) {
                throw new IOException("Invalid Sanctuary of the Holy Name Voxy per-level section count");
            }
            levelTotal += count;
        }
        if (levelTotal != manifest.section_count) {
            throw new IOException("Sanctuary of the Holy Name Voxy section totals do not match");
        }
        validateFile(directory, manifest.mappings);
        validateFile(directory, manifest.sections);
        return manifest;
    }

    private static MappingRemap mergeMappings(FileChannel file, SnapshotManifest manifest, VoxyAccess access,
                                               ClientLevel world, BooleanSupplier sessionValid) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        Map<Integer, Integer> blockIds = new HashMap<>();
        Map<Integer, Integer> biomeIds = new HashMap<>();
        Registry<Biome> biomeRegistry = world.registryAccess().registryOrThrow(Registries.BIOME);
        try (DataInputStream input = new DataInputStream(new BufferedInputStream(
                new DigestInputStream(Channels.newInputStream(file), digest), 8 * 1024 * 1024))) {
            if (input.readInt() != MAPPINGS_MAGIC || input.readInt() != FILE_VERSION) {
                throw new IOException("Invalid Sanctuary of the Holy Name Voxy mapping file header");
            }
            int count = input.readInt();
            if (count != (int) manifest.mapping_count) {
                throw new IOException("Sanctuary of the Holy Name Voxy mapping count mismatch");
            }
            for (int index = 0; index < count; index++) {
                requireSession(sessionValid);
                int encodedId = input.readInt();
                byte[] value = readValue(input, "mapping");
                int type = encodedId >>> 30;
                int oldId = encodedId & 0x3FFFFFFF;
                if (type == 1) {
                    BlockState state = access.deserializeBlockState(oldId, value);
                    if (state.isAir() && oldId != 0) {
                        throw new IOException("Snapshot block mapping " + oldId + " decoded as air");
                    }
                    int newId = access.registerBlockState(state);
                    if (newId < 0 || newId >= BLOCK_ID_LIMIT || blockIds.put(oldId, newId) != null) {
                        throw new IOException("Invalid or duplicate snapshot block mapping " + oldId);
                    }
                } else if (type == 2) {
                    String biomeName = access.deserializeBiome(oldId, value);
                    ResourceLocation location = ResourceLocation.parse(biomeName);
                    Holder<Biome> biome = biomeRegistry.getHolderOrThrow(ResourceKey.create(Registries.BIOME, location));
                    int newId = access.registerBiome(biome);
                    if (newId < 0 || newId >= BIOME_ID_LIMIT || biomeIds.put(oldId, newId) != null) {
                        throw new IOException("Invalid or duplicate snapshot biome mapping " + oldId);
                    }
                } else {
                    throw new IOException("Unknown Voxy mapping type " + type);
                }
            }
            if (input.read() != -1) {
                throw new IOException("Unexpected trailing data in Sanctuary of the Holy Name Voxy mapping file");
            }
        }
        verifyDigest(manifest.mappings, digest.digest());
        LOGGER.info(
            "Merged Sanctuary of the Holy Name Voxy mappings into active multiplayer world: blocks={}, biomes={}.",
            blockIds.size(), biomeIds.size()
        );
        return new MappingRemap(blockIds, biomeIds);
    }

    private static long writeSections(FileChannel file, SnapshotManifest manifest, SanctuarySnapshotPayload payload,
                                      MappingRemap remap, VoxyAccess access,
                                      BooleanSupplier sessionValid) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        long[] levelCounts = new long[LOD_LEVELS];
        long transformedBytes = 0L;
        SnapshotVoxyImporter.updateProgress(0L, manifest.section_count);
        try (DataInputStream input = new DataInputStream(new BufferedInputStream(
                new DigestInputStream(Channels.newInputStream(file), digest), 16 * 1024 * 1024))) {
            if (input.readInt() != SECTIONS_MAGIC || input.readInt() != FILE_VERSION) {
                throw new IOException("Invalid Sanctuary of the Holy Name Voxy section file header");
            }
            long count = input.readLong();
            if (count != manifest.section_count) {
                throw new IOException("Sanctuary of the Holy Name Voxy section count mismatch");
            }
            for (long index = 0; index < count; index++) {
                requireSession(sessionValid);
                int level = input.readUnsignedByte();
                int relativeX = input.readInt();
                int y = input.readByte();
                int relativeZ = input.readInt();
                byte[] compressed = readValue(input, "section");
                if (level < 0 || level >= LOD_LEVELS) {
                    throw new IOException("Invalid Sanctuary of the Holy Name Voxy LOD level " + level);
                }
                int sectionSize = 32 << level;
                int sourceX = Math.floorDiv(manifest.source_center_x, sectionSize) + relativeX;
                int sourceZ = Math.floorDiv(manifest.source_center_z, sectionSize) + relativeZ;
                int targetX = Math.floorDiv(payload.centerX(), sectionSize) + relativeX;
                int targetZ = Math.floorDiv(payload.centerZ(), sectionSize) + relativeZ;
                long sourceKey = sectionKey(level, sourceX, y, sourceZ);
                long targetKey = sectionKey(level, targetX, y, targetZ);
                requireSession(sessionValid);
                transformedBytes += access.writeRemappedSection(compressed, sourceKey, targetKey, remap);
                levelCounts[level]++;
                long completed = index + 1L;
                SnapshotVoxyImporter.updateProgress(completed, count);
                if (completed % 8192L == 0L || completed == count) {
                    LOGGER.info("Sanctuary of the Holy Name multiplayer Voxy import: {}/{} sections.", completed, count);
                }
            }
            if (input.read() != -1) {
                throw new IOException("Unexpected trailing data in Sanctuary of the Holy Name Voxy section file");
            }
        }
        verifyDigest(manifest.sections, digest.digest());
        for (int level = 0; level < LOD_LEVELS; level++) {
            if (levelCounts[level] != manifest.level_sections.get(level)) {
                throw new IOException("Sanctuary of the Holy Name Voxy LOD " + level + " count mismatch");
            }
        }
        return transformedBytes;
    }

    private static VoxyAccess awaitVoxy(ClientLevel world, BooleanSupplier sessionValid) throws Exception {
        Throwable lastFailure = null;
        for (int attempt = 0; attempt < 600; attempt++) {
            requireSession(sessionValid);
            try {
                VoxyAccess access = VoxyAccess.open(world);
                if (access != null) {
                    return access;
                }
            } catch (ReflectiveOperationException exception) {
                lastFailure = exception;
            }
            Thread.sleep(50L);
        }
        throw new IllegalStateException("Voxy world engine was not ready within 30 seconds", lastFailure);
    }

    private static void requireSession(BooleanSupplier sessionValid) {
        if (!sessionValid.getAsBoolean()) {
            throw new IllegalStateException("Multiplayer world changed before Sanctuary of the Holy Name Voxy import completed");
        }
    }

    private static byte[] readValue(DataInputStream input, String kind) throws IOException {
        int length = input.readInt();
        if (length <= 0 || length > MAX_VALUE_BYTES) {
            throw new IOException("Invalid Sanctuary of the Holy Name Voxy " + kind + " length " + length);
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

    private static void validateFile(Path directory, FileEntry entry) throws IOException {
        if (entry == null || entry.name == null || entry.name.isBlank() || entry.bytes <= 0L
                || entry.sha256 == null || entry.sha256.length() != 64) {
            throw new IOException("Sanctuary of the Holy Name Voxy file metadata is invalid");
        }
        Path path = directory.resolve(entry.name).normalize();
        if (!path.getParent().equals(directory.normalize()) || !Files.isRegularFile(path)
                || Files.size(path) != entry.bytes) {
            throw new IOException("Sanctuary of the Holy Name Voxy file is missing or has the wrong size: " + entry.name);
        }
    }

    /** 每次读取一小段即可响应换世界。大文件只需一块缓冲，导入时仍复查流摘要。 */
    private static void verifyBeforeImport(FileChannel file, FileEntry entry, ByteBuffer buffer,
                                           BooleanSupplier sessionValid) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        while (true) {
            requireSession(sessionValid);
            buffer.clear();
            if (file.read(buffer) < 0) break;
            digest.update(buffer.flip());
        }
        verifyDigest(entry, digest.digest());
        file.position(0);
    }

    private static void verifyDigest(FileEntry entry, byte[] digest) throws IOException {
        String actual = HexFormat.of().withUpperCase().formatHex(digest);
        if (!actual.equalsIgnoreCase(entry.sha256)) {
            throw new IOException("Sanctuary of the Holy Name Voxy SHA-256 mismatch: " + entry.name);
        }
    }

    private static Path markerPath(String worldId) throws IOException {
        if (!worldId.matches("[0-9a-fA-F]{32}")) {
            throw new IOException("Unsafe Voxy world id " + worldId);
        }
        Path root = VoxyLodSnapshotInstaller.snapshotDirectory().getParent().getParent()
            .resolve("client_import_markers");
        Files.createDirectories(root);
        return root.resolve(worldId.toLowerCase() + ".json");
    }

    private static ClientMarker readMarker(Path path) {
        if (!Files.isRegularFile(path)) {
            return null;
        }
        try {
            return GSON.fromJson(Files.readString(path, StandardCharsets.UTF_8), ClientMarker.class);
        } catch (Exception exception) {
            LOGGER.warn("Unable to read Sanctuary of the Holy Name Voxy client marker {}; import will retry.", path, exception);
            return null;
        }
    }

    private static void writeMarker(Path path, ClientMarker marker) throws IOException {
        Path temporary = path.resolveSibling(path.getFileName() + ".tmp");
        Files.writeString(temporary, GSON.toJson(marker), StandardCharsets.UTF_8);
        try {
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException exception) {
            Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String abbreviated(String value) {
        return value == null || value.length() <= 12 ? String.valueOf(value) : value.substring(0, 12);
    }

    static final class AlreadyImportedException extends Exception {
    }

    private record MappingRemap(Map<Integer, Integer> blockIds, Map<Integer, Integer> biomeIds) {
        private long remap(long packed) throws IOException {
            int oldBlock = (int) (packed >>> 27 & 0xFFFFFL);
            if (oldBlock == 0) {
                return packed;
            }
            int oldBiome = (int) (packed >>> 47 & 0x1FFL);
            Integer newBlock = blockIds.get(oldBlock);
            Integer newBiome = biomeIds.get(oldBiome);
            if (newBlock == null || newBiome == null) {
                throw new IOException(
                    "Voxy section references an unmapped id: block=" + oldBlock + ", biome=" + oldBiome
                );
            }
            return packed & 0xFF00000000000000L
                | Integer.toUnsignedLong(newBiome) << 47
                | Integer.toUnsignedLong(newBlock) << 27;
        }
    }

    private static final class VoxyAccess implements AutoCloseable {
        private final String worldId;
        private final Object engine;
        private final Object mapper;
        private final Object storage;
        private final Object backend;
        private final Object compressor;
        private final Constructor<?> memoryBufferConstructor;
        private final Method bufferAsByteBuffer;
        private final Method bufferFree;
        private final Method bufferReference;
        private final Field bufferAddress;
        private final Field bufferSize;
        private final Method compressorDecompress;
        private final Method compressorClose;
        private final Method backendSetSection;
        private final Method storageFlush;
        private final Method mapperGetBlock;
        private final Method mapperGetBiome;
        private final Method blockDeserialize;
        private final Method biomeDeserialize;
        private final Field blockStateField;
        private final Field biomeNameField;
        private Object compressedInputStorage;
        private Object stableStorage;

        private VoxyAccess(String worldId, Object engine, Object mapper, Object storage, Object backend,
                           Object compressor, Class<?> memoryBufferClass, Class<?> blockEntryClass,
                           Class<?> biomeEntryClass) throws Exception {
            this.worldId = worldId;
            this.engine = engine;
            this.mapper = mapper;
            this.storage = storage;
            this.backend = backend;
            this.compressor = compressor;
            this.memoryBufferConstructor = memoryBufferClass.getConstructor(long.class);
            this.bufferAsByteBuffer = method(memoryBufferClass, "asByteBuffer", 0);
            this.bufferFree = method(memoryBufferClass, "free", 0);
            this.bufferReference = memoryBufferClass.getMethod(
                "createUntrackedUnfreeableRawFrom", long.class, long.class
            );
            this.bufferAddress = memoryBufferClass.getField("address");
            this.bufferSize = memoryBufferClass.getField("size");
            this.compressorDecompress = method(compressor.getClass(), "decompress", 1);
            this.compressorClose = method(compressor.getClass(), "close", 0);
            this.backendSetSection = method(backend.getClass(), "setSectionData", 2);
            this.storageFlush = method(storage.getClass(), "flush", 0);
            this.mapperGetBlock = method(mapper.getClass(), "getIdForBlockState", 1);
            this.mapperGetBiome = method(mapper.getClass(), "getIdForBiome", 1);
            this.blockDeserialize = method(blockEntryClass, "deserialize", 3);
            this.biomeDeserialize = method(biomeEntryClass, "deserialize", 2);
            this.blockStateField = field(blockEntryClass, "state");
            this.biomeNameField = field(biomeEntryClass, "biome");
        }

        private static VoxyAccess open(ClientLevel world) throws Exception {
            ClassLoader loader = MultiplayerVoxySnapshotImporter.class.getClassLoader();
            Class<?> identifierClass = Class.forName("me.cortex.voxy.commonImpl.WorldIdentifier", false, loader);
            Object identifier = method(identifierClass, "of", 1).invoke(null, world);
            if (identifier == null) {
                return null;
            }
            Object engine = method(identifierClass, "ofEngine", 1).invoke(null, world);
            if (engine == null) {
                return null;
            }
            method(engine.getClass(), "acquireRef", 0).invoke(engine);
            boolean success = false;
            try {
                String worldId = (String) method(identifierClass, "getWorldId", 0).invoke(identifier);
                Object mapper = method(engine.getClass(), "getMapper", 0).invoke(engine);
                Object storage = field(engine.getClass(), "storage").get(engine);
                Object backend = field(storage.getClass(), "backend").get(storage);
                Class<?> compressorClass = Class.forName(
                    "me.cortex.voxy.common.config.compressors.ZSTDCompressor", true, loader
                );
                Object compressor = compressorClass.getConstructor(int.class).newInstance(1);
                Class<?> memoryBufferClass = Class.forName(
                    "me.cortex.voxy.common.util.MemoryBuffer", true, loader
                );
                Class<?> blockEntryClass = Class.forName(
                    "me.cortex.voxy.common.world.other.Mapper$StateEntry", true, loader
                );
                Class<?> biomeEntryClass = Class.forName(
                    "me.cortex.voxy.common.world.other.Mapper$BiomeEntry", true, loader
                );
                VoxyAccess access = new VoxyAccess(
                    worldId, engine, mapper, storage, backend, compressor,
                    memoryBufferClass, blockEntryClass, biomeEntryClass
                );
                success = true;
                return access;
            } finally {
                if (!success) {
                    method(engine.getClass(), "releaseRef", 0).invoke(engine);
                }
            }
        }

        private String worldId() {
            return worldId;
        }

        private BlockState deserializeBlockState(int oldId, byte[] value) throws Exception {
            Object entry = blockDeserialize.invoke(null, oldId, value, new boolean[1]);
            return (BlockState) blockStateField.get(entry);
        }

        private String deserializeBiome(int oldId, byte[] value) throws Exception {
            Object entry = biomeDeserialize.invoke(null, oldId, value);
            return (String) biomeNameField.get(entry);
        }

        private int registerBlockState(BlockState state) throws Exception {
            return ((Number) mapperGetBlock.invoke(mapper, state)).intValue();
        }

        private int registerBiome(Holder<Biome> biome) throws Exception {
            return ((Number) mapperGetBiome.invoke(mapper, biome)).intValue();
        }

        private void awaitServicesDrained(BooleanSupplier sessionValid) throws Exception {
            Class<?> commonClass = Class.forName("me.cortex.voxy.commonImpl.VoxyCommon");
            Object instance = method(commonClass, "getInstance", 0).invoke(null);
            if (instance == null) {
                throw new IllegalStateException("Voxy instance disappeared before snapshot import");
            }
            Object savingService = field(instance.getClass(), "savingService").get(instance);
            Object ingestService = field(instance.getClass(), "ingestService").get(instance);
            Method savingTasks = method(savingService.getClass(), "getTaskCount", 0);
            Method ingestTasks = method(ingestService.getClass(), "getTaskCount", 0);
            int stableSamples = 0;
            for (int sample = 0; sample < 300 && stableSamples < 4; sample++) {
                requireSession(sessionValid);
                int saves = ((Number) savingTasks.invoke(savingService)).intValue();
                int ingest = ((Number) ingestTasks.invoke(ingestService)).intValue();
                stableSamples = saves == 0 && ingest == 0 ? stableSamples + 1 : 0;
                Thread.sleep(100L);
            }
            if (stableSamples < 4) {
                throw new IllegalStateException("Voxy ingest/save services did not drain within 30 seconds");
            }
        }

        private long writeRemappedSection(byte[] compressed, long sourceKey, long targetKey,
                                          MappingRemap remap) throws Exception {
            compressedInputStorage = ensureStorage(compressedInputStorage, compressed.length);
            ByteBuffer inputBuffer = ((ByteBuffer) bufferAsByteBuffer.invoke(compressedInputStorage))
                .order(ByteOrder.nativeOrder());
            inputBuffer.clear();
            inputBuffer.put(compressed);
            Object decompressed = compressorDecompress.invoke(
                compressor, reference(compressedInputStorage, compressed.length)
            );
            long decompressedSize = bufferSize.getLong(decompressed);
            if (decompressedSize < SECTION_HEADER_BYTES + SECTION_INDEX_BYTES || decompressedSize > MAX_VALUE_BYTES) {
                throw new IOException("Voxy section has invalid decompressed size " + decompressedSize);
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
            long metadata = stableBuffer.getLong(Long.BYTES);
            int lutCount = (int) (metadata & 0xFFFFL);
            long expectedSize = SECTION_HEADER_BYTES + SECTION_INDEX_BYTES + (long) lutCount * Long.BYTES;
            if (lutCount <= 0 || expectedSize != decompressedSize) {
                throw new IOException(
                    "Voxy section LUT size mismatch: entries=" + lutCount + ", expected=" + expectedSize
                        + ", actual=" + decompressedSize
                );
            }
            stableBuffer.putLong(0, targetKey);
            int lutOffset = SECTION_HEADER_BYTES + SECTION_INDEX_BYTES;
            for (int index = 0; index < lutCount; index++) {
                int offset = lutOffset + index * Long.BYTES;
                stableBuffer.putLong(offset, remap.remap(stableBuffer.getLong(offset)));
            }
            backendSetSection.invoke(backend, targetKey, reference(stableStorage, decompressedSize));
            return decompressedSize;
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

        private void flush() throws Exception {
            storageFlush.invoke(storage);
        }

        private void freeQuietly(Object buffer) {
            if (buffer == null) {
                return;
            }
            try {
                bufferFree.invoke(buffer);
            } catch (ReflectiveOperationException exception) {
                LOGGER.warn("Unable to free temporary Voxy import buffer.", exception);
            }
        }

        @Override
        public void close() throws Exception {
            Exception failure = null;
            freeQuietly(stableStorage);
            stableStorage = null;
            freeQuietly(compressedInputStorage);
            compressedInputStorage = null;
            try {
                compressorClose.invoke(compressor);
            } catch (Exception exception) {
                failure = exception;
            }
            try {
                method(engine.getClass(), "releaseRef", 0).invoke(engine);
            } catch (Exception exception) {
                if (failure == null) {
                    failure = exception;
                } else {
                    failure.addSuppressed(exception);
                }
            }
            if (failure != null) {
                throw failure;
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
        throw new NoSuchMethodException(owner.getName() + '.' + name);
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
        throw new NoSuchFieldException(owner.getName() + '.' + name);
    }

    private static final class SnapshotManifest {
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

    private record ClientMarker(
        String state,
        int protocol,
        String worldId,
        String dimension,
        int centerX,
        int centerZ,
        String snapshotFormat,
        String snapshotHash,
        String updatedAt,
        String failure
    ) {
        private boolean matches(String expectedWorldId, SanctuarySnapshotPayload payload) {
            return "completed".equals(state)
                && protocol == payload.protocol()
                && expectedWorldId.equals(worldId)
                && payload.dimension().equals(dimension)
                && centerX == payload.centerX()
                && centerZ == payload.centerZ()
                && payload.snapshotFormat().equals(snapshotFormat)
                && payload.snapshotHash().equalsIgnoreCase(snapshotHash);
        }

        private static ClientMarker active(String worldId, SanctuarySnapshotPayload payload) {
            return marker("active", worldId, payload, "");
        }

        private static ClientMarker completed(String worldId, SanctuarySnapshotPayload payload) {
            return marker("completed", worldId, payload, "");
        }

        private static ClientMarker failed(String worldId, SanctuarySnapshotPayload payload, Throwable throwable) {
            String failure = throwable.getClass().getName() + ": " + String.valueOf(throwable.getMessage());
            return marker("failed", worldId, payload, failure);
        }

        private static ClientMarker marker(String state, String worldId, SanctuarySnapshotPayload payload,
                                           String failure) {
            return new ClientMarker(
                state, payload.protocol(), worldId, payload.dimension(), payload.centerX(), payload.centerZ(),
                payload.snapshotFormat(), payload.snapshotHash(), Instant.now().toString(), failure
            );
        }
    }
}
