package local.plaincraft.erdtreesanctuary;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;

/**
 * 圣名之城的外部水文 —— <b>已退役为惰性替身</b>。
 *
 * <h2>这是什么</h2>
 *
 * <p>原 {@code golden-erdtree-sanctuary 0.7.17} 里这个类有 557 行：从圣域边缘向外观测
 * 出河口，沿地形规划 2~4 条河道，把水面、河床、河谷一路刻到 {@code SEARCH_RADIUS}
 * 之外，让圣域的水系与整合包自然水系接上。</p>
 *
 * <p>本巨构的地形、水系、光照全部固化在 MCA 快照里，运行期不需要也不应该再刻任何东西 ——
 * 一旦这里真的返回非零强度，任何地表改造路径都会<b>回头改写刚注入的快照地形</b>。
 * 因此整条规划逻辑删除，本类降级为空规划：</p>
 *
 * <ul>
 *   <li>{@link #plan} 永远返回 {@link #empty()}；</li>
 *   <li>{@link #strength} 恒 0，{@link #intersectsChunk} 恒 false（没有任何一格被影响）；</li>
 *   <li>{@link #waterLevel} / {@link #targetSurfaceTop} / {@link #foundationY} 原样返回输入。</li>
 * </ul>
 *
 * <h2>为什么保留这个空壳</h2>
 *
 * <p>它同时被 {@link SanctuaryRuntime.Context}（群系与地形取位）、{@link SanctuarySavedData}
 * （存档 NBT 的 {@code ExternalHydrology} 字段与 {@code ExternalHydrologyVersion}）以及
 * {@link GoldenErdtreeSanctuaryMod} 的维度注册引用。删类会把这三处调用点一起改坏，
 * 而空壳只值几十行且语义明确：<b>「没有外部水文」</b>。存档格式因此保持兼容，
 * 旧存档里的 {@code Routes} 列表读进来会被忽略（走空分支）。</p>
 */
public final class SanctuaryExternalHydrology {
    private static final SanctuaryExternalHydrology EMPTY = new SanctuaryExternalHydrology();

    private SanctuaryExternalHydrology() {
    }

    /** 空规划：不影响任何区块。 */
    public static SanctuaryExternalHydrology empty() {
        return EMPTY;
    }

    /** 规划入口：快照自带水系，这里不再规划任何河道。 */
    public static SanctuaryExternalHydrology plan(ServerLevel level, SanctuaryLayout layout) {
        return EMPTY;
    }

    /** 从存档 NBT 读取。旧存档的 {@code Routes} 直接忽略。 */
    public static SanctuaryExternalHydrology load(CompoundTag tag) {
        return EMPTY;
    }

    /** 存档 NBT 写出。空规划不写任何键。 */
    public CompoundTag save() {
        return new CompoundTag();
    }

    /** 没有任何一格被外部水文影响。 */
    public boolean intersectsChunk(int minBlockX, int minBlockZ) {
        return false;
    }

    /** 河道强度恒 0。 */
    public double strength(int blockX, int blockZ) {
        return 0.0;
    }

    /** 无河道水面：即海平面。 */
    public int waterLevel(int blockX, int blockZ, int seaLevel) {
        return seaLevel;
    }

    /** 不改地表：原样返回。 */
    public int targetSurfaceTop(int blockX, int blockZ, int seaLevel, int originalTop) {
        return originalTop;
    }

    /** 不补地基：返回 {@code targetTop} 本身。 */
    public int foundationY(int blockX, int blockZ, int targetTop, int minimumY) {
        return targetTop;
    }
}
