package local.plaincraft.erdtreesanctuary.mixin;

import java.util.LinkedHashSet;
import java.util.Set;
import local.plaincraft.erdtreesanctuary.SanctuaryRuntime;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 把圣域群系加入主世界 BiomeSource 的可用群系集合。
 *
 * <h2>🔴 0.7.13 修复：必须做维度隔离</h2>
 *
 * <p><b>缺陷（0.7.12 及以前）</b>：原实现只判断
 * {@code this instanceof MultiNoiseBiomeSource} 就注入，而这个类在 1.21.1
 * <b>同时服务主世界、下界、末地</b>，于是下界的 {@code possibleBiomes()}
 * 也被塞进了 4 个圣域群系（它们是主世界注册表里的群系，在下界没有任何
 * 气候参数与 SurfaceRule）。</p>
 *
 * <p><b>后果（真机实证）</b>：{@code NoiseBasedChunkGenerator#buildSurface} 会调用
 * {@code biomeSource.possibleBiomes()} 并对其结果做 {@code retainAll}，
 * 用于决定本区块适用哪些地表/特征规则。被污染的集合让下界区块匹配不到有效规则，
 * 表现为：<b>地形（netherrack / *_nylium / soul_sand 等）正常生成，但特征阶段
 * 全部跳过</b> —— 下界没有任何原木、菌类、萤石、植被，区块仍是
 * {@code status=minecraft:full}。这不是渲染问题，是 worldgen 数据缺失。</p>
 *
 * <p><b>修法</b>：{@code possibleBiomes()} 是无参方法，拿不到 {@code Climate.Sampler}，
 * 无法像 {@code getNoiseBiome} 那样按 sampler 隔离。因此改为查
 * {@link SanctuaryRuntime#isOverworldSource}：该集合由
 * {@code GoldenErdtreeSanctuaryMod} 在 {@code ServerWorldEvents.LOAD}
 * （已按 {@code Level.OVERWORLD} 过滤）里登记，按实例身份区分维度。
 * 采用<b>白名单</b>语义 —— 未登记的一律不注入，确保非主世界维度永不被污染。</p>
 */
@Mixin(BiomeSource.class)
public abstract class BiomeSourceMixin {
    @Inject(method = "possibleBiomes", at = @At("RETURN"), cancellable = true)
    private void plaincraft$includeSanctuaryBiomes(CallbackInfoReturnable<Set<Holder<Biome>>> callback) {
        if (!((Object)this instanceof MultiNoiseBiomeSource)) return;
        // 0.7.13：只对主世界的 BiomeSource 注入，避免污染下界/末地的群系集合。
        if (!SanctuaryRuntime.isOverworldSource((BiomeSource) (Object) this)) return;
        Set<Holder<Biome>> sanctuary = SanctuaryRuntime.biomes();
        if (sanctuary.isEmpty()) return;
        Set<Holder<Biome>> biomes = new LinkedHashSet<>(callback.getReturnValue());
        biomes.addAll(sanctuary);
        callback.setReturnValue(Set.copyOf(biomes));
    }
}
