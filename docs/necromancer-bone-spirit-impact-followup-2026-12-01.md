# Necromancer Bone Spirit impact follow-up (2026-12-01)

The prior minimized original capture `20261126-084711-c125e2a8` contains 80
class-193 Bone Spirit flight draws across all eight frames, but no class-327
impact draw. This follow-up did not launch the original game and does not add
retail impact timing or pixel evidence.

The installed 1.10f MPQ row resolves Bone Spirit (`bonespirit`, missile 193)
with `pSrvHitFunc=10`, `pCltHitFunc=13`, `ExplosionMissile=bonespiritexplode`,
`AlwaysExplode=true`, `Range=128`, and empty `HitSubMissile` and
`CltHitSubMissile` arrays. The impact row is `bonespiritexplode`, class 327;
its native lifetime is 12 frames while its DCC has one direction and 13
frames. The headless test loaded that DCC directly from the MPQ and verified
both counts. The extra DCC frame is retained as resource data; the runtime
lifetime follows the missile row's 12-frame Range.

The production unit-hit path already creates `ExplosionMissile` through the
authoritative server collision route. A controlled headless cast confirmed the
level-20 projectile hit its locked target, reduced target life, emitted one
impact event, removed the flight, and created class 327. The gap was the
AlwaysExplode range-expiry path: it emitted an impact event with no target,
but the client presentation system only read `CltHitSubMissile`, which is
empty for this row. It now selects the row's `ExplosionMissile` for this
Bone Spirit expiry event. The visual-only child follows its 12-frame lifetime
and is removed after its animation wrapper is ready.

Four focused core tests passed: the two impact/cleanup integration cases,
native movement, and native Bone projectile data. The expiry case shortens
the source missile lifetime to three frames to exercise the native terminal
callback without simulating all 128 flight frames. Its impact child retains
the actual 12-frame MPQ lifetime. D2GS was not run because this change is in
core presentation.

Still unknown: the retail class-327 draw sequence and timing, the exact
relationship between the 13 DCC frames and 12-frame lifetime, GPU blend and
palette output, the caster COF, and final retail cleanup. The headless result
is reconstruction behavior, not original-client visual parity.
