package com.riiablo.engine.server;

import com.riiablo.engine.server.missile.NativeFirestormMotion;
import com.artemis.Aspect;
import com.artemis.ComponentMapper;
import com.artemis.annotations.All;
import com.artemis.systems.IteratingSystem;
import com.artemis.utils.IntBag;
import com.badlogic.gdx.ai.utils.Collision;
import com.badlogic.gdx.ai.utils.Ray;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.utils.Array;

import com.riiablo.attributes.Attributes;
import com.riiablo.attributes.Stat;
import com.riiablo.attributes.StatRef;
import com.riiablo.engine.Engine;
import com.riiablo.engine.EntityFactory;
import com.riiablo.Riiablo;
import com.riiablo.Files;
import com.riiablo.codec.excel.Missiles;
import com.riiablo.codec.excel.Skills;
import com.riiablo.engine.server.component.Class;
import com.riiablo.engine.server.component.Missile;
import com.riiablo.engine.server.component.Monster;
import com.riiablo.engine.server.component.Mercenary;
import com.riiablo.engine.server.component.NativeTargeting;
import com.riiablo.engine.server.component.NativeAiTargetOverride;
import com.riiablo.engine.server.component.NativeUnitFlags;
import com.riiablo.engine.server.component.MapWrapper;
import com.riiablo.engine.server.component.Player;
import com.riiablo.engine.server.component.Position;
import com.riiablo.engine.server.component.SummonedPet;
import com.riiablo.engine.server.component.Velocity;
import com.riiablo.engine.server.component.Running;
import com.riiablo.engine.server.component.AttributesWrapper;
import com.riiablo.engine.server.component.Angle;
import com.riiablo.engine.server.component.AnimData;
import com.riiablo.engine.server.component.Casting;
import com.riiablo.engine.server.component.Sequence;
import com.riiablo.engine.server.component.UnitStates;
import com.riiablo.engine.server.combat.CombatSystem;
import com.riiablo.engine.server.combat.NativeCombatRolls;
import com.riiablo.engine.server.combat.NativeMissilePhysicalDamage;
import com.riiablo.engine.server.combat.NativeMissileElementalDamage;
import com.riiablo.engine.server.combat.StatusEffectApplier;
import com.riiablo.engine.server.party.PartyManager;
import com.riiablo.engine.server.party.CombatOwnership;
import com.riiablo.engine.server.missile.MissileDamageResolver;
import com.riiablo.engine.server.missile.NativePoisonMissileMotion;
import com.riiablo.engine.server.missile.NativeFrozenOrbMotion;
import com.riiablo.engine.server.missile.NativeBlessedHammerPath;
import com.riiablo.engine.server.missile.NativeMoltenBoulder;
import com.riiablo.engine.server.skill.SkillFormula;
import com.riiablo.engine.server.skill.BarbarianSkills;
import com.riiablo.engine.server.skill.DruidSkills;
import com.riiablo.engine.server.skill.NecromancerSkills;
import com.riiablo.engine.server.skill.PaladinSkills;
import com.riiablo.engine.server.monster.MonsterRank;
import com.riiablo.engine.server.monster.MonsterType;
import com.riiablo.engine.server.state.StateList;
import com.riiablo.engine.server.state.StateId;
import com.riiablo.engine.server.state.UnitState;
import com.riiablo.engine.server.event.DamageEvent;
import com.riiablo.engine.server.combat.DamageSettlement;
import com.riiablo.engine.server.event.MissileImpactEvent;
import com.riiablo.logger.LogManager;
import com.riiablo.logger.Logger;
import net.mostlyoriginal.api.event.common.EventSystem;
import com.riiablo.map.Map;
import com.riiablo.map.DT1;

/**
 * 导弹碰撞和伤害系统
 * 
 * <p>处理所有导弹的：
 * <ul>
 *   <li>范围检查（使用 distanceTraveled，与 d2mod 一致）</li>
 *   <li>碰撞检测（与玩家和怪物）</li>
 *   <li>伤害应用（使用怪物的 A1MinD/A1MaxD，与 d2mod 一致）</li>
 * </ul>
 */
@All({Missile.class, Position.class, Velocity.class})
@com.artemis.annotations.Wire(failOnNull = false)
public class MissileCollisionSystem extends IteratingSystem {
  @Override
  protected void initialize() {
    if (serverContext != null) {
      NativeRng seed = NativeRng.forUnit(serverContext.gameSeed(), 1);
      compatibilityCombatRng = NativeRng.fromSnapshot(new NativeRng.Snapshot(
          "missile.compat-combat", 0, seed.state(), 0));
      combatSystemResolver = new CombatSystem(compatibilityCombatRng);
    }
  }

  private NativeRng compatibilityCombatRng;

  /** Existing skill/special combat sequence; null only for legacy global fixtures. */
  public NativeRng checkpointCombatRng() { return compatibilityCombatRng; }

  private CombatSystem combatSystemResolver = new CombatSystem();
  @com.artemis.annotations.Wire(name = "serverContext", failOnNull = false)
  protected ServerGameplayContext serverContext;

  private Files files() {
    return serverContext != null ? serverContext.files() : Riiablo.files;
  }

  private static int rollStun(Missile missile) {
    NativeUnitRandom rng = NativeUnitRandom.missile(missile, 0, 0);
    int roll = rng.nextInt(100);
    missile.rngState = rng.state();
    return roll;
  }
  private static final Logger log = LogManager.getLogger(MissileCollisionSystem.class);
  /** D2DynamicPathStrc::MAXPATHLEN - 1, as used by PATHTYPE_BLESSEDHAMMER. */
  public static final int BLESSED_HAMMER_PATH_POINTS = NativeBlessedHammerPath.POINTS;
  private static final int[] FROZEN_ORB_X = {
      30, 29, 29, 28, 27, 26, 24, 23, 21, 19, 16, 14, 11, 8, 5, 2,
      0, -2, -5, -8, -11, -14, -16, -19, -21, -23, -24, -26, -27, -28, -29, -29,
      -30, -29, -29, -28, -27, -26, -24, -23, -21, -19, -16, -14, -11, -8, -5, -2,
      0, 2, 5, 8, 11, 14, 16, 19, 21, 23, 24, 26, 27, 28, 29, 29};
  private static final int[] FROZEN_ORB_Y = {
      0, 2, 5, 8, 11, 14, 16, 19, 21, 23, 24, 26, 27, 28, 29, 29,
      30, 29, 29, 28, 27, 26, 24, 23, 21, 19, 16, 14, 11, 8, 5, 2,
      0, -2, -5, -8, -11, -14, -16, -19, -21, -23, -24, -26, -27, -28, -29, -29,
      -30, -29, -29, -28, -27, -26, -24, -23, -21, -19, -16, -14, -11, -8, -5, -2};
  /** D2MOO MISSMODE_CreatePoisonCloudHitSubmissiles ring coordinates. */
  private static final int[] POISON_CLOUD_X = {
      0, 1, 2, 2, 2, 2, 2, 1, 0, -1, -2, -2, -2, -2, -2, -1};
  private static final int[] POISON_CLOUD_Y = {
      2, 2, 2, 1, 0, -1, -2, -2, -2, -2, -2, -1, 0, 1, 2, 2};
  
  protected ComponentMapper<Missile> mMissile;
  protected ComponentMapper<Position> mPosition;
  protected ComponentMapper<com.riiablo.engine.server.component.Size> mSize;
  protected ComponentMapper<Velocity> mVelocity;
  protected ComponentMapper<Running> mRunning;
  protected ComponentMapper<Angle> mAngle;
  protected ComponentMapper<Class> mClass;
  protected ComponentMapper<com.riiablo.engine.server.component.CofReference> mCofReference;
  protected ComponentMapper<Player> mPlayer;
  protected ComponentMapper<Monster> mMonster;
  protected ComponentMapper<Mercenary> mMercenary;
  protected ComponentMapper<SummonedPet> mSummonedPet;
  protected ComponentMapper<AttributesWrapper> mAttributesWrapper;
  protected ComponentMapper<UnitStates> mUnitStates;
  protected ComponentMapper<NativeUnitFlags> mNativeUnitFlags;
  protected ComponentMapper<NativeAiTargetOverride> mNativeAiTargetOverride;
  protected ComponentMapper<MapWrapper> mMapWrapper;
  protected ComponentMapper<AnimData> mAnimData;
  protected ComponentMapper<Casting> mCasting;
  protected ComponentMapper<Sequence> mSequence;

  @com.artemis.annotations.Wire(failOnNull = false)
  protected Actioneer actioneer;

  @com.artemis.annotations.Wire(name = "partyManager", failOnNull = false)
  protected PartyManager partyManager;
  @com.artemis.annotations.Wire(name = "factory", failOnNull = false)
  protected EntityFactory factory;
  
  protected EventSystem events;
  
  private final Vector2 tmpVec = new Vector2();
  private final Vector2 lastPos = new Vector2();
  private final Vector2 blessedHammerPoint = new Vector2();
  private final Vector2 blessedHammerStep = new Vector2();
  private final Vector2 blessedHammerNext = new Vector2();
  private final Ray<Vector2> wallRay = new Ray<>(new Vector2(), new Vector2());
  private final Collision<Vector2> wallCollision =
      new Collision<>(new Vector2(), new Vector2());
  /** Last native Lightning Fury fan-out order, published for headless gates. */
  private volatile int[] lastLightningFurySelectedTargets = new int[0];
  /** Squared distances captured at the same tick as the fan-out order. */
  private volatile float[] lastLightningFurySelectedDistances = new float[0];
  private volatile int mercenaryCollisionCount;
  private volatile int mercenaryDamageCount;
  private volatile int mercenaryLastDamageTarget = Engine.INVALID_ENTITY;
  private volatile float mercenaryLastDamageBefore;
  private volatile float mercenaryLastDamageAfter;
  /** Last real same-projectile Pierce pair, exposed only to headless gates. */
  private volatile int headlessPierceOwner = Engine.INVALID_ENTITY;
  private volatile int headlessPierceSkill = Engine.INVALID_ENTITY;
  private volatile int headlessPierceMissile = Engine.INVALID_ENTITY;
  private volatile int headlessPierceFirstTarget = Engine.INVALID_ENTITY;
  private volatile int headlessPierceSecondTarget = Engine.INVALID_ENTITY;
  private volatile int headlessPiercePairCount;
  private volatile boolean headlessPiercePairWasEnabled;
  private volatile int headlessPierceLastHitMissile = Engine.INVALID_ENTITY;
  private volatile int headlessPierceLastHitTarget = Engine.INVALID_ENTITY;
  private volatile int headlessPierceLastHitOwner = Engine.INVALID_ENTITY;
  private volatile int headlessPierceLastHitSkill = Engine.INVALID_ENTITY;
  private volatile int headlessPierceLastHitSetSize;
  private volatile boolean headlessPierceLastHitWasEnabled;
  private volatile int headlessPierceLastHitRemaining;
  
  @Override
  protected void process(int entityId) {
    DynamicUnitCollisionSystem collision = world.getSystem(DynamicUnitCollisionSystem.class);
    if (collision != null) collision.synchronizeNativeCollision(entityId);
    try {
      processMissile(entityId);
    } finally {
      // All early exits (including expiry and hit deletion) publish collision
      // before the next missile/skill callback in this simulation tick.
      if (collision != null) collision.synchronizeNativeCollision(entityId);
    }
  }

  private void processMissile(int entityId) {
    Missile missile = mMissile.get(entityId);
    if (!missile.authoritative) return;
    Position position = mPosition.get(entityId);
    Velocity velocity = mVelocity.get(entityId);
    int elapsedFrames = Math.max(1, Math.round(Math.max(0f, world.delta) * 25f));
    int callbackFrame = missile.nativeFrame;
    missile.nativeFrame += elapsedFrames;

    processDruidRecyclerRecovery(entityId, missile, callbackFrame);

    if (NativeMoltenBoulder.isRolling(missile.missile)) {
      processMoltenBoulderTrail(missile, position);
    }
    if (missile.missile != null && missile.missile.pSrvDoFunc == 27) {
      processTornadoAreaPulse(entityId, missile, position.position, callbackFrame);
    }

    // Ward start/loop rows are stationary callback carriers. Their server
    // hit functions do not run an ordinary weapon-damage collision packet.
    if (isGrimWardStage(missile.missile)) {
      processGrimWardStage(entityId, missile, position.position, callbackFrame);
      return;
    }

    if (missile.rabiesController) {
      processRabiesController(entityId, missile, position, elapsedFrames);
      return;
    }

    if (missile.fistOfHeavensDelay) {
      processFistOfHeavensDelay(entityId, missile, position);
      return;
    }

    if (missile.thunderStormStrike) {
      processThunderStormStrike(entityId, missile, position);
      return;
    }

    if (missile.blizzardCenter) {
      processBlizzardCenter(entityId, missile, position, elapsedFrames, callbackFrame);
      return;
    }

    if (missile.frozenOrbController) {
      processFrozenOrbController(entityId, missile, position, callbackFrame);
      if (!world.getEntityManager().isActive(entityId)) return;
    }
    if (missile.frozenOrbNova) {
      processFrozenOrbNova(missile, position, velocity, callbackFrame);
      // SrvDo16 rotates the nova's velocity during its opening window. Keep
      // the presentation-facing target synchronized with that new tangent;
      // otherwise DirectionResolver retains the spawn direction while the
      // final Frozen Orb ring is already flying elsewhere.
      if (mAngle.has(entityId) && !velocity.velocity.isZero(0.0001f)) {
        // Frozen Orb's nova changes direction in native callback steps, not
        // through the ordinary unit turn-rate. Publish both the current
        // facing and target so the sprite cannot trail the radial velocity.
        Angle facing = mAngle.get(entityId);
        facing.set(velocity.velocity);
        facing.angle.nor();
        facing.target.nor();
      }
    }
    if (missile.meteorCenter) {
      processMeteorCenter(entityId, missile, position);
      return;
    }
    if (missile.druidFissureController) {
      processDruidFissureController(entityId, missile, position, elapsedFrames);
      return;
    }
    if (missile.druidVolcanoController) {
      processDruidVolcanoController(entityId, missile, position);
      return;
    }

    // D2MOO SrvDo20 retargets Blade Creeper's missile path to its controller
    // every frame. The stored damage owner remains the casting player.
    lastPos.set(position.position);
    if (missile.attached) {
      if (missile.attachedEntityId < 0
          || !world.getEntityManager().isActive(missile.attachedEntityId)
          || !mPosition.has(missile.attachedEntityId)) {
        log.info("[BLADE_SENTINEL] phase=missile_remove missileId={} owner={} controller={} "
                + "reason=controller_missing",
            entityId, missile.ownerId, missile.attachedEntityId);
        world.delete(entityId);
        return;
      }
      AttributesWrapper controllerAttrs = mAttributesWrapper.has(missile.attachedEntityId)
          ? mAttributesWrapper.get(missile.attachedEntityId) : null;
      StatRef controllerHp = controllerAttrs != null && controllerAttrs.attrs != null
          ? controllerAttrs.attrs.get(Stat.hitpoints) : null;
      if (controllerHp != null && controllerHp.asFixed() <= 0f) {
        world.delete(entityId);
        return;
      }
      position.invalidateNativePrecision();
      position.position.set(mPosition.get(missile.attachedEntityId).position);
      velocity.velocity.setZero();
    }

    com.riiablo.engine.server.missile.FingerMageFlight.update(
        world, entityId, missile, position.position, velocity.velocity, callbackFrame);

    // Guided Arrow/Bone Spirit tracks its native target every server tick.
    // D2MOO also reacquires a hostile unit when the cast did not carry a
    // target (or when the previous target died).  The old implementation only
    // steered when the creation event had a valid targetId, so a ground-click
    // arrow flew straight forever even though its missile row is homing.
    if (isGuidedMissile(missile)
        && (!missile.homing || missile.targetId < 0 || !mPosition.has(missile.targetId)
            || !isAlive(missile.targetId))) {
      int acquired = acquireGuidedTarget(entityId, missile, position.position);
      if (acquired >= 0) {
        missile.targetId = acquired;
        missile.homing = true;
        log.info("[GUIDED_ARROW] phase=acquire missileId={} owner={} target={} position=({}, {})",
            entityId, missile.ownerId, acquired, position.position.x, position.position.y);
      }
    }
    // SrvDo07 tests CurrentFrame (countdown) BEFORE the collision decrement.
    // A lifetime not divisible by Param1 must not shift this into an elapsed
    // interval schedule starting from the first callback.
    if (missile.homing && missile.targetId >= 0 && mPosition.has(missile.targetId)) {
      Attributes targetAttrs = mAttributesWrapper.has(missile.targetId)
          ? mAttributesWrapper.get(missile.targetId).attrs : null;
      boolean alive = targetAttrs == null || targetAttrs.get(Stat.hitpoints) == null
          || targetAttrs.get(Stat.hitpoints).asFixed() > 0f;
      int interval = guidedRetargetInterval(missile);
      int currentFrame = missile.nativeLifetimeFrames - callbackFrame;
      if (alive && currentFrame % interval == 0) {
        tmpVec.set(mPosition.get(missile.targetId).position).sub(position.position);
        float distance = tmpVec.len();
        // MISSMODE_SrvDo07 only bends a live target path in the native
        // 3..25-tile window; outside it, preserve the current trajectory.
        if (distance > 3f && distance < 25f) {
          float speed = velocity.velocity.len();
          if (speed > 0f && !tmpVec.isZero(0.0001f)) {
            velocity.velocity.set(tmpVec).setLength(speed);
            if (mAngle.has(entityId)) mAngle.get(entityId).target.set(velocity.velocity).nor();
          }
        }
        missile.homingNextTurnFrame = callbackFrame + interval;
      }
    }

    if (missile.chargedBoltPath && !NativeFirestormMotion.maker(missile.missile)
        && !com.riiablo.engine.server.missile.NativeDruidWindMotion.handles(missile)
        && !missile.attached
        && missile.distanceTraveled >= missile.chargedBoltNextTurnDistance) {
      while (missile.distanceTraveled >= missile.chargedBoltNextTurnDistance) {
        long rolled = AssassinTrapSystem.chargedBoltRoll(
            missile.chargedBoltSeedLow, missile.chargedBoltSeedHigh);
        missile.chargedBoltSeedLow = (int) rolled;
        missile.chargedBoltSeedHigh = (int) (rolled >>> 32);
        missile.chargedBoltNextTurnDistance += 2f;
      }
      int direction = AssassinTrapSystem.chargedBoltDirection(
          missile.chargedBoltMainDirection, missile.chargedBoltSeedLow);
      float speed = velocity.velocity.len();
      AssassinTrapSystem.chargedBoltVector(direction, tmpVec);
      velocity.velocity.set(tmpVec).setLength(speed);
      if (mAngle.has(entityId)) mAngle.get(entityId).target.set(tmpVec);
    }

    if (missile.chaosIcePath && !missile.attached) {
      int interval = Math.max(1, missile.missile != null
          && missile.missile.Param != null && missile.missile.Param.length > 0
          ? missile.missile.Param[0] : 1);
      if (callbackFrame % interval == 0) {
        // SrvDo35 calls SEED_InitLowSeed, resetting the high word to 666.
        long rolled = AssassinTrapSystem.chargedBoltRoll(missile.chaosIceSeed, 666);
        int xParam = missile.chaosIceX;
        int yParam = missile.chaosIceY;
        if ((rolled & 1) != 0) xParam = -xParam;
        else yParam = -yParam;
        int nextX = (yParam + 4 * missile.chaosIceX) / 4;
        int nextY = (xParam + 4 * missile.chaosIceY) / 4;
        if (nextX == 0) nextX = 1;
        if (nextY == 0) nextY = 1;
        missile.chaosIceSeed = (int) rolled;
        missile.chaosIceX = nextX;
        missile.chaosIceY = nextY;
        missile.chaosIceNextTurnFrame = callbackFrame + interval;
        float speed = velocity.velocity.len();
        velocity.velocity.set(missile.chaosIceX, missile.chaosIceY).nor().setLength(speed);
        if (mAngle.has(entityId)) mAngle.get(entityId).target.set(velocity.velocity);
      }
    }

    if (missile.blessedHammerPath && !missile.attached) {
      processBlessedHammerPath(entityId, missile, position, velocity);
      return;
    }

    // Native SrvDo callbacks run before HandleMissileCollision moves the path
    // and decrements CurrentFrame. Trail children use the pre-step position.
    if (missile.missile != null && missile.missile.pSrvDoFunc == 2 && missile.poisonTrailMoved) {
      spawnPoisonCloud(missile, position.position);
    }
    if (NativeFirestormMotion.maker(missile.missile)
        && callbackFrame > 0) {
      NativeFirestormMotion.Sample before =
          NativeFirestormMotion.sample(missile, callbackFrame);
      if (before.crossedCell(NativeFirestormMotion.sample(missile, callbackFrame - 1))) {
        spawnFirestormGround(missile, new Vector2(before.x >> 16, before.y >> 16));
      }
    }
    if (missile.missile != null && missile.missile.pSrvDoFunc == 26) {
      processPlagueVinesMaker(missile, position.position, callbackFrame);
    }
    if (missile.fireWallMaker) {
      processFireWallMaker(entityId, missile, position);
      if (!world.getEntityManager().isActive(entityId)) return;
    }
    if (missile.diabWallMaker) processDiabWallMaker(entityId, missile, position);
    
    // 更新导弹位置（VelocityAdder 系统被注释掉了，所以在这里更新）
    float moveDistance;
    if (NativeFirestormMotion.maker(missile.missile)
        || com.riiablo.engine.server.missile.NativeDruidWindMotion.handles(missile)) {
      NativeFirestormMotion.Sample next =
          NativeFirestormMotion.sample(missile, missile.nativeFrame);
      next.position(tmpVec);
      if (checkNativeMapCollision(entityId, missile, position.position, tmpVec)) return;
      moveDistance = position.position.dst(tmpVec);
      if (missile.start.x >= 0 && missile.start.y >= 0) position.setNativePrecision(next.x, next.y);
      else { position.invalidateNativePrecision(); position.position.set(tmpVec); }
      next.velocity(velocity.velocity);
      if (mAngle.has(entityId) && !velocity.velocity.isZero()) mAngle.get(entityId).set(new Vector2(velocity.velocity).nor());
    } else if (missile.attached) {
      moveDistance = lastPos.dst(position.position);
    } else {
      missile.acceleration.advance(velocity.velocity);
      moveDistance = velocity.velocity.len() * world.delta;
      Vector2 next = tmpVec.set(position.position).add(
          velocity.velocity.x * world.delta, velocity.velocity.y * world.delta);
      boolean fixedPoisonPath = NativeFrozenOrbMotion.handles(missile.missile)
          || NativeMoltenBoulder.moves(missile.missile)
          || com.riiablo.engine.server.missile.NativeInfernoMotion.handles(missile.missile)
          || com.riiablo.engine.server.missile.NativeBoneSpearMotion.handles(missile.missile)
          || com.riiablo.engine.server.missile.NativeTeethMotion.handles(missile.missile)
          || com.riiablo.engine.server.missile.NativePoisonJavelinMotion.usesCellOrigin(missile.missile)
          || com.riiablo.engine.server.missile.NativePoisonNovaMotion.handles(missile.missile)
          || com.riiablo.engine.server.missile.NativeBoneSpiritMotion.handles(missile.missile)
          || missile.poisonCloudTraveling && missile.missile != null
          && ("poisonexplosioncloud".equalsIgnoreCase(missile.missile.Missile)
              || "plaguejavcloud".equalsIgnoreCase(missile.missile.Missile)
              || "poisonjavcloud".equalsIgnoreCase(missile.missile.Missile));
      int nextPrecisionX = 0, nextPrecisionY = 0;
      boolean rawPoisonPath = fixedPoisonPath && position.hasNativePrecision();
      if (rawPoisonPath) {
        int frames = Math.max(1, Math.round(world.delta * 25f));
        nextPrecisionX = (position.hasNativePrecision() ? position.nativePrecisionX()
            : NativePoisonMissileMotion.precision(position.position.x))
            + NativePoisonMissileMotion.frameStep(velocity.velocity.x) * frames;
        nextPrecisionY = (position.hasNativePrecision() ? position.nativePrecisionY()
            : NativePoisonMissileMotion.precision(position.position.y))
            + NativePoisonMissileMotion.frameStep(velocity.velocity.y) * frames;
        next.set((float) (Integer.toUnsignedLong(nextPrecisionX) / 65536.0 - 0.5),
            (float) (Integer.toUnsignedLong(nextPrecisionY) / 65536.0 - 0.5));
        moveDistance = position.position.dst(next);
      } else if (fixedPoisonPath) {
        int frames = Math.max(1, Math.round(world.delta * 25f));
        next.set(NativePoisonMissileMotion.advanceLegacy(position.position.x, velocity.velocity.x, frames),
            NativePoisonMissileMotion.advanceLegacy(position.position.y, velocity.velocity.y, frames));
        moveDistance = position.position.dst(next);
      }
      if (missile.wakeMaker && position.position.dst2(missile.wakeTargetX,
          missile.wakeTargetY) <= moveDistance * moveDistance) {
        next.set(missile.wakeTargetX, missile.wakeTargetY);
        moveDistance = position.position.dst(next);
      }
      if (checkNativeMapCollision(entityId, missile, position.position, next)) return;
      if (rawPoisonPath) position.setNativePrecision(nextPrecisionX, nextPrecisionY);
      else {
        position.invalidateNativePrecision();
        position.position.set(next);
      }
      if (missile.diabWallMaker) missile.diabWallMoved =
          MathUtils.floor(lastPos.x) != MathUtils.floor(next.x)
              || MathUtils.floor(lastPos.y) != MathUtils.floor(next.y);
      if (missile.missile != null && missile.missile.pSrvDoFunc == 2) {
        missile.poisonTrailMoved = MathUtils.floor(lastPos.x + .5f) != MathUtils.floor(next.x + .5f)
            || MathUtils.floor(lastPos.y + .5f) != MathUtils.floor(next.y + .5f);
      }
    }

    if (!updateNativeRoom(entityId, missile, position)) return;

    // PATHTYPE_MISSILE uses the ring target only to choose its initial
    // direction. Unlike a unit path, it neither clamps nor stops there.
    if (!missile.persistent && (missile.poisonCloudTraveling
        || isStationaryPoisonCloud(missile, velocity))) {
      configurePersistentPoisonCloud(missile, null);
    }

    // 更新已移动距离（与 d2mod 一致，使用 distanceTraveled）
    missile.distanceTraveled += moveDistance;

    // Wake maker movement is ordinary path travel; SrvDo31 is evaluated
    // after the step so it can detect arrival at the configured endpoint.
    if (missile.wakeMaker) {
      processWakeMaker(entityId, missile, position);
      if (world.getEntityManager().isActive(entityId) && frameLifetimeExpired(missile)) {
        triggerNativeNullHit(entityId, missile, position.position);
        world.delete(entityId);
      }
      return;
    }

    if (missile.persistent) {
      missile.remainingFrames -= Math.max(1, Math.round(world.delta * 25f));
      missile.tickFrames++;
      if (missile.remainingFrames <= 0) {
        world.delete(entityId);
        return;
      }
      if (missile.tickFrames < Math.max(1, missile.tickInterval)) return;
      missile.tickFrames = 0;
      // Native area missiles may damage a target once per damage-rate window.
      missile.hitTargets.clear();
    }
    
    boolean framePolicy = usesFrameLifetime(missile);
    boolean frameExpiry = frameLifetimeExpired(missile);
    // Attached 20/21 refresh CurrentFrame to 10 on every native callback.
    // Persistent fields own remainingFrames; neither uses distance expiry.
    boolean distanceExpiry = !framePolicy && !missile.attached && !missile.persistent
        && missile.range > 0 && missile.distanceTraveled >= missile.range;
    if (frameExpiry || distanceExpiry) {
      // LastCollide performs one final unit lookup before removal.
      if (!missile.diabWallMaker && !missile.deathMaul && shouldResolveLastCollide(missile, true)) {
        if (distanceExpiry && !missile.attached && moveDistance > 0f
            && missile.distanceTraveled > missile.range) {
          // Only synthetic/legacy distance-limited rows clamp this endpoint.
          clampToRangeEndpoint(lastPos, position.position,
              missile.distanceTraveled - moveDistance, moveDistance, missile.range, tmpVec);
          position.invalidateNativePrecision();
          position.position.set(tmpVec);
          missile.distanceTraveled = missile.range;
        }
        missile.lastCollideResolved = true;
        checkCollisions(entityId, missile, position, lastPos);
        if (!world.getEntityManager().isActive(entityId)) return;
      }
      // Expiration calls SrvDmgHitHandler(null, 1) regardless of LastCollide.
      // LastCollide controls only the final unit lookup, not the hit callback.
      if (isFireTraumaGround(missile)) {
        resolveFireTraumaGround(entityId, missile, position.position);
        return;
      }
      triggerNativeNullHit(entityId, missile, position.position);
      if (!world.getEntityManager().isActive(entityId)) return;
      // Missiles.txt AlwaysExplode is a client-visible destruction callback,
      // not a successful-hit flag.  Exploding Arrow must still show its
      // fireexplosion2 child (and resolve the area child) when it reaches max
      // range without touching a unit.
      if (missile.missile != null && missile.missile.AlwaysExplode
          && !missile.impactPresentationTriggered) {
        emitImpactPresentation(entityId, missile, Engine.INVALID_ENTITY, position.position);
      }
      log.debug("Missile {} expired: frame={}/{} distance={}/{}, owner={}, pos=({}, {})",
          entityId, missile.nativeFrame, missile.nativeLifetimeFrames, missile.distanceTraveled,
          missile.range, missile.ownerId, position.position.x, position.position.y);
      world.delete(entityId);
      return;
    }
    
    // Missiles.txt.Collision is authoritative. Non-colliding visual/control
    // missiles still advance lifetime and room, but never enter combat. Some
    // 1.10f rows leave Collision=0 while providing a server hit function; in
    // that case the hit function is the native indication that collision is
    // required.
    if (missile.diabWallMaker || !hasNativeCollision(missile)) return;
    // MISSMODE_HandleMissileCollision decrements CurrentFrame before Activate.
    // Creation stores the original Range minus Activate; Do136 only changes Total/CurrentFrames.
    if (missile.deathMaul
        && missile.nativeLifetimeFrames - missile.nativeFrame >
            Missile.nativeRangeFrames(missile.missile, missile.damageLevel) - missile.missile.Activate) return;

    // 碰撞检测：检查是否与玩家或怪物碰撞
    checkCollisions(entityId, missile, position, lastPos);
  }

  /** Native SrvDo29/SrvDo33 recovery callback for Carrion/Solar Creeper. */
  private void processDruidRecyclerRecovery(int entityId, Missile missile, int previousFrame) {
    if (missile == null || missile.recyclerRecovered || missile.missile == null
        || (missile.missile.pSrvDoFunc != 29 && missile.missile.pSrvDoFunc != 33)
        || missile.ownerId < 0 || !mAttributesWrapper.has(missile.ownerId)) return;
    int trigger = missile.missile.Param != null && missile.missile.Param.length > 0
        ? missile.missile.Param[0] : 0;
    int lifetime = missile.nativeLifetimeFrames > 0 ? missile.nativeLifetimeFrames
        : Missile.nativeRangeFrames(missile.missile, Math.max(1, missile.damageLevel));
    int previousRemaining = lifetime - previousFrame;
    int currentRemaining = lifetime - missile.nativeFrame;
    if (!(previousRemaining > trigger && currentRemaining <= trigger)) return;
    missile.recyclerRecovered = true;
    if (!isAlive(missile.ownerId)) return;
    Skills.Entry skill = missile.skillId >= 0 ? files().skills.get(missile.skillId) : null;
    if (skill == null) return;
    int level = Math.max(1, missile.damageLevel);
    Attributes attrs = mAttributesWrapper.get(missile.ownerId).attrs;
    if (attrs == null) return;
    boolean mana = missile.missile.pSrvDoFunc == 33;
    short currentStat = mana ? Stat.mana : Stat.hitpoints;
    short maximumStat = mana ? Stat.maxmana : Stat.maxhp;
    StatRef current = attrs.get(currentStat, StatRef.obtain());
    StatRef maximum = attrs.get(maximumStat, StatRef.obtain());
    if (current == null || maximum == null) return;
    // SrvDo29/33 shift BOTH values out of 8.8 before comparing, calculating
    // the percentage and writing the result back. Preserve fractional bars
    // unchanged when already full, and never resurrect a dead owner.
    int before = (int) current.asFixed(), limit = (int) maximum.asFixed();
    if (before >= limit) return;
    int percent = SkillFormula.evaluate(skill.calc1, skill, level,
        name -> baseSkillLevel(missile.ownerId, name), name -> files().skills.get(name));
    int amount = (int) Math.max(0L, (long) limit * percent / 100L);
    int after = (int) Math.min(limit, (long) before + amount);
    current.setEncoded(after << 8);
    String overlay = missile.missile.ProgOverlay;
    if (events != null && overlay != null && !overlay.isEmpty()
        && files().Overlay != null && files().Overlay.index(overlay) > 0
        && mPosition.has(missile.ownerId)) {
      // This is a progress overlay on the OWNER, not an impact on the corpse.
      // Reuse the replicated target-overlay event without consuming the delay
      // missile's later client children or marking it as an ordinary impact.
      events.dispatch(MissileImpactEvent.obtain(entityId, missile.missile.Id,
          missile.ownerId, missile.ownerId, mPosition.get(missile.ownerId).position)
          .withTargetOverlay(overlay));
    }
    log.info("[VINE_RECYCLER] owner={} missile={} skill={} resource={} percent={} amount={}",
        missile.ownerId, missile.missile.Missile, skill.skill,
        mana ? "mana" : "life", percent, amount);
  }

  static boolean usesFrameLifetime(Missile missile) {
    return missile != null && !missile.attached && !missile.persistent
        && (Missile.hasNativeFrameLifetime(missile.missile)
            || missile.nativeLifetimeFrames > 0 || missile.chargedBoltPath);
  }

  static boolean frameLifetimeExpired(Missile missile) {
    return usesFrameLifetime(missile) && missile.nativeFrame >= missile.nativeLifetimeFrames;
  }

  static boolean isGrimWardStage(Missiles.Entry row) {
    return row != null && (row.pSrvHitFunc == 26
        || row.pSrvHitFunc == 27 && row.pSrvDoFunc == 14);
  }

  /** Native SrvHit26 replaces the start with its same-size lasting ward. */
  private void processGrimWardStage(int entityId, Missile missile, Vector2 position,
      int callbackFrame) {
    // SrvDo14 tests the remaining lifetime BEFORE its collision decrement.
    // Param1 is six frames; Param2 dispatches SrvDo30 (curse).
    if (missile.missile.pSrvHitFunc == 27 && missile.missile.pSrvDoFunc == 14
        && arrayValue(missile.missile.Param, 1) == 30
        && callbackFrame < missile.nativeLifetimeFrames
        && (missile.nativeLifetimeFrames - callbackFrame)
            % Math.max(1, arrayValue(missile.missile.Param, 0)) == 0) {
      applyGrimWardTerror(entityId, missile);
    }
    if (!frameLifetimeExpired(missile)) return;
    if (missile.missile.pSrvHitFunc == 26 && !missile.hitFunctionTriggered) {
      missile.hitFunctionTriggered = true;
      String name = firstMissileName(missile.missile.HitSubMissile);
      Missiles.Entry row = name != null ? files().Missiles.get(name) : null;
      Skills.Entry skill = missile.skillId >= 0 ? files().skills.get(missile.skillId) : null;
      if (factory != null && row != null && skill != null && missile.ownerId >= 0
          && world.getEntityManager().isActive(missile.ownerId)) {
        Vector2 facing = mAngle.has(entityId) ? mAngle.get(entityId).target : Vector2.X;
        int level = Math.max(1, missile.damageLevel);
        int childId = factory.createMissile(row, facing, position, missile.ownerId, level);
        if (childId >= 0 && mMissile.has(childId)) {
          Missile child = mMissile.get(childId);
          child.skillId = missile.skillId;
          child.damageLevel = level;
          child.range = 0f;
          child.nativeLifetimeFrames = grimWardLifetimeFrames(missile.missile, skill, level);
          if (mVelocity.has(childId)) mVelocity.get(childId).velocity.setZero();
        }
      }
    }
    // CltHit29 supplies only the loop's stop DCC. The start's visual child
    // is suppressed client-side because its loop is server-authoritative.
    if (missile.missile.AlwaysExplode && !missile.impactPresentationTriggered) {
      emitImpactPresentation(entityId, missile, Engine.INVALID_ENTITY, position);
    }
    world.delete(entityId);
  }

  /** Native SrvDo14 -> SrvDo30 terror pulse around the ward location. */
  private void applyGrimWardTerror(int wardId, Missile missile) {
    Skills.Entry skill = missile.skillId >= 0 ? files().skills.get(missile.skillId)
        : files().skills.get("Grim Ward");
    if (skill == null || !mPosition.has(wardId)) return;
    int level = Math.max(1, missile.damageLevel);
    int radius = Math.max(0, Math.min(128,
        SkillFormula.evaluate(skill.aurarangecalc, skill, level)));
    Array<Integer> targets = getEntitiesInRange(
        mPosition.get(wardId).position.x, mPosition.get(wardId).position.y, radius);
    com.riiablo.codec.excel.DifficultyLevels.Entry difficulty = files().DifficultyLevels != null
        ? files().DifficultyLevels.get(combatDifficulty(missile.ownerId, wardId)) : null;
    int affected = 0;
    for (int i = 0; i < targets.size; i++) {
      int targetId = targets.get(i);
      if (!mMonster.has(targetId) || mMercenary.has(targetId)
          || !isAlive(targetId) || !isEnemy(missile.ownerId, targetId)
          || !canSwitchWarCryAi(targetId)) continue;
      if (mNativeUnitFlags.has(targetId)
          && !NativeTargeting.isValidCombatTarget(mNativeUnitFlags.get(targetId))) continue;
      if (mMapWrapper.has(missile.ownerId) && mMapWrapper.has(targetId)) {
        MapWrapper sourceMap = mMapWrapper.get(missile.ownerId);
        MapWrapper targetMap = mMapWrapper.get(targetId);
        if (sourceMap.map != null && targetMap.map != null && sourceMap.map != targetMap.map) continue;
      }
      UnitStates states = mUnitStates.has(targetId)
          ? mUnitStates.get(targetId) : mUnitStates.create(targetId).init(world, targetId);
      if (states.stateList == null) states.init(world, targetId);
      Attributes attrs = mAttributesWrapper.has(targetId)
          ? mAttributesWrapper.get(targetId).attrs : null;
      UnitState state = NecromancerSkills.applyCurse(
          states.stateList, files().States, skill, level, wardId, difficulty,
          attrs, false);
      if (state != null) affected++;
    }
    log.debug("[BARBARIAN_GRIM_WARD] phase=terror ward={} owner={} level={} radius={} affected={}",
        wardId, missile.ownerId, level, radius, affected);
  }

  static int grimWardLifetimeFrames(Missiles.Entry start, Skills.Entry skill, int level) {
    int fixed = arrayValue(start != null ? start.sHitPar : null, 0);
    return fixed > 0 ? fixed : Math.max(5,
        SkillFormula.evaluate(skill != null ? skill.calc1 : null, skill, Math.max(1, level)));
  }

  /**
   * Native Fissure missile mode: the SrvDo028 controller remains at the
   * target point and periodically lays a short-lived fire vent selected from
   * the controller's SubMissile/HitSubMissile data.  The controller itself is
   * never exposed as a damaging projectile to unit collision.
   */
  private void processDruidFissureController(int entityId, Missile controller,
      Position position, int elapsedFrames) {
    if (controller.nativeFrame >= controller.nativeLifetimeFrames) {
      world.delete(entityId);
      return;
    }
    if (controller.nativeFrame < controller.druidFissureNextFrame) return;
    controller.druidFissureNextFrame += 5;
    String name = firstMissileName(controller.missile != null
        ? controller.missile.SubMissile : null);
    if ((name == null || name.isEmpty()) && controller.missile != null) {
      name = firstMissileName(controller.missile.HitSubMissile);
    }
    if ((name == null || name.isEmpty()) && controller.missile != null) {
      name = firstMissileName(controller.missile.CltSubMissile);
    }
    if (name == null || name.isEmpty() || factory == null) return;
    Missiles.Entry row = files().Missiles.get(name);
    if (row == null) return;

    NativeRng rng = new NativeRng(controller.druidFissureSeed);
    controller.druidFissureSeed = rng.state();
    float dx = ((rng.nextInt() & 15) - 7.5f) * 0.35f;
    float dy = ((rng.nextInt() & 15) - 7.5f) * 0.35f;
    Vector2 origin = tmpVec.set(position.position).add(dx, dy);
    int childId = factory.createMissile(row, Vector2.X, origin, controller.ownerId,
        Math.max(1, controller.damageLevel));
    if (childId < 0 || !mMissile.has(childId)) return;
    Missile vent = mMissile.get(childId);
    vent.skillId = controller.skillId;
    vent.damageLevel = Math.max(1, controller.damageLevel);
    vent.persistent = true;
    vent.remainingFrames = Math.max(1, row.Range);
    vent.tickInterval = Math.max(1, row.DamageRate > 0 ? row.DamageRate : 5);
    if (mVelocity.has(childId)) mVelocity.get(childId).velocity.setZero();
    Skills.Entry skill = controller.skillId >= 0 ? files().skills.get(controller.skillId) : null;
    Attributes owner = mAttributesWrapper.has(controller.ownerId)
        ? mAttributesWrapper.get(controller.ownerId).attrs : null;
    if (skill != null) {
      MissileDamageResolver.initializeSorceressFireArea(files(), vent, skill,
          owner, mPlayer.has(controller.ownerId), vent.damageLevel,
          skillName -> baseSkillLevel(controller.ownerId, skillName), null);
    }
    log.debug("[DRUID_FISSURE] phase=vent controller={} child={} missile={} "
            + "remaining={} tick={} position=({}, {})",
        entityId, childId, name, vent.remainingFrames, vent.tickInterval,
        origin.x, origin.y);
  }

  private static String firstMissileName(String[] names) {
    if (names == null) return null;
    for (String name : names) if (name != null && !name.isEmpty()) return name;
    return null;
  }

  private static boolean hasMissileName(String name) {
    return name != null && !name.isEmpty();
  }

  /** Native Volcano missile mode: periodic deterministic upward eruptions. */
  private void processDruidVolcanoController(int entityId, Missile controller,
      Position position) {
    if (controller.nativeFrame >= controller.nativeLifetimeFrames) {
      world.delete(entityId);
      return;
    }
    if (controller.nativeFrame < controller.druidVolcanoNextFrame) return;
    controller.druidVolcanoNextFrame += 6;
    String name = firstMissileName(controller.missile != null
        ? controller.missile.SubMissile : null);
    if ((name == null || name.isEmpty()) && controller.missile != null) {
      name = firstMissileName(controller.missile.HitSubMissile);
    }
    if ((name == null || name.isEmpty()) && controller.missile != null) {
      name = firstMissileName(controller.missile.CltSubMissile);
    }
    if (name == null || name.isEmpty() || factory == null) return;
    Missiles.Entry row = files().Missiles.get(name);
    if (row == null) return;

    NativeRng rng = new NativeRng(controller.druidVolcanoSeed);
    controller.druidVolcanoSeed = rng.state();
    float dx = ((rng.nextInt() & 7) - 3.5f) * 0.5f;
    float dy = ((rng.nextInt() & 7) - 3.5f) * 0.5f;
    Vector2 origin = tmpVec.set(position.position).add(dx, dy);
    int childId = factory.createMissile(row, Vector2.Y, origin, controller.ownerId,
        Math.max(1, controller.damageLevel));
    if (childId < 0 || !mMissile.has(childId)) return;
    Missile eruption = mMissile.get(childId);
    eruption.skillId = controller.skillId;
    eruption.damageLevel = Math.max(1, controller.damageLevel);
    eruption.persistent = true;
    eruption.remainingFrames = Math.max(1, row.Range);
    eruption.tickInterval = Math.max(1, row.DamageRate > 0 ? row.DamageRate : 5);
    if (mVelocity.has(childId)) {
      float speed = Math.max(0f, row.Vel);
      mVelocity.get(childId).velocity.set(0f, 1f).setLength(speed);
    }
    Skills.Entry skill = controller.skillId >= 0 ? files().skills.get(controller.skillId) : null;
    Attributes owner = mAttributesWrapper.has(controller.ownerId)
        ? mAttributesWrapper.get(controller.ownerId).attrs : null;
    if (skill != null) {
      MissileDamageResolver.initializeSorceressFireArea(files(), eruption, skill,
          owner, mPlayer.has(controller.ownerId), eruption.damageLevel,
          name2 -> baseSkillLevel(controller.ownerId, name2), null);
    }
    log.debug("[DRUID_VOLCANO] phase=eruption controller={} child={} missile={} "
            + "remaining={} tick={} position=({}, {})",
        entityId, childId, name, eruption.remainingFrames, eruption.tickInterval,
        origin.x, origin.y);
  }

  /**
   * Advances D2Common's {@code PATHTYPE_BLESSEDHAMMER} along its expanding
   * spiral. Every crossed path edge gets its own map ray and swept-unit pass;
   * treating a whole tick as one chord lets the hammer cut corners through
   * walls and skip targets on the arc.
   */
  private void processBlessedHammerPath(
      int entityId, Missile missile, Position position, Velocity velocity) {
    float remaining = Math.max(0f, velocity.velocity.len() * world.delta);
    while (remaining > 0.0001f
        && missile.blessedHammerPointIndex <= BLESSED_HAMMER_PATH_POINTS) {
      blessedHammerPathPoint(missile.blessedHammerOrigin,
          missile.blessedHammerPointIndex, blessedHammerPoint);
      float distance = position.position.dst(blessedHammerPoint);
      if (distance <= 0.0001f) {
        missile.blessedHammerPointIndex++;
        continue;
      }

      float stepLength = Math.min(remaining, distance);
      blessedHammerStep.set(blessedHammerPoint).sub(position.position).setLength(stepLength);
      blessedHammerNext.set(position.position).add(blessedHammerStep);
      lastPos.set(position.position);
      if (checkNativeMapCollision(entityId, missile, lastPos, blessedHammerNext)) return;

      position.invalidateNativePrecision();
      position.position.set(blessedHammerNext);
      missile.distanceTraveled += stepLength;
      remaining -= stepLength;
      if (mAngle.has(entityId)) mAngle.get(entityId).target.set(blessedHammerStep).nor();
      if (!updateNativeRoom(entityId, missile, position)) return;
      if (hasNativeCollision(missile)) {
        checkCollisions(entityId, missile, position, lastPos);
        if (!world.getEntityManager().isActive(entityId)) return;
      }
      if (stepLength + 0.0001f >= distance) missile.blessedHammerPointIndex++;
    }

    boolean pathComplete = missile.blessedHammerPointIndex > BLESSED_HAMMER_PATH_POINTS;
    boolean lifetimeComplete = missile.nativeLifetimeFrames > 0
        && missile.nativeFrame >= missile.nativeLifetimeFrames;
    if (pathComplete || lifetimeComplete) {
      log.debug("[BLESSED_HAMMER] phase=remove missileId={} owner={} reason={} "
              + "frame={} point={} traveled={}",
          entityId, missile.ownerId, pathComplete ? "path_complete" : "lifetime",
          missile.nativeFrame, missile.blessedHammerPointIndex,
          missile.distanceTraveled);
      world.delete(entityId);
    }
  }

  /** Returns native spiral point {@code 1..77}; point zero is the origin. */
  static Vector2 blessedHammerPathPoint(Vector2 origin, int pointIndex, Vector2 out) {
    return NativeBlessedHammerPath.point(origin, pointIndex, out);
  }

  /** Native {@code MISSMODE_SrvHit22_FistOfTheHeavensDelay}. */
  private void processFistOfHeavensDelay(
      int entityId, Missile delay, Position delayPosition) {
    int lifetime = Math.max(1, delay.nativeLifetimeFrames);
    if (delay.nativeFrame < lifetime || delay.fistOfHeavensTriggered) return;
    delay.fistOfHeavensTriggered = true;

    int targetId = delay.targetId;
    boolean ownerValid = delay.ownerId >= 0
        && world.getEntityManager().isActive(delay.ownerId)
        && mAttributesWrapper.has(delay.ownerId);
    boolean targetValid = targetId >= 0
        && world.getEntityManager().isActive(targetId)
        && mPosition.has(targetId) && mAttributesWrapper.has(targetId)
        && isAlive(targetId);
    if (!ownerValid || !targetValid) {
      log.info("[FIST_OF_HEAVENS] phase=delay_expire missileId={} owner={} target={} "
              + "result=discard ownerValid={} targetValid={}",
          entityId, delay.ownerId, targetId, ownerValid, targetValid);
      world.delete(entityId);
      return;
    }

    // SrvHit22 damages the saved Unit directly even if it moved after cast;
    // pass its current point to the ordinary damage resolver while retaining
    // the delay's original position as the Holy Bolt split origin.
    Position targetPosition = mPosition.get(targetId);
    Vector2 forcedPoint = new Vector2(targetPosition.position);
    checkCollisionWithEntity(
        entityId, delay, forcedPoint, forcedPoint, targetId, targetPosition);
    spawnFistOfHeavensBolts(delay, delayPosition.position, targetId);
    log.info("[FIST_OF_HEAVENS] phase=delay_expire missileId={} owner={} target={} "
            + "frame={} origin=({}, {}) result=triggered",
        entityId, delay.ownerId, targetId, delay.nativeFrame,
        delayPosition.position.x, delayPosition.position.y);
    world.delete(entityId);
  }

  /** Native Thunder Storm creates a strike at the saved target and calls the
   * ordinary missile damage handler immediately (SrvDo029). */
  private void processThunderStormStrike(int entityId, Missile strike, Position position) {
    if (!strike.thunderStormResolved) {
      int targetId = strike.targetId;
      if (targetId < 0 || !world.getEntityManager().isActive(targetId)
          || !mPosition.has(targetId) || !mAttributesWrapper.has(targetId)
          || !isAlive(targetId)) {
        world.delete(entityId);
        return;
      }
      Vector2 targetPoint = mPosition.get(targetId).position;
      checkCollisionWithEntity(entityId, strike, targetPoint, targetPoint,
          targetId, mPosition.get(targetId));
      strike.thunderStormResolved = true;
      log.debug("[SORCERESS_THUNDER_STORM] phase=strike_resolve missileId={} owner={} target={} "
              + "frame={} damageSnapshot={}",
          entityId, strike.ownerId, targetId, strike.nativeFrame, strike.damageSnapshot);
    }
    // Keep the resolved carrier alive until the next fixed frame so both
    // clients receive the same authoritative MissileP before deletion.
    if (strike.nativeLifetimeFrames <= 0
        || strike.nativeFrame >= strike.nativeLifetimeFrames) {
      if (world.getEntityManager().isActive(entityId)) world.delete(entityId);
    }
  }

  /** Native MISSMODE_SrvDo10_BlizzardCenter. */
  private void processBlizzardCenter(
      int entityId, Missile center, Position position, int elapsedFrames, int callbackFrame) {
    if (factory == null || center.missile == null) {
      world.delete(entityId);
      return;
    }
    Skills.Entry skill = center.skillId >= 0 ? files().skills.get(center.skillId) : null;
    String childName = center.missile.SubMissile != null
        && center.missile.SubMissile.length > 0 ? center.missile.SubMissile[0] : null;
    Missiles.Entry childRow = childName != null && !childName.isEmpty()
        ? files().Missiles.get(childName) : null;
    if (skill == null || childRow == null) {
      log.warn("[SORCERESS_BLIZZARD] phase=center_remove missileId={} owner={} reason=data",
          entityId, center.ownerId);
      world.delete(entityId);
      return;
    }

    int level = Math.max(1, center.damageLevel);
    int interval = Math.max(1, SkillFormula.evaluate(skill.calc2, skill, level));
    int radius = Math.max(1, SkillFormula.evaluate(skill.calc1, skill, level));
    // GetRemainingFrames is TotalFrames - CurrentFrame (elapsed, not left).
    if (callbackFrame % interval == 0) {
      spawnBlizzardChild(entityId, center, position, skill, childRow, radius, callbackFrame);
    }
    center.remainingFrames -= Math.max(1, elapsedFrames);
    if (center.remainingFrames <= 0) {
      log.debug("[SORCERESS_BLIZZARD] phase=center_remove missileId={} owner={} reason=expired",
          entityId, center.ownerId);
      world.delete(entityId);
    }
  }

  /** Native MISSMODE_SrvDo15_FrozenOrb: emit one bolt on each table cadence. */
  private void processFrozenOrbController(
      int entityId, Missile orb, Position position, int callbackFrame) {
    if (factory == null || orb.missile == null) {
      world.delete(entityId);
      return;
    }
    String shardName = orb.missile.SubMissile != null
        && orb.missile.SubMissile.length > 0 ? orb.missile.SubMissile[0] : null;
    Missiles.Entry shard = shardName != null && !shardName.isEmpty()
        ? files().Missiles.get(shardName) : null;
    Skills.Entry skill = orb.skillId >= 0 ? files().skills.get(orb.skillId) : null;
    if (shard == null || skill == null) {
      log.warn("[SORCERESS_FROZEN_ORB] phase=controller_remove missileId={} owner={} reason=data",
          entityId, orb.ownerId);
      world.delete(entityId);
      return;
    }
    int interval = Math.max(1, arrayValue(orb.missile.Param, 0));
    if (callbackFrame % interval == 0) {
      int index = Math.abs(orb.frozenOrbTargetPhase % FROZEN_ORB_X.length);
      Vector2 direction = tmpVec.set(FROZEN_ORB_X[index], FROZEN_ORB_Y[index]);
      if (direction.isZero(0.0001f)) {
        direction.set(mVelocity.get(entityId).velocity);
        if (direction.isZero(0.0001f)) direction.set(Vector2.X);
      }
      int childId = factory.createMissile(shard, direction, position.position, orb.ownerId,
          Math.max(1, orb.damageLevel));
      if (childId >= 0 && mMissile.has(childId)) {
        Missile child = mMissile.get(childId);
        child.skillId = orb.skillId;
        child.damageLevel = Math.max(1, orb.damageLevel);
        Attributes ownerAttrs = mAttributesWrapper.has(orb.ownerId)
            ? mAttributesWrapper.get(orb.ownerId).attrs : null;
        MissileDamageResolver.initializeSkill(files(), child, skill, ownerAttrs, child.damageLevel,
            name -> baseSkillLevel(orb.ownerId, name), stateList(orb.ownerId));
        log.debug("[SORCERESS_FROZEN_ORB] phase=bolt source={} root={} bolt={} index={} "
                + "offset=({}, {}) damageSnapshot={}",
            orb.ownerId, entityId, childId, index, FROZEN_ORB_X[index], FROZEN_ORB_Y[index],
            child.damageSnapshot);
      }
      int step = arrayValue(orb.missile.Param, 1);
      orb.frozenOrbTargetPhase = (index + step) % FROZEN_ORB_X.length;
    }
  }

  /** Native SrvDo16 rotates the stored integer offset during its initial window. */
  static void processFrozenOrbNova(Missile nova, Position position, Velocity velocity, int callbackFrame) {
    if (nova.missile == null) return;
    int turnWindow = Math.max(0, arrayValue(nova.missile.Param, 0));
    int turnInterval = Math.max(1, arrayValue(nova.missile.Param, 1));
    if (callbackFrame < turnWindow && callbackFrame >= 0 && callbackFrame % turnInterval == 0) {
      int dx = (nova.frozenOrbTargetX - nova.frozenOrbTargetY) / 2;
      int dy = (nova.frozenOrbTargetX + nova.frozenOrbTargetY) / 2;
      // Older checkpoints predate the scalar; preserve their saved movement speed.
      if (nova.frozenOrbVelocity == 0 && !velocity.velocity.isZero()) {
        nova.frozenOrbVelocity = Math.round(velocity.velocity.len() * (65536f / 400f));
      }
      NativeFrozenOrbMotion.turnVelocity(position, dx, dy, nova.frozenOrbVelocity, velocity.velocity);
      nova.frozenOrbTargetX = dx;
      nova.frozenOrbTargetY = dy;
    }
  }

  /** Native MISSMODE_SrvHit29_FrozenOrb: fan out one bolt every HitPar[0] entries. */
  private void spawnFrozenOrbNova(Missile source, Vector2 origin) {
    if (factory == null || source == null || source.missile == null
        || source.missile.HitSubMissile == null || source.missile.HitSubMissile.length == 0) return;
    String name = source.missile.HitSubMissile[0];
    Missiles.Entry row = name != null ? files().Missiles.get(name) : null;
    Skills.Entry skill = source.skillId >= 0 ? files().skills.get(source.skillId) : null;
    if (row == null || skill == null) return;
    int step = Math.max(1, arrayValue(source.missile.sHitPar, 0));
    int level = Math.max(1, source.damageLevel);
    Attributes ownerAttrs = mAttributesWrapper.has(source.ownerId)
        ? mAttributesWrapper.get(source.ownerId).attrs : null;
    int created = 0;
    for (int i = 0; i < FROZEN_ORB_X.length; i += step) {
      // Creation uses the unrotated ring. SrvDo16 owns the first 45-degree turn.
      Vector2 direction = tmpVec.set(FROZEN_ORB_X[i], FROZEN_ORB_Y[i]);
      int childId = factory.createMissile(row, direction, origin, source.ownerId, level);
      if (childId < 0 || !mMissile.has(childId)) continue;
      Missile nova = mMissile.get(childId);
      nova.skillId = source.skillId;
      nova.damageLevel = level;
      nova.frozenOrbNova = true;
      nova.frozenOrbOrigin.set(origin);
      nova.frozenOrbTargetX = FROZEN_ORB_X[i];
      nova.frozenOrbTargetY = FROZEN_ORB_Y[i];
      nova.range = 0f;
      nova.nativeLifetimeFrames = Missile.nativeRangeFrames(row, level);
      MissileDamageResolver.initializeSkill(files(), nova, skill, ownerAttrs, level,
          key -> baseSkillLevel(source.ownerId, key), stateList(source.ownerId));
      created++;
    }
    log.info("[SORCERESS_FROZEN_ORB] phase=nova source={} origin=({}, {}) step={} created={} "
            + "level={} lifetime={}", source.ownerId, origin.x, origin.y, step, created,
        level, row.Range);
  }

  /** Native MISSMODE_SrvHit14: delayed impact plus meteorfire fields. */
  private void processMeteorCenter(int entityId, Missile center, Position position) {
    Skills.Entry skill = center.skillId >= 0 ? files().skills.get(center.skillId) : null;
    if (skill == null || center.missile == null
        || center.nativeFrame < Math.max(1, center.nativeLifetimeFrames)) return;
    int level = Math.max(1, center.damageLevel);
    int radius = Math.max(1, SkillFormula.evaluate(skill.aurarangecalc, skill, level));
    Array<Integer> candidates = getEntitiesInRange(position.position.x, position.position.y, radius);
    int impacted = 0;
    for (int i = 0; i < candidates.size; i++) {
      int targetId = candidates.get(i);
      if (!mPosition.has(targetId) || !mAttributesWrapper.has(targetId)
          || (!mPlayer.has(targetId) && !mMonster.has(targetId))
          || !isEnemy(center.ownerId, targetId) || !isAlive(targetId)) continue;
      if (position.position.dst2(mPosition.get(targetId).position) > radius * radius) continue;
      resolveFixedElementalRate(entityId, center, targetId,
          mAttributesWrapper.get(targetId).attrs);
      impacted++;
    }
    int fields = spawnMeteorFireFields(center, position.position, skill, level);
    // Native CltHit18 runs once when the center expires and supplies the rock
    // impact visuals.  Damage-bearing meteor fire fields above remain the
    // only server children; this event is consumed by the presentation layer.
    emitImpactPresentation(entityId, center, Engine.INVALID_ENTITY, position.position);
    log.info("[SORCERESS_METEOR] phase=impact source={} center={} radius={} impacted={} "
            + "fields={} level={}", center.ownerId, entityId, radius, impacted, fields, level);
    world.delete(entityId);
  }

  private int spawnMeteorFireFields(
      Missile center, Vector2 origin, Skills.Entry skill, int level) {
    if (factory == null || center.missile.HitSubMissile == null
        || center.missile.HitSubMissile.length == 0) return 0;
    String name = center.missile.HitSubMissile[0];
    Missiles.Entry row = name != null ? files().Missiles.get(name) : null;
    if (row == null) return 0;
    int step = Math.max(1, arrayValue(center.missile.sHitPar, 1));
    int lifetime = ServerSkillSystem.meteorFireLifetime(skill, level);
    Attributes ownerAttrs = mAttributesWrapper.has(center.ownerId)
        ? mAttributesWrapper.get(center.ownerId).attrs : null;
    int created = 0;
    for (int i = 0; i < METEOR_X.length; i += step) {
      int childId = factory.createMissile(row, Vector2.X,
          new Vector2(origin).add(METEOR_X[i], METEOR_Y[i]), center.ownerId, level);
      if (childId < 0 || !mMissile.has(childId)) continue;
      Missile fire = mMissile.get(childId);
      fire.skillId = center.skillId;
      fire.damageLevel = level;
      fire.persistent = true;
      fire.remainingFrames = lifetime;
      fire.tickInterval = 1;
      fire.range = 0f;
      if (mVelocity.has(childId)) mVelocity.get(childId).velocity.setZero();
      MissileDamageResolver.initializeMeteorFireArea(files(), fire, ownerAttrs,
          mPlayer.has(center.ownerId), level, stateList(center.ownerId));
      created++;
    }
    return created;
  }

  private static final int[] METEOR_X = {
      2, -2, 0, 0, -3, 0, 3, -1, 1, -1, 2, -4, -3, -1, 0, 1, 3, 4};
  private static final int[] METEOR_Y = {
      -2, -2, 2, 5, 3, 3, 3, 2, 1, -1, -1, -2, -2, -3, -4, -3, -3, -2};

  private void spawnBlizzardChild(
      int centerId, Missile center, Position centerPosition,
      Skills.Entry skill, Missiles.Entry childRow, int radius, int callbackFrame) {
    int maxRange = Math.max(0, radius - 1);
    // SEED_InitLowSeed fixes high=666; bounded rolls use unsigned low words,
    // carrying the high word into the second roll. Do not use the generic LCG.
    int low = (int) centerPosition.position.x + callbackFrame;
    int offsetX = 0;
    int offsetY = 0;
    if (maxRange > 0) {
      long rolled = AssassinTrapSystem.chargedBoltRoll(low, 666);
      offsetX = (int) (Integer.toUnsignedLong((int) rolled) % (2 * maxRange)) - maxRange;
      rolled = AssassinTrapSystem.chargedBoltRoll((int) rolled, (int) (rolled >>> 32));
      offsetY = (int) (Integer.toUnsignedLong((int) rolled) % (2 * maxRange)) - maxRange;
      low = (int) rolled;
    }
    center.blizzardSeed = low;
    // The center's position is authoritative; avoid using a shared temporary
    // vector because child creation may synchronously publish the entity.
    Vector2 origin = new Vector2(centerPosition.position);
    origin.add(offsetX, offsetY);
    MapWrapper wrapper = centerId >= 0 && mMapWrapper.has(centerId)
        ? mMapWrapper.get(centerId) : null;
    if (wrapper != null && wrapper.map != null
        && (wrapper.map.getZone(origin) == null
            || (wrapper.map.flags(origin) & nativeMapCollisionMask(5)) != 0)) {
      log.debug("[SORCERESS_BLIZZARD] phase=strike_skip owner={} reason=collision point=({}, {})",
          center.ownerId, origin.x, origin.y);
      return;
    }
    int childId = factory.createMissile(childRow, Vector2.X, origin, center.ownerId,
        Math.max(1, center.damageLevel));
    if (childId < 0 || !mMissile.has(childId)) return;
    Missile child = mMissile.get(childId);
    child.skillId = center.skillId;
    child.damageLevel = Math.max(1, center.damageLevel);
    child.range = 0f;
    child.nativeLifetimeFrames = Missile.nativeRangeFrames(childRow, child.damageLevel);
    child.damageMultiplier = center.damageMultiplier;
    Attributes ownerAttrs = mAttributesWrapper.has(center.ownerId)
        ? mAttributesWrapper.get(center.ownerId).attrs : null;
    MissileDamageResolver.initializeSkillArea(files(),
        child, skill, ownerAttrs, child.damageLevel,
        name -> baseSkillLevel(center.ownerId, name), stateList(center.ownerId));
    log.info("[SORCERESS_BLIZZARD] phase=strike owner={} centerSkill={} child={} "
            + "missile={} point=({}, {}) radius={} interval={} lifetime={}",
        center.ownerId, center.skillId, childId, childRow.Missile, origin.x, origin.y,
        radius, Math.max(1, SkillFormula.evaluate(skill.calc2, skill, child.damageLevel)),
        child.nativeLifetimeFrames);
  }

  private void spawnFistOfHeavensBolts(
      Missile delay, Vector2 origin, int primaryTargetId) {
    if (factory == null || delay == null || delay.missile == null
        || delay.missile.HitSubMissile == null
        || delay.missile.HitSubMissile.length == 0) return;
    String name = delay.missile.HitSubMissile[0];
    Missiles.Entry boltRow = name != null ? files().Missiles.get(name) : null;
    Skills.Entry skill = delay.skillId >= 0 ? files().skills.get(delay.skillId) : null;
    if (boltRow == null || !PaladinSkills.isFistOfTheHeavens(skill)) {
      log.warn("[FIST_OF_HEAVENS] phase=split_reject owner={} missile={} skill={} reason=data",
          delay.ownerId, name, delay.skillId);
      return;
    }
    int level = Math.max(1, delay.damageLevel);
    int range = PaladinSkills.getFistOfHeavensRange(delay.missile, skill, level);
    int maximum = PaladinSkills.getFistOfHeavensBoltCount(delay.missile, skill, level);
    int auraFilter = skill.aurafilter != 0 ? skill.aurafilter : 0xA587;
    Array<Integer> targets = getEntitiesInRange(origin.x, origin.y, range);
    targets.sort((left, right) -> {
      float leftDistance = mPosition.has(left)
          ? mPosition.get(left).position.dst2(origin) : Float.MAX_VALUE;
      float rightDistance = mPosition.has(right)
          ? mPosition.get(right).position.dst2(origin) : Float.MAX_VALUE;
      int distanceOrder = Float.compare(leftDistance, rightDistance);
      return distanceOrder != 0 ? distanceOrder : Integer.compare(left, right);
    });
    Attributes ownerAttrs = mAttributesWrapper.get(delay.ownerId).attrs;
    int created = 0;
    for (int i = 0; i < targets.size && created < maximum; i++) {
      int targetId = targets.get(i);
      if (!isFistOfHeavensAuraTarget(
          delay.ownerId, targetId, origin, auraFilter)) continue;
      Vector2 direction = new Vector2(mPosition.get(targetId).position).sub(origin);
      if (direction.isZero(0.0001f)) direction.set(1f, 1f);
      int boltId = factory.createMissile(
          boltRow, direction.nor(), origin, delay.ownerId, level);
      if (boltId < 0 || !mMissile.has(boltId)) continue;
      Missile bolt = mMissile.get(boltId);
      bolt.skillId = delay.skillId;
      bolt.damageLevel = level;
      bolt.targetId = targetId;
      MissileDamageResolver.initializePaladinFistOfHeavensBolt(files(),
          bolt, skill, ownerAttrs, level,
          skillName -> baseSkillLevel(delay.ownerId, skillName));
      created++;
    }
    log.info("[FIST_OF_HEAVENS] phase=split owner={} primary={} skill={} level={} "
            + "range={} filter=0x{} maximum={} created={} missile={}",
        delay.ownerId, primaryTargetId, delay.skillId, level, range,
        Integer.toHexString(auraFilter), maximum, created, name);
  }

  private boolean isFistOfHeavensAuraTarget(
      int sourceId, int targetId, Vector2 origin, int filter) {
    if (targetId == sourceId || !mPosition.has(targetId) || !isAlive(targetId)) return false;
    boolean player = mPlayer.has(targetId);
    boolean monster = mMonster.has(targetId);
    if (!player && !monster) return false;
    if ((player && (filter & 0x0001) == 0)
        || (monster && (filter & 0x0002) == 0)) return false;
    if (monster) {
      Monster target = mMonster.get(targetId);
      if (target.monstats == null || target.monstats.npc) return false;
      if ((filter & 0x0004) != 0 && !isUndead(target)) return false;
      if ((filter & 0x4000) != 0 && target.monstats.boss) return false;
      if ((filter & 0x40000) != 0 && target.monstats.primeevil) return false;
    }
    if (mNativeUnitFlags.has(targetId)) {
      NativeUnitFlags flags = mNativeUnitFlags.get(targetId);
      if ((filter & 0x0080) != 0 && !NativeTargeting.canBeAttacked(flags)) return false;
      if ((filter & 0x0400) != 0 && !NativeTargeting.isValidCombatTarget(flags)) return false;
    }
    if ((filter & (0x0100 | 0x2000)) != 0 && isTownUnit(targetId)) return false;
    if ((filter & 0x10000) != 0 && !areAligned(sourceId, targetId)) return false;
    if ((filter & 0x8000) != 0 && !isEnemy(sourceId, targetId)) return false;
    if ((filter & 0x0200) != 0 && !hasAuraLineOfSight(sourceId, origin, targetId)) return false;
    return true;
  }

  private boolean hasAuraLineOfSight(int sourceId, Vector2 origin, int targetId) {
    Map map = null;
    if (mMapWrapper.has(sourceId)) map = mMapWrapper.get(sourceId).map;
    if (map == null && mMapWrapper.has(targetId)) map = mMapWrapper.get(targetId).map;
    if (map == null || map.getZone(origin) == null) return true;
    wallRay.set(origin, mPosition.get(targetId).position);
    return !map.castRay(wallRay, DT1.Tile.FLAG_BLOCK_JUMP, 0, wallCollision);
  }

  private boolean isTownUnit(int entityId) {
    if (!mMapWrapper.has(entityId)) return false;
    MapWrapper wrapper = mMapWrapper.get(entityId);
    return wrapper != null && wrapper.zone != null && wrapper.zone.isTown();
  }

  private static boolean isUndead(Monster monster) {
    return monster != null && monster.monstats != null
        && (monster.monstats.lUndead || monster.monstats.hUndead);
  }

  /** Native ITD excludes players, hirelings, bosses, and unique monsters. */
  private boolean isIgnoreTargetDefenseAllowed(int entityId) {
    if (mPlayer.has(entityId) || mMercenary.has(entityId)) return false;
    Monster monster = mMonster.get(entityId);
    if (monster == null) return true;
    if (MonsterRank.isUnique(monster.rank) || monster.rank == MonsterRank.BOSS) return false;
    return monster.monstats == null || !monster.monstats.boss && !monster.monstats.primeevil;
  }

  /** D2MOO SrvDo30/SrvHit53: infected units periodically pass remaining poison. */
  private void processRabiesController(
      int entityId, Missile controller, Position position, int elapsedFrames) {
    int infectedId = controller.attachedEntityId;
    if (infectedId < 0 || !world.getEntityManager().isActive(infectedId)
        || !mPosition.has(infectedId) || !isAlive(infectedId) || !mUnitStates.has(infectedId)
        || mUnitStates.get(infectedId).stateList == null
        || !mUnitStates.get(infectedId).stateList.hasState(StateId.RABIES)) {
      log.info("[DRUID_RABIES] phase=controller_remove missileId={} infected={} reason=state_missing",
          entityId, infectedId);
      world.delete(entityId);
      return;
    }

    position.invalidateNativePrecision();
    position.position.set(mPosition.get(infectedId).position);
    controller.remainingFrames -= Math.max(1, elapsedFrames);
    if (controller.remainingFrames <= 0) {
      world.delete(entityId);
      return;
    }
    // SrvHit53 only propagates an infection with at least ten frames left.
    // Clamping a shorter tail back up to ten extends the epidemic and its
    // client state overlay beyond the originating infection's deadline.
    if (controller.remainingFrames < 10) return;
    int interval = controller.missile != null && controller.missile.Param != null
        && controller.missile.Param.length > 0 && controller.missile.Param[0] > 0
        ? controller.missile.Param[0] : 5;
    if (controller.nativeFrame < controller.rabiesNextPulseFrame) return;
    controller.rabiesNextPulseFrame = controller.nativeFrame + interval;
    int radius = controller.missile != null && controller.missile.Param != null
        && controller.missile.Param.length > 1 && controller.missile.Param[1] > 0
        ? controller.missile.Param[1] : 3;
    Array<Integer> targets = getEntitiesInRange(
        position.position.x, position.position.y, radius);
    for (int i = 0; i < targets.size; i++) {
      int targetId = targets.get(i);
      if (targetId == infectedId || targetId == controller.rabiesSourceId
          || !mPosition.has(targetId) || !mUnitStates.has(targetId)
          || !mAttributesWrapper.has(targetId)
          || !isEnemy(controller.rabiesSourceId, targetId)) continue;
      UnitStates targetStates = mUnitStates.get(targetId);
      if (targetStates.stateList == null) targetStates.init(world, targetId);
      if (targetStates.stateList.hasState(StateId.RABIES)) continue;
      Attributes attrs = mAttributesWrapper.get(targetId).attrs;
      StatRef hp = attrs.get(Stat.hitpoints, StatRef.obtain());
      if (hp == null || hp.asFixed() <= 0f) continue;
      int duration = controller.remainingFrames;
      int difficulty = combatDifficulty(controller.rabiesSourceId, targetId);
      CombatSystem.CombatResult poison =
          combatSystemResolver.calculateFixedPoisonDamageSnapshot(
              attrs, mPlayer.has(targetId), controller.rabiesAttackerPlayer,
              controller.rabiesRawDamageFixed, controller.rabiesPoisonPierce,
              duration, targetStates.stateList, nativeDifficultyContext(difficulty));
      UnitState infected = targetStates.stateList.addState(
          StateId.RABIES, duration, Math.max(1, controller.damageLevel),
          controller.rabiesSourceId);
      if (infected == null) continue;
      infected.skillId = controller.skillId;
      infected.needsSync = true;
      if (poison.poisonDamagePerFrame > 0f && poison.poisonDuration > 0) {
        StatusEffectApplier.forWorld(world).applyPoison(
            targetId, poison.poisonDamagePerFrame, poison.poisonDuration,
            controller.rabiesSourceId);
      }
      spawnRabiesContagionVisual(controller, position.position,
          targetId, mPosition.get(targetId).position);
      createRabiesControllerChild(controller, targetId, duration);
      log.info("[DRUID_RABIES] phase=spread source={} from={} target={} remaining={} "
              + "rawFixed={} damagePerFrame={} poisonDuration={} pierce={} "
              + "targetPlayer={} difficulty={} radius={}", controller.rabiesSourceId,
          infectedId, targetId, duration, controller.rabiesRawDamageFixed,
          poison.poisonDamagePerFrame, poison.poisonDuration,
          controller.rabiesPoisonPierce, mPlayer.has(targetId), difficulty, radius);
    }
  }

  private void spawnRabiesContagionVisual(
      Missile controller, Vector2 origin, int targetId, Vector2 target) {
    if (factory == null || controller == null || controller.missile == null
        || controller.missile.SubMissile == null
        || controller.missile.SubMissile.length == 0) return;
    String name = controller.missile.SubMissile[0];
    Missiles.Entry row = name != null ? files().Missiles.get(name) : null;
    if (row == null) return;
    Vector2 direction = new Vector2(target).sub(origin);
    if (direction.isZero(0.0001f)) direction.set(1f, 0f);
    int id = factory.createMissile(row, direction.nor(), origin, controller.rabiesSourceId,
        Math.max(1, controller.damageLevel));
    if (id < 0 || !mMissile.has(id)) return;
    Missile visual = mMissile.get(id);
    visual.skillId = controller.skillId;
    visual.damageLevel = controller.damageLevel;
    visual.rabiesContagionVisual = true;
    visual.attachedEntityId = controller.attachedEntityId;
    visual.targetId = targetId;
    visual.homing = true;
    log.info("[DRUID_RABIES] phase=contagion_create source={} missileId={} missile={} "
            + "origin=({}, {}) target=({}, {})", controller.rabiesSourceId, id,
        row.Missile, origin.x, origin.y, target.x, target.y);
  }

  private void createRabiesControllerChild(Missile parent, int infectedId, int duration) {
    if (factory == null || parent == null || parent.missile == null || !mPosition.has(infectedId)) {
      return;
    }
    int id = factory.createMissile(parent.missile, Vector2.X,
        mPosition.get(infectedId).position, parent.rabiesSourceId,
        Math.max(1, parent.damageLevel));
    if (id < 0 || !mMissile.has(id)) return;
    Missile child = mMissile.get(id);
    child.skillId = parent.skillId;
    child.damageLevel = parent.damageLevel;
    child.attached = true;
    child.attachedEntityId = infectedId;
    child.rabiesController = true;
    child.rabiesSourceId = parent.rabiesSourceId;
    child.remainingFrames = duration;
    child.rabiesNextPulseFrame = child.nativeFrame + 1;
    child.damageMultiplier = parent.damageMultiplier;
    copyRabiesCastSnapshot(parent, child);
  }

  static void copyRabiesCastSnapshot(Missile parent, Missile child) {
    if (parent == null || child == null) return;
    child.rabiesRawDamageFixed = parent.rabiesRawDamageFixed;
    child.rabiesPoisonPierce = parent.rabiesPoisonPierce;
    child.rabiesAttackerPlayer = parent.rabiesAttackerPlayer;
  }

  /** D2MOO MISSMODE_SrvDo31: a maker reaching its path end emits two waves. */
  private void processWakeMaker(int entityId, Missile maker, Position position) {
    if (maker.wakeSpawned) return;
    float dx = maker.wakeTargetX - position.position.x;
    float dy = maker.wakeTargetY - position.position.y;
    float distance = (float) Math.sqrt(dx * dx + dy * dy);
    if (distance > 0.0001f) return;
    maker.wakeSpawned = true;
    if (factory == null || maker.missile == null
        || maker.missile.SubMissile == null || maker.missile.SubMissile.length == 0) {
      log.warn("[WAKE_OF_FIRE] phase=maker_stall missileId={} owner={} reason=missing_submissile",
          entityId, maker.ownerId);
      world.delete(entityId);
      return;
    }
    String waveName = maker.missile.SubMissile[0];
    Missiles.Entry wave = waveName != null && !waveName.isEmpty()
        ? files().Missiles.get(waveName) : null;
    if (wave == null) {
      log.warn("[WAKE_OF_FIRE] phase=maker_stall missileId={} owner={} reason=unknown_submissile name={}",
          entityId, maker.ownerId, waveName);
      world.delete(entityId);
      return;
    }
    Vector2 direction = new Vector2(maker.wakeDirectionX, maker.wakeDirectionY);
    if (direction.isZero(0.0001f)) direction.set(Vector2.Y);
    direction.nor();
    int spawned = 0;
    Skills.Entry skill = maker.skillId >= 0 ? files().skills.get(maker.skillId) : null;
    int damageOwnerId = maker.damageOwnerId >= 0 ? maker.damageOwnerId : maker.ownerId;
    Attributes ownerAttrs = damageOwnerId >= 0 && mAttributesWrapper.has(damageOwnerId)
        ? mAttributesWrapper.get(damageOwnerId).attrs : null;
    for (int sign : new int[] {1, -1}) {
      int childId = factory.createMissile(wave,
          new Vector2(direction).scl(sign), position.position, damageOwnerId,
          Math.max(1, maker.damageLevel));
      if (childId < 0 || !mMissile.has(childId)) continue;
      Missile child = mMissile.get(childId);
      child.skillId = maker.skillId;
      child.damageLevel = Math.max(1, maker.damageLevel);
      if (skill != null) {
        MissileDamageResolver.initializeSkill(files(), child, skill, ownerAttrs, child.damageLevel,
            name -> baseSkillLevel(damageOwnerId, name));
      }
      spawned++;
    }
    log.info("[WAKE_OF_FIRE] phase=wave_spawn maker={} owner={} wave={} origin=({}, {}) "
            + "directions=2 spawned={} skill={}",
        entityId, damageOwnerId, wave.Missile, position.position.x, position.position.y,
        spawned, maker.skillId);
    world.delete(entityId);
  }

  /**
   * D2MOO keeps missile events authoritative even outside client sight, but
   * UNITS_GetRoom follows every room crossing. Town entry removes missiles
   * whose Missiles.txt Town flag is not set (MISSMODE_SrvDo02).
   */
  private boolean updateNativeRoom(int entityId, Missile missile, Position position) {
    if (!mMapWrapper.has(entityId)) return true;
    MapWrapper wrapper = mMapWrapper.get(entityId);
    Map map = wrapper.map;
    if (map == null) return true;

    Map.Zone zone = wrapper.zone;
    Map.RoomEx room = zone != null
        ? zone.findRoomEx(position.position.x, position.position.y) : null;
    if (room == null) {
      zone = map.getZone(position.position);
      room = zone != null ? zone.findRoomEx(position.position.x, position.position.y) : null;
      wrapper.zone = zone;
    }
    int nextRoomId = room != null ? room.id : -1;
    if (nextRoomId != missile.roomId) {
      log.debug("[MISSILE_ROOM] missileId={} missile={} level={} fromRoom={} toRoom={} pos=({}, {})",
          entityId, missile.missile != null ? missile.missile.Missile : "unknown",
          zone != null && zone.level != null ? zone.level.Id : -1,
          missile.roomId, nextRoomId, position.position.x, position.position.y);
      missile.roomId = nextRoomId;
    }
    if (zone != null && zone.isTown() && missile.missile != null && !missile.missile.Town) {
      log.debug("[MISSILE_ROOM] missileId={} missile={} level={} room={} action=remove_town",
          entityId, missile.missile.Missile,
          zone.level != null ? zone.level.Id : -1, missile.roomId);
      world.delete(entityId);
      return false;
    }
    return true;
  }

  /**
   * D2MOO's {@code MISSMODE_HandleMissileCollision} tests the movement path
   * against the collision mask selected by {@code CollideType}.  The old
   * implementation only checked units, allowing arrows and fireballs to pass
   * through missile barriers and walls.  Keep this check before unit broad
   * phase so a barrier hit cannot also damage a unit behind it.
   */
  private boolean checkNativeMapCollision(int entityId, Missile missile,
      Vector2 from, Vector2 to) {
    if (missile == null || missile.missile == null || from == null || to == null
        || from.epsilonEquals(to, 0.0001f)) return false;
    MapWrapper wrapper = mMapWrapper.has(entityId) ? mMapWrapper.get(entityId) : null;
    Map map = wrapper != null ? wrapper.map : null;
    if (map == null || map.getZone(from) == null) return false;

    int mask = nativeMapCollisionMask(missile.missile.CollideType);
    if (mask == 0) return false;
    wallRay.set(from, to);
    if (!map.castRay(wallRay, mask, 0, wallCollision)) return false;

    Vector2 impact = wallCollision.point;
    if (impact != null && !impact.isZero(0.0001f)) {
      // Raycast points are already in world subtiles.  Keep the missile on
      // the impact edge for the explosion callback and diagnostics.
      mPosition.get(entityId).invalidateNativePrecision();
      mPosition.get(entityId).position.set(impact);
    }
    log.debug("[MISSILE_MAP_HIT] missileId={} missile={} owner={} collideType={} "
            + "mask=0x{} from=({}, {}) to=({}, {}) impact=({}, {}) canDestroy={} "
            + "collideKill={}",
        entityId, missile.missile.Missile, missile.ownerId,
        missile.missile.CollideType, Integer.toHexString(mask), from.x, from.y,
        to.x, to.y, impact != null ? impact.x : to.x, impact != null ? impact.y : to.y,
        missile.missile.CanDestroy, missile.missile.CollideKill);
    Vector2 impactPosition = impact != null && !impact.isZero(0.0001f) ? impact : to;
    emitImpactPresentation(entityId, missile, Engine.INVALID_ENTITY, impactPosition);
    triggerNativeNullHit(entityId, missile, impactPosition);
    if (missile.missile.pSrvHitFunc != 4) {
      spawnNativeMapExplosion(entityId, missile, Engine.INVALID_ENTITY, impactPosition);
    }
    // Native SrvDmgHitHandler is invoked with a null target for barrier/wall
    // collisions.  It consumes the travelling missile even when CollideKill
    // is clear; CollideKill controls unit-hit persistence, not map barriers.
    world.delete(entityId);
    return true;
  }

  /** Maps Missiles.txt CollideType to the low DT1 collision bits. */
  static int nativeMapCollisionMask(int collideType) {
    switch (collideType) {
      case 1: // player + missile barrier
      case 2: // monster + missile barrier
      case 3: // player/monster + missile barrier
      case 5: // monster + missile barrier
      case 6: // missile barrier only
        return DT1.Tile.FLAG_BLOCK_JUMP;
      case 8: // player/monster + missile barrier + wall
        return DT1.Tile.FLAG_BLOCK_JUMP | DT1.Tile.FLAG_BLOCK_WALK;
      default:
        // 0/4 are no-collision modes; 7 collides with other missiles only.
        return 0;
    }
  }
  
  /**
   * 检查碰撞
   */
  private void checkCollisions(int missileId, Missile missile, Position missilePos, Vector2 lastPos) {
    int ownerId = missileCombatOwnerId(missile);
    if (ownerId < 0) {
      log.debug("Missile {} has no owner (ownerId={}), skipping collision check", missileId, missile.ownerId);
      return; // 无拥有者，跳过碰撞检测
    }
    
    // 获取导弹当前位置
    Vector2 currentPos = missilePos.position;
    boolean areaEffect = isNativeAreaEffect(missile) || missile.persistent;
    log.trace("Missile {} checking collisions at ({}, {}), ownerId={}", missileId, currentPos.x, currentPos.y, missile.ownerId);
    
    // 检查与玩家的碰撞
    // 使用 ECS 查询找到玩家实体
    com.artemis.AspectSubscriptionManager subscriptionManager = world.getAspectSubscriptionManager();
    com.artemis.EntitySubscription playerSubscription = subscriptionManager.get(Aspect.all(Player.class, Position.class));
    IntBag playerEntities = playerSubscription.getEntities();
    
    for (int i = 0; i < playerEntities.size(); i++) {
      int playerId = playerEntities.get(i);
      if (playerId == ownerId) {
        log.trace("Missile {} skipping owner {}", missileId, playerId);
        continue; // 跳过拥有者
      }
      Position playerPos = mPosition.get(playerId);
      float distance = currentPos.dst(playerPos.position);
      log.trace("Missile {} checking player {} at distance {}", missileId, playerId, distance);
      if (checkCollisionWithEntity(missileId, missile, lastPos, currentPos, playerId, playerPos)) {
        if (!areaEffect) return; // 普通导弹命中后销毁；爆炸会遍历完整半径
      }
    }
    
    // 检查与所有怪物的碰撞
    // 注意：这里简化处理，实际应该使用空间分区或更高效的查询
    // 为了性能，可以限制检查范围（例如只检查附近的怪物）
    // Include the whole swept segment in the broad-phase query. Without this,
    // a fast missile can pass a target between ticks while the target is no
    // longer within the radius of the missile's end point.
    // The broad phase only decides which entities need an exact swept test.
    // Keep a conservative maximum unit radius here so a large monster is not
    // skipped, but do not use this value as the actual hit radius.  The old
    // code used 2.0f for both phases, which made every arrow hit small units
    // almost one tile before reaching them.
    float checkRadius = (areaEffect ? nativeAreaRadius(missile) : maximumUnitCollisionRadius())
        + currentPos.dst(lastPos);
    Array<Integer> nearbyEntities = getEntitiesInRange(currentPos.x, currentPos.y, checkRadius);
    
    for (int i = 0; i < nearbyEntities.size; i++) {
      int targetId = nearbyEntities.get(i);
      if (targetId == missileId || targetId == ownerId) {
        continue; // 跳过自己和自己
      }
      
      if (mMonster.has(targetId) && mPosition.has(targetId)) {
        if (mNativeUnitFlags.has(targetId)
            && !NativeTargeting.isValidCombatTarget(mNativeUnitFlags.get(targetId))) {
          continue;
        }
        Position targetPos = mPosition.get(targetId);
        if (checkCollisionWithEntity(missileId, missile, lastPos, currentPos, targetId, targetPos)) {
          if (!areaEffect) return; // 爆炸子导弹必须命中范围内的每个敌人
        }
      }
    }
    checkMissileDestruction(missileId, missile, lastPos, currentPos);
    if (areaEffect && !missile.persistent && collidesKill(missile)) world.delete(missileId);
  }

  /** D2MOO CollideType 7: missiles marked CanDestroy are valid targets. */
  private void checkMissileDestruction(int missileId, Missile source,
      Vector2 previousPos, Vector2 currentPos) {
    if (source == null || source.missile == null || source.missile.CollideType != 7) return;
    com.artemis.AspectSubscriptionManager subscriptions = world.getAspectSubscriptionManager();
    com.artemis.EntitySubscription missiles = subscriptions.get(
        Aspect.all(Missile.class, Position.class, Velocity.class));
    IntBag entities = missiles.getEntities();
    for (int i = 0; i < entities.size(); i++) {
      int targetId = entities.get(i);
      if (targetId == missileId || !mMissile.has(targetId) || !mPosition.has(targetId)) continue;
      Missile target = mMissile.get(targetId);
      if (!target.authoritative || target.missile == null || !target.missile.CanDestroy) continue;
      float distance = distanceToSegment(mPosition.get(targetId).position, previousPos, currentPos);
      if (distance > 2.0f) continue;
      log.info("[MISSILE_DESTROY] source={} target={} sourceMissile={} targetMissile={} distance={}",
          missileId, targetId, source.missile.Missile, target.missile.Missile, distance);
      world.delete(targetId);
      if (collidesKill(source)) {
        world.delete(missileId);
        return;
      }
    }
  }
  
  /**
   * 检查与特定实体的碰撞
   * @return true 如果发生碰撞并处理了伤害
   */
  private boolean checkCollisionWithEntity(int missileId, Missile missile, Vector2 previousPos, Vector2 missilePos,
      int targetId, Position targetPos) {
    return checkCollisionWithEntity(missileId, missile, previousPos, missilePos,
        targetId, targetPos, -1f, false);
  }

  /**
   * Resolves one collision, optionally using a forced radius for native hit
   * callbacks such as Immolation Arrow's immediate impact area. Suppressed
   * side effects retain the source damage packet while avoiding duplicate
   * impact visuals, hit callbacks, and projectile deletion.
   */
  private boolean checkCollisionWithEntity(int missileId, Missile missile,
      Vector2 previousPos, Vector2 missilePos, int targetId, Position targetPos,
      float forcedRadius, boolean suppressSideEffects) {
    return checkCollisionWithEntity(missileId, missile, previousPos, missilePos,
        targetId, targetPos, forcedRadius, suppressSideEffects, null);
  }

  private boolean checkCollisionWithEntity(int missileId, Missile missile,
      Vector2 previousPos, Vector2 missilePos, int targetId, Position targetPos,
      float forcedRadius, boolean suppressSideEffects, AreaDamagePacket areaPacket) {
    // Use swept segment collision so fast missiles cannot jump over a target.
    float distance = distanceToSegment(targetPos.position, previousPos, missilePos);
    // A travelling missile may use SrvHit01/SrvHit14 to create an explosion
    // while still retaining the native area-processing path after contact.
    // The explosion radius belongs to the child effect, not to the parent
    // projectile's first contact test.
    boolean travellingExplosion = missile != null && missile.missile != null
        && hasMissileName(missile.missile.ExplosionMissile);
    float collisionRadius = forcedRadius >= 0f ? forcedRadius
        : (isNativeAreaEffect(missile) && !travellingExplosion
            ? nativeAreaRadius(missile) : unitCollisionRadius(targetId));

    // Debug log disabled to reduce noise
    // log.debug("Missile {} checking collision with {}: distance={}, radius={}, missilePos=({}, {}), targetPos=({}, {})", 
    //     missileId, targetId, distance, collisionRadius, 
    //     missilePos.x, missilePos.y, targetPos.position.x, targetPos.position.y);
    
    if (distance <= collisionRadius) {
      int hitFunction = missile.missile != null ? missile.missile.pSrvHitFunc : 0;
      // D2MOO MISSMODE_SrvHit36_MissileInAir and SrvHit03_BombOnGround
      // deliberately ignore unit contacts.  The air row only creates its
      // ground child on a null/map hit, while the ground row resolves its
      // radius damage from the null-target expiry path below.  Keep the
      // ordinary unit path fail-closed; the explicit AoE pass uses suppressed
      // side effects so it can reuse the authoritative damage packet.
      if (hitFunction == 36 || (hitFunction == 3 || hitFunction == 48) && !suppressSideEffects) {
        return false;
      }
      if (hitFunction == 50) {
        // D2MOO MISSMODE_SrvHit50_PlagueVinesTrail is a timing gate only.
        // It accepts contacts during the first HitDelay frames and rejects
        // later contacts; it does not deal damage or apply the Vine Attack
        // SrvHit16 slow state.
        if (!plagueVinesTrailAllowsHit(missile)) return false;
        return false;
      }
      if (hitFunction == 16) {
        if (!claimTargetHit(missile, targetId, targetHitStates(missile, targetId))) {
          return false;
        }
        applyVineTrailState(missile, targetId);
        if (!missile.attached && collidesKill(missile)) world.delete(missileId);
        return true;
      }
      if (hitFunction == 17 || hitFunction == 18 || hitFunction == 21) {
        // War Cry/Howl/Shout waves resolve their native hit function before
        // entering the ordinary damage path. They still consume the source
        // row's HitSound/CltHitSubMissile presentation at the contact point.
        emitImpactPresentation(missileId, missile, targetId, missilePos);
        handleWarCryCollision(missileId, missile, targetId, hitFunction);
        // Howl and shout waves have CollideKill=0 and continue through the
        // whole ring. They are state carriers, never ordinary damage packets.
        return false;
      }
      if (hitFunction == 7) {
        if (canHolyBoltHeal(missile, targetId)) {
          if (!claimTargetHit(missile, targetId, targetHitStates(missile, targetId))) {
            return false;
          }
          emitImpactPresentation(missileId, missile, targetId, missilePos,
              missile.missile.ProgOverlay);
          healHolyBoltTarget(missileId, missile, targetId);
          if (!missile.persistent && collidesKill(missile)) world.delete(missileId);
          return true;
        }
        if (!holyBoltCanDamage(missile, targetId)) return false;
      }
      // 检查是否是敌人
      int ownerId = missileCombatOwnerId(missile);
      if (!isEnemy(ownerId, targetId)) {
        return false;
      }
      // D2MOO's SrvHit10 returns the special "wrong target" result when a
      // Guided Arrow crosses a different hostile unit.  Do not let the
      // generic swept collision path turn that incidental contact into a
      // damage packet; a ground-fired arrow may still acquire a target later.
      if (!guidedTargetMatches(missile, targetId)) {
        log.debug("[GUIDED_ARROW] phase=skip_wrong_target missileId={} owner={} "
                + "lockedTarget={} contactTarget={}",
            missileId, missile.ownerId, missile.targetId, targetId);
        return false;
      }
      if (mNativeUnitFlags.has(targetId)
          && !NativeTargeting.isValidCombatTarget(mNativeUnitFlags.get(targetId))) {
        log.debug("[MISSILE_HIT] phase=skip_native_target missileId={} owner={} target={} flags=0x{}",
            missileId, missile.ownerId, targetId,
            Integer.toHexString(mNativeUnitFlags.get(targetId).flags()));
        return false;
      }
      if (missile.rabiesContagionVisual && targetId != missile.targetId) {
        return false;
      }
      if (missile.rabiesContagionVisual) {
        log.info("[DRUID_RABIES] phase=contagion_arrive source={} missileId={} target={}",
            missile.ownerId, missileId, targetId);
        world.delete(missileId);
        return true;
      }

      // D2MOO's unit-find callbacks reject dead/non-attackable units before
      // MISSMODE_SrvDmgHitHandler is entered.  A corpse can remain in the ECS
      // briefly while its death animation and rewards are processed; it must
      // not claim the projectile's hit set or consume Pierce.  In particular,
      // a piercing Amazon arrow must continue through such a corpse toward the
      // next live target.
      if (mAttributesWrapper.has(targetId) && !isAlive(targetId)) {
        log.info("[MISSILE_HIT] phase=skip_dead_target missileId={} owner={} target={}",
            missileId, missile.ownerId, targetId);
        return false;
      }
      // Frozen Orb's SrvHit29 returns 2 while CurrentFrame != 0: no burst
      // or destruction on a live unit. Its root has no direct damage packet.
      if (missile.missile != null && missile.missile.pSrvHitFunc == 29) return false;
      if (!suppressSideEffects && NativeMoltenBoulder.isRolling(missile.missile)
          && NativeMoltenBoulder.burstsOnTarget(mPlayer.has(targetId),
              mMonster.has(targetId) ? mMonster.get(targetId).monstats2 : null)) {
        burstMoltenBoulder(missileId, missile, missilePos, targetId);
        emitImpactPresentation(missileId, missile, targetId, missilePos);
        world.delete(missileId);
        return true;
      }
      // SrvDo27 calls SKILLS_ApplyAreaDamage directly, independently of the
      // travelling tornado's SrvDmgHitHandler NextHit/NextDelay lookup.
      boolean independentArea = suppressSideEffects && missile.missile != null
          && (missile.missile.pSrvDoFunc == 27 || NativeMoltenBoulder.isRolling(missile.missile));
      if (!independentArea
          && !claimTargetHit(missile, targetId, targetHitStates(missile, targetId))) return false;
      // Impact presentation is independent from damage.  A blocked, absorbed,
      // or zero-damage hit still consumes the native HitSound/CltHitSubMissile
      // definition exactly once for this projectile/target pair.
      if (!suppressSideEffects && !NativeMoltenBoulder.isRolling(missile.missile)) {
        emitImpactPresentation(missileId, missile, targetId, missilePos);
      }
      if (!suppressSideEffects && hitFunction == 19) {
        applyFingerMageCurse(missile, targetId);
      }

      // MISSMODE_SrvHit13_GlacialSpike_HellMeteorDown applies the same
      // packet to every hostile unit in its impact radius.  The travelling
      // missile itself still owns the first contact, so fan out only to the
      // other candidates here; the ordinary path below resolves targetId.
      if (!suppressSideEffects && missile.missile != null
          && missile.missile.pSrvHitFunc == 13) {
        resolveGlacialSpikeAreaDamage(missileId, missile, missilePos, targetId);
      }

      if (mMercenary.has(ownerId)) mercenaryCollisionCount++;

      log.info("[MISSILE_HIT] phase=collision missileId={} missile={} owner={} target={} "
              + "distance={} radius={} position=({}, {}) traveled={} range={}",
          missileId, missile.missile != null ? missile.missile.Missile : "unknown",
          missile.ownerId, targetId, distance, collisionRadius,
          missilePos.x, missilePos.y, missile.distanceTraveled, missile.range);

      if (!suppressSideEffects && missile.missile != null && missile.missile.pSrvHitFunc == 4) {
        // SrvHit04 (Amazon magic/elemental arrow family) may describe the
        // impact effect in either HitSubMissile or ExplosionMissile depending
        // on the 1.10 data pack.  The old path only consulted HitSubMissile,
        // which made Magic Arrow show its burst on map barriers (the generic
        // map-explosion path) but not when it struck a monster.
        int spawned = spawnAmazonExplosion(missile, missilePos, targetId);
        if (spawned == 0) {
          spawnNativeMapExplosion(missileId, missile, targetId, missilePos);
        }
      } else if (!suppressSideEffects && missile.missile != null
          && !missile.fistOfHeavensDelay
          // Bone Spear's native unit-hit path renders CltHitSubMissile=teethexplode.
          // The separate ExplosionMissile=bonespearexplode is not created on
          // unit contact in the controlled 1.10f capture; keep its map-hit path.
          && !com.riiablo.engine.server.missile.NativeBoneSpearMotion.handles(missile.missile)
          && (missile.missile.Explosion != 0
              || hasMissileName(missile.missile.ExplosionMissile))) {
        // Rows that do not use SrvHit04 still route their unit impact through
        // the native explosion fields.  Keep this in the unit-hit path so the
        // visual is emitted for monster/player impacts as well as walls.
        spawnNativeMapExplosion(missileId, missile, targetId, missilePos);
      }
      if (!suppressSideEffects && missile.missile != null && missile.missile.pSrvHitFunc == 1) {
        // SrvHit01 applies its area packet in the current hit callback. The
        // direct target is already claimed and gets the same packet below;
        // the ExplosionMissile is presentation, not next-tick damage work.
        resolveNativeExplosionDamage(missileId, missile, missilePos);
      }
      if (missile.missile != null && missile.missile.pSrvHitFunc == 9
          && !missile.hitFunctionTriggered) {
        missile.hitFunctionTriggered = true;
        spawnImmolationFire(missileId, missile, missilePos);
        resolveImmolationArrowAreaDamage(missileId, missile, missilePos);
      }
      if (!suppressSideEffects && missile.missile != null && missile.missile.pSrvHitFunc == 2) {
        if (!missile.hitFunctionTriggered) {
          missile.hitFunctionTriggered = true;
          spawnPoisonCloudHitSubmissiles(missile, targetPos.position);
        }
      }

      if (!suppressSideEffects && missile.missile != null && missile.missile.pSrvHitFunc == 20) {
        spawnLightningFuryBolts(missile, missilePos, targetId);
      }

      if (!suppressSideEffects && missile.missile != null && missile.missile.pSrvHitFunc == 14
          && !missile.hitFunctionTriggered) {
        missile.hitFunctionTriggered = true;
        spawnRoyalStrikeMeteorFire(missile, missilePos);
      }

      if (!mAttributesWrapper.has(ownerId) || !mAttributesWrapper.has(targetId)) {
        log.warn("Missile {} collided with entity {} without complete combat attributes", missileId, targetId);
        if (!suppressSideEffects && !missile.attached) world.delete(missileId);
        return true;
      }

      Attributes ownerAttrs = mAttributesWrapper.get(ownerId).attrs;
      ensureFreezeChildSnapshot(missile, ownerAttrs);
      Attributes targetAttrs = mAttributesWrapper.get(targetId).attrs;
      Attributes attackAttrs = areaPacket != null ? areaPacket.damage
          : missile.damageSnapshot ? missile.damage : ownerAttrs;
      StatRef targetHitpoints = targetAttrs.get(Stat.hitpoints, StatRef.obtain());
      if (targetHitpoints == null || targetHitpoints.asFixed() <= 0f) {
        // A dead entity may remain in the ECS until its death animation and
        // reward processing finish.  Do not resolve additional missiles
        // against it, otherwise one cast can award experience repeatedly.
        log.info("[MISSILE_HIT] phase=skip_dead missileId={} owner={} target={} targetHp={}",
            missileId, missile.ownerId, targetId,
            targetHitpoints != null ? targetHitpoints.asFixed() : 0f);
        // SrvHit04's cold child can kill this target before the arrow's
        // weapon packet. Do not dispatch a second death or lose Pierce.
        if (!suppressSideEffects && consumePierce(missile)) return true;
        if (!suppressSideEffects && !missile.attached) world.delete(missileId);
        return true;
      }
      if (missile.fixedPoisonRate) {
        resolveFixedPoisonCloud(missileId, missile, targetId, targetAttrs);
        return true;
      }
      if (missile.fixedElementalRate) {
        resolveFixedElementalRate(missileId, missile, targetId, targetAttrs);
        return true;
      }
      log.info("[MISSILE_HIT] phase=stats missileId={} owner={} target={} "
              + "snapshot={} toHit={} throwMin={} throwMax={} weaponMin={} weaponMax={} "
              + "attackRating={} profileMin={} profileMax={} profileAr={} "
              + "fire={}..{} lightning={}..{} cold={}..{} poison={}..{} magic={}..{} "
              + "targetDefense={} targetHp={}",
          missileId, missile.ownerId, targetId,
          missile.damageSnapshot,
          missile.missile != null && missile.missile.ToHit,
          statInt(ownerAttrs, Stat.item_throw_mindamage),
          statInt(ownerAttrs, Stat.item_throw_maxdamage),
          statInt(ownerAttrs, Stat.mindamage), statInt(ownerAttrs, Stat.maxdamage),
          statInt(ownerAttrs, Stat.tohit),
          missile.attackMinDamage, missile.attackMaxDamage, missile.attackRating,
          statInt(attackAttrs, Stat.firemindam), statInt(attackAttrs, Stat.firemaxdam),
          statInt(attackAttrs, Stat.lightmindam), statInt(attackAttrs, Stat.lightmaxdam),
          statInt(attackAttrs, Stat.coldmindam), statInt(attackAttrs, Stat.coldmaxdam),
          statInt(attackAttrs, Stat.poisonmindam), statInt(attackAttrs, Stat.poisonmaxdam),
          statInt(attackAttrs, Stat.magicmindam), statInt(attackAttrs, Stat.magicmaxdam),
          statInt(targetAttrs, Stat.armorclass),
          targetHitpoints.asFixed());
      int minOverride = missile.damageSnapshot ? 0 : missile.attackMinDamage;
      int maxOverride = missile.damageSnapshot ? 0 : missile.attackMaxDamage;
      int arOverride = missile.damageSnapshot ? 0 : missile.attackRating;
      boolean alwaysHit = areaPacket != null || missile.damageSnapshot && missile.missile != null
          && !missile.missile.ToHit && !missile.usesAttackRating;
      boolean ignoreTargetDefenseAllowed = isIgnoreTargetDefenseAllowed(targetId);
      if (mPlayer.has(targetId)) {
        boolean running = mCofReference.has(targetId)
            && mCofReference.get(targetId).mode == Engine.Player.MODE_RN;
        targetAttrs.setCombatRunning(running);
      }
      // Factory-audited ordinary missiles own their combat stream. Keep legacy
      // skill/special policies on their existing schedule until audited too.
      // Original 1.10f Fire Bolt capture: MISSMODE rolls the missile's own
      // two-word seed in 8.8, independently of the compatibility combat RNG.
      boolean nativeFireBolt = mPlayer.has(ownerId) && missile.damageSnapshot
          && missile.skillId == com.riiablo.engine.server.skill.SkillId.FIRE_BOLT;
      NativeUnitRandom impactRng = areaPacket != null || nativeFireBolt || missile.nativePhysical != null && missile.nativePhysical.criticalCaptured
          && (missile.ordinaryWeaponSnapshot || !mPlayer.has(ownerId) && !mMercenary.has(ownerId))
          ? NativeUnitRandom.missile(missile, serverContext == null ? 0 : serverContext.gameSeed(), missileId) : null;
      final Monster impactOwner = impactRng != null && !missile.ordinaryWeaponSnapshot
          && mMonster.has(ownerId) ? mMonster.get(ownerId) : null;
      final NativeUnitRandom ownerRng = missile.ordinaryWeaponSnapshot
          ? NativeUnitRandom.unit(world, serverContext == null ? 0 : serverContext.gameSeed(), ownerId)
          : impactOwner == null ? null : NativeUnitRandom.monster(impactOwner,
              serverContext == null ? 0 : serverContext.gameSeed(), ownerId);
      CombatSystem impactCombat = impactRng == null ? combatSystemResolver
          : new CombatSystem(impactRng, NativeUnitRandom.unit(world,
              serverContext == null ? 0 : serverContext.gameSeed(), targetId),
              ownerRng == null ? impactRng : ownerRng,
              () -> impactOwner != null && impactOwner.monstats != null
                  && impactOwner.monstats.Crit > 0 && ownerRng.nextInt(100) < impactOwner.monstats.Crit);
      com.riiablo.engine.server.combat.NativeMissilePhysicalDamage impactPhysical = missile.nativePhysical;
      CombatSystem.CombatResult combat = impactCombat.calculateAttackAtDifficulty(
          attackAttrs,
          targetAttrs,
          mPlayer.has(ownerId),
          mPlayer.has(targetId),
          true,
          minOverride,
          maxOverride,
          arOverride,
          alwaysHit,
          null, null, 0, 0,
          areaPacket != null || missile.ordinaryWeaponSnapshot ? null : stateList(ownerId), stateList(targetId), isEntityMoving(targetId),
          areaPacket != null || missile.ordinaryWeaponSnapshot ? null : missileMastery(missile), nativeDifficultyContext(combatDifficulty(ownerId, targetId)),
          blessedHammerTargetBonusPercent(
              missile, mMonster.has(targetId) ? mMonster.get(targetId) : null),
          mMonster.has(targetId) && mMonster.get(targetId).monstats != null
              && mMonster.get(targetId).monstats.demon,
          mMonster.has(targetId) && isUndead(mMonster.get(targetId)),
          ignoreTargetDefenseAllowed,
          nativeFireBolt || missile.skillId == com.riiablo.engine.server.skill.SkillId.NOVA,
          areaPacket != null ? areaPacket.physical
              : missile.ordinaryWeaponSnapshot || !mPlayer.has(ownerId) && !mMercenary.has(ownerId) ? impactPhysical : null,
          areaPacket != null ? areaPacket.elemental
              : missile.ordinaryWeaponSnapshot || !mPlayer.has(ownerId) && !mMercenary.has(ownerId) ? missile.nativeElemental : null);
      if (impactRng != null) missile.rngState = impactRng.state();
      boolean damageHit = combat.hit && !combat.blocked;
      if (damageHit) {
        headlessPierceLastHitMissile = missileId;
        headlessPierceLastHitTarget = targetId;
        headlessPierceLastHitOwner = missile.ownerId;
        headlessPierceLastHitSkill = missile.skillId;
        headlessPierceLastHitSetSize = missile.hitTargets.size;
        headlessPierceLastHitWasEnabled = missile.pierceEnabled;
        headlessPierceLastHitRemaining = missile.pierceRemaining;
      }
      if (damageHit && missile.hitTargets.size >= 2) {
        int firstTarget = Engine.INVALID_ENTITY;
        for (com.badlogic.gdx.utils.IntSet.IntSetIterator it = missile.hitTargets.iterator();
            it.hasNext;) {
          int candidate = it.next();
          if (candidate != targetId) {
            firstTarget = candidate;
            break;
          }
        }
        if (firstTarget != Engine.INVALID_ENTITY) {
          headlessPierceOwner = missile.ownerId;
          headlessPierceSkill = missile.skillId;
          headlessPierceMissile = missileId;
          headlessPierceFirstTarget = firstTarget;
          headlessPierceSecondTarget = targetId;
          headlessPiercePairWasEnabled = missile.pierceEnabled;
          headlessPiercePairCount++;
        }
      }
      if (!combat.hit) {
        log.info("[MISSILE_HIT] phase=result missileId={} owner={} target={} result=miss "
                + "attackerLevel={} monsterLevel={} attackRating={} targetDefense={} "
                + "chance={} roll={} damage=0",
            missileId, missile.ownerId, targetId,
            statInt(attackAttrs, Stat.level), statInt(targetAttrs, Stat.level),
            combat.attackRating, combat.targetDefense, combat.hitChance, combat.hitRoll);
        log.debug("Missile {} ranged miss on {} (owner={}, hitChance={}%)",
            missileId, targetId, missile.ownerId, combat.hitChance);
      } else if (combat.blocked) {
        log.info("[MISSILE_HIT] phase=result missileId={} owner={} target={} result=blocked "
                + "attackerLevel={} monsterLevel={} attackRating={} targetDefense={} "
                + "chance={} roll={} damage=0",
            missileId, missile.ownerId, targetId,
            statInt(attackAttrs, Stat.level), statInt(targetAttrs, Stat.level),
            combat.attackRating, combat.targetDefense, combat.hitChance, combat.hitRoll);
        log.debug("Missile {} attack blocked by {} (owner={})", missileId, targetId, missile.ownerId);
        queueHitReaction(targetId, combat);
      } else {
        // MISSMODE_FillDamageParams reads launch-owned drain fields directly:
        // these are raw packet values, not percentages or new impact-time rolls.
        if (missile.damageSnapshot && mMonster.has(ownerId) && !mMercenary.has(ownerId)
            && !mPlayer.has(ownerId)) {
          combat.fixedMonsterDrain = true;
          combat.lifeDrainFixed = Math.max(0, missile.damage.getValue(Stat.lifedrainmindam, 0));
          combat.manaDrainFixed = Math.max(0, missile.damage.getValue(Stat.manadrainmindam, 0));
          combat.staminaDrainFixed = Math.max(0, missile.damage.getValue(Stat.stamdrainmindam, 0));
        }
        float damage = combat.totalDamageHp() * Math.max(0.01f, missile.damageMultiplier);
        log.info("[MISSILE_HIT] phase=result missileId={} owner={} target={} result=hit "
                + "attackerLevel={} monsterLevel={} attackRating={} targetDefense={} "
                + "chance={} roll={} "
                + "physical={} fire={} lightning={} cold={} poison={} total={} "
                + "critical={} deadly={} crushing={}",
            missileId, missile.ownerId, targetId,
            statInt(attackAttrs, Stat.level), statInt(targetAttrs, Stat.level),
            combat.attackRating, combat.targetDefense, combat.hitChance, combat.hitRoll,
            combat.physicalDamageHp(),
            combat.elementalDamageHp(CombatSystem.DAMAGE_FIRE),
            combat.elementalDamageHp(CombatSystem.DAMAGE_LIGHTNING),
            combat.elementalDamageHp(CombatSystem.DAMAGE_COLD),
            combat.elementalDamageHp(CombatSystem.DAMAGE_POISON),
            damage, combat.critical, combat.deadlyStrike,
            combat.crushingBlow);
        // Native cold/freeze callbacks run as part of the impact packet,
        // before life is reduced and before the lethal DeathEvent is emitted.
        // This lets deadCol monsters retain SHATTER for the death-mode choice.
        // It also preserves poison/cold application for packets whose
        // immediate damage is zero.
        applyCombatStates(missile, targetId, combat);
        if ((damage > 0 || combat.absorbedLife > 0 || combat.hasResourceDrain())
            && mAttributesWrapper.has(targetId)) {
          log.info("Missile {} hits {} for {} damage (ownerId={}, critical={}, deadly={})",
              missileId, targetId, damage, missile.ownerId, combat.critical, combat.deadlyStrike);
          // 使用 get(stat, dst) 接口避免重用问题
          StatRef hitpoints = targetAttrs.get(Stat.hitpoints, StatRef.obtain());
          if (hitpoints == null) {
            log.warn("{} has no hitpoints stat", targetId);
            return true; // 返回 true 表示已处理（虽然无法造成伤害）
          }
          String hitSound = missile.impactSound != null ? missile.impactSound
              : missile.missile != null ? missile.missile.HitSound : null;
          log.info("[MISSILE_SOUND] phase=hit missileId={} missile={} target={} hitSound={} playedBy=DamageHandler",
              missileId,
              missile.missile != null ? missile.missile.Missile : "unknown",
              targetId,
              hitSound == null ? "" : hitSound);
          DamageEvent event = DamageEvent.obtainMissile(
              missile.ownerId, targetId, damage,
              combat.physicalDamageHp() * Math.max(0.01f, missile.damageMultiplier), hitSound,
              combat)
              .withElementalDamage(combat, Math.max(0.01f, missile.damageMultiplier))
              .suppressElementalPresentation(hasNativeElementalPresentation(missile))
              .withReturnFire(missile.missile != null && missile.missile.ReturnFire);
          event.missileId = missileId;
          event.suppressLeech = !missile.damageSnapshot;
          event.snapshotLifeLeechPercent = Math.max(0,
              missile.damage.getValue(Stat.lifedrainmindam, 0));
          event.snapshotManaLeechPercent = Math.max(0,
              missile.damage.getValue(Stat.manadrainmindam, 0));
          DamageSettlement.prepare(world, event);
          float appliedDamage = Math.max(0f, event.damage);
          boolean mercenaryDamage = appliedDamage > 0f && mMercenary.has(ownerId);
          if (mercenaryDamage) {
            mercenaryDamageCount++;
            mercenaryLastDamageTarget = targetId;
            mercenaryLastDamageBefore = hitpoints.asFixed();
          }
          float lifeBeforeDamage = hitpoints.asFixed();
          DamageSettlement.commit(world, event, true);
          float hpAfter = hitpoints.asFixed();
          // SUNITDMG snaps a positive-damage survivor below 256 fixed units
          // to zero. A canceled damage event must not kill a fractional-HP unit.
          if (hpAfter < 0f || (appliedDamage > 0f && hpAfter < 1f)) {
            hitpoints.set(0);
            hpAfter = 0;
          }
          if (hpAfter > 0f) queueMissileHitReaction(targetId, missile);
          if (mercenaryDamage) mercenaryLastDamageAfter = hpAfter;
          log.info("[MISSILE_HIT] phase=impact missileId={} owner={} target={} "
                  + "damageBefore={} damageAfter={} appliedDamage={} total={} "
                  + "attackerLevel={} monsterLevel={} attackRating={} targetDefense={} "
                  + "chance={} roll={}",
              missileId, missile.ownerId, targetId, lifeBeforeDamage,
              hpAfter, appliedDamage, combat.totalDamageHp(),
              statInt(attackAttrs, Stat.level), statInt(targetAttrs, Stat.level),
              combat.attackRating, combat.targetDefense, combat.hitChance, combat.hitRoll);
          if (hpAfter <= 0) {
            // Corpse presentation depends on the final damage packet, not
            // merely on whether FREEZE was ever present.  A frozen unit
            // killed by cold always shatters; a chilled (COLD-only) unit gets
            // the native 20% shatter roll.  Physical/other elemental kills
            // explicitly clear any stale SHATTER state (notably the physical
            // parent arrow of Freezing Arrow).
            resolveColdShatterDeath(missile, targetId, combat);
            log.debug("{} killed by missile from {}", targetId, missile.ownerId);
            if (actioneer != null) {
              actioneer.markLastRangedAttackTargetDied(missile.ownerId, missile.skillId);
            }
            DamageSettlement.finishDeath(world, event);
          }
        }
        // Poison is intentionally excluded from immediate totalDamage and is
        // resolved by StateUpdater over poisonDuration.
      }

      if (damageHit) applyNativeMissileDamageState(missileId, missile, targetId);
      if (damageHit && areaPacket == null && NativeMoltenBoulder.isRolling(missile.missile)) {
        applyMoltenBoulderKnockback(missileId, missile, targetId);
      }

      if (damageHit && isChainLightningMissile(missile)) {
        spawnChainLightningContinuation(missile, targetId, targetPos.position);
      }
      
      // Native Pierce keeps the missile alive after a successful collision.
      // A miss/block still consumes the projectile, while a dead target is
      // handled by the normal death path above.
      if (missile.attached) return true;
      if (NativeMoltenBoulder.isRolling(missile.missile)) return true;
      if (damageHit && consumePierce(missile)) {
        log.info("[MISSILE_PIERCE] phase=continue missileId={} target={} chance={} "
                + "remaining={} hitCount={}",
            missileId, targetId, missile.pierceChance, missile.pierceRemaining,
            missile.hitTargets.size);
        return true;
      }
      if (!suppressSideEffects && !missile.persistent && collidesKill(missile)) {
        world.delete(missileId);
      }
      return true;
    }
    
    return false;
  }

  /** Emits one native impact presentation per projectile, not once per AoE target. */
  private void emitImpactPresentation(int missileId, Missile missile, int targetId,
      Vector2 position) {
    emitImpactPresentation(missileId, missile, targetId, position, null);
  }

  private void emitImpactPresentation(int missileId, Missile missile, int targetId,
      Vector2 position, String targetOverlay) {
    if (events == null || missile == null || missile.missile == null) return;
    // A native area missile has one visual impact even when its broad-phase
    // resolves several targets.  Pierce is the opposite case: every target
    // crossed by the same arrow/bolt receives the row's HitSound and client
    // hit animation.  Do not let the AoE de-duplication flag suppress later
    // legitimate pierce contacts.
    boolean repeatingPierce = missile.pierceEnabled
        && missile.missile.pSrvHitFunc != 1
        && missile.missile.pSrvHitFunc != 14;
    if (missile.impactPresentationTriggered && !repeatingPierce) return;
    if (!repeatingPierce) missile.impactPresentationTriggered = true;
    Vector2 facing = null;
    if (mVelocity.has(missileId)) facing = mVelocity.get(missileId).velocity;
    if ((facing == null || facing.isZero(0.0001f)) && mAngle.has(missileId)) {
      facing = mAngle.get(missileId).target;
    }
    events.dispatch(MissileImpactEvent.obtain(missileId, missile.missile.Id,
        missile.ownerId, targetId, position, facing).withPresentation(
            missile.impactDcc, missile.impactPalette, missile.impactSound)
            .withTargetOverlay(targetOverlay));
  }

  /** Native SrvHit07 pet/ally branch. */
  private boolean canHolyBoltHeal(Missile missile, int targetId) {
    if (missile == null || missile.missile == null
        || arrayValue(missile.missile.sHitPar, 0) == 0
        || missile.ownerId < 0 || targetId == missile.ownerId
        || !mAttributesWrapper.has(targetId) || !isAlive(targetId)
        || !areAligned(missile.ownerId, targetId)) return false;
    Skills.Entry skill = missile.skillId >= 0 ? files().skills.get(missile.skillId) : null;
    if (skill == null || files().NativeSkills == null) return false;
    com.riiablo.codec.excel.NativeSkills.Entry nativeSkill =
        files().NativeSkills.get(skill.Id);
    if (nativeSkill == null) return false;
    boolean pet = mMercenary.has(targetId) || mSummonedPet.has(targetId);
    boolean ally = mPlayer.has(targetId) || pet;
    return (pet && nativeSkill.bool("TargetPet"))
        || (ally && nativeSkill.bool("TargetAlly"));
  }

  /** Native SrvHit07 target-type branch; false means the bolt keeps flying. */
  private boolean holyBoltCanDamage(Missile missile, int targetId) {
    int mode = arrayValue(missile != null && missile.missile != null
        ? missile.missile.sHitPar : null, 1);
    return holyBoltCanDamage(mode, mPlayer.has(targetId),
        mMonster.has(targetId) ? mMonster.get(targetId) : null);
  }

  static boolean holyBoltCanDamage(int mode, boolean player, Monster monster) {
    if (player) return mode == 0;
    if (monster == null) return false;
    if (mode == 0) return true;
    if (monster.monstats == null) return false;
    return mode == 2 ? monster.monstats.demon : isUndead(monster);
  }

  private void healHolyBoltTarget(int missileId, Missile missile, int targetId) {
    Skills.Entry skill = missile.skillId >= 0 ? files().skills.get(missile.skillId) : null;
    int level = Math.max(1, missile.damageLevel);
    int[] healing = PaladinSkills.getHolyBoltHealing(
        skill, level, name -> baseSkillLevel(missile.ownerId, name));
    int amount = healing[0];
    if (healing[1] > healing[0]) {
      NativeUnitRandom rng = NativeUnitRandom.missile(missile, 0, 0);
      amount += rng.nextInt(healing[1] - healing[0]);
      missile.rngState = rng.state();
    }
    Attributes target = mAttributesWrapper.get(targetId).attrs;
    StatRef life = target != null ? target.get(Stat.hitpoints, StatRef.obtain()) : null;
    StatRef maximum = target != null ? target.get(Stat.maxhp, StatRef.obtain()) : null;
    if (life == null || maximum == null) return;
    float before = life.asFixed();
    float after = Math.min(maximum.asFixed(), before + Math.max(0, amount));
    life.set(after);
    log.info("[HOLY_BOLT_HEAL] missileId={} missile={} owner={} target={} skill={} "
            + "level={} rollRange={}..{} requested={} applied={} hp={}/{} overlay={}",
        missileId, missile.missile.Missile, missile.ownerId, targetId,
        skill != null ? skill.skill : "", level, healing[0], healing[1], amount,
        after - before, after, maximum.asFixed(), missile.missile.ProgOverlay);
  }

  /** Resolves skill poison stored by D2 as an 8.8 per-frame rate. */
  private void resolveFixedPoisonCloud(
      int missileId, Missile missile, int targetId, Attributes targetAttrs) {
    int min = Math.max(0, missile.poisonMinRateFixed);
    int max = Math.max(min, missile.poisonMaxRateFixed);
    NativeUnitRandom rng = NativeUnitRandom.missile(missile, 0, 0);
    int raw = min;
    if (max > min) raw += rng.nextInt(max - min);
    missile.rngState = rng.state();
    if (!mUnitStates.has(targetId)) mUnitStates.create(targetId).init(world, targetId);
    StateList targetStates = stateList(targetId);
    CombatSystem.CombatResult poison =
        combatSystemResolver.calculateFixedPoisonDamageSnapshot(
            targetAttrs, mPlayer.has(targetId), missile.poisonAttackerPlayer,
            raw, missile.poisonPiercePercent,
            Math.max(1, missile.poisonDurationFrames), targetStates,
            nativeDifficultyContext(combatDifficulty(missile.ownerId, targetId)));
    if (poison.poisonDamagePerFrame > 0f && poison.poisonDuration > 0) {
      StatusEffectApplier.forWorld(world).applyPoison(
          targetId, poison.poisonDamagePerFrame, poison.poisonDuration, missile.ownerId);
    }
    log.info("[POISON_CLOUD] phase=apply missileId={} owner={} target={} skill={} "
            + "rawFixed={} damagePerFrame={} duration={} pierce={}",
        missileId, missile.ownerId, targetId, missile.skillId, raw,
        poison.poisonDamagePerFrame, poison.poisonDuration,
        missile.poisonPiercePercent);
  }

  /** Native SrvDo26 controller tick for Plague Vines/Vines. */
  private void processPlagueVinesMaker(Missile maker, Vector2 origin, int callbackFrame) {
    if (maker == null || maker.missile == null || origin == null || factory == null
        || maker.missile.SubMissile == null || maker.missile.SubMissile.length == 0) return;
    int interval = maker.missile.Param != null && maker.missile.Param.length > 0
        ? Math.max(1, maker.missile.Param[0]) : 1;
    if (callbackFrame % interval != 0) return;
    String childName = maker.missile.SubMissile[0];
    if (childName == null || childName.isEmpty()) return;
    Missiles.Entry childRow = files().Missiles.get(childName);
    if (childRow == null) return;
    int childId = factory.createMissile(childRow, tmpVec.setZero(), origin,
        maker.ownerId, Math.max(1, maker.damageLevel));
    if (childId < 0 || !mMissile.has(childId)) return;
    Missile child = mMissile.get(childId);
    child.skillId = maker.skillId;
    child.damageLevel = Math.max(1, maker.damageLevel);
    // Carry the same skill-level lifetime in alternative/test factories too.
    child.range = nativeMissileRange(childRow, child.damageLevel);
    child.nativeLifetimeFrames = Missile.nativeRangeFrames(childRow, child.damageLevel);
    // The native helper assigns the player as owner.  The current server vine
    // controller already carries that ownership relation, so preserve it on
    // the trail for alignment, state source, and reconnect snapshots.
    log.info("[VINE_TRAIL] phase=create source={} child={} row={} skill={} level={} "
            + "hitFunc={} dmgFunc={} eType={} eMin={} eMax={} eLen={} "
            + "hitSubMissile={} subMissile={} pos=({}, {})",
        maker.ownerId, childId, childRow.Missile, child.skillId, child.damageLevel,
        childRow.pSrvHitFunc, childRow.pSrvDmgFunc, childRow.EType,
        childRow.EMin, childRow.Emax, childRow.ELen,
        childRow.HitSubMissile != null && childRow.HitSubMissile.length > 0
            ? childRow.HitSubMissile[0] : "",
        childRow.SubMissile != null && childRow.SubMissile.length > 0
            ? childRow.SubMissile[0] : "",
        origin.x, origin.y);
  }

  /** D2MOO MISSMODE_SrvHit19: refresh the skill's timed target-state stat list. */
  void applyFingerMageCurse(Missile missile, int targetId) {
    Skills.Entry skill = missile.skillId >= 0 ? files().skills.get(missile.skillId) : null;
    if (skill == null || missile.ownerId < 0 || skill.auratargetstate == null) return;
    com.riiablo.codec.excel.States.Entry row = files().States.get(skill.auratargetstate);
    if (row == null) return;
    int level = Math.max(1, missile.damageLevel);
    int duration = Math.max(5, SkillFormula.evaluate(skill.auralencalc, skill, level));
    if (!mUnitStates.has(targetId)) mUnitStates.create(targetId).init(world, targetId);
    UnitStates holder = mUnitStates.get(targetId);
    if (holder.stateList == null) holder.init(world, targetId);
    UnitState state = holder.stateList.addState(row.id, duration, level, missile.ownerId);
    if (state == null) return;
    state.duration = state.initialDuration = duration;
    state.level = level;
    state.sourceEntityId = missile.ownerId;
    state.skillId = skill.Id;
    state.clearModifiers();
    int count = Math.min(skill.aurastat == null ? 0 : skill.aurastat.length,
        skill.aurastatcalc == null ? 0 : skill.aurastatcalc.length);
    for (int i = 0; i < count; i++) {
      if (skill.aurastat[i] == null || skill.aurastat[i].isEmpty()) continue;
      int stat = Stat.index(skill.aurastat[i]);
      if (stat < 0) continue;
      state.setStatContribution(stat, 0,
          com.riiablo.attributes.NativeStatResolver.Operation.ADD,
          SkillFormula.evaluate(skill.aurastatcalc[i], skill, level));
    }
    state.needsSync = true;
  }

  /** Native SrvHit16 for Vine/Plague Vines trail missiles. */
  private void applyVineTrailState(Missile missile, int targetId) {
    if (missile == null || targetId < 0) return;
    Skills.Entry skill = missile.skillId >= 0 ? files().skills.get(missile.skillId) : null;
    if (skill == null || skill.auratargetstate == null || skill.auratargetstate.isEmpty()) return;
    com.riiablo.codec.excel.States.Entry stateRow = files().States.get(skill.auratargetstate);
    int stateId = stateRow != null ? stateRow.id : StateId.SLOWED;
    int level = Math.max(1, missile.damageLevel);
    int duration = skill.calc4 != null && !skill.calc4.isEmpty()
        ? Math.max(5, SkillFormula.evaluate(skill.calc4, skill, level)) : 5;
    if (!mUnitStates.has(targetId)) mUnitStates.create(targetId).init(world, targetId);
    StateList targetStates = stateList(targetId);
    UnitState applied = targetStates.addStateLayer(stateId, duration, level,
        missile.ownerId, missile.skillId);
    if (applied != null) applied.needsSync = true;
    log.info("[VINE_TRAIL] phase=state target={} state={} duration={} level={} source={} skill={}",
        targetId, stateId, duration, level, missile.ownerId, missile.skillId);
  }

  /** Resolves one 8.8 game-frame hit from Blaze or Fire Wall. */
  private void resolveFixedElementalRate(
      int missileId, Missile missile, int targetId, Attributes targetAttrs) {
    int min = Math.max(0, missile.elementalMinRateFixed);
    int max = Math.max(min, missile.elementalMaxRateFixed);
    NativeUnitRandom rng = NativeUnitRandom.missile(missile, 0, 0);
    int raw = min;
    if (max > min) raw += rng.nextInt(max - min);
    missile.rngState = rng.state();
    CombatSystem.FixedElementalDamageResult combat =
        combatSystemResolver.calculateFixedElementalRateDamage(
            targetAttrs, mPlayer.has(targetId), missile.elementalAttackerPlayer,
            missile.fixedElementalType, raw, missile.elementalPiercePercent,
            missile.elementalDamageRate, stateList(targetId),
            nativeDifficultyContext(combatDifficulty(missile.ownerId, targetId)));
    StatRef life = targetAttrs.get(Stat.hitpoints, StatRef.obtain());
    if (life == null || life.asFixed() <= 0f) return;
    float damage = combat.damageFixed / 256f;
    if (damage <= 0f && combat.absorbedLifeFixed <= 0) return;
    DamageEvent event = DamageEvent.obtainMissile(
        missile.ownerId, targetId, damage, 0f,
        missile.impactSound != null ? missile.impactSound
            : missile.missile != null ? missile.missile.HitSound : null)
        // Native persistent fire-area missiles damage every game frame, but
        // their periodic ticks do not replay the monster pain voice each
        // frame. One-shot elemental impacts retain normal hit feedback.
        .suppressMonsterHitSound(missile.persistent)
        .withReturnFire(missile.missile != null && missile.missile.ReturnFire);
    if (missile.fixedElementalType == CombatSystem.DAMAGE_FIRE) {
      event.fireDamage = damage;
      event.missileId = missileId;
    }
    if (missile.skillId == 230) { event.coldDamage = damage; event.missileId = missileId; }
    event.absorbedLife = combat.absorbedLifeFixed / 256f;
    DamageSettlement.prepare(world, event);
    float applied = Math.max(0f, event.damage);
    float before = life.asFixed();
    DamageSettlement.commit(world, event, true);
    if (life.asFixed() <= 0f || (applied > 0f && life.asFixed() < 1f)) {
      life.set(0f);
      DamageSettlement.finishDeath(world, event);
    } else if (missile.skillId == 230 && missile.onHitStateDuration > 0) {
      int duration = combatSystemResolver.resolveColdLengthBeforeState(targetAttrs,
          mPlayer.has(targetId), missile.onHitStateDuration, missile.elementalPiercePercent, stateList(targetId),
          nativeDifficultyContext(combatDifficulty(missile.ownerId, targetId)));
      if (duration > 0) StatusEffectApplier.forWorld(world)
          .applyCold(targetId, duration, missile.ownerId);
    } else if (missile.missile != null && missile.missile.pSrvDmgFunc == 3) {
      // SrvDmg03 requests hit recovery with dParam1 / 128 probability.
      int chance = missile.missile.dParam != null && missile.missile.dParam.length > 0
          ? Math.max(0, missile.missile.dParam[0]) : 0;
      NativeUnitRandom recoveryRng = NativeUnitRandom.missile(missile, 0, 0);
      boolean recovery = (recoveryRng.nextUnsigned() & 127) < chance;
      missile.rngState = recoveryRng.state();
      if (recovery) queueHitReaction(targetId, false);
    }
    log.info("[FIRE_AREA_HIT] missileId={} missile={} owner={} target={} skill={} "
            + "rawFixed={} damage={} absorbed={} hp={} -> {} damageRate={}",
        missileId, missile.missile != null ? missile.missile.Missile : "",
        missile.ownerId, targetId, missile.skillId, raw, applied, event.lifeAbsorbed,
        before, life.asFixed(), missile.elementalDamageRate);
  }

  /** SrvDo12 reads the previous path step's integer-tile movement flag. */
  private void processDiabWallMaker(int entityId, Missile maker, Position position) {
    if (factory == null || !maker.diabWallMoved || maker.missile == null) return;
    String name = maker.missile.SubMissile == null || maker.missile.SubMissile.length == 0
        ? null : maker.missile.SubMissile[0];
    Missiles.Entry row = name == null ? null : files().Missiles.get(name);
    if (row == null) { world.delete(entityId); return; }
    Vector2 origin = new Vector2(MathUtils.floor(position.position.x), MathUtils.floor(position.position.y));
    int id = factory.createMissile(row, Vector2.Zero, origin, maker.ownerId, maker.damageLevel);
    if (id < 0 || !mMissile.has(id)) return;
    Missile child = mMissile.get(id);
    child.skillId = maker.skillId;
    child.damageLevel = maker.damageLevel;
    child.diabWallFire = true;
    child.diabWallParentId = entityId;
    child.diabWallCastId = maker.diabWallCastId;
    child.persistent = true;
    child.remainingFrames = Missile.nativeRangeFrames(row, maker.damageLevel);
    child.nativeLifetimeFrames = child.remainingFrames;
    child.tickInterval = 1;
    child.range = 0;
    if (mVelocity.has(id)) mVelocity.get(id).velocity.setZero();
    Attributes attrs = mAttributesWrapper.has(maker.ownerId) ? mAttributesWrapper.get(maker.ownerId).attrs : null;
    MissileDamageResolver.initializeMeteorFireArea(files(), child, attrs, mPlayer.has(maker.ownerId), maker.damageLevel,
        stateList(maker.ownerId));
    maker.fireWallSegmentsCreated++;
    log.info("[DIAB_WALL] phase=segment maker={} segment={} owner={} level={} lifetime={} rawFixed={}..{} position=({}, {})",
        entityId, id, maker.ownerId, maker.damageLevel, child.remainingFrames,
        child.elementalMinRateFixed, child.elementalMaxRateFixed, origin.x, origin.y);
  }

  /** Native MISSMODE_SrvDo06 FireWallMaker child emission. */
  private void processFireWallMaker(int entityId, Missile maker, Position position) {
    if (factory == null || maker.missile == null || maker.missile.SubMissile == null
        || maker.missile.SubMissile.length == 0) {
      world.delete(entityId);
      return;
    }
    String childName = maker.missile.SubMissile[0];
    Missiles.Entry childRow = childName != null && !childName.isEmpty()
        ? files().Missiles.get(childName) : null;
    Skills.Entry skill = maker.skillId >= 0 ? files().skills.get(maker.skillId) : null;
    if (childRow == null || skill == null) {
      log.warn("[SORCERESS_FIRE_WALL] phase=maker_reject maker={} owner={} "
              + "child={} skill={}", entityId, maker.ownerId, childName, maker.skillId);
      world.delete(entityId);
      return;
    }

    // MISSMODE_SrvDo06 is invoked before the path step and lays one field at
    // each callback position.  Vel is the maker's path speed, not a callback
    // interval; deriving a frame cadence from it skips native wall cells and
    // makes the wall visibly shorter (and breaks the 1.10f pre-step layout).
    // Keep the field for checkpoint compatibility, but do not use it as a
    // second clock.
    maker.fireWallNextFrame = maker.nativeFrame + 1;

    Vector2 origin = new Vector2(position.position);
    int owner = maker.damageOwnerId >= 0 ? maker.damageOwnerId : maker.ownerId;
    int level = Math.max(1, maker.damageLevel);
    int childId = factory.createMissile(childRow, Vector2.X, origin, owner, level);
    if (childId < 0 || !mMissile.has(childId)) return;
    Missile child = mMissile.get(childId);
    child.skillId = maker.skillId;
    child.persistent = true;
    child.remainingFrames = nativeMissileRange(childRow, level);
    child.tickInterval = 1;
    child.range = 0f;
    if (mVelocity.has(childId)) mVelocity.get(childId).velocity.setZero();
    Attributes ownerAttrs = mAttributesWrapper.has(owner)
        ? mAttributesWrapper.get(owner).attrs : null;
    MissileDamageResolver.initializeSorceressFireArea(files(),
        child, skill, ownerAttrs, mPlayer.has(owner), level,
        name -> baseSkillLevel(owner, name), stateList(owner));
    maker.fireWallSegmentsCreated++;
    log.info("[SORCERESS_FIRE_WALL] phase=segment maker={} segment={} owner={} "
            + "skill={} level={} index={} position=({}, {}) lifetime={}",
        entityId, childId, owner, maker.skillId, level,
        maker.fireWallSegmentsCreated, origin.x, origin.y, child.remainingFrames);
  }

  private static int nativeMissileRange(Missiles.Entry row, int level) {
    return Missile.nativeRangeFrames(row, Math.max(1, level));
  }

  /**
   * Applies the native per-projectile/per-cast hit gate.
   *
   * <p>D2MOO stores {@code JUSTHIT} on the target Unit, not on one missile, so
   * every NextHit projectile observes the same target-wide delay. An attached
   * missile without NextHit may be evaluated again on the next game frame.
   * Non-attached missiles keep a lifetime hit set so a piercing path cannot
   * damage the same unit repeatedly. The shared cast set is checked last.</p>
   */
  static boolean claimTargetHit(Missile missile, int targetId, StateList targetStates) {
    if (missile == null || targetId < 0) return false;
    boolean nextHit = missile.missile != null && missile.missile.NextHit;
    if (nextHit && targetStates != null && targetStates.hasState(StateId.JUSTHIT)) return false;
    if (missile.attached || missile.deathMaul) {
      if (!nextHit) {
        int nextFrame = missile.nextHitFrame.get(targetId, Integer.MIN_VALUE);
        if (missile.nativeFrame < nextFrame) return false;
        missile.nextHitFrame.put(targetId, missile.nativeFrame + 1);
      }
    } else if (!missile.hitTargets.add(targetId)) {
      // A piercing projectile must never repeatedly damage the same unit on
      // consecutive frames while its swept segment overlaps the target.
      return false;
    }
    if (missile.sharedHitTargets != null && !missile.sharedHitTargets.add(targetId)) return false;
    if (nextHit && targetStates != null) {
      targetStates.addState(StateId.JUSTHIT, Math.max(1, missile.missile.NextDelay),
          1, missile.ownerId);
    }
    return true;
  }

  private StateList targetHitStates(Missile missile, int targetId) {
    boolean nextHit = missile != null && missile.missile != null && missile.missile.NextHit;
    if (nextHit && !mUnitStates.has(targetId)) mUnitStates.create(targetId).init(world, targetId);
    return stateList(targetId);
  }

  private com.riiablo.engine.server.combat.NativeCombatContext nativeDifficultyContext(int difficulty) {
    return serverContext != null ? serverContext.combatContext(difficulty)
        : com.riiablo.engine.server.ServerGameplayContext.legacyCombatContext(difficulty);
  }

  /** Resolves difficulty from target/owner map, falling back to Normal during handoff. */
  private int combatDifficulty(int ownerId, int targetId) {
    if (mMapWrapper.has(targetId)) {
      MapWrapper wrapper = mMapWrapper.get(targetId);
      if (wrapper != null && wrapper.map != null) return wrapper.map.getDifficulty();
    }
    if (mMapWrapper.has(ownerId)) {
      MapWrapper wrapper = mMapWrapper.get(ownerId);
      if (wrapper != null && wrapper.map != null) return wrapper.map.getDifficulty();
    }
    return 0;
  }

  static boolean hasNativeCollision(Missile missile) {
    // Synthetic/test missiles without a table row retain the legacy collision
    // behavior; real projectiles are strictly governed by Missiles.txt.
    if (missile == null || missile.presentationOnly) return false;
    if (missile.missile == null || missile.missile.Collision) return true;
    Missiles.Entry row = missile.missile;
    return row.pSrvHitFunc != 0 || row.pSrvDmgFunc != 0 || row.pSrvDoFunc != 0
        || row.Explosion != 0 || row.AlwaysExplode;
  }

  /** Native {@code MISSMODE_SrvDmg05_BlessedHammer}. */
  static int blessedHammerTargetBonusPercent(Missile missile, Monster target) {
    if (missile == null || missile.missile == null
        || missile.missile.pSrvDmgFunc != 5 || target == null
        || target.monstats == null || missile.missile.dParam == null) return 0;
    int bonus = 0;
    if ((target.monstats.lUndead || target.monstats.hUndead)
        && missile.missile.dParam.length > 0) {
      bonus += Math.max(0, missile.missile.dParam[0]);
    }
    if (target.monstats.demon && missile.missile.dParam.length > 1) {
      bonus += Math.max(0, missile.missile.dParam[1]);
    }
    return bonus;
  }

  static boolean collidesKill(Missile missile) {
    return missile == null || missile.missile == null || missile.missile.CollideKill;
  }

  /** Native SrvHit50 window for the Plague Vines trail missile. */
  static boolean plagueVinesTrailAllowsHit(Missile missile) {
    if (missile == null || missile.missile == null
        || missile.missile.pSrvHitFunc != 50) return false;
    int level = Math.max(1, missile.damageLevel);
    int totalFrames = nativeMissileRange(missile.missile, level);
    int hitDelay = missile.missile.sHitPar != null
        && missile.missile.sHitPar.length > 0
        ? Math.max(0, missile.missile.sHitPar[0]) : 0;
    int remainingFrames = totalFrames - Math.max(0, missile.nativeFrame);
    return remainingFrames >= totalFrames - hitDelay;
  }

  static boolean guidedTargetMatches(Missile missile, int targetId) {
    if (missile == null || missile.missile == null || missile.missile.pSrvHitFunc != 10) {
      return true;
    }
    return missile.targetId < 0 || missile.targetId == targetId;
  }

  static boolean hasLastCollide(Missile missile) {
    return missile != null && missile.missile != null && missile.missile.LastCollide;
  }

  /**
   * Native LastCollide is a single endpoint collision pass.  Keep the gate
   * explicit so range-boundary handling cannot fire for a non-colliding visual
   * missile or be evaluated twice when the final segment spans multiple
   * targets.
   */
  static boolean shouldResolveLastCollide(Missile missile, boolean atRange) {
    return atRange && missile != null && hasLastCollide(missile)
        && !missile.lastCollideResolved && hasNativeCollision(missile);
  }

  /** Computes the point at which a missile reaches its native range endpoint. */
  static Vector2 clampToRangeEndpoint(Vector2 start, Vector2 end,
      float distanceBefore, float moveDistance, float range, Vector2 out) {
    if (out == null) out = new Vector2();
    if (start == null || end == null || moveDistance <= 0f || range <= distanceBefore) {
      return out.set(end == null ? 0f : end.x, end == null ? 0f : end.y);
    }
    float fraction = Math.max(0f, Math.min(1f, (range - distanceBefore) / moveDistance));
    return out.set(start).lerp(end, fraction);
  }

  static boolean rollPierce(Missile missile, int chance) {
    if (missile == null || chance <= 0) return false;
    NativeUnitRandom rng = NativeUnitRandom.missile(missile, 0, 0);
    boolean result = rng.roll(Math.min(100, chance), 100);
    missile.rngState = rng.state();
    return result;
  }

  static int rollPierceCount(Missile missile, int chance) {
    int count = 0;
    while (count < 4 && rollPierce(missile, chance)) count++;
    return count;
  }

  static boolean consumePierce(Missile missile) {
    if (missile == null || !missile.pierceEnabled) return false;
    if (missile.pierceRemaining < 0) return true;
    if (missile.pierceRemaining == 0) return false;
    missile.pierceRemaining--;
    return true;
  }

  private static StateList.WeaponMasteryBonus missileMastery(Missile missile) {
    if (missile == null || missile.masteryAttackRatingPercent == 0
        && missile.masteryDamagePercent == 0 && missile.masteryCriticalChance == 0) return null;
    StateList.WeaponMasteryBonus mastery = new StateList.WeaponMasteryBonus();
    mastery.attackRatingPercent = missile.masteryAttackRatingPercent;
    mastery.damagePercent = missile.masteryDamagePercent;
    mastery.criticalChance = missile.masteryCriticalChance;
    return mastery;
  }

  /** Missiles.txt requests recovery and soft-hit independently of the current action. */
  void queueMissileHitReaction(int victimId, Missile missile) {
    if (missile == null || missile.missile == null) return;
    StateList states = stateList(victimId);
    if (states != null && states.hasState(StateId.UNINTERRUPTABLE)) return;
    if (missile.missile.GetHit) {
      queueHitReaction(victimId, false);
    } else if (missile.missile.SoftHit) {
      HitReactionResolver.softHit(world, victimId);
    }
  }

  private void queueHitReaction(int victimId, CombatSystem.CombatResult combat) {
    HitReactionResolver.queue(world, files(), victimId, combat, HitReactionResolver.Source.MISSILE);
  }

  private void queueHitReaction(int victimId, boolean blocked) {
    HitReactionResolver.queue(world, files(), victimId, blocked, HitReactionResolver.Source.MISSILE);
  }

  /** Applies post-damage state carried by native missile SrvDmg functions. */
  private void applyNativeMissileDamageState(int missileId, Missile missile, int targetId) {
    if (missile == null || missile.missile == null
        || missile.missile.pSrvDmgFunc != 7 && missile.missile.pSrvDmgFunc != 9) return;
    Skills.Entry skill = missile.skillId >= 0 ? files().skills.get(missile.skillId) : null;
    boolean twister = missile.missile.pSrvDmgFunc == 9;
    boolean shockWave = DruidSkills.isShockWave(skill);
    int duration = twister ? (arrayValue(missile.missile.dParam, 0) > 0
        ? arrayValue(missile.missile.dParam, 0) : arrayValue(skill != null ? skill.Param : null, 1))
        : shockWave
        ? DruidSkills.getShockWaveStunDuration(
            missile.missile, skill, Math.max(1, missile.damageLevel))
        : BarbarianSkills.getWarCryStunDuration(
            missile.missile, skill, Math.max(1, missile.damageLevel));
    String tag = twister ? "[DRUID_TWISTER]" : shockWave ? "[DRUID_SHOCK_WAVE]" : "[BARBARIAN_WAR_CRY]";
    Monster monster = mMonster.has(targetId) ? mMonster.get(targetId) : null;
    int uniqueRoll = monster != null && MonsterRank.isUnique(monster.rank)
        ? rollStun(missile) : 99;
    duration = BarbarianSkills.resolveWarCryStunDuration(
        monster, mPlayer.has(targetId), mMercenary.has(targetId), duration,
        uniqueRoll);
    if (duration <= 0) {
      log.info("{} phase=stun_reject missile={} source={} target={} skill={}", tag,
          missileId, missile.ownerId, targetId, missile.skillId);
      return;
    }
    if (!mUnitStates.has(targetId)) mUnitStates.create(targetId).init(world, targetId);
    StateList states = mUnitStates.get(targetId).stateList;
    UnitState stun = states.addState(
        StateId.STUNNED, duration, Math.max(1, missile.damageLevel), missile.ownerId);
    if (stun == null) return;
    // SUNITDMG replaces the expire frame even when a later stun is shorter.
    stun.duration = duration;
    stun.initialDuration = duration;
    stun.sourceEntityId = missile.ownerId;
    stun.skillId = missile.skillId;
    stun.needsSync = true;
    log.info("{} phase=stun_apply missile={} source={} target={} "
            + "skill={} level={} duration={}",
        tag, missileId, missile.ownerId, targetId, missile.skillId,
        Math.max(1, missile.damageLevel), duration);
  }

  /** D2MOO SrvHit17/18/21 state-only war-cry missile dispatch. */
  private void handleWarCryCollision(
      int missileId, Missile missile, int targetId, int hitFunction) {
    if (missile == null || missile.ownerId < 0 || targetId == missile.ownerId) return;
    Skills.Entry skill = missile.skillId >= 0 ? files().skills.get(missile.skillId) : null;
    if (skill == null) return;

    boolean accepted;
    if (hitFunction == 17) {
      accepted = mMonster.has(targetId) && !mMercenary.has(targetId)
          && !mSummonedPet.has(targetId) && isEnemy(missile.ownerId, targetId)
          && canSwitchWarCryAi(targetId);
    } else if (hitFunction == 18) {
      accepted = areAligned(missile.ownerId, targetId);
    } else {
      accepted = isEnemy(missile.ownerId, targetId)
          && (!mNativeUnitFlags.has(targetId)
              || NativeTargeting.isValidCombatTarget(mNativeUnitFlags.get(targetId)));
    }
    if (!accepted || !isAlive(targetId) || !missile.hitTargets.add(targetId)) return;
    if (missile.sharedHitTargets != null && !missile.sharedHitTargets.add(targetId)) return;

    if (!mUnitStates.has(targetId)) mUnitStates.create(targetId).init(world, targetId);
    UnitStates states = mUnitStates.get(targetId);
    if (states.stateList == null) states.init(world, targetId);
    int skillLevel = Math.max(1, missile.damageLevel);
    com.riiablo.engine.server.state.UnitState state;
    if (hitFunction == 17) {
      state = BarbarianSkills.applyHowlState(
          states.stateList, skill, skillLevel, entityLevel(missile.ownerId),
          entityLevel(targetId), missile.ownerId, true);
    } else {
      state = BarbarianSkills.applyWarCryState(
          states.stateList, skill, skillLevel, missile.ownerId, true,
          name -> baseSkillLevel(missile.ownerId, name));
    }
    if (state == null) return;
    log.info("[BARBARIAN_WAR_CRY] phase=missile_apply missile={} hitFunc={} source={} "
            + "target={} skill={} level={} state={} duration={} damage={} defense={} attack={}",
        missileId, hitFunction, missile.ownerId, targetId, skill.Id, skillLevel,
        com.riiablo.engine.server.state.StateId.getName(state.stateId), state.duration,
        state.damageModifier, state.defenseModifier, state.attackModifier);
  }

  private boolean canSwitchWarCryAi(int targetId) {
    if (!mMonster.has(targetId)) return false;
    Monster monster = mMonster.get(targetId);
    StateList stateList = mUnitStates.has(targetId) ? mUnitStates.get(targetId).stateList : null;
    return BarbarianSkills.canSwitchWarCryAi(monster, stateList);
  }

  private boolean isAlive(int entityId) {
    if (!mAttributesWrapper.has(entityId)) return true;
    Attributes attrs = mAttributesWrapper.get(entityId).attrs;
    StatRef hp = attrs != null ? attrs.get(Stat.hitpoints, StatRef.obtain()) : null;
    return hp == null || hp.asFixed() > 0f;
  }

  /**
   * Returns the player-side damage owner for a projectile whose monster-shaped
   * trap controller may already have been removed.  Sentry missiles retain
   * their trap as {@link Missile#ownerId} for native ownership/presentation,
   * while {@link Missile#damageOwnerId} keeps hostility and combat snapshots
   * valid after the trap reaches its shot budget.
   */
  private int missileCombatOwnerId(Missile missile) {
    if (missile == null) return Engine.INVALID_ENTITY;
    if (missile.damageOwnerId >= 0 && missile.ownerId >= 0
        && !world.getEntityManager().isActive(missile.ownerId)) {
      return missile.damageOwnerId;
    }
    return missile.ownerId;
  }

  private boolean isGuidedMissile(Missile missile) {
    return missile != null && missile.missile != null && missile.missile.pSrvDoFunc == 7;
  }

  private int guidedRetargetInterval(Missile missile) {
    if (missile == null || missile.missile == null
        || missile.missile.Param == null || missile.missile.Param.length == 0) return 5;
    return Math.max(1, missile.missile.Param[0] > 0 ? missile.missile.Param[0] : 5);
  }

  /**
   * Native Guided Arrow/Bone Spirit target acquisition used when the cast did
   * not contain a unit target.  D2MOO searches a small radius around the
   * moving missile; keeping that search on the authoritative tick makes a
   * ground-click arrow acquire a monster instead of flying inertly forever.
   */
  private int acquireGuidedTarget(int missileId, Missile missile, Vector2 origin) {
    if (origin == null || missile.ownerId < 0) return Engine.INVALID_ENTITY;
    int configuredRadius = missile.missile != null && missile.missile.Param != null
        && missile.missile.Param.length > 1 ? missile.missile.Param[1] : 0;
    float radius = configuredRadius > 0 ? configuredRadius : 15f;
    float nearestDistance = radius * radius;
    int nearest = Engine.INVALID_ENTITY;
    IntBag candidates = world.getAspectSubscriptionManager()
        .get(Aspect.all(Position.class)).getEntities();
    for (int i = 0; i < candidates.size(); i++) {
      int candidate = candidates.get(i);
      if (candidate == missileId || candidate == missile.ownerId
          || !world.getEntityManager().isActive(candidate)
          || !isAlive(candidate) || !isEnemy(missile.ownerId, candidate)
          || !mPosition.has(candidate) || missile.hitTargets.contains(candidate)) continue;
      if (mNativeUnitFlags.has(candidate)
          && !NativeTargeting.isValidCombatTarget(mNativeUnitFlags.get(candidate))) continue;
      float distance = origin.dst2(mPosition.get(candidate).position);
      if (distance < nearestDistance) {
        nearestDistance = distance;
        nearest = candidate;
      }
    }
    return nearest;
  }

  private int entityLevel(int entityId) {
    if (!mAttributesWrapper.has(entityId)) return 1;
    Attributes attrs = mAttributesWrapper.get(entityId).attrs;
    StatRef level = attrs != null ? attrs.get(Stat.level, StatRef.obtain()) : null;
    return level != null ? Math.max(1, level.asInt()) : 1;
  }

  /** Skills.txt .blvl reads hard points and deliberately excludes +skills. */
  private int baseSkillLevel(int entityId, String skillName) {
    Skills.Entry skill = skillName != null ? files().skills.get(skillName) : null;
    if (entityId < 0 || skill == null || !mPlayer.has(entityId) || mPlayer.get(entityId).data == null) return 0;
    return Math.max(0, mPlayer.get(entityId).data.getBaseSkillLevel(skill.Id));
  }

  boolean areAligned(int sourceId, int targetId) {
    boolean sourceConverted = mMonster.has(sourceId) && mMonster.get(sourceId).converted;
    boolean targetConverted = mMonster.has(targetId) && mMonster.get(targetId).converted;
    if (sourceConverted || targetConverted) {
      // Converted monsters are temporarily player-aligned: they can damage
      // ordinary evil monsters, but neither players nor other converted units.
      if (sourceConverted && targetConverted) return true;
      if (sourceConverted) {
        return mPlayer.has(targetId) || mMercenary.has(targetId) || mSummonedPet.has(targetId);
      }
      return mPlayer.has(sourceId) || mMercenary.has(sourceId) || mSummonedPet.has(sourceId);
    }
    if (mNativeAiTargetOverride.has(sourceId)) {
      NativeAiTargetOverride override = mNativeAiTargetOverride.get(sourceId);
      if (override.remainingFrames >= 0 && override.targetId == targetId) {
        // Confuse and Attract alter the native AI target node without changing
        // the persistent monster alignment. Its missile must therefore treat
        // the selected monster as hostile for this temporary command.
        return false;
      }
    }
    boolean sourceGood = mPlayer.has(sourceId) || mMercenary.has(sourceId)
        || mSummonedPet.has(sourceId);
    boolean targetGood = mPlayer.has(targetId) || mMercenary.has(targetId)
        || mSummonedPet.has(targetId);
    if (sourceGood != targetGood) return false;
    if (!sourceGood) return mMonster.has(sourceId) && mMonster.has(targetId);
    int sourceOwner = alignmentOwner(sourceId);
    int targetOwner = alignmentOwner(targetId);
    if (sourceOwner == targetOwner) return true;
    if (!mPlayer.has(sourceOwner) || !mPlayer.has(targetOwner) || partyManager == null) return false;
    short sourceParty = partyManager.getPartyId(sourceOwner);
    return sourceParty != com.riiablo.engine.server.party.Party.INVALID_ID
        && sourceParty == partyManager.getPartyId(targetOwner);
  }

  private int alignmentOwner(int entityId) {
    if (mMercenary.has(entityId)) return mMercenary.get(entityId).ownerId;
    if (mSummonedPet.has(entityId)) return mSummonedPet.get(entityId).ownerId;
    return entityId;
  }

  /** D2MOO SrvHit04 creates a zero-velocity SrvHit01 explosion sub-missile. */
  private int spawnAmazonExplosion(Missile source, Vector2 origin, int targetId) {
    if (factory == null || source == null || source.missile == null
        || source.missile.HitSubMissile == null) return 0;
    Skills.Entry skill = source.skillId >= 0 ? files().skills.get(source.skillId) : null;
    if (skill == null && source.missile.Skill != null && !source.missile.Skill.isEmpty()) {
      skill = files().skills.get(source.missile.Skill);
    }
    // Client-created elemental arrows do not always carry skillId, and the
    // primary Missiles.txt row can leave Skill blank. Recover the dispatch
    // skill from the native missile identity before building the explosion
    // packet; otherwise freezingarrowexp3 falls back to weapon damage.
    if (source.missile.Missile != null) {
      String missileName = source.missile.Missile.trim().toLowerCase(java.util.Locale.ROOT);
      if (missileName.equals("explodingarrow")) {
        skill = files().skills.get("Exploding Arrow");
      }
      if (missileName.equals("freezingarrow")
          || source.missile.Id == com.riiablo.engine.server.missile.MissileId.FREEZING_ARROW) {
        skill = files().skills.get("Freezing Arrow");
        if (skill == null) {
          skill = files().skills.get(
              com.riiablo.engine.server.skill.SkillId.FREEZING_ARROW);
        }
      }
    }
    int spawned = 0;
    for (String name : source.missile.HitSubMissile) {
      if (name == null || name.isEmpty()) continue;
      Missiles.Entry row = files().Missiles.get(name);
      if (row == null) continue;
      int childId = factory.createMissile(row, new Vector2(1f, 0f), origin, source.ownerId,
          Math.max(1, source.damageLevel));
      if (childId < 0 || !mMissile.has(childId)) continue;
      spawned++;
      Missile child = mMissile.get(childId);
      // SrvHit04 creates a stationary SrvHit01 child.  Its radius is owned by
      // the child row (explodingarrowexp2.sHitPar1), but the runtime collision
      // path only treats missiles with an explicit override as area effects.
      // Preserve that native radius so every hostile inside the explosion is
      // considered, not just units within the ordinary contact radius.
      child.areaRadiusOverride = Math.max(0f, nativeAreaRadius(child));
      // SrvHit04 creates a separate damage packet. Do not share the arrow's
      // hit gate: its direct target must also receive the explosion, and a
      // later Pierce impact may legitimately explode on the same nearby unit.
      Attributes ownerAttrs = mAttributesWrapper.has(source.ownerId)
          ? mAttributesWrapper.get(source.ownerId).attrs : null;
      int level = Math.max(1, source.damageLevel);
      boolean tableSnapshot = row.EType != null
          && ("cold".equalsIgnoreCase(row.EType)
              || "freeze".equalsIgnoreCase(row.EType)
              || "frze".equalsIgnoreCase(row.EType));
      boolean initialized = tableSnapshot
          && MissileDamageResolver.initializeTableMissile(files(), child, ownerAttrs, level);
      if (!initialized && skill != null) {
        if (!MissileDamageResolver.initializeSkillArea(files(),
            child, skill, ownerAttrs, level,
            synergyName -> baseSkillLevel(source.ownerId, synergyName),
            stateList(source.ownerId))) {
          MissileDamageResolver.initialize(files(), child, ownerAttrs, null, -1, level, 0);
        }
      }
      if (tableSnapshot && !child.damageSnapshot
          && "frze".equalsIgnoreCase(row.EType)) {
        Skills.Entry freezingArrow = files().skills.get("Freezing Arrow");
        if (freezingArrow != null) {
          MissileDamageResolver.initializeColdSkillMissile(files(), child, freezingArrow,
              ownerAttrs, level);
        }
      }
      // The row owns the freeze behavior even when its elemental damage is
      // supplied by the associated Skills.txt dispatch row (for example
      // freezingarrowexp3 has EType=frze but zero EMin/EMax).
      if (tableSnapshot) child.freezesTarget = true;
      child.skillId = skill != null ? skill.Id : source.skillId;
      child.damageLevel = level;
      if (source.missile.Missile != null
          && "freezingarrow".equalsIgnoreCase(source.missile.Missile)
          && "freezingarrowexp3".equalsIgnoreCase(name)) {
        source.freezeExplosionId = childId;
      }
      log.info("[AMAZON_ARROW_EXPLOSION_DAMAGE] source={} child={} skillResolved={} "
              + "tableSnapshot={} tableInitialized={} snapshot={} cold={}..{}",
          source.missile.Missile, name, skill != null ? skill.skill : "<none>",
          tableSnapshot, initialized, child.damageSnapshot,
          statInt(child.damage, Stat.coldmindam), statInt(child.damage, Stat.coldmaxdam));
      log.info("[AMAZON_ARROW_EXPLOSION] phase=create owner={} skill={} source={} child={} "
              + "missile={} radius={} freeze={}",
          source.ownerId, source.skillId, source.missile.Missile, childId, name,
          nativeAreaRadius(child), child.freezesTarget);
      // D2MOO SrvHit04 calls SrvDmgHitHandler(child, target, 1) immediately
      // when the parent sHitPar1 is positive. SrvHit01 returns 1 (remove),
      // so a Range=1 damage child must not wait for its next lifecycle tick.
      if (arrayValue(source.missile.sHitPar, 0) > 0 && row.pSrvHitFunc == 1) {
        resolveNativeExplosionDamage(childId, child, origin);
        world.delete(childId);
      }
    }
    return spawned;
  }

  /**
   * Resolves a native map barrier hit through the row's explosion wiring.
   * D2MOO uses the same SrvDmgHitHandler path for a null target, which may
   * create ExplosionMissile or one of the HitSubMissile rows.  Keep this
   * generic so elemental projectiles do not depend on an Amazon-only handler.
   */
  private void spawnNativeMapExplosion(int sourceId, Missile source, int targetId,
      Vector2 origin) {
    if (source == null || source.missile == null || origin == null) return;
    // Ice Arrow's ExplosionMissile is client-only.  Its server packet is the
    // parent missile itself, and walls/obstacles must not create an explosion.
    if ("icearrow".equalsIgnoreCase(source.missile.Missile)) return;
    String name = source.missile.ExplosionMissile;
    if ((name == null || name.isEmpty()) && source.missile.Explosion != 0
        && source.missile.HitSubMissile != null
        && source.missile.HitSubMissile.length > 0) {
      name = source.missile.HitSubMissile[0];
    }
    if (name == null || name.isEmpty()) return;
    Missiles.Entry row = files().Missiles.get(name);
    if (row == null) {
      log.debug("[MISSILE_MAP_HIT] explosion_missing missile={} explosion={}",
          source.missile.Missile, name);
      return;
    }

    if (factory == null) return;
    int childId = factory.createMissile(row, Vector2.X, origin, source.ownerId,
        Math.max(1, source.damageLevel));
    if (childId < 0 || !mMissile.has(childId)) return;
    Missile child = mMissile.get(childId);
    if (source.missile.pSrvHitFunc == 1) {
      // SrvHit01 resolves the entire packet synchronously on the source.
      // Keep the child and shared hit gate for presentation/diagnostics only;
      // neither its ordinary collisions nor its expiry may replay damage.
      child.areaRadiusOverride = Math.max(0f, nativeAreaRadius(source));
      child.shareHitTargets(source.sharedHitTargets != null
          ? source.sharedHitTargets : source.hitTargets);
      child.presentationOnly = true;
    }
    child.skillId = source.skillId;
    child.damageLevel = Math.max(1, source.damageLevel);
    child.damageMultiplier = source.damageMultiplier;
    child.freezesTarget = source.freezesTarget;
    child.usesAttackRating = source.usesAttackRating;
    child.attackMinDamage = source.attackMinDamage;
    child.attackMaxDamage = source.attackMaxDamage;
    child.attackRating = source.attackRating;
    boolean visualOnlyShamanExplosion = "shamanexp".equalsIgnoreCase(row.Missile);
    if (source.damageSnapshot && !visualOnlyShamanExplosion) {
      child.nativePhysical = source.nativePhysical;
      child.nativeElemental = source.nativeElemental;
      for (StatRef stat : source.damage.base()) {
        child.damage.base().putEncoded(stat.id(), stat.encodedParams(), stat.encodedValues());
      }
      child.damage.reset();
      child.damageSnapshot = true;
    } else if (visualOnlyShamanExplosion) {
      // D2MOO's shamanexp is the stationary impact animation.  Its parent
      // shafire packet is already resolved on the travelling missile; copying
      // that snapshot here makes the same fire damage apply a second time.
      // Retail CollideType=0 has no unit-find callback in MissMode.cpp.
      // An empty snapshot alone still enters the generic one-point attack
      // fallback, so keep this presentation child out of combat altogether.
      child.presentationOnly = true;
      child.damage.clear();
      child.damageSnapshot = true;
      child.attackMinDamage = 0;
      child.attackMaxDamage = 0;
      child.attackRating = 0;
      child.usesAttackRating = false;
    }
    log.debug("[MISSILE_MAP_HIT] explosion_spawn source={} child={} missile={} pos=({}, {})",
        source.missile.Missile, childId, name, origin.x, origin.y);
  }

  private static boolean isNativeAreaEffect(Missile missile) {
    // A travelling SrvHit01 parent first needs a contact, then its hit
    // callback resolves the radius synchronously. It must not use that radius
    // as a travelling hitbox. Runtime children can carry an explicit area
    // override; SrvHit14 remains an in-flight native area packet.
    return missile != null && (missile.areaRadiusOverride >= 0f
        || missile.missile != null && missile.missile.pSrvHitFunc == 14)
        && nativeAreaRadius(missile) > 0;
  }

  /** Native SrvDmgHitHandler(null target) path used by walls and LastCollide. */
  private void triggerNativeNullHit(int sourceId, Missile source, Vector2 origin) {
    if (source == null || source.missile == null || source.presentationOnly || origin == null
        || source.hitFunctionTriggered) return;
    if (NativeMoltenBoulder.isEmerge(source.missile)) {
      source.hitFunctionTriggered = true;
      spawnMoltenBoulderChild(sourceId, source, origin);
      return;
    }
    if (NativeMoltenBoulder.isRolling(source.missile)) {
      // The shipped 1.10f SrvHit47 accepts NULL on expiry/wall hits.
      burstMoltenBoulder(sourceId, source, origin, Engine.INVALID_ENTITY);
      return;
    }
    if (source.missile.pSrvHitFunc == 54) {
      source.hitFunctionTriggered = true;
      com.riiablo.engine.server.quest.Act5QuestSystem quests = world.getSystem(
          com.riiablo.engine.server.quest.Act5QuestSystem.class);
      if (quests != null && (source.nativeBaalOwnerIdentity == null
          || source.nativeBaalOwnerIdentity.isCurrent(world, source.ownerId)))
        quests.resolveBaalWaveMissile(source.ownerId, source.nativeBaalWave);
      return;
    }
    if (source.missile.pSrvHitFunc == 1) {
      resolveNativeExplosionDamage(sourceId, source, origin);
      return;
    }
    if (source.missile.pSrvHitFunc == 4) {
      source.hitFunctionTriggered = true;
      if (spawnAmazonExplosion(source, origin, Engine.INVALID_ENTITY) == 0) {
        spawnNativeMapExplosion(sourceId, source, Engine.INVALID_ENTITY, origin);
      }
      return;
    }
    if (source.missile.pSrvHitFunc == 9) {
      // SrvHit09 also runs on null hits: create the field and resolve the
      // initial arrow area packet without needing a final unit collision.
      source.hitFunctionTriggered = true;
      spawnImmolationFire(sourceId, source, origin);
      resolveImmolationArrowAreaDamage(sourceId, source, origin);
      return;
    }
    if (source.missile.pSrvHitFunc == 13) {
      source.hitFunctionTriggered = true;
      resolveGlacialSpikeAreaDamage(sourceId, source, origin, Engine.INVALID_ENTITY);
      return;
    }
    if (source.missile.pSrvHitFunc == 29 && source.nativeLifetimeFrames > 0
        && frameLifetimeExpired(source)) {
      source.hitFunctionTriggered = true;
      spawnFrozenOrbNova(source, origin);
      return;
    }
    if (source.missile.pSrvHitFunc != 2) return;
    source.hitFunctionTriggered = true;
    spawnPoisonCloudHitSubmissiles(source, origin);
    log.debug("[AMAZON_PLAGUE_JAVELIN] phase=null_target_hit source={} missile={} origin=({}, {})",
        sourceId, source.missile.Missile, origin.x, origin.y);
  }

  /** SrvDo27 owns a separate periodic area packet before moving the tornado. */
  private void processTornadoAreaPulse(int missileId, Missile source, Vector2 origin,
      int callbackFrame) {
    Skills.Entry skill = source.skillId >= 0 ? files().skills.get(source.skillId) : null;
    if (skill == null) return;
    int level = Math.max(1, source.damageLevel);
    int interval = arrayValue(source.missile.Param, 0);
    if (interval <= 0) interval = Math.max(1, SkillFormula.evaluate(skill.calc4, skill, level));
    if ((source.nativeLifetimeFrames - callbackFrame) % interval != 0) return;
    int radius = arrayValue(source.missile.Param, 1);
    if (radius <= 0) radius = Math.max(1, SkillFormula.evaluate(skill.aurarangecalc, skill, level));
    Array<Integer> targets = getEntitiesInRange(origin.x, origin.y, radius);
    for (int i = 0; i < targets.size; i++) {
      int targetId = targets.get(i);
      if (targetId == source.ownerId || !mAttributesWrapper.has(targetId)
          || !isAlive(targetId) || !isEnemy(source.ownerId, targetId)) continue;
      checkCollisionWithEntity(missileId, source, origin, origin, targetId,
          mPosition.get(targetId), radius, true);
    }
  }

  /** SrvDo06 checks the previous path step's native integer-cell movement flag. */
  private void processMoltenBoulderTrail(Missile source, Position position) {
    int cellX = MathUtils.floor(position.position.x + 0.5f);
    int cellY = MathUtils.floor(position.position.y + 0.5f);
    boolean changed = source.moltenBoulderCellKnown
        && (source.moltenBoulderCellX != cellX || source.moltenBoulderCellY != cellY);
    source.moltenBoulderCellKnown = true;
    source.moltenBoulderCellX = cellX;
    source.moltenBoulderCellY = cellY;
    if (!changed) return;
    String name = firstMissileName(source.missile.SubMissile);
    Missiles.Entry row = name == null ? null : files().Missiles.get(name);
    if (row != null) createMoltenBoulderFire(source, row, position.position, row.Range);
  }

  /** SrvHit48 changes the short emerge missile into the rolling boulder. */
  private void spawnMoltenBoulderChild(int sourceId, Missile source, Vector2 origin) {
    if (factory == null || source == null || source.missile == null) return;
    String name = firstMissileName(source.missile.HitSubMissile);
    Missiles.Entry row = name == null ? null : files().Missiles.get(name);
    if (row == null) return;
    int level = Math.max(1, source.damageLevel);
    Vector2 direction = mVelocity.has(sourceId)
        ? new Vector2(mVelocity.get(sourceId).velocity) : new Vector2(Vector2.X);
    if (direction.isZero(0.0001f)) direction.set(Vector2.X);
    Vector2 cell = new Vector2(MathUtils.floor(origin.x + .5f), MathUtils.floor(origin.y + .5f));
    int id = factory.createMissile(row, direction.nor(), cell, source.ownerId, level);
    if (id < 0 || !mMissile.has(id)) return;
    Missile child = mMissile.get(id);
    child.skillId = source.skillId;
    child.damageLevel = level;
    child.nativeLifetimeFrames = Missile.nativeRangeFrames(row, level);
    child.range = 0f;
    Attributes ownerAttrs = mAttributesWrapper.has(source.ownerId)
        ? mAttributesWrapper.get(source.ownerId).attrs : null;
    Skills.Entry skill = source.skillId >= 0 ? files().skills.get(source.skillId) : null;
    if (skill != null) MissileDamageResolver.initializeSkill(files(), child, skill, ownerAttrs,
        level, n -> baseSkillLevel(source.ownerId, n), stateList(source.ownerId));
  }

  /** Native SrvHit47's large-monster or NULL hit: radius packet plus fire field. */
  private void burstMoltenBoulder(int missileId, Missile source, Vector2 origin, int collisionTarget) {
    if (source.hitFunctionTriggered) return;
    source.hitFunctionTriggered = true;
    origin = new Vector2(MathUtils.floor(origin.x + .5f), MathUtils.floor(origin.y + .5f));
    Skills.Entry skill = source.skillId >= 0 ? files().skills.get(source.skillId) : null;
    int level = Math.max(1, source.damageLevel);
    int configured = arrayValue(source.missile.sHitPar, 0);
    int radius = configured > 0 ? configured : Math.max(1,
        SkillFormula.evaluate(skill != null ? skill.aurarangecalc : null, skill, level));
    // SrvHit47 fills D2DamageStrc once, then copies it to every aura target.
    // Roll before enumeration: independent target defense must never re-roll
    // the source packet, including when an earlier target blocks or absorbs it.
    AreaDamagePacket packet = captureMoltenBoulderAreaPacket(missileId, source, collisionTarget);
    Array<Integer> targets = getEntitiesInRange(origin.x, origin.y, radius);
    for (int i = 0; i < targets.size; i++) {
      int targetId = targets.get(i);
      if (targetId == source.ownerId || !mAttributesWrapper.has(targetId)
          || !isAlive(targetId) || !isEnemy(source.ownerId, targetId)) continue;
      checkCollisionWithEntity(missileId, source, origin, origin, targetId,
          mPosition.get(targetId), radius, true, packet);
    }
    String name = firstMissileName(source.missile.HitSubMissile);
    Missiles.Entry fire = name == null ? null : files().Missiles.get(name);
    if (fire == null) return;
    int step = Math.max(1, arrayValue(source.missile.sHitPar, 1));
    for (int i = 0; i < NativeMoltenBoulder.FIRE_X.length; i += step) {
      // MISSMODE_CreateMeteor_MoltenBoulderSubmissiles passes nRange as
      // the children's lifetime override when positive.
      createMoltenBoulderFire(source, fire,
          new Vector2(origin).add(NativeMoltenBoulder.FIRE_X[i], NativeMoltenBoulder.FIRE_Y[i]), radius);
    }
  }

  /** One callback-local packet: it must not become persistent missile state. */
  private static final class AreaDamagePacket {
    final NativeMissilePhysicalDamage physical;
    final NativeMissileElementalDamage elemental;
    final Attributes damage = Attributes.obtainStandard();

    AreaDamagePacket(int physicalFixed, int fireFixed, Attributes source) {
      physical = NativeMissilePhysicalDamage.restore(physicalFixed, physicalFixed,
          0, 0, 0, statInt(source, Stat.skill_bypass_undead) > 0,
          true, false, true, false);
      elemental = new NativeMissileElementalDamage(
          CombatSystem.DAMAGE_FIRE, fireFixed, fireFixed, 0);
      // The already-filled packet carries its owner's pierce, not new weapon
      // critical/crushing rolls or an additional round of offensive states.
      damage.base().put(Stat.level, Math.max(1, statInt(source, Stat.level)));
      damage.base().put(Stat.item_pierce_fire, statInt(source, Stat.item_pierce_fire));
      damage.base().put(Stat.passive_fire_pierce, statInt(source, Stat.passive_fire_pierce));
      damage.reset();
    }
  }

  private AreaDamagePacket captureMoltenBoulderAreaPacket(int missileId, Missile source,
      int collisionTarget) {
    Attributes damage = source.damageSnapshot ? source.damage
        : mAttributesWrapper.has(source.ownerId) ? mAttributesWrapper.get(source.ownerId).attrs : null;
    NativeUnitRandom rng = NativeUnitRandom.missile(source,
        serverContext == null ? 0 : serverContext.gameSeed(), missileId);
    NativeCombatRolls rolls = new NativeCombatRolls(rng);
    int physical = rollNativeAreaDamage(rolls,
        statInt(damage, Stat.mindamage), statInt(damage, Stat.maxdamage));
    // FillDamageParams receives the original LARGE collision target. Its
    // target-class percent therefore belongs to the packet copied to ALL
    // area victims, not each secondary victim's own monster class.
    int percent = statInt(damage, Stat.damagepercent);
    Monster collided = collisionTarget >= 0 && mMonster.has(collisionTarget)
        ? mMonster.get(collisionTarget) : null;
    if (collided != null && collided.monstats != null && collided.monstats.demon) {
      percent += statInt(damage, Stat.item_demondamage_percent);
    }
    if (collided != null && isUndead(collided)) {
      percent += statInt(damage, Stat.item_undeaddamage_percent);
    }
    percent = Math.max(-90, percent);
    physical = (int) Math.min(Integer.MAX_VALUE,
        Math.max(0L, physical + (long) physical * percent / 100));
    // Here deadlystrike is the missile's already-captured critical flag,
    // exactly as FillDamageParams reads it, not a new percent roll.
    if (statInt(damage, Stat.item_deadlystrike) != 0) {
      physical = (int) Math.min(Integer.MAX_VALUE, (long) physical * 2);
    }
    int fire = rollNativeAreaDamage(rolls,
        statInt(damage, Stat.firemindam), statInt(damage, Stat.firemaxdam));
    return new AreaDamagePacket(physical, fire, damage);
  }

  private static int rollNativeAreaDamage(NativeCombatRolls rolls, int minimum, int maximum) {
    if (minimum <= 0 || maximum <= 0) return 0;
    int low = (int) Math.min(Integer.MAX_VALUE, (long) Math.min(minimum, maximum) * 256);
    int high = (int) Math.min(Integer.MAX_VALUE, (long) Math.max(minimum, maximum) * 256);
    return rolls.physicalFixed(low, high);
  }

  private void createMoltenBoulderFire(Missile source, Missiles.Entry row,
      Vector2 origin, int lifetime) {
    if (factory == null) return;
    int level = Math.max(1, source.damageLevel);
    Vector2 cell = new Vector2(MathUtils.floor(origin.x + .5f), MathUtils.floor(origin.y + .5f));
    int id = factory.createMissile(row, Vector2.X, cell, source.ownerId, level);
    if (id < 0 || !mMissile.has(id)) return;
    Missile child = mMissile.get(id);
    child.skillId = source.skillId;
    child.damageLevel = level;
    child.persistent = true;
    child.range = 0f;
    child.remainingFrames = Math.max(1, lifetime);
    child.nativeLifetimeFrames = child.remainingFrames;
    child.tickInterval = 1;
    if (mVelocity.has(id)) mVelocity.get(id).velocity.setZero();
    Attributes ownerAttrs = mAttributesWrapper.has(source.ownerId)
        ? mAttributesWrapper.get(source.ownerId).attrs : null;
    MissileDamageResolver.initializeImmolationFireArea(files(), child, ownerAttrs,
        mPlayer.has(source.ownerId), level);
    // Native firepath has its own Missiles.txt 8.8 rate, plus the listed
    // EDmgSymPerCalc hard-point synergy; it does not inherit rolling damage.
    Skills.Entry skill = source.skillId >= 0 ? files().skills.get(source.skillId) : null;
    if (skill != null && row.EDmgSymPerCalc != null && !row.EDmgSymPerCalc.isEmpty()) {
      int synergy = Math.max(0, SkillFormula.evaluate(row.EDmgSymPerCalc, skill, level,
          n -> baseSkillLevel(source.ownerId, n)));
      child.elementalMinRateFixed += child.elementalMinRateFixed * synergy / 100;
      child.elementalMaxRateFixed += child.elementalMaxRateFixed * synergy / 100;
    }
  }

  private void applyMoltenBoulderKnockback(int missileId, Missile source, int targetId) {
    if (!mPosition.has(source.ownerId) || !mPosition.has(targetId)) return;
    Monster monster = mMonster.has(targetId) ? mMonster.get(targetId) : null;
    int chance = NativeMoltenBoulder.knockbackChance(source.missile, mPlayer.has(targetId),
        monster != null ? monster.monstats2 : null);
    if (chance <= 0) return;
    NativeUnitRandom rng = NativeUnitRandom.missile(source, 0, missileId);
    boolean knock = rng.nextUnsigned() % 100 < chance;
    source.rngState = rng.state();
    if (!knock) return;
    Vector2 attacker = mPosition.get(source.ownerId).position;
    Vector2 target = mPosition.get(targetId).position;
    StatusEffectApplier.forWorld(world).applyKnockback(source.ownerId, targetId,
        attacker.x, attacker.y, target.x, target.y);
  }

  /** SrvHit01 owns an immediate, one-shot radius packet, also for null hits. */
  private void resolveNativeExplosionDamage(int missileId, Missile missile, Vector2 origin) {
    if (missile.hitFunctionTriggered) return;
    missile.hitFunctionTriggered = true;
    int radius = nativeAreaRadius(missile);
    if (radius <= 0) {
      Skills.Entry skill = missile.skillId >= 0 ? files().skills.get(missile.skillId) : null;
      if (skill == null) return;
      radius = Math.max(1, SkillFormula.evaluate(skill.calc1, skill,
          Math.max(1, missile.damageLevel)));
    }
    // This is the hit callback, not a normal collision lookup. It must run
    // even when LastCollide is clear and before expiration deletes the unit.
    Array<Integer> targets = getEntitiesInRange(origin.x, origin.y, radius);
    for (int i = 0; i < targets.size; i++) {
      int targetId = targets.get(i);
      if (targetId == missile.ownerId || !mPosition.has(targetId)
          || !mAttributesWrapper.has(targetId) || !isAlive(targetId)) continue;
      checkCollisionWithEntity(missileId, missile, origin, origin, targetId,
          mPosition.get(targetId), radius, true);
    }
    log.info("[MISSILE_EXPLOSION] phase=resolve missileId={} missile={} owner={} radius={}",
        missileId, missile.missile.Missile, missile.ownerId, radius);
  }

  /** D2MOO SrvHit14 creates the Royal Strike meteor's 18-position fire field. */
  private void spawnRoyalStrikeMeteorFire(Missile source, Vector2 origin) {
    if (factory == null || source == null || source.missile == null
        || source.missile.HitSubMissile == null
        || source.missile.HitSubMissile.length == 0) return;
    String name = source.missile.HitSubMissile[0];
    Missiles.Entry row = name != null ? files().Missiles.get(name) : null;
    if (row == null) return;
    Skills.Entry skill = source.skillId >= 0 ? files().skills.get(source.skillId) : null;
    int level = Math.max(1, source.damageLevel);
    int lifetime = row.Range;
    if (skill != null && skill.Param != null && skill.Param.length > 3) {
      lifetime = skill.Param[2] + (level - 1) * skill.Param[3];
    }
    int step = Math.max(1, arrayValue(source.missile.sHitPar, 1));
    int[] xs = {2, -2, 0, 0, -3, 0, 3, -1, 1, -1, 2, -4, -3, -1, 0, 1, 3, 4};
    int[] ys = {-2, -2, 2, 5, 3, 3, 3, 2, 1, -1, -1, -2, -2, -3, -4, -3, -3, -2};
    Attributes ownerAttrs = mAttributesWrapper.has(source.ownerId)
        ? mAttributesWrapper.get(source.ownerId).attrs : null;
    int created = 0;
    for (int i = 0; i < xs.length; i += step) {
      int id = factory.createMissile(row, Vector2.X,
          new Vector2(origin).add(xs[i], ys[i]), source.ownerId, level);
      if (id < 0 || !mMissile.has(id)) continue;
      Missile fire = mMissile.get(id);
      MissileDamageResolver.initialize(files(), fire, ownerAttrs, null, -1, level, 0);
      fire.skillId = source.skillId;
      fire.damageLevel = level;
      fire.persistent = true;
      fire.remainingFrames = Math.max(1, lifetime);
      fire.tickInterval = Math.max(1, row.DamageRate > 0 ? row.DamageRate : 1);
      created++;
    }
    log.info("[ASSASSIN_PHOENIX] phase=meteor_fire owner={} skill={} level={} "
            + "missile={} step={} created={} lifetime={}",
        source.ownerId, source.skillId, level, name, step, created, lifetime);
  }

  private static boolean isChainLightningMissile(Missile missile) {
    if (missile == null || missile.missile == null || missile.chainHitsRemaining <= 1) {
      return false;
    }
    String name = missile.missile.Missile;
    return missile.missile.pSrvHitFunc == 12
        || "royalstrikechainlightning".equalsIgnoreCase(name);
  }

  /** D2MOO SrvHit12 selects a new nearby hostile and decrements TargetX. */
  private void spawnChainLightningContinuation(
      Missile source, int struckTarget, Vector2 origin) {
    Skills.Entry skill = source.skillId >= 0 ? files().skills.get(source.skillId) : null;
    int level = Math.max(1, source.damageLevel);
    // Amazon Lightning Strike stores its seek radius in calc1.  Sorceress
    // Chain Lightning uses AuraRangeCalc instead; using the latter for both
    // skills silently makes Lightning Strike jump with the wrong radius.
    boolean lightningStrike = skill != null
        && (skill.Id == com.riiablo.engine.server.skill.SkillId.LIGHTNING_STRIKE
            || "Lightning Strike".equalsIgnoreCase(skill.skill));
    int range = skill != null
        ? Math.max(1, SkillFormula.evaluate(
            lightningStrike ? skill.calc1 : skill.aurarangecalc, skill, level)) : 8;
    int nextTarget = Engine.INVALID_ENTITY;
    float best = Float.MAX_VALUE;
    Array<Integer> candidates = getEntitiesInRange(origin.x, origin.y, range);
    for (int i = 0; i < candidates.size; i++) {
      int candidate = candidates.get(i);
      if (candidate == struckTarget || candidate == source.ownerId
          || !mPosition.has(candidate) || !isEnemy(source.ownerId, candidate)
          || source.sharedHitTargets != null && source.sharedHitTargets.contains(candidate)) continue;
      Attributes attrs = mAttributesWrapper.has(candidate)
          ? mAttributesWrapper.get(candidate).attrs : null;
      StatRef hp = attrs != null ? attrs.get(Stat.hitpoints) : null;
      if (hp != null && hp.asFixed() <= 0f) continue;
      float distance = mPosition.get(candidate).position.dst2(origin);
      if (distance < best) {
        best = distance;
        nextTarget = candidate;
      }
    }
    if (nextTarget == Engine.INVALID_ENTITY) return;
    Vector2 direction = new Vector2(mPosition.get(nextTarget).position).sub(origin);
    if (direction.isZero(0.0001f)) return;
    int id = factory.createMissile(source.missile, direction.nor(), origin,
        source.ownerId, level);
    if (id < 0 || !mMissile.has(id)) return;
    Missile child = mMissile.get(id);
    Attributes ownerAttrs = mAttributesWrapper.has(source.ownerId)
        ? mAttributesWrapper.get(source.ownerId).attrs : null;
    MissileDamageResolver.initialize(files(), child, ownerAttrs, null, -1, level, 0);
    child.skillId = source.skillId;
    child.damageLevel = level;
    // SrvHit12 supplies skill level but neither pInitFunc nor an explicit
    // range/frame override: this is a fresh lifetime, not the parent's
    // remaining frames or its martial-arts 77-frame initialization cap.
    child.nativeFrame = 0;
    child.nativeLifetimeFrames = Missile.nativeRangeFrames(source.missile, level);
    boolean chainLightning = skill != null
        && skill.Id == com.riiablo.engine.server.skill.SkillId.CHAIN_LIGHTNING;
    if (chainLightning) {
      MissileDamageResolver.initializeSkill(files(), child, skill, ownerAttrs, level,
          name -> baseSkillLevel(source.ownerId, name), stateList(source.ownerId));
    }
    child.chainHitsRemaining = source.chainHitsRemaining - 1;
    child.shareHitTargets(source.sharedHitTargets != null
        ? source.sharedHitTargets : new com.badlogic.gdx.utils.IntSet());
    log.info("[ASSASSIN_PHOENIX] phase=chain_continue owner={} fromTarget={} "
            + "toTarget={} remaining={} missile={}",
        source.ownerId, struckTarget, nextTarget, child.chainHitsRemaining, id);
  }

  /** D2MOO SrvHit09 immediately resolves the arrow packet in a radius-4 area. */
  private void resolveImmolationArrowAreaDamage(int missileId, Missile source, Vector2 origin) {
    if (source == null || origin == null) return;
    Array<Integer> targets = getEntitiesInRange(origin.x, origin.y, 4f);
    int affected = 0;
    for (int i = 0; i < targets.size; i++) {
      int targetId = targets.get(i);
      if (targetId == source.ownerId || !mPosition.has(targetId)
          || !mAttributesWrapper.has(targetId) || !isEnemy(source.ownerId, targetId)
          || !isAlive(targetId)) continue;
      if (checkCollisionWithEntity(missileId, source, origin, origin, targetId,
          mPosition.get(targetId), 4f, true)) {
        affected++;
      }
    }
    log.info("[AMAZON_IMMOLATION_FIRE] phase=impact_aoe owner={} missileId={} radius=4 affected={}",
        source.ownerId, missileId, affected);
  }

  /** D2MOO SrvHit09 creates a circular grid of stationary Immolation Fire missiles. */
  private void spawnImmolationFire(int sourceId, Missile source, Vector2 origin) {
    if (factory == null || source == null || source.missile == null) return;
    Skills.Entry skill = source.skillId >= 0 ? files().skills.get(source.skillId)
        : files().skills.get("Immolation Arrow");
    int level = Math.max(1, source.damageLevel);
    int radius = skill != null ? Math.max(1, SkillFormula.evaluate(skill.calc1, skill, level)) : 3;
    if (radius <= 0) radius = 3;
    String name = source.missile.HitSubMissile != null
        && source.missile.HitSubMissile.length > 0
        ? source.missile.HitSubMissile[0] : "immolationfire";
    Missiles.Entry row = files().Missiles.get(name);
    if (row == null) return;
    Attributes ownerAttrs = mAttributesWrapper.has(source.ownerId)
        ? mAttributesWrapper.get(source.ownerId).attrs : null;
    int spawned = 0;
    Map map = null;
    Map.Zone originZone = null;
    if (sourceId >= 0 && mMapWrapper.has(sourceId)) {
      MapWrapper wrapper = mMapWrapper.get(sourceId);
      map = wrapper != null ? wrapper.map : null;
      originZone = map != null ? map.getZone(origin) : null;
    }
    for (int x = -radius; x <= radius; x++) {
      for (int y = -radius; y <= radius; y++) {
        if (x * x + y * y > radius * radius) continue;
        Vector2 position = new Vector2(origin).add(x, y);
        if (!isImmolationFirePointAllowed(map, originZone, x, y, position)) continue;
        int id = factory.createMissile(row, new Vector2(1f, 0f), position, source.ownerId,
            Math.max(1, source.damageLevel));
        if (id < 0 || !mMissile.has(id)) continue;
        Missile fire = mMissile.get(id);
        MissileDamageResolver.initializeImmolationFireArea(files(),
            fire, ownerAttrs, mPlayer.has(source.ownerId), level);
        fire.skillId = source.skillId;
        fire.damageLevel = level;
        fire.persistent = true;
        fire.remainingFrames = Math.max(1, row.Range);
        // SrvDo05 runs the stationary fire missile through collision every
        // game frame. DamageRate is passed to native damage mitigation as
        // STAT_DAMAGE_FRAMERATE; it is not a 41-frame tick interval.
        fire.tickInterval = 1;
        fire.pierceEnabled = true;
        fire.pierceRemaining = -1;
        spawned++;
      }
    }
    log.info("[AMAZON_IMMOLATION_FIRE] phase=spawn owner={} skill={} level={} radius={} "
            + "missile={} count={} duration={} tick={}", source.ownerId, source.skillId,
        level, radius, name, spawned, row.Range, row.DamageRate);
  }

  /** Matches D2MOO's short collision ray and room/town checks for each point. */
  private boolean isImmolationFirePointAllowed(Map map, Map.Zone originZone,
      int offsetX, int offsetY, Vector2 point) {
    // Synthetic/headless tests do not export RoomEx topology. Keep their
    // historical permissive behavior while real maps use native filtering.
    if (map == null || originZone == null) return true;
    Map.Zone targetZone = map.getZone(point);
    if (targetZone == null || targetZone.isTown()) return false;
    if (offsetX == 0 && offsetY == 0) return true;
    wallRay.set(point, tmpVec.set(point).add(offsetX, offsetY));
    return !map.castRay(wallRay, DT1.Tile.FLAG_BLOCK_JUMP, 0, wallCollision);
  }

  /** SrvDo23: the pre-step integer cell owns damage, independently of CltDo6 visuals. */
  private void spawnFirestormGround(Missile source, Vector2 origin) {
    if (factory == null || source.missile.SubMissile == null || source.missile.SubMissile.length == 0) return;
    Missiles.Entry row = files().Missiles.get(source.missile.SubMissile[0]);
    if (row == null) return;
    int id = factory.createMissile(row, Vector2.Zero, origin, source.ownerId, source.damageLevel);
    if (id < 0 || !mMissile.has(id)) return;
    Missile child = mMissile.get(id);
    child.skillId = source.skillId;
    child.damageLevel = source.damageLevel;
    child.persistent = true;
    child.range = 0f;
    child.remainingFrames = child.nativeLifetimeFrames = Missile.nativeRangeFrames(row, child.damageLevel);
    child.tickInterval = 1;
    child.damageSnapshot = source.damageSnapshot;
    child.fixedElementalRate = source.fixedElementalRate;
    child.fixedElementalType = source.fixedElementalType;
    child.elementalMinRateFixed = source.elementalMinRateFixed;
    child.elementalMaxRateFixed = source.elementalMaxRateFixed;
    child.elementalPiercePercent = source.elementalPiercePercent;
    child.elementalDamageRate = row.DamageRate;
    child.elementalAttackerPlayer = source.elementalAttackerPlayer;
    if (mVelocity.has(id)) mVelocity.get(id).velocity.setZero();
  }

  /** D2MOO SrvDo02/SrvHit02 poison-javelin cloud creation. */
  private void spawnPoisonCloud(Missile source, Vector2 origin) {
    if (factory == null || source == null || source.missile == null) return;
    String name = source.missile.SubMissile != null
        && source.missile.SubMissile.length > 0 ? source.missile.SubMissile[0] : null;
    if ((name == null || name.isEmpty()) && source.missile.HitSubMissile != null
        && source.missile.HitSubMissile.length > 0) {
      name = source.missile.HitSubMissile[0];
    }
    if ((name == null || name.isEmpty()) && source.missile.CltSubMissile != null
        && source.missile.CltSubMissile.length > 0) {
      // Trap poison balls carry the same native cloud row in CltSubMissile;
      // the authoritative server still creates it so every client agrees.
      name = source.missile.CltSubMissile[0];
    }
    if (name == null || name.isEmpty()) return;
    Missiles.Entry row = files().Missiles.get(name);
    if (row == null) return;
    int id = factory.createMissile(row, new Vector2(1f, 0f), origin, source.ownerId,
        Math.max(1, source.damageLevel));
    if (id < 0 || !mMissile.has(id)) return;
    Missile cloud = mMissile.get(id);
    cloud.skillId = source.skillId;
    cloud.damageLevel = Math.max(1, source.damageLevel);
    cloud.poisonCloudLoops = 2 * Math.max(0, cloud.damageLevel - 1);
    Skills.Entry skill = source.skillId >= 0 ? files().skills.get(source.skillId) : null;
    configurePersistentPoisonCloud(cloud, skill);
    log.info("[AMAZON_POISON_CLOUD] phase=create owner={} skill={} source={} child={} "
            + "missile={} duration={} tick={} poison={}..{} length={}",
        source.ownerId, source.skillId, source.missile.Missile, id, name,
        cloud.remainingFrames, cloud.tickInterval,
        statInt(cloud.damage, Stat.poisonmindam), statInt(cloud.damage, Stat.poisonmaxdam),
        statInt(cloud.damage, Stat.poisonlength));
  }

  /**
   * Native SrvHit02 fan-out for Plague Javelin/poison potion.  D2MOO passes
   * HitPar[0] as the interleaved-ring stride and HitPar[1] as the main-ring
   * stride.  The third parameter is the native child-loop count and is
   * retained in the child lifetime approximation below.
   */
  private void spawnPoisonCloudHitSubmissiles(Missile source, Vector2 origin) {
    if (factory == null || source == null || source.missile == null || origin == null) return;
    String name = source.missile.HitSubMissile != null
        && source.missile.HitSubMissile.length > 0
        ? source.missile.HitSubMissile[0] : null;
    if (name == null || name.isEmpty()) return;
    Missiles.Entry row = files().Missiles.get(name);
    if (row == null) return;

    // D2MOO passes HitPar[0] as the interleaved-ring step and HitPar[1]
    // as the main-ring step (SrvHit02 -> CreatePoisonCloudHitSubmissiles).
    int subStep = Math.max(0, arrayValue(source.missile.sHitPar, 0));
    int mainStep = Math.max(1, arrayValue(source.missile.sHitPar, 1));
    int loops = Math.max(0, arrayValue(source.missile.sHitPar, 2));
    int level = Math.max(1, source.damageLevel);
    Skills.Entry skill = source.skillId >= 0 ? files().skills.get(source.skillId) : null;
    Attributes ownerAttrs = mAttributesWrapper.has(source.ownerId)
        ? mAttributesWrapper.get(source.ownerId).attrs : null;
    int created = 0;
    for (int i = 0; i < POISON_CLOUD_X.length; i += mainStep) {
      created += createPoisonCloudChild(source, row, skill, ownerAttrs, origin,
          POISON_CLOUD_X[i], POISON_CLOUD_Y[i], loops, false);
    }
    if (subStep > 0) {
      for (int i = 0; i < POISON_CLOUD_X.length - 1; i += subStep) {
        int offset = i + 1;
        created += createPoisonCloudChild(source, row, skill, ownerAttrs, origin,
            POISON_CLOUD_X[offset], POISON_CLOUD_Y[offset], loops, true);
      }
    }
    log.info("[AMAZON_PLAGUE_JAVELIN] phase=cloud_fanout owner={} skill={} source={} "
            + "child={} mainStep={} subStep={} loops={} created={}",
        source.ownerId, source.skillId, source.missile.Missile, name,
        mainStep, subStep, loops, created);
  }

  private int createPoisonCloudChild(Missile source, Missiles.Entry row,
      Skills.Entry skill, Attributes ownerAttrs, Vector2 origin,
      int offsetX, int offsetY, int loops, boolean subRing) {
    int id = factory.createMissile(row, Vector2.X,
        new Vector2(origin), source.ownerId,
        Math.max(1, source.damageLevel));
    if (id < 0 || !mMissile.has(id)) return 0;
    Missile cloud = mMissile.get(id);
    cloud.skillId = source.skillId;
    cloud.damageLevel = Math.max(1, source.damageLevel);
    cloud.poisonCloudLoops = loops;
    cloud.nativeLifetimeFrames = poisonCloudLifetime(row, loops);
    cloud.poisonCloudTarget.set(origin).add(offsetX, offsetY);
    cloud.poisonCloudTraveling = true;
    // Preserve the ring's target direction before fp16 velocity truncation.
    // The client resolves PoisonSparks cells from this path facing.
    if (mAngle.has(id)) mAngle.get(id).set(new Vector2(offsetX, offsetY).nor());
    configurePersistentPoisonCloud(cloud, skill);
    int speedParam = arrayValue(row.Param, subRing ? 1 : 0);
    if (mVelocity.has(id)) {
      Vector2 velocity = mVelocity.get(id).velocity;
      velocity.set(cloud.poisonCloudTarget).sub(origin);
      if (velocity.isZero(0.0001f)) {
        cloud.poisonCloudTraveling = false;
        velocity.setZero();
      } else {
        // CreatePoisonCloudHitSubmissiles passes Param<<7 with precise-velocity
        // flags. CreateMissileFromParams applies 75/100; a length-4096 path
        // direction produces nativeVelocity/4096 subtiles per 25-Hz frame.
        int nativeVelocity = (Math.max(0, speedParam) << 7) * 75 / 100;
        NativePoisonMissileMotion.velocity(origin, cloud.poisonCloudTarget, nativeVelocity, velocity);
      }
    }
    return 1;
  }

  private void configurePersistentPoisonCloud(Missile cloud, Skills.Entry sourceSkill) {
    if (cloud == null || cloud.missile == null) return;
    Attributes ownerAttrs = cloud.ownerId >= 0 && mAttributesWrapper.has(cloud.ownerId)
        ? mAttributesWrapper.get(cloud.ownerId).attrs : null;
    Skills.Entry damageSkill = sourceSkill;
    if ((damageSkill == null || !"pois".equalsIgnoreCase(damageSkill.EType))
        && cloud.missile.Skill != null && !cloud.missile.Skill.isEmpty()) {
      Skills.Entry missileSkill = files().skills.get(cloud.missile.Skill);
      if (missileSkill != null) damageSkill = missileSkill;
    }
    if (!cloud.damageSnapshot && damageSkill != null) {
      MissileDamageResolver.initializeSkillPoisonArea(files(),
          cloud, damageSkill, ownerAttrs, cloud.ownerId >= 0 && mPlayer.has(cloud.ownerId),
          Math.max(1, cloud.damageLevel),
          name -> baseSkillLevel(cloud.ownerId, name));
    }
    if (!cloud.damageSnapshot) {
      int min = Math.max(1, cloud.missile.EMin);
      int max = Math.max(min, cloud.missile.Emax);
      int length = cloud.missile.ELen;
      if (damageSkill != null) {
        length = Math.max(length, damageSkill.ELen
            + skillDamageLengthBonus(damageSkill, cloud.damageLevel));
      }
      if (ownerAttrs != null) {
        cloud.damage.base().put(Stat.level, Math.max(1, statInt(ownerAttrs, Stat.level)));
        cloud.damage.base().put(Stat.tohit, Math.max(0, statInt(ownerAttrs, Stat.tohit)));
        cloud.damage.base().put(Stat.strength, Math.max(0, statInt(ownerAttrs, Stat.strength)));
        cloud.damage.base().put(Stat.dexterity, Math.max(0, statInt(ownerAttrs, Stat.dexterity)));
      }
      cloud.damage.base().put(Stat.poisonmindam, min);
      cloud.damage.base().put(Stat.poisonmaxdam, max);
      cloud.damage.base().put(Stat.poisonlength, Math.max(1, length));
      cloud.damage.reset();
      cloud.damageSnapshot = true;
    }
    cloud.persistent = true;
    int loops = Math.max(0, cloud.poisonCloudLoops);
    cloud.nativeLifetimeFrames = poisonCloudLifetime(cloud.missile, loops);
    // Moving and stationary clouds share one creation clock. When configured
    // on the first update, nativeFrame already includes this tick, which the
    // persistent branch will decrement below.
    cloud.remainingFrames = Math.max(1, Math.min(cloud.nativeLifetimeFrames,
        cloud.nativeLifetimeFrames - cloud.nativeFrame + 1));
    // SrvDo03 calls MISSMODE_HandleMissileCollision every native frame when
    // DamageRate is zero; DamageRate is not a poison-cloud tick interval.
    cloud.tickInterval = Math.max(1, cloud.missile.DamageRate);
    cloud.pierceEnabled = true;
    cloud.pierceRemaining = -1;
  }

  private static boolean isStationaryPoisonCloud(Missile missile, Velocity velocity) {
    if (missile == null || missile.missile == null || velocity == null
        || !velocity.velocity.isZero(0.0001f) || missile.missile.pSrvDoFunc != 3) return false;
    String name = missile.missile.Missile;
    String type = missile.missile.EType;
    String skill = missile.missile.Skill;
    return "pois".equalsIgnoreCase(type)
        || name != null && name.toLowerCase(java.util.Locale.ROOT).contains("poisoncloud")
        || skill != null && skill.toLowerCase(java.util.Locale.ROOT).contains("poison");
  }

  static int poisonCloudLifetime(Missiles.Entry row, int loops) {
    if (row == null) return 0;
    int loopFrames = row.SubLoop > 0
        ? Math.max(0, row.SubStop - row.SubStart) : 0;
    return Math.max(1, row.Range + Math.max(0, loops) * loopFrames);
  }

  private static int skillDamageLengthBonus(Skills.Entry skill, int level) {
    if (skill == null || skill.ELevLen == null || level <= 1) return 0;
    int first = arrayValue(skill.ELevLen, 0);
    int second = arrayValue(skill.ELevLen, 1);
    int third = arrayValue(skill.ELevLen, 2);
    if (level > 16) return 7 * first + 8 * second + (level - 16) * third;
    if (level > 8) return 7 * first + (level - 8) * second;
    return (level - 1) * first;
  }

  static int nativeAreaRadius(Missile missile) {
    if (missile == null || missile.missile == null) return 0;
    if (missile.areaRadiusOverride >= 0f) return Math.round(missile.areaRadiusOverride);
    if (missile.persistent) {
      // The native missile footprint is SizeX-1 subtiles around its center.
      return Math.max(1, missile.missile.Size - 1);
    }
    return Math.max(0, arrayValue(missile.missile.sHitPar, 0));
  }

  /**
   * Identifies the stationary Fire Trauma ground row without broadening the
   * special case to unrelated explosive-potion missiles.  The hit function is
   * the native discriminator; the row name protects custom data packs that
   * reuse SrvHit03 for a different effect.
   */
  private static boolean isFireTraumaGround(Missile missile) {
    return missile != null && missile.missile != null
        && missile.missile.pSrvHitFunc == 3
        && "bomb on ground".equalsIgnoreCase(missile.missile.Missile);
  }

  /**
   * D2MOO MISSMODE_SrvHit44 reached from SrvHit03's null-target expiry.
   * Fire Trauma's travelling row never damages a unit directly: it becomes a
   * stationary ground row, waits for its native Range lifetime, then applies
   * one skill-radius fire packet and emits the explosion presentation child.
   */
  private void resolveFireTraumaGround(int entityId, Missile source, Vector2 origin) {
    if (source == null || origin == null || !world.getEntityManager().isActive(entityId)) {
      return;
    }

    Skills.Entry skill = source.skillId >= 0
        ? files().skills.get(source.skillId)
        : files().skills.get("Fire Trauma");
    int level = Math.max(1, source.damageLevel);
    int radius = skill != null
        ? SkillFormula.evaluate(skill.aurarangecalc, skill, level,
            name -> baseSkillLevel(source.ownerId, name)) : 0;
    // The shipped 1.10f row is aurarangecalc=par1 with Param1=5.  Keep the
    // data-driven value authoritative, but retain a safe compatibility
    // fallback for a stripped/custom Skills.txt row.
    if (radius <= 0) radius = 5;
    radius = Math.max(1, radius);

    // Ground row's ExplosionMissile is the client-visible bomb explosion. It
    // carries the source snapshot but has no authoritative server hit path.
    spawnNativeMapExplosion(entityId, source, Engine.INVALID_ENTITY, origin);

    Array<Integer> targets = getEntitiesInRange(origin.x, origin.y, radius);
    int affected = 0;
    for (int i = 0; i < targets.size; i++) {
      int targetId = targets.get(i);
      if (targetId == source.ownerId || !mPosition.has(targetId)
          || !mAttributesWrapper.has(targetId)
          || (!mPlayer.has(targetId) && !mMonster.has(targetId))
          || !isEnemy(source.ownerId, targetId) || !isAlive(targetId)) {
        continue;
      }
      if (origin.dst2(mPosition.get(targetId).position) > radius * radius) continue;
      if (checkCollisionWithEntity(entityId, source, origin, origin, targetId,
          mPosition.get(targetId), radius, true)) {
        affected++;
      }
    }
    log.info("[ASSASSIN_FIRE_TRAUMA] phase=explode owner={} missileId={} skill={} "
            + "level={} radius={} affected={} snapshot={}",
        source.ownerId, entityId, source.skillId, level, radius, affected,
        source.damageSnapshot);
    world.delete(entityId);
  }

  /** D2MOO MISSMODE_SrvHit20_LightningFury. */
  private void spawnLightningFuryBolts(Missile source, Vector2 origin, int struckTarget) {
    if (factory == null || source == null || source.missile == null
        || source.missile.HitSubMissile == null
        || source.missile.HitSubMissile.length == 0) return;
    String subMissileName = source.missile.HitSubMissile[0];
    if (subMissileName == null || subMissileName.isEmpty()) return;
    Missiles.Entry subMissile = files().Missiles.get(subMissileName);
    if (subMissile == null) {
      log.warn("[AMAZON_LIGHTNING_FURY] phase=reject owner={} reason=missing_submissile name={}",
          source.ownerId, subMissileName);
      return;
    }
    Skills.Entry skill = source.missile.Skill == null || source.missile.Skill.isEmpty()
        ? files().skills.get("Lightning Fury")
        : files().skills.get(source.missile.Skill);
    int level = Math.max(1, source.damageLevel);
    int range = lightningFuryRange(source.missile, skill, level);
    int maximum = lightningFuryBoltCount(source.missile, skill, level);

    Array<Integer> targets = getEntitiesInRange(origin.x, origin.y, range);
    sortLightningFuryTargets(targets, origin, mPosition);
    int[] selectedTargets = new int[Math.min(maximum, targets.size)];
    float[] selectedDistances = new float[selectedTargets.length];
    int created = 0;
    for (int i = 0; i < targets.size && created < maximum; i++) {
      int targetId = targets.get(i);
      if (!isLightningFuryAuraTarget(source.ownerId, targetId, struckTarget, origin)) continue;
      Vector2 direction = new Vector2(mPosition.get(targetId).position).sub(origin);
      if (direction.isZero(0.0001f)) continue;
      int boltId = factory.createMissile(subMissile, direction.nor(), origin, source.ownerId, level);
      if (boltId < 0) continue;
      if (mMissile.has(boltId)) {
        Missile bolt = mMissile.get(boltId);
        // The native SrvHit20 fan-out starts every furylightning bolt at the
        // root impact point. Share the root hit set so the first collision
        // frame cannot immediately re-apply the child to the struck target
        // before the bolt reaches its selected aura target.
        bolt.shareHitTargets(source.sharedHitTargets != null
            ? source.sharedHitTargets : source.hitTargets);
        Attributes ownerAttrs = mAttributesWrapper.has(source.ownerId)
            ? mAttributesWrapper.get(source.ownerId).attrs : null;
        if (skill != null) {
          MissileDamageResolver.initializeSkillArea(files(), bolt, skill, ownerAttrs, level);
        } else {
          Monster ownerMonster = mMonster.has(source.ownerId) ? mMonster.get(source.ownerId) : null;
          MissileDamageResolver.initialize(files(), bolt, ownerAttrs, ownerMonster, -1, level, 0);
        }
      }
      selectedTargets[created] = targetId;
      selectedDistances[created] = mPosition.get(targetId).position.dst2(origin);
      created++;
    }
    if (created != selectedTargets.length) {
      selectedTargets = java.util.Arrays.copyOf(selectedTargets, created);
      selectedDistances = java.util.Arrays.copyOf(selectedDistances, created);
    }
    lastLightningFurySelectedTargets = selectedTargets;
    lastLightningFurySelectedDistances = selectedDistances;
    log.info("[AMAZON_LIGHTNING_FURY] phase=split owner={} struckTarget={} level={} "
            + "range={} maximum={} created={} missile={}",
        source.ownerId, struckTarget, level, range, maximum, created, subMissileName);
  }

  /** Returns a copy of the most recent production fan-out order. */
  public int[] lightningFurySelectedTargets() {
    return lastLightningFurySelectedTargets.clone();
  }

  /** Returns distances captured with the most recent production fan-out order. */
  public float[] lightningFurySelectedTargetDistances() {
    return lastLightningFurySelectedDistances.clone();
  }

  /** D2MOO Lightning Fury AuraFilter 0xA783 plus the NoAura monster gate. */
  boolean isLightningFuryAuraTarget(
      int sourceId, int targetId, int struckTarget, Vector2 origin) {
    if (targetId == struckTarget || targetId == sourceId || origin == null
        || !mPosition.has(targetId) || !isAlive(targetId)) return false;
    if (!mPlayer.has(targetId) && !mMonster.has(targetId)) return false;
    if (mMonster.has(targetId)) {
      Monster monster = mMonster.get(targetId);
      if (monster.monstats != null && monster.monstats.noAura) return false;
    }
    if (mNativeUnitFlags.has(targetId)) {
      NativeUnitFlags flags = mNativeUnitFlags.get(targetId);
      if (!NativeTargeting.canBeAttacked(flags)
          || !NativeTargeting.isValidCombatTarget(flags)) return false;
    }
    if (isTownUnit(targetId) || !isEnemy(sourceId, targetId)) return false;
    // 0xA783 includes 0x0200: native COLLISION_RayTrace uses collision mask 4,
    // represented by FLAG_BLOCK_JUMP in the map runtime.
    return hasAuraLineOfSight(sourceId, origin, targetId);
  }

  static int lightningFuryRange(Missiles.Entry missile, Skills.Entry skill, int level) {
    int configured = arrayValue(missile != null ? missile.sHitPar : null, 0);
    int calculated = configured > 0 ? configured
        : SkillFormula.evaluate(skill != null ? skill.aurarangecalc : null, skill, level);
    return Math.max(1, Math.min(64, calculated));
  }

  static int lightningFuryBoltCount(Missiles.Entry missile, Skills.Entry skill, int level) {
    int configured = arrayValue(missile != null ? missile.sHitPar : null, 1);
    int calculated = configured > 0 ? configured
        : SkillFormula.evaluate(skill != null ? skill.calc1 : null, skill, level);
    return Math.max(1, Math.min(64, calculated));
  }

  private static int arrayValue(int[] values, int index) {
    return values != null && index >= 0 && index < values.length ? values[index] : 0;
  }

  public int mercenaryCollisionCount() {
    return mercenaryCollisionCount;
  }

  public int mercenaryDamageCount() {
    return mercenaryDamageCount;
  }

  public int mercenaryLastDamageTarget() {
    return mercenaryLastDamageTarget;
  }

  public float mercenaryLastDamageBefore() {
    return mercenaryLastDamageBefore;
  }

  public float mercenaryLastDamageAfter() {
    return mercenaryLastDamageAfter;
  }

  /** Returns authoritative runtime modifiers for the owner or target. */
  private com.riiablo.engine.server.state.StateList stateList(int entityId) {
    if (!mUnitStates.has(entityId)) return null;
    UnitStates states = mUnitStates.get(entityId);
    return states != null ? states.stateList : null;
  }

  private boolean isEntityMoving(int entityId) {
    return mVelocity.has(entityId) && !mVelocity.get(entityId).velocity.isZero(0.0001f);
  }

  private static float distanceToSegment(Vector2 point, Vector2 start, Vector2 end) {
    float dx = end.x - start.x;
    float dy = end.y - start.y;
    float lengthSquared = dx * dx + dy * dy;
    if (lengthSquared == 0f) return point.dst(start);
    float t = ((point.x - start.x) * dx + (point.y - start.y) * dy) / lengthSquared;
    t = Math.max(0f, Math.min(1f, t));
    float closestX = start.x + t * dx;
    float closestY = start.y + t * dy;
    return point.dst(closestX, closestY);
  }

  /**
   * Returns the radius occupied by a unit for point/swept missile collision.
   *
   * <p>MonStats2.SizeX is the native footprint width in subtiles.  The
   * runtime Size component stores the same value; a width of 1 is a point,
   * width 2 occupies one subtile on either side of its center, and so on.
   * Missile collision is against the unit footprint, not a universal two-unit
   * circle.  A small compatibility radius is retained for synthetic entities
   * (some server tests and network replicas do not carry Size).</p>
   */
  private float unitCollisionRadius(int targetId) {
    if (mSize != null && mSize.has(targetId)) {
      int footprint = Math.max(1, mSize.get(targetId).size);
      return Math.max(0.25f, footprint - 1f);
    }
    return 0.5f;
  }

  /** Maximum radius used only by the broad-phase candidate query. */
  private static float maximumUnitCollisionRadius() {
    // MonStats2 supports SizeX values 1..3.  Size 3 has a radius of 2.
    return 2.0f;
  }

  private void applyCombatStates(Missile missile, int targetId,
      CombatSystem.CombatResult combat) {
    // D2Common source damage sets missile flag 1; only that flag permits
    // UNITEVENT_DOMISSILEDMG. Pure table/spell/origin packets must not proc OW.
    // Skill and SrcMissDmg event flags are not migrated by this ordinary adapter.
    if (missile != null && missile.nativePhysical != null && missile.missile != null
        && missile.missile.SrcDamage > 0 && missile.missile.SrcMissDmg == 0
        && missile.skillId <= 0) {
      com.riiablo.engine.server.combat.NativeOpenWoundsApplier.apply(world,
          missile.ownerId, targetId, true,
          serverContext == null ? 0 : serverContext.gameSeed());
    }
    if (!mUnitStates.has(targetId)) return;
    int attackerId = missile != null ? missile.ownerId : Engine.INVALID_ENTITY;
    boolean nativePoison = missile != null && missile.nativeElemental != null;
    if (combat.poisonDuration > 0
        && ((nativePoison && combat.poisonDamagePerFrame > 0f)
            || combat.elementalDamage[CombatSystem.DAMAGE_POISON] > 0)) {
      float poisonPerFrame = combat.poisonDamagePerFrame > 0f
          ? combat.poisonDamagePerFrame
          : CombatSystem.totalPoisonToPerFrame(
              combat.elementalDamage[CombatSystem.DAMAGE_POISON], combat.poisonDuration);
      if (poisonPerFrame > 0f) {
        StatusEffectApplier.forWorld(world).applyPoison(targetId, poisonPerFrame,
            combat.poisonDuration, attackerId);
      }
    }
    // Cold length is a separate native packet from cold damage.  D2Game still
    // applies COLD/FREEZE when the damage portion is absorbed or reduced to
    // zero; gating the callback on elementalDamage made ordinary A1 monsters
    // receive neither the slow nor the frozen presentation.
    if (combat.coldDuration > 0 && hasColdPacket(missile)) {
      log.info("[COLD_STATE] missile={} skillId={} target={} snapshot={} freeze={} "
              + "cold={}..{} length={} duration={} damage={}",
          missile != null && missile.missile != null ? missile.missile.Missile : "unknown",
          missile != null ? missile.skillId : -1, targetId,
          missile != null && missile.damageSnapshot,
          missile != null && missile.freezesTarget,
          missile != null ? statInt(missile.damage, Stat.coldmindam) : 0,
          missile != null ? statInt(missile.damage, Stat.coldmaxdam) : 0,
          missile != null ? statInt(missile.damage, Stat.coldlength) : 0,
          combat.coldDuration, combat.elementalDamage[CombatSystem.DAMAGE_COLD]);
      // D2Game invokes ApplyColdState and ApplyFreezeState independently for
      // ordinary freeze packets (for example Freezing Arrow). Ice Blast is
      // the exception: MISSMODE_SrvDmg04_IceBlast moves ColdLen into FrzLen
      // and clears ColdLen, so it must not leave a second chill state behind.
      boolean freezePacket = convertsColdToFreeze(missile);
      if (!freezePacket) {
        // Cold must run first because it owns the native shatter roll.
        StatusEffectApplier.forWorld(world).applyCold(targetId, combat.coldDuration, attackerId);
      }
      if (missile != null && missile.freezesTarget) {
        // D2Game's ApplyFreezeState converts the packet back to ordinary COLD
        // for bosses, uniques and hirelings.  Ice Arrow therefore remains a
        // chill packet on those targets even though its missile row uses
        // SrvDmgFunc=2 and normally converts ColdLen to FrzLen.
        if (freezePacket && nativeFreezeSuppressed(targetId)) {
          StatusEffectApplier.forWorld(world).applyCold(targetId, combat.coldDuration, attackerId);
        } else {
          StatusEffectApplier.forWorld(world).applyFreeze(targetId, combat.coldDuration, attackerId);
        }
      } else if (isColdArrow(missile)) {
        // Cold Arrow is a chill-only packet.  It slows and tints the target,
        // but its lethal hit must retain the normal corpse.
        clearShatter(targetId);
      }
    }
    // Preserve any future data-table state without duplicating the native
    // poison/cold callbacks above, which carry damage and shatter semantics.
    if (missile != null && missile.onHitStateId > StateId.NONE
        && missile.onHitStateDuration > 0
        && missile.onHitStateId != StateId.POISON
        && missile.onHitStateId != StateId.COLD
        && missile.onHitStateId != StateId.FREEZE) {
      StatusEffectApplier.forWorld(world).applyState(targetId, missile.onHitStateId,
          missile.onHitStateDuration, attackerId);
    }
  }

  /** Read-only same-projectile Pierce evidence for a headless combat gate. */
  public int[] headlessPierceState(int ownerId, int skillId) {
    if ((headlessPierceOwner != ownerId || headlessPierceSkill != skillId)
        && (headlessPierceLastHitOwner != ownerId || headlessPierceLastHitSkill != skillId)) {
      return new int[] {0, Engine.INVALID_ENTITY, Engine.INVALID_ENTITY,
          Engine.INVALID_ENTITY, Engine.INVALID_ENTITY, 0, 0,
          Engine.INVALID_ENTITY, Engine.INVALID_ENTITY, 0, 0, 0};
    }
    return new int[] {headlessPiercePairCount, headlessPierceMissile,
        headlessPierceFirstTarget, headlessPierceSecondTarget, headlessPierceSkill,
        headlessPierceOwner, headlessPiercePairWasEnabled ? 1 : 0,
        headlessPierceLastHitMissile, headlessPierceLastHitTarget,
        headlessPierceLastHitSetSize, headlessPierceLastHitWasEnabled ? 1 : 0,
        headlessPierceLastHitRemaining};
  }

  /** Native AuraFilter ordering: nearest eligible unit wins each split slot. */
  static void sortLightningFuryTargets(Array<Integer> targets, Vector2 origin,
      ComponentMapper<Position> positions) {
    if (targets == null || origin == null || positions == null) return;
    targets.sort((left, right) -> Float.compare(
        positions.get(left).position.dst2(origin), positions.get(right).position.dst2(origin)));
  }

  private boolean hasColdPacket(Missile missile) {
    if (missile == null) return false;
    if (missile.damageSnapshot) {
      return statInt(missile.damage, Stat.coldlength) > 0
          || statInt(missile.damage, Stat.coldmindam) > 0
          || statInt(missile.damage, Stat.coldmaxdam) > 0;
    }
    if (missile.skillId == com.riiablo.engine.server.skill.SkillId.COLD_ARROW
        || missile.skillId == com.riiablo.engine.server.skill.SkillId.ICE_ARROW
        || missile.skillId == com.riiablo.engine.server.skill.SkillId.FREEZING_ARROW) {
      return true;
    }
    return missile.missile != null
        && ("cold".equalsIgnoreCase(missile.missile.EType)
            || "freeze".equalsIgnoreCase(missile.missile.EType)
            || "frze".equalsIgnoreCase(missile.missile.EType));
  }

  private boolean nativeFreezeSuppressed(int targetId) {
    if (!mMonster.has(targetId)) return false;
    Monster monster = mMonster.get(targetId);
    if (monster == null) return false;
    return mMercenary.has(targetId)
        || monster.monstats != null && monster.monstats.boss
        || monster.rank == MonsterRank.CHAMPION
        || monster.rank == MonsterRank.UNIQUE
        || monster.rank == MonsterRank.SUPER_UNIQUE;
  }

  private static boolean hasNativeElementalPresentation(Missile missile) {
    if (missile == null || missile.missile == null) return false;
    if (missile.missile.pCltHitFunc == 10 && missile.missile.ProgOverlay != null
        && !missile.missile.ProgOverlay.isEmpty()) return true;
    // Exploding Arrow owns the fireexplosion2 DCC impact child.  Its area
    // damage child must not add the generic weapon FireExplode overlay on top
    // of that native explosion presentation.
    String missileName = missile.missile.Missile;
    if ("explodingarrow".equalsIgnoreCase(missileName)
        || "explodingarrowexp".equalsIgnoreCase(missileName)
        || "explodingarrowexp2".equalsIgnoreCase(missileName)) return true;
    int hitClass = missile.missile.HitClass;
    if (hitClass != 32 && hitClass != 48 && hitClass != 64 && hitClass != 80) return false;
    // A client hit callback is not, by itself, proof that this port has a
    // native visual implementation for the callback.  In particular,
    // lightningjavelin uses pCltHitFunc=10 with no CltHitSubMissile; the
    // original client supplies the lightning flash through that callback,
    // while riiablo must use the generic elemental presentation instead.
    // Suppress the generic flash only when a concrete native child missile is
    // available (or an explicit parent implementation above owns the effect).
    if (missile.missile.CltHitSubMissile != null) {
      for (String child : missile.missile.CltHitSubMissile) {
        if (child != null && !child.isEmpty()) return true;
      }
    }
    return false;
  }

  private void clearShatter(int targetId) {
    if (!mUnitStates.has(targetId)) return;
    StateList states = mUnitStates.get(targetId).stateList;
    if (states != null) states.removeState(StateId.SHATTER);
  }

  /**
   * Resolves the ice-death rule at the actual lethal hit boundary.
   *
   * <p>FREEZE and COLD are independent states.  A target may be visibly blue
   * while only COLD remains, so the state present on this exact hit is what
   * selects the corpse mode.  The caller invokes this before DeathEvent is
   * dispatched, allowing both server and client corpse systems to observe the
   * SHATTER marker and skip the ordinary death animation.</p>
   */
  private void resolveColdShatterDeath(Missile missile, int targetId,
      CombatSystem.CombatResult combat) {
    if (missile == null || combat == null || !mMonster.has(targetId)
        || !mUnitStates.has(targetId)) return;
    UnitStates component = mUnitStates.get(targetId);
    if (component == null || component.stateList == null) return;
    StateList states = component.stateList;

    boolean coldKillingHit = combat.elementalDamage[CombatSystem.DAMAGE_COLD] > 0;
    boolean frozen = states.hasState(StateId.FREEZE);
    boolean chilled = states.hasState(StateId.COLD);
    boolean shatter = coldKillingHit
        && (frozen || states.hasState(StateId.SHATTER));
    // D2MOO's SUNITDMG_ApplyColdState owns the probabilistic SHATTER marker
    // for ordinary chill packets.  Freeze packets instead arrive with
    // dwColdLen cleared, so ApplyFreezeState installs FREEZE without touching
    // STATE_SHATTER.  The native death presentation treats an actually frozen
    // monster as a guaranteed ice death; project that decision to SHATTER at
    // the lethal boundary so the corpse path can select icebreak.

    if (shatter) {
      mMonster.get(targetId).shatteredAtDeath = true;
      UnitState state = states.addState(StateId.SHATTER, 1, 1, missile.ownerId);
      if (state != null) {
        state.duration = 1;
        state.initialDuration = 1;
        state.needsSync = true;
      }
    } else {
      // A physical/other-element lethal hit must not inherit a stale cold
      // corpse marker from an earlier nonlethal chill.
      states.removeState(StateId.SHATTER);
    }
    log.info("[MONSTER_SHATTER] phase=death_roll entity={} missile={} coldHit={} "
            + "frozen={} chilled={} roll=preserved shatter={}",
        targetId, missile.missile != null ? missile.missile.Missile : "unknown",
        coldKillingHit, frozen, chilled, shatter);
  }

  private static boolean isColdArrow(Missile missile) {
    if (missile == null) return false;
    if (missile.skillId == com.riiablo.engine.server.skill.SkillId.COLD_ARROW) return true;
    return missile.missile != null && "coldarrow".equalsIgnoreCase(missile.missile.Missile);
  }

  private static boolean isIceBlast(Missile missile) {
    if (missile == null) return false;
    if (missile.skillId == com.riiablo.engine.server.skill.SkillId.ICE_BLAST) return true;
    return missile.missile != null && "iceblast".equalsIgnoreCase(missile.missile.Missile);
  }

  private static boolean convertsColdToFreeze(Missile missile) {
    if (isIceBlast(missile)) return true;
    return missile != null && missile.missile != null
        && (missile.missile.pSrvDmgFunc == 2
            || "frze".equalsIgnoreCase(missile.missile.EType)
            || "freeze".equalsIgnoreCase(missile.missile.EType));
  }

  private void resolveGlacialSpikeAreaDamage(int missileId, Missile source,
      Vector2 origin, int struckTargetId) {
    int radius = glacialSpikeRadius(source);
    if (radius <= 0) return;
    Array<Integer> targets = getEntitiesInRange(origin.x, origin.y, radius);
    targets.sort(Integer::compare);
    for (int i = 0; i < targets.size; i++) {
      int targetId = targets.get(i);
      if (targetId == struckTargetId || targetId == source.ownerId
          || !mMonster.has(targetId) || !mPosition.has(targetId)
          || !mAttributesWrapper.has(targetId) || !isAlive(targetId)
          || !isEnemy(source.ownerId, targetId)) continue;
      checkCollisionWithEntity(missileId, source, origin, origin, targetId,
          mPosition.get(targetId), radius, true);
    }
  }

  private int glacialSpikeRadius(Missile missile) {
    if (missile == null || missile.missile == null
        || missile.missile.pSrvHitFunc != 13) return 0;
    int rowRadius = arrayValue(missile.missile.sHitPar, 0);
    if (rowRadius > 0) return rowRadius;
    Skills.Entry skill = missile.skillId >= 0 ? files().skills.get(missile.skillId)
        : files().skills.get("Glacial Spike");
    if (skill == null) return 0;
    return Math.max(1, SkillFormula.evaluate(skill.aurarangecalc, skill,
        Math.max(1, missile.damageLevel)));
  }

  /** Last-line guard for client-created Freezing Arrow children. */
  private void ensureFreezeChildSnapshot(Missile missile, Attributes ownerAttrs) {
    if (missile == null || missile.damageSnapshot || missile.missile == null
        || !"frze".equalsIgnoreCase(missile.missile.EType)
        || !"freezingarrowexp3".equalsIgnoreCase(missile.missile.Missile)) return;
    Skills.Entry skill = files().skills.get("Freezing Arrow");
    if (skill != null) {
      MissileDamageResolver.initializeColdSkillMissile(files(),
          missile, skill, ownerAttrs, Math.max(1, missile.damageLevel));
    }
    missile.freezesTarget = true;
    log.info("[MISSILE_FREEZE_GUARD] missile={} snapshot={} freezesTarget={} cold={}..{}",
        missile.missile.Missile, missile.damageSnapshot, missile.freezesTarget,
        statInt(missile.damage, Stat.coldmindam), statInt(missile.damage, Stat.coldmaxdam));
  }

  private static int statInt(Attributes attrs, short stat) {
    if (attrs == null) return 0;
    StatRef ref = attrs.get(stat);
    return ref != null ? ref.asInt() : 0;
  }

  private static float statFixed(Attributes attrs, short stat) {
    if (attrs == null) return 0;
    StatRef ref = attrs.get(stat);
    return ref != null ? ref.asFixed() : 0f;
  }
  
  /**
   * 判断两个实体是否是敌人
   */
  private boolean isEnemy(int entityId1, int entityId2) {
    // Hirelings retain Monster presentation/components, but D2MOO assigns
    // them their owner's good alignment. Treat them as player-aligned for
    // combat relations so their missiles can hit hostile monsters without
    // becoming hostile to players.
    boolean sourcePlayer = mPlayer.has(entityId1) || mMercenary.has(entityId1)
        || mSummonedPet.has(entityId1);
    boolean targetPlayer = mPlayer.has(entityId2) || mMercenary.has(entityId2)
        || mSummonedPet.has(entityId2);
    boolean sourceMonster = mMonster.has(entityId1);
    boolean targetMonster = mMonster.has(entityId2);
    // Flavie is represented by the native Navi monster row, so she keeps the
    // Monster component even though she is player-aligned.  Ordinary
    // monsters must remain unable to damage one another, but Navi's defensive
    // arrows are allowed to hit the same evil, killable monsters selected by
    // her AI.  This mirrors D2MOO's Navi alignment exception without making
    // every monster-vs-monster missile hostile.
    if (sourceMonster && targetMonster) {
      Monster source = mMonster.get(entityId1);
      Monster target = mMonster.get(entityId2);
      if (source != null && source.monstats != null
          && source.monstats.hcIdx == MonsterType.NAVI) {
        return target != null && target.monstats != null
            && target.monstats.Align == 0
            && !target.converted
            && target.monstats.killable
            && !target.monstats.npc;
      }
    }
    if (sourceMonster && mMonster.get(entityId1).converted) {
      return targetMonster && !mMonster.get(entityId2).converted;
    }
    if (targetMonster && mMonster.get(entityId2).converted) {
      return !sourcePlayer && sourceMonster && !mMonster.get(entityId1).converted;
    }
    if (!sourcePlayer && !sourceMonster) return false;
    if (!targetPlayer && !targetMonster) return false;
    boolean enemy = CombatOwnership.canDamage(world, partyManager, entityId1, entityId2,
        sourcePlayer, targetPlayer);
    if (sourcePlayer && targetPlayer && !enemy) {
      log.info("[PVP] phase=missile_reject source={} target={} reason=not_hostile",
          entityId1, entityId2);
    }
    return enemy;
  }
  
  /**
   * 获取范围内的实体
   * 使用 ECS 的 AspectSubscriptionManager 查询所有有 Monster 和 Position 的实体
   */
  private Array<Integer> getEntitiesInRange(float x, float y, float radius) {
    Array<Integer> result = new Array<>();
    
    // 检查玩家
    com.artemis.AspectSubscriptionManager subscriptionManager = world.getAspectSubscriptionManager();
    com.artemis.EntitySubscription playerSubscription = subscriptionManager.get(Aspect.all(Player.class, Position.class));
    IntBag playerEntities = playerSubscription.getEntities();
    
    for (int i = 0; i < playerEntities.size(); i++) {
      int playerId = playerEntities.get(i);
      if (mPosition.has(playerId)) {
        Position playerPos = mPosition.get(playerId);
        if (playerPos.position.dst(x, y) <= radius) {
          result.add(playerId);
        }
      }
    }
    
    // 使用 AspectSubscriptionManager 查询所有有 Monster 和 Position 的实体
    com.artemis.EntitySubscription subscription = subscriptionManager.get(Aspect.all(Monster.class, Position.class));
    IntBag entities = subscription.getEntities();
    
    for (int i = 0; i < entities.size(); i++) {
      int entityId = entities.get(i);
      if (mPosition.has(entityId)) {
        Position pos = mPosition.get(entityId);
        if (pos.position.dst(x, y) <= radius) {
          result.add(entityId);
        }
      }
    }
    
    return result;
  }
}
