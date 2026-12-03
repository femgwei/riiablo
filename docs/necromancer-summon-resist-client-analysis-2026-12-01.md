# Necromancer Summon Resist client-presentation analysis (2026-12-01)

Summon Resist (skill 89) is a passive, not an active cast. Its 1.10f MPQ row
uses `passivestate=summonresist`, `passivestat1=passive_summon_resist`, and
`passivecalc1=dm12`, with no server/client start or do callback, missile, or
cast overlay. It has no standalone world animation or impact resource, so an
original D2Gfx cast-draw capture is not applicable.

The current production path synchronizes the learned passive onto the
Necromancer's state list, then `ServerSkillSystem.applySummonResistance`
copies the resulting stat to a newly created pet's fire, cold, lightning, and
poison resistances (respecting the native elemental absorb guards). The
existing `AssassinNecromancerPassiveIntegrationTest` verifies the level-one
MPQ result of 28 resistance, no repeated accumulation across updates, removal
when the skill is unlearned, and copying all four resistances to a new Golem.

Added a focused MPQ data test for the passive row and its lack of standalone
client callbacks/resources. This closes the client-animation applicability
question and confirms the previously documented passive path is present in
the current checkout. No production code changed and no original client was
launched. Exact resistance scaling across all skill levels and summon types
remains a gameplay formula follow-up, not a missing animation.
