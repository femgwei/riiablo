# Decrepify 客户端动画时钟核对（2026-12-01）

Decrepify（skill87）在 Skills.txt/States.txt 中同时修改 velocitypercent、damagepercent、damageresist 和 attackrate，客户端标记为 cursedecrepify，施法链使用 cursecast 与 cursecenter。

本轮用真实 Decrepify 状态、SK 怪物 COF 和权威 AnimData 复现了一个客户端展示缺陷：服务端 AnimStepper 已将攻击/行走帧速率缩放到诅咒后的速率，但 resident AnimationStepper 仍按基础 Animation 时钟播放，导致怪物画面先于移动与命中游标。生产修复让 Decrepify 状态期间的表现直接跟随权威 AnimData 游标，同时保留 24.8 小数进度；解除状态或零 override 后恢复/保持对应时钟。

最终定向回归共72项通过，零失败、错误或跳过：DecrepifyPresentationClockTest 2、MonsterSpeedCompositionTest 4、AnimationStepperTest 14、NecromancerClientLifecycleTest 8、NecromancerCurseIntegrationTest 19、NativeNecromancerCurseDataTest 4、StateOverlaySystemTest 17。JDK17、D2_HOME 与 -Pd2Home 固定为 G:/BaiduNetdiskDownload/Diablo II 1.10F；core 串行执行，未运行 D2GS。

原版 Decrepify 没有在本轮采集。原版帧/方向、调色、目标覆盖层和 GPU 像素仍待核对；本地时钟回归不能替代原版实时证据。runtime_status 继续保持 not_run_in_class_batch。
