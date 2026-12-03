# Weaken 原版绘制与目标标记阶段（2026-11-30）

前一轮的“技能编号写72但运行输出Amplify”已查明为本地路由错误：Weaken私有桌面入口误指向 `amplify-d2gfx`，worker因此加载skill66。详见 `necromancer-weaken-fixture-analysis-2026-11-30.md` 与其保留的失败记录。修正后增加独立 `weaken-d2gfx` 探针、`--weaken` worker参数及加载期任务技能校验；路由测试确认最终文件和scenario均为72，入口参数和私有桌面前缀也与Weaken一致。

## 原版后台运行

run `20261130-153647-f8708612` 使用固定1.10f资源、CXNecro与后台准备的class19怪物。准备器返回目标17，施法消息选中目标17；目标属性未改。环境为独立未显示的私有桌面，D2Gfx采集最小化。无全局输入、桌面切换或对原版画面截图。

采集器通过，5276个事件、detach和cleanup均确认；外层在原版退出后失败，独占游戏随后关闭，无清理待办。任务完成状态与采集器状态分开保存。

D2Gfx绘制参数中看到：

- `cursecast` class147：6次，帧9、11、12、14、16、18。
- `cursecenter` class191：11次，帧0、1。
- Weaken范围动画 `curseweaken` class183：**812次**，帧3–19。
- Amplify专用 `curseamplifydamage` class181：**0次**。
- 目标上短期overlay69：21次，帧1、3–9。
- 持续overlay130：60次，首个采样tick晚于overlay69最后采样tick。

短暂效果和持续标记分阶段出现，支持两阶段展示。数据不包含唯一overlay或DCC GUID，不能把所有绘制逐条归到目标17；类别号也不是弹体实例ID。原始D2Gfx cell方向字段不作DCC方向索引，debugger elapsed_ms不作原生动画时钟。此次采样未涵盖完整过期和移除阶段，也不宣称GPU像素相同。

原始trace、hash、完整抽取行与任务/准备身份副本见 `tools/original-observer/necromancer-weaken-original-draw-2026-11-30.json` 和 `.../necromancer-weaken-validation-2026-11-30/capture/`。测试夹具为 `core/src/test/resources/original/necromancer-weaken-draw-1.10f.json`。

## Riiablo修复

共享状态渲染已处理`CltSt18 cursecast`和`cursecenter`范围效果，但持续状态标记只为Dim Vision与Amplify Damage等待起手阶段。现将Weaken加入相同阶段门控：状态激活先显示其castOverlay；one-shot仍活跃时不并列显示States.txt持续overlay；one-shot结束后启用持续标记，状态移除时仍只清除自身标记。

将原版Weaken绘制fixture加入 `NecromancerClientLifecycleTest` 的起手轨迹验证，并给`RecordingOverlayManager`一个可控的one-shot状态，在Weaken阶段测试中检查延迟启用与独立清理。

验证：41项core、7项D2GS、39项Python，共87项通过。此前core与D2GS同时启动导致JVM因系统内存压力失败；等待D2GS退出后，core以 `--max-workers=1` 单独重跑通过。首次并发失败日志保留，不计入通过。

未完成精确生命周期到期、目标overlay唯一实例归属、最终DCC后端和GPU像素验证。修正后的原版画面证据足以确认技能路由和基本效果阶段；尚未对其他未覆盖技能完成运行时验证。本轮不提交或推送。
