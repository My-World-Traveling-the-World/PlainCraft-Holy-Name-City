package local.plaincraft.acnailong1;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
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
            SnapshotProgress.stage("核对黄金树位置");
            int[] golden = goldenCenter(level);
            SnapshotProgress.stage("选择位置");
            SanctuaryLayout best = null;
            double bestError = Double.POSITIVE_INFINITY;
            for (int candidateIndex = 0; candidateIndex < 64; candidateIndex++) {
                SanctuaryLayout candidate = SanctuaryLayout.candidate(level.getSeed(), candidateIndex);
                if (!acceptable(candidate, golden)) {
                    continue;
                }
                double error = boundaryError(level, manifest, candidate, bestError);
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
                    double error = boundaryError(level, manifest, candidate, bestError);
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

    @SuppressWarnings("unchecked")
    private static int[] goldenCenter(ServerLevel level) {
        FabricLoader loader = FabricLoader.getInstance();
        Object shared = loader.getObjectShare().get("plaincraft_erdtree_sanctuary:center_v1");
        if (shared instanceof java.util.function.Function<?, ?> provider) {
            return ((java.util.function.Function<ServerLevel, int[]>) provider).apply(level);
        }
        if (!loader.isModLoaded("plaincraft_erdtree_sanctuary")) return null;
        // 旧版黄金树未公开中心时，按实际安装的边界指纹复算。
        Path path = loader.getConfigDir().resolve("plaincraft_erdtree_snapshot/active/manifest.json");
        if (!Files.isRegularFile(path)) return null;
        try {
            Manifest manifest = GSON.fromJson(Files.readString(path), Manifest.class);
            SanctuaryLayout best = null;
            double bestError = Double.POSITIVE_INFINITY;
            for (int i = 0; i < 64; i++) {
                SanctuaryLayout candidate = SanctuaryLayout.goldenCandidate(level.getSeed(), i);
                double error = boundaryError(level, manifest, candidate, bestError);
                if (error < bestError) {
                    best = candidate;
                    bestError = error;
                }
            }
            return best == null ? null : new int[]{best.centerX(), best.centerZ()};
        } catch (Exception failure) {
            LOGGER.warn("无法读取旧版黄金树的实际边界指纹", failure);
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

    private static double boundaryError(ServerLevel level, Manifest manifest, SanctuaryLayout candidate, double bestError) {
        double error = 0.0;
        // 平方误差只增不减，达到现有最优值即可返回，平分时保留先遍历到的中心。
        for (int sample = 0; sample < 32 && error < bestError; sample++) {
            int[] offset = manifest.boundaryOffset(sample);
            int blockX = candidate.centerX() + offset[0];
            int blockZ = candidate.centerZ() + offset[1];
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
        Path worldRoot = level.getServer().getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
        Path wal = worldRoot.resolve(WAL_FILE);
        Path markerPath = worldRoot.resolve(MARKER_FILE);
        SnapshotPublication.World world = new SnapshotPublication.World(
            WAL_FILE, level.getSeed(), layout.centerX(), layout.centerZ()
        );
        // 正常存档直接沿用 SavedData。若标记已落盘而 SavedData 尚未保存，恢复提交状态即可。
        if (!data.snapshotInjected() || Files.exists(wal)) {
            try {
                if (Files.isRegularFile(markerPath, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                    Marker marker = GSON.fromJson(Files.readString(markerPath), Marker.class);
                    if (marker != null && FORMAT.equals(marker.format()) && world.equals(marker.world())
                            && marker.transaction() != null && marker.regions() > 0) {
                        if (!data.snapshotInjected()) data.markSnapshotInjected(FORMAT);
                        finishPublication(wal, world, marker.transaction());
                    } else if (!data.snapshotInjected()) {
                        LOGGER.warn("保留已有的巨构安装标记，跳过写入 {}", markerPath);
                        return Result.EXISTING_WORLD;
                    }
                }
            } catch (Exception exception) {
                LOGGER.warn("巨构安装标记读取失败，保留现场 {}", markerPath, exception);
                if (!data.snapshotInjected()) return Result.FAILED;
            }
        }
        if (data.snapshotInjected()) return Result.ALREADY_INJECTED;
        if (!newWorld && !Files.isRegularFile(wal)) return Result.EXISTING_WORLD;
        Path snapshot = FabricLoader.getInstance().getConfigDir()
            .resolve(CONFIG_DIRECTORY).resolve(ACTIVE_DIRECTORY);
        Path manifestPath = snapshot.resolve(MANIFEST_FILE);
        if (!Files.isRegularFile(manifestPath)) {
            LOGGER.warn("圣名之城快照缺失，跳过城市及专属群系 {}", snapshot);
            return Result.SNAPSHOT_MISSING;
        }
        try {
            // 在校验和改写之前登记新世界。以后只允许同模组、同种子和同一布局的在途事务重试。
            SnapshotPublication publication = SnapshotPublication.begin(wal, world, newWorld);
            var input = SnapshotPublication.readManifest(manifestPath);
            Manifest manifest = GSON.fromJson(input.json(), Manifest.class);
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
                targets.add(new RegionTarget(source, destination));
            }
            long started = System.nanoTime();
            List<Path> destinations = targets.stream().map(RegionTarget::destination).toList();
            if (!publication.resume(destinations, input.sha256())) {
                List<RegionTarget> staged = targets.stream()
                    .map(target -> new RegionTarget(target.source(), publication.staged(target.destination())))
                    .toList();
                Map<String, String> hashes = new ConcurrentHashMap<>();
                SnapshotProgress.count("搬迁地形区域", 0, staged.size());
                RewriteSummary rewrite = rewriteRegions(
                    staged, offsetChunksX, offsetChunksZ, manifest.data_version, hashes
                );
                publication.prepared(input.sha256(), rewrite.chunks(), hashes);
            }
            SnapshotProgress.stage("提交地形区域");
            publication.publish(destinations);
            long chunks = publication.chunks();
            Marker marker = new Marker(
                FORMAT, layout.centerX(), layout.centerZ(), manifest.core_radius,
                manifest.transition_outer_radius, targets.size(), chunks,
                Instant.now().toString(), world, publication.transaction()
            );
            // 这里是地形提交点。后续清理和远景导入失败均不回滚已交付的世界。
            SnapshotPublication.writeAtomic(markerPath, GSON.toJson(marker), false);
            data.markSnapshotInjected(FORMAT);
            finishPublication(wal, world, publication.transaction());
            optionalVoxy(() -> {
                if (VoxyLodSnapshotInstaller.injectionDisabled()) {
                    SnapshotProgress.voxyResult(VoxyLodSnapshotInstaller.Result.DISABLED);
                    System.setProperty(VOXY_IMPORT_STATE_PROPERTY, "disabled");
                    LOGGER.info("圣名城已暂停 Voxy 远景直写与 MCA 批量导入，地形快照正常加载。");
                } else {
                    SnapshotProgress.stage("地形已就绪，等待远景");
                    data.deferVoxyImport(() -> optionalVoxy(() -> installVoxy(level, layout, snapshot, worldRoot, targets)));
                }
            });
            double seconds = (System.nanoTime() - started) / 1_000_000_000.0;
            LOGGER.info(
                "Sanctuary of the Holy Name snapshot injection complete before player entry: center=({}, {}), regions={}, chunks={}, seconds={}.",
                layout.centerX(), layout.centerZ(), targets.size(), chunks, String.format("%.2f", seconds)
            );
            return Result.INJECTED;
        } catch (java.nio.file.FileAlreadyExistsException exception) {
            LOGGER.warn("巨构目标已被占用，保留现有区块 {}", exception.getFile());
            return Result.TARGET_OCCUPIED;
        } catch (Exception exception) {
            LOGGER.error("巨构安装未完成，保留安装记录及现有区块 {}", wal, exception);
            return Result.FAILED;
        }
    }

    static boolean hasPublishedRegion(ServerLevel level, SanctuaryLayout layout) {
        Path wal = level.getServer().getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().resolve(WAL_FILE);
        try {
            return SnapshotPublication.hasPublishedRegion(wal, new SnapshotPublication.World(
                    WAL_FILE, level.getSeed(), layout.centerX(), layout.centerZ()));
        } catch (Exception error) {
            LOGGER.warn("无法确认圣名之城是否有已交付的区域，保留安装记录 {}", wal, error);
            return false;
        }
    }

    private static void finishPublication(Path wal, SnapshotPublication.World world, UUID transaction) {
        try {
            SnapshotPublication.finish(wal, world, transaction);
        } catch (Exception exception) {
            LOGGER.warn("地形已提交，安装记录将在下次加载时继续清理 {}", wal, exception);
        }
    }

    private static void optionalVoxy(Runnable task) {
        try {
            task.run();
        } catch (Exception | LinkageError exception) {
            SnapshotProgress.voxyResult(VoxyLodSnapshotInstaller.Result.FAILED);
            LOGGER.warn("地形已提交，Voxy 可选远景导入失败", exception);
        }
    }

    private static void installVoxy(ServerLevel level, SanctuaryLayout layout, Path snapshot,
                                    Path worldRoot, List<RegionTarget> targets) {
        SnapshotProgress.stage("准备 Voxy 远景");
        var result = VoxyLodSnapshotInstaller.install(level, layout, snapshot, worldRoot);
        SnapshotProgress.voxyResult(result);
        if (result.fallbackImporterRecommended()) {
            prepareVoxyImport(worldRoot, targets);
        } else if (result.installed()) {
            LOGGER.info("圣名城 Voxy 远景已在主世界加载阶段写入。");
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
            SnapshotProgress.voxyStatus("等待 MCA 远景导入");
            LOGGER.info("Prepared {} hard-linked Region files for Voxy loading-screen import.", targets.size());
        } catch (Exception exception) {
            System.setProperty(VOXY_IMPORT_STATE_PROPERTY, "failed");
            SnapshotProgress.voxyStatus("远景转交失败");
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
            Set<RegionCoordinate> coordinates = new java.util.HashSet<>();
            for (RegionEntry entry : manifest.region_files) {
                RegionCoordinate actual = RegionCoordinate.parse(entry.name);
                if (!coordinates.add(actual) || (entry.region_x != null && actual.x() != entry.region_x)
                        || (entry.region_z != null && actual.z() != entry.region_z)) {
                    throw new IOException("重复或不匹配的区域坐标 " + entry.name);
                }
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

    static RewriteSummary rewriteRegions(List<RegionTarget> targets, int offsetChunksX, int offsetChunksZ,
                                         int dataVersion, Map<String, String> hashes)
            throws IOException, NoSuchAlgorithmException {
        boolean directCopy = offsetChunksX == 0 && offsetChunksZ == 0;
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
                    RegionSource source = target.source();
                    if (!directCopy) {
                        if (source.bytes() >= 0) source.verifySize(Files.size(source.path()));
                        if (source.hasDigest()) source.verifyDigest(SnapshotPublication.digest(source.path()));
                    }
                    long verifyNanos = System.nanoTime() - verifyStarted;
                    RegionCoordinate coordinate = RegionCoordinate.parse(source.path().getFileName().toString());
                    Path output = target.destination();
                    McaRegionRelocator.Result result = McaRegionRelocator.relocate(
                        source.path(), output, coordinate.x(), coordinate.z(),
                        offsetChunksX, offsetChunksZ, dataVersion
                    );
                    // 直拷复用发布摘要。旧清单缺少摘要时，逐块验证暂存文件再登记。
                    long outputStarted = System.nanoTime();
                    String digest = source.verifyStaged(result, coordinate, dataVersion);
                    verifyNanos += System.nanoTime() - outputStarted;
                    hashes.put(output.getFileName().toString(), digest);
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
                SnapshotProgress.count("搬迁地形区域", completed, targets.size());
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
        private int[][] boundary_offsets;

        // 圆周可能落在未保存的边界区块上，V2 记录真正用于量高的列。
        private int[] boundaryOffset(int sample) {
            if (boundary_offsets != null) return boundary_offsets[sample];
            double angle = sample * Math.PI * 2.0 / 32.0;
            return new int[]{(int) Math.round(Math.cos(angle) * transition_outer_radius),
                             (int) Math.round(Math.sin(angle) * transition_outer_radius)};
        }
        private List<RegionEntry> region_files = List.of();
    }

    private static final class RegionEntry {
        private Integer region_x;
        private Integer region_z;
        private String name;
        // 仅列文件名的旧清单与扫描目录共用 -1，显式写入的长度仍须核对。
        private long bytes = -1L;
        private String sha256;
    }

    record RegionSource(Path path, long bytes, String sha256) {
        boolean hasDigest() {
            return sha256 != null && !sha256.isBlank();
        }

        void verifySize(long actual) throws IOException {
            if (bytes >= 0 && bytes != actual) {
                throw new IOException("Sanctuary of the Holy Name Region size mismatch: " + path);
            }
        }

        String verifyStaged(McaRegionRelocator.Result result, RegionCoordinate coordinate, int dataVersion)
                throws IOException, NoSuchAlgorithmException {
            Path output = result.destination();
            try {
                if (result.copied()) verifySize(result.outputBytes());
                String digest = SnapshotPublication.digest(output);
                if (result.copied()) {
                    if (hasDigest()) {
                        verifyDigest(digest);
                    } else {
                        var checked = McaRegionRelocator.validate(output, coordinate.x(), coordinate.z(), dataVersion);
                        if (checked.chunks() != result.chunks()) throw new IOException("暂存区块数量变化 " + output);
                    }
                }
                return digest;
            } catch (IOException | NoSuchAlgorithmException failure) {
                // 仅撤回本任务刚生成且未登记的文件，保留原始校验错误。
                try {
                    Files.deleteIfExists(output);
                } catch (IOException cleanup) {
                    failure.addSuppressed(cleanup);
                }
                throw failure;
            }
        }

        void verifyDigest(String actual) throws IOException {
            if (!actual.equalsIgnoreCase(sha256)) {
                throw new IOException("Sanctuary of the Holy Name Region SHA-256 mismatch: " + path);
            }
        }
    }

    record RegionTarget(RegionSource source, Path destination) {
    }

    private record RegionRewriteResult(McaRegionRelocator.Result result, long verifyNanos) {
    }

    record RewriteSummary(long chunks, long sourceBytes, long outputBytes, long rawBytes,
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
                          int regions, long chunks, String installedAt,
                          SnapshotPublication.World world, UUID transaction) {
    }
}
