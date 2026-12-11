package com.riiablo.engine.client;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.artemis.World;
import com.artemis.WorldConfigurationBuilder;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.math.Vector2;
import com.riiablo.Riiablo;
import com.riiablo.RiiabloTest;
import com.riiablo.attributes.Attributes;
import com.riiablo.attributes.Stat;
import com.riiablo.camera.IsometricCamera;
import com.riiablo.engine.server.Actioneer;
import com.riiablo.engine.server.component.AttributesWrapper;
import com.riiablo.engine.server.component.Position;
import com.riiablo.engine.server.component.Target;
import com.riiablo.engine.server.skill.SkillId;
import com.riiablo.map.RenderSystem;
import com.riiablo.save.ItemController;
import com.riiablo.skill.SkillCodes;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Real queued and held pointer dispatch, without windows or global input. */
class PoisonDaggerCursorInputTest extends RiiabloTest {
  @ParameterizedTest
  @ValueSource(ints = {SkillId.POISON_DAGGER, SkillId.BASH, SkillId.STUN, SkillId.CONCENTRATE,
      SkillId.BERSERK, SkillId.DOUBLE_SWING, SkillId.BLESSED_HAMMER})
  void rightClickPassesLivingUnitAndItsPositionToTheSelectedSkill(int skill) {
    try (Fixture f = new Fixture()) {
      f.selectRightSkill(skill);
      f.rightDown = true;
      f.cursor.capturePointerInput();
      f.step();
      verify(f.actions).cast(eq(f.player), eq(skill), eq(f.target),
          eq(new Vector2(20, 10)));
    }
  }

  @ParameterizedTest
  @ValueSource(ints = {SkillId.POISON_DAGGER, SkillId.BASH, SkillId.STUN, SkillId.CONCENTRATE,
      SkillId.BERSERK, SkillId.DOUBLE_SWING})
  void rightClickApproachesAndKeepsTheSelectedSkillAfterRelease(int skill) {
    try (Fixture f = new Fixture()) {
      f.selectRightSkill(skill);
      when(f.actions.isInMeleeRange(f.player, f.target, 0)).thenReturn(false);
      doAnswer(call -> {
        f.world.getMapper(Target.class).create(f.player).target = f.target;
        return null;
      }).when(f.actions).moveTo(f.player, f.target);
      f.rightDown = true;
      f.cursor.capturePointerInput();
      f.step();
      verify(f.actions).moveTo(f.player, f.target);
      verify(f.actions, never()).cast(anyInt(), anyInt(), anyInt(), any());
      f.rightDown = false;
      when(f.actions.isInMeleeRange(f.player, f.target, 0)).thenReturn(true);
      f.step();
      verify(f.actions).cast(eq(f.player), eq(skill), eq(f.target),
          eq(new Vector2(20, 10)));
    }
  }

  @Test void heldRightClickUsesSelectedUnitPositionInsteadOfPointerGroundPoint() {
    try (Fixture f = new Fixture()) {
      f.rightDown = true;
      f.cursor.capturePointerInput();
      f.step();
      clearInvocations(f.actions);
      f.step();
      verify(f.actions).cast(eq(f.player), eq(SkillId.POISON_DAGGER), eq(f.target),
          eq(new Vector2(20, 10)));
    }
  }

  @Test void freshLeftClickCanChooseLiveUnitAfterPreviousTargetDied() {
    try (Fixture f = new Fixture()) {
      when(f.selected.action(Input.Buttons.LEFT)).thenReturn(SkillId.POISON_DAGGER);
      f.previousTargetDied = true;
      f.leftDown = true;
      f.cursor.capturePointerInput();
      f.step();
      verify(f.actions).cast(eq(f.player), eq(SkillId.POISON_DAGGER), eq(f.target),
          eq(new Vector2(20, 10)));
    }
  }

  @Test void previousKillStillStopsHeldLeftAttackWithoutANewClick() {
    try (Fixture f = new Fixture()) {
      when(f.selected.action(Input.Buttons.LEFT)).thenReturn(SkillId.POISON_DAGGER);
      f.leftDown = true;
      f.cursor.capturePointerInput();
      f.step();
      clearInvocations(f.actions);
      f.previousTargetDied = true;
      f.step();
      verify(f.actions, never()).cast(anyInt(), anyInt(), anyInt(), any());
      verify(f.actions, never()).clearLastAttackTargetDied(anyInt());
    }
  }

  private static final class Fixture implements AutoCloseable {
    final Input previous = Gdx.input;
    final Input input = mock(Input.class);
    final Actioneer actions = mock(Actioneer.class);
    final ClientActionInputPort selected = mock(ClientActionInputPort.class);
    final CursorMovementSystem cursor = new CursorMovementSystem();
    final World world;
    final int player, target;
    boolean rightDown, leftDown, previousTargetDied;

    Fixture() {
      Gdx.input = input;
      when(input.isButtonPressed(Input.Buttons.RIGHT)).thenAnswer(call -> rightDown);
      when(input.isButtonPressed(Input.Buttons.LEFT)).thenAnswer(call -> leftDown);
      when(input.getX()).thenReturn(300);
      when(input.getY()).thenReturn(200);
      selectRightSkill(SkillId.POISON_DAGGER);
      when(selected.action(Input.Buttons.LEFT)).thenReturn(SkillCodes.attack);
      when(selected.skill(SkillCodes.attack)).thenReturn(Riiablo.files.skills.get(SkillCodes.attack));
      world = new World(new WorldConfigurationBuilder().with(cursor).build()
          .register("iso", mock(IsometricCamera.class, RETURNS_DEEP_STUBS))
          .register("map", new com.riiablo.map.Map(0, 0))
          .register("itemController", mock(ItemController.class))
          .register("clientActionInput", selected)
          .register("pointerUi", mock(ClientPointerUiPort.class)));
      player = world.create(); target = world.create();
      world.getMapper(Position.class).create(player).position.set(10, 10);
      world.getMapper(Position.class).create(target).position.set(20, 10);
      Attributes attrs = Attributes.obtainStandard();
      attrs.base().put(Stat.hitpoints, 100f); attrs.reset();
      world.getMapper(AttributesWrapper.class).create(target).attrs = attrs;
      RenderSystem renderer = mock(RenderSystem.class);
      when(renderer.getSrc()).thenReturn(player);
      HoveredManager hovered = mock(HoveredManager.class);
      when(hovered.getHoveredAt(anyInt(), anyFloat(), anyFloat())).thenReturn(target);
      when(hovered.getHoveredAt(anyInt(), anyFloat(), anyFloat(), anyBoolean())).thenReturn(target);
      cursor.actioneer = actions; cursor.renderer = renderer; cursor.hoveredManager = hovered;
      when(actions.didLastAttackTargetDie(player)).thenAnswer(call -> previousTargetDied);
      doAnswer(call -> { previousTargetDied = false; return null; })
          .when(actions).clearLastAttackTargetDied(player);
      when(actions.canInterrupt(player)).thenReturn(true);
      when(actions.isInMeleeRange(player, target, 0)).thenReturn(true);
      world.setDelta(1f / 25f);
    }
    void selectRightSkill(int skill) {
      when(selected.action(Input.Buttons.RIGHT)).thenReturn(skill);
      when(selected.skill(skill)).thenReturn(Riiablo.files.skills.get(skill));
    }
    void step() { world.process(); }
    @Override public void close() { world.dispose(); Gdx.input = previous; }
  }
}
