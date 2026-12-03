# Necromancer Skeleton Mastery client-presentation analysis (2026-12-01)

Skeleton Mastery (skill 69) is a passive and has no standalone in-world cast
animation or effect in the 1.10f Skills.txt row. The effective MPQ row has
`Passive=1`, `passivestate=skel_mastery`, empty server/client start and do
callbacks, no client missile, and no cast overlay. It therefore does not need
an original D2Gfx cast-draw capture; marking it as an unstudied active visual
skill was a manifest classification error.

Its effect is data-driven through later summons. Raise Skeleton's passive stat
list references `skill('Skeleton Mastery'.lvl)` for max life and
`item_normaldamage`; Raise Skeletal Mage references it for max life. The
server's `applySummonSkillStats` consumes the summon row's passive stat list.
The existing Revive integration test also checks effective Skeleton Mastery
damage and life modifiers on revived monsters, but it is not a golden test of
the exact Skeleton/Mage stat deltas at summon time.

Added a focused MPQ-backed data regression for the passive flag, lack of
standalone client callbacks/resources, and both summon rows' formula links.
This analysis closes only the client-animation applicability question. The
exact native damage/life result for newly raised skeletons and mages remains
open under the separate summon/damage audit; no original client was launched.
