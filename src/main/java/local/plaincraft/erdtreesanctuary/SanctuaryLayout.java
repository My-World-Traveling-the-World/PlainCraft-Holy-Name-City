package local.plaincraft.erdtreesanctuary;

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
    public static final int CORE_RADIUS = 2000;
    /** 过渡环外沿半径。与快照 {@code manifest.json} 的 {@code transition_outer_radius} 必须一致。 */
    public static final int TRANSITION_OUTER_RADIUS = 2600;
    /** 旧常量名（原工程 {@code BASE_RADIUS}），保留给仍按两档半径采样的调用方。 */
    public static final int BASE_RADIUS = CORE_RADIUS;
    /** 旧常量名（原工程 {@code MAX_RADIUS}），即过渡环外沿。 */
    public static final int MAX_RADIUS = TRANSITION_OUTER_RADIUS;

    /** 黄金树中心：原圣域快照以它为原点（{@code template/source_center}）。 */
    public static final int GOLDEN_ERDTREE_CENTER_X = 14848;
    public static final int GOLDEN_ERDTREE_CENTER_Z = -9216;
    /**
     * 本巨构（圣名之城）中心 = 黄金树中心关于世界原点的<b>镜像</b>：
     * {@code (14848, -9216) -> (-14848, 9216)}。
     *
     * <p>取镜像而不是原址，是为了与黄金树圣域在同一套整合包里隔开到世界另一边；
     * 两个坐标都是 512 的整数倍（{@code -14848 = -29 * 512}, {@code 9216 = 18 * 512}），
     * 因此同时满足 MCA 快照重定位的 Region 对齐校验
     * （{@code 512 区块 = 32 区块 * 16 方块}）与 Voxy LOD 的五级 LOD 对齐校验
     * （{@code 32 << (LOD_LEVELS - 1) = 512}）。</p>
     */
    public static final int MIRROR_CENTER_X = -GOLDEN_ERDTREE_CENTER_X;
    public static final int MIRROR_CENTER_Z = -GOLDEN_ERDTREE_CENTER_Z;

    private static final long MAX_RADIUS_SQUARED = (long) TRANSITION_OUTER_RADIUS * TRANSITION_OUTER_RADIUS;

    /** 不依赖世界种子的固定中心布局。 */
    public static SanctuaryLayout select(long seed) {
        return candidate(seed, 0);
    }

    /**
     * 与 {@link #select(long)} 等价。
     *
     * <p>原实现会按气候采样在 64 个候选点里挑最像圣域的一个；本巨构中心由快照唯一决定，
     * 不再需要气候选点，因此 sampler 只是为了让 {@link SanctuarySavedData} 的旧签名继续可用。
     * 快照边界签名的匹配（{@link ErdtreeSnapshotInstaller#selectLayout}）同样已退化为
     * 「取镜像中心」，候选索引被忽略。</p>
     */
    public static SanctuaryLayout select(long seed, Climate.Sampler sampler) {
        return select(seed);
    }

    /**
     * 取候选中心。
     *
     * <p><b>候选索引被刻意忽略</b>：中心由 {@link #MIRROR_CENTER_X} /
     * {@link #MIRROR_CENTER_Z} 固定，所有候选都是同一个点。保留这个签名，是为了让
     * {@link ErdtreeSnapshotInstaller} 里「遍历候选、按快照边界高度挑最优」的循环
     * 无需改动即可继续编译运行 —— 它现在等价于对同一个点重复采样，结果恒定。</p>
     */
    public static SanctuaryLayout candidate(long seed, int candidate) {
        return new SanctuaryLayout(seed, MIRROR_CENTER_X, MIRROR_CENTER_Z);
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
