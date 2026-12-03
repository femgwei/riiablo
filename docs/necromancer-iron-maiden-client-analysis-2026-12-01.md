# Iron Maiden Client Presentation (2026-12-01)

## Existing Evidence

Iron Maiden (skill 76) had no individual original-draw record in the Necromancer manifest. The existing NativeNecromancerCurseDataTest and NecromancerCurseIntegrationTest cover its target state, duration, physical reflection and damage ownership; these are gameplay tests, not client-animation evidence.

The 1.10f Skills.txt row uses CltStFunc=18, CltDoFunc=30, cltmissilec=cursecast, and cltmissilea=curseironmaiden. Its States.txt target state uses persistent curseironmaiden plus the one-shot curse_hit cast overlay. The shared client path already handles CltSt18 at the caster and creates the invisible cursecenter controller for CltDo30. Its client callback selects the skill-specific cltmissilea, so Iron Maiden should use the same sparse area clock as Weaken while emitting the distinct Iron Maiden resource.

## Headless Replay

Added a targeted case to NecromancerClientLifecycleTest that dispatches the real production start/do callbacks for skill76. It verifies the caster's cursecast presentation carrier, the native initial six-frame advance toward the selected target, the cursecenter controller at the target, and emission of curseironmaiden through the controller. Existing state and server curse tests remain in the same focused run.

The focused JDK17 core run passed 46 tests, with zero failures, errors, or skips: Necromancer client lifecycle (6), curse integration (19), native curse data (4), and StateOverlaySystem (17). The fixed MPQ root was supplied through both D2_HOME and -Pd2Home. D2GS was not run because this pass changed only a client lifecycle test and the observation helper.

## Original Capture Attempts

The capture route is now allow-listed as necromancer-iron-maiden-private-desktop. It uses the owned CXNecro fixture with skill76 at level20 and prepares a class19 monster through the existing bounded target helper. The route, target scenario, expected player SC mode, and job validation passed 30 observer tests.

Three original attempts were submitted to the resident broker on dedicated unshown desktops, with no global input. The first two failed during target preparation:

- 20261201-063540-36d31a62 entered Blood Moor, then the native target helper exceeded the prior 30-second wait before returning a target. No skill input was sent and no target stats were changed. The worker closed its owned original process.
- 20261201-064047-80ee4cb4 retried after the target-helper wait was extended to 60 seconds, but DebugActiveProcess returned Win32 error 5 (Attach). No skill input was sent and no target stats were changed. The worker closed its owned original process.

The third attempt, 20261201-070153-136652e2, skipped the debugger-based helper and tried the existing living monsters. None was screen-visible, so the normal target selector sent no approach or skill input. The read-only animation sampler saw only NE/NU, not SC. D2Gfx returned zero events and detached=false; process-session marked native cleanup attention required. The worker then closed its owned original process. At final inspection the collector and game processes were gone, the receiver was ready, and cleanup_blocked=false.

The first two preparation summaries say target_preserved_for_capture=false. There is no selected target identity or skill animation sample to promote. The shared process-session error label was corrected afterward to identify the actual helper type; saved attempt logs retain their original text. No further retries were made.

## Result and Limits

The headless callback path is covered, and this pass found no Iron Maiden-specific production presentation defect to fix. Original animation comparison remains pending: caster frames, area density, target overlay timing, DCC direction/frame selection, and GPU pixels were not observed. This skill's runtime_status remains not_run_in_class_batch; its separate individual attempt status records that preparation failed before skill execution.

Validation, the two attempt summaries, failed first test, final JUnit XML, observer test logs and source hashes are stored in tools/original-observer/necromancer-iron-maiden-validation-2026-12-01/validation.json.
