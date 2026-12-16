package com.riiablo.engine.client;


import com.artemis.Aspect;
import com.artemis.BaseSystem;
import com.artemis.ComponentMapper;
import com.artemis.EntitySubscription;
import com.artemis.annotations.Wire;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.net.Socket;
import com.badlogic.gdx.utils.TimeUtils;

import com.riiablo.camera.IsometricCamera;
import com.riiablo.engine.Engine;
import com.riiablo.engine.client.component.Hovered;
import com.riiablo.engine.server.Actioneer;
import com.riiablo.engine.server.InteractionRange;
import com.riiablo.engine.server.component.Angle;
import com.riiablo.engine.server.component.NativePathIdentity;
import com.riiablo.engine.server.component.AttributesWrapper;
import java.util.function.BooleanSupplier;
import com.riiablo.engine.server.component.Interactable;
import com.riiablo.engine.server.component.MapWrapper;
import com.riiablo.engine.server.component.Pathfind;
import com.riiablo.engine.server.component.Position;
import com.riiablo.engine.server.component.Player;
import com.riiablo.engine.server.component.UnitStates;
import com.riiablo.engine.server.skill.NecromancerSkills;
import com.riiablo.engine.server.skill.SkillFormula;
import com.riiablo.engine.server.skill.SorceressSkills;
import com.riiablo.engine.server.component.Networked;
import com.riiablo.engine.server.component.Size;
import com.riiablo.engine.server.component.Target;
import com.riiablo.engine.server.skill.NativeSkillResolver;
import com.riiablo.engine.server.skill.SkillId;
import com.riiablo.attributes.Attributes;
import com.riiablo.attributes.Stat;
import com.riiablo.codec.excel.Skills;
import com.riiablo.item.Item;
import com.riiablo.map.Map;
import com.riiablo.map.RenderSystem;
import com.riiablo.profiler.ProfilerSystem;
import com.riiablo.save.ItemController;
import com.riiablo.skill.SkillCodes;

@Wire(failOnNull = false)
public class CursorMovementSystem extends BaseSystem {
  private static final String TAG = "CursorMovementSystem";
  static final int MELEE_APPROACH_RANGE_BONUS = 0;
  private static final float HELD_PATH_REFRESH_DISTANCE = 1.5f;
  private static final float HELD_PATH_DIRECTION_COS = 0.99026805f; // 8 degrees

  private final boolean pollMouse;
  private int touchTarget = Engine.INVALID_ENTITY;
  private int touchSkill = Engine.INVALID_ENTITY;
  private long lastTouch;
  private NativePathIdentity.Token touchIdentity;
  private TouchApproach touchApproach;
  private TouchHold touchHold;
  private long touchRevision;
  protected ComponentMapper<NativePathIdentity> mIdentity;
  protected ComponentMapper<Angle> mAngle;
  protected TouchpadMovementSystem touchpad;

  public CursorMovementSystem() { this(true); }

  public CursorMovementSystem(boolean pollMouse) { this.pollMouse = pollMouse; }

  protected ComponentMapper<Target> mTarget;
  protected ComponentMapper<Networked> mNetworked;
  protected ComponentMapper<Pathfind> mPathfind;
  protected ComponentMapper<Position> mPosition;
  protected ComponentMapper<Interactable> mInteractable;
  protected ComponentMapper<Size> mSize;
  protected ComponentMapper<AttributesWrapper> mAttributesWrapper;

  protected RenderSystem renderer;
  protected ProfilerSystem profiler;
  protected Actioneer actioneer;
  protected HoveredManager hoveredManager;
  protected ClientUnitLifecycleSystem lifecycle;
  protected ClientNetworkReceiver networkReceiver;
  @Wire(name = "pointerUi", failOnNull = false)
  protected ClientPointerUiPort pointerUi;
  @Wire(name = "simulationTickCoordinator", failOnNull = false)
  protected com.riiablo.engine.SimulationTickCoordinator simulationTickCoordinator;
  @Wire(name = "clientActionInput", failOnNull = false)
  protected ClientActionInputPort actionInput;

  @Wire(name = "iso")
  protected IsometricCamera iso;

  @Wire(name = "client.socket", failOnNull = false)
  protected Socket socket;

  @Wire(name = "map")
  protected Map map;

  @Wire(name = "itemController")
  protected ItemController itemController;

  EntitySubscription hoveredSubscriber;
  boolean requireRelease;
  /** One-shot left-click captured on the render frame and consumed by the next sim tick. */
  private final PointerClickQueue pendingLeftClicks = new PointerClickQueue();
  /** Right-side skills use the same edge queue so a short Throw click cannot miss a 25 Hz tick. */
  private final PointerClickQueue pendingRightClicks = new PointerClickQueue();
  private boolean sampledLeftDown;
  private boolean sampledRightDown;
  private boolean pendingLeftRelease;
  private float pendingLeftReleaseX;
  private float pendingLeftReleaseY;
  int lastInteractionTraceTarget = Engine.INVALID_ENTITY;
  long lastInteractionTraceMillis;
  int lastAttackRangeTarget = Engine.INVALID_ENTITY;
  int lastAttackRangeSkill = Integer.MIN_VALUE;
  boolean lastAttackRangeInMelee;
  boolean lastAttackRangeCanThrow;
  boolean lastAttackRangeRangedNormal;
  boolean attackRangeTraceInitialized;
  long lastAttackRangeTraceMillis;
  /** Skill captured when a unit click starts an out-of-range melee approach. */
  int approachTarget = Engine.INVALID_ENTITY;
  int approachSkill = Engine.INVALID_ENTITY;

  private final Vector2 tmpVec2 = new Vector2();

  @Override
  protected void initialize() {
    hoveredSubscriber = world.getAspectSubscriptionManager().get(Aspect.all(Hovered.class));
  }

  @Override
  protected void processSystem() {
    if (!pollMouse) {
      if (touchHold != null) touchHold.step();
      if (touchApproach != null) touchApproach.step();
      return;
    }
    if (pointerUi != null && pointerUi.blocksWorldInput()) return;
    if (profiler != null && profiler.hit()) {
      traceBlockedClick("profiler");
      return;
    }
    
    // D2MOD: Check if player is dead, if so, block all input except ESC key
    final int playerId = renderer.getSrc();
    if (lifecycle != null && lifecycle.isPlayerDead(playerId)) {
      // Player is dead, block all movement/attack input
      // ESC key handling for respawn should be done elsewhere (e.g., GameScreen)
      return;
    }

    // A channel is already casting, so the ordinary canStartCast gate below
    // must not discard its held pointer or release. Queue this with other
    // fixed-step input; never read Gdx input from authoritative animation code.
    if (socket == null && actioneer.hasArcticBlastSequence(playerId)) {
      boolean right = Gdx.input.isButtonPressed(Input.Buttons.RIGHT);
      boolean left = Gdx.input.isButtonPressed(Input.Buttons.LEFT)
          && pointerUi != null && pointerUi.shiftDown();
      int selected = actionInput == null ? Engine.INVALID_ENTITY
          : actionInput.action(right ? Input.Buttons.RIGHT : Input.Buttons.LEFT);
      boolean held = (right || left) && selected == SkillId.ARCTIC_BLAST
          && uiHitSource(Gdx.input.getX(), Gdx.input.getY()) == null;
      int target = held ? getSkillTargetAt(playerId, Gdx.input.getX(), Gdx.input.getY(), selected)
          : Engine.INVALID_ENTITY;
      iso.agg(tmpVec2.set(Gdx.input.getX(), Gdx.input.getY())).unproject().toWorld();
      Vector2 aim = new Vector2(tmpVec2);
      enqueueMovement(() -> actioneer.updateArcticBlastInput(playerId, held, target, aim), "skill.arctic-input");
    }

    // A short click can begin and end between two 25 Hz simulation ticks. The
    // render frame captures its coordinates; consume it once here so a ground
    // move is never lost just because the button was released before the next
    // fixed step.
    if (consumePendingMercenaryPotionDrop()) return;
    if (consumePendingLeftPress(playerId)) return;
    if (consumePendingRightPress(playerId)) return;
    
    String hitSource = uiHitSource(Gdx.input.getX(), Gdx.input.getY());
    if (hitSource != null) {
      traceBlockedClick(hitSource);
      return;
    }

    final boolean leftPressed = Gdx.input.isButtonPressed(Input.Buttons.LEFT);
    final boolean rightPressed = Gdx.input.isButtonPressed(Input.Buttons.RIGHT);
    final boolean shiftDown = pointerUi != null && pointerUi.shiftDown();
    if ((leftPressed && shiftDown) || rightPressed) {
      final int skillId = actionInput == null ? Engine.INVALID_ENTITY : actionInput.action(
          leftPressed ? Input.Buttons.LEFT : Input.Buttons.RIGHT);
      final int targetId = getSkillTargetAt(playerId, Gdx.input.getX(), Gdx.input.getY(), skillId);
      if (!allowsNonLivingSkillTarget(skillId, targetId)
          && !NativeSkillResolver.requiresCorpse(skillEntry(skillId))
          && targetId != Engine.INVALID_ENTITY && isTargetDead(targetId)) {
        stopTargeting(playerId);
      } else {
        iso.agg(tmpVec2.set(Gdx.input.getX(), Gdx.input.getY())).unproject().toWorld();
        if (targetId != Engine.INVALID_ENTITY && mPosition.has(targetId)) {
          tmpVec2.set(mPosition.get(targetId).position);
        }
        if (!isSkillAllowedForInput(playerId, skillId)) {
          stopTargeting(playerId);
          return;
        }
        // Shift-click/right-click bypasses updateLeft(). Keep the same melee
        // range contract here so normal Attack cannot damage a distant target.
        // Bows and crossbows are the exception: their normal Attack is ranged.
        if (!canStartCast(playerId)) {
          return;
        }
        if (rightPressed && !shiftDown && shouldMoveOnUntargetedRightClick(
            targetId, false, skillEntry(skillId))) {
          moveToGround(playerId, tmpVec2);
        } else if (targetId != Engine.INVALID_ENTITY && isMeleeNormalAttack(skillId)
            && !actioneer.isInMeleeRange(
                playerId, targetId, MELEE_APPROACH_RANGE_BONUS)) {
          Gdx.app.log(TAG, "[ATTACK_RANGE] rejected remote normal attack player=" + playerId
              + " skill=" + skillId + " target=" + targetId + " mode=melee");
          if (shiftDown) {
            requestCast(playerId, skillId, Engine.INVALID_ENTITY, tmpVec2);
          } else {
            moveToTargetForSkill(playerId, targetId, skillId);
          }
        } else {
          requestCast(playerId, skillId, targetId, tmpVec2);
        }
      }
    } else {
      updateLeft();
    }
  }

  /** Samples the input edge once per render frame, before the fixed-step loop. */
  public void capturePointerInput() {
    if (!pollMouse || Gdx.input == null) return;
    if (pointerUi != null && pointerUi.blocksWorldInput()) {
      pendingLeftClicks.poll();
      pendingRightClicks.poll();
      pendingLeftRelease = false;
      sampledLeftDown = Gdx.input.isButtonPressed(Input.Buttons.LEFT);
      sampledRightDown = Gdx.input.isButtonPressed(Input.Buttons.RIGHT);
      return;
    }
    boolean leftDown = Gdx.input.isButtonPressed(Input.Buttons.LEFT);
    if (!leftDown && sampledLeftDown) {
      pendingLeftRelease = true;
      pendingLeftReleaseX = Gdx.input.getX();
      pendingLeftReleaseY = Gdx.input.getY();
    }
    if (leftDown && !sampledLeftDown) {
      pendingLeftClicks.capture(Gdx.input.getX(), Gdx.input.getY(), TimeUtils.millis(),
          networkReceiver == null ? 0L : networkReceiver.latestServerTick(),
          pointerUi != null && pointerUi.shiftDown());
    }
    sampledLeftDown = leftDown;
    boolean rightDown = Gdx.input.isButtonPressed(Input.Buttons.RIGHT);
    if (rightDown && !sampledRightDown) {
      pendingRightClicks.capture(Gdx.input.getX(), Gdx.input.getY(), TimeUtils.millis(),
          networkReceiver == null ? 0L : networkReceiver.latestServerTick(),
          pointerUi != null && pointerUi.shiftDown());
    }
    sampledRightDown = rightDown;
  }

  /**
   * Scene2D ClickListener only receives a release when its own actor captured
   * the press. A potion drag starts in an inventory slot, so the portrait must
   * consume the render-frame release explicitly when the cursor is over it.
   */
  private boolean consumePendingMercenaryPotionDrop() {
    if (!pendingLeftRelease) return false;
    pendingLeftRelease = false;
    if (pointerUi == null || !pointerUi.mercenaryPortraitContains(
        pendingLeftReleaseX, pendingLeftReleaseY)) return false;
    // Keep the UI click consumed even if the item is not a healing potion; the
    // invalid item remains on the cursor instead of being dropped on the map.
    pointerUi.useMercenaryCursorPotion();
    return true;
  }

  private boolean consumePendingLeftPress(int src) {
    PointerClickQueue.Click click = pendingLeftClicks.poll();
    if (click == null) return false;
    float pendingLeftX = click.screenX;
    float pendingLeftY = click.screenY;

    // UI clicks must remain owned by Stage. Use the captured coordinates rather
    // than the current cursor, which may already have moved by this tick.
    // A potion is commonly picked up in an inventory slot and then released on
    // the portrait.  The Stage hit-test only reports that the HUD owns the
    // click; it does not dispatch the Scene2D listener because this queue is
    // consumed by the simulation loop.  Route that specific case explicitly
    // before returning from the generic UI-click branch.
    if (pointerUi != null && pointerUi.mercenaryPortraitContains(pendingLeftX, pendingLeftY)
        && pointerUi.cursorHasItem()) {
      int itemId = pointerUi.cursorItemId();
      boolean used = pointerUi.useMercenaryCursorPotion();
      Gdx.app.log(TAG, "[MERC_POTION_UI] phase=queued-click used=" + used
          + " item=" + itemId);
      return true;
    }
    String hitSource = uiHitSource(pendingLeftX, pendingLeftY);
    if (hitSource != null) {
      traceBlockedClick("queued-" + hitSource);
      return true;
    }

    // A held item changes the meaning of a world click from "interact with
    // whatever is under the cursor" to "drop this item here".  Consume that
    // action before HoveredManager can resolve a ground item at the same point;
    // otherwise one click first picks up the old item and then drops the held
    // item, which is not how the native client behaves.
    if (shouldDropHeldItemOnWorldClick(
        pointerUi != null && pointerUi.cursorHasItem(), hitSource != null)) {
      itemController.cursorToGround();
      requireRelease = true;
      return true;
    }

    long age = Math.max(0L, TimeUtils.millis() - click.capturedAtMillis);
    long consumedTick = networkReceiver == null ? 0L : networkReceiver.latestServerTick();
    long tickDelay = inputTickDelay(click.observedTick, consumedTick);
    if (age > 40L || tickDelay > 1L) {
      Gdx.app.log(TAG, "[INPUT_QUEUE] phase=consume player=" + src
          + " ageMs=" + age + " observedTick=" + click.observedTick
          + " consumedTick=" + consumedTick + " tickDelay=" + tickDelay
          + " x=" + pendingLeftX + " y=" + pendingLeftY);
    }

    if (click.shiftDown) {
      if (!canStartCast(src)) {
        pendingLeftClicks.restore(click);
        return false;
      }
      int skillId = actionInput == null ? Engine.INVALID_ENTITY
          : actionInput.action(Input.Buttons.LEFT);
      if (!isSkillAllowedForInput(src, skillId)) {
        stopTargeting(src);
        return true;
      }
      int targetId = getHoveredAt(src, pendingLeftX, pendingLeftY);
      iso.agg(tmpVec2.set(pendingLeftX, pendingLeftY)).unproject().toWorld();
      if (targetId != Engine.INVALID_ENTITY && isMeleeNormalAttack(skillId)
          && !actioneer.isInMeleeRange(src, targetId, MELEE_APPROACH_RANGE_BONUS)) {
        targetId = Engine.INVALID_ENTITY;
      }
      requestCast(src, skillId, targetId, tmpVec2);
      return true;
    }

    // If HoveredManager already observed the clicked entity, preserve the
    // normal interaction/attack path. Otherwise this is a ground click and we
    // can immediately enqueue its world destination from the captured point.
    if (getHoveredAt(src, pendingLeftX, pendingLeftY) != Engine.INVALID_ENTITY) {
      // A click arriving while the previous attack/throw sequence is still
      // active is not actionable yet. Do not swallow it: fall through to the
      // legacy edge/release path so a short throw click can be retried once
      // the sequence becomes interruptible.
      // A fresh unit click starts a new selection. The previous kill latch
      // still stops a held attack, but must not turn this new click into a move.
      if (!actioneer.hasCasting(src) && !actioneer.hasSequence(src)) {
        actioneer.clearLastAttackTargetDied(src);
      }
      if (touchDown(src, pendingLeftX, pendingLeftY)) return true;
      pendingLeftClicks.restore(click);
      return false;
    }
    iso.agg(tmpVec2.set(pendingLeftX, pendingLeftY)).unproject().toWorld();
    if (actioneer.canInterrupt(src)) moveToGround(src, tmpVec2);
    return true;
  }

  private boolean consumePendingRightPress(int src) {
    PointerClickQueue.Click click = pendingRightClicks.poll();
    if (click == null) return false;

    // Right-click starts a new action even when it lands on the world. Clear
    // any vendor cursor mode before the UI/world handler processes that action.
    if (pointerUi != null) pointerUi.cancelVendorTradeMode();

    if (pointerUi != null && pointerUi.mercenaryPortraitContains(click.screenX, click.screenY)) {
      // The simulation-side pointer queue can consume the click before
      // Scene2D's ClickListener sees it. Route the portrait action here too.
      pointerUi.showHirelingPanel();
      return true;
    }
    if (uiHitSource(click.screenX, click.screenY) != null) return true;

    int skillId = actionInput == null ? Engine.INVALID_ENTITY
        : actionInput.action(Input.Buttons.RIGHT);
    // A second press during the same channel is input for that live action.
    // Retrying it as a new queued cast would restart spraying after release.
    if (skillId == SkillId.ARCTIC_BLAST && actioneer.hasArcticBlastSequence(src)) return true;

    if (!canStartCast(src)) {
      pendingRightClicks.restore(click);
      return false;
    }

    int targetId = getSkillTargetAt(src, click.screenX, click.screenY, skillId);
    if (targetId != Engine.INVALID_ENTITY
        && !allowsNonLivingSkillTarget(skillId, targetId)
        && !NativeSkillResolver.requiresCorpse(skillEntry(skillId)) && isTargetDead(targetId)) {
      stopTargeting(src);
      return true;
    }
    if (!isSkillAllowedForInput(src, skillId)) {
      stopTargeting(src);
      return true;
    }
    iso.agg(tmpVec2.set(click.screenX, click.screenY)).unproject().toWorld();
    if (targetId != Engine.INVALID_ENTITY && mPosition.has(targetId)) {
      tmpVec2.set(mPosition.get(targetId).position);
    }
    if (shouldMoveOnUntargetedRightClick(
        targetId, click.shiftDown, skillEntry(skillId))) {
      moveToGround(src, tmpVec2);
      return true;
    }
    if (targetId != Engine.INVALID_ENTITY && isMeleeNormalAttack(skillId)
        && !actioneer.isInMeleeRange(src, targetId, MELEE_APPROACH_RANGE_BONUS)) {
      if (click.shiftDown) {
        requestCast(src, skillId, Engine.INVALID_ENTITY, tmpVec2);
      } else {
        moveToTargetForSkill(src, targetId, skillId);
      }
      return true;
    }
    requestCast(src, skillId, targetId, tmpVec2);
    return true;
  }

  /** Returns the authoritative snapshot-Tick delay for a captured click. */
  static long inputTickDelay(long capturedTick, long consumedTick) {
    if (capturedTick <= 0L || consumedTick <= 0L) return -1L;
    return Math.max(0L, consumedTick - capturedTick);
  }

  static boolean shouldDropHeldItemOnWorldClick(boolean cursorHasItem, boolean stageHit) {
    return cursorHasItem && !stageHit;
  }

  private String uiHitSource(float screenX, float screenY) {
    return pointerUi == null ? null : pointerUi.hitSource(screenX, screenY);
  }

  private void updateLeft() {
    int src = renderer.getSrc();
    boolean pressed = Gdx.input.isButtonPressed(Input.Buttons.LEFT);
    if (pressed && !requireRelease) {
      if (pointerUi != null && pointerUi.cursorHasItem()) {
        itemController.cursorToGround();
        requireRelease = true;
        return;
      }

      // exiting dialog should block all input until button is released to prevent menu from closing the following frame
      if (pointerUi != null && pointerUi.dismissDialogOrMenu()) {
        requireRelease = true;
        return;
      }

      // set target entity -- unsets and interacts when within range
      boolean touched = touchDown(src);
      boolean canInterrupt = actioneer.canInterrupt(src);
      Gdx.app.log(TAG, "[GROUND_DISPATCH] entity=" + src + " touched=" + touched
          + " canInterrupt=" + canInterrupt + " casting=" + actioneer.hasCasting(src)
          + " sequence=" + actioneer.hasSequence(src)
          + " hovered=" + getHoveredAt(src, Gdx.input.getX(), Gdx.input.getY()));
      if (!touched && canInterrupt) {
        iso.agg(tmpVec2.set(Gdx.input.getX(), Gdx.input.getY())).unproject().toWorld();
        moveToGround(src, tmpVec2);
      } else if (!touched) {
        Gdx.app.log(TAG, "[GROUND_MOVE_REJECT] entity=" + src
            + " reason=canInterrupt=false casting=" + actioneer.hasCasting(src)
            + " sequence=" + actioneer.hasSequence(src));
      }
    } else if (!pressed && actioneer.canInterrupt(src)) {
      requireRelease = false;
      actioneer.clearLastAttackTargetDied(src);
      Target target = mTarget.get(src);
      if (target != null) {
        int targetId = target.target;
        // The target component can outlive the target entity for one client
        // tick (for example when a missile kills it between mouse-down and
        // mouse-up). ComponentMapper.get() does not accept INVALID_ENTITY;
        // clear the stale interaction target before touching its position.
        if (targetId == Engine.INVALID_ENTITY || !mPosition.has(src)
            || !mPosition.has(targetId)) {
          stopTargeting(src);
          return;
        }
        Vector2 srcPos = mPosition.get(src).position;
        Vector2 targetPos = mPosition.get(targetId).position;
        // not interactable -> attacking? check weapon range to auto attack or cast spell
        Interactable interactable = mInteractable.get(targetId);
        final float dst = srcPos.dst(targetPos);
        if (interactable != null
            && InteractionRange.contains(dst, interactable, mSize.get(src))) {
          traceInteraction(src, targetId, interactable, dst, "trigger", true);
          stopTargeting(src);
          actioneer.faceTarget(src, targetId);
          interactable.interactor.interact(src, targetId);
        } else if (interactable != null) {
          traceInteraction(src, targetId, interactable, dst, "approach", false);
        } else if (interactable == null) {
          if (isTargetDead(targetId)) {
            stopTargeting(src);
            return;
          }
          if (actioneer.didLastAttackTargetDie(src)) return;
          
          // Check if in melee range
          boolean inMeleeRange = actioneer.isInMeleeRange(
              src, targetId, MELEE_APPROACH_RANGE_BONUS);
          
          final int selectedSkillId = skillForApproachedTarget(
              approachTarget, approachSkill, targetId,
              actionInput == null ? Engine.INVALID_ENTITY : actionInput.action(Input.Buttons.LEFT));
          final boolean explicitThrowSkill = isThrowSkill(selectedSkillId);
          final boolean rangedNormalAttack = isRangedNormalAttack(selectedSkillId);

          // Check if the selected skill is an explicit throw and the equipped
          // weapon is throwable and has quantity. A throwable weapon does not
          // turn the normal Attack skill into a ranged attack.
          boolean canThrow = false;
          Item weapon = actionInput == null ? null : actionInput.equippedThrowableWeapon();
          
          if (weapon != null && weapon.attrs != null) {
            com.riiablo.attributes.StatRef quantity = weapon.attrs.base().get(Stat.quantity);
            canThrow = canStartExplicitThrow(explicitThrowSkill, true,
                quantity != null ? quantity.asInt() : 0);
          }

          traceAttackRange(src, targetId, selectedSkillId, dst, inMeleeRange,
              explicitThrowSkill, canThrow, rangedNormalAttack);

          // Bow/crossbow Attack is a normal ranged attack, even though it uses
          // SkillCodes.attack rather than an explicit bow skill.  Treating
          // only Throw as ranged made an unshifted left click chase the target
          // until melee range before ServerSkillSystem could create the arrow.
          if (canStartTargetedAttack(inMeleeRange, canThrow, rangedNormalAttack)
              || selectedSkillId == SkillId.UNSUMMON) {
            requestCast(src, selectedSkillId, targetId, targetPos);
            // A release is a single attack request.  Clear the interaction
            // target immediately; retaining it caused every subsequent
            // interruptible frame to replay the attack animation forever.
            stopTargeting(src);
          }
        }
      }
    }
  }

  private void moveToGround(int src, Vector2 destination) {
    final Vector2 capturedDestination = new Vector2(destination);
    Gdx.app.log(TAG, String.format("[GROUND_CLICK] entity=%d screen=(%d,%d) world=(%.2f,%.2f)",
        src, Gdx.input.getX(), Gdx.input.getY(), destination.x, destination.y));
    enqueueMovement(() -> executeMoveToGround(src, capturedDestination), "movement.cursor.ground");
  }

  private void moveToTarget(int src, int target) {
    enqueueMovement(() -> executeMoveToTarget(src, target), "movement.cursor.target");
  }

  private void moveToTargetForSkill(int src, int target, int skillId) {
    enqueueMovement(() -> executeMoveToTargetForSkill(src, target, skillId),
        "movement.cursor.skill");
  }

  private void stopTargeting(int src) {
    enqueueMovement(() -> {
      clearApproachSkill();
      actioneer.moveTo(src, Engine.INVALID_ENTITY);
    }, "movement.cursor.stop");
  }

  private void executeMoveToGround(int src, Vector2 destination) {
    clearApproachSkill();
    Position position = mPosition.get(src);
    Pathfind pathfind = mPathfind.get(src);
    if (!shouldRefreshHeldGroundPath(
        position != null ? position.position : null, pathfind, destination)) return;
    closeTradePanelsForMovement();
    Gdx.app.log(TAG, String.format("[GROUND_MOVE_REQUEST] entity=%d from=(%.2f,%.2f) to=(%.2f,%.2f)",
        src, position != null ? position.position.x : Float.NaN,
        position != null ? position.position.y : Float.NaN, destination.x, destination.y));
    actioneer.moveTo(src, destination);
  }

  private void executeMoveToTarget(int src, int target) {
    clearApproachSkill();
    closeTradePanelsForMovement();
    actioneer.moveTo(src, target);
  }

  private void executeMoveToTargetForSkill(int src, int target, int skillId) {
    rememberApproachSkill(target, skillId);
    closeTradePanelsForMovement();
    actioneer.moveTo(src, target);
  }

  private void enqueueMovement(Runnable movement, String kind) {
    if (simulationTickCoordinator == null) {
      Gdx.app.log(TAG, "[MOVEMENT_COMMAND] phase=execute-immediate kind=" + kind);
      movement.run();
      return;
    }
    long targetTick = simulationTickCoordinator.nextCommandTick();
    Gdx.app.log(TAG, "[MOVEMENT_COMMAND] phase=submit kind=" + kind
        + " currentTick=" + simulationTickCoordinator.tick() + " targetTick=" + targetTick
        + " phase=" + simulationTickCoordinator.phase());
    com.riiablo.engine.SimulationCommandEnvelope command =
        simulationTickCoordinator.commands().submit(
            com.riiablo.engine.SimulationCommandEnvelope.builder("client-input", kind,
                (Runnable) () -> {
                  Gdx.app.log(TAG, "[MOVEMENT_COMMAND] phase=execute kind=" + kind
                      + " tick=" + simulationTickCoordinator.tick());
                  movement.run();
                }).tick(targetTick));
    if (command == null) {
      Gdx.app.log(TAG, "[MOVEMENT_COMMAND] phase=reject kind=" + kind
          + " reason=" + simulationTickCoordinator.commands().lastRejection());
    }
  }

  private void rememberApproachSkill(int target, int skillId) {
    approachTarget = target;
    approachSkill = skillId;
  }

  private void clearApproachSkill() {
    approachTarget = Engine.INVALID_ENTITY;
    approachSkill = Engine.INVALID_ENTITY;
  }

  static int skillForApproachedTarget(
      int approachTarget, int approachSkill, int currentTarget, int fallbackSkill) {
    return approachTarget == currentTarget && approachSkill != Engine.INVALID_ENTITY
        ? approachSkill
        : fallbackSkill;
  }

  private void closeTradePanelsForMovement() {
    if (pointerUi != null) pointerUi.closeTradePanelsForMovement();
  }

  static boolean shouldRefreshHeldGroundPath(
      Vector2 position, Pathfind pathfind, Vector2 requestedDestination) {
    if (position == null || pathfind == null || requestedDestination == null) return true;
    if (pathfind.targetEntityId != Engine.INVALID_ENTITY) return true;
    // A stable pointer must not preserve a path that no longer makes progress
    // (for example after a unit occupies its next segment).
    if (pathfind.stalledTime >= 0.25f) return true;

    float remainingX = pathfind.destination.x - position.x;
    float remainingY = pathfind.destination.y - position.y;
    float remainingLen2 = remainingX * remainingX + remainingY * remainingY;
    if (remainingLen2 <= HELD_PATH_REFRESH_DISTANCE * HELD_PATH_REFRESH_DISTANCE) return true;

    float requestedX = requestedDestination.x - position.x;
    float requestedY = requestedDestination.y - position.y;
    float requestedLen2 = requestedX * requestedX + requestedY * requestedY;
    if (requestedLen2 <= 0.0001f) return false;

    float alignment = (remainingX * requestedX + remainingY * requestedY)
        / (float) Math.sqrt(remainingLen2 * requestedLen2);
    return alignment < HELD_PATH_DIRECTION_COS;
  }

  private NativePathIdentity.Token identity(int id) {
    NativePathIdentity identity = id < 0 ? null : mIdentity.get(id);
    return identity == null ? null : identity.token();
  }

  private boolean inputReady(int player) {
    return player >= 0 && mPosition.has(player)
        && (pointerUi == null || !pointerUi.blocksWorldInput())
        && (lifecycle == null || !lifecycle.isPlayerDead(player)) && canStartCast(player);
  }

  /** Only repeat actions with explicit support. Never repeat mobility, summon or toggle skills. */
  private boolean repeatable(int skill) {
    if (skill == SkillId.CHARGE) return false;
    if (skill == SkillCodes.attack || isMeleeNormalAttack(skill)) return true;
    switch (skill) {
      case SkillId.ARCTIC_BLAST:
      case SkillId.FIRE_BOLT:
      case SkillId.FIRE_BALL:
      case SkillId.CHARGED_BOLT:
      case SkillId.LIGHTNING:
      case SkillId.CHAIN_LIGHTNING:
      case SkillId.ICE_BOLT:
      case SkillId.ICE_BLAST:
      case SkillId.MAGIC_ARROW:
      case SkillId.FIRE_ARROW:
      case SkillId.COLD_ARROW:
      case SkillId.BONE_SPEAR:
      case SkillId.TEETH:
      case SkillId.TORNADO:
        return true;
      default:
        return false;
    }
  }

  /** A hold never synthesizes mouse events or network traffic. */
  public boolean beginTouchHold(int player, int skill, BooleanSupplier current) {
    if (pollMouse || socket != null || !current.getAsBoolean() || player < 0
        || !mPosition.has(player) || !mAngle.has(player) || skillEntry(skill) == null
        || (pointerUi != null && pointerUi.blocksWorldInput())
        || (lifecycle != null && lifecycle.isPlayerDead(player))
        || !repeatable(skill) || !isSkillAllowedForInput(player, skill)) return false;
    cancelTouchInput();
    touchHold = new TouchHold(player, skill, current);
    return true;
  }

  public boolean holdingTouchSkill() { return touchHold != null; }

  public void cancelTouchInput() {
    if (touchHold == null) cancelTouchApproach();
    else endTouchHold();
  }

  public void endTouchHold() {
    TouchHold hold = touchHold;
    if (hold == null) return;
    touchHold = null;
    cancelTouchApproach();
    if (hold.channel && hold.accepted) {
      enqueueMovement(() -> {
        if (identity(hold.player) == hold.actor && actioneer.hasArcticBlastSequence(hold.player)) {
          actioneer.updateArcticBlastInput(hold.player, false, Engine.INVALID_ENTITY, null);
        }
      }, "skill.touch.release");
    }
  }

  private final class TouchHold {
    final int player, skill;
    final NativePathIdentity.Token actor;
    final BooleanSupplier current;
    final boolean channel;
    int locked = Engine.INVALID_ENTITY;
    NativePathIdentity.Token lockedIdentity;
    boolean accepted;
    int delay;

    TouchHold(int player, int skill, BooleanSupplier current) {
      this.player = player;
      this.skill = skill;
      this.current = current;
      actor = identity(player);
      channel = skill == SkillId.ARCTIC_BLAST;
    }

    boolean active() {
      return touchHold == this && current.getAsBoolean() && socket == null
          && identity(player) == actor && mPosition.has(player) && mAngle.has(player)
          && (pointerUi == null || !pointerUi.blocksWorldInput())
          && (lifecycle == null || !lifecycle.isPlayerDead(player))
          && isSkillAllowedForInput(player, skill)
          && (locked < 0 || (lockedIdentity == identity(locked)
              && hoveredManager.touchCandidate(locked, false, false) && !isTargetDead(locked)));
    }

    void step() {
      if (!active()) {
        endTouchHold();
        return;
      }
      if (channel && accepted) {
        if (!actioneer.hasArcticBlastSequence(player)) {
          endTouchHold();
          return;
        }
        Vector2 aim = MobileAim.ground(iso, mPosition.get(player).position,
            mAngle.get(player).target, touchpad, new Vector2());
        Runnable update = () -> {
          if (active() && !actioneer.updateArcticBlastInput(player, true, Engine.INVALID_ENTITY, aim)) {
            endTouchHold();
          }
        };
        if (simulationTickCoordinator == null) update.run();
        else if (simulationTickCoordinator.commands().submit(
            com.riiablo.engine.SimulationCommandEnvelope.builder("client-input", "skill.touch.channel", update)
                .tick(simulationTickCoordinator.nextCommandTick())) == null) endTouchHold();
        return;
      }
      if (touchApproach != null || delay > 0 || !canStartCast(player)) {
        if (delay > 0) --delay;
        return;
      }
      // Three intervening ticks provide a floor even for instant or rejected animations.
      delay = 3;
      aimTouch(player, skill, this::active, this);
    }
  }

  /** Only show an area where the corresponding server callback uses a circular test. */
  static int previewRadius(Skills.Entry entry, int level) {
    if (SorceressSkills.isStaticField(entry)) return SorceressSkills.getStaticFieldRadius(entry, level);
    if (NecromancerSkills.isCorpseExplosion(entry)) {
      return NecromancerSkills.getCorpseExplosionRadii(entry, level)[1];
    }
    switch (entry.srvdofunc) {
      case 6: // Inner Sight / Slow Missiles
        int range = SkillFormula.evaluate(entry.aurarangecalc, entry, level);
        return Math.min(128, range > 0 ? range : 13 + Math.max(0, level - 1));
      case 30: case 61: // Area curses. Attract (59) is single-target.
        return Math.max(0, Math.min(128, SkillFormula.evaluate(entry.aurarangecalc, entry, level)));
      case 51: // Mind Blast
        return Math.max(0, SkillFormula.evaluate(entry.aurarangecalc, entry, level));
      default: return 0;
    }
  }

  public TouchAim beginTouchAim(int player, int skill, BooleanSupplier current) {
    if (pollMouse || !current.getAsBoolean() || player < 0 || skill < 0 || !mPosition.has(player)
        || !mAngle.has(player) || skillEntry(skill) == null || !isSkillAllowedForInput(player, skill)
        || (pointerUi != null && pointerUi.blocksWorldInput())
        || (lifecycle != null && lifecycle.isPlayerDead(player))) return null;
    cancelTouchInput();
    return new TouchAim(player, skill, current);
  }

  /** A preview cannot submit commands. Only release can consume this intent, once. */
  public final class TouchAim {
    public final MobileAim.Drag drag = new MobileAim.Drag();
    private final int player, skill;
    private final BooleanSupplier current;
    private final NativePathIdentity.Token actor;
    private final long revision = touchRevision;
    private final boolean melee, corpse, telekinesis, unit, centered;
    private final int radius;
    private final Vector2 destination = new Vector2();
    private NativePathIdentity.Token targetIdentity;
    private int target = Engine.INVALID_ENTITY;
    private boolean finished, ready;

    private TouchAim(int player, int skill, BooleanSupplier current) {
      this.player = player;
      this.skill = skill;
      this.current = current;
      actor = identity(player);
      Skills.Entry entry = skillEntry(skill);
      corpse = NativeSkillResolver.requiresCorpse(entry);
      melee = isMeleeNormalAttack(skill);
      telekinesis = skill == SkillId.TELEKINESIS;
      unit = melee || corpse || telekinesis || NativeSkillResolver.isTargetableOnly(entry);
      centered = entry.srvdofunc == 6 || SorceressSkills.isStaticField(entry);
      Player source = world.getMapper(Player.class).get(player);
      UnitStates states = world.getMapper(UnitStates.class).get(player);
      int bonus = states == null || states.stateList == null ? 0 : states.stateList.getTotalSkillModifier();
      int level = source == null || source.data == null ? 1 : Math.max(1, source.data.getSkill(skill) + bonus);
      radius = previewRadius(entry, level);
    }

    public boolean centered() { return centered; }

    public boolean active() {
      return !finished && validActor();
    }

    private boolean validActor() {
      return revision == touchRevision && current.getAsBoolean() && actor == identity(player)
          && mPosition.has(player) && mAngle.has(player)
          && (pointerUi == null || !pointerUi.blocksWorldInput())
          && (lifecycle == null || !lifecycle.isPlayerDead(player))
          && isSkillAllowedForInput(player, skill) && melee == isMeleeNormalAttack(skill);
    }

    private boolean eligible(int id) {
      return hoveredManager.touchCandidate(id, corpse, telekinesis)
          && (corpse || allowsNonLivingSkillTarget(skill, id) || !isTargetDead(id))
          && (!melee || actioneer.isInMeleeRange(player, id, MELEE_APPROACH_RANGE_BONUS));
    }

    public boolean ready() { return ready && !finished; }
    public int target() { return target; }
    public boolean requiresUnit() { return unit; }
    public boolean sameTarget() { return target < 0 || targetIdentity == identity(target); }
    public void cancel() { finished = true; }

    public boolean preview(float w, float h, float dx, float dy) {
      if (finished) return false;
      ready = false;
      target = Engine.INVALID_ENTITY;
      if (!active()) return false;
      Vector2 origin = mPosition.get(player).position;
      drag.area.setZero();
      if (!drag.project(iso, origin, w, h, dx, dy)) return false;
      if (unit) {
        target = hoveredManager.dragTarget(player, origin, drag.world, this::eligible);
        if (target < 0) return true;
        targetIdentity = identity(target);
        destination.set(mPosition.get(target).position);
        drag.hud(iso, destination, drag.point);
      } else {
        destination.set(drag.world);
      }
      if (centered) {
        destination.set(origin);
        drag.point.set(drag.source);
      }
      if (radius > 0) drag.area(radius);
      ready = canStartCast(player);
      return true;
    }

    private boolean validRelease() {
      return validActor() && (target < 0 || (targetIdentity == identity(target) && eligible(target)));
    }

    public boolean release() {
      if (finished) return false;
      finished = true;
      if (!ready || !validRelease() || !canStartCast(player)) return false;
      requestCast(player, skill, target, destination, this::validRelease, null);
      return true;
    }
  }

  /** A tap captures one complete intent. A missing unit must never become a ground cast. */
  public void castFromTouch(int player, int skillId, BooleanSupplier sessionCurrent) {
    if (!sessionCurrent.getAsBoolean() || skillId < 0 || !inputReady(player)
        || !mAngle.has(player) || !isSkillAllowedForInput(player, skillId)) return;
    Skills.Entry skill = skillEntry(skillId);
    if (skill == null) return;
    cancelTouchInput();
    long revision = touchRevision;
    aimTouch(player, skillId, () -> revision == touchRevision && sessionCurrent.getAsBoolean(), null);
  }

  private void aimTouch(int player, int skillId, BooleanSupplier sessionCurrent, TouchHold hold) {
    Skills.Entry skill = skillEntry(skillId);
    Vector2 origin = mPosition.get(player).position;
    Vector2 point = MobileAim.ground(iso, origin, mAngle.get(player).target, touchpad, new Vector2());
    boolean corpse = NativeSkillResolver.requiresCorpse(skill);
    boolean melee = isMeleeNormalAttack(skillId);
    boolean telekinesis = skillId == SkillId.TELEKINESIS;
    boolean needsTarget = corpse || melee || telekinesis || NativeSkillResolver.isTargetableOnly(skill)
        || (hold != null && !hold.channel);
    if (!needsTarget) {
      touchTarget = Engine.INVALID_ENTITY;
      requestCast(player, skillId, Engine.INVALID_ENTITY, point, sessionCurrent, hold);
      return;
    }
    long now = TimeUtils.nanoTime();
    int previous = skillId == touchSkill && now - lastTouch < 100_000_000L
        && touchIdentity == identity(touchTarget) ? touchTarget : Engine.INVALID_ENTITY;
    if (hold != null) previous = hold.locked;
    java.util.function.IntPredicate candidate = id ->
        hoveredManager.touchCandidate(id, corpse, telekinesis)
        && (corpse || allowsNonLivingSkillTarget(skillId, id) || !isTargetDead(id));
    java.util.function.IntPredicate eligible = id -> candidate.test(id)
        && (!melee || actioneer.isInMeleeRange(player, id, MELEE_APPROACH_RANGE_BONUS));
    int immediate = hoveredManager.touchTarget(player, origin, point, previous, eligible);
    boolean approach = immediate < 0 && melee && !pollMouse && socket == null
        && touchpad != null && touchpad.strength() == 0f;
    int target = approach
        ? hoveredManager.touchTarget(player, origin, point, previous, candidate) : immediate;
    touchTarget = target;
    touchIdentity = identity(target);
    touchSkill = skillId;
    lastTouch = now;
    if (hold != null) {
      if (target < 0 || (hold.locked >= 0 && target != hold.locked)) {
        endTouchHold();
        return;
      }
      hold.locked = target;
      hold.lockedIdentity = touchIdentity;
    }
    if (target < 0) return;
    if (approach) {
      touchApproach = new TouchApproach(player, target, skillId, sessionCurrent, hold);
      enqueueMovement(touchApproach::start, "movement.touch.approach");
      return;
    }
    requestCast(player, skillId, target, mPosition.get(target).position,
        () -> sessionCurrent.getAsBoolean() && eligible.test(target), hold);
  }

  public void cancelTouchApproach() {
    ++touchRevision;
    TouchApproach pending = touchApproach;
    touchApproach = null;
    if (pending != null && pending.started) pending.stop();
  }

  /** A single melee tap owns only its own follow order and at most one attack. */
  private final class TouchApproach {
    final int player, target, skill;
    final NativePathIdentity.Token actorIdentity, targetIdentity;
    final BooleanSupplier current;
    final long revision = touchRevision;
    final long movement = touchpad.movementRevision();
    int remaining = 2 * com.riiablo.engine.SimulationClock.TICKS_PER_SECOND;
    boolean started;
    boolean releasedFollow;

    final TouchHold hold;

    TouchApproach(int player, int target, int skill, BooleanSupplier current, TouchHold hold) {
      this.hold = hold;
      this.player = player;
      this.target = target;
      this.skill = skill;
      this.current = current;
      actorIdentity = identity(player);
      targetIdentity = identity(target);
    }

    boolean valid() {
      return revision == touchRevision && current.getAsBoolean() && socket == null
          && touchpad.strength() == 0f && movement == touchpad.movementRevision()
          && actorIdentity == identity(player) && targetIdentity == identity(target)
          && inputReady(player) && isSkillAllowedForInput(player, skill)
          && hoveredManager.touchCandidate(target, false, false) && !isTargetDead(target)
          && mPosition.get(player).position.dst2(mPosition.get(target).position) <= 12f * 12f;
    }

    boolean ownsFollow() {
      if (identity(player) != actorIdentity || !mPosition.has(player)) return false;
      Target follow = mTarget.get(player);
      return follow != null && follow.target == target;
    }

    void start() {
      if (touchApproach != this) return;
      if (!valid()) {
        touchApproach = null;
        if (hold != null && touchHold == hold) endTouchHold();
        return;
      }
      touchpad.yieldToApproach();
      closeTradePanelsForMovement();
      actioneer.moveTo(player, target);
      started = true;
    }

    void stop() {
      enqueueMovement(() -> {
        if (!ownsFollow()) return;
        actioneer.moveTo(player, Engine.INVALID_ENTITY);
        releasedFollow = true;
      }, "movement.touch.stop");
    }

    void step() {
      if (!started) return;
      if (!ownsFollow() || !valid() || --remaining <= 0) {
        if (hold != null && touchHold == hold) endTouchHold();
        else cancelTouchApproach();
        return;
      }
      if (!actioneer.isInMeleeRange(player, target, MELEE_APPROACH_RANGE_BONUS)) return;
      touchApproach = null;
      if (hold != null) hold.delay = 3;
      stop();
      requestCast(player, skill, target, mPosition.get(target).position, () ->
          releasedFollow && valid()
              && actioneer.isInMeleeRange(player, target, MELEE_APPROACH_RANGE_BONUS), hold);
    }
  }

  private void requestCast(int sourceId, int skillId, int targetId, Vector2 targetVec) {
    requestCast(sourceId, skillId, targetId, targetVec, () -> true, null);
  }

  private void requestCast(int sourceId, int skillId, int targetId, Vector2 targetVec,
      BooleanSupplier stillValid, TouchHold hold) {
    if (!Float.isFinite(targetVec.x) || !Float.isFinite(targetVec.y)) return;
    clearApproachSkill();
    // The HUD tint is an affordance, not an input gate.  Mouse clicks can hit
    // the world directly, so repeat the native InTown check here before
    // invoking Actioneer (local) or sending a packet (multiplayer).  Without
    // this guard a red Throw icon still starts the throw animation.
    if (!isSkillAllowedForInput(sourceId, skillId)) {
      stopTargeting(sourceId);
      return;
    }
    final Vector2 capturedTarget = new Vector2(targetVec);
    final NativePathIdentity.Token actor = identity(sourceId);
    final NativePathIdentity.Token target = identity(targetId);
    final int serverId = socket != null && targetId >= 0 && mNetworked.has(targetId)
        ? mNetworked.get(targetId).serverId : Engine.INVALID_ENTITY;
    Runnable cast = () -> {
      if (!stillValid.getAsBoolean() || actor != identity(sourceId) || !inputReady(sourceId)
          || !isSkillAllowedForInput(sourceId, skillId)) return;
      if (targetId >= 0) {
        if (target != identity(targetId) || !mPosition.has(targetId)) return;
        if (NativeSkillResolver.requiresCorpse(skillEntry(skillId))) {
          if (!hoveredManager.selectableCorpse(targetId)) return;
        } else if (!allowsNonLivingSkillTarget(skillId, targetId) && isTargetDead(targetId)) return;
      }
      if (socket == null) {
        if (hold == null) {
          actioneer.cast(sourceId, skillId, targetId, capturedTarget);
        } else {
          hold.accepted = actioneer.castAndReport(sourceId, skillId, targetId, capturedTarget);
          if (!hold.accepted && touchHold == hold) endTouchHold();
        }
        return;
      }
      if (targetId >= 0 && (serverId == Engine.INVALID_ENTITY || !mNetworked.has(targetId)
          || serverId != mNetworked.get(targetId).serverId)) return;
      long observedTick = networkReceiver == null ? 0L : networkReceiver.latestServerTick();
      long targetTick = observedTick == 0L ? 0L : observedTick + 2L;
      NetworkedActionSender.cast(socket, skillId, serverId, capturedTarget,
          NetworkedActionSender.nextCombatSequence(), observedTick, targetTick);
    };
    if (simulationTickCoordinator != null) {
      simulationTickCoordinator.commands().submit(
          com.riiablo.engine.SimulationCommandEnvelope.builder("client-input", "skill.cast", cast)
              .tick(simulationTickCoordinator.nextCommandTick()));
      return;
    }
    cast.run();
  }

  /**
   * Client-side side-effect guard shared by queued clicks and the legacy
   * press/release path.  It intentionally mirrors the native table rule but
   * does not replace ServerSkillSystem's authoritative validation.
   */
  private boolean isSkillAllowedForInput(int sourceId, int skillId) {
    if (!isPlayerInTown(sourceId)) return true;
    Skills.Entry skill = actionInput == null ? null : actionInput.skill(skillId);
    boolean allowed = com.riiablo.engine.server.skill.NativeSkillResolver
        .isAllowedInTown(skill, true);
    if (!allowed && Gdx.app != null) {
      Gdx.app.log(TAG, "[SKILL_CAST] phase=input_reject skill=" + skillId
          + " reason=town_in_town_flag player=" + sourceId);
    }
    return allowed;
  }

  private boolean isPlayerInTown(int playerId) {
    if (playerId < 0) return false;
    try {
      ComponentMapper<MapWrapper> mapper = world.getMapper(MapWrapper.class);
      if (mapper == null || !mapper.has(playerId)) return false;
      MapWrapper wrapper = mapper.get(playerId);
      return wrapper != null && wrapper.zone != null && wrapper.zone.isTown();
    } catch (RuntimeException ignored) {
      return false;
    }
  }

  /** Returns whether a new cast may be submitted this frame. */
  private boolean canStartCast(int entityId) {
    return actioneer.canInterrupt(entityId)
        && !actioneer.hasCasting(entityId)
        && !actioneer.hasSequence(entityId);
  }

  private int getHovered(int src) {
    return getHoveredAt(src, Gdx.input.getX(), Gdx.input.getY());
  }

  /** Delegates captured-coordinate hit testing to the hover/selection owner. */
  private int getHoveredAt(int src, float screenX, float screenY) {
    return hoveredManager.getHoveredAt(src, screenX, screenY);
  }

  private int getSkillTargetAt(int src, float screenX, float screenY, int skillId) {
    return hoveredManager.getHoveredAt(src, screenX, screenY,
        NativeSkillResolver.requiresCorpse(skillEntry(skillId)));
  }

  private boolean allowsNonLivingSkillTarget(int skillId, int targetId) {
    return skillId == SkillId.TELEKINESIS && targetId >= 0
        && world.getMapper(com.riiablo.engine.server.component.Item.class).has(targetId);
  }

  private boolean touchDown(int src) {
    return touchDown(src, Gdx.input.getX(), Gdx.input.getY());
  }

  private boolean touchDown(int src, float screenX, float screenY) {
    if (actioneer.hasCasting(src) || actioneer.hasSequence(src)) return false;
    if (actioneer.didLastAttackTargetDie(src)) return false;
    
    int target = getHoveredAt(src, screenX, screenY);
    if (target == Engine.INVALID_ENTITY) {
      traceNoInteractionTarget(src);
      return false;
    }

    int approachSkillId = Engine.INVALID_ENTITY;
    Interactable selectedInteractable = mInteractable.get(target);
    if (selectedInteractable != null) {
      Position srcPosition = mPosition.get(src);
      Position targetPosition = mPosition.get(target);
      float distance = srcPosition != null && targetPosition != null
          ? srcPosition.position.dst(targetPosition.position)
          : Float.NaN;
      traceInteraction(src, target, selectedInteractable, distance, "click", true);
    } else {
      if (isTargetDead(target)) return false;

      // A disabled offensive skill must not turn a town click into an
      // approach/attack command.  Keep interactables above unaffected so NPC
      // and waypoint clicks remain usable while an attack icon is red.
      final int selectedSkill = actionInput == null ? Engine.INVALID_ENTITY
          : actionInput.action(Input.Buttons.LEFT);
      if (!isSkillAllowedForInput(src, selectedSkill)) {
        stopTargeting(src);
        return true;
      }
      
      Vector2 targetPos = mPosition.get(target).position;
      float dst = mPosition.get(src).position.dst(targetPos);
      
      // Check if in melee range
      boolean inMeleeRange = actioneer.isInMeleeRange(
          src, target, MELEE_APPROACH_RANGE_BONUS);
      
      final int selectedSkillId = selectedSkill;
      approachSkillId = selectedSkillId;
      final boolean explicitThrowSkill = isThrowSkill(selectedSkillId);
      final boolean rangedNormalAttack = isRangedNormalAttack(selectedSkillId);

      // Check if the selected skill is an explicit throw and the equipped
      // weapon is throwable and has quantity. Normal Attack remains point-
      // blank melee even when a throwable weapon is equipped.
      boolean canThrow = false;
      Item weapon = actionInput == null ? null : actionInput.equippedThrowableWeapon();

      if (weapon != null && weapon.attrs != null) {
        com.riiablo.attributes.StatRef quantity = weapon.attrs.base().get(Stat.quantity);
        canThrow = canStartExplicitThrow(explicitThrowSkill, true,
            quantity != null ? quantity.asInt() : 0);
      }
      
      traceAttackRange(src, target, selectedSkillId, dst, inMeleeRange,
          explicitThrowSkill, canThrow, rangedNormalAttack);

      if (canStartTargetedAttack(inMeleeRange, canThrow, rangedNormalAttack)
          || selectedSkillId == SkillId.UNSUMMON) {
        requestCast(src, selectedSkillId, target, targetPos);
        return true;
      }
    }
    
    Target currentTarget = mTarget.get(src);
    Pathfind currentPath = mPathfind.get(src);
    if (approachSkillId != Engine.INVALID_ENTITY) {
      rememberApproachSkill(target, approachSkillId);
    }
    if (shouldIssueTargetMove(currentTarget, currentPath, target)) {
      if (approachSkillId != Engine.INVALID_ENTITY) {
        moveToTargetForSkill(src, target, approachSkillId);
      } else {
        moveToTarget(src, target);
      }
    }
    return true;
  }

  private Skills.Entry skillEntry(int skillId) {
    return actionInput == null ? null : actionInput.skill(skillId);
  }

  static boolean shouldMoveOnUntargetedRightClick(
      int targetId, boolean shiftDown, Skills.Entry skill) {
    return targetId == Engine.INVALID_ENTITY && !shiftDown
        && NativeSkillResolver.isTargetableOnly(skill);
  }

  static boolean shouldIssueTargetMove(Target currentTarget, Pathfind currentPath,
      int requestedTarget) {
    return currentTarget == null || currentTarget.target != requestedTarget
        || currentPath == null || currentPath.targetEntityId != requestedTarget;
  }

  private void traceInteraction(int src, int target, Interactable interactable,
      float distance, String phase, boolean force) {
    if (Gdx.app == null) return;
    long now = TimeUtils.millis();
    if (!force
        && lastInteractionTraceTarget == target
        && now - lastInteractionTraceMillis < 1000L) {
      return;
    }

    lastInteractionTraceTarget = target;
    lastInteractionTraceMillis = now;
    Gdx.app.log(TAG, "Interaction target: phase=" + phase
        + " player=" + src + " entity=" + target
        + " distance=" + distance + " range=" + interactable.range
        + " effectiveRange=" + InteractionRange.effective(interactable, mSize.get(src))
        + " hovered=" + hoveredSubscriber.getEntities().size());
  }

  private void traceBlockedClick(String reason) {
    if (!Gdx.input.isButtonPressed(Input.Buttons.LEFT)) return;
    traceInput("blocked reason=" + reason);
  }

  private void traceNoInteractionTarget(int src) {
    traceInput("miss player=" + src
        + " cursor=(" + Gdx.input.getX() + "," + Gdx.input.getY() + ")"
        + " hovered=" + hoveredSubscriber.getEntities().size());
  }

  private void traceInput(String message) {
    if (Gdx.app == null) return;
    long now = TimeUtils.millis();
    if (now - lastInteractionTraceMillis < 1000L) return;
    lastInteractionTraceTarget = Engine.INVALID_ENTITY;
    lastInteractionTraceMillis = now;
    Gdx.app.log(TAG, "Interaction input: " + message);
  }

  /**
   * Returns whether a selected skill explicitly uses the throw/left-hand throw
   * pipeline. Weapon type alone is intentionally not enough: D2 lets a
   * javelin, throwing knife, or throwing axe perform a normal melee Attack.
   */
  private boolean isThrowSkill(int skillId) {
    if (skillId < 0) return false;
    if (skillId == SkillCodes.throw_ || skillId == SkillCodes.left_hand_throw) {
      return true;
    }
    Skills.Entry skill = actionInput == null ? null : actionInput.skill(skillId);
    return skill != null && (skill.srvdofunc == 3 || skill.srvdofunc == 5
        || skill.cltdofunc == 3 || skill.cltdofunc == 5);
  }

  /**
   * Explicit Throw is a ranged action. {@code Weapons.RangeAdder} describes
   * melee reach and must not be used as a maximum projectile targeting range.
   * World bounds, line collision and the missile lifetime remain authoritative
   * in D2GS/ServerSkillSystem.
   */
  static boolean canStartExplicitThrow(
      boolean explicitThrowSkill, boolean hasThrowableWeapon, int quantity) {
    return explicitThrowSkill && hasThrowableWeapon && quantity > 0;
  }

  static boolean canStartTargetedAttack(
      boolean inMeleeRange, boolean canThrow, boolean rangedNormalAttack) {
    return inMeleeRange || canThrow || rangedNormalAttack;
  }

  private boolean isRangedNormalAttack(int skillId) {
    return skillId == SkillCodes.attack
        && actionInput != null && actionInput.equippedRangedWeapon() != null;
  }

  private boolean isMeleeNormalAttack(int skillId) {
    // Approach a unit target before requesting a point-blank weapon skill.
    return (skillId == SkillCodes.attack && !isRangedNormalAttack(skillId))
        || skillId == SkillId.POISON_DAGGER
        || skillId == SkillId.BASH
        || skillId == SkillId.STUN
        || skillId == SkillId.CONCENTRATE
        || skillId == SkillId.BERSERK
        || skillId == SkillId.DOUBLE_SWING
        || skillId == SkillId.FRENZY
        || isAmazonMeleeSkill(skillId)
        || isPaladinMeleeSkill(skillId);
  }

  static boolean isAmazonMeleeSkill(int skillId) {
    return skillId == SkillId.JAB
        || skillId == SkillId.POWER_STRIKE
        || skillId == SkillId.IMPALE
        || skillId == SkillId.CHARGED_STRIKE
        || skillId == SkillId.FEND
        || skillId == SkillId.LIGHTNING_STRIKE;
  }

  /** Paladin skills whose server callback is a point-blank weapon hit. */
  static boolean isPaladinMeleeSkill(int skillId) {
    return skillId == SkillId.SACRIFICE
        || skillId == SkillId.SMITE
        || skillId == SkillId.ZEAL
        || skillId == SkillId.CHARGE
        || skillId == SkillId.VENGEANCE
        || skillId == SkillId.CONVERSION;
  }

  private void traceAttackRange(int src, int targetId, int skillId, float distance,
      boolean inMeleeRange, boolean explicitThrowSkill, boolean canThrow,
      boolean rangedNormalAttack) {
    long now = TimeUtils.millis();
    boolean stateChanged = !attackRangeTraceInitialized
        || lastAttackRangeTarget != targetId
        || lastAttackRangeSkill != skillId
        || lastAttackRangeInMelee != inMeleeRange
        || lastAttackRangeCanThrow != canThrow
        || lastAttackRangeRangedNormal != rangedNormalAttack;
    if (!stateChanged && now - lastAttackRangeTraceMillis < 1000L) return;

    Item throwable = actionInput == null ? null : actionInput.equippedThrowableWeapon();
    int quantity = -1;
    if (throwable != null && throwable.attrs != null) {
      com.riiablo.attributes.StatRef quantityRef = throwable.attrs.base().get(Stat.quantity);
      quantity = quantityRef != null ? quantityRef.asInt() : -1;
    }
    Gdx.app.log(TAG, "[ATTACK_RANGE] player=" + src + " target=" + targetId
        + " skill=" + skillId + " distance=" + distance
        + " mode=" + (explicitThrowSkill ? "throw"
            : rangedNormalAttack ? "bow_normal" : "melee")
        + " inMelee=" + inMeleeRange + " canThrow=" + canThrow
        + " throwable=" + (throwable != null ? throwable.code : "none")
        + " quantity=" + quantity);
    lastAttackRangeTarget = targetId;
    lastAttackRangeSkill = skillId;
    lastAttackRangeInMelee = inMeleeRange;
    lastAttackRangeCanThrow = canThrow;
    lastAttackRangeRangedNormal = rangedNormalAttack;
    attackRangeTraceInitialized = true;
    lastAttackRangeTraceMillis = now;
  }

  /**
   * D2MOD: Check if target entity is dead
   * @param targetId The target entity ID
   * @return true if target is dead or doesn't exist
   */
  private boolean isTargetDead(int targetId) {
    if (targetId == Engine.INVALID_ENTITY) {
      return true;
    }
    if (!mAttributesWrapper.has(targetId)) {
      return true; // Entity doesn't exist or has no attributes
    }
    Attributes attrs = mAttributesWrapper.get(targetId).attrs;
    if (attrs == null) return true;
    com.riiablo.attributes.StatRef hitpoints = attrs.get(Stat.hitpoints);
    if (hitpoints == null) {
      return false; // No hitpoints stat, assume alive
    }
    return hitpoints.asFixed() <= 0f;
  }
}



