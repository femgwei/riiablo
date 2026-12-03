# 亡灵巫师客户端技能研究经验与下一职业交接

日期：2026-12-03  
仓库：`F:\3rd_src\riiablo`  
原版资源：`G:\BaiduNetdiskDownload\Diablo II 1.10F`  
原版版本：1.10f，使用经过哈希确认的免 CD 启动器和 DLL

## 本轮结论

亡灵巫师 66–95 共 30 个技能都已经完成至少一轮静态分析、原版后台采样、headless 回放或生产修复验证。没有技能仍属于完全未研究状态。

本轮采用的验收标准是“渲染步骤大致相同”，包括：

- 施法模式和动作序列是否进入正确阶段；
- 弹体/覆盖层/召唤物是否创建在正确位置；
- 方向、轨迹和帧时钟是否采用正确资源与策略；
- 命中、持续、死亡、到期和清理步骤是否存在且顺序合理；
- 目标归属、实体生命周期和本地 AI 是否不产生明显错误。

像素、GPU 最终混合、精确目标指针、真实网络延迟和所有方向逐像素一致不属于本轮结束条件。仍未采到的边界必须继续记录为 `pending` 或 `unverified`，不能改写成原版通过。

在这个标准下，没有发现需要阻止切换职业的已确认大差异。已知未闭合项主要是原版攻击/死亡/清理阶段的补采、GPU 像素和个别特殊夹具。下一职业可以开始。

## 最有效的研究方法

### 1. 先归并 manifest，再决定是否采样

每个职业开始时先读取：

- `tools/original-observer/class-skill-batch-2026-11-21/class-skill-inventory.json`
- `tools/original-observer/class-skill-batch-2026-11-21/nec-manifest.json`
- 既有 `docs/necromancer-*.md`
- 对应 core/server:d2gs 测试和 Git diff

`not_compared_in_class_batch` 只表示没有统一职业批次证据，不能表示从未研究。必须先找 `comparison_evidence`、`prior_individual_evidence`、旧采集目录和测试记录，避免重复采样。

### 2. 把证据分成四层

研究记录中始终区分：

1. **静态资源事实**：MPQ 中的 Skills、Missiles、States、MonStats、COF、DCC、AnimData 和资源哈希。
2. **原版运行事实**：隐藏/最小化私有桌面中的 D2Gfx、D2Client 或 D2Game 采样，带 run ID、程序/DLL 哈希、窗口状态、detach 和 cleanup。
3. **公开重建源码推断**：D2MOO/OpenDiablo 等公开实现，只用于解释可能的流程，不能替代原版运行证据。
4. **Riiablo 生产回放**：真实 World、事件、状态、序列、碰撞、AI 和资源加载器的 headless 测试；它证明 Riiablo 行为，不证明原版像素一致。

### 3. 同类型技能共享一次原版进程

重复启动原版会浪费采样轮次，也容易造成归属混乱。优先按技能族合并：

- 诅咒共享同一目标和 SC 施法窗口；
- Clay/Blood/Fire Golem 使用一次进程、一次 D2Gfx attach，按 F1/F2/F3 顺序施放；
- Raise Skeleton/Mage 可以共享尸体准备和出生窗口；
- Bone Wall/Bone Prison 共享 DD/清理观察设计；
- Teeth/Bone Spear/Bone Spirit/Poison Nova 分别保留自己的弹体资源和命中子效果，但采集器可以共用 D2Gfx 通道。

每个子技能仍要保存实际选中技能 ID、等级、输入 HWND、开始/结束窗口和归一化结果，不能只凭热键已发送推断技能生效。

### 4. 原版必须后台或最小化运行

允许的输入和控制：

- 只向已验证的 Diablo II HWND 发送 `PostMessageW`；
- 私有桌面、隐藏窗口、`SW_SHOWMINNOACTIVE` 或最小化渲染状态；
- 从只读观察器读取窗口、模块、场景、玩家和 unit 列表；
- 使用经过哈希和 ABI 校验的 native harness 生成尸体、怪物或目标。

禁止：

- 切换原版到用户前台桌面；
- `SwitchDesktop`、全局键盘输入、移动系统光标或抢占用户焦点；
- 用普通地面点击冒充 Iron Golem 的金属物品目标；
- 用自然怪物绘制冒充已归因的 Revive 身体；
- 在采集器没有 detach/cleanup 证据时继续下一轮。

原版一次 run 至少保存：

- run ID、job、原始 trace、summary、outer process summary；
- loader、D2Client、D2Common、D2Game、D2Gfx 哈希；
- native source/executable 哈希；
- `window_state`、foreground 观察值、screen 状态；
- `detached`、`cleanup_confirmed`、`cleanup_blocked`；
- 外层失败原因，尤其是 `Original exited`、WinError 299 或 snapshot race。

采集器成功但外层进程失败时，必须写成“collector passed / outer failed”，不能写成整个任务通过。

## 已验证的夹具和工具

### 基础原版角色

- 角色：`CXNecro`
- 角色类型：Necromancer
- 常用等级：20
- 常用技能等级：20
- 默认区域：Blood Moor
- 默认启动器：`D2v110各版本免CD全功能启动.exe`
- 所有技能切换通过私有 HWND F 键消息，并从玩家结构只读确认技能 ID/等级。

### 尸体夹具

原版使用：

`tools/original-observer/native-harness/d2game_fallen_death.cpp`

已验证 profile：

- `same-room-native-death`
- `same-room-native-death-preserve-corpse`
- `distance-14`
- `distance-15`
- `ring-4`
- `ring-5`
- `adjacent-room`
- `recovery`
- `recovery-reengage`
- `attack-direct`
- `attack-repeat`
- `attack-natural`
- `attack-natural-long`

Revive 当前使用 `same-room-native-death-preserve-corpse`：

- 生成 class 0 Fallen 尸体；
- 保存 corpse unit id、坐标、room 和死亡 ring；
- 采样器完成后清理除保留尸体外的 owned units；
- `identity.json` 明确记录 `corpse_id`、`corpse_x/y`、room 和 cleanup 状态。

### 怪物目标夹具

目标准备通过只读场景确认和有界 native spawn 完成。目标夹具必须保存：

- native/client unit id；
- class、坐标、room、map；
- 是否被客户端选中；
- 目标在技能前、技能中、技能后的 mode/health/corpse 状态。

Teeth 的 `required_id` 锁定曾有一次只通过工具单测、没有完成原版 world-entry 的情况；后续研究不能把那次锁定当作完整运行证据。

### 诅咒批次

工具：

- `tools/original-observer/necromancer_curse_batch.py`
- `tools/original-observer/jobs/necromancer-curse-sequence-private-desktop.json`
- `tools/original-observer/jobs/necromancer-curse-batch-private-desktop.json`

顺序技能 ID：Amplify Damage、Dim Vision、Weaken、Iron Maiden、Terror、Confuse、Life Tap、Attract、Decrepify、Lower Resist。

规则：同一目标可以共享批次，但覆盖层 ID、技能阶段和目标归属要分别保存。重叠覆盖层不能直接推断每个技能都有独立视觉层。

### 石魔批次

工具：

- `tools/original-observer/jobs/necromancer-golem-batch-private-desktop.json`
- `tools/original-observer/test_necromancer_golem_batch.py`
- `GOLEM_SKILL_ORDER=(75,85,94)`

一次采集顺序：Clay Golem → Blood Golem → Fire Golem。

成功 run：`20261202-003427-065f8d8c`。

已观察：出生、S1、WL、NU、DT、DD 主体阶段，以及 Fire Golem Holy Fire 前后层。未把这次结果扩大为攻击、受击、死亡和 GPU 完整生命周期通过。

Iron Golem 不得复用普通地面或怪物目标夹具。其原版采集需要经过 1.10f ABI 验证的已鉴定金属地面物品创建/选中流程；在具备该夹具前保持 `original_capture_blocked_missing_validated_metal_ground_item_fixture`。

### Revive 活动夹具

成功 run：`20261202-071331-d06b7e49`。

原始 trace：

`tools/original-observer/broker/20261121-165133-4490d598/runs/20261202-071331-d06b7e49/orchestrator/process-session/001-revive-d2gfx-minimized/d2gfx-call-trace.jsonl`

归一化证据：

`tools/original-observer/necromancer-revive-activity-draw-2026-12-02.json`

该 run 采到：

- Revive class 269 光效帧 2..24；
- 候选复生身体 FA token；
- 四组件 SH/TR/S1/RH；
- WL 296 次，NU 2028 次；
- 玩家 SC mode 10；
- 复生实体位置持续变化。

尸体 unit id 20 与 D2Gfx render index 19 只作为候选关联，不能写成指针级 identity。外层任务报告 `Original exited`，但 native collector detached/cleanup confirmed；这两个状态必须分开记录。

Riiablo 真实复生攻击回归：

- `BaalCrabSummonTargetLifecycleIntegrationTest`：11 项；
- `NpcAndPetCheckpointIntegrationTest`：11 项；
- `SummonOwnerWarpTest`：3 项；
- `NecromancerGolemReviveIntegrationTest`：6 项。

合计 31 项，验证 fallen1 尸体经过真实 Revive 流程后创建 NecroPet、绑定 owner、选中相邻 hostile，并进入 A1/`SkillCodes.attack`。

## Riiablo headless 测试规则

### Gradle

使用 JDK 17 和现有 Gradle 缓存。core 与 server:d2gs 分开运行：

```powershell
.\gradlew.bat '-Dorg.gradle.java.home=C:/Program Files/Java/jdk-17' `
  :core:test '-Pd2Home=G:/BaiduNetdiskDownload/Diablo II 1.10F' `
  --tests '*SpecificTest' --no-daemon *> tools/original-observer/specific-validation.log
```

不要在一个命令里给 `:core:test` 和 `:server:d2gs:test` 共用一个模糊 `--tests`，否则筛选可能只作用于最后一个任务或误跑整套测试。

当前 Revive 研究的关键命令：

```powershell
.\gradlew.bat '-Dorg.gradle.java.home=C:/Program Files/Java/jdk-17' `
  :core:test '-Pd2Home=G:/BaiduNetdiskDownload/Diablo II 1.10F' `
  --tests '*ReviveLocalMovementTest' `
  --tests '*StateOverlaySystemTest' `
  --tests '*NecromancerGolemReviveIntegrationTest' --no-daemon

.\gradlew.bat '-Dorg.gradle.java.home=C:/Program Files/Java/jdk-17' `
  :core:test '-Pd2Home=G:/BaiduNetdiskDownload/Diablo II 1.10F' `
  --tests '*BaalCrabSummonTargetLifecycleIntegrationTest' `
  --tests '*NpcAndPetCheckpointIntegrationTest' `
  --tests '*SummonOwnerWarpTest' `
  --tests '*NecromancerGolemReviveIntegrationTest' --no-daemon
```

### 测试夹具原则

- 真实 World、事件、状态、序列、碰撞和工厂优先；
- mock 只替代不可见资源、地图查询或 GPU 对象；
- 如果 mock zone 没有房间邻接语义，必须明确置空或补齐，不能把失败误判为 AI 错误；
- 全局 `Riiablo.engine`、`Riiablo.anim`、颜色表、资产管理器必须在测试结束时恢复；
- 测试必须检查实体 ID、owner、target、mode、sequence、casting 和 cleanup，而不是只检查 boolean；
- 采集失败要保留失败日志，不要删除或覆盖旧成功 run；
- `git diff --check`、JSON 解析和 broker cleanup 是结束前固定检查。

### 结论状态规则

- `observed`：原版实际采样到指定事件，但不自动代表完整生命周期；
- `partial`：有实证，但至少一个 required case 未覆盖；
- `pending/unverified`：证据不足，不能推断通过；
- `not_applicable_no_standalone_client_animation`：被动技能没有独立施法动画，应验证状态/召唤数值；
- `runtime_status=not_run_in_class_batch`：没有统一职业批次，不等于没有个体研究；
- native collector passed + outer failed：只写 collector 通过，外层任务仍失败。

## 亡灵巫师结束时仍保留的 backlog

这些是未闭合证据，不是已确认的大渲染错误：

- Iron Golem 原版金属地面物品夹具；
- Clay/Blood/Fire Golem、Skeleton/Mage、Revive 的原版攻击/死亡/最终移除；
- Bone Spirit class327 命中、Bone Wall/Bone Prison DD 清理；
- 诅咒刷新/到期和 GPU 最终表现；
- 被动技能完整等级/装备数值矩阵；
- GPU 像素、精确目标指针和网络延迟。

按本轮“渲染步骤大致相同”的标准，这些 backlog 不阻止开始下一个职业。若后续实际测试发现卡死、滑行、错方向、重复特效或缺失关键阶段，再回到对应技能做专项 follow-up。

## 下一聊天启动规则

新聊天应先读取本文件和：

- `docs/necromancer-skill-chat-handoff-2026-11-24.md`
- `tools/original-observer/class-skill-batch-2026-11-21/class-skill-inventory.json`
- 目标职业 manifest；
- `docs/class-skill-batch-workflow-2026-11-21.md`

新职业第一步：

1. 检查 `git status`，保留本目录所有未提交修改；
2. 不重做德鲁伊或亡灵巫师已完成的工作；
3. 先按技能族归并已有记录；
4. 选择一个真正缺证据的技能族，设计一次共享采集；
5. 先做一轮有界实际分析、修复和定向测试，再扩大采样；
6. 继续保持后台/无窗口和完整 cleanup 规则。

当前工作区中 `.tools/flutter` 属于另一个 `F:\3rd_src\wanxia-apk-analysis` 项目，必须保留并视为无关目录，不要纳入本轮技能提交。

本聊天不执行提交或推送；后续 Git 操作必须由用户单独明确授权。
