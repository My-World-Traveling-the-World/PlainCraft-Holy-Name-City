package local.plaincraft.acnailong1.client;

import local.plaincraft.acnailong1.ErdtreeSnapshotInstaller;
import local.plaincraft.acnailong1.SanctuarySnapshotPayload;
import local.plaincraft.acnailong1.VoxyLodSnapshotInstaller;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

final class SnapshotVoxyImporter {
    private static final Logger LOGGER = LoggerFactory.getLogger("ac_nailong_1/voxy_import");
    // 两个独立模组共用同一个导入队列。只在后台线程持锁，Voxy 的完成回调仍可获取管理器锁。
    private static final Object SINGLEPLAYER_SLOT = "local.plaincraft.voxy.singleplayer.import".intern();
    private static final AtomicBoolean RUNNING = new AtomicBoolean();
    private static final AtomicLong SESSION = new AtomicLong();
    private static volatile SanctuarySnapshotPayload serverSnapshot;
    private static volatile long processedSections;
    private static volatile long totalSections;

    private SnapshotVoxyImporter() {
    }

    static void onWorldChanged(Minecraft client) {
        SESSION.incrementAndGet();
        processedSections = 0L;
        totalSections = 0L;
        if (client.level == null) {
            serverSnapshot = null;
            return;
        }
        tryStartImport(client);
    }

    static void onServerSnapshot(Minecraft client, SanctuarySnapshotPayload payload) {
        if (client.getSingleplayerServer() != null) {
            return;
        }
        serverSnapshot = payload;
        tryStartImport(client);
    }

    private static void tryStartImport(Minecraft client) {
        // 旧档可能留有上次中断的 .pending。暂停时保留现场，跳过导入和渲染器切换。
        if (VoxyLodSnapshotInstaller.injectionDisabled()) {
            setImportState("disabled");
            return;
        }
        if (client.getSingleplayerServer() != null) {
            startSingleplayer(client);
        } else if (serverSnapshot != null) {
            startMultiplayer(client);
        }
    }

    static void onDisconnect(Minecraft client) {
        SESSION.incrementAndGet();
        serverSnapshot = null;
        processedSections = 0L;
        totalSections = 0L;
    }

    static long processedSections() {
        return processedSections;
    }

    static long totalSections() {
        return totalSections;
    }

    static void updateProgress(long processed, long total) {
        processedSections = processed;
        totalSections = total;
    }

    private static void startMultiplayer(Minecraft client) {
        ClientLevel world = client.level;
        SanctuarySnapshotPayload payload = serverSnapshot;
        if (world == null || payload == null || client.getSingleplayerServer() != null) {
            return;
        }
        if (payload.protocol() != SanctuarySnapshotPayload.PROTOCOL) {
            setImportState("failed");
            LOGGER.error("Unsupported Sanctuary of the Holy Name snapshot protocol {}.", payload.protocol());
            return;
        }
        if (!payload.snapshotInjected() || !world.dimension().location().toString().equals(payload.dimension())) {
            setImportState("none");
            return;
        }
        if (!FabricLoader.getInstance().isModLoaded("voxy")) {
            setImportState("failed");
            return;
        }
        if (!RUNNING.compareAndSet(false, true)) {
            return;
        }
        long session = SESSION.get();
        BooleanSupplier current = () -> SESSION.get() == session && client.level == world;
        try {
            setImportState("active");
            Thread worker = new Thread(() -> {
                // 两套模组的联机写库和单机回退共用队列，只有后台线程等待。
                synchronized (SINGLEPLAYER_SLOT) {
                    boolean opened = false;
                    try {
                        opened = client.submit(() -> {
                            if (!current.getAsBoolean() || VoxyLodSnapshotInstaller.injectionDisabled()) return false;
                            VoxySnapshotImportGate.setActive(true);
                            client.setScreen(new SnapshotVoxyImportScreen());
                            shutdownVoxyRenderer(client);
                            return true;
                        }).join();
                        if (!opened) return;
                        MultiplayerVoxySnapshotImporter.importSnapshot(client, world, payload, current);
                        setImportState("completed");
                    } catch (MultiplayerVoxySnapshotImporter.AlreadyImportedException exception) {
                        setImportState("completed");
                        LOGGER.info("圣名城远景与本世界一致，跳过重复导入。");
                    } catch (Throwable throwable) {
                        setImportState("failed");
                        LOGGER.error("圣名城联机远景导入失败，保留重试标记。", throwable);
                    } finally {
                        boolean reload = opened;
                        // 先排入客户端收尾，再让下一个导入任务排入界面切换。
                        client.execute(() -> finish(client, world, reload));
                    }
                }
            }, "Holy-Name-City-Multiplayer-Voxy-Import");
            worker.setDaemon(true);
            worker.start();
        } catch (Throwable startFailure) {
            RUNNING.set(false);
            setImportState("failed");
            LOGGER.error(
                "Sanctuary of the Holy Name multiplayer Voxy snapshot import could not be started; "
                    + "retry marker retained.",
                startFailure
            );
        }
    }

    private static void startSingleplayer(Minecraft client) {
        ClientLevel world = client.level;
        if (world == null || !Level.OVERWORLD.equals(world.dimension())
                || !RUNNING.compareAndSet(false, true)) {
            return;
        }
        if (!FabricLoader.getInstance().isModLoaded("voxy")) {
            setImportState("failed");
            RUNNING.set(false);
            return;
        }
        MinecraftServer server = client.getSingleplayerServer();
        if (server == null) {
            RUNNING.set(false);
            return;
        }
        Path worldRoot = server.getWorldPath(LevelResource.ROOT);
        Path directory = worldRoot.resolve(ErdtreeSnapshotInstaller.VOXY_IMPORT_DIRECTORY);
        Path pending = worldRoot.resolve(ErdtreeSnapshotInstaller.VOXY_IMPORT_PENDING);
        if (!Files.isDirectory(directory) || !Files.isRegularFile(pending)) {
            if (Files.isRegularFile(worldRoot.resolve(VoxyLodSnapshotInstaller.MARKER_FILE))) {
                setImportState("completed");
            } else {
                setImportState("none");
            }
            RUNNING.set(false);
            return;
        }
        long session = SESSION.get();
        BooleanSupplier current = () -> SESSION.get() == session && client.level == world
                && client.getSingleplayerServer() == server;
        try {
            setImportState("active");
            Thread worker = new Thread(() -> {
                try {
                    synchronized (SINGLEPLAYER_SLOT) {
                        if (!current.getAsBoolean()) return;
                        if (VoxyLodSnapshotInstaller.injectionDisabled()) {
                            setImportState("disabled");
                            return;
                        }
                        client.execute(() -> {
                            if (current.getAsBoolean()) client.setScreen(new SnapshotVoxyImportScreen());
                        });
                        importSingleplayerSnapshot(world, current, directory, pending);
                    }
                } finally {
                    client.execute(() -> finish(client, world, false));
                }
            }, "Holy-Name-City-Voxy-Import");
            worker.setDaemon(true);
            worker.start();
        } catch (RuntimeException | Error failure) {
            RUNNING.set(false);
            setImportState("failed");
            throw failure;
        }
    }

    private static void importSingleplayerSnapshot(ClientLevel world, BooleanSupplier current,
                                                   Path directory, Path pending) {
        AtomicReference<Object> importerReference = new AtomicReference<>();
        boolean started = false;
        try {
            long regionFiles;
            try (var stream = Files.list(directory)) {
                regionFiles = stream.filter(Files::isRegularFile).count();
            }
            LOGGER.info("Starting one-time Sanctuary of the Holy Name Voxy snapshot import: regions={}", regionFiles);
            ClassLoader loader = SnapshotVoxyImporter.class.getClassLoader();
            Class<?> voxyCommonClass = Class.forName("me.cortex.voxy.commonImpl.VoxyCommon", false, loader);
            Object instance = voxyCommonClass.getMethod("getInstance").invoke(null);
            if (instance == null) {
                throw new IllegalStateException("Voxy instance is not available");
            }
            Class<?> worldIdentifierClass = Class.forName("me.cortex.voxy.commonImpl.WorldIdentifier", false, loader);
            Object engine = method(worldIdentifierClass, "ofEngine", 1).invoke(null, world);
            if (engine == null) {
                throw new IllegalStateException("Voxy world engine is not available");
            }
            Object importManager = method(instance.getClass(), "getImportManager", 0).invoke(instance);
            Object serviceManager = method(instance.getClass(), "getServiceManager", 0).invoke(instance);
            BooleanSupplier limiter = (BooleanSupplier) field(instance.getClass(), "savingServiceRateLimiter").get(instance);
            Class<?> importerClass = Class.forName("me.cortex.voxy.commonImpl.importers.WorldImporter", false, loader);
            Constructor<?> constructor = constructor(importerClass, 4);
            Supplier<Object> supplier = () -> {
                try {
                    if (!current.getAsBoolean()) throw new IllegalStateException("导入前世界已关闭");
                    Object importer = constructor.newInstance(engine, world, serviceManager, limiter);
                    importerReference.set(importer);
                    method(importerClass, "importRegionDirectoryAsync", 1).invoke(importer, directory.toFile());
                    if (field(importerClass, "worker").get(importer) == null) {
                        throw new IllegalStateException("快照未创建导入线程");
                    }
                    return importer;
                } catch (ReflectiveOperationException exception) {
                    throw new RuntimeException(exception);
                }
            };
            started = (boolean) method(importManager.getClass(), "makeAndRunIfNone", 2)
                .invoke(importManager, engine, supplier);
            if (!started) {
                throw new IllegalStateException("Another Voxy import task is already active");
            }
            Object importer = importerReference.get();
            if (importer == null) {
                throw new IllegalStateException("Voxy importer factory did not return an importer");
            }
            AtomicBoolean shutdownState = (AtomicBoolean) field(importer.getClass(), "isShutdown").get(importer);
            Field workerField = field(importer.getClass(), "worker");
            Object savingService = field(instance.getClass(), "savingService").get(instance);
            Object ingestService = field(instance.getClass(), "ingestService").get(instance);
            Method savingTasks = method(savingService.getClass(), "getTaskCount", 0);
            Method ingestTasks = method(ingestService.getClass(), "getTaskCount", 0);
            int drainedSamples = 0;
            while (drainedSamples < 4) {
                if (!current.getAsBoolean()) {
                    throw new IllegalStateException("World closed before Voxy snapshot import completed");
                }
                Thread importWorker = (Thread) workerField.get(importer);
                boolean importerCompleted = shutdownState.get() && importWorker == null;
                if (!importerCompleted && importWorker != null && !importWorker.isAlive()) {
                    throw new IllegalStateException("Voxy importer worker stopped before reporting completion");
                }
                int pendingSaves = ((Number) savingTasks.invoke(savingService)).intValue();
                int pendingIngest = ((Number) ingestTasks.invoke(ingestService)).intValue();
                if (importerCompleted && pendingSaves == 0 && pendingIngest == 0) {
                    drainedSamples++;
                } else {
                    drainedSamples = 0;
                }
                Thread.sleep(500L);
            }
            if (!current.getAsBoolean()) throw new IllegalStateException("导入收尾前世界已关闭");
            cleanup(directory, pending);
            setImportState("completed");
            LOGGER.info("Sanctuary of the Holy Name Voxy snapshot import completed and pending marker removed.");
        } catch (Throwable throwable) {
            setImportState("failed");
            LOGGER.error("Sanctuary of the Holy Name Voxy loading-screen import failed; pending marker retained for retry.", throwable);
        } finally {
            shutdownSingleplayerImporter(importerReference.get(), started);
        }
    }

    private static void shutdownSingleplayerImporter(Object importer, boolean started) {
        if (importer == null) {
            return;
        }
        try {
            // Voxy 0.2.15 在 runImport 取得世界引用后才写 completionCallback，再启动线程。
            // 工厂创建成功但抢占失败时只拥有服务，调用整个导入器的 shutdown 会多释放一次世界引用。
            if (!started && field(importer.getClass(), "completionCallback").get(importer) == null) {
                Object service = field(importer.getClass(), "service").get(importer);
                method(service.getClass(), "shutdown", 0).invoke(service);
                return;
            }
            method(importer.getClass(), "shutdown", 0).invoke(importer);
        } catch (ReflectiveOperationException exception) {
            LOGGER.warn("Unable to stop the Voxy singleplayer snapshot importer cleanly.", exception);
        }
        try {
            Thread worker = (Thread) field(importer.getClass(), "worker").get(importer);
            if (worker != null && worker != Thread.currentThread()) {
                worker.join();
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            LOGGER.warn("Interrupted while waiting for the Voxy singleplayer snapshot importer to stop.", exception);
        } catch (ReflectiveOperationException exception) {
            LOGGER.warn("Unable to verify that the Voxy singleplayer snapshot importer stopped.", exception);
        }
    }

    private static void finish(Minecraft client, ClientLevel world, boolean reloadRenderer) {
        try {
            if (client.level == world) {
                if (reloadRenderer && client.levelRenderer != null) {
                    client.levelRenderer.allChanged();
                }
                if (client.screen instanceof SnapshotVoxyImportScreen) {
                    client.setScreen(null);
                }
            }
        } finally {
            VoxySnapshotImportGate.setActive(false);
            RUNNING.set(false);
        }
        if (client.level != null && client.level != world) {
            tryStartImport(client);
        }
    }

    private static void shutdownVoxyRenderer(Minecraft client) {
        if (client.levelRenderer == null) {
            return;
        }
        try {
            method(client.levelRenderer.getClass(), "voxy$shutdownRenderer", 0).invoke(client.levelRenderer);
        } catch (ReflectiveOperationException exception) {
            LOGGER.warn("Unable to suspend the Voxy renderer before snapshot import; continuing with storage coordination.", exception);
        }
    }

    private static void setImportState(String state) {
        System.setProperty(ErdtreeSnapshotInstaller.VOXY_IMPORT_STATE_PROPERTY, state);
        LOGGER.info("Sanctuary of the Holy Name Voxy snapshot import state={}", state);
    }

    private static void cleanup(Path directory, Path pending) throws Exception {
        try (var stream = Files.list(directory)) {
            var links = stream.toList();
            for (Path path : links) {
                if (!Files.isRegularFile(path)
                        || !path.getFileName().toString().matches("r\\.-?\\d+\\.-?\\d+\\.mca")) {
                    throw new IllegalStateException("Unsafe Voxy import link " + path);
                }
            }
            for (Path path : links) Files.deleteIfExists(path);
        }
        Files.deleteIfExists(pending);
        Files.deleteIfExists(directory);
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

    private static Constructor<?> constructor(Class<?> owner, int parameterCount) throws NoSuchMethodException {
        for (Constructor<?> constructor : owner.getDeclaredConstructors()) {
            if (constructor.getParameterCount() == parameterCount) {
                constructor.setAccessible(true);
                return constructor;
            }
        }
        throw new NoSuchMethodException(owner.getName() + " constructor");
    }

}
