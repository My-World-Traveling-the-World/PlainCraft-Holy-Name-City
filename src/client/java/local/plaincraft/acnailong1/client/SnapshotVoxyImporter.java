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
        if (client.getSingleplayerServer() != null) {
            startSingleplayer(client);
        } else {
            startMultiplayer(client);
        }
    }

    static void onServerSnapshot(Minecraft client, SanctuarySnapshotPayload payload) {
        if (client.getSingleplayerServer() != null) {
            return;
        }
        serverSnapshot = payload;
        startMultiplayer(client);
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
        VoxySnapshotImportGate.setActive(true);
        try {
            setImportState("active");
            client.setScreen(new SnapshotVoxyImportScreen());
            shutdownVoxyRenderer(client);
            Thread worker = new Thread(() -> {
                try {
                    MultiplayerVoxySnapshotImporter.importSnapshot(
                        client,
                        world,
                        payload,
                        () -> SESSION.get() == session && client.level == world
                    );
                    setImportState("completed");
                } catch (MultiplayerVoxySnapshotImporter.AlreadyImportedException exception) {
                    setImportState("completed");
                    LOGGER.info("Sanctuary of the Holy Name multiplayer Voxy snapshot already matches this world; import skipped.");
                } catch (Throwable throwable) {
                    setImportState("failed");
                    LOGGER.error("Sanctuary of the Holy Name multiplayer Voxy snapshot import failed; retry marker retained.", throwable);
                } finally {
                    client.execute(() -> finish(client, world, true));
                }
            }, "Golden-Erdtree-Multiplayer-Voxy-Import");
            worker.setDaemon(true);
            worker.start();
        } catch (Throwable startFailure) {
            // The VSS hold must never outlive the import attempt. `finish()` is the only
            // other place that clears it, and it runs from the worker's finally block —
            // so a throw between setActive(true) and worker.start() would leak the hold
            // until VSS's own MAX_HOLD_MILLIS (60 s) expiry. Release it here instead of
            // relying on that self-heal: while held, no LOD is declared or decoded.
            VoxySnapshotImportGate.setActive(false);
            RUNNING.set(false);
            setImportState("failed");
            LOGGER.error(
                "Sanctuary of the Holy Name multiplayer Voxy snapshot import could not be started; "
                    + "VSS LOD hold released and retry marker retained.",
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
        setImportState("active");
        client.setScreen(new SnapshotVoxyImportScreen());
        Thread worker = new Thread(
            () -> importSingleplayerSnapshot(client, world, server, directory, pending),
            "Golden-Erdtree-Voxy-Import"
        );
        worker.setDaemon(true);
        worker.start();
    }

    private static void importSingleplayerSnapshot(Minecraft client, ClientLevel world, MinecraftServer server,
                                                   Path directory, Path pending) {
        AtomicReference<Object> importerReference = new AtomicReference<>();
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
                    Object importer = constructor.newInstance(engine, world, serviceManager, limiter);
                    importerReference.set(importer);
                    method(importerClass, "importRegionDirectoryAsync", 1).invoke(importer, directory.toFile());
                    return importer;
                } catch (ReflectiveOperationException exception) {
                    throw new RuntimeException(exception);
                }
            };
            boolean started = (boolean) method(importManager.getClass(), "makeAndRunIfNone", 2)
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
                if (client.level != world || client.getSingleplayerServer() != server) {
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
            cleanup(directory, pending);
            setImportState("completed");
            LOGGER.info("Sanctuary of the Holy Name Voxy snapshot import completed and pending marker removed.");
        } catch (Throwable throwable) {
            setImportState("failed");
            LOGGER.error("Sanctuary of the Holy Name Voxy loading-screen import failed; pending marker retained for retry.", throwable);
        } finally {
            shutdownSingleplayerImporter(importerReference.get());
            client.execute(() -> finish(client, world, false));
        }
    }

    private static void shutdownSingleplayerImporter(Object importer) {
        if (importer == null) {
            return;
        }
        try {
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
        if (client.level == world) {
            if (reloadRenderer && client.levelRenderer != null) {
                client.levelRenderer.allChanged();
            }
            if (client.screen instanceof SnapshotVoxyImportScreen) {
                client.setScreen(null);
            }
        }
        VoxySnapshotImportGate.setActive(false);
        RUNNING.set(false);
        if (client.level != null && client.level != world) {
            if (client.getSingleplayerServer() != null) {
                startSingleplayer(client);
            } else if (serverSnapshot != null) {
                startMultiplayer(client);
            }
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
        Files.deleteIfExists(pending);
        try (var stream = Files.list(directory)) {
            for (Path path : stream.toList()) {
                if (!Files.isRegularFile(path)
                        || !path.getFileName().toString().matches("r\\.-?\\d+\\.-?\\d+\\.mca")) {
                    throw new IllegalStateException("Unsafe Voxy import link " + path);
                }
                Files.deleteIfExists(path);
            }
        }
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
