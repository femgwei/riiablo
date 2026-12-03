# Terror Client Presentation (2026-12-01)

Terror (skill 77) shares the Necromancer curse client callbacks `CltSt18` and `CltDo30`, uses `cursecast` as its cast carrier, and selects the skill-specific `curseterror` area/target resource. The existing production path creates the invisible `cursecenter` controller and emits the selected child without duplicating server damage.

Added a headless lifecycle case to `NecromancerClientLifecycleTest`. It verifies the real `InitSteps` advance, the `cursecenter` target controller, the selected child missile and its cleanup clock. The focused JDK17 core run passed 47 tests: client lifecycle 7, curse integration 19, native curse data 4 and StateOverlaySystem 17. No original Terror capture was attempted in this step; original frame/direction timing, overlay pixels, cleanup and GPU parity remain pending.

The class-batch `runtime_status` remains `not_run_in_class_batch`; this is an individual headless replay only.
