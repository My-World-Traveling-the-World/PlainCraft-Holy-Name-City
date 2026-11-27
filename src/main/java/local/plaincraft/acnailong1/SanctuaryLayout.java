package local.plaincraft.acnailong1;

import net.minecraft.util.Mth;
import net.minecraft.world.level.biome.Climate;

/**
 * 「圣名之城」的极简布局：只描述「圆形范围有多大、圆心在哪」，<b>不生成任何地形</b>。
 *
 * <h2>为什么只有这么点代码</h2>
 *
 * <p>本巨构的地形<b>全部来自 MCA 快照</b>：{@link ErdtreeSnapshotInstaller} 直接把
 * 快照里的 {@code region/r.X.Z.mca} 按区块偏移重定位进新世界的
 * {@code <worldRoot>/region}，是文件级搬运，不是逐块放方块。因此运行期没有任何
 * 程序化地形可言 —— 原 {@code golden-erdtree-sanctuary 0.7.17} 里那套 1,113 行的
 * 树形布局（河网 / 湖泊 / 丘陵 / 悬崖 / 峡谷 / 台地 / 田野 / 花田 / 地形噪声）
 * 整块删除，只保留下游真正需要的接口面：</p>
 *
 * <ul>
 *   <li>{@link #contains} / {@link #intersectsChunk} —— 判断某一列或某个区块是否落在
 *       快照覆盖范围内（{@link SanctuaryBiomeWriter}、{@code BiomeSourceMixin} 用）；</li>
 *   <li>{@link #centerX()} / {@link #centerZ()} —— 快照重定位的目标中心
 *       （{@link ErdtreeSnapshotInstaller}、{@link VoxyLodSnapshotInstaller} 用）；</li>
 *   <li>核心圆 + 过渡环两档半径 —— 必须与快照 {@code manifest.json} 里的
 *       {@code core_radius} / {@code transition_outer_radius} 校验值一致，
 *       否则 {@link ErdtreeSnapshotInstaller#install} 会以 radius mismatch 拒绝注入。</li>
 * </ul>
 *
 * <h2>为什么保留那些「什么都不做」的方法</h2>
 *
 * <p>剩下的取位方法（河流强度、地形水面、地表高度、地基高度……）签名照旧，但一律返回
 * 中性值，语义等价于「不改地形」。保留签名而不是删调用点，是因为
 * {@link SanctuaryRuntime.Context} 仍按这套接口计算群系分区，删掉签名会把群系写入
 * 一起改坏；而把它们的实现留成惰性，正是「快照即地形」这一设计的事实表达。</p>
 */
public record SanctuaryLayout(long seed, int centerX, int centerZ) {
    /** 核心圆半径。与快照 {@code manifest.json} 的 {@code core_radius} 必须一致。 */
    public static final int CORE_RADIUS = 647;
    /**
     * 过渡环外沿半径。与快照 {@code manifest.json} 的 {@code transition_outer_radius}、
     * 以及 Voxy LOD 快照的 {@code radius} 必须三方一致。
     *
     * <p>取 1024 = 4×4 Region 方块（2048×2048）的「中心到最近边」距离：地形与 LOD 都按
     * 这个半径裁成内切圆，注入后的边界是一个圆而不是方块。原先的 800 会让圆比方块小
     * 整整一圈，露出方角。</p>
     */
    public static final int TRANSITION_OUTER_RADIUS = 1024;
    /** 旧常量名（原工程 {@code BASE_RADIUS}），保留给仍按两档半径采样的调用方。 */
    public static final int BASE_RADIUS = CORE_RADIUS;
    /** 旧常量名（原工程 {@code MAX_RADIUS}），即过渡环外沿。 */
    public static final int MAX_RADIUS = TRANSITION_OUTER_RADIUS;

    /**
     * 候选中心到世界原点的距离范围（方块）。
     *
     * <p>需求（2026-11-05 用户拍板）：离出生点 <b>1 万 ~ 1 万 7 千格</b>。
     * 另外两条约束「离黄金树至少 5000 格」「与黄金树方向相差 90° 以上」
     * 由 {@link ErdtreeSnapshotInstaller#selectLayout} 过滤候选时施加。
     */
    public static final int MIN_DISTANCE = 10000;
    public static final int MAX_DISTANCE = 17000;

    /** 与黄金树原版同一套候选哈希盐。 */
    private static final long CANDIDATE_SALT = 0x455244545245454CL;

    /** 黄金树原版的候选距离区间，用于复算它在本世界的实际中心。 */
    static final int GOLDEN_MIN_DISTANCE = 10000;
    static final int GOLDEN_MAX_DISTANCE = 23000;

    private static final long MAX_RADIUS_SQUARED = (long) TRANSITION_OUTER_RADIUS * TRANSITION_OUTER_RADIUS;

    /** 不依赖气候采样的默认布局（候选 0）。 */
    public static SanctuaryLayout select(long seed) {
        return candidate(seed, 0);
    }

    /**
     * 与 {@link #select(long)} 等价。
     *
     * <p>真正的最优点位由 {@link ErdtreeSnapshotInstaller#selectLayout} 用快照边界指纹
     * 在目标世界里挑；这里保留 sampler 只是为了让 {@link SanctuarySavedData} 的旧签名继续可用。</p>
     */
    public static SanctuaryLayout select(long seed, Climate.Sampler sampler) {
        return select(seed);
    }

    /**
     * 第 {@code candidate} 个候选中心。
     *
     * <p>角度随机、距离在 {@link #MIN_DISTANCE}~{@link #MAX_DISTANCE} 之间按<b>面积</b>均匀
     * （{@code sqrt} 分布，避免都挤在内圈），坐标按 512 对齐 —— 既满足 MCA 快照重定位的
     * Region 对齐校验，也满足 Voxy LOD 的五级 LOD 对齐校验（{@code 32 << 4 = 512}）。
     * 哈希与取模方式与黄金树原版的 {@code candidate()} 一致，只是距离区间不同。</p>
     */
    public static SanctuaryLayout candidate(long seed, int candidate) {
        return candidate(seed, candidate, MIN_DISTANCE, MAX_DISTANCE);
    }

    /**
     * 按黄金树原版的参数算它在本世界的候选中心（距离 1 万~2.3 万）。
     *
     * <p>只用来推断黄金树实际落在哪里，好让圣名之城离它足够远且不同向。</p>
     */
    public static SanctuaryLayout goldenCandidate(long seed, int candidate) {
        return candidate(seed, candidate, GOLDEN_MIN_DISTANCE, GOLDEN_MAX_DISTANCE);
    }

    private static SanctuaryLayout candidate(long seed, int candidate, int minDistance, int maxDistance) {
        long state = mix(seed ^ CANDIDATE_SALT ^ candidate * 0x9E3779B97F4A7C15L);
        double angle = unit(state) * Math.PI * 2.0;
        state = mix(state);
        double distance = Math.sqrt(unit(state)) * (maxDistance - minDistance) + minDistance;
        int centerX = (int) Math.round(Math.cos(angle) * distance / 512.0) * 512;
        int centerZ = (int) Math.round(Math.sin(angle) * distance / 512.0) * 512;
        return new SanctuaryLayout(seed, centerX, centerZ);
    }

    /**
     * 与黄金树原版逐字一致的混合函数（splitmix64 的后半段）。
     *
     * <p>注意：原版<b>不</b>先加 0x9E3779B97F4A7C15 这个黄金比例常数，
     * 加了会得到完全不同的一组候选点 —— 这一点必须和原版保持一样，
     * 否则无法复算出黄金树到底落在哪，避让约束就失效了。</p>
     */
    private static long mix(long value) {
        value ^= value >>> 30;
        value *= 0xbf58476d1ce4e5b9L;
        value ^= value >>> 27;
        value *= 0x94d049bb133111ebL;
        return value ^ value >>> 31;
    }

    private static double unit(long state) {
        return (state >>> 11) * 0x1.0p-53;
    }

    /** 到中心的水平距离（方块）。 */
    public double distanceToCenter(int blockX, int blockZ) {
        return Math.hypot(blockX - centerX, blockZ - centerZ);
    }

    /** 该列是否落在快照覆盖的圆内（过渡环外沿为硬边界）。 */
    public boolean contains(int blockX, int blockZ) {
        long dx = (long) blockX - centerX;
        long dz = (long) blockZ - centerZ;
        if (Math.abs(dx) > TRANSITION_OUTER_RADIUS || Math.abs(dz) > TRANSITION_OUTER_RADIUS) {
            return false;
        }
        return dx * dx + dz * dz <= MAX_RADIUS_SQUARED;
    }

    /**
     * 该区块（16x16，给定最小方块坐标）是否与快照圆形范围相交。
     *
     * <p>做法是把圆心夹到区块范围内取最近点再判 {@link #contains}，等价于「圆与轴对齐
     * 正方形是否相交」，比「区块中心是否在圆内」多覆盖了边缘区块。</p>
     */
    public boolean intersectsChunk(int minBlockX, int minBlockZ) {
        int nearestX = Mth.clamp(centerX, minBlockX, minBlockX + 15);
        int nearestZ = Mth.clamp(centerZ, minBlockZ, minBlockZ + 15);
        return contains(nearestX, nearestZ);
    }

    // ------------------------------------------------------------------
    // 以下为「地形无关」的惰性接口：签名保留，取值中性。
    // 地形全部来自快照，这里返回任何非中性值都会反过来改写快照地形。
    // ------------------------------------------------------------------

    /** 无程序化河道：强度恒为 0。 */
    public double riverStrength(int blockX, int blockZ) {
        return 0.0;
    }

    /** 无程序化河道：水面即海平面。 */
    public int riverWaterLevel(int blockX, int blockZ, int seaLevel) {
        return seaLevel;
    }

    /** 无田野/小径分区：恒为 {@link FieldKind#NONE}，让群系分区退回按距离分档。 */
    public FieldKind fieldKind(int blockX, int blockZ) {
        return FieldKind.NONE;
    }

    /** 无花田：恒为 0。 */
    public double flowerFieldStrength(int blockX, int blockZ) {
        return 0.0;
    }

    /** 无森林噪声：恒为 0（群系分区里的 {@code forest > -0.18} 因此恒成立）。 */
    public double forestStrength(int blockX, int blockZ) {
        return 0.0;
    }

    /** 不抬不削地面：原样返回快照生成的地表高度。 */
    public int targetSurfaceTop(int blockX, int blockZ, int seaLevel, int originalTop) {
        return originalTop;
    }

    /** 不补地基：返回 {@code targetTop} 本身，调用方的填充区间为空。 */
    public int solidFoundationY(int blockX, int blockZ, int seaLevel, int targetTop, int minimumY) {
        return targetTop;
    }

    /** 田野类型。仅 {@link FieldKind#NONE} 会被实际取到。 */
    public enum FieldKind {
        NONE,
        WHEAT,
        PATH
    }
}
