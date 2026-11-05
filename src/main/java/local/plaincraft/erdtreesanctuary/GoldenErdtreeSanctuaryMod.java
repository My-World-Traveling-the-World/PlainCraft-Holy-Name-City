package local.plaincraft.erdtreesanctuary;

import com.mojang.brigadier.Command;
import local.plaincraft.erdtreesapling.ErdtreeGenerationManager;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerWorldEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.particle.v1.FabricParticleTypes;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.Registry;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.util.datafix.DataFixTypes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

public final class GoldenErdtreeSanctuaryMod implements ModInitializer {
    public static final String MOD_ID = "plaincraft_erdtree_sanctuary";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    public static final ResourceKey<Biome> SANCTUARY_BIOME = ResourceKey.create(
        Registries.BIOME, ResourceLocation.fromNamespaceAndPath(MOD_ID, "erdtree_sanctuary")
    );
    public static final ResourceKey<Biome> SANCTUARY_CORE_BIOME = ResourceKey.create(
        Registries.BIOME, ResourceLocation.fromNamespaceAndPath(MOD_ID, "erdtree_sanctuary_core")
    );
    public static final ResourceKey<Biome> SANCTUARY_OUTER_BIOME = ResourceKey.create(
        Registries.BIOME, ResourceLocation.fromNamespaceAndPath(MOD_ID, "erdtree_sanctuary_outer")
    );
    public static final ResourceKey<Biome> SANCTUARY_TRANSITION_BIOME = ResourceKey.create(
        Registries.BIOME, ResourceLocation.fromNamespaceAndPath(MOD_ID, "erdtree_sanctuary_transition")
    );
    public static final SimpleParticleType GOLD_LEAF = particle("gold_leaf");
    public static final SimpleParticleType WHITE_GOLD_MOTE = particle("white_gold_mote");
    public static final SimpleParticleType GOLD_SPARK = particle("gold_spark");
    public static final SimpleParticleType GOLD_WISP = particle("gold_wisp");
    private static final SavedData.Factory<SanctuarySavedData> DATA_FACTORY =
        new SavedData.Factory<>(SanctuarySavedData::create, SanctuarySavedData::load, DataFixTypes.LEVEL);

    @Override
    public void onInitialize() {
        PayloadTypeRegistry.playS2C().register(SanctuarySnapshotPayload.TYPE, SanctuarySnapshotPayload.CODEC);
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            ServerLevel overworld = server.overworld();
            SanctuarySavedData data = data(overworld);
            SanctuaryLayout layout = data.layout();
            VoxyLodSnapshotInstaller.SnapshotMetadata metadata = VoxyLodSnapshotInstaller.snapshotMetadata();
            SanctuarySnapshotPayload payload = new SanctuarySnapshotPayload(
                SanctuarySnapshotPayload.PROTOCOL,
                data.snapshotInjected() && metadata.available(),
                Level.OVERWORLD.location().toString(),
                layout.centerX(),
                layout.centerZ(),
                metadata.format(),
                metadata.identityHash()
            );
            if (ServerPlayNetworking.canSend(handler.player, SanctuarySnapshotPayload.TYPE)) {
                ServerPlayNetworking.send(handler.player, payload);
                LOGGER.info(
                    "Sent Golden Erdtree snapshot metadata to {}: injected={}, center=({}, {}), hash={}.",
                    handler.player.getGameProfile().getName(), payload.snapshotInjected(),
                    payload.centerX(), payload.centerZ(), abbreviated(payload.snapshotHash())
                );
            }
        });
        ServerWorldEvents.LOAD.register((server, level) -> {
            if (level.dimension() != Level.OVERWORLD) return;
            // 0.7.13：登记主世界 BiomeSource，供 BiomeSourceMixin#possibleBiomes 做维度隔离。
            // 必须在任何区块生成之前完成，因此放在本回调最前面。
            SanctuaryRuntime.markOverworldSource(
                level.getChunkSource().getGenerator().getBiomeSource());
            SanctuarySavedData data = data(level);
            boolean newWorld = !data.initialized();
            var sampler = level.getChunkSource().randomState().sampler();
            SanctuaryLayout selected = newWorld ? ErdtreeSnapshotInstaller.selectLayout(level) : null;
            SanctuaryLayout layout = selected == null
                ? data.initialize(level.getSeed(), sampler)
                : data.initializeSelected(level.getSeed(), selected);
            ErdtreeSnapshotInstaller.Result snapshot = ErdtreeSnapshotInstaller.install(level, data, layout, newWorld);
            SanctuaryExternalHydrology externalHydrology = data.externalHydrology(level, layout);
            var biomes = level.registryAccess().registryOrThrow(Registries.BIOME);
            SanctuaryRuntime.register(sampler, layout,
                biomes.getHolderOrThrow(SANCTUARY_CORE_BIOME),
                biomes.getHolderOrThrow(SANCTUARY_BIOME),
                biomes.getHolderOrThrow(SANCTUARY_OUTER_BIOME),
                biomes.getHolderOrThrow(SANCTUARY_TRANSITION_BIOME),
                externalHydrology);
            if (!snapshot.injected() && data.lazyTreeMode()) {
                activateLazyTree(level, data, layout);
            }
        });
        ServerWorldEvents.UNLOAD.register((server, level) -> {
            if (level.dimension() == Level.OVERWORLD) {
                SanctuaryRuntime.unmarkOverworldSource(
                    level.getChunkSource().getGenerator().getBiomeSource());
                SanctuaryRuntime.unregister(level.getChunkSource().randomState().sampler());
            }
        });
        ServerChunkEvents.CHUNK_LOAD.register((level, chunk) -> {
            if (level.dimension() == Level.OVERWORLD) {
                SanctuaryBiomeWriter.apply(chunk, level.getChunkSource().randomState().sampler());
            }
        });
        ServerTickEvents.END_WORLD_TICK.register(this::tickWorld);
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> dispatcher.register(
            Commands.literal("erdtree").then(Commands.literal("sanctuary")
                .then(Commands.literal("locate")
                    .requires(source -> source.hasPermission(2))
                    .executes(context -> {
                        try {
                            ServerLevel level = context.getSource().getLevel();
                            if (level == null) level = context.getSource().getServer().overworld();
                            SanctuaryLayout layout = data(level).initialize(level.getSeed());
                            context.getSource().sendSuccess(() -> Component.literal(
                                "圣名之城中心: X=" + layout.centerX() + " Z=" + layout.centerZ()
                            ), false);
                            return Command.SINGLE_SUCCESS;
                        } catch (RuntimeException exception) {
                            LOGGER.error("Failed to locate the Golden Erdtree sanctuary", exception);
                            context.getSource().sendFailure(Component.literal("圣名之城定位失败，请查看日志。"));
                            return 0;
                        }
                    }))
                .then(Commands.literal("particles")
                    .executes(context -> {
                        ServerPlayer player = context.getSource().getPlayerOrException();
                        ParticleQuality quality = data(context.getSource().getLevel()).particleQuality(player.getUUID());
                        context.getSource().sendSuccess(() -> Component.literal("圣名之城粒子画质: " + quality.name()), false);
                        return Command.SINGLE_SUCCESS;
                    })
                    .then(qualityCommand("off", ParticleQuality.OFF))
                    .then(qualityCommand("low", ParticleQuality.LOW))
                    .then(qualityCommand("medium", ParticleQuality.MEDIUM))
                    .then(qualityCommand("high", ParticleQuality.HIGH))
                    .then(qualityCommand("cinematic", ParticleQuality.CINEMATIC))))
        ));
    }

    private static String abbreviated(String value) {
        return value == null || value.length() <= 12 ? String.valueOf(value) : value.substring(0, 12);
    }

    private void tickWorld(ServerLevel level) {
        if (level.dimension() != Level.OVERWORLD) return;
        SanctuarySavedData worldData = data(level);
        spawnSanctuaryParticles(level, worldData);
        if (level.getGameTime() % 160 == 0) {
            playSanctuaryAmbience(level);
        }
        if (worldData.lazyTreeMode()) {
            if (!worldData.treeStarted() && level.getGameTime() % 1200 == 0) {
                activateLazyTree(level, worldData, worldData.initialize(level.getSeed()));
            }
            return;
        }
        if (level.getGameTime() % 100 != 0) return;
        if (worldData.treeStarted()) return;
        SanctuaryLayout layout = worldData.initialize(level.getSeed());
        BlockPos center = new BlockPos(layout.centerX(), 0, layout.centerZ());
        if (!level.hasChunkAt(center)) return;
        int surfaceY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, layout.centerX(), layout.centerZ());
        BlockPos origin = new BlockPos(layout.centerX(), surfaceY, layout.centerZ());
        UUID automaticOwner = UUID.nameUUIDFromBytes((MOD_ID + ":" + level.getSeed()).getBytes(StandardCharsets.UTF_8));
        if (ErdtreeGenerationManager.start(level, origin, automaticOwner) == ErdtreeGenerationManager.StartResult.STARTED) {
            worldData.markTreeStarted();
        }
    }

    private void activateLazyTree(ServerLevel level, SanctuarySavedData worldData, SanctuaryLayout layout) {
        int originalSurfaceY = level.getChunkSource().getGenerator().getBaseHeight(
            layout.centerX(), layout.centerZ(), Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
            level, level.getChunkSource().randomState()
        );
        int surfaceY = layout.targetSurfaceTop(
            layout.centerX(), layout.centerZ(), level.getSeaLevel(), originalSurfaceY - 1
        ) + 1;
        BlockPos origin = new BlockPos(layout.centerX(), surfaceY, layout.centerZ());
        UUID automaticOwner = UUID.nameUUIDFromBytes((MOD_ID + ":" + level.getSeed()).getBytes(StandardCharsets.UTF_8));
        ErdtreeGenerationManager.LazyStartResult result = ErdtreeGenerationManager.activateLazy(level, origin, automaticOwner);
        if (result == ErdtreeGenerationManager.LazyStartResult.STARTED
            || result == ErdtreeGenerationManager.LazyStartResult.RESUMED
            || result == ErdtreeGenerationManager.LazyStartResult.ALREADY_ACTIVE) {
            worldData.markTreeStarted();
            LOGGER.info("Golden Erdtree lazy chunk generation active at {}, {}, {} ({})",
                origin.getX(), origin.getY(), origin.getZ(), result);
        } else {
            LOGGER.warn("Unable to activate Golden Erdtree lazy chunk generation at {}, {}, {}: {}",
                origin.getX(), origin.getY(), origin.getZ(), result);
        }
    }

    private void spawnSanctuaryParticles(ServerLevel level, SanctuarySavedData worldData) {
        SanctuaryLayout layout = data(level).initialize(level.getSeed());
        RandomSource random = level.random;
        for (ServerPlayer player : level.players()) {
            ParticleQuality quality = worldData.particleQuality(player.getUUID());
            if (quality == ParticleQuality.OFF || level.getGameTime() % quality.interval() != 0) continue;
            BlockPos playerPos = player.blockPosition();
            if (!layout.contains(playerPos.getX(), playerPos.getZ())) {
                continue;
            }
            double dx = player.getX() - layout.centerX();
            double dz = player.getZ() - layout.centerZ();
            double centerDistance = Math.sqrt(dx * dx + dz * dz);
            double guideX = centerDistance > 1.0 ? -dx / centerDistance * 0.018 : 0.0;
            double guideZ = centerDistance > 1.0 ? -dz / centerDistance * 0.018 : 0.0;
            int budget = quality.budget() + (centerDistance < 1300.0 ? quality.budget() / 2 : 0);
            for (int index = 0; index < budget; index++) {
                double x = player.getX() + random.nextDouble() * 52.0 - 26.0;
                double z = player.getZ() + random.nextDouble() * 52.0 - 26.0;
                double y = player.getY() + 4.0 + random.nextDouble() * 28.0;
                double curlX = guideX + (random.nextDouble() - 0.5) * 0.018;
                double curlZ = guideZ + (random.nextDouble() - 0.5) * 0.018;
                if (index % 4 == 0) {
                    sendParticle(level, player, GOLD_LEAF, x, y + 12.0, z, curlX, -0.018, curlZ);
                } else if (index % 4 == 1) {
                    sendParticle(level, player, WHITE_GOLD_MOTE, x, y, z, curlX * 0.45, 0.002, curlZ * 0.45);
                } else if (index % 4 == 2 && centerDistance < 2000.0) {
                    sendParticle(level, player, GOLD_SPARK, x, y - 2.0, z, curlX * 0.35, 0.024, curlZ * 0.35);
                } else {
                    sendParticle(level, player, GOLD_WISP, x, y + 5.0, z, curlX * 1.3, 0.004, curlZ * 1.3);
                }
            }
            if (centerDistance < 1000.0 && random.nextInt(4) == 0) {
                level.sendParticles(player, ParticleTypes.TOTEM_OF_UNDYING, true,
                    player.getX(), player.getY() + 14.0, player.getZ(), 5, 16.0, 18.0, 16.0, 0.02);
            }
        }
    }

    private void playSanctuaryAmbience(ServerLevel level) {
        SanctuaryLayout layout = data(level).initialize(level.getSeed());
        for (ServerPlayer player : level.players()) {
            BlockPos position = player.blockPosition();
            if (!layout.contains(position.getX(), position.getZ())) continue;
            level.playSound(null, position, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.AMBIENT, 0.22F,
                0.65F + level.random.nextFloat() * 0.3F);
            if (level.random.nextInt(5) == 0) {
                level.playSound(null, position.above(12), SoundEvents.BEACON_AMBIENT, SoundSource.AMBIENT, 0.12F, 0.72F);
            }
        }
    }

    private static void sendParticle(ServerLevel level, ServerPlayer player, SimpleParticleType type,
                                     double x, double y, double z, double velocityX, double velocityY, double velocityZ) {
        level.sendParticles(player, type, true, x, y, z, 0, velocityX, velocityY, velocityZ, 1.0);
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<net.minecraft.commands.CommandSourceStack>
    qualityCommand(String name, ParticleQuality quality) {
        return Commands.literal(name).executes(context -> {
            ServerPlayer player = context.getSource().getPlayerOrException();
            SanctuarySavedData data = data(context.getSource().getLevel());
            data.setParticleQuality(player.getUUID(), quality);
            context.getSource().sendSuccess(() -> Component.literal("你的圣名之城粒子画质已设为: " + quality.name()), false);
            return Command.SINGLE_SUCCESS;
        });
    }

    public static SanctuarySavedData data(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(DATA_FACTORY, SanctuarySavedData.ID);
    }

    private static SimpleParticleType particle(String path) {
        return Registry.register(BuiltInRegistries.PARTICLE_TYPE,
            ResourceLocation.fromNamespaceAndPath(MOD_ID, path), FabricParticleTypes.simple());
    }
}
