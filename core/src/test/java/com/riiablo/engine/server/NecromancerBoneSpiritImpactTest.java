package com.riiablo.engine.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.artemis.World;
import com.artemis.WorldConfigurationBuilder;
import com.badlogic.gdx.math.Vector2;
import com.riiablo.Colors;
import com.riiablo.Riiablo;
import com.riiablo.RiiabloTest;
import com.riiablo.attributes.Attributes;
import com.riiablo.attributes.Stat;
import com.riiablo.codec.DCC;
import com.riiablo.codec.excel.Missiles;
import com.riiablo.codec.excel.MonStats;
import com.riiablo.codec.excel.MonStats2;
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
import com.riiablo.engine.server.missile.NativeBoneSpiritMotion;
import com.riiablo.engine.server.skill.SkillId;
import com.riiablo.item.Item;
import com.riiablo.presentation.ClientGameplayContext;
import com.riiablo.presentation.MissileImpactPresentationSystem;
import com.riiablo.presentation.OverlayManager;
import com.riiablo.presentation.component.AnimationWrapper;
import com.riiablo.save.CharData;
import java.util.ArrayList;
import net.mostlyoriginal.api.event.common.EventSystem;
import net.mostlyoriginal.api.event.common.Subscribe;
import org.junit.jupiter.api.Test;

/** Headless production hit, impact-child and expiry lifecycle for Bone Spirit. */
class NecromancerBoneSpiritImpactTest extends RiiabloTest {
  @Test
  void guidedHitCreatesNativeImpactPresentationAndRemovesFlight() {
    RecordingFactory factory = new RecordingFactory();
    ImpactRecorder recorder = new ImpactRecorder();
    World world = world(factory, recorder);
    try {
      int caster = player(world);
      int target = monster(world, 5, 0);
      Missiles.Entry boneSpiritRow = Riiablo.files.Missiles.get("bonespirit");
      assertNotNull(boneSpiritRow);
      assertEquals(10, boneSpiritRow.pSrvHitFunc);
      assertTrue(boneSpiritRow.AlwaysExplode);
      assertEquals("bonespiritexplode", boneSpiritRow.ExplosionMissile);
      assertTrue(boneSpiritRow.CltHitSubMissile == null
          || java.util.Arrays.stream(boneSpiritRow.CltHitSubMissile)
              .allMatch(value -> value == null || value.isEmpty()));
      Attributes targetAttrs = world.getMapper(AttributesWrapper.class).get(target).attrs;
      float initialLife = targetAttrs.get(Stat.hitpoints).asFixed();

      world.getSystem(EventSystem.class).dispatch(SkillDoEvent.obtain(
          caster, SkillId.BONE_SPIRIT, target, null, 10, 7));
      int flightId = factory.createdIds.get(0);
      Missile flight = world.getMapper(Missile.class).get(flightId);
      assertEquals("bonespirit", flight.missile.Missile);
      assertEquals(target, flight.targetId);
      assertTrue(flight.homing);
      assertTrue(Math.abs(world.getMapper(Velocity.class).get(flightId).velocity.len()
          - 14.0625f) < 0.0001f);

      world.setDelta(1f / 25f);
      Vector2 lastPosition = new Vector2();
      for (int tick = 0; tick < 20 && world.getEntityManager().isActive(flightId); tick++) {
        world.process();
        if (world.getEntityManager().isActive(flightId)) {
          lastPosition.set(world.getMapper(Position.class).get(flightId).position);
        }
      }

      assertTrue(targetAttrs.get(Stat.hitpoints).asFixed() < initialLife,
          () -> "the locked target must receive the Bone Spirit magic packet; targetLife="
              + targetAttrs.get(Stat.hitpoints).asFixed() + " flightActive="
              + world.getEntityManager().isActive(flightId) + " lastFlightPosition="
              + lastPosition + " nativeFrame=" + flight.nativeFrame);
      assertFalse(world.getEntityManager().isActive(flightId),
          "the non-piercing guided flight is removed on its native hit");
      assertEquals(1, recorder.impacts.size());
      assertEquals(target, recorder.impacts.get(0).targetEntityId);
      assertEquals(flightId, recorder.impacts.get(0).missileEntityId);

      int visualId = factory.idFor("bonespiritexplode");
      assertTrue(visualId >= 0, "the native hit data must create the Bone Spirit impact visual");
      Missile impact = world.getMapper(Missile.class).get(visualId);
      assertEquals(327, impact.missile.Id);
      assertFalse(impact.presentationOnly,
          "the native unit-hit path creates the ExplosionMissile authoritatively");
      assertTrue(impact.authoritative);
      assertEquals(caster, impact.ownerId);
      assertEquals(12, impact.nativeLifetimeFrames);
      assertImpactDccFrames(impact.missile);
      for (int tick = 0; tick < 20 && world.getEntityManager().isActive(visualId); tick++) {
        world.process();
      }
      assertFalse(world.getEntityManager().isActive(visualId),
          "the native impact DCC child must clean up at its 12-frame terminal range");
    } finally {
      world.dispose();
    }
  }

  @Test
  void alwaysExplodeExpiryEmitsImpactAndRemovesFlightWithoutTarget() {
    RecordingFactory factory = new RecordingFactory();
    ImpactRecorder recorder = new ImpactRecorder();
    Colors previousColors = Riiablo.colors;
    Riiablo.colors = new Colors();
    World world = world(factory, recorder);
    try {
      int flightId = factory.createMissile(Riiablo.files.Missiles.get("bonespirit").Id,
          Vector2.X, Vector2.Zero, Engine.INVALID_ENTITY);
      Missile flight = world.getMapper(Missile.class).get(flightId);
      flight.damageLevel = 20;
      flight.nativeLifetimeFrames = 3;

      world.setDelta(1f / 25f);
      for (int tick = 0; tick < 4 && world.getEntityManager().isActive(flightId); tick++) {
        world.process();
      }

      assertFalse(world.getEntityManager().isActive(flightId));
      assertEquals(1, recorder.impacts.size());
      assertEquals(Engine.INVALID_ENTITY, recorder.impacts.get(0).targetEntityId);
      int visualId = factory.idFor("bonespiritexplode");
      assertTrue(visualId >= 0,
          "AlwaysExplode expiry must use the native impact child");
      Missile visual = world.getMapper(Missile.class).get(visualId);
      assertTrue(visual.presentationOnly);
      assertFalse(visual.authoritative);
      assertEquals(12, visual.nativeLifetimeFrames);
      assertImpactDccFrames(visual.missile);
      world.getMapper(AnimationWrapper.class).create(visualId);
      for (int tick = 0; tick < 20 && world.getEntityManager().isActive(visualId); tick++) {
        world.process();
      }
      assertFalse(world.getEntityManager().isActive(visualId),
          "the client-only endpoint effect must clean up at the native impact range");
    } finally {
      world.dispose();
      Riiablo.colors = previousColors;
    }
  }

  private static World world(RecordingFactory factory, ImpactRecorder recorder) {
    World world = new World(new WorldConfigurationBuilder()
        .with(new EventSystem(), new ServerSkillSystem(true), new StateUpdater(),
            new MissileCollisionSystem(), new MissileImpactPresentationSystem(),
            new OverlayManager(), factory)
        .build()
        .register("factory", factory)
        .register("clientContext", ClientGameplayContext.fromGlobals())
        .register("map", new com.riiablo.map.Map(0, 0)));
    world.getSystem(EventSystem.class).registerEvents(recorder);
    return world;
  }

  private static int player(World world) {
    int id = world.create();
    CharData data = CharData.createRemote("bone-spirit", (byte) Riiablo.NECROMANCER);
    data.setSkillLevel(SkillId.BONE_SPIRIT, 20);
    world.getMapper(Player.class).create(id).data = data;
    world.getMapper(Position.class).create(id).position.setZero();
    world.getMapper(AttributesWrapper.class).create(id).attrs = attributes(1000);
    world.getMapper(UnitStates.class).create(id).init(id);
    return id;
  }

  private static int monster(World world, float x, float y) {
    int id = world.create();
    MonStats.Entry row = new MonStats.Entry();
    row.Id = "bone-spirit-target";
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

  private static void assertImpactDccFrames(Missiles.Entry impact) {
    DCC dcc = DCC.loadFromFile(Riiablo.mpqs.resolve(
        "data/global/missiles/" + impact.CelFile + ".dcc"));
    try {
      assertEquals(1, dcc.getNumDirections());
      assertEquals(impact.AnimLen, dcc.getNumFramesPerDir());
      assertEquals(13, dcc.getNumFramesPerDir());
    } finally {
      dcc.dispose();
    }
  }

  private static final class ImpactRecorder {
    final ArrayList<MissileImpactEvent> impacts = new ArrayList<>();
    @Subscribe public void onImpact(MissileImpactEvent event) { impacts.add(event); }
  }

  private static final class RecordingFactory extends EntityFactory {
    final ArrayList<Integer> createdIds = new ArrayList<>();
    final ArrayList<String> createdNames = new ArrayList<>();

    int idFor(String name) {
      for (int i = 0; i < createdNames.size(); i++) {
        if (name.equalsIgnoreCase(createdNames.get(i))) return createdIds.get(i);
      }
      return Engine.INVALID_ENTITY;
    }

    @Override public int createMissile(int rowId, Vector2 direction, Vector2 position, int ownerId) {
      Missiles.Entry row = Riiablo.files.Missiles.get(rowId);
      if (row == null) return Engine.INVALID_ENTITY;
      int id = world.create();
      Missile missile = world.getMapper(Missile.class).create(id)
          .set(row, position, row.Range).setOwner(ownerId);
      missile.damageLevel = 20;
      Position missilePosition = world.getMapper(Position.class).create(id);
      missilePosition.position.set(position);
      if (NativeBoneSpiritMotion.handles(row)) {
        missilePosition.initializeNativeCell(
            com.badlogic.gdx.math.MathUtils.floor(position.x + 0.5f),
            com.badlogic.gdx.math.MathUtils.floor(position.y + 0.5f));
        missile.nativeLifetimeFrames = Missile.nativeRangeFrames(row, 20);
      }
      Vector2 velocity = world.getMapper(Velocity.class).create(id).velocity;
      if (NativeBoneSpiritMotion.handles(row)) {
        NativeBoneSpiritMotion.initialVelocity(row, 20, 0, direction, velocity);
      } else {
        velocity.set(direction).setLength(row.Vel);
      }
      createdIds.add(id);
      createdNames.add(row.Missile);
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
