# 牙：原版后台绘制与移动速度核对（2026-11-30）

本轮接续 `necromancer-teeth-presentation-analysis-2026-11-24.md`，保留此前 SrvDo008 权威弹体复用修复。没有把班级批次的 `not_run_in_class_batch` 解读为此前未研究。

## 原版运行证据

资源固定为 `G:\BaiduNetdiskDownload\Diablo II 1.10F`。运行 `20261130-090743-aa080ca9` 使用未切换为输入桌面的私有桌面 `riiablo_teeth_18a3beeae401`，D2Gfx 采集时窗口最小化。没有前台恢复、全局输入或系统鼠标移动。

归一化记录：`tools/original-observer/necromancer-teeth-original-draw-2026-11-30.json`，测试夹具为 `core/src/test/resources/original/necromancer-teeth-draw-1.10f.json`。两者保留原始 trace 路径和 SHA256。原始采集器通过，记录 5386 个导出事件，并确认 detach/cleanup；外层任务因原版退出后的快照 WinError299 失败。因此 runtime_status 保持部分观测，不能写作完整运行通过。

- Teeth 类别114有756次绘制，36个闭合批次各21枚，与20级扇形数量相符。
- 施法者采样含模式1、10（SC）。本次不是完整施法动作帧对齐。
- 动画采到3至29帧，之后保持29；表中虽有 SubLoop=1，本次没有回绕证据，保留客户端 CLAMP。
- 路径方向涉及0..63，并非32方向DCC索引。类别 ID 也不是唯一弹体 GUID。
- 飞行后另有8个闭合批次仍有亡灵巫师身体绘制而无牙，支持弹体消失。
- 未采到 teethexplode 类别204；不能据此宣称命中动画一致或原版缺少命中效果。

## 已确认差异与修复

唯一的路径方向56对应本次扇形中心 `(3,0)`。在帧29钳制前，以首个帧3的 `(356,250)` 为相对基准，每增加一个原生年龄步，屏幕位移为 `(12,6)`。按投影换算为每游戏刻0.75子格、每秒18.75子格。旧实现直接把表格 Vel=16 当作每秒世界速度，偏慢。

新增 `NativeTeethMotion`，按原生速度75%缩放、方向量化与fp16步进，接入 `ServerEntityFactory` 的格心初始化、速度及朝向，以及 `MissileCollisionSystem` 整数步进。其实现参照既有原生弹体适配和D2MOO路径规则。仅作用于teeth，不触发骨矛尾迹。中心方向新速度18.75/s；原表Range50未改。

`NativeTeethMotionTest`直接读取本次原版绘制夹具，在帧29前对唯一中心方向逐条比较相对屏幕轨迹，避免使用软件断点耗时推算原生速度，也避免把钳制后的相同动画帧当作相同年龄。另检查减速比例和适配范围。既有扇形与生命周期测试作为共享生产链路回归。

## 验证范围

本轮命令、XML、日志及计数见 `tools/original-observer/necromancer-teeth-validation-2026-11-30/validation.json`。JDK17、D2_HOME和-Pd2Home固定；core与D2GS分开执行，客户端测试无窗口。

这是原版绘制入口证据与客户端无窗口测试的局部对照。尚未完成原版命中204、完整施法帧对齐、冷加载的专门牙案例及最终GPU画面一致性验证。未将这些项目记作通过。本轮不新增提交或推送。

## 后续：整个扇形的轨迹对照

进一步使用同一原版运行的19个钳制前批次、399条绘制记录检查全部21条轨迹。原始顺序中，后35个批次的方向排列均与首批不同，因此“同一数组索引代表同一弹体”的初次测试失败，不能把这个失败解释为客户端轨迹偏差。首次失败XML及日志单独保留。

修订测试调用生产用 `ServerSkillSystem.nativeMultipleShotDirection` 生成扇形方向，再通过 `NativeTeethMotion` 计算原生速度与fp16位移；按方向、预测位置和每批次一对一消耗进行匹配。容差为每个屏幕轴约2像素，涵盖相减的两个整数绘制坐标的投影量化；独立计算观察到约1.18像素残差，原先1像素假设不成立；不是以方向编号冒充GUID，也没有忽略共享同一方向编号的侧翼。测试结果另存 `fan-followup-validation.json`，没有覆盖上一轮的验证档案。

同时检查命中代码：原始表的牙没有自定义服务端/客户端命中回调或CltHitSubMissile，但有 `ExplosionMissile=teethexplode`。当前 `MissileCollisionSystem` 单位碰撞分支已通过 `spawnNativeMapExplosion` 创建该子弹体，所以本轮没有据此修改命中展示。此项仅为代码链路核查，不能替代原版实际命中采集。本次后续没有启动原版。

## 后续：一次有界命中场景尝试

运行 `20261130-093903-ebcc8dba` 增加固定 class2/skill67/level20 的 `target_nearby_monster` 场景，替代向人物旁空地的默认点击。只选择血腥荒地中已加载、有位置、活体模式且屏幕可见的怪物；不追怪，没有目标就不发送输入。目标选择现由纯函数 `monster_target.select_visible_monster` 实现，并有正向选择、死亡/错误区域/缺失模式/离屏排除及场景限制测试。

该原版实例未找到合适目标，记录 `No living screen-visible Blood Moor monster; no approach/input sent`。因此没有施法输入，没有牙或命中绘制，不能把它列作动画对比通过。D2Gfx采集器自身通过（5358事件、detach及cleanup确认），外层仍在原版退出后失败。私有桌面 `riiablo_teeth_261db1f65f76` 未切换为输入桌面，无全局输入，独占游戏已关闭，无清理待办。

20项工具测试通过。详情见同目录验证档案中的 `impact-attempt.json` 和 `monster-target-tests.log`。本轮只尝试一次，随后推进骨墙原版证据核查，不以反复重启同一无目标场景替代命中证据。
