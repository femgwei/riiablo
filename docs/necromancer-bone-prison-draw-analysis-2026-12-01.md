# 亡灵巫师 Bone Prison 绘制步骤归并（2026-12-01）

Bone Prison（skill 88）原先在 manifest 中仍是 `not_compared_in_class_batch`，但仓库已有两次有效的私有桌面原版采集，不能把它当成完全空白项重做。

## 已有原版证据

状态批次 `20261119-164730-e51b4876` 在独立非输入桌面运行裸装 `CXPrison`，由原版正常服务端调度创建 12 个骨牢段。原版和客户端状态各记录 681 个连续帧、8,076 个状态样本。12 段全部是 class 344、token `BW`，环绕目标的固定相对格坐标为：

```text
(-1,-4), (1,-4), (3,-3), (4,-1), (4,1), (3,3),
(-1,4), (1,4), (-3,3), (-4,-1), (-4,1), (-3,-3)
```

每段都经历 NU → DT → DD 的状态转换；生成后约 610 个游戏帧进入 DT，DT 持续 15 帧后进入 DD。采集结束时尸体仍在，因此不能从这次记录推断最终删除时间。

绘制批次 `20261119-171434-f31bd09a` 在同类私有桌面和正常调度期间观察普通分层提交、DCC 选择和返回三条调用链。12 段共获得 708 个一一匹配的提交、708 个 DCC 选择和 708 个返回：

- NU：528 次，资源为 `data/global/monsters/BW/TR/BWTRlitNUhth.dcc`，4 方向、1 帧；
- DT：180 次，资源为 `data/global/monsters/BW/TR/BWTRlitDThth.dcc`，4 方向、15 帧，帧 0..14 均出现；
- 所有观测到的 DCC 方向均为 0；服务端路径方向仍保留为独立的玩法朝向。

这些记录证明了原版普通骨头层的生成数量、固定排列、资源、方向和死亡动画帧范围。它们不是 GPU 像素、完整调用栈或完整生命周期证明。

## Riiablo 对照和验证

当前实现已修复并验证以下差异：

1. 12 段都使用同一个 `bonewall/BW` class 344 行，不能按 `hcIdx` 轮换到议会成员 class 345..347；
2. 服务端 `Angle` 保留每段指向中心的玩法朝向；
3. 客户端 `DirectionResolver` 对 Bone Prison 的 BW/NU、BW/DT 选择原版观测到的 DCC direction 0，不把服务端朝向错误地当成骨头素材方向；
4. 几何偏移、class 344、BW token、COF/DCC 方向和 NU/DT 帧数由实际 MPQ 与原版 fixture 对照。

定向 JDK 17 core 回归命令覆盖 `BonePrisonOriginalLayerTest`、`BonePrisonOriginalStateTest`、`NecromancerBoneWallIntegrationTest` 和 `NativeNecromancerBoneWallDataTest`，共 24 项任务级测试通过，0 失败、错误或跳过；日志位于 `tools/original-observer/necromancer-bone-prison-followup-validation-2026-12-01.log`。

## 尚未覆盖

- DD/尸体分支的实际 D2Gfx 提交和方向/帧选择；
- 骨牢尸体最终清理时间；
- 独立客户端 CltDo 施法输入链，而不是服务端 target-mode cast；
- 其他绘制分支、额外出生特效、遮挡和 GPU 像素。

因此本轮把 Bone Prison 从“完全未比较”更新为“原版 NU/DT 普通绘制步骤部分核对”，保留 DD、清理和完整客户端生命周期缺口。`runtime_status` 仍为 `not_run_in_class_batch`，因为这些是独立原版采集，不属于统一职业批次。
