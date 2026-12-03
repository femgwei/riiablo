# 毒匕首：原版后台攻击绘制与客户端帧游标核对（2026-11-30）

## 本轮范围

延续此前的[客户端瞄准修复](necromancer-poison-dagger-targeting-analysis-2026-11-30.md)，补齐 skill73 的实际原版装备夹具、目标身份与攻击绘制证据。旧记录的 `not_run_in_class_batch` 是职业批次状态，继续保留；本轮独立采集状态另记。

只使用未显示的独立桌面与最小化窗口。没有切换输入桌面、全局输入或移动系统鼠标；Riiablo 仅运行无窗口测试。没有重复采集，也没有提交或推送本轮修改。

## 原版装备与目标准备

- `NecromancerPoisonDaggerEquipmentTest` 使用现有 ItemGenerator/ItemWriter 生成普通 `dgr`，再用严格 ItemReader 完整回读；验证近战匕首门槛、RARM 装备位置、16 点耐久与记录完整消费。
- 固定物品记录为 `tools/original-observer/fixtures/equipped-dgr-1.10f.d2i`，23 字节，SHA256=`05c18ae6c9fa4bf432e80e73f5272965122fd1ce6dc077f114fd40e5e67f7b64`。
- `poison_dagger_fixture.py` 仅接受工具生成的 class2、四个动作槽均为73、已学73等级20且空物品栏的专用夹具。插入该装备，固定主武器组，重新计算 D2S 长度和校验和。编排器沿用原有 CXNecro 备份流程，不修改个人存档。
- 根据用户授权，在独占后台游戏中准备 class19 怪物，返回 unit ID22；随后客户端确实选择 ID22。准备位置为玩家 `[4522,5642]`、怪物 `[4524,5644]`。没有修改目标属性、直接调用伤害函数或合成技能执行。
- 正常技能阶段向该实例 HWND 投递鼠标消息，使用游戏自身的靠近/攻击逻辑。准备阶段的原生生成调用与正常技能执行分开记录。

## 原版实际观察

独立运行 `20261130-180501-99632155`，桌面 `riiablo_poisondagger_e24e79351086`。原始 trace、实际 job、工作进程摘要、目标身份与采集源码快照已归档在：

`tools/original-observer/necromancer-poison-dagger-original-validation-2026-11-30/capture/`

原始 trace 的 SHA256 为 `4bbb2a18cdda13d71c1ffb7bfdd2370f50cf972cd596eebebf5ce0d96c988b35`。`normalize_poison_dagger_draw.py` 可从该次运行重新生成完整归并记录与 Java 回归夹具。

- 原生 D2Gfx 采集器返回 `passed`，共5341条入口事件，已 detach 且确认清理。外层任务在原版退出后返回 `failed`；不能将整个任务改写成成功。
- 玩家只读采样得到模式 `[1,7]`，实际观察到预期的玩家 A1=7。这里不是怪物 A1=4，也不是玩家 SC=10。
- 共220次玩家 A1 图层入口记录，十个 component 各22次；记录的动画帧为 `[1,2,3,4,7,9,10,11,13,15,16]`，包含第15帧。入口例为 D2Gfx ordinal10075。
- RH 元数据为 `dgr / A1 / 1ht`，RA 与 S3 使用 `1ht`，其余七组元数据使用 `1hs`，与 `NEA11HT.cof` 各 component 的 weaponClass 一致。复合文件本身为19帧。
- 根据 cell token 推导的候选路径中，LG/TR/RA/S1/HD/LA/S2/RH 八组 DCC 存在，均为19帧，能容纳所有已采样帧。
- SH 的 `NESHlitA11hs.dcc` 与 S3 的 `NES3litA11ht.dcc` 候选在本机 MPQ 中均无 DCC/DC6。它们是**入口元数据推导路径**，不是已观察到的实际资源文件名。夹具只装备匕首，没有盾；本轮没有证明这两组调用实际绘制了何种像素，不能据此添加虚构资源或宣布生产客户端缺图。
- 原始 path direction 为 `[0,58,59,60,61,63]`，不直接当作 DCC 方向索引。
- class19 有 DT70次、DD64次入口记录，但 class ID 不是 unit GUID，不能据此认定这些死亡记录一定属于 ID22，更不能区分物理击杀与毒素击杀。

## 客户端确定问题与修复

无窗口 World 使用真实 `CofManager → AnimDataResolver → SequenceHandler → AnimStepper → AnimationStepper` 和本机 COF/AnimData。首次以256的基础速率运行时，客户端浮点表现时钟出现 `[...14,16...]`，漏掉原版记录中出现的第15帧，而权威整数 AnimData 游标正常经过15。

修复限定在 `Casting.skillId=73`、正在执行 A1 的 `Sequence` 与当前 A1 模式：表现直接选择 `AnimData.frame >>> 8`，复用现有原生序列的整数游标分支。没有更改攻击速度公式、伤害关键帧、整个 Animation 的通用浮点接口或其他技能。

必须区分资源基础速率和实际装备速率：本轮原版夹具使用 `dgr`。新增参数化回归通过真正的 Player/CharData 与装备触发 SequenceHandler 的正常攻击速率计算，分别检查 `dgr`（预期307）与 `dir`（预期256）。逐 tick 对照表现帧与权威帧，并验证原版已采样帧可呈现、动作结束回到 NU；不从断点采集的毫秒时间推导原版攻击速度。

另有受控整数时钟回归验证变速、零速保持、权威游标回卷与解除技能分支后恢复 idle。该测试的直接游标回卷是受控输入，不代表额外复现了实际游戏中的同模式重播缺陷。原有加载中保持、冻结以及其他原生序列分支仍保留，并纳入相邻回归。

## 验证与可复现命令

**最终通过：33项 core、7项单独执行的 D2GS、43项 Python 观察器测试，共83项，零失败、错误或跳过。** 实际装备的本地时钟结果：dgr速率307、16个tick结束；dir速率256、19个tick结束。这些是 Riiablo 固定步测试结果，不是原版实测耗时。原始压缩 trace 哈希、归并夹具与生成的固定物品二进制均已重新核对一致，接收器空闲且无待清理的自有实例。

结果以 `tools/original-observer/necromancer-poison-dagger-original-validation-2026-11-30/validation.json` 与逐项 XML 为准；保留最初的装备断言失败、颜色初始化/资源候选失败和整数时钟修复前失败。

固定 `JAVA_HOME=C:\Program Files\Java\jdk-17` 与 `D2_HOME=G:\BaiduNetdiskDownload\Diablo II 1.10F`，每次同时传入 `-Pd2Home`，避免不同 MPQ 安装混用。core 完成后才运行 D2GS：

```powershell
.\gradlew.bat '-Dorg.gradle.java.home=C:/Program Files/Java/jdk-17' :core:test '-Pd2Home=G:/BaiduNetdiskDownload/Diablo II 1.10F' --tests '*PoisonDaggerOriginalDrawTest' --tests '*NecromancerPoisonDaggerEquipmentTest' --tests '*PoisonDaggerCursorInputTest' --tests '*NecromancerPoisonDaggerIntegrationTest' --tests '*NativeNecromancerPoisonDaggerDataTest' --tests '*AnimationStepperTest' --tests '*NecromancerBoneWallIntegrationTest' --no-daemon --max-workers=1
.\gradlew.bat '-Dorg.gradle.java.home=C:/Program Files/Java/jdk-17' :server:d2gs:test '-Pd2Home=G:/BaiduNetdiskDownload/Diablo II 1.10F' --tests '*D2GSSimulationAssemblyTest' --tests '*ServerEntityLifecycleTest' --no-daemon --max-workers=1
```

## 尚未覆盖

- 没有最终 GPU/后端像素对照，D2Gfx 入口记录不等于最终屏幕输出。
- 未确认原版目标的毒状态调色、命中准确时刻、毒素持续伤害和消退。既有本地状态/伤害测试不能代替这部分原版运行证据。
- 未证明 SH/S3 元数据与真实加载图像的映射。
- 未覆盖所有朝向、武器外观、攻击速度、打断与多人网络环境。
- 未在用户的前台游戏会话中重新验证瞄准手感。此前的输入修复证据继续独立保留。

本轮状态是 `observed_private_desktop_minimized_equipped_dagger_A1_partial`，不是完整动画等价。完成这轮有界资源/帧游标验证后可继续后续技能，剩余采集缺口保持明确。
