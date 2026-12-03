# 亡灵巫师 Iron Golem 原版采样阻塞（2026-12-01）

Iron Golem（skill 90 / SrvDo057）与 Clay、Blood、Fire Golem 不同，施法目标必须是场景中已鉴定且带有 Items.txt 金属标记的地面物品。普通地面点右键、怪物目标或预先存在的石魔都不能证明原版实际执行了 SrvDo057，也不能产生有效的 Iron Golem 来源物品表现证据。

## 已完成的 Riiablo 验证

本轮用 JDK 17 重跑了以下定向 core 测试，共 24 项，全部通过、无失败/错误/跳过：

- `NecromancerGolemBirthPresentationTest`
- `NecromancerGolemReviveIntegrationTest`
- `NativeNecromancerSummonDataTest`
- `NecromancerSummonIntegrationTest`

这些测试覆盖四种石魔共用的 S1 → NU 出生边界、Iron Golem 来源物品所有权、物品资格检查、来源物品基础属性聚合、PetMax 和创建失败回滚。它们是无窗口生产链路验证，不是原版客户端绘制证据。

## 为什么当前不能直接采集

现有 `bone_prison`、`teeth_target` 等 native helper 只准备怪物/尸体或读取现有单位，没有已验证的地面物品创建入口。`ServerSkillSystem` 的资格条件要求：

- 地面 Item 实体仍存在；
- 物品位于 `GROUND`；
- 物品已鉴定；
- Items.txt 的 bitfield1 金属位已设置；
- 施法 HWND 选择的 target 必须是该地面物品。

公开 D2MOO 代码提供了可供后续研究的候选原版函数，例如 `D2GAME_CreateItemUnit_6FC501A0` 和 `D2GAME_DropItemAtUnit_6FC4FEC0`。当前仓库没有针对本机 1.10f loader 的参数布局、ItemDrop 结构、线程调用点和完整 detach/cleanup 证明，因此本轮没有把这些候选函数直接注入原版进程。

## 结论

Iron Golem 的生产实现和 headless 回归已验证；原版客户端采样仍被“已鉴定金属地面物品的受限准备与定向选择”阻塞。下一次工作应单独建立版本锁定的 metal-ground-item fixture，先证明物品创建、客户端可见、目标 HWND 选中、正常 SrvDo057 施法和清理，再采集 Iron Golem 的出生、来源物品效果、活动和销毁阶段。当前没有原版 Iron Golem 绘制结论，也没有把其他三种石魔的原版样本借用给它。
