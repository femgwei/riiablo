# Bone Spear Hit Follow-up (2026-12-01)

## Existing evidence

Bone Spear was not an unstudied skill despite the class manifest's old `not_compared_in_class_batch` value. The 2026-11-19 private-desktop capture in [bone-spear-background-comparison-2026-11-19.md](bone-spear-background-comparison-2026-11-19.md) observed one level-1 cast along world +X: 40 server states for missile 192, 305 client sprite submissions, 303 observed DCC selections, and 38 missile-248 trail units. The fixed-point speed and trail/head spacing corrections are covered by the existing production replay tests and [bone-spear-trail-motion-2026-11-20.md](bone-spear-trail-motion-2026-11-20.md).

That capture had no target, so its lack of an impact child was inconclusive. The relevant 1.10f `bonespear` row has `CltHitFunc=24`, `CltHitSubMissile=teethexplode` (missile 204), and `ExplosionMissile=bonespearexplode` (missile 216). The 216 row is a 13-frame `teethexplode` DCC carrier; the row name alone does not mean a unit hit should spawn it.

## Controlled-target capture

The native harness places a normal class-19 Fallen 4 subtiles ahead on the validated clear projectile corridor. The version-pinned spawn runs on the stopped original game update thread; normal game AI and client synchronization resume afterward. The harness records target identity and state, the 192/204/216/248 missile units, and normal D2CMP/D2Gfx submissions. It does not modify target stats, synthesize damage, or invoke a renderer. Character-menu automation now scrolls only the game HWND, at most 12 notches, when the requested test character is outside the visible list. This fixed the first run's menu timeout; the bounded entry timeout is 75 seconds.

Private-desktop task `20261201-162733-a79cca31` passed. It entered Blood Moor as `CXSpear`, created target ID 21 at `[4525,5642]` with no stat edits, and captured 100 client-room samples of that target. The target changed through modes 1, 2, 9, and 12, consistent with walking, attack/death, and corpse states. The original scheduler produced 40 server samples of one 192 and 330 client missile-state samples: 39 for 192, 24 for two 204 units, and 267 for 38 trail units of class 248. Sprite submissions included 39 BoneSpear head calls, 24 `teethexplode` calls, and 267 trail calls; 327 DCC selections were observed. The 204 DCC selection was one direction with 13 frames, and submitted frames covered 1-12 across the two units. No 216 unit or draw was observed.

The map contained other natural monsters as well as the prepared target. The prepared target's identity and death were observed, and the 204 child class was observed, but the two impact units cannot be attributed one-to-one to that target from this capture. Thus the capture establishes the original impact resource and draw behavior for the cast, not exact per-target damage attribution or a measured health delta.

## Reconstructed hit behavior and fix

The 1.10f client-hit row selects the `CltHitSubMissile` 204 `teethexplode`. Riiablo already emitted `MissileImpactEvent` and its client dispatcher created this same child. A new headless production collision test confirmed the 204 visual, its 13-frame lifetime, target damage, and continued flight after the pierce hit.

The test also exposed an extra child: the generic server unit-collision path treated `ExplosionMissile=bonespearexplode` as an additional unit-hit explosion, creating missile 216 alongside the client 204. That does not match the controlled 1.10f hit sample. The collision path now skips this extra `ExplosionMissile` only for Bone Spear unit contacts. Its `LastCollide=true` / `CollideKill=false` pierce behavior, the client 204 hit child, and the separate native map-impact path remain intact.

## Validation and limits

JDK 17 targeted core tests passed for `NecromancerBoneSpearImpactTest` and `NecromancerClientPresentationTest`; the observer's menu-wheel and capture-route tests also passed (7 tests). The private-desktop run stayed off the input desktop through 80 checks, kept the screen at 1920x1080, did not change the foreground window, and closed both the original game and private desktop with debugger cleanup confirmed. The full run and source hashes are in [validation.json](../tools/original-observer/necromancer-bone-spear-impact-validation-2026-12-01/validation.json).

The class-batch field remains `not_run_in_class_batch`; individual private-desktop evidence now covers a controlled-target cast and impact draw. Target-specific damage attribution, multi-target pierce count, wall-impact behavior, all projectile directions, other skill levels, and GPU pixel parity remain open. No server:d2gs test was needed because the production change is in the shared core collision system, whose targeted core regression passed.
