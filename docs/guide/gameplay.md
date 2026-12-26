# 玩法、快照部署与命令指南

## 1. 城市范围与选址规则

圣名之城仅在**主世界**未初始化的新世界中注入，且全程保持 `512` 格（Region）对齐：

| 参数 | 数值 | 说明 |
|---|---|---|
| `CORE_RADIUS` | `647` 格 | 圣名之城本体半径 |
| `TRANSITION_OUTER_RADIUS` | `1024` 格 | 自然过渡环外沿半径（`4×4` Region 内切圆，同时用于 `manifest.json` 校验） |
| `MIN_DISTANCE` – `MAX_DISTANCE` | `10,000–17,000` 格 | 候选中心到世界原点 `(0, 0)` 的距离范围 |
| `MIN_GOLDEN_SEPARATION` | `5000` 格 | 与复算的黄金树圣域中心之间的最小距离（`2600 + 1024 = 3624`，留足缓冲） |
| `MIN_GOLDEN_ANGLE` | `90°`（`π/2`） | 与黄金树中心方向之间的最小方位角差 |

> 若 64 个候选中没有任何点同时满足距离与 `>=90°` 角度约束，则降级为仅保留 `>=5000` 格距离约束；若仍无满足者，则使用候选 0。

---

## 2. 生物群系分区

`SanctuaryRuntime.Context#biomeAt` 在实际运行中只分配以下两档群系（`erdtree_sanctuary` 与 `erdtree_sanctuary_outer` 仍注册于 `SANCTUARY_BIOMES` 以兼容旧数据）：

| 距离区间 | 群系 ID | 中文本地化名 |
|---|---|---|
| `r <= 647` | `ac_nailong_1:erdtree_sanctuary_core` | 圣名之城·圣名之庭 |
| `647 < r <= 1024` | `ac_nailong_1:erdtree_sanctuary_transition` | 圣名之城·自然过渡带 |

在圣名之城范围（`r <= 1024`）内，玩家每 `160` tick 会触发一次轻柔的紫水晶风铃（及概率性信标）环境音效。

---

## 3. 快照目录与存档标记

圣名之城使用独立的快照路径，不与黄金树圣域冲突：

```text
<游戏目录>/config/plaincraft_ac_nailong_1_snapshot/
├── disable_voxy_snapshot_injection.flag   # 可选：存在时暂停 LOD 直写、MCA 批量导入和联机远景同步
└── active/
    ├── manifest.json                      # format: erdtree_snapshot_v1, core_radius: 647, transition_outer_radius: 1024
    ├── region/
    │   └── r.*.*.mca
    └── voxy_lod/                          # 可选：format: erdtree_voxy_snapshot_v1, radius: 1024
        ├── manifest.json
        ├── id_mappings.bin
        └── sections.bin
```

运行时写入 `<worldRoot>` 的标记与状态：

| 文件 / 属性 | 说明 |
|---|---|
| `plaincraft_ac_nailong_1_snapshot.json` | `.mca` 注入完成标记 |
| `plaincraft_ac_nailong_1_snapshot.wal` | `.mca` 重定位预写日志（失败或中断时用于清理回滚） |
| `plaincraft_ac_nailong_1_voxy_snapshot.json` | Voxy LOD 注入完成标记 |
| `plaincraft_ac_nailong_1_voxy_import/` 与 `.pending` | 仅在回退到 `WorldImporter` 导入时创建。禁用期间跳过旧任务，移除禁用标记后可重试 |
| `data/ac_nailong_1_sanctuary.dat` | `SanctuarySavedData` 存档数据 |
| JVM 属性 `plaincraft.ac_nailong_1.voxyImport.state` | 同步状态（`active` / `completed` / `failed` / `none` / `pending` / `disabled`） |

---

## 4. 命令列表

以下命令需要 **OP 权限等级 2**：

| 命令 | 说明 |
|---|---|
| `/holy_name_city locate` | 输出主世界中圣名之城的中心坐标 `X` / `Z` |
| `/ac_nailong_1 sanctuary locate` | 同上（命名空间别名） |
