# Weaken 原版采集夹具核查（2026-11-30）

本轮尝试使用已授权的后台目标准备器采集 Weaken（skill72）。第一次自动入口未进入测试世界；第二次 `20261130-131859-014faf9e` 成功进入、生成并选中了固定目标，D2Gfx采集器通过。

但输出没有产生 Weaken 的 `curseweaken` 类183：实际记录为 `curseamplifydamage` 类181共518次，另有 `cursecast` 类147共6次、`cursecenter` 类191共10次、目标overlay69共32次、overlay128共68次。这不是 Weaken 原版运行证据。

后续已确认原因：`necromancer-weaken-private-desktop.json` 的 `background_probe` 误写为 `amplify-d2gfx`，worker实际读取的是 `necromancer-amplify-d2gfx.json`，技能66。虽然旁边的Weaken采集任务文件写了72，它并未被路由加载。先前把问题归因于游戏内技能切换不可靠的判断不成立，实际原版输出符合被错误路由的任务。

已增加独立 `weaken-d2gfx` 入口和 `--weaken` worker参数，读取Weaken任务文件；任务加载时验证技能编号，并测试入口、worker参数、采集文件、目标准备和SC模式编号。这次错误未用于客户端生产修改。原错误记录保留并补充已确认原因，见 `tools/original-observer/necromancer-weaken-validation-2026-11-30/weaken-fixture-failure.json`。修正后的实际绘制与修复另见 `docs/necromancer-weaken-original-analysis-2026-11-30.md`。
