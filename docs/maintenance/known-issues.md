# 已知问题与历史继承说明

本文档如实记录当前仓库（`ac_nailong_1` `0.2.5`）的已知构建限制以及从上游 `golden-erdtree-sanctuary` 继承而来的历史遗留命名与文件。

## 1. `build.gradle` 硬编码本地依赖路径

`build.gradle` 第 15 行的 `instanceMods` 硬编码指向原作者本机整合包 `mods` 绝对路径：

```groovy
def instanceMods = file('<local-instance>/mods')
```

并从该目录加载 `TerraBlender`、`BiomesOPlenty`、`tanshugetrees-fabric-rebuild`、`GlitchCore`、`cloth-config` 与 `giant_natural_additions`。在其他环境直接构建会因路径不存在而失败。

## 2. `fabric.mod.json` 缺少 `license` 字段

`src/main/resources/fabric.mod.json` 目前未声明 `"license"` 字段。

## 3. 从 `golden-erdtree-sanctuary` 继承的遗留文件与命名

本工程由 `golden-erdtree-sanctuary 0.7.17` Fork 演进而来，尽管包名、Mod ID（`ac_nailong_1`）、资源命名空间、快照目录及命令根已独立，仓库内仍保留了若干历史继承痕迹：

1. **根目录清单与文档**：
   - `plaincraft-golden-erdtree-sanctuary-manifest.json` 仍为上游黄金树 `0.7.12.8` 的清单副本（`mod_id` 仍为 `plaincraft_erdtree_sanctuary`）。
   - `更新说明-0.7.12.2.md` 与 `快照安装说明.md` 为上游 `0.7.12.2` 历史文档（`快照安装说明.md` 顶部已补充注释说明需将目录替换为 `plaincraft_ac_nailong_1_snapshot`）。
2. **Java 类名与快照格式标识**：
   - 入口类、配置与安装器仍保留 `GoldenErdtreeSanctuaryMod`、`GoldenErdtreeSanctuaryClient`、`ErdtreeSnapshotInstaller`、`SanctuaryLayout` 等类名（位于 `local.plaincraft.acnailong1` 包下）。
   - 快照 `manifest.json` 校验格式字符串仍为 `erdtree_snapshot_v1` 与 `erdtree_voxy_snapshot_v1`。
   - `ErdtreeSnapshotInstaller.selectLayout` 中内置的 `GOLDEN_BOUNDARY_HEIGHTS` 常量对应 `golden-erdtree-sanctuary 0.7.17` 快照的 32 点边界高度；若黄金树未来更换快照边界，避让选址精度会略有偏差，但不影响圣名之城自身生成。
3. **数据包与群系注册名**：
   - `data/ac_nailong_1/worldgen/biome/` 下的 4 个群系文件及注册 ID 仍使用 `erdtree_sanctuary`、`erdtree_sanctuary_core`、`erdtree_sanctuary_outer`、`erdtree_sanctuary_transition`（`zh_cn.json` 与 `en_us.json` 均已将展示名称更新为「圣名之城 / Sanctuary of the Holy Name」系列，维护时请注意区分注册 ID 与展示名称）。
   - `data/ac_nailong_1/worldgen/structure/gna_*.json` 与 `structure_set/gna_giant_tree_mix.json`（`giant_natural_additions` 巨树结构集）随数据包一并继承保留。
