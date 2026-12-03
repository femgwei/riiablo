# Lower Resist 客户端展示核对（2026-12-01）

Lower Resist（skill91）使用 CltSt18/CltDo30、cursecast 和 curselowerresist。Skills.txt 同时声明 fire/light/cold/poison resistance 四个服务端状态贡献；States.txt 使用 curselowerresist 持续标记和 curse_hit 施法命中覆盖层。客户端范围视觉不应被误解为把四种抗性贡献施加到范围内每个单位。

新增客户端生命周期用例：失效点击坐标下，cursecenter 仍使用目标实体位置并发射 curselowerresist。服务端/原生诅咒测试继续验证数据表状态和抗性贡献。此前新增的 Decrepify 动画游标修复也纳入本轮回归。最终 59 项 core 定向测试通过：客户端生命周期13、诅咒集成19、原生诅咒数据4、状态覆盖层17、Decrepify时钟2、怪物速度4。

没有启动原版 Lower Resist；原版帧、方向、覆盖层调色、GPU像素和清理时刻待采集。runtime_status 保持 not_run_in_class_batch。
