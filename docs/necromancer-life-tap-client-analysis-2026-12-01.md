# Life Tap 客户端展示核对（2026-12-01）

## 范围与已有证据

Life Tap（skill82）使用 CltSt18、CltDo30；施法载体为 cursecast，范围子效果为 cursereversevampire。States.txt 的 lifetap 状态以 curse_hit 为一次性施加覆盖层，cursereversevampire 为持续标记。已有 StateOverlaySystemTest 验证各诅咒状态根据实际 States 表安装覆盖层并在移除后清理；已有 NecromancerCurseIntegrationTest 验证治疗量及 snapshotOnly 客户端不能重复治疗。

本轮没有原版 Life Tap 采集，不借用其他诅咒的历史绘制作为本技能运行证据。此前 Iron Maiden 采集有调试附加/目标可见性问题，本轮没有重复启动原版。

## 新增有界验证

在 NecromancerClientLifecycleTest 中增加两个用例：

- 为选中目标提供真实位置，同时传入失效指针坐标；验证施法载体朝向目标推进，cursecenter 出生在目标实体位置，选择 cursereversevampire，发射的子效果仅负责本地展示。独立验证不可见范围控制器无需加载 DCC 即按时退出。
- 从实际加载的 States 表核对一次性和持续覆盖层键，并打开本机 MPQ 中 CurseArea、CurseCast、CurseHit、CurseRevVampireHit、CurseReverseVampireEffect 五个 DCC，读取方向数和帧数。资源存在不代表该次攻击实际播放了资源；尤其 CurseRevVampireHit 的运行时触发仍待原版证据。

没有发现足以确认并修复的 Life Tap 专属生产展示缺陷。本轮不增加推测性的吸血命中闪光，也不更改治疗、伤害或网络行为。此前关于“近战吸血”的检查重点不代表技能仅对近战生效：既有集成测试还覆盖物理弹体命中的治疗。

## 验证环境与限制

固定 JDK17，D2_HOME 与 Gradle -Pd2Home 均指向 G:/BaiduNetdiskDownload/Diablo II 1.10F；只运行筛选后的 core 任务，--no-daemon --max-workers=1。逐项 XML、真实 DCC 头输出、日志和源码哈希见 tools/original-observer/necromancer-life-tap-validation-2026-12-01/validation.json。

未运行原版，未提交 GPU 绘制；不能确认原版的施法/目标阶段先后、覆盖层调色和遮挡、所有方向、命中闪光触发及原版移除时刻。控制器退出不等于已经验证冷加载子效果和持续覆盖层的完整清理。保留 runtime_status=not_run_in_class_batch，单项状态为 headless 验证、原版待采集。

## 本轮结果

定向 core 共50项通过（客户端生命周期10、诅咒集成19、原生诅咒数据4、状态覆盖层17），无失败、错误或跳过。仅新增测试和证据记录，未更改生产实现，也未运行 D2GS。

实际 MPQ 头输出：

```text
LIFE_TAP_RESOURCE path=data/global/missiles/CurseArea.dcc directions=16 frames=20
LIFE_TAP_RESOURCE path=data/global/missiles/CurseCast.dcc directions=1 frames=25
LIFE_TAP_RESOURCE path=data/global/overlays/CurseHit.dcc directions=1 frames=10
LIFE_TAP_RESOURCE path=data/global/overlays/CurseRevVampireHit.dcc directions=1 frames=13
LIFE_TAP_RESOURCE path=data/global/overlays/CurseReverseVampireEffect.dcc directions=1 frames=29
```
