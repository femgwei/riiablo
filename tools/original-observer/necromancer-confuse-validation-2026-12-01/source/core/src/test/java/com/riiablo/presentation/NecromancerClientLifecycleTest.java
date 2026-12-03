package com.riiablo.presentation;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.artemis.World;
import com.artemis.WorldConfigurationBuilder;
import com.badlogic.gdx.math.Vector2;
import com.riiablo.Riiablo;
import com.riiablo.RiiabloTest;
import com.riiablo.codec.excel.Missiles;
import com.riiablo.codec.excel.Skills;
import com.riiablo.engine.EntityFactory;
import com.riiablo.engine.server.component.Missile;
import com.riiablo.engine.server.component.Position;
import com.riiablo.engine.server.component.Velocity;
import com.riiablo.engine.server.event.SkillDoEvent;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class NecromancerClientLifecycleTest extends RiiabloTest {
  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.CsvSource({"Amplify Damage,amplify,7", "Weaken,weaken,6"})
  void curseStartUsesNativeInitialStepsAndMatchesOriginalCastTrajectoryWithoutDcc(
      String skillName, String fixture, int drawCount) {
    com.badlogic.gdx.utils.JsonValue original = new com.badlogic.gdx.utils.JsonReader().parse(
        getClass().getResourceAsStream("/original/necromancer-" + fixture + "-draw-1.10f.json"));
    com.badlogic.gdx.utils.JsonValue draws = original.get("missiles").get("cursecast").get("draws");
    try (Fixture f = new Fixture()) {
      Skills.Entry skill = Riiablo.files.skills.get(skillName);
      assertEquals(18, skill.cltstfunc);
      int caster = f.world.create();
      f.world.getMapper(Position.class).create(caster).position.set(10, 10);
      f.casts.cltstfunc(com.riiablo.engine.server.event.SkillStartEvent.obtain(
          caster, skill.Id, -1, new Vector2(12, 12), skill.srvstfunc, skill.cltstfunc));
      assertEquals(1, f.created.size());
      int id = f.created.get(0);
      Missile effect = f.world.getMapper(Missile.class).get(id);
      assertEquals("cursecast", effect.missile.Missile);
      assertTrue(effect.presentationOnly);
      assertFalse(effect.authoritative);
      assertEquals(6, effect.nativeFrame);
      assertEquals(20, effect.nativeLifetimeFrames);
      Vector2 first = null;
      int compared = 0;
      while (effect.nativeFrame < 19) {
        f.step();
        Vector2 position = f.world.getMapper(Position.class).get(id).position;
        for (com.badlogic.gdx.utils.JsonValue draw : draws) {
          if (effect.nativeFrame != draw.get("cell").getInt("frame")) continue;
          if (first == null) first = new Vector2(position);
          Vector2 delta = new Vector2(position).sub(first);
          assertEquals(draw.getInt("screen_x") - draws.child.getInt("screen_x"),
              16 * (delta.x - delta.y), 1f);
          assertEquals(draw.getInt("screen_y") - draws.child.getInt("screen_y"),
              8 * (delta.x + delta.y), 1f);
          compared++;
        }
      }
      assertEquals(drawCount, compared);
      f.step();
      assertFalse(f.world.getEntityManager().isActive(id), "cold assets cannot suspend expiry");
    }
  }

  @Test void spearEmitsFiniteStationaryTrailWithoutDccGate() {
    try (Fixture f = new Fixture()) {
      int head = f.missile(Riiablo.files.Missiles.get("bonespear"), false);
      f.world.getMapper(Velocity.class).get(head).velocity.set(10, 0);
      for (int tick = 0; tick < 4; tick++) f.step();
      assertEquals(4, f.created.size());
      for (int id : f.created) {
        Missile child = f.world.getMapper(Missile.class).get(id);
        assertEquals("bonespeartrail", child.missile.Missile);
        assertTrue(child.presentationOnly);
        assertFalse(child.authoritative);
        assertEquals(8, child.nativeLifetimeFrames);
        assertTrue(f.world.getMapper(Velocity.class).get(id).velocity.isZero());
      }
    }
  }

  @Test void curseCreatesInvisibleControllerAndLateAreaChildren() {
    try (Fixture f = new Fixture()) {
      Skills.Entry skill = Riiablo.files.skills.get("Amplify Damage");
      int caster = f.world.create();
      f.world.getMapper(Position.class).create(caster);
      f.casts.cltdofunc(SkillDoEvent.obtain(caster, skill.Id, -1,
          new Vector2(20, 30), skill.srvdofunc, skill.cltdofunc));
      // The invisible controller deliberately bypasses the DCC-loading factory.
      assertEquals(0, f.created.size());
      Missile center = f.world.getMapper(Missile.class).get(caster + 1);
      assertEquals("cursecenter", center.missile.Missile);
      assertEquals(SkillCastHandler.curseVisualRadius(skill, 1), center.clientPathX);
      assertEquals(Riiablo.files.Missiles.get(skill.cltmissilea).Id, center.clientPathY);
      for (int tick = 0; tick < 14; tick++) f.step();
      assertEquals(0, f.created.size(), "remaining frames 20..7 do not emit");
      f.step();
      assertTrue(f.created.size() > 0, "remaining frame 6 emits even without DCC");
      for (int i = 0; i < f.created.size(); i++) {
        Missile child = f.world.getMapper(Missile.class).get(f.created.get(i));
        assertEquals(skill.cltmissilea, child.missile.Missile);
        assertTrue(child.presentationOnly);
      }
    }
  }

  @Test void weakenUsesTheSameAuthoritativeCurseControllerAndCleansChildren() {
    try (Fixture f = new Fixture()) {
      Skills.Entry skill = Riiablo.files.skills.get("Weaken");
      int caster = f.world.create();
      f.world.getMapper(Position.class).create(caster);
      f.casts.cltdofunc(SkillDoEvent.obtain(caster, skill.Id, -1,
          new Vector2(20, 30), skill.srvdofunc, skill.cltdofunc));
      Missile center = f.world.getMapper(Missile.class).get(caster + 1);
      assertEquals("cursecenter", center.missile.Missile);
      assertEquals(Riiablo.files.Missiles.get(skill.cltmissilea).Id, center.clientPathY);
      for (int tick = 0; tick < center.nativeLifetimeFrames; tick++) f.step();
      assertTrue(f.created.size() > 0);
      for (int id : f.created) {
        Missile child = f.world.getMapper(Missile.class).get(id);
        assertEquals(skill.cltmissilea, child.missile.Missile);
        assertTrue(child.presentationOnly);
      }
    }
  }

  @Test void ironMaidenUsesNativeCastCarrierAndItsOwnTargetAreaMissile() {
    try (Fixture f = new Fixture()) {
      Skills.Entry skill = Riiablo.files.skills.get("Iron Maiden");
      assertEquals(18, skill.cltstfunc);
      assertEquals(30, skill.cltdofunc);
      assertEquals("curseironmaiden", skill.cltmissilea);
      assertEquals("cursecast", skill.cltmissilec);
      int caster = f.world.create();
      f.world.getMapper(Position.class).create(caster).position.set(2, 3);
      int target = f.world.create();
      f.world.getMapper(Position.class).create(target).position.set(11, 13);

      f.casts.cltstfunc(com.riiablo.engine.server.event.SkillStartEvent.obtain(
          caster, skill.Id, target, new Vector2(11, 13), skill.srvstfunc, skill.cltstfunc));
      assertEquals(1, f.created.size());
      Missile cast = f.world.getMapper(Missile.class).get(f.created.get(0));
      assertEquals("cursecast", cast.missile.Missile);
      assertTrue(cast.presentationOnly);
      assertFalse(cast.authoritative);
      assertEquals(cast.missile.InitSteps, cast.nativeFrame);
      Vector2 castPosition = f.world.getMapper(Position.class).get(f.created.get(0)).position;
      assertTrue(castPosition.x > 2f && castPosition.y > 3f,
          "the six native initial steps must already advance toward the selected target");

      f.casts.cltdofunc(SkillDoEvent.obtain(caster, skill.Id, target,
          new Vector2(11, 13), skill.srvdofunc, skill.cltdofunc));
      int centerId = caster + 3; // caster, target, cast carrier, then the invisible controller.
      Missile center = f.world.getMapper(Missile.class).get(centerId);
      assertEquals("cursecenter", center.missile.Missile);
      assertEquals(Riiablo.files.Missiles.get(skill.cltmissilea).Id, center.clientPathY);
      assertEquals(11f, f.world.getMapper(Position.class).get(centerId).position.x);
      assertEquals(13f, f.world.getMapper(Position.class).get(centerId).position.y);
      for (int tick = 0; tick < center.nativeLifetimeFrames; tick++) f.step();
      assertTrue(f.created.stream().map(id -> f.world.getMapper(Missile.class).get(id))
          .anyMatch(missile -> missile != null
              && "curseironmaiden".equalsIgnoreCase(missile.missile.Missile)),
          "CltDo30 must emit Iron Maiden's own area/target resource");
    }
  }

  @Test void terrorUsesNativeCastCarrierAndItsOwnTargetAreaMissile() {
    try (Fixture f = new Fixture()) {
      Skills.Entry skill = Riiablo.files.skills.get("Terror");
      assertEquals(18, skill.cltstfunc);
      assertEquals(30, skill.cltdofunc);
      assertEquals("curseterror", skill.cltmissilea);
      assertEquals("cursecast", skill.cltmissilec);
      int caster = f.world.create();
      f.world.getMapper(Position.class).create(caster).position.set(2, 3);
      int target = f.world.create();
      f.world.getMapper(Position.class).create(target).position.set(11, 13);
      f.casts.cltstfunc(com.riiablo.engine.server.event.SkillStartEvent.obtain(
          caster, skill.Id, target, new Vector2(11, 13), skill.srvstfunc, skill.cltstfunc));
      assertEquals(1, f.created.size());
      Missile cast = f.world.getMapper(Missile.class).get(f.created.get(0));
      assertEquals("cursecast", cast.missile.Missile);
      assertEquals(cast.missile.InitSteps, cast.nativeFrame);
      f.casts.cltdofunc(SkillDoEvent.obtain(caster, skill.Id, target,
          new Vector2(11, 13), skill.srvdofunc, skill.cltdofunc));
      int centerId = caster + 3;
      Missile center = f.world.getMapper(Missile.class).get(centerId);
      assertEquals("cursecenter", center.missile.Missile);
      assertEquals(Riiablo.files.Missiles.get(skill.cltmissilea).Id, center.clientPathY);
      for (int tick = 0; tick < center.nativeLifetimeFrames; tick++) f.step();
      assertTrue(f.created.stream().map(id -> f.world.getMapper(Missile.class).get(id))
          .anyMatch(missile -> missile != null
              && "curseterror".equalsIgnoreCase(missile.missile.Missile)));
    }
  }

  @Test void confuseUsesNativeCastCarrierAndItsOwnTargetAreaMissile() {
    try (Fixture f = new Fixture()) {
      Skills.Entry skill = Riiablo.files.skills.get("Confuse");
      assertEquals(18, skill.cltstfunc);
      assertEquals(30, skill.cltdofunc);
      assertEquals(61, skill.srvdofunc);
      assertEquals("curseconfuse", skill.cltmissilea);
      assertEquals("cursecast", skill.cltmissilec);
      int caster = f.world.create();
      f.world.getMapper(Position.class).create(caster).position.set(2, 3);
      int target = f.world.create();
      f.world.getMapper(Position.class).create(target).position.set(11, 13);
      f.casts.cltstfunc(com.riiablo.engine.server.event.SkillStartEvent.obtain(
          caster, skill.Id, target, new Vector2(11, 13), skill.srvstfunc, skill.cltstfunc));
      assertEquals(1, f.created.size());
      Missile cast = f.world.getMapper(Missile.class).get(f.created.get(0));
      assertEquals("cursecast", cast.missile.Missile);
      assertEquals(cast.missile.InitSteps, cast.nativeFrame);
      f.casts.cltdofunc(SkillDoEvent.obtain(caster, skill.Id, target,
          new Vector2(11, 13), skill.srvdofunc, skill.cltdofunc));
      Missile center = f.world.getMapper(Missile.class).get(caster + 3);
      assertEquals("cursecenter", center.missile.Missile);
      assertEquals(Riiablo.files.Missiles.get(skill.cltmissilea).Id, center.clientPathY);
      for (int tick = 0; tick < center.nativeLifetimeFrames; tick++) f.step();
      assertTrue(f.created.stream().map(id -> f.world.getMapper(Missile.class).get(id))
          .anyMatch(missile -> missile != null
              && "curseconfuse".equalsIgnoreCase(missile.missile.Missile)));
    }
  }

  private static final class Fixture implements AutoCloseable {
    final EntityFactory factory = mock(EntityFactory.class);
    final SkillCastHandler casts = new SkillCastHandler();
    final List<Integer> created = new ArrayList<>();
    final World world;
    Fixture() {
      world = new World(new WorldConfigurationBuilder().with(
          casts, new MissileImpactPresentationSystem(), factory, new OverlayManager()).build()
          .register("factory", factory).register("map", new com.riiablo.map.Map(0, 0))
          .register("clientContext", ClientGameplayContext.fromGlobals()));
      when(factory.createMissile(any(Missiles.Entry.class), any(Vector2.class),
          any(Vector2.class), eq(-1))).thenAnswer(call -> {
            int id = missile(call.getArgument(0), true);
            world.getMapper(Position.class).get(id).position.set(call.getArgument(2));
            created.add(id);
            return id;
          });
    }
    int missile(Missiles.Entry row, boolean visual) {
      int id = world.create();
      Missile missile = world.getMapper(Missile.class).create(id);
      missile.missile = row;
      missile.presentationOnly = visual;
      missile.nativeLifetimeFrames = row.Range;
      world.getMapper(Position.class).create(id);
      world.getMapper(Velocity.class).create(id);
      return id;
    }
    void step() { world.setDelta(1f / 25f); world.process(); }
    @Override public void close() { world.dispose(); }
  }
}
