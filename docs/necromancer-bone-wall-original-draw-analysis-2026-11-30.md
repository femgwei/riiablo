# 骨墙原版生成与持续绘制核对（2026-11-30）

本轮先完整复用 `bone-prison-background-comparison-2026-11-19.md` 的背景：骨墙/骨牢共用 class344、token BW，但此前实测的骨牢 NU/DT 方向规则不能直接外推到骨墙。骨墙已有服务端几何、生命、碰撞与控制段测试；本轮补充本地施法后的原版实际绘制。

## 原版证据

运行 `20261130-094136-ed98815e` 使用 `G:\BaiduNetdiskDownload\Diablo II 1.10F`、CXNecro、骨墙78级别20。私有桌面 `riiablo_bonewall_987c6a1b8bf9` 未切换为输入桌面。进入菜单的可见策略仅作用于该未显示桌面，实际采集窗口最小化。施法由指定HWND的窗口消息完成，无全局输入或系统鼠标移动。

采集器记录5332个导出事件，状态passed，断点恢复、detach与cleanup均确认；外层任务在原版退出后失败。因此runtime_status保持 `observed_private_desktop_minimized_birth_idle_partial`，不能将整个运行写作通过。独占游戏已关闭，cleanup_attention_required=false。

归一化文件 `tools/original-observer/necromancer-bone-wall-original-draw-2026-11-30.json` 及测试夹具 `core/src/test/resources/original/necromancer-bone-wall-draw-1.10f.json` 记录原始trace路径、SHA256与全部482条BW/TR提交：

- S1：212次，覆盖帧0–23，direction字段均为0。
- NU：270次，均为帧0，direction字段均为0。
- 原始cell标识为type1、class344、token BW、TR、lit、hth。

这些是D2Gfx导出入口的cell参数，并非最终后端像素，也不是骨牢专用D2CMP方向选择钩子的独立证据。`unit_index=344`仅是类别，不能据此统计唯一骨墙段数。软件断点耗时不代表原生动画速度。原始日志压缩副本和任务摘要保存在验证目录的capture子目录。

## 已确认差异与修复

`ServerSkillSystem.createBoneWallSegment` 原先只根据summode设置CofReference模式，没有建立S1完成后的NU序列；BoneWall AI本身是空更新，不提供此转换。现在为S1创建标准Sequence(S1, NU)，使原生动画完成事件进入持续模式。

`DirectionResolver`此前仅对骨牢NU/DT固定方向0；骨墙仍按普通单位朝向选择。现将本次观测到的骨墙S1/NU加入同一展示规则，保留服务端Angle。骨墙DT/DD没有本次观测，仍走普通方向处理；既有边界测试改为检查未采集的DD。

首次生产链路测试还发现生成帧15缺失，失败XML与日志保留。独立浮点播放时间在整数帧边界会产生重复/跳帧，不能只补Sequence就称为24帧已经完整播放。`AnimationStepper`现仅对骨墙S1使用已有服务端AnimData整数游标，与既有原生序列同步路径一致；其余动画仍沿原路径。本轮复测额外加入三种石魔的6项生成动画回归。

`NecromancerBoneWallIntegrationTest`新增用真实MPQ COF/AnimData和生产ServerSkillSystem、SequenceHandler、AnimStepper、AnimationStepper、DirectionResolver的无窗口测试，核对成功施法后S1序列、全部24个生成帧、完成转NU及方向0。测试工厂负责实体分配，不冒充真实地图分配或GPU上传验证。

## 验证与剩余边界

结果、命令、XML与日志见 `tools/original-observer/necromancer-bone-wall-validation-2026-11-30/validation.json`。JDK17，D2_HOME与-Pd2Home均固定原版1.10F路径；core和D2GS分开运行。

本轮未核对各段的真实唯一身份、逐段生成时刻、墙体几何与遮挡、死亡/尸体绘制、24秒到期规则、控制段被击杀联动及最终GPU输出。当前ServerSkillSystem一次性建立整条线，原生maker逐格生成的时间差仍待专门状态采集，不能把本轮S1帧覆盖视为逐段生成时刻一致。没有修改这些未验证行为。

此前牙的命中场景尝试未找到可见活怪物，未发出技能输入；其缺口独立记录于牙分析文档，未被本轮骨墙证据替代。本轮不提交或推送。
