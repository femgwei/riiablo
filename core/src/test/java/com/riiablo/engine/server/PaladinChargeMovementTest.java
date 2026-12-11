package com.riiablo.engine.server;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.artemis.World;
import com.artemis.WorldConfigurationBuilder;
import com.badlogic.gdx.math.Vector2;
import com.riiablo.Riiablo;
import com.riiablo.RiiabloTest;
import com.riiablo.attributes.Attributes;
import com.riiablo.attributes.Stat;
import com.riiablo.codec.excel.Skills;
import com.riiablo.engine.Engine;
import com.riiablo.engine.EntityFactory;
import com.riiablo.engine.server.component.Angle;
import com.riiablo.engine.server.component.AttributesWrapper;
import com.riiablo.engine.server.component.Casting;
import com.riiablo.engine.server.component.Pathfind;
import com.riiablo.engine.server.component.Player;
import com.riiablo.engine.server.component.Position;
import com.riiablo.engine.server.component.Running;
import com.riiablo.engine.server.component.Size;
import com.riiablo.engine.server.component.Velocity;
import com.riiablo.engine.server.event.AnimDataFinishedEvent;
import com.riiablo.engine.server.event.SkillStartEvent;
import com.riiablo.engine.server.skill.PaladinSkills;
import com.riiablo.map.Map;
import com.riiablo.map.MapGraph;
import com.riiablo.map.pfa.GraphPath;
import com.riiablo.map.pfa.Point2;
import net.mostlyoriginal.api.event.common.EventSystem;
import org.junit.jupiter.api.Test;

class PaladinChargeMovementTest extends RiiabloTest {
  @Test void groundOrderDisplacesPlayerAtOrdinaryWalkAndRunSpeedsAfterCharge() {
    try (Fixture f = new Fixture()) {
      f.actioneer.moveTo(f.player, new Vector2(30, 10));
      float walkStep = f.step();
      f.world.getMapper(Running.class).create(f.player);
      float runStep = f.step();
      f.world.getMapper(Running.class).remove(f.player);
      f.startCharge();
      assertEquals(f.target, f.world.getMapper(Pathfind.class).get(f.player).targetEntityId);
      assertEquals(runStep * (1f + PaladinSkills.getChargeVelocityBonus(f.skill) / 100f),
          f.step(), 0.0001f);
      assertEquals(0f, f.velocity.modeSpeedBonusMultiplier);

      f.actioneer.moveTo(f.player, new Vector2(35, 10));
      assertFalse(f.world.getMapper(Casting.class).has(f.player));
      assertEquals(walkStep, f.step(), 0.0001f);
      f.world.getMapper(Running.class).create(f.player);
      assertEquals(runStep, f.step(), 0.0001f);
    }
  }

  @Test void completedChargeStopsItsPathAndClearsTheLastVelocity() {
    try (Fixture f = new Fixture()) {
      f.startCharge();
      assertTrue(f.step() > 0f);
      f.position(f.target).set(f.position(f.player)).add(1, 0);
      f.actioneer.onAnimDataFinished(AnimDataFinishedEvent.obtain(f.player));
      assertFalse(f.world.getMapper(Casting.class).has(f.player));
      assertFalse(f.world.getMapper(Pathfind.class).has(f.player));
      assertTrue(f.velocity.velocity.isZero());
    }
  }

  @Test void targetOutsideLiveWeaponRangeStillRequiresChargeMovement() {
    try (Fixture f = new Fixture()) {
      f.position(f.target).set(f.position(f.player)).add(4, 0);
      assertFalse(f.actioneer.isInLiveMeleeRange(f.player, f.target));
      assertTrue(f.actioneer.isInMeleeRange(f.player, f.target, 3));

      f.startCharge();
      assertNotNull(f.world.getMapper(Pathfind.class).get(f.player));
      assertTrue(f.step() > 0f);
    }
  }

  @Test void unreachableTargetDoesNotLeaveChargeOrAddSpeedToOrdinaryMovement() {
    try (Fixture f = new Fixture()) {
      f.rejectTargetPath = true;
      f.startCharge();
      assertFalse(f.world.getMapper(Casting.class).has(f.player));
      assertFalse(f.world.getMapper(Pathfind.class).has(f.player));
      f.actioneer.moveTo(f.player, new Vector2(25, 10));
      assertEquals(f.velocity.walkSpeed * f.world.delta * f.velocity.movementMultiplier(),
          f.step(), 0.0001f);
    }
  }

  private static final class Fixture implements AutoCloseable {
    final Skills.Entry skill = Riiablo.files.skills.get("Charge");
    final Actioneer actioneer = new Actioneer();
    final Pathfinder paths = new Pathfinder();
    final VelocityAdder movement = new VelocityAdder();
    final World world;
    final int player;
    final int target;
    final Velocity velocity;
    boolean rejectTargetPath;

    Fixture() {
      Map map = mock(Map.class);
      when(map.findPath(nullable(Map.Zone.class), any(Vector2.class), any(Vector2.class),
          anyInt(), anyInt(), any(GraphPath.class), nullable(MapGraph.Obstacle.class),
          anyInt(), anyInt(), anyBoolean())).thenAnswer(call -> {
            if (rejectTargetPath) return false;
            return makePath(call.getArgument(1), call.getArgument(2), call.getArgument(5));
          });
      when(map.findPartialPath(nullable(Map.Zone.class), any(Vector2.class), any(Vector2.class),
          anyInt(), anyInt(), any(GraphPath.class), nullable(MapGraph.Obstacle.class),
          anyBoolean())).thenAnswer(call ->
              makePath(call.getArgument(1), call.getArgument(2), call.getArgument(5)));
      EntityFactory factory = mock(EntityFactory.class);
      DynamicUnitCollisionSystem collision = mock(DynamicUnitCollisionSystem.class,
          invocation -> invocation.getMethod().getReturnType() == boolean.class
              ? true : RETURNS_DEFAULTS.answer(invocation));
      world = new World(new WorldConfigurationBuilder()
          .with(new EventSystem(), actioneer, paths, movement, factory, collision)
          .build().register("map", map).register("factory", factory));
      world.setDelta(0.04f);
      player = world.create();
      target = world.create();
      world.getMapper(Player.class).create(player);
      world.getMapper(Position.class).create(player).position.set(10, 10);
      world.getMapper(Position.class).create(target).position.set(40, 10);
      world.getMapper(Angle.class).create(player).set(Vector2.X);
      world.getMapper(Size.class).create(player).size = 1;
      world.getMapper(Size.class).create(target).size = 1;
      velocity = world.getMapper(Velocity.class).create(player).setPlayer(6, 9);
      Attributes attrs = Attributes.obtainStandard();
      attrs.base().put(Stat.hitpoints, 100f);
      attrs.reset();
      world.getMapper(AttributesWrapper.class).create(target).attrs = attrs;
    }

    void startCharge() {
      Casting casting = world.getMapper(Casting.class).create(player)
          .set(skill.Id, target, position(target));
      actioneer.onSkillStart(SkillStartEvent.obtain(
          player, skill.Id, target, casting.targetVec, skill.srvstfunc, skill.cltstfunc));
    }

    float step() {
      float before = position(player).x;
      paths.process(player);
      movement.process(player);
      return position(player).x - before;
    }

    Vector2 position(int entityId) {
      return world.getMapper(Position.class).get(entityId).position;
    }

    @Override public void close() {
      world.dispose();
    }

    private static boolean makePath(Vector2 from, Vector2 to, GraphPath path) {
      path.clear();
      path.add(new Point2(Map.round(from.x), Map.round(from.y)));
      path.add(new Point2(Map.round(to.x), Map.round(to.y)));
      return true;
    }
  }
}
