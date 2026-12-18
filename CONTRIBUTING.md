# 贡献指南（Contributing Guide）

欢迎参与 **圣名之城（`ac_nailong_1` `0.2.5`）** 的开发与文档维护。

## 开发环境

- **JDK**：Java 21
- **Minecraft / Fabric**：`1.21.1` · Fabric Loader `>=0.16.0`（开发编译 `0.19.3`）· Fabric API `0.116.12+1.21.1`
- **构建前提**：详见 [已知问题与历史继承说明](docs/maintenance/known-issues.md)。

## 共存与架构约束

1. **禁止引入程序化地形改写**：圣名之城采用「纯快照即地形」设计，`SanctuaryLayout` 与 `SanctuaryExternalHydrology` 的中性返回值以及移除 `NoiseBasedChunkGeneratorMixin` 均是有意为之，请勿恢复地表削平或地形填充逻辑。
2. **与黄金树圣域共存**：
   - 保持独立 Mod ID `ac_nailong_1`、快照目录 `config/plaincraft_ac_nailong_1_snapshot/` 与命令 `/holy_name_city`、`/ac_nailong_1`，不得占用 `/erdtree` 或 `plaincraft_erdtree_*` 路径。
   - 保持 `SanctuaryLayout.mix()` 与黄金树原版一致，确保避让选址能够复算黄金树落点。
   - 保留 `ErdtreeSnapshotInstaller` 中通过 `END_SERVER_TICK` 延迟合并 Voxy RocksDB 的逻辑，避免与黄金树冲突。
3. **维度隔离**：保持 `BiomeSourceMixin` 与 `MultiNoiseBiomeSourceMixin` 的主世界白名单检查。
4. **隐私与卫生**：切勿在提交中写入个人本地路径或构建缓存。
