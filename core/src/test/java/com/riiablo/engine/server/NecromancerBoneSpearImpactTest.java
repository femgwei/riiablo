package com.riiablo.engine.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.artemis.World;
import com.artemis.WorldConfigurationBuilder;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.utils.IntArray;
import com.riiablo.Riiablo;
import com.riiablo.RiiabloTest;
import com.riiablo.attributes.Attributes;
import com.riiablo.attributes.Stat;
import com.riiablo.codec.excel.Missiles;
import com.riiablo.codec.excel.MonStats;
import com.riiablo.codec.excel.MonStats2;
import com.riiablo.codec.excel.Skills;
import com.riiablo.engine.Engine;
import com.riiablo.engine.EntityFactory;
import com.riiablo.engine.server.component.AttributesWrapper;
import com.riiablo.engine.server.component.Missile;
import com.riiablo.engine.server.component.Monster;
import com.riiablo.engine.server.component.Player;
import com.riiablo.engine.server.component.Position;
import com.riiablo.engine.server.component.UnitStates;
import com.riiablo.engine.server.component.Velocity;
import com.riiablo.engine.server.event.MissileImpactEvent;
import com.riiablo.engine.server.event.SkillDoEvent;
import com.riiablo.engine.server.skill.SkillId;
import com.riiablo.item.Item;
import com.riiablo.presentation.MissileImpactPresentationSystem;
import com.riiablo.presentation.OverlayManager;
import com.riiablo.save.CharData;
import net.mostlyoriginal.api.event.common.EventSystem;
import net.mostlyoriginal.api.event.common.Subscribe;
import org.junit.jupiter.api.Test;

class NecromancerBoneSpearImpactTest extends RiiabloTest {
  @Test void unitHitUsesTeethClientChildAndPiercesWithoutServerExplosionChild() {
    RecordingFactory factory = new RecordingFactory();
    ImpactRecorder recorder = new ImpactRecorder();
    World world = new World(new WorldConfigurationBuilder()
        .with(new EventSystem(), new ServerSkillSystem(false), new StateUpdater(),
            new MissileCollisionSystem(), new MissileImpactPresentationSystem(),
            new OverlayManager(), factory)
        .build()
        .register("factory", factory)
        .register("clientContext", com.riiablo.presentation.ClientGameplayContext.fromGlobals())
        .register("map", new com.riiablo.map.Map(0, 0)));
    world.getSystem(EventSystem.class).registerEvents(recorder);
    try {
      int caster = player(world);
      int target = monster(world, 5, 0);
      float initialLife = world.getMapper(AttributesWrapper.class).get(target).attrs
          .get(Stat.hitpoints).asFixed();
      Skills.Entry skill = Riiablo.files.skills.get(SkillId.BONE_SPEAR);
      assertNotNull(skill);
      assertEquals("bonespear", skill.srvmissile);

      world.getSystem(EventSystem.class).dispatch(SkillDoEvent.obtain(caster, skill.Id,
          Engine.INVALID_ENTITY, new Vector2(12, 0), skill.srvdofunc, skill.cltdofunc));
      int flightId = factory.idFor("bonespear");
      assertTrue(flightId >= 0, "Bone Spear must create its authoritative flight");

      world.setDelta(1f / 25f);
      for (int tick = 0; tick < 12 && recorder.impacts.isEmpty(); tick++) world.process();

      assertTrue(world.getMapper(AttributesWrapper.class).get(target).attrs
          .get(Stat.hitpoints).asFixed() < initialLife, "the projectile must hit the hostile unit");
      assertEquals(1, recorder.impacts.size());
      assertEquals(target, recorder.impacts.get(0).targetEntityId);
      int teethImpactId = factory.idFor("teethexplode");
      assertTrue(teethImpactId >= 0, "CltHitSubMissile must create the native 204 impact visual");
      Missile teethImpact = world.getMapper(Missile.class).get(teethImpactId);
      assertEquals(204, teethImpact.missile.Id);
      assertEquals("teethexplode", teethImpact.missile.Missile);
      assertEquals(13, teethImpact.missile.Range);
      assertEquals(13, teethImpact.nativeLifetimeFrames);
      assertTrue(teethImpact.presentationOnly);
      assertFalse(teethImpact.authoritative);
      assertTrue(factory.idFor("bonespearexplode") < 0,
          "the retail unit-hit sample draws the CltHitSubMissile, not ExplosionMissile 216");
      assertTrue(world.getEntityManager().isActive(flightId),
          "LastCollide with CollideKill=false lets Bone Spear continue after its hit");
    } finally {
      world.dispose();
    }
  }

  private static int player(World world) {
    int id = world.create();
    CharData data = CharData.createRemote("bone-spear", (byte) Riiablo.NECROMANCER);
    data.setSkillLevel(SkillId.BONE_SPEAR, 1);
    world.getMapper(Player.class).create(id).data = data;
    world.getMapper(Position.class).create(id).position.setZero();
    world.getMapper(AttributesWrapper.class).create(id).attrs = attributes(1000);
    world.getMapper(UnitStates.class).create(id).init(id);
    return id;
  }

  private static int monster(World world, float x, float y) {
    int id = world.create();
    MonStats.Entry row = new MonStats.Entry();
    row.Id = "bone-spear-target";
    world.getMapper(Monster.class).create(id).set(row, new MonStats2.Entry());
    world.getMapper(Position.class).create(id).position.set(x, y);
    world.getMapper(AttributesWrapper.class).create(id).attrs = attributes(1000);
    world.getMapper(UnitStates.class).create(id).init(id);
    return id;
  }

  private static Attributes attributes(float life) {
    Attributes attrs = Attributes.obtainStandard();
    attrs.base().clear();
    attrs.base().put(Stat.level, 20);
    attrs.base().put(Stat.hitpoints, life);
    attrs.base().put(Stat.maxhp, life);
    attrs.base().put(Stat.mana, 1000);
    attrs.base().put(Stat.maxmana, 1000);
    attrs.base().put(Stat.tohit, 1000);
    attrs.reset();
    return attrs;
  }

  private static final class ImpactRecorder {
    final java.util.ArrayList<MissileImpactEvent> impacts = new java.util.ArrayList<>();
    @Subscribe public void onImpact(MissileImpactEvent event) { impacts.add(event); }
  }

  private static final class RecordingFactory extends EntityFactory {
    final IntArray ids = new IntArray();
    final java.util.ArrayList<String> names = new java.util.ArrayList<>();
    int idFor(String name) {
      for (int i = 0; i < names.size(); i++)
        if (name.equalsIgnoreCase(names.get(i))) return ids.get(i);
      return Engine.INVALID_ENTITY;
    }
    @Override public int createMissile(int rowId, Vector2 direction, Vector2 position, int ownerId) {
      Missiles.Entry row = Riiablo.files.Missiles.get(rowId);
      if (row == null) return Engine.INVALID_ENTITY;
      int id = world.create();
      world.getMapper(Missile.class).create(id).set(row, position, row.Range).setOwner(ownerId);
      world.getMapper(Position.class).create(id).position.set(position);
      world.getMapper(Velocity.class).create(id).velocity.set(direction).setLength(row.Vel);
      ids.add(id);
      names.add(row.Missile);
      return id;
    }
    @Override public int createMissile(int rowId, Vector2 direction, Vector2 position) {
      return createMissile(rowId, direction, position, Engine.INVALID_ENTITY);
    }
    @Override public int createPlayer(CharData data, Vector2 position) { return Engine.INVALID_ENTITY; }
    @Override public int createDynamicObject(int act, int id, float x, float y) { return Engine.INVALID_ENTITY; }
    @Override public int createStaticObject(int act, int id, float x, float y) { return Engine.INVALID_ENTITY; }
    @Override public int createStaticObjectByClassId(int id, float x, float y) { return Engine.INVALID_ENTITY; }
    @Override public int createMonster(int id, float x, float y) { return Engine.INVALID_ENTITY; }
    @Override public int createWarp(int index, float x, float y) { return Engine.INVALID_ENTITY; }
    @Override public int createItem(Item item, float x, float y) { return Engine.INVALID_ENTITY; }
  }
}
