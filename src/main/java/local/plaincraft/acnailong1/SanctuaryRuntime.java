package local.plaincraft.acnailong1;

import java.util.IdentityHashMap;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;

public final class SanctuaryRuntime {
    private static final Map<Climate.Sampler, Context> CONTEXTS = new IdentityHashMap<>();
    private static volatile SamplerContext[] contextSnapshot = new SamplerContext[0];
    private static volatile SamplerContext lastLookup;

    /**
     * 被标记为「主世界」的 BiomeSource 实例集合（按身份比较）。
     *
     * <p>0.7.13 新增。背景：{@code BiomeSource#possibleBiomes()} 是**无参**方法，
     * 注入点拿不到 {@link Climate.Sampler}，因此无法像 {@link #biomeAt} 那样
     * 靠 sampler 做维度隔离。而 1.21.1 的 {@code MultiNoiseBiomeSource} 同时服务
     * 主世界与下界，且**每个维度各有独立实例**（已由日志实证：主世界/营地维度各
     * 一个 {@code InjectorBiomeSource} 包装，下界是未包装的独立实例）。</p>
     *
     * <p>所以由 {@code GoldenErdtreeSanctuaryMod} 在 {@code ServerWorldEvents.LOAD}
     * （该回调本身已按 {@code Level.OVERWORLD} 过滤）里登记主世界的 BiomeSource，
     * 在 {@code UNLOAD} 时撤销；注入点据此判断「这个 source 是不是主世界的」。</p>
     *
     * <p>用 {@code IdentityHashMap} 做键集：BiomeSource 未重写 equals/hashCode，
     * 且我们就是要按**实例身份**区分维度。</p>
     */
    private static final Set<BiomeSource> OVERWORLD_SOURCES =
            Collections.newSetFromMap(new IdentityHashMap<>());

    private SanctuaryRuntime() {
    }

    private static final Set<Holder<Biome>> SANCTUARY_BIOMES = Collections.synchronizedSet(new LinkedHashSet<>());

    /** 登记一个「主世界」BiomeSource，使其 {@code possibleBiomes()} 可被注入圣域群系。 */
    public static synchronized void markOverworldSource(BiomeSource source) {
        if (source == null) return;
        OVERWORLD_SOURCES.add(source);
    }

    /** 撤销登记（维度卸载时调用），避免旧实例泄漏。 */
    public static synchronized void unmarkOverworldSource(BiomeSource source) {
        if (source == null) return;
        OVERWORLD_SOURCES.remove(source);
    }

    /**
     * 该 BiomeSource 是否属于主世界。
     *
     * <p><b>刻意采用「白名单」语义</b>：只有被显式登记过的实例才返回 true。
     * 这样即便登记没来得及发生（例如世界尚未 LOAD 完毕就有查询），
     * 下界/末地等非主世界维度也**绝不会**被注入圣域群系 ——
     * 宁可主世界暂时少几个群系，也不能污染下界导致特征全部不生成。</p>
     */
    public static synchronized boolean isOverworldSource(BiomeSource source) {
        return source != null && OVERWORLD_SOURCES.contains(source);
    }

    public static synchronized void register(Climate.Sampler sampler, SanctuaryLayout layout,
                                             Holder<Biome> coreBiome, Holder<Biome> middleBiome,
                                             Holder<Biome> outerBiome, Holder<Biome> transitionBiome,
                                             SanctuaryExternalHydrology externalHydrology) {
        CONTEXTS.put(sampler, new Context(
            layout, coreBiome, middleBiome, outerBiome, transitionBiome, externalHydrology
        ));
        rebuildSnapshot();
        SANCTUARY_BIOMES.add(coreBiome);
        SANCTUARY_BIOMES.add(middleBiome);
        SANCTUARY_BIOMES.add(outerBiome);
        SANCTUARY_BIOMES.add(transitionBiome);
    }

    public static synchronized void unregister(Climate.Sampler sampler) {
        CONTEXTS.remove(sampler);
        rebuildSnapshot();
    }

    public static Context get(Climate.Sampler sampler) {
        SamplerContext cached = lastLookup;
        if (cached != null && cached.sampler() == sampler) {
            return cached.context();
        }
        for (SamplerContext entry : contextSnapshot) {
            if (entry.sampler() == sampler) {
                lastLookup = entry;
                return entry.context();
            }
        }
        return null;
    }

    public static Holder<Biome> biomeAt(Climate.Sampler sampler, int blockX, int blockZ) {
        Context context = get(sampler);
        if (context == null || !context.layout().contains(blockX, blockZ)) {
            return null;
        }
        return context.biomeAt(blockX, blockZ);
    }

    public static Set<Holder<Biome>> biomes() {
        synchronized (SANCTUARY_BIOMES) {
            return Set.copyOf(SANCTUARY_BIOMES);
        }
    }

    private static void rebuildSnapshot() {
        contextSnapshot = CONTEXTS.entrySet().stream()
                .map(entry -> new SamplerContext(entry.getKey(), entry.getValue()))
                .toArray(SamplerContext[]::new);
        lastLookup = null;
    }

    private record SamplerContext(Climate.Sampler sampler, Context context) {
    }

    public record Context(SanctuaryLayout layout, Holder<Biome> coreBiome, Holder<Biome> middleBiome,
                          Holder<Biome> outerBiome, Holder<Biome> transitionBiome,
                          SanctuaryExternalHydrology externalHydrology) {
        public boolean intersectsTerrainChunk(int minBlockX, int minBlockZ) {
            return layout.intersectsChunk(minBlockX, minBlockZ)
                || externalHydrology.intersectsChunk(minBlockX, minBlockZ);
        }

        public boolean affectsTerrain(int blockX, int blockZ) {
            return layout.contains(blockX, blockZ) || externalHydrology.strength(blockX, blockZ) > 0.0;
        }

        public boolean externalHydrologyAt(int blockX, int blockZ) {
            return !layout.contains(blockX, blockZ) && externalHydrology.strength(blockX, blockZ) > 0.0;
        }

        public double riverStrength(int blockX, int blockZ) {
            return Math.max(layout.riverStrength(blockX, blockZ), externalHydrology.strength(blockX, blockZ));
        }

        public int riverWaterLevel(int blockX, int blockZ, int seaLevel) {
            double sanctuaryStrength = layout.riverStrength(blockX, blockZ);
            double externalStrength = externalHydrology.strength(blockX, blockZ);
            if (sanctuaryStrength >= externalStrength && sanctuaryStrength > 0.0) {
                return layout.riverWaterLevel(blockX, blockZ, seaLevel);
            }
            return externalHydrology.waterLevel(blockX, blockZ, seaLevel);
        }

        public int targetSurfaceTop(int blockX, int blockZ, int seaLevel, int originalTop) {
            if (layout.contains(blockX, blockZ)) {
                return layout.targetSurfaceTop(blockX, blockZ, seaLevel, originalTop);
            }
            return externalHydrology.targetSurfaceTop(blockX, blockZ, seaLevel, originalTop);
        }

        public int solidFoundationY(int blockX, int blockZ, int seaLevel, int targetTop, int minimumY) {
            if (layout.contains(blockX, blockZ)) {
                return layout.solidFoundationY(blockX, blockZ, seaLevel, targetTop, minimumY);
            }
            return externalHydrology.foundationY(blockX, blockZ, targetTop, minimumY);
        }

        public Holder<Biome> biomeAt(int blockX, int blockZ) {
            if (!layout.contains(blockX, blockZ)) return null;
            long dx = (long) blockX - layout.centerX();
            long dz = (long) blockZ - layout.centerZ();
            long distanceSquared = dx * dx + dz * dz;
            // 分带半径全部按 SanctuaryLayout.CORE_RADIUS 等比缩放。
            // 原设计（核心 2000 / 过渡外沿 2600）里 560 与 1450 分别是核心的 28% 与 72.5%，
            // 硬编码原值在半径 700 的圣名之城上会让过渡群系永远不出现。
            final int coreInner = SanctuaryLayout.CORE_RADIUS * 28 / 100;
            final int outerEdge = SanctuaryLayout.CORE_RADIUS * 145 / 200;
            if (distanceSquared >= (long) SanctuaryLayout.CORE_RADIUS * SanctuaryLayout.CORE_RADIUS) return transitionBiome;
            if (distanceSquared < (long) coreInner * coreInner
                || layout.fieldKind(blockX, blockZ) != SanctuaryLayout.FieldKind.NONE
                || layout.riverStrength(blockX, blockZ) > 0.04
                || layout.flowerFieldStrength(blockX, blockZ) > 0.34) {
                return coreBiome;
            }
            double forest = layout.forestStrength(blockX, blockZ);
            if (distanceSquared > (long) outerEdge * outerEdge || forest > 0.45) return outerBiome;
            if (forest > -0.18) return middleBiome;
            return coreBiome;
        }
    }
}
