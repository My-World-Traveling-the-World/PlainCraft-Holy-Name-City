package local.plaincraft.erdtreesanctuary.mixin;

import local.plaincraft.erdtreesanctuary.SanctuaryBiomeWriter;
import local.plaincraft.erdtreesanctuary.SanctuaryRuntime;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在放特征之前把圣名之城范围内的群系再写一遍。
 *
 * <h2>本注入为什么还在</h2>
 *
 * <p>群系写入是<b>快照之外唯一还需要动世界的部分</b>：MCA 快照里带的是黄金树圣域的群系，
 * 而圣名之城用自己注册的 4 个群系覆盖圆形范围，好让生物群系/植被表现由
 * {@link SanctuaryRuntime.Context#biomeAt} 决定。{@link SanctuaryBiomeWriter} 只依赖
 * 「这一区块在不在范围内」与「某一列该是哪个群系」，与地形形状完全解耦，因此地形删除后
 * 它照常工作。</p>
 *
 * <h2>0.1.0 删掉了什么</h2>
 *
 * <p>原来这个 Mixin 有 <b>两个</b> 注入：HEAD 里除了写群系，还调
 * {@code SanctuaryTerrainFinalizer.apply}；TAIL 里调 {@code SanctuaryTerrainFinalizer.sealHydrology}
 * 与 {@code SanctuaryFinalDecorator.decorate}，把程序化地形削平、封水、撒树撒花。地形改为
 * 全部来自快照后，这三步都不再需要（真跑起来反而会覆盖快照地形），故 TAIL 注入整体移除，
 * HEAD 只保留 {@link SanctuaryBiomeWriter}。</p>
 *
 * <p>同一批里也删掉了 {@code NoiseBasedChunkGeneratorMixin}：它唯一的作用是在
 * {@code buildSurface} 阶段按布局抬升/削平地表并补地基，纯粹服务程序化地形；
 * 保留它会让惰性布局下的「影响范围」覆盖整个 2600 半径，在没有快照数据的世界里
 * 把海洋列填成石头。删掉它并在 {@code plaincraft_erdtree_sanctuary.mixins.json}
 * 里同步移除条目。</p>
 */
@Mixin(ChunkGenerator.class)
public abstract class ChunkGeneratorMixin {
    private static final Logger PLAINCRAFT_LOGGER = LoggerFactory.getLogger("plaincraft_erdtree_sanctuary/biome");
    private static final AtomicBoolean PLAINCRAFT_LOGGED_LEVEL_TYPE = new AtomicBoolean();

    @Inject(method = "applyBiomeDecoration", at = @At("HEAD"))
    private void plaincraft$restoreSanctuaryBiomeBeforeFeatures(WorldGenLevel level, ChunkAccess chunk,
                                                                 StructureManager structures, CallbackInfo callback) {
        if (plaincraft$context(level) != null) {
            SanctuaryBiomeWriter.apply(chunk, level.getLevel().getChunkSource().randomState().sampler());
        }
    }

    private static SanctuaryRuntime.Context plaincraft$context(WorldGenLevel level) {
        if (level.getLevel().dimension() != Level.OVERWORLD) return null;
        SanctuaryRuntime.Context context = SanctuaryRuntime.get(
            level.getLevel().getChunkSource().randomState().sampler()
        );
        if (context != null && PLAINCRAFT_LOGGED_LEVEL_TYPE.compareAndSet(false, true)) {
            PLAINCRAFT_LOGGER.info("Sanctuary biome injection active through worldgen level implementation {}.",
                level.getClass().getName());
        }
        return context;
    }
}
