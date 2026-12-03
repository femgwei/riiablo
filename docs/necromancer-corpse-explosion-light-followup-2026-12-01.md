# Corpse Explosion Light Follow-up (2026-12-01)

## Finding

The existing Corpse Explosion reconstruction created the gore scatter and `cltmissileb` (`explodingarrowexp`) flame. It omitted `cltmissilec`, which the effective Skills.txt row maps to `redlightmissile`.

The retained 1.10f D2Gfx capture `20261125-090136-9b8aee9a` contains 16 class-151 `redlightmissile` cell entries at the corpse position, interleaved with the burst. The normalized evidence identifies the CelFile as `null`; this is a light carrier, not another visible explosion sprite. The effective row is `CelFile=null`, `Light=5`, `RGB=(255,178,64)`, `Range=10`, `LevRange=10`, `AnimLen=2`, `pCltDoFunc=1`. Skills.txt maps Corpse Explosion's `cltmissilec` to that row, and the earlier client callback analysis records CltDo32 creating the C missile at the corpse.

The historical capture is useful as positive draw evidence, with a qualification: its setup briefly restored the window using a non-activating show call before minimizing it. It did not record a foreground/focus takeover, but this setup does not meet the stricter hidden/minimized policy used for current work. This follow-up did not relaunch the original. It uses that retained trace and local 1.10f tables; there is no new runtime observation or claim about final pixels.

## Change

`SkillCastHandler` now creates `cltmissilec` at the authoritative corpse position for Corpse Explosion only. The resulting entity is presentation-only, has no owner, and cannot enter authoritative collision or damage. The existing `RenderSystem` already reads `Light` and RGB from every missile row and adds the corresponding local shader light. The `null.dcc` file is present in the selected MPQ, so the native light carrier can pass through the ordinary loader without inventing an additional visible sprite.

The generic local presentation lifetime used only `Range`, while this row also has `LevRange`. The new Corpse Explosion carrier uses the existing `Missile.nativeRangeFrames(row, skillLevel)` calculation. Its level-1 headless fixture therefore runs for 20 simulation frames. The historical trace did not prove retail cleanup, so this is a table-based local lifetime, not a matched original removal time.

Poison Explosion remains unchanged: its `cltmissileb` cloud family is already owned by the authoritative server presentation and must not be duplicated by the client callback.

## Validation

With JDK17, `D2_HOME=G:\\BaiduNetdiskDownload\\Diablo II 1.10F`, and `-Pd2Home=G:/BaiduNetdiskDownload/Diablo II 1.10F`, the focused headless core run passed 26 tests: Corpse Explosion presentation (1), server integration (13), native data (2), corpse-fragment presentation (3), and render lighting (7). There were zero failures, errors, or skips. D2GS was not run because this change only creates a local client presentation carrier and does not alter server behavior.

The first run exposed that the generic ten-frame presentation clamp removed the carrier before the assertions inspected it. Its failed XML and log are retained as `first-failed.xml` and `first-failed.log`; after using the row's level-scaled range, the final focused run passed. Final XML and source hashes are in `tools/original-observer/necromancer-corpse-explosion-light-validation-2026-12-01/validation.json`.

## Remaining Limits

No fresh original run was made under the strict current window policy. No GPU light color, radius curve, occlusion, blend, sprite pixels, all cast directions, or final original cleanup was compared. The original sample ends at the observer's bounded texture window and cannot establish removal time. Corpse Explosion remains a partial comparison.
