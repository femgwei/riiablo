package com.riiablo.engine.server;

import com.artemis.ComponentMapper;
import com.artemis.annotations.All;
import com.artemis.annotations.Wire;
import com.artemis.systems.IteratingSystem;
import com.badlogic.gdx.ai.utils.Collision;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Vector2;
import com.riiablo.attributes.Attributes;
import com.riiablo.attributes.Stat;
import com.riiablo.attributes.StatRef;
import com.riiablo.engine.Engine;
import com.riiablo.engine.server.component.AttributesWrapper;
import com.riiablo.engine.server.component.Angle;
import com.riiablo.engine.server.component.Casting;
import com.riiablo.engine.server.component.CofReference;
import com.riiablo.engine.server.component.Pathfind;
import com.riiablo.engine.server.component.Position;
import com.riiablo.engine.server.component.Sequence;
import com.riiablo.engine.server.component.Size;
import com.riiablo.engine.server.component.UnitStates;
import com.riiablo.engine.server.component.Velocity;
import com.riiablo.engine.server.component.WhirlwindRuntime;
import com.riiablo.engine.server.component.Box2DBody;
import com.riiablo.engine.server.state.StateId;
import com.riiablo.logger.LogManager;
import com.riiablo.logger.Logger;
import com.riiablo.map.Map;

/** Advances native Whirlwind's straight skill path and weapon-speed attack timer. */
@All({WhirlwindRuntime.class, Position.class, Velocity.class, AttributesWrapper.class})
public class WhirlwindSystem extends IteratingSystem {
  private static final Logger log = LogManager.getLogger(WhirlwindSystem.class);
  static final float GAME_FRAMES_PER_SECOND = 25f;
  /** Reference client advances the Whirlwind overlay through one turn every 0.5s. */
  static final float ROTATION_PERIOD_SECONDS = 0.5f;
  static final float ARRIVAL_EPSILON = 0.1f;
  static final int MAX_STALLED_FRAMES = 2;

  protected ComponentMapper<WhirlwindRuntime> mWhirlwindRuntime;
  protected ComponentMapper<Angle> mAngle;
  protected ComponentMapper<Position> mPosition;
  protected ComponentMapper<Velocity> mVelocity;
  protected ComponentMapper<AttributesWrapper> mAttributesWrapper;
  protected ComponentMapper<Pathfind> mPathfind;
  protected ComponentMapper<Casting> mCasting;
  protected ComponentMapper<CofReference> mCofReference;
  protected ComponentMapper<Sequence> mSequence;
  protected ComponentMapper<UnitStates> mUnitStates;
  protected ComponentMapper<Size> mSize;
  protected ComponentMapper<com.riiablo.engine.server.component.AnimData> mAnimData;
  protected ComponentMapper<Box2DBody> mBox2DBody;

  protected Actioneer actioneer;


  @Wire(name = "map", failOnNull = false)
  protected Map map;

  private final Vector2 stepEnd = new Vector2();
  private final Collision<Vector2> collision = new Collision<>(new Vector2(), new Vector2());

  /** Resolves D2Common's straight Whirlwind path to its last clear point. */
  static boolean resolveDestination(
      Map map, Vector2 start, Vector2 requested, int unitSize, Vector2 result) {
    if (start == null || requested == null || result == null
        || start.epsilonEquals(requested, ARRIVAL_EPSILON)) return false;
    result.set(requested);
    if (map == null || map.getZone(start) == null) return true;
    WhirlwindCollision.cast(map, start, requested,
        Math.max(Size.INSIGNIFICANT, unitSize), true, result);
    return !start.epsilonEquals(result, ARRIVAL_EPSILON);
  }

  @Override
  protected void process(int entityId) {
    WhirlwindRuntime runtime = mWhirlwindRuntime.get(entityId);
    Position position = mPosition.get(entityId);
    Velocity velocity = mVelocity.get(entityId);
    if (!isAlive(entityId)) {
      finish(entityId, "dead");
      return;
    }
    Casting casting = mCasting.get(entityId);
    if (casting == null || casting.skillId != runtime.skillId) {
      finish(entityId, "casting_removed");
      return;
    }
    if (!hasWhirlwindState(entityId)) {
      finish(entityId, "state_removed");
      return;
    }

    float distance = position.position.dst(runtime.destination);
    if (distance <= ARRIVAL_EPSILON) {
      position.invalidateNativePrecision();
      position.position.set(runtime.destination);
      finish(entityId, "destination_reached");
      return;
    }

    advanceSpin(entityId, runtime);

    // SrvSt38 enters SQ immediately, but the native movement cursor does not
    // advance until the third game frame.  Consume that lead-in explicitly;
    // otherwise the first authoritative tick moves the unit three frames too
    // early and the first attack window is displaced relative to D2Game.
    float worldDelta = Math.max(0f, world.getDelta());
    float frameDelta = worldDelta * GAME_FRAMES_PER_SECOND;
    float activeDelta = worldDelta;
    if (runtime.startupDelayFrames > 0f) {
      float consumed = Math.min(frameDelta, runtime.startupDelayFrames);
      runtime.startupDelayFrames -= consumed;
      runtime.elapsedFrames += consumed;
      float activeFrames = frameDelta - consumed;
      if (activeFrames <= 0.0001f) {
        velocity.velocity.setZero();
        resolveAttackWindows(entityId, runtime);
        return;
      }
      // Preserve the amount of movement when a caller advances several game
      // frames in one simulation step (the normal loop is one frame/tick).
      activeDelta = activeFrames / GAME_FRAMES_PER_SECOND;
    }

    if (runtime.positionInitialized) {
      if (position.position.epsilonEquals(runtime.lastPosition, 0.001f)) {
        runtime.stalledFrames++;
      } else {
        runtime.stalledFrames = 0;
      }
    }
    runtime.lastPosition.set(position.position);
    runtime.positionInitialized = true;
    if (runtime.elapsedFrames > 0f && runtime.stalledFrames >= MAX_STALLED_FRAMES) {
      finish(entityId, "movement_blocked");
      return;
    }

    float baseSpeed = velocity.speed(false);
    if (baseSpeed <= 0f) {
      finish(entityId, "zero_velocity");
      return;
    }
    // SrvSt38 installs WalkSpeed, never the preceding ordinary run mode.
    velocity.movementRunning = false;
    velocity.velocity.set(runtime.destination).sub(position.position).nor().setLength(baseSpeed);
    float multiplier = velocity.movementMultiplier();
    // VelocityAdder integrates over the complete simulation delta.  Scale the
    // velocity for a partially consumed startup frame, while keeping the
    // waypoint cap based on that complete delta so a short active portion
    // cannot overshoot the destination.
    float activeRatio = worldDelta > 0f ? activeDelta / worldDelta : 0f;
    // Unit tests and offline tools sometimes advance a whole coarse step at
    // once (for example delta=1s).  Those steps are already treated as an
    // authoritative movement quantum by the integrator; retain that legacy
    // behaviour while the normal 25 Hz loop uses the exact partial ratio.
    if (worldDelta > 1f / GAME_FRAMES_PER_SECOND + 0.0001f) activeRatio = 1f;
    float cappedSpeed = Pathfinder.limitWaypointSpeed(
        baseSpeed, worldDelta * multiplier, distance);
    velocity.velocity.setLength(cappedSpeed * activeRatio);
    if (blocked(entityId, position.position, velocity.velocity, worldDelta,
        multiplier)) {
      finish(entityId, "collision");
      return;
    }

    runtime.elapsedFrames += activeDelta * GAME_FRAMES_PER_SECOND;
    resolveAttackWindows(entityId, runtime);
  }


  private void resolveAttackWindows(int entityId, WhirlwindRuntime runtime) {
    if (runtime.elapsedFrames + 0.0001f < runtime.nextAttackFrame) return;
    if (!runtime.attackTimerInitialized) {
      runtime.attackTimerInitialized = true;
      runtime.nextAttackFrame = runtime.elapsedFrames + 4f;
      actioneer.resolveWhirlwindPulse(entityId, runtime, true);
    } else if (runtime.elapsedFrames + 0.0001f >= runtime.nextAttackFrame) {
      float interval = actioneer.whirlwindAttackInterval(entityId);
      float next = runtime.nextAttackFrame + interval;
      runtime.nextAttackFrame = next < runtime.elapsedFrames
          ? runtime.elapsedFrames + interval : next;
      actioneer.resolveWhirlwindPulse(entityId, runtime);
    }
  }

  /**
   * Keeps the SQ presentation turning while the unit travels.  The native
   * client does not leave the facing pointed at the destination; it advances
   * the whirlwind overlay continuously and the unit direction follows it.
   * Updating both sides of Angle prevents AngularVelocity from easing the
   * sprite back toward the original travel direction on the same frame.
   */
  private void advanceSpin(int entityId, WhirlwindRuntime runtime) {
    if (!mAngle.has(entityId)) return;
    float delta = Math.max(0f, world.getDelta());
    if (!runtime.spinInitialized) {
      runtime.spinRadians = mAngle.get(entityId).angle.angleRad();
      runtime.spinInitialized = true;
    }
    runtime.spinRadians += delta * MathUtils.PI2 / ROTATION_PERIOD_SECONDS;
    Angle angle = mAngle.get(entityId);
    angle.angle.setAngleRad(runtime.spinRadians);
    angle.target.set(angle.angle);
  }

  private boolean blocked(
      int entityId, Vector2 start, Vector2 velocity, float delta, float stateMultiplier) {
    if (map == null || map.getZone(start) == null || velocity.isZero(0.0001f)) return false;
    stepEnd.set(start).mulAdd(velocity, delta * Math.max(0f, stateMultiplier));
    int size = mSize.has(entityId) ? mSize.get(entityId).size : Size.INSIGNIFICANT;
    return WhirlwindCollision.cast(map, start, stepEnd, size, false, collision.point,entityId,
        world.getSystem(DynamicUnitCollisionSystem.class));
  }

  private boolean isAlive(int entityId) {
    Attributes attrs = mAttributesWrapper.get(entityId).attrs;
    StatRef hp = attrs != null ? attrs.get(Stat.hitpoints, StatRef.obtain()) : null;
    return hp != null && hp.asFixed() > 0f;
  }

  private boolean hasWhirlwindState(int entityId) {
    if (!mUnitStates.has(entityId)) return false;
    UnitStates states = mUnitStates.get(entityId);
    return states != null && states.stateList != null
        && states.stateList.hasState(StateId.WHIRLWIND);
  }

  void finish(int entityId, String reason) {
    WhirlwindRuntime runtime = mWhirlwindRuntime.get(entityId);
    float destinationX = runtime != null ? runtime.destination.x : 0f;
    float destinationY = runtime != null ? runtime.destination.y : 0f;
    int strikes = runtime != null ? runtime.strikeIndex : 0;
    Casting casting = mCasting.get(entityId);
    boolean ownsCasting = runtime == null || casting == null || casting.skillId == runtime.skillId;
    if (ownsCasting && mVelocity.has(entityId)) {
      Velocity velocity = mVelocity.get(entityId);
      velocity.velocity.setZero();
      velocity.movementRunning = false;
      velocity.clearModeSpeedBonus();
    }
    if (ownsCasting && mPathfind.has(entityId)) mPathfind.remove(entityId);
    if (mUnitStates.has(entityId)) {
      UnitStates states = mUnitStates.get(entityId);
      if (states != null && states.stateList != null) {
        states.stateList.removeState(StateId.WHIRLWIND);
      }
    }
    // An interruption may already have installed a different skill/sequence.
    if (ownsCasting && mCasting.has(entityId)) mCasting.remove(entityId);
    if (ownsCasting && mSequence.has(entityId)) mSequence.remove(entityId);
    // SrvSt38's SQ sequence returns the player to neutral after its final
    // movement frame.  Keep the authoritative presentation mode in sync so
    // headless traces and connected clients do not fall back to the A1
    // transition COF after the runtime is retired.
    if (ownsCasting && mCofReference.has(entityId) && isAlive(entityId)) {
      CofManager cofs = world.getSystem(CofManager.class);
      if (cofs != null) cofs.setMode(entityId, Engine.Player.MODE_NU);
      else mCofReference.get(entityId).mode = Engine.Player.MODE_NU;
      mCofReference.get(entityId).sequenceFrame = -1;
    }
    if (mWhirlwindRuntime.has(entityId)) mWhirlwindRuntime.remove(entityId);
    Box2DBody physics = mBox2DBody.get(entityId);
    if (physics != null && physics.body != null) {
      Box2DSynchronizerPre.applySkillMoveCollision(physics, false);
    }
    // Native removal refreshes passive skills and animation velocity immediately.
    // Do not tick the entire StateUpdater again or disturb a death animation.
    if (isAlive(entityId)) {
      StateUpdater updater = world.getSystem(StateUpdater.class);
      if (updater != null) updater.refreshAfterSkillMove(entityId);
      if (ownsCasting && mAnimData.has(entityId)) mAnimData.get(entityId).override = -1;
    }
    log.info("[WHIRLWIND] phase=finish entity={} reason={} destination=({}, {}) strikes={}",
        entityId, reason, destinationX, destinationY, strikes);
  }
}
