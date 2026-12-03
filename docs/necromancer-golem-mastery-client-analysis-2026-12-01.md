# Necromancer Golem Mastery client-presentation analysis (2026-12-01)

Golem Mastery (skill 79) is a passive and has no standalone in-world cast
animation or effect in the 1.10f Skills.txt row. The effective MPQ row has
`Passive=1`, `passivestate=golem_mastery`, empty server/client start and do
callbacks, no client missile, and no cast overlay. A separate original D2Gfx
cast-draw capture is therefore not applicable.

The passive is consumed by the four Golem summon rows. Clay, Blood, Iron, and
Fire Golem each include a `PassiveCalc` expression that reads
`skill('Golem Mastery'...)`; the existing server summon-stat path processes
those native `passivestat`/`passivecalc` pairs. The ownership audit identifies
the passive's outputs as golem life, movement speed, and attack rating, rather
than an independent damage packet.

Added an MPQ-backed regression for the passive row's empty client callbacks and
for all four Golem rows' formula references. This closes the question of
whether Golem Mastery needs a standalone client animation. It does not prove
the exact stat deltas on each newly created Golem; those remain in the summon
gameplay/damage audit. No production code changed and no original client was
launched.
