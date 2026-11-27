package local.plaincraft.acnailong1;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public final class ErdtreeSnapshotInstaller {
    public static final String FORMAT = "erdtree_snapshot_v1";
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Logger LOGGER = LoggerFactory.getLogger(GoldenErdtreeSanctuaryMod.MOD_ID + "/snapshot");
    private static final String CONFIG_DIRECTORY = "plaincraft_ac_nailong_1_snapshot";
    private static final String ACTIVE_DIRECTORY = "active";
    private static final String MANIFEST_FILE = "manifest.json";
    private static final String MARKER_FILE = "plaincraft_ac_nailong_1_snapshot.json";
    private static final String WAL_FILE = "plaincraft_ac_nailong_1_snapshot.wal";
    public static final String VOXY_IMPORT_DIRECTORY = "plaincraft_ac_nailong_1_voxy_import";
    public static final String VOXY_IMPORT_PENDING = "plaincraft_ac_nailong_1_voxy_import.pending";
    public static final String VOXY_IMPORT_STATE_PROPERTY = "plaincraft.ac_nailong_1.voxyImport.state";

    private ErdtreeSnapshotInstaller() {
    }

    public static SanctuaryLayout selectLayout(ServerLevel level) {
        Path manifestPath = FabricLoader.getInstance().getConfigDir()
            .resolve(CONFIG_DIRECTORY).resolve(ACTIVE_DIRECTORY).resolve(MANIFEST_FILE);
        if (!Files.isRegularFile(manifestPath)) {
            return selectLowReliefLayout(level);
        }
        try {
            Manifest manifest = GSON.fromJson(Files.readString(manifestPath, StandardCharsets.UTF_8), Manifest.class);
            if (manifest == null || !FORMAT.equals(manifest.format)
                    || manifest.boundary_heights == null || manifest.boundary_heights.size() != 32) {
                return null;
            }
            int[] golden = goldenCenter(level);
            SanctuaryLayout best = null;
            double bestError = Double.POSITIVE_INFINITY;
            for (int candidateIndex = 0; candidateIndex < 64; candidateIndex++) {
                SanctuaryLayout candidate = SanctuaryLayout.candidate(level.getSeed(), candidateIndex);
                if (!acceptable(candidate, golden)) {
                    continue;
                }
                double error = boundaryError(level, manifest, candidate);
                if (error < bestError) {
                    bestError = error;
                    best = candidate;
                }
            }
            if (best == null) {
                // 方向约束太紧导致一个都不剩时的兜底：只保留「离黄金树至少 5000 格」。
                for (int candidateIndex = 0; candidateIndex < 64; candidateIndex++) {
                    SanctuaryLayout candidate = SanctuaryLayout.candidate(level.getSeed(), candidateIndex);
                    if (golden != null && distance(candidate, golden) < MIN_GOLDEN_SEPARATION) {
                        continue;
                    }
                    double error = boundaryError(level, manifest, candidate);
                    if (error < bestError) {
                        bestError = error;
                        best = candidate;
                    }
                }
            }
            if (best == null) {
                LOGGER.warn("No Sanctuary of the Holy Name candidate satisfies the separation constraints; using candidate 0.");
                best = SanctuaryLayout.candidate(level.getSeed(), 0);
            }
            LOGGER.info("Selected Region-aligned Sanctuary of the Holy Name snapshot center ({}, {}) with boundary RMSE {}{}",
                best.centerX(), best.centerZ(), String.format("%.2f", Math.sqrt(bestError / 32.0)),
                golden == null
                    ? ""
                    : ", golden center (" + golden[0] + ", " + golden[1] + ") separation "
                        + String.format("%.0f", distance(best, golden)));
            return best;
        } catch (Exception exception) {
            LOGGER.warn("Unable to select Sanctuary of the Holy Name snapshot center from boundary signature; climate selection will be used.",
                exception);
            return null;
        }
    }

    /**
     * 圣名之城与黄金树的最小中心距（方块）。
     *
     * <p>黄金树半径 2600 + 圣名之城 1024 = 3624，5000 保证两者覆盖范围不重叠。</p>
     */
    private static final int MIN_GOLDEN_SEPARATION = 5000;

    /** 与黄金树的最小方位角差（90°）。 */
    private static final double MIN_GOLDEN_ANGLE = Math.PI / 2.0;

    /** 黄金树快照的过渡环外沿半径。 */
    private static final int GOLDEN_RADIUS = 2600;

    /**
     * 黄金树快照（golden-erdtree-sanctuary 0.7.17）manifest 里的 32 点边界高度。
     *
     * <p>拷成常量是为了在没有装黄金树、或读不到它存档数据时，仍然能按它自己的选点规则
     * 复算出它在这个世界会落在哪，从而满足「离它至少 5000 格、且不同向」。
     * 若将来黄金树换了快照，这组数会过时 —— 那只会让避让位置略微偏离，不影响本巨构自身。</p>
     */
    private static final int[] GOLDEN_BOUNDARY_HEIGHTS = {
        63, 72, 63, 63, 63, 123, 98, 67, 64, 63, 63, 63, 64, 89, 63, 83,
        74, 108, 83, 66, 63, 63, 63, 63, 63, 82, 63, 63, 63, 87, 63, 63
    };

    /**
     * 复算黄金树在本世界的中心：按它自己的候选公式取 64 个点，
     * 用它的边界指纹挑 RMSE 最小的那个 —— 与它 {@code selectLayout} 的判定完全一致。
     *
     * @return {@code {centerX, centerZ}}；异常时返回 {@code null}（那就不做避让）
     */
    private static int[] goldenCenter(ServerLevel level) {
        try {
            int[] best = null;
            double bestError = Double.POSITIVE_INFINITY;
            for (int candidateIndex = 0; candidateIndex < 64; candidateIndex++) {
                SanctuaryLayout candidate = SanctuaryLayout.goldenCandidate(level.getSeed(), candidateIndex);
                double error = 0.0;
                for (int sample = 0; sample < 32; sample++) {
                    double angle = sample * Math.PI * 2.0 / 32.0;
                    int blockX = candidate.centerX() + (int) Math.round(Math.cos(angle) * GOLDEN_RADIUS);
                    int blockZ = candidate.centerZ() + (int) Math.round(Math.sin(angle) * GOLDEN_RADIUS);
                    int actual = level.getChunkSource().getGenerator().getBaseHeight(
                        blockX, blockZ, Heightmap.Types.WORLD_SURFACE_WG,
                        level, level.getChunkSource().randomState()
                    );
                    double difference = actual - GOLDEN_BOUNDARY_HEIGHTS[sample];
                    error += difference * difference;
                }
                if (error < bestError) {
                    bestError = error;
                    best = new int[] { candidate.centerX(), candidate.centerZ() };
                }
            }
            return best;
        } catch (Exception exception) {
            LOGGER.warn("Unable to derive the Golden Erdtree center; separation constraints are skipped.", exception);
            return null;
        }
    }

    private static double distance(SanctuaryLayout layout, int[] other) {
        double dx = (double) layout.centerX() - other[0];
        double dz = (double) layout.centerZ() - other[1];
        return Math.hypot(dx, dz);
    }

    /**
     * 候选是否满足用户定的三条：离出生点 1 万~1 万 7 千、离黄金树 ≥5000、方向差 ≥90°。
     */
    private static boolean acceptable(SanctuaryLayout candidate, int[] golden) {
        double fromOrigin = Math.hypot((double) candidate.centerX(), (double) candidate.centerZ());
        // candidate() 已保证区间，但 512 对齐会带来最多 ±362 的偏差，这里放宽同样的量再核一次
        if (fromOrigin < SanctuaryLayout.MIN_DISTANCE - 512.0 || fromOrigin > SanctuaryLayout.MAX_DISTANCE + 512.0) {
            return false;
        }
        if (golden == null) {
            return true;
        }
        if (distance(candidate, golden) < MIN_GOLDEN_SEPARATION) {
            return false;
        }
        double candidateAngle = Math.atan2((double) candidate.centerZ(), (double) candidate.centerX());
        double goldenAngle = Math.atan2((double) golden[1], (double) golden[0]);
        double difference = Math.abs(Math.IEEEremainder(candidateAngle - goldenAngle, Math.PI * 2.0));
        return difference >= MIN_GOLDEN_ANGLE;
    }

    private static double boundaryError(ServerLevel level, Manifest manifest, SanctuaryLayout candidate) {
        double error = 0.0;
        for (int sample = 0; sample < 32; sample++) {
            double angle = sample * Math.PI * 2.0 / 32.0;
            int blockX = candidate.centerX() + (int) Math.round(Math.cos(angle) * manifest.transition_outer_radius);
            int blockZ = candidate.centerZ() + (int) Math.round(Math.sin(angle) * manifest.transition_outer_radius);
            int actual = level.getChunkSource().getGenerator().getBaseHeight(
                blockX, blockZ, Heightmap.Types.WORLD_SURFACE_WG,
                level, level.getChunkSource().randomState()
            );
            double difference = actual - manifest.boundary_heights.get(sample);
            error += difference * difference;
        }
        return error;
    }

    private static SanctuaryLayout selectLowReliefLayout(ServerLevel level) {
        SanctuaryLayout best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        int bestMinimum = 0;
        int bestMaximum = 0;
        int seaLevel = level.getSeaLevel();
        for (int candidateIndex = 0; candidateIndex < 64; candidateIndex++) {
            SanctuaryLayout candidate = SanctuaryLayout.candidate(level.getSeed(), candidateIndex);
            double sum = 0.0;
            double sumSquares = 0.0;
            double penalties = 0.0;
            int minimum = Integer.MAX_VALUE;
            int maximum = Integer.MIN_VALUE;
            int samples = 0;
            for (int ring = 0; ring < 2; ring++) {
                int radius = ring == 0 ? 2200 : SanctuaryLayout.MAX_RADIUS;
                int sampleCount = ring == 0 ? 12 : 24;
                for (int sample = 0; sample < sampleCount; sample++) {
                    double angle = sample * Math.PI * 2.0 / sampleCount + ring * 0.071;
                    int blockX = candidate.centerX() + (int)Math.round(Math.cos(angle) * radius);
                    int blockZ = candidate.centerZ() + (int)Math.round(Math.sin(angle) * radius);
                    int height = level.getChunkSource().getGenerator().getBaseHeight(
                        blockX, blockZ, Heightmap.Types.WORLD_SURFACE_WG,
                        level, level.getChunkSource().randomState()
                    ) - 1;
                    minimum = Math.min(minimum, height);
                    maximum = Math.max(maximum, height);
                    sum += height;
                    sumSquares += (double)height * height;
                    samples++;
                    if (height < seaLevel + 2) {
                        penalties += (seaLevel + 2 - height) * 4.0;
                    }
                    if (height > seaLevel + 80) {
                        double excess = height - seaLevel - 80;
                        penalties += excess * excess * 0.08;
                    }
                }
            }
            double mean = sum / samples;
            double variance = Math.max(0.0, sumSquares / samples - mean * mean);
            double relief = maximum - minimum;
            double score = Math.sqrt(variance) * 3.0 + relief * 0.8 + penalties;
            if (score < bestScore) {
                bestScore = score;
                best = candidate;
                bestMinimum = minimum;
                bestMaximum = maximum;
            }
        }
        if (best != null) {
            LOGGER.info(
                "Selected low-relief Sanctuary of the Holy Name authoring center ({}, {}): boundaryHeight={}..{}, score={}.",
                best.centerX(), best.centerZ(), bestMinimum, bestMaximum, String.format("%.2f", bestScore)
            );
        }
        return best;
    }

    public static Result install(ServerLevel level, SanctuarySavedData data, SanctuaryLayout layout, boolean newWorld) {
        if (data.snapshotInjected()) {
            return Result.ALREADY_INJECTED;
        }
        if (!newWorld) {
            LOGGER.info("Sanctuary of the Holy Name snapshot injection skipped for an existing world without a snapshot marker.");
            return Result.EXISTING_WORLD;
        }
        Path snapshot = FabricLoader.getInstance().getConfigDir()
            .resolve(CONFIG_DIRECTORY).resolve(ACTIVE_DIRECTORY);
        Path manifestPath = snapshot.resolve(MANIFEST_FILE);
        if (!Files.isRegularFile(manifestPath)) {
            LOGGER.warn("Sanctuary of the Holy Name snapshot is not installed at {}; the world will be generated with procedural terrain.", snapshot);
            return Result.SNAPSHOT_MISSING;
        }
        Set<Path> created = ConcurrentHashMap.newKeySet();
        Path worldRoot = level.getServer().getWorldPath(LevelResource.ROOT);
        Path wal = worldRoot.resolve(WAL_FILE);
        try {
            recoverInterruptedInstall(worldRoot, wal);
            Manifest manifest = GSON.fromJson(Files.readString(manifestPath, StandardCharsets.UTF_8), Manifest.class);
            validateManifest(level, layout, manifest);
            List<RegionSource> sources = regionSources(snapshot, manifest);
            if (sources.isEmpty()) {
                throw new IOException("Sanctuary of the Holy Name snapshot contains no Region files");
            }
            int offsetChunksX = Math.floorDiv(layout.centerX() - manifest.template_center_x, 16);
            int offsetChunksZ = Math.floorDiv(layout.centerZ() - manifest.template_center_z, 16);
            int offsetRegionsX = Math.floorDiv(offsetChunksX, 32);
            int offsetRegionsZ = Math.floorDiv(offsetChunksZ, 32);
            Path destinationRegion = worldRoot.resolve("region");
            Files.createDirectories(destinationRegion);
            List<RegionTarget> targets = new ArrayList<>(sources.size());
            for (RegionSource source : sources) {
                RegionCoordinate coordinate = RegionCoordinate.parse(source.path().getFileName().toString());
                Path destination = destinationRegion.resolve(
                    "r." + (coordinate.x() + offsetRegionsX) + "." + (coordinate.z() + offsetRegionsZ) + ".mca"
                );
                if (Files.exists(destination)) {
                    LOGGER.warn("Sanctuary of the Holy Name snapshot target is already generated: {}. Injection is refused.", destination);
                    return Result.TARGET_OCCUPIED;
                }
                targets.add(new RegionTarget(source, destination));
            }
            writeWal(wal, worldRoot, targets);
            long started = System.nanoTime();
            RewriteSummary rewrite = rewriteRegions(
                targets, offsetChunksX, offsetChunksZ, manifest.data_version, created
            );
            long chunks = rewrite.chunks();
            Marker marker = new Marker(
                FORMAT, layout.centerX(), layout.centerZ(), manifest.core_radius,
                manifest.transition_outer_radius, targets.size(), chunks,
                Instant.now().toString()
            );
            Files.writeString(worldRoot.resolve(MARKER_FILE), GSON.toJson(marker), StandardCharsets.UTF_8);
            // Voxy 每个世界只有一个 LOD 数据库（world/voxy/<worldId>/storage），两个快照注入器
            // 谁先跑谁建立它，后到者只能回退成进度条导入。
            //
            // Fabric 的 depends 只影响 mod 加载顺序，实测并不能保证两个 mod 的
            // ServerWorldEvents.LOAD 回调谁先执行（我们仍会被对方抢先）。因此这里不依赖顺序：
            // 把 LOD 注入推迟到当前 tick 之后 —— 那时所有 LOAD 回调都已跑完，黄金树的数据库
            // 必定已建立，我们的 injector 会走「合并」分支往同一个库里追加自己的 mappings/sections。
            final ServerLevel deferredLevel = level;
            final SanctuaryLayout deferredLayout = layout;
            final Path deferredSnapshot = snapshot;
            final Path deferredWorldRoot = worldRoot;
            final List<RegionTarget> deferredTargets = targets;
            // 注意：不要用 level.getServer().execute(...) —— BlockableEventLoop.execute 在服务端线程上
            // 会「立刻」执行（isSameThread 分支直接 doRunTask），根本不会排队，实测无效。
            // 这里挂一次性 END_SERVER_TICK：世界加载完成后下一个 tick 才真正执行，
            // 那时黄金树的 ServerWorldEvents.LOAD 回调必定已经跑完。
            final java.util.concurrent.atomic.AtomicBoolean voxyDeferredDone =
                new java.util.concurrent.atomic.AtomicBoolean();
            ServerTickEvents.END_SERVER_TICK.register(server -> {
                if (!voxyDeferredDone.compareAndSet(false, true)) return;
                if (server.overworld() != deferredLevel) return;
                try {
                    VoxyLodSnapshotInstaller.Result voxyLod = VoxyLodSnapshotInstaller.install(
                        deferredLevel, deferredLayout, deferredSnapshot, deferredWorldRoot
                    );
                    if (voxyLod.fallbackImporterRecommended()) {
                        prepareVoxyImport(deferredWorldRoot, deferredTargets);
                    } else if (voxyLod.installed()) {
                        LOGGER.info("Sanctuary of the Holy Name Voxy LOD snapshot installed directly; MCA WorldImporter is skipped.");
                    }
                } catch (Throwable throwable) {
                    LOGGER.error(
                        "Sanctuary of the Holy Name Voxy LOD injection failed; MCA importer fallback will be used.",
                        throwable
                    );
                    prepareVoxyImport(deferredWorldRoot, deferredTargets);
                }
            });
            data.markSnapshotInjected(FORMAT);
            Files.deleteIfExists(wal);
            double seconds = (System.nanoTime() - started) / 1_000_000_000.0;
            LOGGER.info(
                "Sanctuary of the Holy Name snapshot injection complete before player entry: center=({}, {}), regions={}, chunks={}, seconds={}.",
                layout.centerX(), layout.centerZ(), targets.size(), chunks, String.format("%.2f", seconds)
            );
            return Result.INJECTED;
        } catch (Exception exception) {
            LOGGER.error("Sanctuary of the Holy Name snapshot injection failed; created Region files will be removed.", exception);
            for (Path path : created) {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException cleanupException) {
                    LOGGER.error("Unable to remove incomplete snapshot Region file {}", path, cleanupException);
                }
            }
            try {
                Files.deleteIfExists(wal);
            } catch (IOException cleanupException) {
                LOGGER.error("Unable to remove snapshot WAL {}", wal, cleanupException);
            }
            return Result.FAILED;
        }
    }

    private static void prepareVoxyImport(Path worldRoot, List<RegionTarget> targets) {
        Path directory = worldRoot.resolve(VOXY_IMPORT_DIRECTORY);
        Path pending = worldRoot.resolve(VOXY_IMPORT_PENDING);
        try {
            cleanupVoxyImport(directory, pending);
            Files.createDirectories(directory);
            for (RegionTarget target : targets) {
                Files.createLink(directory.resolve(target.destination().getFileName()), target.destination());
            }
            Files.writeString(pending, FORMAT, StandardCharsets.UTF_8);
            System.setProperty(VOXY_IMPORT_STATE_PROPERTY, "pending");
            LOGGER.info("Prepared {} hard-linked Region files for Voxy loading-screen import.", targets.size());
        } catch (Exception exception) {
            System.setProperty(VOXY_IMPORT_STATE_PROPERTY, "failed");
            LOGGER.warn("Unable to prepare Voxy snapshot import links; MCA injection remains valid.", exception);
            try {
                cleanupVoxyImport(directory, pending);
            } catch (IOException cleanupException) {
                LOGGER.warn("Unable to clean incomplete Voxy import links.", cleanupException);
            }
        }
    }

    private static void cleanupVoxyImport(Path directory, Path pending) throws IOException {
        Files.deleteIfExists(pending);
        if (!Files.isDirectory(directory)) {
            return;
        }
        try (var stream = Files.list(directory)) {
            for (Path path : stream.toList()) {
                if (!Files.isRegularFile(path)
                        || !path.getFileName().toString().matches("r\\.-?\\d+\\.-?\\d+\\.mca")) {
                    throw new IOException("Unsafe file in Voxy import directory: " + path);
                }
                Files.deleteIfExists(path);
            }
        }
        Files.deleteIfExists(directory);
    }

    private static void validateManifest(ServerLevel level, SanctuaryLayout layout, Manifest manifest) throws IOException {
        if (manifest == null || !FORMAT.equals(manifest.format)) {
            throw new IOException("Unsupported Sanctuary of the Holy Name snapshot format");
        }
        if (!"1.21.1".equals(manifest.minecraft)) {
            throw new IOException("Sanctuary of the Holy Name snapshot Minecraft version mismatch: " + manifest.minecraft);
        }
        if (manifest.template_center_x % 512 != 0 || manifest.template_center_z % 512 != 0) {
            throw new IOException("Sanctuary of the Holy Name template center is not Region aligned");
        }
        if (layout.centerX() % 512 != 0 || layout.centerZ() % 512 != 0) {
            throw new IOException("Sanctuary of the Holy Name target center is not Region aligned");
        }
        if (level.getMinBuildHeight() != manifest.min_y || level.getMaxBuildHeight() != manifest.max_y) {
            throw new IOException(
                "Sanctuary of the Holy Name snapshot height mismatch: snapshot=" + manifest.min_y + ".." + manifest.max_y
                    + ", world=" + level.getMinBuildHeight() + ".." + level.getMaxBuildHeight()
            );
        }
        if (manifest.core_radius != SanctuaryLayout.CORE_RADIUS || manifest.transition_outer_radius != SanctuaryLayout.TRANSITION_OUTER_RADIUS) {
            throw new IOException("Sanctuary of the Holy Name snapshot radius mismatch");
        }
        if (!"stripped".equals(manifest.structures)) {
            throw new IOException("Sanctuary of the Holy Name snapshot structures must be stripped");
        }
        if (!"cleared".equals(manifest.scheduled_ticks)) {
            throw new IOException("Sanctuary of the Holy Name snapshot scheduled ticks must be cleared");
        }
    }

    private static List<RegionSource> regionSources(Path snapshot, Manifest manifest) throws IOException {
        Path region = snapshot.resolve("region");
        if (!Files.isDirectory(region)) {
            return List.of();
        }
        if (manifest.region_files != null && !manifest.region_files.isEmpty()) {
            List<RegionSource> sources = new ArrayList<>(manifest.region_files.size());
            for (RegionEntry entry : manifest.region_files) {
                Path path = region.resolve(entry.name).normalize();
                if (!path.getParent().equals(region.normalize()) || !Files.isRegularFile(path)) {
                    throw new IOException("Invalid Sanctuary of the Holy Name Region entry " + entry.name);
                }
                sources.add(new RegionSource(path, entry.bytes, entry.sha256));
            }
            sources.sort(Comparator.comparing(source -> source.path().getFileName().toString()));
            return sources;
        }
        try (var stream = Files.list(region)) {
            return stream
                .filter(Files::isRegularFile)
                .filter(path -> path.getFileName().toString().matches("r\\.-?\\d+\\.-?\\d+\\.mca"))
                .sorted()
                .map(path -> new RegionSource(path, -1L, ""))
                .toList();
        }
    }

    private static void verifySource(RegionSource source) throws IOException, NoSuchAlgorithmException {
        if (source.bytes() >= 0 && Files.size(source.path()) != source.bytes()) {
            throw new IOException("Sanctuary of the Holy Name Region size mismatch: " + source.path());
        }
        if (source.sha256() != null && !source.sha256().isBlank()) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream stream = Files.newInputStream(source.path())) {
                byte[] buffer = new byte[1024 * 1024];
                int read;
                while ((read = stream.read(buffer)) >= 0) {
                    digest.update(buffer, 0, read);
                }
            }
            String actual = HexFormat.of().withUpperCase().formatHex(digest.digest());
            if (!actual.equalsIgnoreCase(source.sha256())) {
                throw new IOException("Sanctuary of the Holy Name Region SHA-256 mismatch: " + source.path());
            }
        }
    }

    private static RewriteSummary rewriteRegions(List<RegionTarget> targets, int offsetChunksX, int offsetChunksZ,
                                                 int dataVersion, Set<Path> created)
            throws IOException, NoSuchAlgorithmException {
        int processors = Runtime.getRuntime().availableProcessors();
        int workers = Math.min(targets.size(), Math.max(1, Math.min(6, processors / 2)));
        AtomicInteger threadIds = new AtomicInteger();
        ExecutorService executor = Executors.newFixedThreadPool(workers, task -> {
            Thread thread = new Thread(task, "Sanctuary of the Holy Name MCA relocator-" + threadIds.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        CompletionService<RegionRewriteResult> completion = new ExecutorCompletionService<>(executor);
        List<Future<RegionRewriteResult>> futures = new ArrayList<>(targets.size());
        long wallStarted = System.nanoTime();
        LOGGER.info(
            "Sanctuary of the Holy Name MCA fast relocation started: regions={}, workers={}, compression=zlib-level-1, "
                + "binaryNbt=true, offsetChunks=({}, {}).",
            targets.size(), workers, offsetChunksX, offsetChunksZ
        );
        boolean succeeded = false;
        try {
            for (RegionTarget target : targets) {
                futures.add(completion.submit(() -> {
                    long verifyStarted = System.nanoTime();
                    verifySource(target.source());
                    long verifyNanos = System.nanoTime() - verifyStarted;
                    RegionCoordinate coordinate = RegionCoordinate.parse(target.source().path().getFileName().toString());
                    McaRegionRelocator.Result result = McaRegionRelocator.relocate(
                        target.source().path(), target.destination(), coordinate.x(), coordinate.z(),
                        offsetChunksX, offsetChunksZ, dataVersion
                    );
                    created.add(target.destination());
                    return new RegionRewriteResult(result, verifyNanos);
                }));
            }
            int completed = 0;
            long chunks = 0L;
            long sourceBytes = 0L;
            long outputBytes = 0L;
            long rawBytes = 0L;
            long verifyNanos = 0L;
            long readNanos = 0L;
            long decodeNanos = 0L;
            long patchNanos = 0L;
            long encodeNanos = 0L;
            long writeNanos = 0L;
            int copied = 0;
            while (completed < targets.size()) {
                RegionRewriteResult rewritten = completion.take().get();
                McaRegionRelocator.Result result = rewritten.result();
                completed++;
                chunks += result.chunks();
                sourceBytes += result.sourceBytes();
                outputBytes += result.outputBytes();
                rawBytes += result.rawBytes();
                verifyNanos += rewritten.verifyNanos();
                readNanos += result.readNanos();
                decodeNanos += result.decodeNanos();
                patchNanos += result.patchNanos();
                encodeNanos += result.encodeNanos();
                writeNanos += result.writeNanos();
                copied += result.copied() ? 1 : 0;
                if (completed % 8 == 0 || completed == targets.size()) {
                    LOGGER.info("Sanctuary of the Holy Name snapshot injection: {}/{} Region files, {} chunks.",
                        completed, targets.size(), chunks);
                }
            }
            long wallNanos = System.nanoTime() - wallStarted;
            RewriteSummary summary = new RewriteSummary(
                chunks, sourceBytes, outputBytes, rawBytes, wallNanos, verifyNanos,
                readNanos, decodeNanos, patchNanos, encodeNanos, writeNanos, workers, copied
            );
            LOGGER.info(
                "Sanctuary of the Holy Name MCA relocation telemetry: regions={}, chunks={}, workers={}, copied={}, "
                    + "sourceMiB={}, rawGiB={}, outputMiB={}, wall={}s, workerVerify={}s, workerRead={}s, "
                    + "workerDecode={}s, workerPatch={}s, workerEncode={}s, workerWrite={}s.",
                targets.size(), chunks, workers, copied, formatMiB(sourceBytes), formatGiB(rawBytes),
                formatMiB(outputBytes), formatSeconds(wallNanos), formatSeconds(verifyNanos),
                formatSeconds(readNanos), formatSeconds(decodeNanos), formatSeconds(patchNanos),
                formatSeconds(encodeNanos), formatSeconds(writeNanos)
            );
            succeeded = true;
            return summary;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IOException("Sanctuary of the Holy Name MCA relocation was interrupted", exception);
        } catch (ExecutionException exception) {
            Throwable cause = exception.getCause();
            if (cause instanceof NoSuchAlgorithmException algorithmException) {
                throw algorithmException;
            }
            if (cause instanceof IOException ioException) {
                throw ioException;
            }
            throw new IOException("Sanctuary of the Holy Name MCA relocation worker failed", cause);
        } finally {
            if (!succeeded) {
                for (Future<RegionRewriteResult> future : futures) {
                    future.cancel(true);
                }
            }
            executor.shutdownNow();
            try {
                if (!executor.awaitTermination(60L, TimeUnit.SECONDS)) {
                    LOGGER.warn("Sanctuary of the Holy Name MCA relocation workers did not stop within 60 seconds.");
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static String formatSeconds(long nanos) {
        return String.format("%.2f", nanos / 1_000_000_000.0);
    }

    private static String formatMiB(long bytes) {
        return String.format("%.1f", bytes / 1024.0 / 1024.0);
    }

    private static String formatGiB(long bytes) {
        return String.format("%.2f", bytes / 1024.0 / 1024.0 / 1024.0);
    }

    private static void writeWal(Path wal, Path worldRoot, List<RegionTarget> targets) throws IOException {
        StringBuilder content = new StringBuilder();
        content.append(FORMAT).append('\n');
        for (RegionTarget target : targets) {
            content.append(worldRoot.relativize(target.destination())).append('\n');
        }
        Files.writeString(wal, content, StandardCharsets.UTF_8);
    }

    private static void recoverInterruptedInstall(Path worldRoot, Path wal) throws IOException {
        if (!Files.isRegularFile(wal)) {
            return;
        }
        List<String> lines = Files.readAllLines(wal, StandardCharsets.UTF_8);
        if (lines.isEmpty() || !FORMAT.equals(lines.getFirst())) {
            throw new IOException("Unknown Sanctuary of the Holy Name snapshot WAL format");
        }
        for (int index = 1; index < lines.size(); index++) {
            Path candidate = worldRoot.resolve(lines.get(index)).normalize();
            if (!candidate.startsWith(worldRoot) || !candidate.getParent().equals(worldRoot.resolve("region"))) {
                throw new IOException("Unsafe Sanctuary of the Holy Name snapshot WAL path " + candidate);
            }
            Files.deleteIfExists(candidate);
            Files.deleteIfExists(McaRegionRelocator.temporaryPath(candidate));
        }
        Files.deleteIfExists(wal);
        LOGGER.warn("Recovered an interrupted Sanctuary of the Holy Name snapshot installation before retrying.");
    }

    public enum Result {
        INJECTED(true),
        ALREADY_INJECTED(true),
        SNAPSHOT_MISSING(false),
        EXISTING_WORLD(false),
        TARGET_OCCUPIED(false),
        FAILED(false);

        private final boolean injected;

        Result(boolean injected) {
            this.injected = injected;
        }

        public boolean injected() {
            return injected;
        }
    }

    private static final class Manifest {
        private String format;
        private String minecraft;
        private int data_version;
        private int min_y;
        private int max_y;
        private int template_center_x;
        private int template_center_z;
        private int core_radius;
        private int transition_outer_radius;
        private String structures;
        private String scheduled_ticks;
        private List<Integer> boundary_heights = List.of();
        private List<RegionEntry> region_files = List.of();
    }

    private static final class RegionEntry {
        private String name;
        private long bytes;
        private String sha256;
    }

    private record RegionSource(Path path, long bytes, String sha256) {
    }

    private record RegionTarget(RegionSource source, Path destination) {
    }

    private record RegionRewriteResult(McaRegionRelocator.Result result, long verifyNanos) {
    }

    private record RewriteSummary(long chunks, long sourceBytes, long outputBytes, long rawBytes,
                                  long wallNanos, long verifyNanos, long readNanos, long decodeNanos,
                                  long patchNanos, long encodeNanos, long writeNanos,
                                  int workers, int copiedRegions) {
    }

    private record RegionCoordinate(int x, int z) {
        private static RegionCoordinate parse(String name) throws IOException {
            String[] parts = name.split("\\.");
            if (parts.length != 4 || !"r".equals(parts[0]) || !"mca".equals(parts[3])) {
                throw new IOException("Invalid Sanctuary of the Holy Name Region filename " + name);
            }
            try {
                return new RegionCoordinate(Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
            } catch (NumberFormatException exception) {
                throw new IOException("Invalid Sanctuary of the Holy Name Region coordinates " + name, exception);
            }
        }
    }

    private record Marker(String format, int centerX, int centerZ, int coreRadius, int transitionOuterRadius,
                          int regions, long chunks, String installedAt) {
    }
}
