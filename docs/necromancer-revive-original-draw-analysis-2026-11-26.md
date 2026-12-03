# 复活：本地移动、灰色调色和支配骷髅加成

本轮针对用户报告的单机复活怪物不移动，以及灰色外观、支配骷髅加成两个疑问。
这些是已有 Revive 实现的遗漏；清单中的 `not_compared_in_class_batch` 不表示此前没有研究。

## 已确认的问题与修改

### 本地复活的物理体没有重建

`DeathHandler` 在怪物进入 DD 后移除 Box2DBody、Velocity、MovementModes、AIWrapper 等。
`ServerEntityFactory.reviveMonster` 原本已经恢复速度和移动模式，并注入 NecroPet AI。
客户端仅覆盖普通 `resurrectMonster`，玩家技能走独立的 `reviveMonster`，没有重新挂上物理体。
因此 AI 可以发出路径请求，而本地 Box2D 没有实体可推动，表现为站着不动。

`ClientEntityFactory` 现在让两个复活入口共用恢复方法，重建物理体标记、动画描述、包围盒和选择标记。
保留尸体实体 ID、原 MonStats 与技能槽；没有把所有复活怪物替换为骷髅。

另一个明确缺口是 Pathfinder 的主人跟随判定只认女武神。携带 MissA1/MissA2 的复活怪物
会把主人的位置套入敌人的远程射程停止条件，过早取消跟随。现在所有非被动、非骨墙宠物
都按其 ownerId 识别友方跟随目标；敌方追击仍使用原射程判断。

`ReviveLocalMovementTest` 使用真实客户端工厂、NecroPet、Box2D、前后同步系统，
把地图和直线路径请求作为受控夹具，验证复活后 AI 请求跟随、速度进入物理步进、位置提交。
这不是完整地图寻路或原版移动速度对比。

### 复活灰色状态未进入客户端调色

1.10f States.txt 的 revive 状态是 ID 96，`colorshift=73`、`colorpri=85`。
原 StateOverlaySystem 只选择 COLD/FREEZE/POISON 的状态色，忽略 REVIVE。
现在复活状态选择原版 PL2 色表第 73 行，逐动画层应用；更高优先级的元素状态仍可覆盖它，
移除后恢复组件原色。每次更新都会处理驻留图层，以支持状态先于素材加载到达。

测试直接读取本机 MPQ 中 ACT1/Pal.pl2 的第 73 行，验证其挂到动画层的 transform row 1，
不改写组件基础颜色，状态删除后清除。无窗口测试使用受控调色对象，不创建 GPU 纹理；
没有据此宣称最终 GPU 黑灰色输出与原版逐像素一致。

### 支配骷髅的伤害与生命公式算成零

Revive 的 `aurastat damagepercent` 使用：

```text
skill('Skeleton Mastery'.lvl) * skill('Skeleton Mastery'.par4)
```

SkillFormula 原本没有正确支持跨技能 `.lvl`、`.parN`；召唤生命 calc1 又没有传引用技能行。
现在支持这些参数，并为召唤公式区分 `.blvl`（学习点）与 `.lvl`（有效等级，含现有装备与状态加成）。
未拥有技能时，全技能状态加成不凭空赋予支配技能。

1.10f Skeleton Mastery Param3=5、Param4=10，因此支配骷髅每级给复活怪物增加 10% 伤害、
5% 生命；Revive 自身 Param1=200，另加 200% 生命。技能被称为 Skeleton Mastery，
其复活怪物加成确实属于原版表项。

集成测试覆盖无支配、无支配但有全技能状态、支配 5 级、支配 5 级再加 2 级四种情况。
基准生命 40 时对应 120/120/130/134；固定物理基础伤害 10 对应 10/10/15/17。
伤害通过实际 CombatSystem 结算检查，而非只检查属性字段。原有怪物弹体伤害回归单独涵盖
damagepercent 的快照、碰撞与结算。没有宣称所有怪物特殊法术均获同样物理加成。

### 复活光效位置与重复创建

通用 CltDo0 原先把 `cltmissilea=revivemedium` 当作从施法者生成的弹体。
现在成功复活后由权威路径在尸体位置生成 presentationOnly 的 revivemedium，客户端通用回调跳过
该技能，避免在施法者脚下额外出现一份。当前重建采用已观察的 medium 变体；small/large
选择规则未在原版运行时采齐，保持为未覆盖项。

## 原版最小化采集证据

任务 `necromancer-revive-d2gfx`，run `20261126-090911-e258bbca`。
本轮复用此前已有采集结果，没有前台恢复、抢焦点或全局输入。

- 原始：`tools/original-observer/broker/20261121-165133-4490d598/runs/20261126-090911-e258bbca/orchestrator/process-session/001-revive-d2gfx-minimized/d2gfx-call-trace.jsonl`
- 归一化：`tools/original-observer/necromancer-revive-original-draw-2026-11-26.json`
- 重建脚本：`tools/original-observer/normalize_d2gfx_necromancer_revive_trace.py`

原版沉沦魔尸体 class 0 / unit 28，坐标 (4521,5646)，施法者 (4521,5642)。
捕获 16 次 missile class 269 的绘制，全部 `window_state=minimized`，屏幕坐标固定 (256,264)，
时间 1109..2063ms。采样帧为 1,2,3,5,7,8,10,12,13,14,16,18,19,21,23,24。
实际 Revive.dcc 为单方向 25 帧；采样不等于每帧均已观察。

原生采集器 `passed`，5373 events，`detached=true`、`cleanup_confirmed=true`。
外层 process-session/broker 任务是 **failed**，原因为 `Original exited`。
两种状态分别记录，不能将整个任务写成通过。

公开重建 D2MOO 的 `source/D2Game/src/SKILLS/SkillNec.cpp`，SrvDo058 和
InitializeRevivedMonster 支持同实体复活、主人绑定、REVIVE 状态、重新调度 AI 的设计。
源码推断、原版绘制采样、Riiablo 无窗口测试是不同证据层级。

## 验证和剩余范围

JDK 17，Gradle 既有缓存；core 与 server:d2gs 分开执行。
最终 core 9 个测试类共 74 项、d2gs 2 个测试类共 7 项，合计 81 项全部通过，
0 失败、错误或跳过。`git diff --check` 通过。
最终逐项 XML、准确数量和命令归档在
`tools/original-observer/necromancer-revive-validation-2026-11-26/validation.json`。
日志为 `necromancer-revive-validation-2026-11-26.log` 和
`necromancer-revive-d2gs-validation-2026-11-26.log`。

原版复活怪物的持续运动、攻击、灰色最终绘制、small/large 光效、到期消失均没有匹配的
运行时双端比较，`individual_runtime_status=observed_minimized_d2gfx_partial`。
本轮完成确定遗漏的实现与定向回归，不把这些未采集项标成 runtime passed。

结束检查：broker ready、active/child_pid 为空、cleanup_blocked=false，无残留原版进程。
保留现有无关修改、接收器 heartbeat、`.gradle-user/` 与 `.tools/flutter/`；后者是另一个
Flutter checkout，未当成本轮技能工作处理。未提交或推送。

## 活动窗口 follow-up（2026-12-02）

本次补充复用私有接收器进行一次有界隐藏采样，run `20261202-071331-d06b7e49`，job
`necromancer-revive-d2gfx`。准备夹具成功生成并保留 class 0 Fallen 尸体：客户端 unit id 20，
位置 (4528,5641)；技能输入通过该 Diablo II HWND 的 `PostMessageW` 定向投递到尸体投影点。
采样窗口要求 minimized。初始快照与采样设置时记录的 foreground HWND 数值相同，均是目标
游戏 HWND；任务没有调用前台激活 API、没有全局输入或系统光标移动。该 HWND 值如实保留，
不能把它写成“原版从未是 foreground”。

原始 D2Gfx trace：
`tools/original-observer/broker/20261121-165133-4490d598/runs/20261202-071331-d06b7e49/orchestrator/process-session/001-revive-d2gfx-minimized/d2gfx-call-trace.jsonl`。
可复查汇总：`tools/original-observer/necromancer-revive-activity-draw-2026-12-02.json`；
归一化器及映射测试分别是
`tools/original-observer/normalize_d2gfx_necromancer_revive_activity_trace.py` 和
`tools/original-observer/test_normalize_necromancer_revive_activity_trace.py`。

这次 trace 新增了与尸体对应的候选 body slot：prepared client unit id 20 与 D2Gfx
`unit_index=19` 相差 1，token 为 `FA`，主体四组件 `SH/TR/S1/RH` 各 581 次；采到
`WL` 296 次和 `NU` 2028 次，方向 8/56（另一个早期样本为 40），约 82 个屏幕位置。
同一 trace 的玩家 `NE/SC` 为 D2Gfx mode 10，独立只读动画采样也观察到 mode 10。
这表明单次复活后能看到原怪物主体进入活动绘制；但 unit_index 不是原生指针，且该字段
含义可能随 unit type 不同，故该身体归属仍是候选关联，不能提升为指针级 identity 证明。

复活光效 class 269 在尸体附近采到 12 次提交，帧为 2,4,...,24，direction 20，
屏幕位置 (416,264)，约 1235..3375ms。它补齐此前 16 次爆发样本后半段的可见帧；
两次稀疏命中都不是完整每帧 dump，也不代表最终 GPU 画面。

原生采集器 `passed`、8525 events、`detached=true`、`cleanup_confirmed=true`；trace
每个 D2Gfx export 的状态为 minimized。准备器也通过并 detached/cleanup confirmed。
外层结果仍是 **failed**：捕获完成后的快照返回 WinError 299 部分读取竞争，随后报告
`Original exited`，目标进程结束。因此整体 job 不标成通过；没有残留接收器子任务，broker
回到 ready、`cleanup_blocked=false`。

JDK 17 的 core 定向验证 24 项通过：`ReviveLocalMovementTest` 1、`StateOverlaySystemTest`
17、`NecromancerGolemReviveIntegrationTest` 6；无失败/错误/跳过。Python 归一化器和石魔
批次契约测试共 7 项通过。日志：
`tools/original-observer/necromancer-revive-activity-validation-2026-12-02.log`。

这次没有发现新的生产缺陷，所以没有改动技能实现。新证据仅把“原版主体的 WL/NU 绘制
活动”和光效后半程推进到 observed partial。攻击模式、方向转向规则、准确路径/速度、灰色
最终 GPU 调色、受击、过期/死亡和最终清理仍待采；outer job 失败边界仍保留，
`runtime_status` 继续是 `not_run_in_class_batch`。

## 复生 AI headless follow-up（2026-12-02）

为确认本地修复没有只恢复移动而遗漏战斗，追加了端到端的真实复生攻击决策用例，并重跑
JDK 17 core 定向回归，共 31 项通过：

- `BaalCrabSummonTargetLifecycleIntegrationTest` 10 项：复生尸体作为最新 owned child
  插入目标槽，保留 owner 与 target order；新增测试从真实 fallen1 尸体开始，运行
  ServerSkillSystem Revive 处理和 ServerEntityFactory 恢复，再由该复生 NecroPet 获取
  邻近 hostile zombie，进入 `ATTACK` 并创建 A1 sequence 与 `SkillCodes.attack` casting；
- `NpcAndPetCheckpointIntegrationTest` 11 项：NecroPet 普通分支在有效敌人上进入
  `ATTACK`，并发出 `SkillCodes.attack`；带 Skill1 的分支仍独立进入 `CAST`；
- `SummonOwnerWarpTest` 3 项：主人位移后清理缓存目标和移动状态；
- `NecromancerGolemReviveIntegrationTest` 6 项：复生入口、属性、presentation burst 和
  原有 owner/奖励标记回归。

`BaalCrabSummonTargetLifecycleIntegrationTest` 现在 11 项；其余三个测试类分别 11、3、6 项。
日志和汇总在 `tools/original-observer/necromancer-revive-ai-validation-2026-12-02.log`，
并已加入 `tools/original-observer/necromancer-revive-activity-validation-2026-12-02.json`。
受控用例把 mock zone 中未定义的房间邻接置空，只保留同地图与相邻坐标关系；不会声称地图
寻路几何经过验证。这组测试证明 Riiablo 的复生 AI 攻击分支已经进入真实复生生产链路，但
属于无窗口受控夹具；原版采样没有明确暴露复生目标的攻击绘制，不能用这组测试代替原版
攻击动画证据。
