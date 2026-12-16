package com.riiablo.engine.client;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.artemis.World;
import com.artemis.WorldConfigurationBuilder;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.net.Socket;
import com.riiablo.Riiablo;
import com.riiablo.RiiabloTest;
import com.riiablo.attributes.Attributes;
import com.riiablo.attributes.Stat;
import com.riiablo.camera.IsometricCamera;
import com.riiablo.codec.excel.MonStats;
import com.riiablo.engine.Engine;
import com.riiablo.engine.SimulationTickCoordinator;
import com.riiablo.engine.server.Actioneer;
import com.riiablo.engine.server.component.*;
import com.riiablo.engine.server.skill.SkillId;
import com.riiablo.engine.shared.component.Selectable;
import com.riiablo.net.packet.d2gs.CastSkillRequest;
import com.riiablo.net.packet.d2gs.D2GS;
import com.riiablo.save.ItemController;
import com.riiablo.skill.SkillCodes;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MobileCastTest extends RiiabloTest {
  private final CursorMovementSystem cursor = new CursorMovementSystem(false);
  private final HoveredManager hover = new HoveredManager();
  private final Actioneer actions = mock(Actioneer.class);
  private final ClientPointerUiPort ui = mock(ClientPointerUiPort.class);
  private final SimulationTickCoordinator ticks = new SimulationTickCoordinator();
  private World world;
  private int player, target;
  private boolean current = true;

  @BeforeEach void setUpWorld() {
    ClientActionInputPort input = mock(ClientActionInputPort.class);
    when(input.skill(anyInt())).thenAnswer(call -> Riiablo.files.skills.get((int) call.getArgument(0)));
    world = new World(new WorldConfigurationBuilder().with(hover, cursor).build()
        .register("map", new com.riiablo.map.Map(0, 0))
        .register("itemController", mock(ItemController.class))
        .register("iso", new IsometricCamera())
        .register("pointerUi", ui)
        .register("clientActionInput", input)
        .register("simulationTickCoordinator", ticks));
    hover.setEnabled(false);
    cursor.actioneer = actions;
    player = world.create();
    world.getMapper(Position.class).create(player).position.set(10, 10);
    world.getMapper(Angle.class).create(player).target.set(1, 0);
    target = world.create();
    world.getMapper(Position.class).create(target).position.set(12, 10);
    world.getMapper(Selectable.class).create(target);
    world.getMapper(NativePathIdentity.class).create(target).allocated(world, target);
    Monster monster = world.getMapper(Monster.class).create(target);
    monster.monstats = new MonStats.Entry();
    monster.monstats.killable = true;
    Attributes attrs = Attributes.obtainStandard();
    attrs.base().put(Stat.hitpoints, 100f);
    attrs.reset();
    world.getMapper(AttributesWrapper.class).create(target).attrs = attrs;
    when(actions.canInterrupt(player)).thenReturn(true);
    when(actions.isInMeleeRange(player, target, 0)).thenReturn(true);
    cursor.capturePointerInput();
    world.process();
  }

  @AfterEach void close() { if (world != null) world.dispose(); }

  private void cast(int skill) { cursor.castFromTouch(player, skill, () -> current); }
  private void drain() {
    ticks.commands().drain(ticks.nextCommandTick(), command -> ((Runnable) command.payload).run());
  }

  private CursorMovementSystem.TouchAim aim(int skill) {
    cursor.iso.viewportWidth = 800;
    cursor.iso.viewportHeight = 600;
    cursor.iso.set(10, 10);
    return cursor.beginTouchAim(player, skill, () -> current);
  }

  @Test void areaPreviewUsesCasterForStaticFieldAndAimPointForCurses() {
    CursorMovementSystem.TouchAim field = aim(SkillId.STATIC_FIELD);
    assertTrue(field.preview(800, 600, 80, 0));
    assertTrue(field.centered());
    assertEquals(field.drag.source, field.drag.point);
    int range = com.riiablo.engine.server.skill.SorceressSkills.getStaticFieldRadius(
        Riiablo.files.skills.get(SkillId.STATIC_FIELD), 1);
    assertTrue(range > 0);
    assertEquals((float) (Math.sqrt(2) * 16 * range), field.drag.area.x, .001f);
    assertEquals(field.drag.area.x / 2, field.drag.area.y, .001f);
    field.cancel();
    CursorMovementSystem.TouchAim curse = aim(SkillId.AMPLIFY_DAMAGE);
    assertTrue(curse.preview(800, 600, 45, 0));
    assertFalse(curse.centered());
    assertNotEquals(curse.drag.source, curse.drag.point);
    assertTrue(curse.drag.area.x > 0);
    curse.cancel();
    CursorMovementSystem.TouchAim teleport = aim(SkillId.TELEPORT);
    assertTrue(teleport.preview(800, 600, 60, 10));
    assertTrue(teleport.drag.area.isZero());
    assertEquals(0, ticks.commands().pendingCount());
  }

  @Test void dragPreviewDoesNotMoveOrCastAndReleaseFreezesTheIndependentAim() {
    cursor.touchpad = new TouchpadMovementSystem();
    cursor.touchpad.capture(-1, 1);
    CursorMovementSystem.TouchAim aim = aim(SkillId.TELEPORT);
    assertTrue(aim.preview(800, 600, 80, 0));
    assertTrue(aim.ready());
    Vector2 destination = new Vector2(aim.drag.world);
    assertTrue(destination.x > 10 && destination.y < 10);
    assertEquals(0, ticks.commands().pendingCount());
    assertTrue(aim.release());
    assertFalse(aim.release());
    assertFalse(aim.preview(800, 600, -80, 0));
    aim.drag.world.setZero();
    world.getMapper(Position.class).get(player).position.setZero();
    drain();
    verify(actions).cast(player, SkillId.TELEPORT, Engine.INVALID_ENTITY, destination);
    verify(actions, never()).moveTo(anyInt(), anyInt());
    assertTrue(cursor.touchpad.direction(new Vector2()).x < 0);
  }

  @Test void returningToDeadZoneOrChangingSessionCancelsDrag() {
    CursorMovementSystem.TouchAim aim = aim(SkillId.FIRE_BALL);
    assertTrue(aim.preview(800, 600, 50, 12));
    assertFalse(aim.preview(800, 600, 10, 0));
    assertFalse(aim.release());
    aim = aim(SkillId.FIRE_BALL);
    assertTrue(aim.preview(800, 600, 50, 12));
    aim.cancel();
    assertFalse(aim.release());
    aim = aim(SkillId.FIRE_BALL);
    assertTrue(aim.preview(800, 600, 50, 12));
    assertTrue(aim.release());
    current = false;
    drain();
    verify(actions, never()).cast(anyInt(), anyInt(), anyInt(), any());
  }

  @Test void targetedDragDoesNotChaseOrSubstituteAnEntityAfterPreview() {
    prepareApproach();
    CursorMovementSystem.TouchAim aim = aim(SkillId.BASH);
    assertTrue(aim.preview(800, 600, 19, -10));
    assertFalse(aim.ready());
    when(actions.isInMeleeRange(player, target, 0)).thenReturn(true);
    assertTrue(aim.preview(800, 600, 19, -10));
    assertEquals(target, aim.target());
    assertTrue(aim.ready());
    world.getMapper(NativePathIdentity.class).get(target).allocated(world, target);
    assertFalse(aim.release());
    aim = aim(SkillId.BASH);
    assertTrue(aim.preview(800, 600, 19, -10));
    assertTrue(aim.release());
    when(actions.isInMeleeRange(player, target, 0)).thenReturn(false);
    drain();
    verify(actions, never()).moveTo(anyInt(), anyInt());
    verify(actions, never()).cast(anyInt(), anyInt(), anyInt(), any());
  }

  @Test void remoteTargetedDragUsesExistingServerIdMapping() {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    cursor.socket = mock(Socket.class);
    when(cursor.socket.getOutputStream()).thenReturn(bytes);
    world.getMapper(Networked.class).create(target).serverId = 90;
    CursorMovementSystem.TouchAim aim = aim(SkillId.BASH);
    assertTrue(aim.preview(800, 600, 19, -10));
    assertEquals(0, bytes.size());
    assertTrue(aim.release());
    drain();
    ByteBuffer packet = ByteBuffer.wrap(bytes.toByteArray());
    packet.position(4);
    CastSkillRequest request = (CastSkillRequest) D2GS.getRootAsD2GS(packet).data(new CastSkillRequest());
    assertEquals(90, request.targetId());
    assertEquals(SkillId.BASH, request.skillId());
  }

  @Test void groundTapFreezesPointBeforeSimulationTick() {
    cast(SkillId.TELEPORT);
    assertEquals(1, ticks.commands().pendingCount());
    verify(actions, never()).cast(anyInt(), anyInt(), anyInt(), any());
    world.getMapper(Position.class).get(player).position.setZero();
    drain();
    verify(actions).cast(player, SkillId.TELEPORT, Engine.INVALID_ENTITY, new Vector2(22, 10));
  }

  @Test void blockedInputBusyPlayerAndRetiredSessionProduceNoCast() {
    when(ui.blocksWorldInput()).thenReturn(true);
    cast(SkillId.TELEPORT);
    when(ui.blocksWorldInput()).thenReturn(false);
    when(actions.hasSequence(player)).thenReturn(true);
    cast(SkillId.TELEPORT);
    assertEquals(0, ticks.commands().pendingCount());
    when(actions.hasSequence(player)).thenReturn(false);
    cast(SkillId.TELEPORT);
    current = false;
    drain();
    verify(actions, never()).cast(anyInt(), anyInt(), anyInt(), any());
  }

  @Test void meleeRechecksRangeAndEntityLifetimeWithoutRetargeting() {
    cast(SkillId.BASH);
    assertEquals(1, ticks.commands().pendingCount());
    world.getMapper(NativePathIdentity.class).get(target).allocated(world, target);
    drain();
    cast(SkillId.BASH);
    when(actions.isInMeleeRange(player, target, 0)).thenReturn(false);
    drain();
    cast(SkillId.BASH);
    assertEquals(0, ticks.commands().pendingCount());
    verify(actions, never()).cast(anyInt(), anyInt(), anyInt(), any());
  }

  @Test void invalidatedAndNonHostileTargetsDoNotBecomeGroundCasts() {
    cast(SkillId.BASH);
    world.getMapper(Selectable.class).remove(target);
    drain();
    world.getMapper(Selectable.class).create(target);
    world.getMapper(Monster.class).get(target).monstats.npc = true;
    cast(SkillId.BASH);
    assertEquals(0, ticks.commands().pendingCount());
    verify(actions, never()).cast(anyInt(), anyInt(), anyInt(), any());
  }

  private void prepareApproach() {
    cursor.touchpad = new TouchpadMovementSystem();
    when(actions.isInMeleeRange(player, target, 0)).thenReturn(false);
    doAnswer(call -> {
      int id = call.getArgument(1);
      if (id < 0) world.getMapper(Target.class).remove(player);
      else world.getMapper(Target.class).create(player).target = id;
      return null;
    }).when(actions).moveTo(eq(player), anyInt());
  }

  @Test void idleTapApproachesAndStrikesExactlyOnceAtCurrentPosition() {
    prepareApproach();
    cast(SkillId.BASH);
    verify(actions, never()).moveTo(anyInt(), anyInt());
    drain();
    verify(actions).moveTo(player, target);
    world.process();
    verify(actions, never()).cast(anyInt(), anyInt(), anyInt(), any());
    world.getMapper(Position.class).get(target).position.set(11, 10);
    when(actions.isInMeleeRange(player, target, 0)).thenReturn(true);
    world.process();
    drain();
    world.process();
    drain();
    verify(actions).cast(player, SkillId.BASH, target, new Vector2(11, 10));
    verify(actions).moveTo(player, Engine.INVALID_ENTITY);
  }

  @Test void movingOrRemotePlayerDoesNotStartApproach() {
    prepareApproach();
    cursor.touchpad.capture(1, 0);
    cast(SkillId.BASH);
    cursor.touchpad.capture(0, 0);
    cursor.socket = mock(Socket.class);
    cast(SkillId.BASH);
    assertEquals(0, ticks.commands().pendingCount());
    verify(actions, never()).moveTo(anyInt(), anyInt());
  }

  @Test void manualMovementWinsEvenWhenReleasedBeforeFollowingTick() {
    prepareApproach();
    cast(SkillId.BASH);
    drain();
    cursor.touchpad.capture(0, 1);
    cursor.touchpad.capture(0, 0);
    when(actions.isInMeleeRange(player, target, 0)).thenReturn(true);
    world.process();
    drain();
    verify(actions).moveTo(player, Engine.INVALID_ENTITY);
    verify(actions, never()).cast(anyInt(), anyInt(), anyInt(), any());
  }

  @Test void approachInterruptedByAnotherOrderCannotStopThatOrder() {
    prepareApproach();
    cast(SkillId.BASH);
    drain();
    world.getMapper(Target.class).get(player).target = world.create();
    world.process();
    drain();
    verify(actions, never()).moveTo(player, Engine.INVALID_ENTITY);
    verify(actions, never()).cast(anyInt(), anyInt(), anyInt(), any());
  }

  @Test void unreachableTargetTimesOutAndRecycledTargetCannotReceiveQueuedStrike() {
    prepareApproach();
    cast(SkillId.BASH);
    drain();
    for (int i = 0; i < 60; ++i) world.process();
    drain();
    verify(actions).moveTo(player, Engine.INVALID_ENTITY);
    cast(SkillId.BASH);
    drain();
    when(actions.isInMeleeRange(player, target, 0)).thenReturn(true);
    world.process();
    world.getMapper(NativePathIdentity.class).get(target).allocated(world, target);
    drain();
    verify(actions, never()).cast(anyInt(), anyInt(), anyInt(), any());
  }

  @Test void replacementOrderAfterReachingTargetCancelsQueuedStrike() {
    prepareApproach();
    cast(SkillId.BASH);
    drain();
    when(actions.isInMeleeRange(player, target, 0)).thenReturn(true);
    world.process();
    world.getMapper(Target.class).get(player).target = world.create();
    drain();
    verify(actions, never()).moveTo(player, Engine.INVALID_ENTITY);
    verify(actions, never()).cast(anyInt(), anyInt(), anyInt(), any());
  }

  @Test void newSkillCancelsPendingMovementBeforeItStarts() {
    prepareApproach();
    cast(SkillId.BASH);
    cast(SkillId.TELEPORT);
    drain();
    verify(actions, never()).moveTo(anyInt(), anyInt());
    verify(actions).cast(eq(player), eq(SkillId.TELEPORT), anyInt(), any());
  }

  private void stepHold() {
    world.process();
    drain();
  }

  @Test void ordinaryHoldRepeatsOnlyWhenReadyAndStopsOnRejection() {
    when(actions.castAndReport(eq(player), eq(SkillId.BASH), eq(target), any())).thenReturn(true, false);
    assertTrue(cursor.beginTouchHold(player, SkillId.BASH, () -> current));
    stepHold();
    when(actions.hasSequence(player)).thenReturn(true);
    for (int i = 0; i < 10; i++) stepHold();
    verify(actions).castAndReport(eq(player), eq(SkillId.BASH), eq(target), any());
    when(actions.hasSequence(player)).thenReturn(false);
    for (int i = 0; i < 10; i++) stepHold();
    verify(actions, times(2)).castAndReport(eq(player), eq(SkillId.BASH), eq(target), any());
    assertFalse(cursor.holdingTouchSkill());
  }

  @Test void releaseBeforeDrainAndRetiredSessionCancelQueuedAttacks() {
    assertTrue(cursor.beginTouchHold(player, SkillCodes.attack, () -> current));
    world.process();
    cursor.endTouchHold();
    drain();
    assertTrue(cursor.beginTouchHold(player, SkillId.FIRE_BALL, () -> current));
    world.process();
    current = false;
    drain();
    stepHold();
    verify(actions, never()).castAndReport(anyInt(), anyInt(), anyInt(), any());
    assertFalse(cursor.holdingTouchSkill());
  }

  @Test void releasingDuringApproachStopsOnlyItsFollowAndCannotStrike() {
    prepareApproach();
    assertTrue(cursor.beginTouchHold(player, SkillId.BASH, () -> current));
    stepHold();
    verify(actions).moveTo(player, target);
    cursor.endTouchHold();
    when(actions.isInMeleeRange(player, target, 0)).thenReturn(true);
    for (int i = 0; i < 6; ++i) stepHold();
    verify(actions).moveTo(player, Engine.INVALID_ENTITY);
    verify(actions, never()).castAndReport(anyInt(), anyInt(), anyInt(), any());
    assertFalse(cursor.holdingTouchSkill());
  }

  @Test void cancelledTapAndBlockedHoldDoNotRestartAfterMenuCloses() {
    cast(SkillId.TELEPORT);
    cursor.cancelTouchInput();
    drain();
    verify(actions, never()).cast(anyInt(), anyInt(), anyInt(), any());
    assertTrue(cursor.beginTouchHold(player, SkillId.BASH, () -> current));
    world.process();
    when(ui.blocksWorldInput()).thenReturn(true);
    drain();
    stepHold();
    assertFalse(cursor.beginTouchHold(player, SkillId.BASH, () -> current));
    when(ui.blocksWorldInput()).thenReturn(false);
    for (int i = 0; i < 6; ++i) stepHold();
    assertFalse(cursor.holdingTouchSkill());
    verify(actions, never()).castAndReport(anyInt(), anyInt(), anyInt(), any());
  }

  @Test void terminatedChannelDoesNotRestartOrSubmitMoreUpdates() {
    when(actions.castAndReport(anyInt(), anyInt(), anyInt(), any())).thenReturn(true);
    assertTrue(cursor.beginTouchHold(player, SkillId.ARCTIC_BLAST, () -> current));
    stepHold();
    when(actions.hasArcticBlastSequence(player)).thenReturn(false);
    for (int i = 0; i < 8; ++i) stepHold();
    assertFalse(cursor.holdingTouchSkill());
    verify(actions, times(1)).castAndReport(anyInt(), anyInt(), anyInt(), any());
    verify(actions, never()).updateArcticBlastInput(anyInt(), anyBoolean(), anyInt(), any());
  }

  @Test void holdDoesNotRepeatTeleportOrSendRemoteTraffic() {
    assertFalse(cursor.beginTouchHold(player, SkillId.TELEPORT, () -> current));
    cursor.socket = mock(Socket.class);
    assertFalse(cursor.beginTouchHold(player, SkillId.BASH, () -> current));
    stepHold();
    verifyNoInteractions(cursor.socket);
  }

  @Test void heldProjectileFavorsAlignmentAndDoesNotTransferALockToAnotherEnemy() {
    int other = world.create();
    world.getMapper(Position.class).create(other).position.set(11.6f, 10.85f);
    world.getMapper(Selectable.class).create(other);
    world.getMapper(Monster.class).create(other).monstats = world.getMapper(Monster.class).get(target).monstats;
    world.getMapper(AttributesWrapper.class).create(other).attrs = world.getMapper(AttributesWrapper.class).get(target).attrs;
    world.process();
    when(actions.castAndReport(anyInt(), anyInt(), anyInt(), any())).thenReturn(true);
    assertTrue(cursor.beginTouchHold(player, SkillId.FIRE_BALL, () -> current));
    stepHold();
    verify(actions).castAndReport(eq(player), eq(SkillId.FIRE_BALL), eq(target), any());
    world.getMapper(Position.class).get(other).position.set(11, 10);
    for (int i = 0; i < 4; i++) stepHold();
    verify(actions, times(2)).castAndReport(eq(player), eq(SkillId.FIRE_BALL), eq(target), any());
    world.getMapper(NativePathIdentity.class).get(target).allocated(world, target);
    for (int i = 0; i < 6; i++) stepHold();
    assertFalse(cursor.holdingTouchSkill());
    verify(actions, never()).castAndReport(eq(player), anyInt(), eq(other), any());
  }

  @Test void channelSendsAimUpdatesAndOneReleaseWithoutRestarting() {
    when(actions.castAndReport(anyInt(), anyInt(), anyInt(), any())).thenReturn(true);
    assertTrue(cursor.beginTouchHold(player, SkillId.ARCTIC_BLAST, () -> current));
    stepHold();
    when(actions.hasArcticBlastSequence(player)).thenReturn(true);
    when(actions.updateArcticBlastInput(eq(player), eq(true), anyInt(), any())).thenReturn(true);
    world.getMapper(Angle.class).get(player).target.set(0, 1);
    stepHold();
    verify(actions).updateArcticBlastInput(player, true, Engine.INVALID_ENTITY, new Vector2(10, 22));
    world.process();
    cursor.endTouchHold();
    cursor.endTouchHold();
    drain();
    stepHold();
    verify(actions).updateArcticBlastInput(player, false, Engine.INVALID_ENTITY, null);
    verify(actions).updateArcticBlastInput(eq(player), eq(true), anyInt(), any());
    verify(actions).castAndReport(eq(player), eq(SkillId.ARCTIC_BLAST), anyInt(), any());
  }

  @Test void networkCastMapsTargetAndCarriesServerTiming() {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    cursor.socket = mock(Socket.class);
    when(cursor.socket.getOutputStream()).thenReturn(bytes);
    cursor.networkReceiver = mock(ClientNetworkReceiver.class);
    when(cursor.networkReceiver.latestServerTick()).thenReturn(41L);
    world.getMapper(Networked.class).create(target).serverId = 77;
    cast(SkillId.BASH);
    drain();
    ByteBuffer packet = ByteBuffer.wrap(bytes.toByteArray());
    packet.position(4);
    CastSkillRequest request = (CastSkillRequest) D2GS.getRootAsD2GS(packet).data(new CastSkillRequest());
    assertEquals(77, request.targetId());
    assertEquals(SkillId.BASH, request.skillId());
    assertTrue(request.sequence() > 0);
    assertEquals(41, request.observedServerTick());
    assertEquals(43, request.targetTick());
  }
}
