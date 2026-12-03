# Poison Nova Hit and Terminal Cleanup Follow-up (2026-12-01)

The earlier minimized 1.10f draw sample contains 719 missile class-118 draws, frame 0 through 29, and 52 sampled ring directions. It did not include a controlled target; it cannot establish hit timing or native final removal. This follow-up reuses that original evidence and does not launch the original again.

Added a headless production integration case using ServerSkillSystem, MissileCollisionSystem, the real poisonnova row, 64 cast-time missiles and the same deterministic target position already used by the existing poison-hit test. It advances the native fixed-step simulation through the row's 30-frame Range, verifies that the target received poison before expiry, and verifies all 64 missile entities have been removed at the terminal frame. Existing tests continue to cover unique targets across the shared hit gate, poison immunity, cast-time mastery/pierce snapshots and native motion.

The focused JDK17 core run passed 6 tests: NecromancerPoisonNovaIntegrationTest (4), NativePoisonNovaMotionTest (1), and NativeNecromancerPoisonNovaDataTest (1). There were zero failures, errors or skips. D2GS was not run. The first bounded test attempted a target at the nominal outer radius (0,16); it did not intersect a sampled path and was rejected as a fixture choice. The retained final fixture uses the existing observed hit position (5,0) and does not weaken the collision assertion.

The test establishes Riiablo's target hit and terminal cleanup against the fixed native missile row. It is not new original timing evidence. Retail final removal, raster/GPU output, and every ring lane's hit ordering remain outside this follow-up.
