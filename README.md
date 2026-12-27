<div align="center">

# 🏛️ 云游四海 · 圣名之城

### PlainCraft Holy Name City (`ac_nailong_1`)

基于 `golden-erdtree-sanctuary` 架构演进而来的独立巨构快照模组：开局完成城市 `.mca` 地形与 Voxy LOD 快速重定位及合并追加，并自动避让黄金树圣域。

[![Version](https://img.shields.io/badge/Version-0.2.5-gold?style=flat-square)](gradle.properties)
[![Mod ID](https://img.shields.io/badge/Mod%20ID-ac__nailong__1-4a90e2?style=flat-square)](src/main/resources/fabric.mod.json)
[![Minecraft](https://img.shields.io/badge/Minecraft-1.21.1-62b47a?style=flat-square)](https://www.minecraft.net/)
[![Fabric Loader](https://img.shields.io/badge/Fabric%20Loader-%3E%3D0.16.0-dbd0b4?style=flat-square)](https://fabricmc.net/)
[![Java](https://img.shields.io/badge/Java-21-orange?style=flat-square)](https://adoptium.net/)
[![License](https://img.shields.io/badge/License-%E6%9C%AA%E5%A3%B0%E6%98%8E-lightgrey?style=flat-square)](docs/maintenance/known-issues.md)
[![GitHub Stars](https://img.shields.io/github/stars/My-World-Traveling-the-World/PlainCraft-Holy-Name-City?style=flat-square)](https://github.com/My-World-Traveling-the-World/PlainCraft-Holy-Name-City/stargazers)
[![GitHub Issues](https://img.shields.io/github/issues/My-World-Traveling-the-World/PlainCraft-Holy-Name-City?style=flat-square)](https://github.com/My-World-Traveling-the-World/PlainCraft-Holy-Name-City/issues)

[文档中心](docs/README.md) · [玩法机制](docs/guide/gameplay.md) · [已知问题](docs/maintenance/known-issues.md) · [云游四海主页](https://github.com/My-World-Traveling-the-World)

</div>

---

## ✨ 核心特性

- **纯快照地形，无程序化地形改写（`SanctuaryLayout` / `SanctuaryExternalHydrology`）**
  - 删除原黄金树圣域的全部程序化地形、河网与地表噪声逻辑；城市本体（半径 `647` 格）与过渡环（外沿半径 `1024` 格，对应 `4×4` Region 内切圆）地形完全来自 `.mca` 快照。
  - `ChunkGeneratorMixin` 仅保留特征阶段前的群系覆盖（`SanctuaryBiomeWriter`），并移除 `NoiseBasedChunkGeneratorMixin` 以避免改写外部地形。
- **智能选址与黄金树避让（`ErdtreeSnapshotInstaller.selectLayout`）**
  - 在距离世界原点 `10,000–17,000` 格、按 `512` 格（Region）对齐的 64 个候选中，依据 32 点边界高度指纹选出贴合地势的最佳城市中心。
  - 自动复算黄金树圣域在本世界的可能中心（基于 `10,000–23,000` 格候选公式与 `GOLDEN_BOUNDARY_HEIGHTS`），优先保证圣名之城与黄金树中心**相距 `>= 5000` 格**且**方位角差 `>= 90°`**（约束过严时按顺序降级为仅保留距离约束或回退候选 0）。
- **在主世界加载末尾合并 Voxy 远景**
  - 快照与状态目录独立为 `config/plaincraft_ac_nailong_1_snapshot/active/`。
  - 联机客户端在写入 Voxy 前先核验映射和远景分区两个文件的 SHA-256，再用同一对句柄从头读取。校验期间可取消，摘要错误会在写入前结束该次导入。
  - `ServerWorldEvents.LOAD` 的默认阶段准备地形。后续 `merge_voxy_snapshot` 阶段在黄金树关闭数据库后执行，每个新世界只领取一次本城的写入任务。独立安装时可直接建库。
  - 合装时核对同一世界、映射条目数与 SHA-256、最高层分区范围。逐个验证城市分区坐标及重定位后的键，整份文件校验通过才以一个 RocksDB 批次追加。映射不同、范围重叠或已有库来源不明时，改用 `WorldImporter` 串行导入。
  - `config/plaincraft_ac_nailong_1_snapshot/disable_voxy_snapshot_injection.flag` 存在时暂停预制 LOD 直写、从 MCA 批量导入和联机远景同步。地形照常加载。
  - 单机回退和联机导入与黄金树共用一个队列。联机按本城 1,024 格半径校验。等待结束后复核世界，重复导入、取消、标记写入失败均配对归还已取得的引用。
- **群系覆盖与共存命令**
  - 提供两档实际分区（核心区 `r <= 647` 与过渡环 `647 < r <= 1024`），并为主世界 `BiomeSource` 做白名单维度隔离。
  - 注册 `/holy_name_city locate` 与 `/ac_nailong_1 sanctuary locate`（OP 等级 2），不占用黄金树的 `/erdtree` 命令根，支持双模组同装共存。
  - 保留圣域范围内紫水晶风铃与信标环境音效；已移除黄金树粒子与设置菜单界面。

---

## 🧭 选址与 Voxy 合并流程

```mermaid
flowchart TD
    A["主世界 ServerWorldEvents.LOAD"] --> B["复算黄金树可能中心 (r=10000..23000)"]
    B --> C["筛选圣名之城候选 (r=10000..17000, 512 对齐)"]
    C --> D["约束: 距黄金树 >= 5000 且方位角差 >= 90°"]
    D --> E["McaRegionRelocator 写入 world/region/*.mca"]
    E --> J{"已暂停 Voxy 快照导入?"}
    J -->|"是"| K["仅加载 MCA 地形"]
    J -->|"否"| F["世界加载默认阶段完成后领取本城任务"]
    F --> G{"world/voxy/{worldId}/storage 是否已有数据?"}
    G -->|"是"| H{"同世界、同映射、分区分离？"}
    H -->|"是"| L["只追加城市分区"]
    H -->|"否"| M["排队从 MCA 导入"]
    G -->|"否"| I["经临时 staging 目录原子创建新库"]
```

---

## 🔗 依赖与环境

| 模组 | 关系 | 版本要求 |
|---|---|---|
| Minecraft | 必需 | `1.21.1` |
| Fabric Loader | 必需 | `>=0.16.0`（构建使用 `0.19.3`） |
| Fabric API | 必需 | `*`（构建使用 `0.116.12+1.21.1`） |
| Java | 必需 | `>=21` |
| TerraBlender (`terrablender`) | 必需 | `>=4.1.0.0` |
| Biomes O' Plenty (`biomesoplenty`) | 必需 | `>=21.1.0.0` |
| Giant Natural Additions (`giant_natural_additions`) | 必需 | `>=1.0.0` |
| Tan's Huge Trees (`tanshugetrees`) | 推荐 | `*` |

---

## 📚 文档导航

- [文档中心](docs/README.md)
- [玩法、选址、快照目录与命令指南](docs/guide/gameplay.md)
- [已知问题与历史继承说明](docs/maintenance/known-issues.md)
- [历史快照安装说明（0.7.12.2）](快照安装说明.md) · [历史更新说明（0.7.12.2）](更新说明-0.7.12.2.md)
- [贡献指南](CONTRIBUTING.md)
---

## 🧩 云游四海生态

本项目属于 **[云游四海（PlainCraft）](https://github.com/My-World-Traveling-the-World)** Minecraft 1.21.1 Fabric 开源模组生态：

- 🌏 **[云游四海组织主页](https://github.com/My-World-Traveling-the-World)** — 全生态 44 个公开模组/组件索引与世界生成架构总览
- 🔌 **[PlainCraft-Worldgen-API](https://github.com/My-World-Traveling-the-World/PlainCraft-Worldgen-API)** — 公共世界生成与负载协同前置契约（`roadweaver_api`）
- 🌊 **[Streams-Reflowing](https://github.com/My-World-Traveling-the-World/Streams-Reflowing)** → 🏯 **[PlainCraft-Great-Wall](https://github.com/My-World-Traveling-the-World/PlainCraft-Great-Wall)** → 🛤️ **[Roadweaver-Remastered](https://github.com/My-World-Traveling-the-World/Roadweaver-Remastered)** — 主世界严格串行生成核心三部曲
