# Confuse Client Presentation (2026-12-01)

Confuse (skill 81) uses the same client start/do callbacks as the other Necromancer curses: CltSt18, CltDo30, cursecast and cursecenter. Its server callback remains distinct at SrvDo61, while the client area/target resource is curseconfuse.

Added a headless lifecycle case to NecromancerClientLifecycleTest. It verifies native InitSteps, the cursecenter target controller and the skill-specific curseconfuse child. The focused JDK17 core run passed 48 tests: client lifecycle 8, curse integration 19, native curse data 4 and StateOverlaySystem 17. No original Confuse capture was attempted; original frame/direction timing, overlay pixels, cleanup and GPU parity remain pending.

The class-batch runtime_status remains not_run_in_class_batch; this is an individual headless replay only.
