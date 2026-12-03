# 亡灵巫师 Clay/Blood/Fire Golem 共享原版采集（2026-12-02）

本轮把三个无需地面金属物品的石魔技能合并到一个私有桌面原版进程和一个 D2Gfx attach 中，避免逐技能重复启动：Clay Golem(75) → Blood Golem(85) → Fire Golem(94)。每次施法前向同一个 Diablo II HWND 投递 F1/F2/F3，并从玩家技能结构只读确认 ID 和等级。

## 真实结果

三次技能读回均为等级 20，分别在 1266ms、3032ms、4813ms 投递；施法者旁路样本识别 Necromancer SC=10。D2Gfx native collector 记录 5388 个事件并确认 detached=true、cleanup_confirmed=true。

首轮运行在纹理返回 hook 的 5,000 次上限处停止，虽然三次技能读回正确但 Fire Golem 没有进入主体绘制。随后把 helper 的有界 re-arm 上限提高到 12,000，并重新运行同一批次；成功 run 为 `20261202-003427-065f8d8c`，outer job passed，native collector 记录 12,515 个事件、12,003 次纹理返回、detached=true、cleanup_confirmed=true。重跑 trace 实际覆盖到：

- Clay Golem G1/class 289：S1 49 次、WL 38 次、NU 40 次、DT 48 次、DD 106 次；
- Blood Golem G2/class 290：S1 11 次、WL 32 次、NU 44 次、DT 30 次、DD 71 次；
- Fire Golem G3/class 292：S1 1 次、WL 52 次、NU 118 次；
- Fire Golem Holy Fire 前后层 overlay 15/16 各 86 次，均覆盖实际 DCC 帧 0..18。

这次共享采集首次把三种石魔的主体阶段放在同一私有桌面会话中观察；Fire Golem 的独立 2026-11-26 采集仍保留为资源与光环的交叉证据。

## 限制与下一项

本轮没有准备可控敌人，因此没有完成攻击、受击、Blood leech 归属或替换目标核对；DT/DD 是共享会话中的自然生命周期样本，不能单独证明最终清理时刻。unit_index 是类别而非唯一实例 ID。现有工作已覆盖出生、待机、行走以及部分 DT/DD 阶段，生产实现的 S1→NU 修复已通过 headless 回归。

Iron Golem 仍单独受制于金属地面物品夹具，不纳入本批次。下一次石魔采样应准备可控敌人并把攻击/受击/死亡阶段作为一个共享战斗批次，避免把这次只覆盖出生与活动阶段的结果升级为完整生命周期结论。
