package com.riiablo.engine.server;

import static org.junit.jupiter.api.Assertions.*;

import com.artemis.ComponentMapper;
import com.artemis.World;
import com.artemis.WorldConfigurationBuilder;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import com.riiablo.Riiablo;
import com.riiablo.RiiabloTest;
import com.riiablo.codec.DCC;
import com.riiablo.codec.excel.Missiles;
import com.riiablo.engine.EntityFactory;
import com.riiablo.engine.server.component.Missile;
import com.riiablo.engine.server.component.Position;
import com.riiablo.engine.server.component.Velocity;
import com.riiablo.item.Item;
import com.riiablo.save.CharData;
import net.mostlyoriginal.api.event.common.EventSystem;
import org.junit.jupiter.api.Test;

class NecromancerTeethImpactTest extends RiiabloTest {
  @Test void actualImpactResourceContainsEveryObservedOriginalFrame() {
    JsonValue original = new JsonReader().parse(getClass().getResourceAsStream(
        "/original/necromancer-teeth-impact-draw-1.10f.json"));
    Missiles.Entry source = Riiablo.files.Missiles.get("teeth");
    assertEquals("teethexplode", source.ExplosionMissile);
    Missiles.Entry effect = Riiablo.files.Missiles.get(source.ExplosionMissile);
    assertEquals(204, effect.Id);
    assertEquals(13, effect.Range);
    assertEquals(0, effect.Vel);
    DCC dcc = DCC.loadFromFile(Riiablo.mpqs.resolve(
        "data/global/missiles/" + effect.CelFile + ".dcc"));
    try {
      assertEquals(1, dcc.getNumDirections());
      assertEquals(13, dcc.getNumFramesPerDir());
      assertEquals(18, original.getInt("draw_count"));
      for (JsonValue draw : original.get("draws")) {
        // The original's raw path direction is not the single DCC direction.
        assertNotNull(dcc.getFrame(0, draw.get("cell").getInt("frame")));
      }
      JsonValue pinned = new JsonReader().parse(getClass().getResourceAsStream(
          "/original/necromancer-teeth-impact-pinned-1.10f.json"));
      assertEquals("passed", pinned.getString("outer_status"));
      assertEquals(pinned.get("spawn_identity").getInt("target_id"),
          pinned.get("skill_input").get("target_monster").getInt("unit_id"));
      assertEquals(24, pinned.getInt("draw_count"));
      for (JsonValue draw : pinned.get("draws"))
        assertNotNull(dcc.getFrame(0, draw.get("cell").getInt("frame")));
    } finally {
      dcc.dispose();
    }
  }

  @Test void productionImpactSpawnIsStationaryAndExpiresWithoutAnotherExplosion() throws Exception {
    Factory factory = new Factory();
    MissileCollisionSystem collisions = new MissileCollisionSystem();
    World world = new World(new WorldConfigurationBuilder()
        .with(new EventSystem(), factory, collisions).build()
        .register("factory", factory).register("map", new com.riiablo.map.Map(0, 0)));
    try {
      Missiles.Entry row = Riiablo.files.Missiles.get("teeth");
      Missile source = new Missile().set(row, Vector2.Zero, row.Range).setOwner(-1);
      java.lang.reflect.Method spawn = MissileCollisionSystem.class.getDeclaredMethod(
          "spawnNativeMapExplosion", int.class, Missile.class, int.class, Vector2.class);
      spawn.setAccessible(true);
      spawn.invoke(collisions, -1, source, -1, new Vector2(10, 10));
      assertEquals(1, factory.created);
      int id = factory.last;
      assertEquals(204, world.getMapper(Missile.class).get(id).missile.Id);
      assertEquals(new Vector2(10, 10), world.getMapper(Position.class).get(id).position);
      assertTrue(world.getMapper(Velocity.class).get(id).velocity.isZero());
      world.setDelta(.04f);
      world.process();
      assertTrue(world.getEntityManager().isActive(id));
      for (int tick = 0; tick < 15; tick++) world.process();
      assertFalse(world.getEntityManager().isActive(id), "impact cannot persist indefinitely");
      assertEquals(1, factory.created, "expiry does not recursively spawn another impact");
    } finally {
      world.dispose();
    }
  }

  private static final class Factory extends EntityFactory {
    ComponentMapper<Missile> mMissile;
    ComponentMapper<Position> mPosition;
    ComponentMapper<Velocity> mVelocity;
    int created, last;
    @Override public int createMissile(int row, Vector2 facing, Vector2 position) {
      return createMissile(row, facing, position, -1);
    }
    @Override public int createMissile(int row, Vector2 facing, Vector2 position, int owner) {
      created++; last = world.create();
      Missiles.Entry entry = Riiablo.files.Missiles.get(row);
      mMissile.create(last).set(entry, position, entry.Range).setOwner(owner);
      mPosition.create(last).position.set(position);
      mVelocity.create(last).velocity.set(facing).setLength(entry.Vel);
      return last;
    }
    @Override public int createPlayer(CharData data, Vector2 position) { return -1; }
    @Override public int createDynamicObject(int a, int b, float x, float y) { return -1; }
    @Override public int createStaticObject(int a, int b, float x, float y) { return -1; }
    @Override public int createStaticObjectByClassId(int a, float x, float y) { return -1; }
    @Override public int createMonster(int a, float x, float y) { return -1; }
    @Override public int createWarp(int a, float x, float y) { return -1; }
    @Override public int createItem(Item item, float x, float y) { return -1; }
  }
}
