# 亡灵巫师诅咒技能合并绘制核对（2026-12-01）

本轮按“渲染步骤相同，不要求像素一致”核对了八个有独立 client effect 的诅咒：Dim Vision、Iron Maiden、Terror、Confuse、Life Tap、Lower Resist、Decrepify 和 Attract。技能选择与目标均由原版内存只读回读确认；输入只通过最小化私有桌面中已校验的 Diablo II HWND 定向投递，没有全局输入、前台切换或分辨率变化。

## 合并方式

首先给 CXNecro 建立 F1–F8 的固定技能热键，每次投递后从玩家技能结构只读确认技能 ID 和等级。目标由受限原生 helper 生成 class 19 怪物，不改目标属性；一次合并序列在同一 D2Gfx attach 中对同一目标快速依次施放数个诅咒，Attract 保持最后。每个动作保留选中技能、目标身份、D2Gfx elapsed time 和客户端动画样本。

运行中发现自然怪物会杀死或赶走受控目标，因此完整八技能一次序列没有继续使用已死亡目标。随后改成两组单 attach 序列，并对未出现独立 target overlay 的 Decrepify/Attract 做了一个仅针对缺失阶段的二技能补采。没有重新采 Dim Vision、Iron Maiden 或 Terror。

## 结果

八个技能的技能读回和施法模式步骤均已观测：F1–F8 分别选择 71、76、77、81、82、91、87、86，等级均为 20；只读 D2Client 样本在每次定向输入后都观测到 Necromancer SC 模式 10。五技能序列的模式切换样本位于 1218、2375、3453、4562、5687 ms；Lower Resist/Terror/Attract 的三技能序列位于 1266、2391、3516 ms；Decrepify/Attract 补采位于 1297、3047 ms。

D2Gfx cell trace 看到共同覆盖层 ID 69。Dim Vision 的目标覆盖层 ID 129 与此前的原版 dimvision 证据一致；Iron Maiden、Terror、Confuse、Life Tap、Lower Resist、Decrepify 分别在对应选中技能后的绘制窗口内出现不同数值的覆盖层 ID 131、132、135、134、137、136。三技能和二技能序列里 Attract 的新覆盖层被此前诅咒效果遮住；随后在无先前诅咒的干净目标上单独采集 Attract，得到 overlay ID 133，覆盖层帧样本为 1、2、4、5、6、8、9、10、12、13、14、15、16、17、18、20。

各资源的 MPQ 表行声明了相应技能覆盖层资源；本轮没有独立解码 131、132、134、135、136、137 与 Overlays.txt 符号行之间的数值映射，因此记录为按已确认技能和时间窗口关联的 D2Gfx overlay ID，不把它们伪称为已证明的资源名称。观察到的 DCC 帧号范围是采样子集，不代表全方向、全帧播放。

原始证据与逐项帧集合见 `tools/original-observer/necromancer-curse-draw-evidence-2026-12-01.json`。六个 D2Gfx helper 均报告 `detached=true`、`cleanup_confirmed=true`。外层 orchestrator 因原版在会话 stop/下一批确认前退出而把作业标为失败；每项已完成的 action 和 native helper 结果仍分别保存，不能把外层失败改写成整批成功。

## 结论与未覆盖项

在当前用户标准下，八个诅咒的选中技能、SC 施法步骤和至少一个独立 target overlay ID 绘制样本均已观测。Attract 的独立层需要使用未叠加其他诅咒的目标才在有界采样中出现。仍未核对原版 refresh/expiry/打断清理、全部 DCC 方向/帧及 GPU 调色遮挡；Riiablo 生产链路的既有无窗口诅咒测试不是这些原版证据的替代。

这些单项原版采集不会把职业 manifest 的 `runtime_status` 改成 class-batch 已运行；所有八项保留 `not_run_in_class_batch`，只更新 `individual_runtime_status` 和比较进度。
