# Attract 客户端展示核对（2026-12-01）

## 单目标状态与范围视觉

Attract（skill86）的服务端使用 SrvDo59；Skills.txt 的客户端仍为 CltSt18、CltDo30，cltmissilec=cursecast、cltmissilea=curseattract。不能从它的单目标状态机制推断客户端没有范围效果，也不能把范围子效果等同于给范围内所有怪物施加 Attract。

既有 NecromancerCurseIntegrationTest 覆盖选中目标的 ATTRACT 状态、周围怪物的 AI 目标重定向以及不将目标重定向到自身。本轮在同一实际服务端事件链旁加入紧邻目标的第二只怪物，验证它不会同时获得 ATTRACT 状态。

## 新增客户端验证

- 在目标实体位置与点击坐标故意不一致时，cursecast 朝目标推进；cursecenter 生于选中实体位置，保持 CltDo30 范围视觉并选择 curseattract 子效果。子效果仅用于本地展示，不承担服务端伤害或状态；范围控制器不等待 DCC 就能退出。
- 从实际加载的 States 表验证 ATTRACT 对应 curse_hit 与 curseattract，通过 Overlay 表解析实际 DCC 路径，再打开本机 MPQ 读取方向数及帧数。该测试证明资源可用，不证明原版运行时播放顺序、调色或像素。

## 边界

本轮没有启动原版，没有改动生产实现。此前其他诅咒的采样不能充当 Attract 的原版动画证据，runtime_status 保留 not_run_in_class_batch。本地回归不等于原版画面一致，也不证明全方向、打断、目标移动、范围密度或完整子效果清理。

JDK17、D2_HOME 与 -Pd2Home 同时固定为 G:/BaiduNetdiskDownload/Diablo II 1.10F，core 定向任务使用 --no-daemon --max-workers=1。测试结果、源码快照、MPQ 头输出见 tools/original-observer/necromancer-attract-validation-2026-12-01/validation.json。未运行 D2GS；本轮仅修改测试与研究记录。

## 本轮结果

52项定向 core 测试全部通过，零失败、错误或跳过：客户端生命周期12、诅咒集成19、原生诅咒数据4、状态覆盖层17。实际目标标记 DCC 输出：

```text
ATTRACT_RESOURCE path=data/global/overlays/CurseAttractHarmEffect.dcc directions=1 frames=24
```
