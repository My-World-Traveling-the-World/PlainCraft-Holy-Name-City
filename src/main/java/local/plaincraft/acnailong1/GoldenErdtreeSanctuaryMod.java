package local.plaincraft.acnailong1;

import com.mojang.brigadier.Command;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerWorldEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.util.datafix.DataFixTypes;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class GoldenErdtreeSanctuaryMod implements ModInitializer {
    public static final String MOD_ID = "ac_nailong_1";
    private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    // 部分发布的地形需要保留续装位置，只有完整城市才启用群系与环境音。
    private final java.util.Map<ServerLevel, SanctuaryLayout> pending = new java.util.concurrent.ConcurrentHashMap<>();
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
    private static final SavedData.Factory<SanctuarySavedData> DATA_FACTORY =
        new SavedData.Factory<>(SanctuarySavedData::create, SanctuarySavedData::load, DataFixTypes.LEVEL);

    @Override
    public void onInitialize() {
        SnapshotProgress.register();
        // 跨模组规划只读取已注册的主世界布局。后台线程无需访问 SavedData、重选位置或加载区块。
        Function<ServerLevel, int[]> bounds = level -> {
            if (level == null || level.dimension() != Level.OVERWORLD) return null;
            var context = SanctuaryRuntime.get(level.getChunkSource().randomState().sampler());
            SanctuaryLayout layout = context == null ? pending.get(level) : context.layout();
            if (layout == null) return null;
            // 第四项表示按区块中心选入、按整块注入的 MCA 边长。
            return new int[]{layout.centerX(), layout.centerZ(), SanctuaryLayout.MAX_RADIUS, 16};
        };
        FabricLoader.getInstance().getObjectShare().put(MOD_ID + ":bounds_v1", bounds);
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
                    "Sent Sanctuary of the Holy Name snapshot metadata to {}: injected={}, center=({}, {}), hash={}.",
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
            SnapshotProgress.stage(newWorld ? "选择位置" : "检查存档");
            var sampler = level.getChunkSource().randomState().sampler();
            SanctuaryLayout selected = newWorld ? ErdtreeSnapshotInstaller.selectLayout(level) : null;
            SanctuaryLayout layout = selected == null
                ? data.initialize(level.getSeed(), sampler)
                : data.initializeSelected(level.getSeed(), selected);
            SnapshotProgress.stage("核对地形快照");
            var result = ErdtreeSnapshotInstaller.install(level, data, layout, newWorld);
            SnapshotProgress.terrainResult(result);
            pending.remove(level);
            if (!result.injected()) {
                SanctuaryRuntime.unmarkOverworldSource(level.getChunkSource().getGenerator().getBiomeSource());
                SanctuaryRuntime.unregister(sampler);
                if (ErdtreeSnapshotInstaller.hasPublishedRegion(level, layout)) {
                    pending.put(level, layout);
                    LOGGER.warn("圣名之城有已发布的区域，保留续装位置，等待安装完成。");
                }
                invalidateBiomeCache();
                return;
            }
            SanctuaryExternalHydrology externalHydrology = data.externalHydrology(level, layout);
            var biomes = level.registryAccess().registryOrThrow(Registries.BIOME);
            SanctuaryRuntime.register(sampler, layout,
                biomes.getHolderOrThrow(SANCTUARY_CORE_BIOME),
                biomes.getHolderOrThrow(SANCTUARY_BIOME),
                biomes.getHolderOrThrow(SANCTUARY_OUTER_BIOME),
                biomes.getHolderOrThrow(SANCTUARY_TRANSITION_BIOME),
                externalHydrology);
            invalidateBiomeCache();
        });
        // 两座巨构的地形保留原注册时机。远景在黄金树关闭数据库之后、首个游戏刻之前写入。
        var lodPhase = ResourceLocation.fromNamespaceAndPath(MOD_ID, "merge_voxy_snapshot");
        ServerWorldEvents.LOAD.addPhaseOrdering(Event.DEFAULT_PHASE, lodPhase);
        ServerWorldEvents.LOAD.register(lodPhase, (server, level) -> {
            if (level.dimension() == Level.OVERWORLD) data(level).finishVoxyImport();
        });
        ServerWorldEvents.UNLOAD.register((server, level) -> {
            if (level.dimension() == Level.OVERWORLD) {
                pending.remove(level);
                SanctuaryRuntime.unmarkOverworldSource(
                    level.getChunkSource().getGenerator().getBiomeSource());
                SanctuaryRuntime.unregister(level.getChunkSource().randomState().sampler());
                invalidateBiomeCache();
            }
        });
        ServerChunkEvents.CHUNK_LOAD.register((level, chunk) -> {
            if (level.dimension() == Level.OVERWORLD) {
                SanctuaryBiomeWriter.apply(chunk, level.getChunkSource().randomState().sampler());
            }
        });
        ServerTickEvents.END_WORLD_TICK.register(level -> {
            if (level.dimension() == Level.OVERWORLD && level.getGameTime() % 160 == 0) {
                playSanctuaryAmbience(level);
            }
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            // 两个模组会一起加载，城市不能注册黄金树的命令根。
            dispatcher.register(Commands.literal("holy_name_city").then(locateCommand()));
            dispatcher.register(Commands.literal(MOD_ID).then(Commands.literal("sanctuary").then(locateCommand())));
        });
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<net.minecraft.commands.CommandSourceStack>
    locateCommand() {
        return Commands.literal("locate")
            .requires(source -> source.hasPermission(2))
            .executes(context -> {
                ServerLevel level = context.getSource().getServer().overworld();
                var active = SanctuaryRuntime.get(level.getChunkSource().randomState().sampler());
                if (active == null) {
                    context.getSource().sendFailure(Component.literal("当前世界尚未安装完整的圣名之城快照。"));
                    return 0;
                }
                SanctuaryLayout layout = active.layout();
                context.getSource().sendSuccess(() -> Component.literal(
                    "圣名之城中心: X=" + layout.centerX() + " Z=" + layout.centerZ()
                ), false);
                return Command.SINGLE_SUCCESS;
            });
    }

    private static void invalidateBiomeCache() {
        Object hook = FabricLoader.getInstance().getObjectShare().get(
                "plaincraft-lithostitched-biome-optimizer:invalidate_layout_v1");
        if (hook instanceof Runnable invalidate) invalidate.run();
    }

    private static String abbreviated(String value) {
        return value == null || value.length() <= 12 ? String.valueOf(value) : value.substring(0, 12);
    }

    private void playSanctuaryAmbience(ServerLevel level) {
        var active = SanctuaryRuntime.get(level.getChunkSource().randomState().sampler());
        if (active == null) return;
        SanctuaryLayout layout = active.layout();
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

    public static SanctuarySavedData data(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(DATA_FACTORY, SanctuarySavedData.ID);
    }

}
