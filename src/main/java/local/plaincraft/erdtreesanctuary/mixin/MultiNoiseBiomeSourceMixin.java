package local.plaincraft.erdtreesanctuary.mixin;

import local.plaincraft.erdtreesanctuary.SanctuaryRuntime;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 在圣域范围内用自定义群系覆盖世界生成结果。
 *
 * <p>本方法带 {@code Climate.Sampler} 参数，而 sampler 来自 ServerLevel 级的
 * {@code RandomState}（每个维度各一个），因此 {@link SanctuaryRuntime#biomeAt}
 * 天然按维度隔离 —— 下界/末地的 sampler 不在 {@code CONTEXTS} 里，直接返回 null。</p>
 *
 * <p>0.7.13 额外加一道 {@link SanctuaryRuntime#isOverworldSource} 白名单校验，
 * 与 {@code BiomeSourceMixin} 保持一致的防御口径：万一将来有维度共享 BiomeSource
 * 实例，也不会把主世界圣域群系泄露到其他维度。</p>
 */
@Mixin(value = MultiNoiseBiomeSource.class, priority = 500)
public abstract class MultiNoiseBiomeSourceMixin {
    @Inject(method = "getNoiseBiome", at = @At("HEAD"), cancellable = true)
    private void plaincraft$useSanctuaryBiome(int quartX, int quartY, int quartZ, Climate.Sampler sampler,
                                               CallbackInfoReturnable<Holder<Biome>> callback) {
        // 0.7.13：非主世界的 BiomeSource 一律不介入。
        if (!SanctuaryRuntime.isOverworldSource((BiomeSource) (Object) this)) return;
        Holder<Biome> biome = SanctuaryRuntime.biomeAt(sampler, quartX * 4, quartZ * 4);
        if (biome != null) {
            callback.setReturnValue(biome);
        }
    }
}
