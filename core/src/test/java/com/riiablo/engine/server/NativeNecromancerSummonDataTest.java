package com.riiablo.engine.server;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.riiablo.Riiablo;
import com.riiablo.RiiabloTest;
import com.riiablo.codec.excel.MonStats;
import com.riiablo.codec.excel.Skills;
import com.riiablo.engine.server.pet.PetType;
import com.riiablo.engine.server.ai.AI;
import com.riiablo.engine.server.ai.NecroPet;
import com.riiablo.engine.server.skill.SkillId;
import org.junit.jupiter.api.Test;

/** 1.10f Skills.txt contract for the native Necromancer summon family. */
class NativeNecromancerSummonDataTest extends RiiabloTest {
  @Test
  void skeletonAndMageRowsUseNativeRaiseFunction() {
    int[] ids = {SkillId.RAISE_SKELETON, SkillId.RAISE_SKELETAL_MAGE};
    for (int id : ids) {
      Skills.Entry skill = Riiablo.files.skills.get(id);
      assertNotNull(skill, "missing Necromancer summon skill id=" + id);
      assertTrue(skill.srvdofunc == 31, skill.skill + " must use SrvDo031");
      assertTrue(skill.summon != null && !skill.summon.isEmpty(),
          skill.skill + " summon row missing");
      MonStats.Entry summon = Riiablo.files.monstats.get(skill.summon);
      assertNotNull(summon, skill.skill + " summon MonStats row missing: " + skill.summon);
      assertTrue(PetType.canonical(skill.pettype).length() > 0,
          skill.skill + " PetType missing");
      assertTrue(skill.petmax != null && !skill.petmax.isEmpty(),
          skill.skill + " PetMax formula missing");
    }
  }

  @Test
  void skeletonMasteryHasNoStandaloneClientAnimationAndFeedsSummonRows() {
    Skills.Entry mastery = Riiablo.files.skills.get("Skeleton Mastery");
    Skills.Entry skeleton = Riiablo.files.skills.get("Raise Skeleton");
    Skills.Entry mage = Riiablo.files.skills.get("Raise Skeletal Mage");
    assertNotNull(mastery);
    assertNotNull(skeleton);
    assertNotNull(mage);

    assertTrue(mastery.passive);
    assertEquals("skel_mastery", mastery.passivestate);
    assertEquals(0, mastery.srvstfunc);
    assertEquals(0, mastery.srvdofunc);
    assertEquals(0, mastery.cltstfunc);
    assertEquals(0, mastery.cltdofunc);
    assertTrue(blank(mastery.cltmissile));
    assertTrue(blank(mastery.cltmissilea));
    assertTrue(blank(mastery.cltmissileb));
    assertTrue(blank(mastery.cltmissilec));
    assertTrue(blank(mastery.cltmissiled));
    assertTrue(blank(mastery.castoverlay));

    assertEquals("maxhp", skeleton.passivestat[0]);
    assertTrue(skeleton.passivecalc[0].contains("skill('Skeleton Mastery'.lvl)"));
    assertEquals("item_normaldamage", skeleton.passivestat[1]);
    assertTrue(skeleton.passivecalc[1].contains("skill('Skeleton Mastery'.lvl)"));
    assertEquals("maxhp", mage.passivestat[0]);
    assertTrue(mage.passivecalc[0].contains("skill('Skeleton Mastery'.lvl)"));
  }

  @Test
  void golemMasteryHasNoStandaloneClientAnimationAndFeedsGolemRows() {
    Skills.Entry mastery = Riiablo.files.skills.get("Golem Mastery");
    assertNotNull(mastery);
    assertTrue(mastery.passive);
    assertEquals("golem_mastery", mastery.passivestate);
    assertEquals(0, mastery.srvstfunc);
    assertEquals(0, mastery.srvdofunc);
    assertEquals(0, mastery.cltstfunc);
    assertEquals(0, mastery.cltdofunc);
    assertTrue(blank(mastery.cltmissile));
    assertTrue(blank(mastery.cltmissilea));
    assertTrue(blank(mastery.cltmissileb));
    assertTrue(blank(mastery.cltmissilec));
    assertTrue(blank(mastery.cltmissiled));
    assertTrue(blank(mastery.castoverlay));

    int[] golemIds = {SkillId.CLAY_GOLEM, SkillId.BLOOD_GOLEM,
        SkillId.IRON_GOLEM, SkillId.FIRE_GOLEM};
    for (int id : golemIds) {
      Skills.Entry golem = Riiablo.files.skills.get(id);
      assertNotNull(golem);
      assertTrue(hasGolemMasteryFormula(golem),
          golem.skill + " passive summon stats must read Golem Mastery");
    }
  }

  @Test
  void summonResistIsPassiveWithNoStandaloneClientAnimation() {
    Skills.Entry skill = Riiablo.files.skills.get("Summon Resist");
    assertNotNull(skill);
    assertTrue(skill.passive);
    assertEquals("summonresist", skill.passivestate);
    assertEquals("passive_summon_resist", skill.passivestat[0]);
    assertEquals("dm12", skill.passivecalc[0]);
    assertEquals(0, skill.srvstfunc);
    assertEquals(0, skill.srvdofunc);
    assertEquals(0, skill.cltstfunc);
    assertEquals(0, skill.cltdofunc);
    assertTrue(blank(skill.cltmissile));
    assertTrue(blank(skill.cltmissilea));
    assertTrue(blank(skill.cltmissileb));
    assertTrue(blank(skill.cltmissilec));
    assertTrue(blank(skill.cltmissiled));
    assertTrue(blank(skill.castoverlay));
  }

  @Test
  void reviveAndGolemRowsUseNativeFunctionsAndData() {
    int[] ids = {SkillId.CLAY_GOLEM, SkillId.BLOOD_GOLEM,
        SkillId.FIRE_GOLEM, SkillId.IRON_GOLEM, SkillId.REVIVE};
    int[] functions = {56, 56, 56, 57, 58};
    for (int i = 0; i < ids.length; i++) {
      Skills.Entry skill = Riiablo.files.skills.get(ids[i]);
      assertNotNull(skill, "missing Necromancer summon skill id=" + ids[i]);
      assertTrue(skill.srvdofunc == functions[i],
          skill.skill + " must use SrvDo" + functions[i]);
      if (ids[i] != SkillId.REVIVE) {
        assertTrue(skill.summon != null && !skill.summon.isEmpty(),
            skill.skill + " summon row missing");
        MonStats.Entry summon = findMonster(skill.summon);
        assertNotNull(summon,
            skill.skill + " summon MonStats row missing: " + skill.summon);
        assertEquals("NecroPet", summon.AI,
            skill.skill + " must use native AITHINK_Fn067_NecroPet");
        assertTrue(AI.findAI(-1, summon.AI) instanceof NecroPet,
            skill.skill + " must not fall through GenericMonster");
      }
      assertTrue(skill.pettype != null && !skill.pettype.isEmpty(),
          skill.skill + " PetType missing");
      assertTrue(skill.petmax != null && !skill.petmax.isEmpty(),
          skill.skill + " PetMax formula missing");
    }
  }

  @Test
  void itemsExposeNativeMetalBitForIronGolem() {
    assertTrue((Riiablo.files.weapons.get("ssd").bitfield1 & 2) != 0,
        "Short Sword must retain native Items.txt metal bit");
  }

  @Test
  void golemRowsExposeNativeSideEffectEventsAndAuraStats() {
    Skills.Entry clay = Riiablo.files.skills.get(SkillId.CLAY_GOLEM);
    assertEquals("damagedinmelee", clay.auraevent[0]);
    assertEquals(27, clay.auraeventfunc[0]);
    assertEquals("item_slow", clay.aurastat[0]);
    Skills.Entry blood = Riiablo.files.skills.get(SkillId.BLOOD_GOLEM);
    assertEquals("domeleedamage", blood.auraevent[0]);
    assertEquals(23, blood.auraeventfunc[0]);
    assertEquals("damagedinmelee", blood.auraevent[1]);
    assertEquals(26, blood.auraeventfunc[1]);
    Skills.Entry iron = Riiablo.files.skills.get(SkillId.IRON_GOLEM);
    assertEquals("thorns", iron.aurastate);
    assertEquals("thorns_percent", iron.aurastat[0]);
    Skills.Entry fire = Riiablo.files.skills.get(SkillId.FIRE_GOLEM);
    assertEquals("holy fire", fire.sumskill[0]);
    assertEquals("fire", fire.EType);
  }

  private static MonStats.Entry findMonster(String id) {
    MonStats.Entry exact = Riiablo.files.monstats.get(id);
    if (exact != null) return exact;
    for (MonStats.Entry row : Riiablo.files.monstats) {
      if (row.Id != null && row.Id.equalsIgnoreCase(id)) return row;
    }
    return null;
  }

  private static boolean blank(String value) {
    return value == null || value.isEmpty();
  }

  private static boolean hasGolemMasteryFormula(Skills.Entry skill) {
    if (skill.passivecalc == null) return false;
    for (String formula : skill.passivecalc) {
      if (formula != null && formula.contains("skill('Golem Mastery'")) return true;
    }
    return false;
  }
}
