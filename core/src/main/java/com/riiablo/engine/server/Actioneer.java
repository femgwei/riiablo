package com.riiablo.engine.server;

import com.artemis.ComponentMapper;
import com.artemis.Aspect;
import com.artemis.utils.IntBag;
import net.mostlyoriginal.api.event.common.EventSystem;
import net.mostlyoriginal.api.event.common.Subscribe;
import net.mostlyoriginal.api.system.core.PassiveSystem;

import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.utils.IntSet;
import com.badlogic.gdx.utils.IntIntMap;

import com.riiablo.Riiablo;
import com.riiablo.attributes.Attributes;
import com.riiablo.attributes.Stat;
import com.riiablo.attributes.StatRef;
import com.riiablo.codec.excel.Skills;
import com.riiablo.codec.excel.Armor;
import com.riiablo.codec.excel.Missiles;
import com.riiablo.codec.excel.MonStats;
import com.riiablo.codec.excel.Weapons;
import com.riiablo.engine.EntityFactory;
import com.riiablo.engine.server.combat.CombatSystem;
import com.riiablo.engine.server.combat.MonsterModeDamageResolver;
import com.riiablo.engine.server.combat.StatusEffectApplier;
import com.riiablo.engine.server.combat.CombatPositionHistory;
import com.riiablo.engine.server.combat.NativeMeleeDistance;
import com.riiablo.engine.server.item.ItemDurabilityManager;
import com.riiablo.engine.server.missile.MissileDamageResolver;
import com.riiablo.engine.server.skill.SkillFormula;
import com.riiablo.engine.server.skill.AssassinSkills;
import com.riiablo.engine.server.skill.PaladinSkills;
import com.riiablo.engine.server.skill.SkillId;
import com.riiablo.engine.server.skill.BarbarianSkills;
import com.riiablo.engine.server.skill.DruidSkills;
import com.riiablo.engine.server.skill.NecromancerSkills;
import com.riiablo.engine.server.skill.AmazonSkills;
import com.riiablo.engine.server.skill.NativeSkillResolver;
import com.riiablo.engine.server.skill.CorpseConsumption;
import com.riiablo.engine.Engine;
import com.riiablo.item.Item;
import com.riiablo.item.BodyLoc;
import com.riiablo.item.Type;
import com.riiablo.engine.server.component.Angle;
import com.riiablo.engine.server.component.AttributesWrapper;
import com.riiablo.engine.server.component.Box2DBody;
import com.riiablo.engine.server.component.Casting;
import com.riiablo.engine.server.component.Corpse;
import com.riiablo.engine.server.component.Missile;
import com.riiablo.engine.server.component.FrenzyRuntime;
import com.riiablo.engine.server.component.WhirlwindRuntime;
import com.riiablo.engine.server.component.Class;
import com.riiablo.engine.server.component.Monster;
import com.riiablo.engine.server.component.Mercenary;
import com.riiablo.engine.server.component.NativeUnitFlags;
import com.riiablo.engine.server.component.NativeTargeting;
import com.riiablo.engine.server.component.MovementModes;
import com.riiablo.engine.server.component.Leap;
import com.riiablo.engine.server.component.Position;
import com.riiablo.engine.server.component.Pathfind;
import com.riiablo.engine.server.component.Player;
import com.riiablo.engine.server.component.Sequence;
import com.riiablo.engine.server.component.Running;
import com.riiablo.engine.server.component.SummonedPet;
import com.riiablo.engine.server.component.Target;
import com.riiablo.engine.server.component.UnitStates;
import com.riiablo.engine.server.state.StateId;
import com.riiablo.engine.server.state.StateList;
import com.riiablo.engine.server.state.UnitState;
import com.riiablo.engine.server.party.PartyManager;
import com.riiablo.engine.server.party.CombatOwnership;
import com.riiablo.engine.server.monster.MonsterRank;
import com.riiablo.engine.server.monster.MonsterUniqueModifiers;
import com.riiablo.engine.server.component.Size;
import com.riiablo.engine.server.component.AnimData;
import com.riiablo.engine.server.component.CofReference;
import com.riiablo.engine.server.component.MapWrapper;
import com.riiablo.engine.server.event.AnimDataFinishedEvent;
import com.riiablo.engine.server.event.AnimDataKeyframeEvent;
import com.riiablo.engine.server.event.DamageEvent;
import com.riiablo.engine.server.combat.DamageSettlement;
import com.riiablo.engine.server.event.MeleeAttackEvent;
import com.riiablo.engine.server.event.DeathEvent;
import com.riiablo.engine.server.event.SkillCastEvent;
import com.riiablo.engine.server.event.SkillDoEvent;
import com.riiablo.engine.server.event.SkillStartEvent;
import com.riiablo.logger.LogManager;
import com.riiablo.logger.Logger;
import com.riiablo.save.ItemData;
import com.riiablo.skill.SkillCodes;
import com.riiablo.map.Map;
import com.riiablo.map.DT1;

public class Actioneer extends PassiveSystem {
  private final ItemDurabilityManager itemDurabilityManagerResolver = new ItemDurabilityManager();
  private final CombatSystem combatSystemResolver = new CombatSystem();
  @com.artemis.annotations.Wire(name = "serverContext", failOnNull = false)
  protected ServerGameplayContext serverContext;

  private com.riiablo.Files files() {
    return serverContext != null ? serverContext.files() : Riiablo.files;
  }

  private int gameSeed() {
    return serverContext != null ? serverContext.gameSeed() : Riiablo.gameSeed;
  }

  private NativeRng combatRng;
  private NativeRng combatRng() {
    if (combatRng == null) combatRng = NamedRngStreams.open(gameSeed(), "actioneer-combat", 0);
    return combatRng;
  }
  private int roll(int bound) { return combatRng().nextInt(bound); }

  private static final Logger log = LogManager.getLogger(Actioneer.class);
  private boolean lastCastAccepted;

  protected ComponentMapper<Class> mClass;
  protected ComponentMapper<Sequence> mSequence;
  protected ComponentMapper<Running> mRunning;
  protected ComponentMapper<MovementModes> mMovementModes;
  protected ComponentMapper<Casting> mCasting;
  protected ComponentMapper<FrenzyRuntime> mFrenzyRuntime;
  protected ComponentMapper<WhirlwindRuntime> mWhirlwindRuntime;
  protected ComponentMapper<Angle> mAngle;
  protected ComponentMapper<AttributesWrapper> mAttributesWrapper;
  protected ComponentMapper<Target> mTarget;
  protected ComponentMapper<com.riiablo.engine.server.component.Velocity> mVelocity;
  protected ComponentMapper<Monster> mMonster;
  protected ComponentMapper<NativeUnitFlags> mNativeUnitFlags;
  protected ComponentMapper<Player> mPlayer;
  protected ComponentMapper<Mercenary> mMercenary;
  protected ComponentMapper<SummonedPet> mSummonedPet;
  protected ComponentMapper<com.riiablo.engine.server.component.Missile> mMissile;
  protected ComponentMapper<Corpse> mCorpse;
  protected ComponentMapper<UnitStates> mUnitStates;
  protected ComponentMapper<Leap> mLeap;
  protected ComponentMapper<Size> mSize;
  protected ComponentMapper<AnimData> mAnimData;
  protected ComponentMapper<CofReference> mCofReference;
  protected ComponentMapper<Pathfind> mPathfind;
  protected ComponentMapper<MapWrapper> mMapWrapper;
  protected ComponentMapper<com.riiablo.engine.server.component.Interactable> mInteractable;

  @com.artemis.annotations.Wire(name = "partyManager", failOnNull = false)
  protected PartyManager partyManager;

  @com.artemis.annotations.Wire(name = "factory")
  protected EntityFactory factory;

  // teleport-specific components
  protected ComponentMapper<Position> mPosition;
  protected ComponentMapper<Box2DBody> mBox2DBody;

  protected EventSystem events;
  protected Pathfinder pathfinder;
  @com.artemis.annotations.Wire(name = "map")
  protected Map map;
  @com.artemis.annotations.Wire(name = "combatPositionHistory", failOnNull = false)
  protected CombatPositionHistory combatPositionHistory;

  /** Entity IDs for whom the last attack target died; must release before next attack. */
  private final IntSet lastAttackTargetDied = new IntSet();
  /** Advancing per-unit stream used by native progressive field placement. */
  private final IntIntMap assassinProgressiveSeeds = new IntIntMap();
  /** Advancing per-caster Conversion stream; repeated casts must consume new rolls. */
  private final IntIntMap conversionSeeds = new IntIntMap();

  public boolean didLastAttackTargetDie(int entityId) {
    return lastAttackTargetDied.contains(entityId);
  }

  public void clearLastAttackTargetDied(int entityId) {
    lastAttackTargetDied.remove(entityId);
  }

  /**
   * Stops a held normal bow attack as soon as one of its arrows kills a unit.
   *
   * <p>Point-targeted bow shots legitimately carry INVALID_ENTITY as their
   * casting target, so the animation-finished target-death check cannot see
   * the victim.  The missile collision path calls this hook at the lethal
   * impact instead.</p>
   */
  public void markLastRangedAttackTargetDied(int entityId, int skillId) {
    if (skillId != SkillCodes.attack || !mPlayer.has(entityId)
        || !isPlayerRangedNormalAttack(entityId)) return;
    lastAttackTargetDied.add(entityId);
    // The lethal arrow can arrive before the attack COF reaches its finished
    // callback. End that sequence now so its remaining keyframes cannot
    // produce post-death swing animations or extra arrows.
    if (mCasting.has(entityId) && mCasting.get(entityId).skillId == skillId) {
      mCasting.remove(entityId);
      if (mSequence.has(entityId)) mSequence.remove(entityId);
    }
    if (mTarget.has(entityId)) mTarget.remove(entityId);
    log.info("[ATTACK_ANIM] target_died entity={} skill={} reason=ranged_missile_impact",
        entityId, skillId);
  }

  public void moveTo(int entityId, Vector2 targetVec) {
    // Don't allow movement if entity doesn't have Velocity component (e.g., dead player)
    if (!mVelocity.has(entityId)) {
      return;
    }
    Casting casting = mCasting.get(entityId);
    if (casting != null && casting.chargeInitialized) cancelCasting(entityId, "movement_order");
    // A ground command replaces entity-follow/interaction intent. Leaving the
    // old Target attached lets release handling revive a stale target while
    // the player is already following a new ground path.
    mTarget.remove(entityId);
    pathfinder.findPath(entityId, targetVec, true);
  }

  public void moveTo(int entityId, int targetId) {
    // Don't allow movement if entity doesn't have Velocity component (e.g., dead player)
    if (!mVelocity.has(entityId)) {
      return;
    }
    if (targetId == Engine.INVALID_ENTITY) {
      mTarget.remove(entityId);
      moveTo(entityId, null);
    } else {
      Casting casting = mCasting.get(entityId);
      if (casting != null && casting.chargeInitialized) cancelCasting(entityId, "movement_order");
      mTarget.create(entityId).target = targetId;
      Vector2 destination = mPosition.get(targetId).position;
      // NPCs, waypoints and objects are interaction targets, not walkable
      // coordinates. Their centre can be occupied by the unit/object itself,
      // so pathing to the centre either fails or stops short without ever
      // entering the interaction range. Pick a free point on the source side
      // of the target and retain the target entity for range checking.
      if (mInteractable.has(targetId) && mPosition.has(entityId)) {
        com.riiablo.engine.server.component.Interactable interactable =
            mInteractable.get(targetId);
        Size sourceSize = mSize.get(entityId);
        float range = InteractionRange.effective(interactable, sourceSize);
        Vector2 source = mPosition.get(entityId).position;
        float distance = source.dst(destination);
        if (!InteractionRange.contains(distance, interactable, sourceSize)) {
          Vector2 approach = new Vector2(source).sub(destination).nor()
              .scl(Math.max(0.5f, range - 0.75f)).add(destination);
          if (map != null) {
            Map.Zone zone = map.getZone(approach);
            Vector2 free = new Vector2();
            int size = mSize.has(entityId) ? mSize.get(entityId).size : Size.MEDIUM;
            if (zone != null && zone.findFreeCoordinates(approach, size, 6, true, free)) {
              approach.set(free);
            }
          }
          log.info("[INTERACTION_APPROACH] source={} target={} distance={} range={} destination=({}, {})",
              entityId, targetId, distance, range, approach.x, approach.y);
          destination = approach;
        }
      }
      pathfinder.findPath(entityId, destination, true, targetId);
    }
  }

  /** Turns a unit toward an interaction target without changing movement. */
  public void faceTarget(int entityId, int targetId) {
    if (!mPosition.has(entityId) || !mPosition.has(targetId) || !mAngle.has(entityId)) return;
    Vector2 direction = new Vector2(mPosition.get(targetId).position)
        .sub(mPosition.get(entityId).position);
    if (!direction.isZero(0.0001f)) mAngle.get(entityId).target.set(direction).nor();
  }

  private boolean canCast(int entityId) {
    // A movement sequence is interruptible by a new player action. An active
    // cast/attack sequence is not, because its keyframe events must finish.
    return !mCasting.has(entityId);
  }

  public boolean canInterrupt(int entityId) {
    return !mCasting.has(entityId);
  }
  
  public boolean hasCasting(int entityId) {
    return mCasting.has(entityId);
  }
  
  public boolean hasSequence(int entityId) {
    return mSequence.has(entityId);
  }

  public boolean hasArcticBlastSequence(int entityId) {
    Sequence sequence = mSequence.get(entityId);
    return sequence != null && sequence.nativeArcticBlast && mCasting.has(entityId);
  }

  /** Local fixed-step input and repeated network cast requests share this keepalive. */
  public boolean updateArcticBlastInput(int entityId, boolean held, int targetId, Vector2 target) {
    if (!hasArcticBlastSequence(entityId)) return false;
    if (!isAlive(entityId)) return false;
    Sequence sequence = mSequence.get(entityId);
    sequence.nativeArcticInputLease = held ? 2 : 0;
    if (held) {
      Casting casting = mCasting.get(entityId);
      casting.targetId = targetId >= 0 && isAlive(targetId) ? targetId : Engine.INVALID_ENTITY;
      if (target != null) casting.targetVec.set(target);
      if (mAngle.has(entityId) && mPosition.has(entityId)) {
        Vector2 facing = new Vector2(casting.targetVec).sub(mPosition.get(entityId).position);
        if (!facing.isZero()) mAngle.get(entityId).target.set(facing).nor();
      }
    }
    return true;
  }

  /** Cancels a locally predicted network cast after an authoritative reject. */
  public void cancelCasting(int entityId, String reason) {
    if (entityId == Engine.INVALID_ENTITY) return;
    boolean hadCasting = mCasting.has(entityId);
    boolean hadSequence = mSequence.has(entityId);
    boolean arctic = hadSequence && mSequence.get(entityId).nativeArcticBlast;
    if (hadCasting && mCasting.get(entityId).skillId == SkillId.CONCENTRATE) {
      clearConcentrate(entityId);
    }
    if (hadCasting) {
      Casting casting = mCasting.get(entityId);
      if (casting.diabRun != null || casting.chargeInitialized) pathfinder.findPath(entityId, null);
    }
    if (hadCasting) mCasting.remove(entityId);
    if (hadSequence) mSequence.remove(entityId);
    if (arctic) {
      UnitStates states = mUnitStates.get(entityId);
      if (states != null && states.stateList != null) states.stateList.removeState(StateId.INFERNO);
      if (mCofReference.has(entityId)) {
        mCofReference.get(entityId).sequenceFrame = -1;
        CofManager manager = world.getSystem(CofManager.class);
        if (manager != null && mMovementModes.has(entityId)) manager.setMode(entityId, mMovementModes.get(entityId).NU);
      }
    }
    if (mTarget.has(entityId)) mTarget.remove(entityId);
    if (hadCasting || hadSequence) {
      log.info("[SKILL_CAST] phase=authoritative_cancel entity={} reason={}",
          entityId, reason == null ? "unknown" : reason);
    }
  }

  public void cast(int entityId, int skillId, int targetId, Vector2 targetVec) {
    castInternal(entityId, skillId, targetId, targetVec, (byte) Engine.INVALID_MODE,
        currentCombatTick());
  }

  /** Starts a local cast and reports the authoritative SkillCast validation result. */
  public boolean castAndReport(int entityId, int skillId, int targetId, Vector2 targetVec) {
    lastCastAccepted = false;
    cast(entityId, skillId, targetId, targetVec);
    return lastCastAccepted;
  }

  /** Starts a cast against the exact authoritative position frame chosen by D2GS. */
  public void castAtTick(
      int entityId, int skillId, int targetId, Vector2 targetVec, long snapshotTick) {
    castInternal(entityId, skillId, targetId, targetVec, (byte) Engine.INVALID_MODE,
        snapshotTick);
  }

  /** Casts with an explicit native animation mode (used by hireling AI). */
  public void castWithMode(int entityId, int skillId, byte mode, int targetId, Vector2 targetVec) {
    castInternal(entityId, skillId, targetId, targetVec, mode, currentCombatTick());
  }

  private void castInternal(int entityId, int skillId, int targetId, Vector2 targetVec,
      byte requestedMode, long snapshotTick) {
    if (skillId == SkillId.ARCTIC_BLAST && hasArcticBlastSequence(entityId)) {
      lastCastAccepted = updateArcticBlastInput(entityId, true, targetId, targetVec);
      return;
    }
    if (!canCast(entityId)) {
      log.info("[SKILL_CAST] rejected_busy entity={} skill={} casting={} sequence={}",
          entityId, skillId, mCasting.has(entityId), mSequence.has(entityId));
      return;
    }
    if (mAttributesWrapper.has(entityId)) {
      StatRef hp = mAttributesWrapper.get(entityId).attrs.get(Stat.hitpoints, StatRef.obtain());
      if (hp != null && hp.asFixed() <= 0f) {
        log.info("[ATTACK_ANIM] rejected_dead entity={} skill={} target={}", entityId, skillId, targetId);
        return;
      }
    }
    boolean player = mPlayer.has(entityId);
    boolean rangedNormalAttack = player && isPlayerRangedNormalAttack(entityId);
    final Skills.Entry skill = files().skills.get(skillId);
    boolean lightningStrike = isLightningStrikeSkill(skill);
    boolean requiresMeleeRange = requiresNormalMeleeCastRange(
        skillId, targetId, player, rangedNormalAttack)
        || lightningStrike && targetId != Engine.INVALID_ENTITY;
    if ((lightningStrike && targetId == Engine.INVALID_ENTITY)
        || (requiresMeleeRange
            && !isInMeleeRangeAtTick(entityId, targetId, 0, snapshotTick))) {
      log.info("[ATTACK_ANIM] phase=reject entity={} skill={} target={} "
              + "reason=melee_out_of_range tick={}",
          entityId, skillId, targetId, snapshotTick);
      return;
    }
    moveTo(entityId, Engine.INVALID_ENTITY);
    log.traceEntry("cast(entityId: {}, skillId: {} ({}), targetId: {}, targetVec: {})",
        entityId, skillId, skill, targetId, targetVec);

    // Check if this is a throwing attack:
    // 1. Skill ID is throw_ (2) or left_hand_throw (4)
    // 2. OR cltdofunc is 3 or 5 (throw missile functions)
    // 3. OR equipped weapon is throwable (javelin, throwing knife, throwing axe)
    boolean isThrowSkill = (skillId == SkillCodes.throw_ || skillId == SkillCodes.left_hand_throw);
    boolean isThrowFunc = (skill != null && (skill.cltdofunc == 3 || skill.cltdofunc == 5));
    
    // A throwable weapon does not make the normal Attack skill a throw. In
    // Diablo II, a javelin/throwing knife/throwing axe can still be used for a
    // point-blank melee Attack; only explicit Throw skills (or throw functions
    // in Skills.txt) create a missile and consume quantity here.
    boolean isThrowAttack = NativeSkillResolver.isThrowableSkill(skill);

    if (mClass.has(entityId) && mClass.get(entityId).type == Class.Type.PLR
        && mPlayer.has(entityId) && mPlayer.get(entityId).data != null) {
      com.riiablo.save.ItemData items = mPlayer.get(entityId).data.getItems();
      Item rangedWeapon = items.getEquippedRangedWeapon();
      if (ServerSkillSystem.isAmazonBowSkill(skill) && rangedWeapon == null) {
        log.info("[RANGED_AMMO] phase=cast_reject entity={} skill={} reason=no_ranged_weapon",
            entityId, skillId);
        return;
      }
      if (ServerSkillSystem.requiresRangedAmmo(skill, rangedWeapon)) {
        Item ammo = items.getEquippedAmmo(rangedWeapon);
        if (!ServerSkillSystem.hasQuantity(ammo)) {
          log.info("[RANGED_AMMO] phase=cast_reject entity={} skill={} weapon={} ammo={} reason={}",
              entityId, skillId, rangedWeapon.code, ammo != null ? ammo.code : "none",
              ammo == null ? "missing" : "empty");
          return;
        }
      }
      if (NativeSkillResolver.isAmazonJavelinSkill(skill)
          && items.getEquippedJavelinWeapon() == null) {
        // Skills.txt's Amazon javelin/spear tree cannot be executed with a
        // bow.  Keep this check in the action path as well as the authoritative
        // SkillCast validator so a stale client cannot start a bow Jab/SQ
        // animation that has no legal melee weapon behind it.
        log.info("[AMAZON_WEAPON] phase=cast_reject entity={} skill={} reason=requires_javelin_or_spear",
            entityId, skillId);
        return;
      }
      if (NativeSkillResolver.consumesJavelinQuantity(skill)
          && !hasPositiveQuantity(items.getEquippedThrowableWeapon())) {
        log.info("[JAVELIN_AMMO] phase=cast_reject entity={} skill={} reason=empty_quantity",
            entityId, skillId);
        return;
      }
    }

    if (skillId == SkillId.DOUBLE_SWING && (!hasTwoFrenzyWeapons(entityId)
        || !isInMeleeRangeAtTick(entityId, targetId, 0, snapshotTick))) return;
    if (skillId == SkillId.DOUBLE_THROW && (!mPlayer.has(entityId)
        || mPlayer.get(entityId).data == null
        || !hasPositiveQuantity(mPlayer.get(entityId).data.getItems().getEquippedThrowableWeapon(BodyLoc.RARM))
        || !hasPositiveQuantity(mPlayer.get(entityId).data.getItems().getEquippedThrowableWeapon(BodyLoc.LARM)))) return;

    if (skill != null && skill.srvdofunc == 9 && !hasTwoFrenzyWeapons(entityId)) {
      log.info("[FRENZY] phase=cast_reject entity={} skill={} reason=requires_two_melee_weapons",
          entityId, skillId);
      return;
    }

    // Keep one authoritative snapshot in the log before the animation starts.
    // This lets us distinguish an equipment/stat aggregation problem from a
    // missile collision or damage-calculation problem without changing combat
    // behaviour.
    if (isThrowAttack && mClass.has(entityId) && mClass.get(entityId).type == Class.Type.PLR) {
      Item weapon = getThrowableWeapon(entityId);
      int quantity = -1;
      int itemThrowMin = 0;
      int itemThrowMax = 0;
      if (weapon != null && weapon.attrs != null) {
        StatRef qty = weapon.attrs.base().get(Stat.quantity, StatRef.obtain());
        StatRef min = weapon.attrs.base().get(Stat.item_throw_mindamage, StatRef.obtain());
        StatRef max = weapon.attrs.base().get(Stat.item_throw_maxdamage, StatRef.obtain());
        quantity = qty != null ? qty.asInt() : -1;
        itemThrowMin = min != null ? min.asInt() : 0;
        itemThrowMax = max != null ? max.asInt() : 0;
      }
      log.info("[THROW_ATTACK] phase=cast entity={} skill={} target={} skillThrow={} funcThrow={} "
              + "weaponCode={} weaponType={} quantity={} itemThrowMin={} itemThrowMax={}",
          entityId, skillId, targetId, isThrowSkill, isThrowFunc,
          weapon != null ? weapon.code : "none",
          weapon != null && weapon.type != null ? weapon.type : "none",
          quantity, itemThrowMin, itemThrowMax);
    }
    
    // For players, check if equipped weapon is throwable and has quantity
    if (isThrowAttack && mClass.has(entityId) && mClass.get(entityId).type == Class.Type.PLR) {
      Item weapon = getThrowableWeapon(entityId);
      
      if (weapon != null && weapon.base != null) {
        // Check quantity. The helper already selected a throwable weapon from
        // either active hand, so an unrelated melee RARM item cannot block a
        // valid throwable weapon in LARM.
        StatRef quantity = weapon.attrs.base().get(Stat.quantity);
        if (quantity == null || quantity.asInt() <= 0) {
          log.info("[THROW_ATTACK] phase=reject entity={} skill={} reason=empty_quantity weaponCode={}",
              entityId, skillId, weapon.code);
          return; // Cannot throw, no quantity
        }
      } else {
        log.info("[THROW_ATTACK] phase=reject entity={} skill={} reason=no_throwable_weapon",
            entityId, skillId);
        return; // No weapon equipped
      }
    }

    targetVec = targetVec != null ? targetVec.cpy() : Vector2.Zero;
    final Class.Type type = mClass.get(entityId).type;
    byte mode = requestedMode != Engine.INVALID_MODE
        ? requestedMode : (byte) getMode(skill, type);
    log.trace("mode: {}", mode);
    if (mode == Engine.INVALID_MODE) {
      mode = (byte) type.getMode("SC");
      log.trace("mode changed to {} because it was invalid", mode);
    }

    Vector2 entityPos = mPosition.get(entityId).position;
    mAngle.get(entityId).target.set(targetVec).sub(entityPos).nor();
    Sequence actionSequence = mSequence.create(entityId)
        .sequence(mode, mMovementModes.get(entityId).NU);
    actionSequence.doubleSwing = type == Class.Type.PLR
        && (skillId == SkillId.DOUBLE_SWING || skillId == SkillId.FRENZY);
    actionSequence.doubleThrow = type == Class.Type.PLR && skillId == SkillId.DOUBLE_THROW;
    actionSequence.playerSmite = type == Class.Type.PLR && skillId == SkillId.SMITE;
    actionSequence.playerZeal = type == Class.Type.PLR && skillId == SkillId.ZEAL;
    actionSequence.playerSacrifice = type == Class.Type.PLR && skillId == SkillId.SACRIFICE;
    actionSequence.playerVengeance = type == Class.Type.PLR && skillId == SkillId.VENGEANCE;
    actionSequence.playerConversion = type == Class.Type.PLR && skillId == SkillId.CONVERSION;
    actionSequence.playerHolyShield = type == Class.Type.PLR && skillId == SkillId.HOLY_SHIELD;
    actionSequence.playerHolyBolt = type == Class.Type.PLR && skillId == SkillId.HOLY_BOLT;
    actionSequence.playerBlessedHammer = type == Class.Type.PLR && skillId == SkillId.BLESSED_HAMMER;
    actionSequence.playerFistOfHeavens = type == Class.Type.PLR && skillId == SkillId.FIST_OF_THE_HEAVENS;
    if (type == Class.Type.PLR && nativeArcticBlast(skill)) {
      actionSequence.nativeArcticBlast = true;
      actionSequence.nativeArcticFirstTick = true;
      actionSequence.nativeArcticRemaining = NativeArcticBlastSequence.LENGTH;
      actionSequence.nativeArcticInputLease = 2;
    }
    LeapSystem leapSystem = world.getSystem(LeapSystem.class);
    if (type == Class.Type.PLR && (skill.Id == SkillId.LEAP || skill.Id == SkillId.LEAP_ATTACK)
        && (leapSystem == null || leapSystem.isAuthoritative())) {
      actionSequence.nativeLeap = true;
      actionSequence.nativeLeapAttack = skill.Id == SkillId.LEAP_ATTACK;
      actionSequence.nativeLeapWeaponClass = mCofReference.has(entityId)
          ? mCofReference.get(entityId).wclass : Engine.WEAPON_HTH;
    }
    // Jab is a native SQ sequence.  Keep its hard-coded sequence cursor on
    // the authoritative server instead of replaying complete A1/A2 COFs.
    if (type == Class.Type.PLR && skill.Id == SkillId.JAB
        && "SQ".equalsIgnoreCase(skill.anim) && mCofReference.has(entityId)) {
      actionSequence.nativeJab(mCofReference.get(entityId).wclass);
    }
    mCasting.create(entityId).set(skillId, targetId, targetVec, snapshotTick);
    SkillCastEvent castEvent = SkillCastEvent.obtain(entityId, skillId, targetId, targetVec);
    events.dispatch(castEvent);
    lastCastAccepted = castEvent.accepted;
    if (!castEvent.accepted) {
      log.debug("Skill cast rejected by server: entity={}, skill={}, resultCode={}, manaCost={}",
          entityId, skillId, castEvent.resultCode, castEvent.manaCost);
      mCasting.remove(entityId);
      mSequence.remove(entityId);
      return;
    }

    events.dispatch(SkillStartEvent.obtain(entityId, skillId, targetId, targetVec, skill.srvstfunc, skill.cltstfunc));
  }

  /** Runs Skills.txt server-start functions for both player and AI cast entry points. */
  @Subscribe
  public void onSkillStart(SkillStartEvent event) {
    if (event == null || event.entityId == Engine.INVALID_ENTITY) return;
    srvstfunc(event.entityId, event.srvstfunc, event.targetId, event.targetVec);
  }

  int getMode(Skills.Entry skill, Class.Type type) {
    switch (type) {
      case MON: return type.getMode(skill.monanim);
      case PLR: {
        if (nativeArcticBlast(skill)) return Engine.Player.MODE_S1;
        if (skill.Id == SkillId.DOUBLE_THROW) return Engine.Player.MODE_TH;
        if (skill.Id == SkillId.LEAP || skill.Id == SkillId.LEAP_ATTACK) return Engine.Player.MODE_S1;
        int mode = type.getMode(skill.anim);
        // Player SQ is a hard-coded native sequence rather than a COF mode.
        // Start with Skills.txt's transition animation instead of SC.
        if (mode == Engine.INVALID_MODE && "SQ".equalsIgnoreCase(skill.anim)) {
          mode = type.getMode(skill.seqtrans);
        }
        return mode;
      }
      default:
        log.error("Unsupported mode translation for class type: " + type);
        return type.getMode(skill.anim);
    }
  }

  private static boolean nativeArcticBlast(Skills.Entry skill) {
    return skill != null && skill.Id == SkillId.ARCTIC_BLAST && skill.seqnum == 18
        && "SQ".equalsIgnoreCase(skill.anim) && skill.srvstfunc == 11 && skill.srvdofunc == 19;
  }

  /**
   * @param seq specific sequence or {@code -1} to use default sequence
   * @param mode specific mode or {@link Engine#INVALID_MODE} to use default mode
   */
  public void cast(int entityId, int skillId, byte seq, byte mode, int targetId, Vector2 targetVec) {
    cast(entityId, skillId, targetId, targetVec);
  }

  public void attack(int entityId, byte seq, byte mode, int targetId, Vector2 targetVec) {
    cast(entityId, SkillCodes.attack, seq, mode, targetId, targetVec);
  }

  /**
   * D2MOD: UNITS_GetMeleeRange(D2UnitStrc* pUnit)
   * Gets the melee range for an entity based on its type:
   * - Player: Returns RangeAdder from equipped weapon (0 if no weapon)
   * - Monster: Returns MeleeRng from MonStats2
   * - Default: Returns 0
   */
  public int getMeleeRange(int entityId) {
    if (!mClass.has(entityId)) return 0;
    
    Class.Type type = mClass.get(entityId).type;
    switch (type) {
      case PLR:
        if (mPlayer.has(entityId) && mPlayer.get(entityId).data != null) {
          Item weapon = mPlayer.get(entityId).data.getItems().getEquipped(BodyLoc.RARM);
          if (weapon == null) {
            weapon = mPlayer.get(entityId).data.getItems().getEquipped(BodyLoc.LARM);
          }
          if (weapon != null && weapon.base instanceof Weapons.Entry) {
            return Math.max(0, ((Weapons.Entry) weapon.base).RangeAdder);
          }
        }
        return 0;
      case MON:
        // D2MOD: For monsters, get MeleeRng from MonStats2
        if (mMonster.has(entityId)) {
          Monster monster = mMonster.get(entityId);
          if (monster.monstats2 != null) {
            if (monster.monstats2.MeleeRng == 255) {
              CofReference reference = mCofReference.get(entityId);
              return reference != null && "2HT".equalsIgnoreCase(
                  Engine.getWClass(reference.wclass)) ? 2 : 0;
            }
            return Math.max(0, monster.monstats2.MeleeRng);
          }
        }
        return 0;
      default:
        return 0;
    }
  }

  /**
   * D2MOD: UNITS_IsInMeleeRange(D2UnitStrc* pUnit1, D2UnitStrc* pUnit2, int nRangeBonus)
   * Checks if attacker is within melee range of target.
   * Formula: UNITS_GetMeleeRange(pUnit1) + nRangeBonus + 1 >= distance
   * 
   * @param attackerId The attacking entity
   * @param targetId The target entity
   * @param rangeBonus Additional range bonus (for players: 3, for monsters: 0)
   * @return true if attacker is within melee range of target
   */
  public boolean isInMeleeRange(int attackerId, int targetId, int rangeBonus) {
    if (attackerId == Engine.INVALID_ENTITY || targetId == Engine.INVALID_ENTITY) {
      return false;
    }
    if (!mPosition.has(attackerId) || !mPosition.has(targetId)) {
      return false;
    }
    
    long tick = currentCombatTick();
    Casting casting = mCasting.get(attackerId);
    if (casting != null && casting.positionSnapshotTick > 0L) {
      tick = casting.positionSnapshotTick;
    }
    return isInMeleeRangeAtTick(attackerId, targetId, rangeBonus, tick);
  }

  public boolean isInMeleeRangeAtTick(
      int attackerId, int targetId, int rangeBonus, long tick) {
    if (attackerId == Engine.INVALID_ENTITY || targetId == Engine.INVALID_ENTITY
        || !mPosition.has(attackerId) || !mPosition.has(targetId)) return false;
    int meleeRange = getMeleeRange(attackerId);
    if (combatPositionHistory != null && tick > 0L) {
      CombatPositionHistory.RangeResult result = combatPositionHistory.meleeRange(
          attackerId, targetId, meleeRange, rangeBonus, tick);
      if (result == CombatPositionHistory.RangeResult.MISSING_SNAPSHOT) {
        // Room activation can create an entity after the fixed-tick history
        // was captured. Native D2 evaluates the current unit positions in
        // that case; rejecting the attack makes every newly awakened monster
        // lose its first melee swing. Keep historical validation whenever a
        // snapshot exists, and use the current authoritative ECS positions
        // only for this initialization gap.
        log.debug("[MELEE_RANGE] phase=fallback source={} target={} tick={} "
                + "reason=missing_snapshot using=current_positions", attackerId, targetId, tick);
        return currentMeleeRange(attackerId, targetId, meleeRange, rangeBonus);
      }
      return result == CombatPositionHistory.RangeResult.IN_RANGE;
    }

    Position attacker = mPosition.get(attackerId);
    Position target = mPosition.get(targetId);
    int attackerSize = mSize.has(attackerId) ? mSize.get(attackerId).size : Size.INSIGNIFICANT;
    int targetSize = mSize.has(targetId) ? mSize.get(targetId).size : Size.INSIGNIFICANT;
    return NativeMeleeDistance.isInRange(
        Math.round(attacker.position.x), Math.round(attacker.position.y), attackerSize,
        Math.round(target.position.x), Math.round(target.position.y), targetSize,
        meleeRange, rangeBonus);
  }

  /** Starts target movement and reports whether a path was installed. */
  public boolean tryMoveTo(int entityId, int targetId) {
    if (!mVelocity.has(entityId)) return false;
    moveTo(entityId, targetId);
    return mPathfind.has(entityId);
  }

  /** Starts a ground movement command and reports whether a path was installed. */
  public boolean tryMoveTo(int entityId, Vector2 target) {
    if (!mVelocity.has(entityId)) return false;
    moveTo(entityId, target);
    return mPathfind.has(entityId);
  }

  /** Native pet follow run: path first, then install the temporary run speed. */
  public boolean tryRunTo(int entityId, int targetId, int velocityBonusPercent) {
    if (!tryMoveTo(entityId, targetId)) return false;
    mRunning.create(entityId);
    mVelocity.get(entityId).setModeSpeedBonusPercent(velocityBonusPercent);
    return true;
  }

  /** Native pet escape run toward a free coordinate. */
  public boolean tryRunTo(int entityId, Vector2 target, int velocityBonusPercent) {
    if (!tryMoveTo(entityId, target)) return false;
    mRunning.create(entityId);
    mVelocity.get(entityId).setModeSpeedBonusPercent(velocityBonusPercent);
    return true;
  }

  private boolean currentMeleeRange(int attackerId, int targetId, int meleeRange, int rangeBonus) {
    Position attacker = mPosition.get(attackerId);
    Position target = mPosition.get(targetId);
    int attackerSize = mSize.has(attackerId) ? mSize.get(attackerId).size : Size.INSIGNIFICANT;
    int targetSize = mSize.has(targetId) ? mSize.get(targetId).size : Size.INSIGNIFICANT;
    return NativeMeleeDistance.isInRange(
        Math.round(attacker.position.x), Math.round(attacker.position.y), attackerSize,
        Math.round(target.position.x), Math.round(target.position.y), targetSize,
        meleeRange, rangeBonus);
  }

  /** Native skill callbacks inspect live coordinates, not a historical player attack frame. */
  boolean isInLiveMeleeRange(int attackerId, int targetId) {
    return mPosition.has(attackerId) && mPosition.has(targetId)
        && currentMeleeRange(attackerId, targetId, getMeleeRange(attackerId), 0);
  }

  private long currentCombatTick() {
    return combatPositionHistory == null ? 0L : combatPositionHistory.latestTick();
  }

  /** Keeps the transient combat movement mode aligned with the authoritative ECS component. */
  private void syncCombatDefenderContext(int entityId) {
    if (entityId == Engine.INVALID_ENTITY || !mAttributesWrapper.has(entityId)) return;
    Attributes attrs = mAttributesWrapper.get(entityId).attrs;
    boolean running = mCofReference.has(entityId)
        && mCofReference.get(entityId).mode == Engine.Player.MODE_RN;
    if (attrs != null) attrs.setCombatRunning(running);
  }

  @Subscribe
  public void onAnimDataKeyframe(AnimDataKeyframeEvent event) {
    if (!mCasting.has(event.entityId)) return;
    Casting runCast = mCasting.get(event.entityId);
    if (runCast.diabRun != null) {
      NativeDiabRun run = runCast.diabRun;
      // MIS points are path maintenance, never generic attacks/projectiles.
      if (event.keyframe == Engine.KEYFRAME_ATK && !run.hitProcessed) {
        run.hitProcessed = true;
        events.dispatch(SkillDoEvent.obtain(event.entityId, 198, run.targetId,
            run.destination, 103, 0));
      }
      return;
    }
    log.traceEntry("onAnimDataKeyframe(entityId: {}, keyframe: {} ({}))",
        event.entityId, event.keyframe, Engine.getKeyframe(event.keyframe));
    final Casting casting = mCasting.get(event.entityId);
    if (casting.targetId != Engine.INVALID_ENTITY) {
      syncCombatDefenderContext(casting.targetId);
    }
    byte mode = mCofReference.has(event.entityId) ? mCofReference.get(event.entityId).mode : -1;
    int frame = mAnimData.has(event.entityId) ? mAnimData.get(event.entityId).frame : -1;
    log.info("[ATTACK_ANIM] keyframe entity={} skill={} target={} keyframe={} mode={} frame={}",
        event.entityId, casting.skillId, casting.targetId,
        Engine.getKeyframe(event.keyframe), (int) mode, frame);
    if (isMonsterMeleeMode(event.entityId)) {
      Monster monster = mMonster.get(event.entityId);
      log.info("[MONSTER_MELEE] phase=keyframe_dispatch entity={} monster={} mode={} skill={} "
              + "target={} keyframe={} frame={} resurrected={} resurrectedBy={} playerRevive={}",
          event.entityId, monsterName(monster), Monster.modeName(mode), casting.skillId,
          casting.targetId, Engine.getKeyframe(event.keyframe), frame, monster.resurrected,
          monster.resurrectedBy, monster.playerRevive);
    }
    
    // D2MOD: Check if target is dead before processing attack keyframe
    // If target is dead, skip damage/events but allow animation to complete
    // This ensures attack animation is shown at least once even if target dies immediately
    boolean targetDead = false;
    if (casting.targetId != Engine.INVALID_ENTITY) {
      if (!mAttributesWrapper.has(casting.targetId)) {
        // Target entity no longer exists (dead), skip damage but continue animation
        targetDead = true;
        } else {
        Attributes targetAttrs = mAttributesWrapper.get(casting.targetId).attrs;
        // 使用 get(stat, dst) 接口避免重用问题
        StatRef targetHp = targetAttrs.get(Stat.hitpoints, StatRef.obtain());
        if (targetHp != null && targetHp.asFixed() <= 0f) {
          // Target is already dead, skip damage but continue animation
          targetDead = true;
        }
        NativeUnitFlags targetFlags = mNativeUnitFlags.get(casting.targetId);
        if (targetFlags != null
            && !targetFlags.has(NativeUnitFlags.CAN_BE_ATTACKED)) {
          targetDead = true;
        }
      }
    }
    
    // Get skill entry and validate it exists before processing
    final Skills.Entry skill = files().skills.get(casting.skillId);
    if (skill == null) {
      log.warn("Skill {} not found for entity {}, cancelling casting", casting.skillId, event.entityId);
      mCasting.remove(event.entityId);
      mSequence.remove(event.entityId);
      return;
    }

    if (casting.monInferno != null) {
      // First MODECHANGE comes from the real COF marker. Later callbacks are
      // scheduled by SrvDo095, irrespective of target life and COF markers.
      if (!casting.monInferno.started) updateMonInferno(event.entityId, casting, skill);
      return;
    }

    // Jab is a native three-hit SQ sequence.  The target pointer remains
    // attached to the cast after the first hit, so a lethal first strike must
    // not cancel the remaining animation records.  D2 completes the two
    // follow-up thrusts against the corpse; they consume the Jab records but
    // do not run the generic melee damage path a second time.
    boolean jabAfterTargetDeath = targetDead
        && skill.Id == SkillId.JAB
        && casting.jabRemainingStrikes < AmazonSkills.getJabHitCount()
        && casting.jabRemainingStrikes > 0
        && event.keyframe == Engine.KEYFRAME_ATK;
    if (jabAfterTargetDeath) {
      casting.jabStrikeProcessed = true;
      casting.jabRemainingStrikes--;
      log.info("[AMAZON_JAB] phase=strike_skipped source={} target={} "
              + "reason=target_dead remaining={}", event.entityId, casting.targetId,
          casting.jabRemainingStrikes);
      return;
    }

    // Lightning Strike is SrvSt10/SrvDo14: its elemental packet is attached
    // to the same point-blank weapon hit that starts the chain.  Re-check the
    // native melee range at the attack keyframe as the target may have moved
    // after cast start; otherwise a ranged click can still create the strike.
    if (isLightningStrikeSkill(skill)
        && (casting.targetId == Engine.INVALID_ENTITY
            || !isInMeleeRange(event.entityId, casting.targetId, 0))) {
      log.info("[AMAZON_LIGHTNING_STRIKE] phase=reject source={} target={} "
              + "reason=melee_out_of_range",
          event.entityId, casting.targetId);
      return;
    }

    // SrvDo116 toggles the transform state and is emitted by the animation
    // keyframe stream.  Werewolf/Werebear COFs can contain both ATK and MIS
    // markers; treating every marker as a new cast immediately removes the
    // state that the previous marker just applied, causing the presentation
    // resolver to oscillate between human and wolf/bear visuals.  The native
    // transform callback is one-shot for a cast; a new cast gets a fresh
    // Casting component (and therefore a cleared flag).
    if (skill.srvdofunc == 116 && casting.shapeShiftProcessed) {
      log.debug("[DRUID_SHAPE] phase=skip entity={} skill={} keyframe={} reason=already_processed",
          event.entityId, skill.skill, Engine.getKeyframe(event.keyframe));
      return;
    }
    
    // Most skills skip dead targets. Native SrvDo097 Resurrect explicitly
    // requires one, so it must still execute on the animation keyframe.
    boolean frenzyRetarget = BarbarianSkills.isFrenzy(skill)
        && casting.frenzyInitialized && (casting.frenzyStrikeIndex & 1) != 0;
    Sequence swing = skill.Id == SkillId.DOUBLE_SWING ? mSequence.get(event.entityId) : null;
    boolean doubleSwingRetarget = swing != null && swing.doubleSwing
        && (swing.doubleSwingCursor >>> 8) >= AnimStepper.DOUBLE_SWING_SECOND_HIT;
    boolean furyRetarget = DruidSkills.isFury(skill)
        && casting.furyInitialized && casting.furyRemainingStrikes > 0;
    boolean zealRetarget = skill != null && skill.Id == SkillId.ZEAL
        && casting.zealInitialized && casting.zealRemainingStrikes > 0;
    boolean fendRetarget = skill != null && skill.Id == SkillId.FEND
        && casting.fendInitialized && casting.fendRemainingStrikes > 0;
    boolean telekinesisItem = skill.Id == SkillId.TELEKINESIS && casting.targetId >= 0
        && world.getMapper(com.riiablo.engine.server.component.Item.class).has(casting.targetId);
    // SrvDo094 only consumes the unit's own sequence action. Its prey pointer
    // is not dereferenced by native Submerge and must not gate the final hold.
    if (!targetDead || skill.srvdofunc == 94 || skill.srvdofunc == 104 || NativeDiabWall.supports(skill)
        || allowsDeadTarget(skill) || frenzyRetarget || doubleSwingRetarget || furyRetarget
        || skill.Id == SkillId.DOUBLE_THROW
        || zealRetarget || fendRetarget || telekinesisItem) {
      if (skill.srvdofunc == 116) casting.shapeShiftProcessed = true;
      srvdofunc(event.entityId, skill.srvdofunc, casting.targetId, casting.targetVec);
      if (mPlayer.has(event.entityId)) {
        com.badlogic.gdx.Gdx.app.log("Actioneer", String.format(
            "[SKILL_DO] phase=dispatch entity=%d skill=%d target=%d keyframe=%s srvDoFunc=%d cltDoFunc=%d",
            event.entityId, casting.skillId, casting.targetId,
            Engine.getKeyframe(event.keyframe), skill.srvdofunc, skill.cltdofunc));
      }
      events.dispatch(SkillDoEvent.obtain(
          event.entityId, casting.skillId,
          casting.targetId, casting.targetVec,
          skill.srvdofunc, skill.cltdofunc));
      // Native SKILLS_SrvDo012_Strafe selects the next target and invokes
      // sub_6FD15080 immediately after creating each arrow. Waiting for the
      // whole COF to finish makes Strafe several times slower than vanilla.
      if (casting.strafeInitialized && casting.strafeRemainingArrows > 0) {
        advanceStrafeArrow(event.entityId, casting);
      }
    } else {
      log.trace("Target {} is dead, skipping damage but continuing attack animation for {}", casting.targetId, event.entityId);
    }
  }

  @Subscribe
  public void onMonInfernoUpdate(com.riiablo.engine.server.event.MonInfernoUpdateEvent event) {
    Casting cast = mCasting.get(event.entityId);
    if (cast == null || cast.monInferno == null || cast.monInferno.nextUpdate < 0
        || cast.monInferno.frame < cast.monInferno.nextUpdate) return;
    updateMonInferno(event.entityId, cast, files().skills.get(cast.skillId));
  }

  private void updateMonInferno(int entityId, Casting cast, Skills.Entry skill) {
    if (skill == null) return;
    NativeMonInferno channel = cast.monInferno;
    SkillDoEvent update = SkillDoEvent.obtain(entityId, skill.Id, cast.targetId,
        cast.targetVec, skill.srvdofunc, skill.cltdofunc);
    events.dispatch(update);
    UnitStates states = mUnitStates.get(entityId);
    boolean enabled = states != null && states.stateList != null
        && states.stateList.hasState(StateId.INFERNO);
    channel.updated(update.monInfernoMissileId >= 0, enabled);
    channel.lastMissileId = update.monInfernoMissileId;
    // SQ (Skills.monanim=xx) seeks the sequence point to InfernoAnim-1;
    // non-SQ seeks only the source frame. ENDANIM is independently scheduled.
    if ((update.monInfernoMissileId >= 0 || channel.impInferno) && mAnimData.has(entityId)) {
      AnimData anim = mAnimData.get(entityId);
      int point = mMonster.get(entityId).monstats2.InfernoAnim;
      if (channel.horrorSequence) {
        point--;
        channel.sequenceCursor = point << 8;
      }
      anim.frame = point << 8;
      anim.lastKeyframeIndex = anim.frame >>> 8;
    }
    log.info("[MON_INFERNO] phase=update source={} skill={} frame={} missile={} count={} "
            + "deadline={} interval={} next={} end={} enabled={}", entityId, skill.Id,
        channel.frame, update.monInfernoMissileId, channel.missiles, channel.deadline,
        channel.interval, channel.nextUpdate, channel.endFrame, enabled);
  }

  @Subscribe
  public void onSubmergeSequenceUpdate(com.riiablo.engine.server.event.SubmergeSequenceUpdateEvent event) {
    Sequence seq = mSequence.get(event.entityId);
    Casting casting = mCasting.get(event.entityId);
    Skills.Entry skill = casting == null ? null : files().skills.get(casting.skillId);
    if (seq == null || !seq.started || !seq.nativeFrogHidden || seq.nativeSubmergeHeld
        || skill == null || skill.srvdofunc != 94) return;
    srvdofunc(event.entityId, 94, casting.targetId, casting.targetVec);
    // This maintenance callback is not an attack and emits no SkillDoEvent.
  }

  @Subscribe
  public void onDiabRunUpdate(com.riiablo.engine.server.event.DiabRunUpdateEvent event) {
    Casting cast = mCasting.get(event.entityId);
    NativeDiabRun run = cast == null ? null : cast.diabRun;
    if (run == null) return;
    Skills.Entry skill = files().skills.get(cast.skillId);
    int point = run.cursor >>> 8;
    if (run.moving && mPathfind.has(event.entityId)
        && mPathfind.get(event.entityId).stalledTime > 0f) {
      // Native movement finishes when its next step is blocked, rather than
      // tracking/repathing this coordinate indefinitely.
      pathfinder.findPath(event.entityId, null);
    }
    if (run.moving && !mPathfind.has(event.entityId)) {
      run.moving = false;
      run.tail = true;
      run.seek(skill.Param[1], skill.Param[0]); // flags&2: count8, cursor14
      log.info("[DIAB_RUN] phase=tail source={} target={} cursor={} remaining={}",
          event.entityId, run.targetId, run.cursor >>> 8, run.remaining >>> 8);
    } else if (!run.tail && point == skill.Param[2]) {
      run.pathStarted = true;
      // Coordinate path only: never chase the saved unit after St54.
      pathfinder.findPath(event.entityId, run.destination, false, Engine.INVALID_ENTITY);
      run.moving = true;
      log.info("[DIAB_RUN] phase=path source={} target={} destination={} installed={}",
          event.entityId, run.targetId, run.destination, mPathfind.has(event.entityId));
    } else if (!run.tail && point == skill.Param[3]) {
      run.seek(skill.Param[5], skill.Param[4]); // cursor6, remaining16
      run.loops++;
      log.info("[DIAB_RUN] phase=loop source={} loops={}", event.entityId, run.loops);
    }
  }

  @Subscribe
  public void onAnimDataFinished(AnimDataFinishedEvent event) {
    if (!mCasting.has(event.entityId)) return;
    log.traceEntry("onAnimDataFinished(entityId: {})", event.entityId);
    final Casting casting = mCasting.get(event.entityId);
    final int completedTargetId = casting.targetId;
    Skills.Entry completedSkill = files().skills.get(casting.skillId);
    if (casting.diabRun != null) {
      pathfinder.findPath(event.entityId, null);
      log.info("[DIAB_RUN] phase=end source={} target={} loops={} hitProcessed={}",
          event.entityId, casting.diabRun.targetId, casting.diabRun.loops, casting.diabRun.hitProcessed);
    }

    // Charge keeps its cast alive while the pathfinder closes the distance.
    // Native SrvSt31 does not resolve impact until the unit is in melee range;
    // retrying the animation here mirrors the server's end-of-animation loop.
    if (casting.chargeInitialized && !casting.chargeHitProcessed) {
      int chargeTarget = casting.chargeTargetId != Engine.INVALID_ENTITY
          ? casting.chargeTargetId : casting.targetId;
      if (chargeTarget == Engine.INVALID_ENTITY || !isAlive(chargeTarget)
          || !mPosition.has(chargeTarget)) {
        cancelCasting(event.entityId, "charge_target_dead_or_missing");
        log.info("[PALADIN_CHARGE] phase=cancel source={} target={} reason=target_dead_or_missing",
            event.entityId, chargeTarget);
        return;
      }
      if (!isInLiveMeleeRange(event.entityId, chargeTarget)) {
        // Refresh the target path on every animation cycle. This mirrors the
        // native dynamic-target branch and also recovers a path that was
        // consumed when the unit reached an obstructed waypoint.
        if (!pathfinder.findPath(
            event.entityId, mPosition.get(chargeTarget).position, true, chargeTarget)) {
          cancelCasting(event.entityId, "charge_unreachable_target");
          return;
        }
        if (mSequence.has(event.entityId) && completedSkill != null && mClass.has(event.entityId)
            && mMovementModes.has(event.entityId)) {
          mSequence.get(event.entityId).sequence(
              (byte) getMode(completedSkill, mClass.get(event.entityId).type),
              mMovementModes.get(event.entityId).NU);
        }
        log.info("[PALADIN_CHARGE] phase=continue source={} target={} reason=approach",
            event.entityId, chargeTarget);
        return;
      }
    }

    // D2MOD: Check if target is dead after attack animation completes
    boolean targetDead = false;
    if (casting.targetId != Engine.INVALID_ENTITY) {
      if (!mAttributesWrapper.has(casting.targetId)) {
        targetDead = true;
      } else {
        Attributes targetAttrs = mAttributesWrapper.get(casting.targetId).attrs;
        StatRef targetHp = targetAttrs.get(Stat.hitpoints);
        if (targetHp != null && targetHp.asFixed() <= 0f) {
          targetDead = true;
        }
      }
    }
    
    if (completedSkill != null && completedSkill.srvstfunc == 61 && factory != null) {
      factory.finishSelfResurrection(event.entityId);
    }
    if (casting.dragonTalonInitialized
        && casting.dragonTalonRemainingKicks > 0
        && casting.dragonTalonKickProcessed
        && !targetDead) {
      log.info("[ASSASSIN_DRAGON_TALON] phase=continue entity={} target={} remaining={} successes={}",
          event.entityId, completedTargetId, casting.dragonTalonRemainingKicks,
          casting.dragonTalonSuccessfulKicks);
      return;
    }
    if (casting.dragonClawInitialized
        && casting.dragonClawRemainingStrikes > 0
        && casting.dragonClawStrikeProcessed
        && !targetDead) {
      log.info("[ASSASSIN_DRAGON_CLAW] phase=continue entity={} target={} remaining={} nextStrike={}",
          event.entityId, completedTargetId, casting.dragonClawRemainingStrikes,
          casting.dragonClawStrikeIndex + 1);
      return;
    }
    if (casting.dragonFlightInitialized
        && casting.dragonFlightWarped
        && !casting.dragonFlightKickProcessed
        && !targetDead) {
      log.info("[ASSASSIN_DRAGON_FLIGHT] phase=continue entity={} target={} next=kick",
          event.entityId, completedTargetId);
      return;
    }
    if (mPlayer.has(event.entityId) && casting.jabRemainingStrikes > 0
        && (casting.jabStrikeProcessed
            || targetDead && casting.jabRemainingStrikes < AmazonSkills.getJabHitCount())) {
      log.info("[AMAZON_JAB] phase=continue entity={} target={} remaining={}",
          event.entityId, completedTargetId, casting.jabRemainingStrikes);
      return;
    }
    if (casting.furyInitialized
        && casting.furyRemainingStrikes > 0
        && casting.furyStrikeProcessed) {
      log.info("[DRUID_FURY] phase=continue source={} nextTarget={} remaining={} nextStrike={}",
          event.entityId, casting.furyCurrentTargetId,
          casting.furyRemainingStrikes, casting.furyStrikeIndex + 1);
      return;
    }
    if (casting.fendInitialized
        && casting.fendRemainingStrikes > 0
        && casting.fendStrikeProcessed) {
      log.info("[AMAZON_FEND] phase=continue source={} nextTarget={} remaining={} nextStrike={}",
          event.entityId, casting.fendCurrentTargetId,
          casting.fendRemainingStrikes, casting.fendStrikeIndex + 1);
      return;
    }
    if (mWhirlwindRuntime.has(event.entityId)) {
      log.debug("[WHIRLWIND] phase=repeat_animation entity={} skill={}",
          event.entityId, casting.skillId);
      return;
    }
    if (casting.chargeInitialized) pathfinder.findPath(event.entityId, null);
    if (casting.skillId == SkillId.CONCENTRATE) clearConcentrate(event.entityId);
    mCasting.remove(event.entityId);
    
    // These casts target corpses from the start. Their sequence still owns the
    // return to neutral.
    if (targetDead && (completedSkill == null
        || completedSkill.Id != SkillId.GRIM_WARD && completedSkill.Id != SkillId.FIND_POTION
            && completedSkill.Id != SkillId.FIND_ITEM)
        && mSequence.has(event.entityId)) {
      log.trace("Target {} is dead, stopping attack sequence for {}", completedTargetId, event.entityId);
      if (!casting.chargeInitialized) mSequence.remove(event.entityId);
      if (mTarget.has(event.entityId)) {
        mTarget.remove(event.entityId);
      }
      // D2MOD: Require release before next attack; prevents repeated swinging after target death
      lastAttackTargetDied.add(event.entityId);
    }
  }

  /**
   * Advances Strafe's native target stream and rewinds the current sequence
   * immediately after one missile has been emitted.
   */
  private void advanceStrafeArrow(int entityId, Casting casting) {
    int nextIndex = casting.strafeArrowIndex + 1;
    if (nextIndex >= casting.strafeTargetIds.size) {
      casting.strafeRemainingArrows = 0;
      return;
    }
    casting.strafeArrowIndex = nextIndex;
    casting.strafeRemainingArrows--;
    int nextTarget = casting.strafeTargetIds.get(nextIndex);
    casting.targetId = nextTarget;
    if (mPosition.has(nextTarget)) {
      casting.targetVec.set(mPosition.get(nextTarget).position);
      if (mAngle.has(entityId) && mPosition.has(entityId)) {
        mAngle.get(entityId).target.set(casting.targetVec)
            .sub(mPosition.get(entityId).position).nor();
      }
    }
    SequenceHandler sequenceHandler = world.getSystem(SequenceHandler.class);
    if (sequenceHandler != null) {
      sequenceHandler.restartStrafeAnimation(entityId, casting);
    }
    log.info("[STRAFE_ANIM] phase=next_arrow entity={} index={} remaining={} target={} timing=immediate",
        entityId, casting.strafeArrowIndex, casting.strafeRemainingArrows,
        casting.targetId);
  }

  @Subscribe
  public void onDeath(DeathEvent event) {
    // A death can happen during the attack keyframe.  Clear the attack state
    // before the death handler installs MODE_DT -> MODE_DD; otherwise the old
    // attack sequence receives the next AnimDataFinishedEvent and restores NU.
    if (event.victim != Engine.INVALID_ENTITY) {
      if (mCasting.has(event.victim) && mVelocity.has(event.victim)) {
        mVelocity.get(event.victim).clearModeSpeedBonus();
      }
      if (mCasting.has(event.victim)) mCasting.remove(event.victim);
      if (mSequence.has(event.victim)) mSequence.remove(event.victim);
      if (mTarget.has(event.victim)) mTarget.remove(event.victim);
      if (mFrenzyRuntime.has(event.victim)) mFrenzyRuntime.remove(event.victim);
      if (mWhirlwindRuntime.has(event.victim)) {
        mWhirlwindRuntime.remove(event.victim);
        Box2DBody physics = mBox2DBody.get(event.victim);
        if (physics != null && physics.body != null) {
          Box2DSynchronizerPre.applySkillMoveCollision(physics, false);
        }
      }
      if (mPathfind.has(event.victim)) mPathfind.remove(event.victim);
      if (mVelocity.has(event.victim)) {
        com.riiablo.engine.server.component.Velocity velocity = mVelocity.get(event.victim);
        velocity.velocity.setZero();
        velocity.movementRunning = false;
        velocity.clearModeSpeedBonus();
      }
      if (mUnitStates.has(event.victim)) {
        UnitStates states = mUnitStates.get(event.victim);
        if (states != null && states.stateList != null) {
          states.stateList.removeState(StateId.WHIRLWIND);
          states.stateList.removeState(StateId.BERSERK);
          states.stateList.removeState(StateId.CONCENTRATE);
        }
      }
      log.info("[PLAYER_DEATH] action state cleared entity={} killer={}", event.victim, event.killer);
    }
    // Owner-dependent native AIs (Baal clone / Tentacle) can retire without
    // an attacker. Artemis ComponentMapper.has(-1) indexes its backing bag.
    if (event.killer >= 0 && mTarget.has(event.killer)) {
      Target target = mTarget.get(event.killer);
      if (target.target == event.victim) {
        mTarget.remove(event.killer);
      }
    }
  }

  private void srvstfunc(int entityId, int srvstfunc, int targetId, Vector2 targetVec) {
    log.traceEntry("srvstfunc(entityId: {}, srvstfunc: {}, targetId: {}, targetVec: {})",
        entityId, srvstfunc, targetId, targetVec);
    switch (srvstfunc) {
      case 43: { // MaggotEgg: clear live targeting and replace live collision.
        if (mNativeUnitFlags.has(entityId))
          mNativeUnitFlags.get(entityId).clear(NativeUnitFlags.MONSTER_TARGET);
        if (mCasting.has(entityId)) mCasting.get(entityId).monsterHatchStarted = true;
        DynamicUnitCollisionSystem collision = world.getSystem(DynamicUnitCollisionSystem.class);
        if (mMonster.has(entityId)) mMonster.get(entityId).nativeCorpseCollision = true;
        if (collision != null) collision.markMonsterDeadCollision(entityId);
        break;
      }
      case 0:
        break;
      case 54: { // St54 snapshots the unit target, then clears path tracking.
        Casting cast = mCasting.get(entityId);
        Skills.Entry skill = cast == null ? null : files().skills.get(cast.skillId);
        if (!NativeDiabRun.supports(skill)) break;
        if (targetId < 0 || !world.getEntityManager().isActive(targetId) || !mPosition.has(targetId)) {
          cancelCasting(entityId, "diab_run_requires_unit_target");
          break;
        }
        cast.diabRun = new NativeDiabRun(targetId, mPosition.get(targetId).position);
        Sequence seq = mSequence.get(entityId);
        if (seq != null) { seq.mode1 = Engine.Monster.MODE_RN; seq.nativeDiabRun = true; }
        if (mTarget.has(entityId)) mTarget.remove(entityId);
        log.info("[DIAB_RUN] phase=start source={} target={} destination={}", entityId, targetId, cast.diabRun.destination);
        break;
      }
      case 1: // attack
        break;
      case 4: // SKILLS_SrvSt04_Arrow_Bolt: ammo/weapon validation is owned
               // by ServerSkillSystem; the arrow is emitted at MIS keyframe.
        log.debug("[AMAZON_ARROW] phase=start entity={} target={} delegated=keyframe",
            entityId, targetId);
        break;
      case 11: { // SKILLS_SrvSt11_Inferno_ArcticBlast
        Casting cast = mCasting.get(entityId);
        Skills.Entry skill = cast != null ? files().skills.get(cast.skillId) : null;
        if (ServerSkillSystem.isInfernoChannelSkill(skill)) {
          ServerSkillSystem server = world.getSystem(ServerSkillSystem.class);
          if (server == null || !server.startInfernoChannel(entityId, skill, targetId, targetVec)) {
            cancelCasting(entityId, "inferno_channel_start_rejected");
          }
        }
        break;
      }
      case 3: { // throw, or native Unsummon SrvSt03
        Casting casting = mCasting.get(entityId);
        Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
        if (ServerSkillSystem.isUnsummonSkill(skill, casting != null ? casting.skillId : -1)) {
          log.info("[UNSUMMON] phase=start entity={} target={} delegated=keyframe",
              entityId, targetId);
        }
        break;
      }
      case 65: // Throw skill (skillId=2)
        break;
      case 50: // SKILLS_SrvSt50_QuickStrike: reserve the target; SrvDo092
                // creates the authoritative missile at the attack keyframe.
        log.info("[MONSTER_QUICK_STRIKE] phase=start entity={} target={} delegated=keyframe",
            entityId, targetId);
        break;
      case 5: { // Left-hand action; Jab owns native player sequence 1.
        Casting casting = mCasting.get(entityId);
        Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
        // D2MOO SrvSt05 returns failure when SUNIT_GetTargetUnit cannot
        // resolve a target. Do not leave a Jab sequence armed to consume
        // animation keyframes after that authoritative start rejection.
        if (skill == null || skill.srvdofunc != 7
            || targetId == Engine.INVALID_ENTITY
            || !mAttributesWrapper.has(targetId)) {
          log.info("[AMAZON_JAB] phase=start_reject entity={} target={} reason=no_target",
              entityId, targetId);
          mCasting.remove(entityId);
          if (mSequence.has(entityId)) mSequence.remove(entityId);
          break;
        }
        casting.jabRemainingStrikes = 3;
        casting.jabStrikeProcessed = false;
        log.info("[AMAZON_JAB] phase=start entity={} target={} strikes={}",
            entityId, targetId, casting.jabRemainingStrikes);
        break;
      }
      case 6: { // Amazon Power/Charged Strike; roll once before the keyframe
        Casting casting = mCasting.get(entityId);
        Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
        if (AmazonSkills.usesNativeMeleeDurability(skill)
            && (skill.Id == SkillId.POWER_STRIKE || skill.Id == SkillId.CHARGED_STRIKE)) {
          prepareAmazonElementalStrike(entityId, targetId);
        } else {
          log.debug("[AMAZON_SKILL] phase=start entity={} target={} srvStFunc={} delegated=keyframe",
              entityId, targetId, srvstfunc);
        }
        break;
      }
      case 10: // Amazon Lightning Strike; chain resolves at the keyframe
        log.debug("[AMAZON_SKILL] phase=start entity={} target={} srvStFunc={} delegated=keyframe",
            entityId, targetId, srvstfunc);
        break;
      case 7: { // SKILLS_SrvSt07_Impale: allocate the one-hit combat record.
        prepareImpale(entityId, targetId);
        break;
      }
      case 8: // SKILLS_SrvSt08_Strafe/Multiple Shot: authoritative emission is
              // driven by the animation keyframe's SkillDoEvent below.
        log.debug("[AMAZON_BOW] phase=start entity={} target={} srvStFunc={} delegated=keyframe",
            entityId, targetId, srvstfunc);
        break;
      case 9: { // SKILLS_SrvSt09_Fend: initialize the native target stream.
        prepareFend(entityId, targetId);
        break;
      }
      case 12: { // SKILLS_SrvSt12_Telekinesis_DragonFlight
        Casting casting = mCasting.get(entityId);
        Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
        // Telekinesis shares SrvSt12 but does not use the Dragon Flight
        // sequence or melee target rules.
        if (skill == null || skill.srvdofunc != 52) break;
        String reject = dragonFlightStartRejection(entityId, targetId, skill,
            Math.max(1, skillLevel(entityId, casting.skillId)));
        if (reject != null) {
          log.info("[ASSASSIN_DRAGON_FLIGHT] phase=start_reject entity={} target={} reason={}",
              entityId, targetId, reject);
          mCasting.remove(entityId);
          if (mSequence.has(entityId)) mSequence.remove(entityId);
          break;
        }
        casting.dragonFlightInitialized = true;
        casting.dragonFlightWarped = false;
        casting.dragonFlightKickProcessed = false;
        int level = Math.max(1, skillLevel(entityId, casting.skillId));
        int range = Math.max(0,
            SkillFormula.evaluate(skill.aurarangecalc, skill, level));
        log.info("[ASSASSIN_DRAGON_FLIGHT] phase=start entity={} target={} skillLevel={} "
                + "range={} damagePercent={} attackRating={}",
            entityId, targetId, level, range,
            AssassinSkills.calculateDragonFlightDamageBonus(skill, level),
            AssassinSkills.dragonFlightAttackRating(
                skill, level, mAttributesWrapper.get(entityId).attrs));
        break;
      }
      case 13: // SKILLS_SrvSt13_ThunderStorm: Param1/Param2 are owned by the aura path
        log.debug("[SORCERESS_THUNDER_STORM] phase=start entity={} target={}", entityId, targetId);
        break;
      case 15: // Raise Skeleton/Mage: ServerSkillSystem owns corpse validation and spawn.
      case 17: // Poison Explosion/Corpse Explosion: server callback owns reservation.
      case 18: // Attract: native start callback is a successful no-op.
      case 19: // Bone Prison: ServerSkillSystem owns target and town validation.
      case 20: // Iron Golem: ServerSkillSystem owns item validation.
      case 21: // Revive: ServerSkillSystem owns corpse validation.
        break;
      case 16: { // SKILLS_SrvSt16_PoisonDagger
        preparePoisonDagger(entityId, targetId);
        break;
      }
      case 32: { // Conversion/Bash/Stun/Concentrate/BearSmite
        Casting casting = mCasting.get(entityId);
        Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
        if (skill != null && skill.srvdofunc == 2 && mMonster.has(entityId)) {
          // BearSmite shares SrvSt32's dispatch slot but is an ordinary
          // native melee packet at SrvDo2; Conversion validation must not
          // cancel the bear's sequence.
          log.debug("[DRUID_BEAR_SMITE] phase=start entity={} target={} skill={}",
              entityId, targetId, skill.Id);
        } else if (isBarbarianSrvDo002Skill(skill)) {
          prepareBarbarianWeaponSkill(entityId, targetId);
        } else {
          prepareConversion(entityId, targetId);
        }
        break;
      }
      case 24: { // SKILLS_SrvSt24_DragonTalon
        Casting casting = mCasting.get(entityId);
        Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
        if (casting == null || skill == null || targetId == Engine.INVALID_ENTITY
            || !isInMeleeRange(entityId, targetId, 0)) {
          log.info("[ASSASSIN_DRAGON_TALON] phase=start_reject entity={} target={} reason=range_or_target",
              entityId, targetId);
          if (mCasting.has(entityId)) mCasting.remove(entityId);
          if (mSequence.has(entityId)) mSequence.remove(entityId);
          break;
        }
        int level = Math.max(1, skillLevel(entityId, casting.skillId));
        casting.dragonTalonRemainingKicks =
            AssassinSkills.getDragonTalonKickCount(skill, level);
        casting.dragonTalonSuccessfulKicks = 0;
        casting.dragonTalonInitialized = true;
        casting.dragonTalonProgressiveReleased = false;
        casting.dragonTalonKickProcessed = false;
        log.info("[ASSASSIN_DRAGON_TALON] phase=start entity={} target={} skillLevel={} kicks={}",
            entityId, targetId, level, casting.dragonTalonRemainingKicks);
        break;
      }
      case 25: { // SKILLS_SrvSt25_64_DragonClaw_MonFrenzy (Dragon Claw table entry)
        Casting casting = mCasting.get(entityId);
        Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
        Item right = equippedClaw(entityId, BodyLoc.RARM);
        Item left = equippedClaw(entityId, BodyLoc.LARM);
        if (casting == null || skill == null || targetId == Engine.INVALID_ENTITY) {
          log.info("[ASSASSIN_DRAGON_CLAW] phase=start_reject entity={} target={} reason=target",
              entityId, targetId);
          if (mCasting.has(entityId)) mCasting.remove(entityId);
          if (mSequence.has(entityId)) mSequence.remove(entityId);
          break;
        }
        casting.dragonClawRemainingStrikes = right != null && left != null ? 2 : 1;
        casting.dragonClawStrikeIndex = 0;
        casting.dragonClawInitialized = true;
        casting.dragonClawProgressiveReleased = false;
        casting.dragonClawStrikeProcessed = false;
        if (mSequence.has(entityId)) {
          mSequence.get(entityId).sequence(
              Engine.Player.MODE_A2, mMovementModes.get(entityId).NU);
        }
        log.info("[ASSASSIN_DRAGON_CLAW] phase=start entity={} target={} strikes={} right={} left={}",
            entityId, targetId, casting.dragonClawRemainingStrikes,
            right != null ? right.code : "none", left != null ? left.code : "none");
        break;
      }
      case 26: { // SKILLS_SrvSt26_BladeFury
        Casting casting = mCasting.get(entityId);
        Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
        if (casting == null || !ServerSkillSystem.isBladeFurySkill(skill)
            || skill.srvmissilea == null || skill.srvmissilea.isEmpty()
            || !mUnitStates.has(entityId)) {
          log.info("[ASSASSIN_BLADE_FURY] phase=start_reject entity={} reason=missing_state_or_missile",
              entityId);
          if (mCasting.has(entityId)) mCasting.remove(entityId);
          if (mSequence.has(entityId)) mSequence.remove(entityId);
          break;
        }
        UnitStates states = mUnitStates.get(entityId);
        if (states.stateList == null) states.init(world, entityId);
        int level = Math.max(1, skillLevel(entityId, casting.skillId));
        UnitState inferno = states.stateList.getState(StateId.INFERNO);
        if (inferno == null) {
          inferno = states.stateList.addState(StateId.INFERNO, 21, level, entityId);
        } else {
          inferno.duration = 7;
          inferno.initialDuration = Math.max(inferno.initialDuration, 7);
          inferno.level = level;
        }
        if (inferno != null) {
          inferno.sourceEntityId = entityId;
          inferno.skillId = skill.Id;
          inferno.needsSync = true;
        }
        log.info("[ASSASSIN_BLADE_FURY] phase=start entity={} skill={} level={} state={} duration={}",
            entityId, skill.Id, level, inferno != null ? StateId.getName(inferno.stateId) : "none",
            inferno != null ? inferno.duration : 0);
        break;
      }
      case 64: // SKILLS_SrvSt25_64_DragonClaw_MonFrenzy (MonFrenzy table entry)
        // The native shared start function only requires a live target.
        // MonFrenzy owns its alternating sequence state in SrvDo109 and must
        // never inherit Dragon Claw's player inventory/hand requirements.
        if (targetId == Engine.INVALID_ENTITY) {
          if (mCasting.has(entityId)) mCasting.remove(entityId);
          if (mSequence.has(entityId)) mSequence.remove(entityId);
        }
        break;
      case 27: { // SKILLS_SrvSt27_DragonTail
        Casting casting = mCasting.get(entityId);
        Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
        if (casting == null || skill == null || targetId == Engine.INVALID_ENTITY
            || !mPosition.has(entityId) || !mPosition.has(targetId)
            || !mAttributesWrapper.has(entityId) || !mAttributesWrapper.has(targetId)
            || !isAlive(entityId) || !isAlive(targetId)
            || !isInMeleeRange(entityId, targetId, 0)) {
          log.info("[ASSASSIN_DRAGON_TAIL] phase=start_reject entity={} target={} reason=range_or_target",
              entityId, targetId);
          if (mCasting.has(entityId)) mCasting.remove(entityId);
          if (mSequence.has(entityId)) mSequence.remove(entityId);
          break;
        }
        boolean sourcePlayerAligned = mPlayer.has(entityId) || mMercenary.has(entityId)
            || mSummonedPet.has(entityId);
        boolean targetPlayerAligned = mPlayer.has(targetId) || mMercenary.has(targetId)
            || mSummonedPet.has(targetId);
        if (!canDamageRelation(
            entityId, targetId, sourcePlayerAligned, targetPlayerAligned)) {
          log.info("[ASSASSIN_DRAGON_TAIL] phase=start_reject entity={} target={} reason=relation",
              entityId, targetId);
          mCasting.remove(entityId);
          if (mSequence.has(entityId)) mSequence.remove(entityId);
          break;
        }
        int level = Math.max(1, skillLevel(entityId, casting.skillId));
        Attributes attacker = mAttributesWrapper.get(entityId).attrs;
        Attributes defender = mAttributesWrapper.get(targetId).attrs;
        int[] kickDamage = AssassinSkills.calculateDragonTailKickDamage(
            skill, level, attacker, equippedBoots(entityId));
        int attackRating = AssassinSkills.dragonTailAttackRating(skill, level, attacker);
        CombatSystem.CombatResult combat = combatSystemResolver.calculatePrecomputedMeleeAttackWithContext(
            attacker, defender, isPlayerEntity(entityId), isPlayerEntity(targetId),
            kickDamage[0], kickDamage[1], attackRating,
            stateList(entityId), stateList(targetId), isEntityMoving(targetId), nativeDifficultyContext());
        if (!combat.hit || combat.blocked) {
          log.info("[ASSASSIN_DRAGON_TAIL] phase=start_reject entity={} target={} reason={} chance={} ",
              entityId, targetId, combat.blocked ? "blocked" : "miss", combat.hitChance);
          mCasting.remove(entityId);
          if (mSequence.has(entityId)) mSequence.remove(entityId);
          break;
        }
        casting.dragonTailCombat = combat;
        casting.dragonTailTargetId = targetId;
        casting.dragonTailPrepared = true;
        log.info("[ASSASSIN_DRAGON_TAIL] phase=start entity={} target={} skillLevel={} "
                + "damageRange={}..{} rolledPhysical={} attackRating={} firePercent={} radius={}",
            entityId, targetId, level, kickDamage[0], kickDamage[1], combat.physicalDamageHp(),
            attackRating, AssassinSkills.getDragonTailFirePercent(skill, level),
            AssassinSkills.getDragonTailRadius(skill, level));
        break;
      }
      case 28: { // SKILLS_SrvSt28_BladeShield
        Casting casting = mCasting.get(entityId);
        Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
        if (casting == null || skill == null || !mUnitStates.has(entityId)) {
          log.info("[ASSASSIN_BLADE_SHIELD] phase=start_reject entity={} reason=missing_state_or_skill",
              entityId);
          if (mCasting.has(entityId)) mCasting.remove(entityId);
          if (mSequence.has(entityId)) mSequence.remove(entityId);
          break;
        }
        UnitStates states = mUnitStates.get(entityId);
        if (states.stateList == null) states.init(world, entityId);
        int level = Math.max(1, skillLevel(entityId, casting.skillId));
        UnitState bladeShield = AssassinSkills.applyBladeShieldState(
            states.stateList, skill, level, entityId);
        if (bladeShield == null) {
          log.info("[ASSASSIN_BLADE_SHIELD] phase=start_reject entity={} skill={} reason=native_validation",
              entityId, casting.skillId);
          mCasting.remove(entityId);
          if (mSequence.has(entityId)) mSequence.remove(entityId);
          break;
        }
        int[] damage = AssassinSkills.bladeShieldDamageRange(skill, level);
        log.info("[ASSASSIN_BLADE_SHIELD] phase=start entity={} skill={} level={} duration={} "
                + "delay={} range={} damage={}..{} srcDam={}",
            entityId, skill.Id, level, bladeShield.duration,
            bladeShield.periodicDelayFrames, AssassinSkills.bladeShieldRange(skill, level),
            damage[0], damage[1], skill.SrcDam);
        break;
      }
      case 29: { // SKILLS_SrvSt29_Sacrifice: validate the tick-snapshotted target
        Casting casting = mCasting.get(entityId);
        if (casting == null || targetId == Engine.INVALID_ENTITY
            || !mPlayer.has(entityId)
            || !mAttributesWrapper.has(entityId) || !mAttributesWrapper.has(targetId)
            || mAttributesWrapper.get(entityId).attrs == null
            || mAttributesWrapper.get(targetId).attrs == null
            || !canDamageRelation(entityId, targetId, true, isPlayerEntity(targetId))
            || !mPosition.has(entityId) || !mPosition.has(targetId)
            || !isAlive(entityId) || !isAlive(targetId)
            || !isInMeleeRangeAtTick(entityId, targetId, 0,
                casting.positionSnapshotTick)) {
          log.info("[PALADIN_SACRIFICE] phase=start_reject source={} target={} reason=target_or_range",
              entityId, targetId);
          if (mCasting.has(entityId)) mCasting.remove(entityId);
          if (mSequence.has(entityId)) mSequence.remove(entityId);
        } else if (!casting.weaponSkillPrepared && !casting.weaponSkillProcessed) {
          Skills.Entry skill = files().skills.get(casting.skillId);
          casting.weaponSkillCombat = rollWeaponSkill(entityId, targetId, skill,
              Math.max(1, skillLevel(entityId, casting.skillId)), false);
          casting.weaponSkillTargetId = targetId;
          casting.weaponSkillPrepared = true;
          casting.weaponSkillSelfPercent = Math.max(0,
              SkillFormula.evaluate(skill.calc2, skill, Math.max(1, skillLevel(entityId, skill.Id)),
                  name -> baseSkillLevel(entityId, name)));
        }
        break;
      }
      case 35: { // SKILLS_SrvSt35_Vengeance: precompute physical + one element
        prepareVengeance(entityId, targetId);
        break;
      }
      case 36: { // SKILLS_SrvSt36_HolyShield: shield is a hard native gate
        Casting casting = mCasting.get(entityId);
        Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
        if (!mPlayer.has(entityId) || !PaladinSkills.isHolyShield(skill)
            || equippedShield(entityId) == null) {
          log.info("[PALADIN_HOLY_SHIELD] phase=start_reject source={} reason=no_shield_or_skill",
              entityId);
          mCasting.remove(entityId);
          if (mSequence.has(entityId)) mSequence.remove(entityId);
          break;
        }
        log.info("[PALADIN_HOLY_SHIELD] phase=start source={} skill={} shield={} status=PASS",
            entityId, skill.Id, equippedShield(entityId).code);
        break;
      }
      case 33: // Find Potion / Grim Ward corpse eligibility is authoritative in ServerSkillSystem
      case 34: // Find Item corpse eligibility is authoritative in ServerSkillSystem
        log.debug("[BARBARIAN_CORPSE] phase=start entity={} target={} srvStFunc={}",
            entityId, targetId, srvstfunc);
        break;
      case 42: // native Fire Hit pre-hit setup; resolved authoritatively at the keyframe
        log.info("[MONSTER_SKILL] phase=fire_hit_start entity={} target={} mode=S1",
            entityId, targetId);
        break;
      case 56: { // SKILLS_SrvSt56_FeralRage_Maul
        prepareFeralMaul(entityId, targetId);
        break;
      }
      case 57: { // SKILLS_SrvSt57_Rabies
        prepareDruidElementalMelee(entityId, targetId, true);
        break;
      }
      case 58: { // SKILLS_SrvSt58_FireClaws
        prepareDruidElementalMelee(entityId, targetId, false);
        break;
      }
      case 44: // MaggotUp start: native code prepares the unburrow transition
        log.info("[MONSTER_MAGGOT] phase=up_start entity={} target={}", entityId, targetId);
        break;
      case 45: // MaggotDown start: native code enters the burrowed collision state
        log.info("[MONSTER_MAGGOT] phase=down_start entity={} target={}", entityId, targetId);
        break;
      case 48: // Swarm Move: prefer a short toward path, then fall back to A*
        prepareSwarmMove(entityId, targetId, targetVec);
        break;
      case 49: // Nest: native code reserves the spawn point and collision mask
        log.info("[MONSTER_NEST] phase=prepare entity={} target={}", entityId, targetId);
        break;
      case 61: { // SKILLS_SrvSt61_SelfResurrect
        boolean restored = mMonster.has(entityId) && factory != null
            && factory.selfResurrectMonster(entityId);
        log.info("[MONSTER_SELF_RESURRECT] phase=skill_start entity={} restored={}",
            entityId, restored);
        break;
      }
      case 63: { // SKILLS_SrvSt63_Corpse_VineCycler
        startCorpseVineCycler(entityId, targetId);
        break;
      }
      case 51: { // SKILLS_SrvSt51_Submerge
        boolean submerged = mMonster.has(entityId) && factory != null
            && factory.submergeMonster(entityId);
        log.info("[MONSTER_SUBMERGE] phase=skill_start entity={} applied={}",
            entityId, submerged);
        break;
      }
      case 52: { // SKILLS_SrvSt52_Emerge
        boolean emerged = mMonster.has(entityId) && factory != null
            && factory.emergeMonster(entityId);
        log.info("[MONSTER_EMERGE] phase=skill_start entity={} applied={}",
            entityId, emerged);
        break;
      }
      case 62: { // Native MinionSpawner freezes summon data at skill start.
        Casting cast = mCasting.get(entityId);
        Monster source = mMonster.get(entityId);
        Skills.Entry skill = cast == null ? null : files().skills.get(cast.skillId);
        if (cast == null || source == null || skill == null) break;
        // bFromMonster=1 reads the monster row, never Skills.summon.
        MonStats.Entry row = hasText(source.monstats.spawn)
            ? files().monstats.get(source.monstats.spawn) : null;
        if (row == null && source.nativeSpawnClassId >= 0) row = files().monstats.get(source.nativeSpawnClassId);
        if (row == null) break;
        cast.nativeSummonClass = row.hcIdx;
        cast.nativeSummonMode = !hasText(source.monstats.spawnmode)
            ? Engine.Monster.MODE_NU : files().MonMode.index(source.monstats.spawnmode);
        if (cast.nativeSummonMode < 0) cast.nativeSummonMode = Engine.Monster.MODE_NU;
        cast.nativeSummonPosition.set(mPosition.get(entityId).position)
            .add(source.monstats.spawnx, source.monstats.spawny);
        break;
      }
      case 53: // SKILLS_SrvSt53_MonInferno (verified 95/152 consumers)
      case 59: { // ImpInferno shares the scheduler, with its own 3-frame interval.
        Casting cast = mCasting.get(entityId);
        Skills.Entry skill = cast == null ? null : files().skills.get(cast.skillId);
        Monster monster = mMonster.get(entityId);
        if (!NativeMonInferno.supports(skill, monster, mSequence.get(entityId))) {
          log.warn("Unported MonInferno start source={} skill={} srvdo={} (MonSeq not ported)",
              entityId, cast == null ? -1 : cast.skillId, skill == null ? -1 : skill.srvdofunc);
          break;
        }
        int level = skillLevel(entityId, cast.skillId);
        cast.monInferno = new NativeMonInferno(skill, level, monster.monstats2.InfernoLen);
        UnitStates states = mUnitStates.create(entityId);
        if (states.stateList == null) states.init(entityId);
        if (!states.stateList.hasState(StateId.INFERNO))
          states.stateList.addState(StateId.INFERNO, 0, level, entityId);
        log.info("[MON_INFERNO] phase=start source={} skill={} deadline={} interval={} tail={}",
            entityId, skill.Id, cast.monInferno.deadline, cast.monInferno.interval,
            cast.monInferno.tailFrames);
        break;
      }
      case 31: { // SKILLS_SrvSt31_Charge
        Casting charge = mCasting.get(entityId);
        Skills.Entry chargeSkill = charge != null ? files().skills.get(charge.skillId) : null;
        if (mPlayer.has(entityId) && chargeSkill != null && chargeSkill.Id == SkillId.CHARGE) {
          if (targetId == Engine.INVALID_ENTITY || !isAlive(targetId)
              || !mPosition.has(targetId) || !canDamageRelation(entityId, targetId, true,
                  isPlayerEntity(targetId))) {
            log.info("[PALADIN_CHARGE] phase=start_reject source={} target={} reason=target_or_relation",
                entityId, targetId);
            mCasting.remove(entityId);
            if (mSequence.has(entityId)) mSequence.remove(entityId);
            break;
          }
          int level = Math.max(1, skillLevel(entityId, chargeSkill.Id));
          charge.chargeInitialized = true;
          charge.chargeHitProcessed = false;
          charge.chargeTargetId = targetId;
          charge.targetId = targetId;
          charge.targetVec.set(mPosition.get(targetId).position);
          charge.chargeVelocityBonusPercent = PaladinSkills.getChargeVelocityBonus(chargeSkill);
          boolean inRange = isInLiveMeleeRange(entityId, targetId);
          if (!inRange) {
            boolean path = pathfinder.findPath(entityId, mPosition.get(targetId).position, true, targetId);
            if (path && mSequence.has(entityId)) mSequence.get(entityId).mode1 = Engine.Player.MODE_RN;
            log.info("[PALADIN_CHARGE] phase=start source={} target={} level={} inRange={} path={} "
                    + "velocityBonus={} damagePct={}", entityId, targetId, level, inRange, path,
                charge.chargeVelocityBonusPercent,
                PaladinSkills.getChargeDamagePercent(chargeSkill, level));
            if (!path) cancelCasting(entityId, "charge_unreachable_target");
          } else {
            log.info("[PALADIN_CHARGE] phase=start source={} target={} level={} inRange=true "
                    + "damagePct={}", entityId, targetId, level,
                PaladinSkills.getChargeDamagePercent(chargeSkill, level));
          }
          break;
        }
        // Monster Charge uses the same native start function but has no player
        // skill-move state; reserve a collision-safe path and resolve at impact.
        if (targetId != Engine.INVALID_ENTITY && mPosition.has(targetId)) {
          boolean path = pathfinder.findPath(entityId, mPosition.get(targetId).position, true, targetId);
          MapWrapper wrapper = mMapWrapper.has(entityId) ? mMapWrapper.get(entityId) : null;
          if (!path && wrapper != null && wrapper.map != null && wrapper.zone != null) {
            log.info("[MONSTER_CHARGE] phase=start_reject entity={} target={} reason=no_reachable_path",
                entityId, targetId);
            mCasting.remove(entityId);
            if (mSequence.has(entityId)) mSequence.remove(entityId);
            break;
          }
        }
        log.info("[MONSTER_CHARGE] phase=start entity={} target={}", entityId, targetId);
        break;
      }
      case 37: { // Zeal/Fury/BloodLordFrenzy shared start function
        Casting casting = mCasting.get(entityId);
        Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
        if (skill != null && skill.Id == SkillId.ZEAL) {
          int level = Math.max(1, skillLevel(entityId, casting.skillId));
          int strikes = PaladinSkills.getZealAttackCount(skill, level);
          if (targetId == Engine.INVALID_ENTITY || strikes <= 0 || !isAlive(targetId)
              || !isValidFrenzyTarget(entityId, targetId)) {
            log.info("[PALADIN_ZEAL] phase=start_reject source={} target={} reason=target_or_formula",
                entityId, targetId);
            mCasting.remove(entityId);
            if (mSequence.has(entityId)) mSequence.remove(entityId);
            break;
          }
          casting.zealInitialized = true;
          casting.zealStrikeProcessed = false;
          casting.zealRemainingStrikes = strikes;
          casting.zealStrikeIndex = 0;
          casting.zealCurrentTargetId = targetId;
          log.info("[PALADIN_ZEAL] phase=start source={} skill={} level={} target={} strikes={} "+
                  "damagePct={} attackRatingPct={}", entityId, casting.skillId, level, targetId,
              strikes, PaladinSkills.getZealDamagePercent(skill, level),
              PaladinSkills.getZealAttackRatingPercent(skill, level));
          break;
        }
        if (DruidSkills.isFury(skill)) {
          UnitStates unitStates = mUnitStates.get(entityId);
          StateList states = unitStates != null ? unitStates.stateList : null;
          int resolvedTarget = targetId != Engine.INVALID_ENTITY
              && isAlive(targetId) && isValidFrenzyTarget(entityId, targetId)
              ? targetId : findNextFrenzyTarget(entityId, Engine.INVALID_ENTITY);
          int level = Math.max(1, skillLevel(entityId, casting.skillId));
          int strikes = DruidSkills.getFuryHitCount(skill, level);
          if (!DruidSkills.isSkillAllowedInCurrentShape(skill, states)
              || resolvedTarget == Engine.INVALID_ENTITY || strikes <= 0) {
            log.info("[DRUID_FURY] phase=start_reject source={} skill={} target={} "
                    + "wolf={} strikes={} reason=shape_target_or_formula",
                entityId, casting.skillId, resolvedTarget,
                states != null && states.hasState(StateId.WOLF), strikes);
            mCasting.remove(entityId);
            if (mSequence.has(entityId)) mSequence.remove(entityId);
            break;
          }
          casting.furyInitialized = true;
          casting.furyStrikeProcessed = false;
          casting.furyRemainingStrikes = strikes;
          casting.furyStrikeIndex = 0;
          casting.furyCurrentTargetId = resolvedTarget;
          casting.targetId = resolvedTarget;
          if (mPosition.has(resolvedTarget)) {
            casting.targetVec.set(mPosition.get(resolvedTarget).position);
          }
          log.info("[DRUID_FURY] phase=start source={} skill={} level={} target={} "
                  + "strikes={} damagePercent={} rollbackPercent={}",
              entityId, casting.skillId, level, resolvedTarget, strikes,
              DruidSkills.getFuryDamagePercent(skill, level),
              DruidSkills.getFuryRollbackPercent(skill));
          break;
        }
        if (skill == null || skill.srvdofunc != 109) break;
        int resolvedTarget = targetId != Engine.INVALID_ENTITY
            ? targetId : findNextFrenzyTarget(entityId, Engine.INVALID_ENTITY);
        if (resolvedTarget == Engine.INVALID_ENTITY) {
          log.info("[FRENZY] phase=start_reject entity={} skill={} reason=no_target",
              entityId, casting.skillId);
          mCasting.remove(entityId);
          if (mSequence.has(entityId)) mSequence.remove(entityId);
          break;
        }
        casting.targetId = resolvedTarget;
        if (mPosition.has(resolvedTarget)) {
          casting.targetVec.set(mPosition.get(resolvedTarget).position);
        }
        log.info("[FRENZY] phase=bloodlord_start entity={} skill={} target={}",
            entityId, casting.skillId, resolvedTarget);
        break;
      }
      case 38: { // SKILLS_SrvSt38_Whirlwind
        // A network client renders the D2GS-owned runtime and must not start
        // a second movement or damage loop from its local cast prediction.
        if (world.getSystem(WhirlwindSystem.class) == null) break;
        startWhirlwind(entityId, targetId, targetVec);
        break;
      }
      case 39: { // SKILLS_SrvSt39_Berserk
        startBerserk(entityId, targetId);
        break;
      }
      case 41: // Leap Attack reserves its landing at the first MonSeq action.
      case 40: { // native Leap validates and reserves its landing point on skill start
        boolean player = mClass.has(entityId) && mClass.get(entityId).type == Class.Type.PLR;
        if (player) {
          LeapSystem leaps = world.getSystem(LeapSystem.class);
          if (leaps != null && !leaps.isAuthoritative()) break;
          startLeap(entityId, targetId, targetVec, false);
          Casting cast = mCasting.get(entityId);
          if (cast != null) cast.monsterLeapStarted = mLeap.has(entityId);
        }
        log.info("[LEAP] phase=start_check entity={} player={} target={} requested=({}, {})",
            entityId, player, targetId,
            targetVec != null ? targetVec.x : Float.NaN,
            targetVec != null ? targetVec.y : Float.NaN);
        break;
      }
      default:
        log.warn("Unsupported srvstfunc({}) for {}", srvstfunc, entityId);
        // TODO: default case will log an error when all valid cases are enumerated
        // log.error("Invalid srvdofunc({}) for {}", srvstfunc, entityId);
    }
  }

  /**
   * Native {@code SKILLS_SrvSt63_Corpse_VineCycler}.
   *
   * <p>D2MOO runs this from the monster skill-start callback (not the later
   * SrvDo keyframe): the vine selects a corpse, marks it
   * {@code CORPSE_NOSELECT}, and creates {@code SrvMissileA} at the corpse
   * position with the vine's player owner.</p>
   */
  private void startCorpseVineCycler(int entityId, int targetId) {
    if (!mMonster.has(entityId) || !mSummonedPet.has(entityId)
        || targetId < 0 || !mCorpse.has(targetId) || !mMonster.has(targetId)
        || !mPosition.has(targetId) || !mAttributesWrapper.has(targetId)) {
      log.info("[VINE_CORPSE] phase=start_reject source={} target={} reason=unit_or_corpse_missing",
          entityId, targetId);
      return;
    }
    Casting casting = mCasting.get(entityId);
    Skills.Entry skill = casting != null && files() != null && files().skills != null
        ? files().skills.get(casting.skillId) : null;
    int skillId = casting != null ? casting.skillId : -1;
    int level = Math.max(1, skillId >= 0 ? skillLevel(entityId, skillId) : 1);
    SummonedPet pet = mSummonedPet.get(entityId);
    int ownerId = pet != null ? pet.ownerId : Engine.INVALID_ENTITY;
    Missiles.Entry missile = skill != null && skill.srvmissilea != null
        ? files().Missiles.get(skill.srvmissilea) : null;
    UnitStates targetStates = mUnitStates.has(targetId) ? mUnitStates.get(targetId) : null;
    StateList stateList = targetStates != null ? targetStates.stateList : null;
    Corpse corpse = mCorpse.get(targetId);
    if (ownerId < 0 || skill == null || missile == null
        || !CorpseConsumption.selectable(corpse, mMonster.get(targetId),
            mAttributesWrapper.get(targetId).attrs, stateList)) {
      log.info("[VINE_CORPSE] phase=start_reject source={} target={} skill={} owner={} "
              + "missile={} reason=eligibility",
          entityId, targetId, skillId, ownerId,
          missile != null ? missile.Missile : "missing");
      return;
    }
    if (targetStates == null) targetStates = mUnitStates.create(targetId).init(world, targetId);
    if (targetStates.stateList == null) targetStates.init(world, targetId);
    UnitState noSelect = targetStates.stateList.addState(
        StateId.CORPSE_NOSELECT, Integer.MAX_VALUE, level, entityId);
    if (noSelect != null) {
      noSelect.skillId = skillId;
      noSelect.needsSync = true;
    }
    if (factory == null) {
      log.warn("[VINE_CORPSE] phase=missile_reject source={} target={} reason=factory_missing",
          entityId, targetId);
      return;
    }
    int missileId = factory.createMissile(missile, Vector2.X,
        mPosition.get(targetId).position, ownerId, level);
    if (missileId >= 0 && mMissile.has(missileId)) {
      Missile projectile = mMissile.get(missileId);
      projectile.skillId = skillId;
      projectile.damageLevel = level;
      projectile.targetId = targetId;
      log.info("[VINE_CORPSE] phase=missile_create source={} owner={} target={} skill={} "
              + "level={} missileId={} missile={} origin=({}, {})",
          entityId, ownerId, targetId, skillId, level, missileId, missile.Missile,
          mPosition.get(targetId).position.x, mPosition.get(targetId).position.y);
    } else {
      log.warn("[VINE_CORPSE] phase=missile_create_failed source={} owner={} target={} "
              + "skill={} missile={}", entityId, ownerId, targetId, skillId, missile.Missile);
    }
  }

  private void srvdofunc(int entityId, int srvdofunc, int targetId, Vector2 targetVec) {
    log.traceEntry("srvdofunc(entityId: {}, srvdofunc: {}, targetId: {}, targetVec: {})",
        entityId, srvdofunc, targetId, targetVec);
    switch (srvdofunc) {
      case 94: { // SKILLS_SrvDo094_Submerge: clear action, stop SQ at source frame zero.
        Sequence sequence = mSequence.get(entityId);
        AnimData anim = mAnimData.get(entityId);
        if (sequence == null || !(sequence.nativeSubmerge || sequence.nativeFrogHidden)) {
          // Sharing callback 94 does not implement arbitrary other MonSeqs.
          log.warn("Unported Submerge sequence | entity={} mode={}", entityId,
              sequence == null ? -1 : sequence.mode1);
          break;
        }
        if (anim != null && anim.frame <= 0) {
          sequence.nativeSubmergeHeld = true;
          anim.override = 0;
          log.info("[MONSTER_SUBMERGE] phase=held entity={} sourceFrame=0", entityId);
        }
        // The dispatcher consumes nActionFrame once; do not restart or damage.
        break;
      }
      case 0:
        break;
      case 4: { // SKILLS_SrvDo004_Unsummon
        Casting casting = mCasting.get(entityId);
        Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
        if (ServerSkillSystem.isUnsummonSkill(skill, casting != null ? casting.skillId : -1)
            && casting != null && mSummonedPet.has(casting.targetId)) {
          SummonedPetSystem pets = world.getSystem(SummonedPetSystem.class);
          if (pets != null) pets.beginUnsummon(casting.targetId, "skill");
        }
        break;
      }
      case 6:   // Inner Sight/Slow Missiles: ServerSkillSystem applies the state.
      case 15:  // Decoy/Dopplezon: ServerSkillSystem creates the owned summon.
      case 16:  // Valkyrie: ServerSkillSystem creates the owned summon.
      case 110: // RogueMissile: ServerSkillSystem creates the authoritative missile.
      case 19:  // Arctic Blast stream: ServerSkillSystem creates the owned missile.
      case 118: // Twister/Tornado: ServerSkillSystem creates native seeded spread.
        // Actioneer is responsible for the animation keyframe only.  These
        // callbacks are consumed by ServerSkillSystem from the same
        // SkillDoEvent; falling through to the warning path would incorrectly
        // report a successful native effect as unsupported.
        break;
      case 120: { // SKILLS_SrvDo120_FeralRage_Maul
        resolveFeralMaul(entityId, targetId);
        break;
      }
      case 121: { // SKILLS_SrvDo121_Rabies
        resolveRabies(entityId, targetId);
        break;
      }
      case 122: { // SKILLS_SrvDo122_Hunger
        resolveHunger(entityId, targetId);
        break;
      }
      case 13: { // SKILLS_SrvDo013_Fend_Zeal_Fury
        Casting casting = mCasting.get(entityId);
        Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
        if (skill != null && skill.Id == SkillId.FEND) resolveFend(entityId);
        else if (skill != null && skill.Id == SkillId.ZEAL) resolveZeal(entityId);
        else if (DruidSkills.isFury(skill)) resolveFury(entityId);
        else log.warn("Unsupported shared srvdofunc(13) for {} skill={}",
            entityId, skill != null ? skill.skill : "none");
        break;
      }
      case 32: { // SKILLS_SrvDo032_PoisonDagger
        resolvePoisonDagger(entityId, targetId);
        break;
      }
      case 79: { // SKILLS_SrvDo079_Conversion
        resolveConversion(entityId, targetId);
        break;
      }
      case 1: // attack
      case 7: // native Jab: same authoritative hit path, skill-specific animation
      case 11: // native Charged Strike: melee hit plus bolts from ServerSkillSystem
      case 14: // native Lightning Strike: melee hit plus chain from ServerSkillSystem
      case 34: // Assassin physical/leech charge-up strikes
      case 35: // Assassin elemental charge-up strikes
      case 42: // Dragon Talon finisher
      case 46: // Dragon Claw finisher
      case 50: // Dragon Tail finisher
      case 52: // Dragon Flight finisher hit
      case 2: // Berserk and other native SrvDo002 melee skills
      case 9: // player Frenzy
      case 70: // Double Swing
      case 109: { // monster Frenzy / BloodLordFrenzy
        Casting vengeanceCasting = mCasting.get(entityId);
        Skills.Entry vengeanceSkill = vengeanceCasting != null
            ? files().skills.get(vengeanceCasting.skillId) : null;
        if (srvdofunc == 2 && vengeanceSkill != null && vengeanceSkill.Id == SkillId.IMPALE) {
          resolveImpale(entityId, targetId);
          break;
        }
        if (srvdofunc == 2 && vengeanceSkill != null
            && vengeanceSkill.Id == SkillId.VENGEANCE) {
          resolveVengeance(entityId, targetId);
          break;
        }
        if (srvdofunc == 7) {
          log.info("[MONSTER_SKILL] phase=jab entity={} target={} using=melee_hit_pipeline",
              entityId, targetId);
        }
        Casting activeCasting = mCasting.get(entityId);
        Skills.Entry activeSkill = activeCasting != null
            ? files().skills.get(activeCasting.skillId) : null;
        int activeSkillLevel = activeCasting != null
            ? Math.max(1, skillLevel(entityId, activeCasting.skillId)) : 1;
        boolean frenzyAttack = srvdofunc == 9 || srvdofunc == 109;
        int frenzyStrike = -1;
        Item frenzyWeapon = null;
        Item doubleSwingWeapon = null;
        boolean leftSwing = false;
        if (srvdofunc == 70) {
          Sequence swing = mSequence.get(entityId);
          if (activeCasting == null || swing == null || !swing.doubleSwing
              || !hasTwoFrenzyWeapons(entityId)) break;
          leftSwing = (swing.doubleSwingCursor >>> 8) >= AnimStepper.DOUBLE_SWING_SECOND_HIT;
          if (leftSwing) {
            targetId = findNextMeleeSearchTarget(entityId, targetId);
            if (targetId == Engine.INVALID_ENTITY) break;
            activeCasting.targetId = targetId;
            activeCasting.targetVec.set(mPosition.get(targetId).position);
          }
          if (targetId == Engine.INVALID_ENTITY
              || !isInMeleeRange(entityId, targetId, leftSwing ? 3 : 0)) break;
          doubleSwingWeapon = frenzyWeapon(entityId, leftSwing ? 1 : 0);
        }
        boolean dragonTalon = srvdofunc == 42;
        boolean dragonTalonLastKick = false;
        boolean dragonClaw = srvdofunc == 46;
        int dragonClawStrike = -1;
        Item dragonClawWeapon = null;
        boolean dragonTail = srvdofunc == 50;
        boolean dragonFlight = srvdofunc == 52;
        boolean amazonJab = srvdofunc == 7 && activeCasting != null
            && activeSkill != null && activeSkill.Id == SkillId.JAB;
        // Native SrvSt05/SrvDo007 owns exactly three Jab records.  A stale
        // animation keyframe after the sequence has finished must not fall
        // through to the generic SrvDo002 melee path as a fourth hit.
        if (amazonJab && activeCasting.jabRemainingStrikes <= 0) break;
        boolean jab = amazonJab && activeCasting.jabRemainingStrikes > 0;
        boolean berserk = activeSkill != null && activeSkill.srvstfunc == 39
            && activeSkill.srvdofunc == 2;
        boolean barbarianWeaponSkill = isBarbarianSrvDo002Skill(activeSkill);
        boolean fireClaws = activeSkill != null && DruidSkills.isFireClaws(activeSkill);
        boolean lightningStrike = activeSkill != null
            && (activeSkill.Id == SkillId.LIGHTNING_STRIKE
                || "Lightning Strike".equalsIgnoreCase(activeSkill.skill));
        Item berserkWeapon = null;
        CombatSystem.CombatResult dragonTailCombat = dragonTail && activeCasting != null
            && activeCasting.dragonTailPrepared
            && activeCasting.dragonTailTargetId == targetId
            ? activeCasting.dragonTailCombat : null;
        CombatSystem.CombatResult amazonElementalCombat = activeCasting != null
            && activeCasting.amazonElementalPrepared
            && activeCasting.amazonElementalTargetId == targetId
            ? activeCasting.amazonElementalCombat : null;
        if (frenzyAttack) {
          if (activeCasting == null || activeSkill == null) break;
          if (!activeCasting.frenzyInitialized) {
            if (srvdofunc == 9 && !hasTwoFrenzyWeapons(entityId)) {
              log.info("[FRENZY] phase=reject entity={} skill={} reason=requires_two_melee_weapons",
                  entityId, activeCasting.skillId);
              mCasting.remove(entityId);
              if (mSequence.has(entityId)) mSequence.remove(entityId);
              break;
            }
            activeCasting.frenzyInitialized = true;
            activeCasting.frenzyStrikeIndex = 0;
            activeCasting.frenzyOriginalTargetId = targetId;
          }
          FrenzyRuntime runtime = mFrenzyRuntime.create(entityId);
          if (runtime.skillId != activeCasting.skillId) {
            runtime.set(activeCasting.skillId, false);
          }
          if (runtime.previousStrikeHit && mUnitStates.has(entityId)) {
            UnitStates states = mUnitStates.get(entityId);
            if (states.stateList == null) states.init(world, entityId);
            UnitState state = BarbarianSkills.applyFrenzyState(
                states.stateList, activeSkill, activeSkillLevel, entityId);
            log.info("[FRENZY] phase=apply_previous source={} skill={} state={} level={} "
                    + "stacks={} velocityPercent={} animationRatePercent={} duration={}",
                entityId, activeCasting.skillId,
                state != null ? StateId.getName(state.stateId) : "none", activeSkillLevel,
                state != null ? state.runtimeValue : 0,
                state != null ? state.velocityModifier : 0,
                state != null ? state.animationRateModifier : 0,
                state != null ? state.duration : 0);
          }
          frenzyStrike = activeCasting.frenzyStrikeIndex++;
          if ((frenzyStrike & 1) != 0) {
            targetId = findNextFrenzyTarget(
                entityId, activeCasting.frenzyOriginalTargetId);
          } else {
            targetId = activeCasting.frenzyOriginalTargetId;
          }
          frenzyWeapon = frenzyWeapon(entityId, frenzyStrike);
          runtime.previousStrikeHit = false;
          log.info("[FRENZY] phase=strike_start source={} skill={} index={} hand={} "
                  + "originalTarget={} resolvedTarget={} weapon={}",
              entityId, activeCasting.skillId, frenzyStrike + 1,
              (frenzyStrike & 1) == 0 ? "right" : "left",
              activeCasting.frenzyOriginalTargetId, targetId,
              frenzyWeapon != null ? frenzyWeapon.code : "monster_profile");
        }
        if (dragonFlight) {
          if (activeCasting == null || activeSkill == null
              || !activeCasting.dragonFlightInitialized) {
            log.info("[ASSASSIN_DRAGON_FLIGHT] phase=reject entity={} target={} reason=not_initialized",
                entityId, targetId);
            break;
          }
          if (!activeCasting.dragonFlightWarped) {
            if (resolveDragonFlightWarp(entityId, targetId)) {
              activeCasting.dragonFlightWarped = true;
            } else {
              log.info("[ASSASSIN_DRAGON_FLIGHT] phase=warp_reject entity={} target={}",
                  entityId, targetId);
              mCasting.remove(entityId);
              if (mSequence.has(entityId)) mSequence.remove(entityId);
            }
            break;
          }
          if (activeCasting.dragonFlightKickProcessed) break;
          activeCasting.dragonFlightKickProcessed = true;
        }
        if (dragonTalon) {
          if (activeCasting == null || activeSkill == null) break;
          if (!activeCasting.dragonTalonInitialized) {
            activeCasting.dragonTalonRemainingKicks =
                AssassinSkills.getDragonTalonKickCount(activeSkill, activeSkillLevel);
            activeCasting.dragonTalonInitialized = true;
          }
          if (activeCasting.dragonTalonRemainingKicks <= 0) break;
          activeCasting.dragonTalonKickProcessed = true;
          activeCasting.dragonTalonRemainingKicks--;
          dragonTalonLastKick = activeCasting.dragonTalonRemainingKicks == 0;
        }
        if (dragonClaw) {
          if (activeCasting == null || activeSkill == null) break;
          if (!activeCasting.dragonClawInitialized) {
            // Legacy/synthetic callers may dispatch the keyframe without
            // SrvSt25 or inventory data. Preserve one generic finisher hit.
            activeCasting.dragonClawRemainingStrikes = 1;
            activeCasting.dragonClawStrikeIndex = 0;
            activeCasting.dragonClawInitialized = true;
          }
          if (activeCasting.dragonClawRemainingStrikes <= 0) break;
          dragonClawStrike = activeCasting.dragonClawStrikeIndex++;
          activeCasting.dragonClawStrikeProcessed = true;
          activeCasting.dragonClawRemainingStrikes--;
          dragonClawWeapon = dragonClawWeapon(entityId, dragonClawStrike);
        }
        if (jab) {
          activeCasting.jabStrikeProcessed = true;
          activeCasting.jabRemainingStrikes--;
          log.info("[AMAZON_JAB] phase=strike entity={} target={} remaining={}",
              entityId, targetId, activeCasting.jabRemainingStrikes);
        }
        if (fireClaws) {
          resolveFireClaws(entityId, targetId);
          break;
        }
        boolean loggedMonsterMelee = isMonsterMeleeMode(entityId);
        Monster attackingMonster = loggedMonsterMelee ? mMonster.get(entityId) : null;
        if (targetId == Engine.INVALID_ENTITY) {
          if (hasMonsterAttackMissile(entityId) && mCasting.has(entityId)
              && mCasting.get(entityId).skillId == SkillCodes.attack) {
            spawnMonsterAttackMissile(entityId, targetId);
            break;
          }
          logMonsterMeleeReject(entityId, attackingMonster, targetId, "invalid_target");
          break;
        }
        if (!mAttributesWrapper.has(targetId)) {
          logMonsterMeleeReject(entityId, attackingMonster, targetId, "target_attributes_missing");
          break;
        }
        // Player components are authoritative for PvP identity.  Some native
        // monster tests intentionally omit the presentation Class component,
        // so using isPlayerEntity() here would misclassify a valid player
        // target and block an otherwise normal monster attack.
        boolean attackerPlayerUnit = mPlayer.has(entityId) || mMercenary.has(entityId)
            || mSummonedPet.has(entityId);
        boolean targetPlayerUnit = mPlayer.has(targetId) || mMercenary.has(targetId)
            || mSummonedPet.has(targetId);
        if (!canDamageRelation(
            entityId, targetId, attackerPlayerUnit, targetPlayerUnit)) {
          log.info("[COMBAT_RELATION] phase=reject source={} target={} "
                  + "sourcePlayerAligned={} targetPlayerAligned={}",
              entityId, targetId, attackerPlayerUnit, targetPlayerUnit);
          logMonsterMeleeReject(entityId, attackingMonster, targetId, "relation_rejected");
          break;
        }
        boolean attackerPlayer = isPlayerEntity(entityId);
        boolean targetPlayer = isPlayerEntity(targetId);
        boolean ignoreTargetDefenseAllowed = isIgnoreTargetDefenseAllowed(targetId);
        log.debug("{} attack {}", entityId, targetId);

        if (mCasting.has(entityId)
            && ((srvdofunc == 1 && mCasting.get(entityId).skillId == SkillCodes.attack)
                || srvdofunc == 2 || srvdofunc == 9 || srvdofunc == 11 || srvdofunc == 14
                || srvdofunc == 34 || srvdofunc == 35
                || AssassinSkills.isFinishingMove(srvdofunc)
                || srvdofunc == 109)) {
          if (isPlayerRangedNormalAttack(entityId)) {
            // ServerSkillSystem creates the Arrow/Bolt at this keyframe.
            break;
          }
          int bonus = lightningStrike ? 0 : isPlayerEntity(entityId) ? 3 : 0;
          // Native monster basic attacks backed by MonStats.MissA1/MissA2
          // are ranged even though they use the shared Attack skill.  The
          // melee-range rejection must not run before their projectile is
          // created at this keyframe.
          boolean rangedMonsterAttack = isMonsterProjectileSkill(entityId)
              || hasMonsterAttackMissile(entityId);
          if (!rangedMonsterAttack && dragonTailCombat == null && !dragonFlight
              && !isInMeleeRange(entityId, targetId, bonus)) {
            log.info("[MELEE_RANGE] phase=reject source={} target={} distance={} range={}",
                entityId, targetId,
                mPosition.get(entityId).position.dst(mPosition.get(targetId).position),
                getMeleeRange(entityId) + bonus + 1);
            if (loggedMonsterMelee) {
              log.info("[MONSTER_MELEE] phase=range_reject entity={} monster={} mode={} target={} "
                      + "distance={} range={} resurrected={} resurrectedBy={} playerRevive={}",
                  entityId, monsterName(attackingMonster), monsterModeName(entityId), targetId,
                  mPosition.get(entityId).position.dst(mPosition.get(targetId).position),
                  getMeleeRange(entityId) + bonus + 1, attackingMonster.resurrected,
                  attackingMonster.resurrectedBy, attackingMonster.playerRevive);
            }
            break;
          }
        }

        // Native monster attacks with MissA1/MissA2 are projectile attacks,
        // even though their AI enters the shared Attack skill (srvdofunc=1).
        // Resolve them at the same animation keyframe as melee damage so the
        // server remains authoritative for creation, collision and damage.
        if (isMonsterProjectileSkill(entityId)) {
          // ServerSkillSystem consumes the following SkillDoEvent and creates
          // the Skills.txt projectile. Applying melee damage here as well
          // would make one monster spell hit twice.
          break;
        }
        if (hasMonsterAttackMissile(entityId)) {
          if (spawnMonsterAttackMissile(entityId, targetId)) {
            break;
          }
          // A monster row with MissA1/MissA2 is a ranged native attack. Do
          // not fall through to melee damage when the projectile could not be
          // resolved; that would make a failed visual spawn deal an unrelated
          // hit at arbitrary distance.
          log.warn("[MONSTER_MISSILE] attack_blocked entity={} target={} reason=projectile_creation_failed",
              entityId, targetId);
          break;
        }

        // Check if this is a throwing attack and consume quantity
        if (mCasting.has(entityId)) {
          Casting casting = mCasting.get(entityId);
          Skills.Entry skill = files().skills.get(casting.skillId);
          boolean isThrowAttack = NativeSkillResolver.isThrowableSkill(skill);
          if (isThrowAttack && mClass.has(entityId) && mClass.get(entityId).type == Class.Type.PLR) {
            Item weapon = getThrowableWeapon(entityId);
            
            if (weapon != null && weapon.base != null) {
              StatRef quantity = weapon.attrs.base().get(Stat.quantity);
              if (quantity != null && quantity.asInt() > 0) {
                // Decrease quantity by 1
                quantity.sub(1);
              }
            }
          }
        }

        Attributes attrs = mAttributesWrapper.get(targetId).attrs;
        syncCombatDefenderContext(targetId);
        // 使用 get(stat, dst) 接口避免重用问题
        StatRef hitpoints = attrs.get(Stat.hitpoints, StatRef.obtain());
        if (hitpoints == null) {
          log.warn("{} has no hitpoints stat", targetId);
          break;
        }
        log.debug("{} {}", targetId, hitpoints.asFixed());

        if (!mAttributesWrapper.has(entityId)) {
          log.debug("{} has no attributes, cannot attack", entityId);
          logMonsterMeleeReject(entityId, attackingMonster, targetId,
              "attacker_attributes_missing");
          break;
        }
        Attributes attackerAttrs = mAttributesWrapper.get(entityId).attrs;
        CombatSystem.CombatResult combat;
        if (amazonElementalCombat != null) {
          combat = amazonElementalCombat;
          activeCasting.amazonElementalCombat = null;
          activeCasting.amazonElementalTargetId = Engine.INVALID_ENTITY;
          activeCasting.amazonElementalWeapon = null;
          activeCasting.amazonElementalPrepared = false;
          log.info("[AMAZON_ELEMENTAL_MELEE] phase=keyframe source={} target={} skill={} "
                  + "physical={} lightning={} total={} chance={} hit={} blocked={}",
              entityId, targetId, activeSkill != null ? activeSkill.skill : "unknown",
              combat.physicalDamageHp(), combat.elementalDamage[CombatSystem.DAMAGE_LIGHTNING],
              combat.totalDamageHp(), combat.hitChance, combat.hit, combat.blocked);
        } else if (berserk) {
          berserkWeapon = whirlwindPrimaryWeapon(entityId);
          if (!activeCasting.weaponSkillPrepared || activeCasting.weaponSkillProcessed
              || activeCasting.weaponSkillTargetId != targetId) break;
          combat = activeCasting.weaponSkillCombat;
          activeCasting.weaponSkillCombat = null;
          activeCasting.weaponSkillPrepared = false;
          activeCasting.weaponSkillProcessed = true;
        } else if (barbarianWeaponSkill) {
          if (activeCasting == null || !activeCasting.weaponSkillPrepared
              || activeCasting.weaponSkillProcessed
              || activeCasting.weaponSkillTargetId != targetId
              || activeCasting.weaponSkillCombat == null) break;
          combat = activeCasting.weaponSkillCombat;
          activeCasting.weaponSkillCombat = null;
          activeCasting.weaponSkillPrepared = false;
          activeCasting.weaponSkillProcessed = true;
        } else if (doubleSwingWeapon != null) {
          combat = rollWeaponSkill(entityId, targetId, activeSkill, activeSkillLevel, leftSwing);
          log.info("[DOUBLE_SWING] entity={} target={} hand={} hit={} blocked={}",
              entityId, targetId, leftSwing ? "left" : "right", combat.hit, combat.blocked);
        } else if (frenzyAttack && srvdofunc == 9 && frenzyWeapon != null) {
          combat = rollWeaponSkill(entityId, targetId, activeSkill, activeSkillLevel,
              (frenzyStrike & 1) != 0);
        } else if (frenzyAttack) {
          int attackRating = BarbarianSkills.getFrenzyAttackRating(
              activeSkill, activeSkillLevel, attackerAttrs, attackerPlayer);
          combat = combatSystemResolver.calculatePrecomputedMeleeAttackWithContext(
              attackerAttrs, attrs, attackerPlayer, targetPlayer,
              monsterAttackMinDamage(entityId), monsterAttackMaxDamage(entityId), attackRating,
              stateList(entityId), stateList(targetId), isEntityMoving(targetId),
              nativeDifficultyContext());
        } else if (dragonTail) {
          if (activeCasting == null || activeSkill == null) break;
          if (dragonTailCombat == null) {
            int[] kickDamage = AssassinSkills.calculateDragonTailKickDamage(
                activeSkill, activeSkillLevel, attackerAttrs, equippedBoots(entityId));
            int attackRating = AssassinSkills.dragonTailAttackRating(
                activeSkill, activeSkillLevel, attackerAttrs);
            dragonTailCombat = combatSystemResolver.calculatePrecomputedMeleeAttackWithContext(
                attackerAttrs, attrs, attackerPlayer, targetPlayer,
                kickDamage[0], kickDamage[1], attackRating,
                stateList(entityId), stateList(targetId), isEntityMoving(targetId), nativeDifficultyContext());
          }
          combat = dragonTailCombat;
          activeCasting.dragonTailCombat = null;
          activeCasting.dragonTailTargetId = Engine.INVALID_ENTITY;
          activeCasting.dragonTailPrepared = false;
          log.info("[ASSASSIN_DRAGON_TAIL] phase=primary entity={} target={} physical={} "
                  + "total={} attackRating={} chance={}",
              entityId, targetId, combat.physicalDamageHp(), combat.totalDamageHp(),
              AssassinSkills.dragonTailAttackRating(activeSkill, activeSkillLevel, attackerAttrs),
              combat.hitChance);
        } else if (dragonTalon) {
          int[] kickDamage = AssassinSkills.calculateDragonTalonKickDamage(
              activeSkill, activeSkillLevel, attackerAttrs, equippedBoots(entityId));
          int attackRating = AssassinSkills.dragonTalonAttackRating(
              activeSkill, activeSkillLevel, attackerAttrs);
          combat = combatSystemResolver.calculatePrecomputedMeleeAttackWithContext(
              attackerAttrs, attrs, attackerPlayer, targetPlayer,
              kickDamage[0], kickDamage[1], attackRating,
              0, CombatSystem.DAMAGE_PHYSICAL,
              stateList(entityId), stateList(targetId), isEntityMoving(targetId),
              null, true, nativeDifficultyContext());
          log.info("[ASSASSIN_DRAGON_TALON] phase=kick entity={} target={} index={} remaining={} "
                  + "damageRange={}..{} attackRating={} last={}",
              entityId, targetId, activeCasting.dragonTalonSuccessfulKicks + 1,
              activeCasting.dragonTalonRemainingKicks,
              kickDamage[0], kickDamage[1], attackRating, dragonTalonLastKick);
        } else if (dragonFlight) {
          int[] kickDamage = AssassinSkills.calculateDragonFlightKickDamage(
              activeSkill, activeSkillLevel, attackerAttrs, equippedBoots(entityId));
          int attackRating = AssassinSkills.dragonFlightAttackRating(
              activeSkill, activeSkillLevel, attackerAttrs);
          combat = combatSystemResolver.calculatePrecomputedMeleeAttackWithContext(
              attackerAttrs, attrs, attackerPlayer, targetPlayer,
              kickDamage[0], kickDamage[1], attackRating,
              stateList(entityId), stateList(targetId), isEntityMoving(targetId), nativeDifficultyContext());
          log.info("[ASSASSIN_DRAGON_FLIGHT] phase=kick entity={} target={} "
                  + "damageRange={}..{} attackRating={} chance={}",
              entityId, targetId, kickDamage[0], kickDamage[1], attackRating,
              combat.hitChance);
        } else if (dragonClaw && dragonClawWeapon != null) {
          int[] clawDamage = AssassinSkills.calculateDragonClawDamage(
              activeSkill, activeSkillLevel, attackerAttrs, dragonClawWeapon);
          int attackRating = AssassinSkills.dragonClawAttackRating(
              activeSkill, activeSkillLevel, attackerAttrs);
          combat = combatSystemResolver.calculatePrecomputedMeleeAttackWithContext(
              attackerAttrs, attrs, attackerPlayer, targetPlayer,
              clawDamage[0], clawDamage[1], attackRating,
              0, CombatSystem.DAMAGE_PHYSICAL,
              stateList(entityId), stateList(targetId), isEntityMoving(targetId),
              null, true, nativeDifficultyContext());
          log.info("[ASSASSIN_DRAGON_CLAW] phase=strike entity={} target={} index={} hand={} "
                  + "weapon={} damageRange={}..{} attackRating={} remaining={}",
              entityId, targetId, dragonClawStrike + 1,
              dragonClawStrike == 0 ? "right" : "left", dragonClawWeapon.code,
              clawDamage[0], clawDamage[1], attackRating,
              activeCasting.dragonClawRemainingStrikes);
        } else if (jab && activeSkill != null && (attackerPlayer || mMercenary.has(entityId))) {
          combat = rollWeaponSkill(entityId, targetId, activeSkill, activeSkillLevel, false);
        } else if (jab && activeSkill != null) {
          Item jabWeapon = activeAttackWeapon(entityId);
          int[] weaponDamage = AmazonSkills.calculateWeaponDamage(
              activeSkill, activeSkillLevel, attackerAttrs, jabWeapon, stateList(entityId));
          int attackRating = amazonAttackRating(
              entityId, activeSkill, activeSkillLevel, attackerAttrs, attackerPlayer);
          int conversion = activeSkill.EType != null && !activeSkill.EType.isEmpty()
              ? Math.max(0, Math.min(100,
                  SkillFormula.evaluate(activeSkill.calc4, activeSkill, activeSkillLevel))) : 0;
          combat = combatSystemResolver.calculatePrecomputedMeleeAttackWithContext(
              attackerAttrs, attrs, attackerPlayer, targetPlayer,
              weaponDamage[0], weaponDamage[1], attackRating,
              conversion, lightningDamageType(activeSkill.EType),
              stateList(entityId), stateList(targetId), isEntityMoving(targetId),
              weaponMastery(entityId, jabWeapon, false), nativeDifficultyContext());
          log.info("[AMAZON_JAB] phase=roll source={} target={} level={} strike={} "
                  + "damageRange={}..{} attackRating={} chance={}",
              entityId, targetId, activeSkillLevel,
              AmazonSkills.getJabHitCount() - activeCasting.jabRemainingStrikes,
              weaponDamage[0], weaponDamage[1], attackRating, combat.hitChance);
        } else if (lightningStrike) {
          int level = Math.max(1, activeSkillLevel);
          int lightningMin = MissileDamageResolver.skillElementalDamage(
              activeSkill, level, true, name -> baseSkillLevel(entityId, name));
          int lightningMax = MissileDamageResolver.skillElementalDamage(
              activeSkill, level, false, name -> baseSkillLevel(entityId, name));
          int mastery = Math.max(0, statInt(attackerAttrs, Stat.passive_ltng_mastery));
          lightningMin = lightningMin * (100 + mastery) / 100;
          lightningMax = Math.max(lightningMin, lightningMax * (100 + mastery) / 100);
          int damagePercent = Math.max(0,
              SkillFormula.evaluate(activeSkill.calc1, activeSkill, level));
          int conversionPercent = activeSkill.EType != null && !activeSkill.EType.isEmpty()
              ? Math.max(0, SkillFormula.evaluate(activeSkill.calc4, activeSkill, level)) : 0;
          combat = combatSystemResolver.calculateLightningStrikeAttackWithContext(
              attackerAttrs, attrs, attackerPlayer, targetPlayer,
              lightningMin, lightningMax, damagePercent,
              conversionPercent, lightningDamageType(activeSkill.EType),
              stateList(entityId), stateList(targetId), isEntityMoving(targetId),
              nativeDifficultyContext(), isDemonTarget(targetId), isUndeadTarget(targetId),
              ignoreTargetDefenseAllowed);
          log.info("[AMAZON_LIGHTNING_STRIKE] phase=melee_hit source={} target={} level={} "
                  + "lightning={}..{} damagePercent={} conversion={} chance={}",
              entityId, targetId, level, lightningMin, lightningMax, damagePercent,
              conversionPercent, combat.hitChance);
        } else {
          Item attackWeapon = activeAttackWeapon(entityId);
          MonsterUniqueModifiers.ElementalAttack uniqueAttack = attackingMonster == null
              ? null : MonsterUniqueModifiers.rollSpectralHit(
                  attackingMonster, attackerAttrs, combatDifficulty());
          if (attackingMonster != null && !attackerPlayer && !mMercenary.has(entityId)) {
            NativeUnitRandom meleeRng = NativeUnitRandom.monster(attackingMonster, gameSeed(), entityId);
            CombatSystem meleeCombat = serverContext == null ? combatSystemResolver
                : new CombatSystem(meleeRng, NativeUnitRandom.unit(world, gameSeed(), targetId));
            combat = meleeCombat.calculateMonsterMeleeAttack(
                attackerAttrs, attrs, targetPlayer,
                monsterAttackMinDamage(entityId), monsterAttackMaxDamage(entityId),
                monsterAttackRating(entityId), attackingMonster.modeElements,
                uniqueAttack == null ? null : uniqueAttack.min,
                uniqueAttack == null ? null : uniqueAttack.max,
                uniqueAttack == null ? 0 : uniqueAttack.coldLength,
                uniqueAttack == null ? 0 : uniqueAttack.poisonLength,
                stateList(entityId), stateList(targetId), isEntityMoving(targetId),
                nativeDifficultyContext(), isDemonTarget(targetId), isUndeadTarget(targetId),
                ignoreTargetDefenseAllowed, attackingMonster.monstats == null ? 0 : attackingMonster.monstats.Crit);
            if (serverContext != null) attackingMonster.rngState = meleeRng.state();
          } else if (uniqueAttack == null && (attackerPlayer || mMercenary.has(entityId))
              && (activeCasting == null || activeCasting.skillId == SkillCodes.attack
                  || activeCasting.skillId == SkillCodes.left_hand_swing)) {
            com.riiablo.engine.server.combat.WeaponAttackSource source =
                com.riiablo.engine.server.combat.WeaponAttackSource.forUnit(world, entityId,
                    false, activeCasting != null && activeCasting.skillId == SkillCodes.left_hand_swing);
            CombatSystem ordinaryCombat = serverContext == null ? combatSystemResolver
                : new CombatSystem(NativeUnitRandom.unit(world, gameSeed(), entityId),
                    NativeUnitRandom.unit(world, gameSeed(), targetId));
            combat = ordinaryCombat.calculateOrdinaryWeaponAttack(
                attackerAttrs, attrs, attackerPlayer, targetPlayer, source,
                stateList(entityId), stateList(targetId), isEntityMoving(targetId),
                nativeDifficultyContext(), isDemonTarget(targetId), isUndeadTarget(targetId),
                ignoreTargetDefenseAllowed);
          } else if (uniqueAttack == null) {
            combat = combatSystemResolver.calculateAttackAtDifficulty(
                attackerAttrs, attrs, attackerPlayer, targetPlayer, false,
                monsterAttackMinDamage(entityId), monsterAttackMaxDamage(entityId),
                monsterAttackRating(entityId), false, null, null, 0, 0,
                stateList(entityId), stateList(targetId), isEntityMoving(targetId),
                weaponMastery(entityId, attackWeapon, false),
                nativeDifficultyContext(), 0,
                isDemonTarget(targetId), isUndeadTarget(targetId),
                ignoreTargetDefenseAllowed, false);
          } else {
            combat = combatSystemResolver.calculateAttackAtDifficulty(
                attackerAttrs, attrs, attackerPlayer, targetPlayer, false,
                monsterAttackMinDamage(entityId), monsterAttackMaxDamage(entityId),
                monsterAttackRating(entityId), false, uniqueAttack.min, uniqueAttack.max,
                uniqueAttack.coldLength, uniqueAttack.poisonLength,
                stateList(entityId), stateList(targetId), isEntityMoving(targetId),
                weaponMastery(entityId, attackWeapon, false),
                nativeDifficultyContext(), 0,
                isDemonTarget(targetId), isUndeadTarget(targetId),
                ignoreTargetDefenseAllowed, false);
          }
        }
        // D2Game UNITEVENT_ATTACKEDINMELEE is emitted for every valid melee
        // attack roll, before miss/block stops the damage path. Shiver Armor
        // consumes this event instead of the later DAMAGEDINMELEE packet.
        events.dispatch(MeleeAttackEvent.obtain(
            entityId, targetId, combat.hit, combat.blocked));
        if (loggedMonsterMelee) {
          int attackRating = monsterAttackRating(entityId);
          if (attackRating <= 0) attackRating = statInt(attackerAttrs, Stat.tohit);
          int minDamage = monsterAttackMinDamage(entityId);
          int maxDamage = monsterAttackMaxDamage(entityId);
          if (minDamage <= 0 && maxDamage <= 0) {
            minDamage = statInt(attackerAttrs, Stat.mindamage);
            maxDamage = statInt(attackerAttrs, Stat.maxdamage);
          }
          String result = !combat.hit ? "miss" : combat.blocked ? "blocked" : "hit";
          log.info("[MONSTER_MELEE] phase=roll entity={} monster={} mode={} target={} result={} "
                  + "monsterLevel={} attackRating={} targetDefense={} targetLevel={} "
                  + "chance={}% roll={} damageRange={}..{} damage={} targetHp={} resurrected={} "
                  + "resurrectedBy={} playerRevive={}",
              entityId, monsterName(attackingMonster), monsterModeName(entityId), targetId,
              result, statInt(attackerAttrs, Stat.level), combat.attackRating > 0
                  ? combat.attackRating : attackRating, combat.targetDefense,
              statInt(attrs, Stat.level), combat.hitChance, combat.hitRoll,
              minDamage, Math.max(minDamage, maxDamage), combat.totalDamageHp(),
              hitpoints.asFixed(), attackingMonster.resurrected,
              attackingMonster.resurrectedBy, attackingMonster.playerRevive);
        }
        if (!combat.hit) {
          log.info("[COMBAT_HIT] entity={} target={} result=miss chance={}% attackerLevel={} targetLevel={} ar={} defense={}",
              entityId, targetId, combat.hitChance,
              statInt(attackerAttrs, Stat.level), statInt(attrs, Stat.level),
              statInt(attackerAttrs, Stat.tohit), statInt(attrs, Stat.armorclass));
          break;
        }
        if (combat.blocked) {
          log.debug("{} melee attack blocked by {}", entityId, targetId);
          queueHitReaction(targetId, combat);
          break;
        }

        if (barbarianWeaponSkill && activeSkill.Id == SkillId.CONCENTRATE) {
          dispatchSkillHitOverlay(targetId, activeSkill.Id);
        }

        if (frenzyAttack) {
          mFrenzyRuntime.create(entityId).set(activeCasting.skillId, true);
        }

        // D2MOO SUNITDMG_DrainItemDurability is shared by ordinary Attack and
        // native melee skills.  Resolve it exactly once after a successful,
        // unblocked combat record: players may wear down the active weapon,
        // and only player defenders may wear down armor.  Hireling equipment
        // deliberately stays outside this player-only durability path.
        Item durabilityWeapon = doubleSwingWeapon != null ? doubleSwingWeapon
            : frenzyWeapon != null ? frenzyWeapon
            : berserkWeapon != null ? berserkWeapon
            : dragonClawWeapon != null ? dragonClawWeapon
            : activeAttackWeapon(entityId);
        if (dragonTalon || dragonFlight || dragonTail) {
          // Native WeapSel=4 resolves no equipped weapon for kick skills.
          durabilityWeapon = null;
        }
        drainSharedMeleeDurability(entityId, durabilityWeapon, targetId);
        com.riiablo.engine.server.combat.NativeBlindTargetApplier.apply(
            world, files(), entityId, targetId, combatDifficulty(), gameSeed());

        AssassinSkills.ProgressiveRelease progressiveRelease = null;
        if (AssassinSkills.isFinishingMove(srvdofunc) && mUnitStates.has(entityId)
            && (!dragonTalon || !activeCasting.dragonTalonProgressiveReleased)
            && (!dragonClaw || !activeCasting.dragonClawProgressiveReleased)) {
          UnitStates unitStates = mUnitStates.get(entityId);
          if (unitStates.stateList != null) {
            progressiveRelease = AssassinSkills.resolveProgressiveRelease(
                unitStates.stateList, id -> files().skills.get(id),
                id -> skillLevel(entityId, id));
            if (progressiveRelease.hasEffects()) {
              applyAssassinProgressiveDamage(entityId, targetId, progressiveRelease,
                  combat, attrs, stateList(targetId));
              int consumed = AssassinSkills.consumeProgressiveCharges(unitStates.stateList);
              log.info("[ASSASSIN_FINISHER] phase=release source={} target={} srvDoFunc={} "
                      + "charges={} consumed={} tigerPct={} lifeLeechPct={} manaLeechPct={} "
                      + "fire={} totalDamage={}",
                  entityId, targetId, srvdofunc, progressiveRelease.totalCharges, consumed,
                  progressiveRelease.tigerDamagePercent,
                  progressiveRelease.lifeLeechPercent,
                  progressiveRelease.manaLeechPercent,
                  combat.elementalDamage[CombatSystem.DAMAGE_FIRE], combat.totalDamageHp());
            }
          }
        }
        if (dragonTalon) activeCasting.dragonTalonProgressiveReleased = true;
        if (dragonClaw) activeCasting.dragonClawProgressiveReleased = true;
        log.info("[COMBAT_HIT] entity={} target={} result=hit damage={} chance={}% critical={} deadly={} crushing={}",
            entityId, targetId, combat.totalDamageHp(), combat.hitChance,
            combat.critical, combat.deadlyStrike, combat.crushingBlow);
        if (dragonTalon) activeCasting.dragonTalonSuccessfulKicks++;
        // D2MOO SrvDo034/SrvDo035 adds a progressive state only after the
        // shared combat record reports a successful, unblocked hit. The
        // state stores its originating skill and caps the charge stat at 3.
        if (AssassinSkills.isProgressiveStrike(srvdofunc) && mCasting.has(entityId)
            && mUnitStates.has(entityId)) {
          Casting casting = mCasting.get(entityId);
          Skills.Entry chargeSkill = files().skills.get(casting.skillId);
          UnitStates unitStates = mUnitStates.get(entityId);
          if (unitStates.stateList == null) unitStates.init(world, entityId);
          UnitState charge = AssassinSkills.addProgressiveCharge(unitStates.stateList,
              chargeSkill, Math.max(1, skillLevel(entityId, casting.skillId)), entityId);
          if (charge == null) {
            log.warn("[ASSASSIN_CHARGE] phase=reject source={} target={} skill={} reason=unresolved_state",
                entityId, targetId, casting.skillId);
          } else {
            log.info("[ASSASSIN_CHARGE] phase=hit source={} target={} skill={} state={} charges={}",
                entityId, targetId, casting.skillId, StateId.getName(charge.stateId),
                AssassinSkills.progressiveCharges(charge));
          }
        }

        float damage = combat.totalDamageHp();
        if (log.debugEnabled()) {
          log.debug("{} calculated damage: {} on {}", entityId, damage, targetId);
        }
        if (damage <= 0 && combat.absorbedLife <= 0 && !combat.hasResourceDrain()) {
          if (combat.nativeElementalSettlement) applyCombatStates(entityId, targetId, combat);
          log.debug("{} melee hit on {} caused no damage", entityId, targetId);
          if (loggedMonsterMelee) {
            log.info("[MONSTER_MELEE] phase=damage entity={} monster={} mode={} target={} "
                    + "result=no_damage rolledDamage={} absorbedLife={} targetHp={} "
                    + "resurrected={} resurrectedBy={} playerRevive={}",
                entityId, monsterName(attackingMonster), monsterModeName(entityId), targetId,
                damage, combat.absorbedLife, hitpoints.asFixed(), attackingMonster.resurrected,
                attackingMonster.resurrectedBy, attackingMonster.playerRevive);
          }
          if (progressiveRelease != null && progressiveRelease.hasEffects()) {
            applyAssassinProgressiveStageEffects(
                entityId, targetId, progressiveRelease, attackerAttrs);
          }
          // SrvDo050 still emits the Dragon Tail explosion presentation when
          // the primary target nullifies all physical damage; its fire amount
          // is simply zero in that case.
          if (dragonTail && isAlive(entityId)) {
            applyDragonTailExplosion(
                entityId, targetId, activeSkill, activeSkillLevel,
                attackerAttrs, (int) combat.physicalDamageHp());
          }
          break;
        }
        float hpBefore = hitpoints.asFixed();
        DamageEvent event = DamageEvent.obtainMelee(
            entityId, targetId, damage, combat.physicalDamageHp(), combat);
        if (progressiveRelease != null) {
          event.extraLifeLeechPercent = Math.max(0, progressiveRelease.lifeLeechPercent);
          event.extraManaLeechPercent = Math.max(0, progressiveRelease.manaLeechPercent);
        }
        DamageSettlement.prepare(world, event);
        float appliedDamage = Math.max(0f, event.damage);
        DamageSettlement.commit(world, event);
        float hpAfter = hitpoints.asFixed();
        if (hpAfter < 0f) {
          hitpoints.set(0f);
          hpAfter = 0f;
        }
        log.debug("{} hp after {} attack: damage={}, hp: {} -> {}", targetId,
            entityId, appliedDamage, hpBefore, hpAfter);
        if (loggedMonsterMelee) {
          log.info("[MONSTER_MELEE] phase=damage entity={} monster={} mode={} target={} "
                  + "result=applied requestedDamage={} appliedDamage={} targetHp={} -> {} "
                  + "resurrected={} resurrectedBy={} playerRevive={}",
              entityId, monsterName(attackingMonster), monsterModeName(entityId), targetId,
              damage, appliedDamage, hpBefore, hpAfter, attackingMonster.resurrected,
              attackingMonster.resurrectedBy, attackingMonster.playerRevive);
        }
        if (hpAfter > 0f) {
          boolean bash = barbarianWeaponSkill && activeSkill.Id == SkillId.BASH;
          if (barbarianWeaponSkill && activeSkill.Id == SkillId.STUN) {
            applyBarbarianStun(entityId, targetId, activeSkill, activeSkillLevel);
          }
          if (!bash || !startBashKnockback(entityId, targetId)) {
            HitReactionResolver.queueMonsterMeleeDamage(
                world, files(), entityId, targetId, combat, gameSeed());
          }
          if (bash) events.dispatch(com.riiablo.engine.server.event.UnitOverlayEvent.obtain(
              targetId, "bash"));
        }

        if (progressiveRelease != null && progressiveRelease.hasEffects()) {
          applyAssassinProgressiveStageEffects(
              entityId, targetId, progressiveRelease, attackerAttrs);
        }

        if (dragonTail && isAlive(entityId)) {
          applyDragonTailExplosion(
              entityId, targetId, activeSkill, activeSkillLevel,
              attackerAttrs, (int) combat.physicalDamageHp());
        }

        applyCombatStates(entityId, targetId, combat);
        if (progressiveRelease != null
            && progressiveRelease.coldFreezeDuration > 0
            && combat.elementalDamage[CombatSystem.DAMAGE_COLD] > 0
            && mUnitStates.has(targetId)) {
          StatusEffectApplier.forWorld(world).applyFreeze(
              targetId, progressiveRelease.coldFreezeDuration, entityId);
          log.info("[ASSASSIN_BLADES] phase=primary_freeze source={} target={} duration={}",
              entityId, targetId, progressiveRelease.coldFreezeDuration);
        }

        if (hitpoints.asFixed() <= 0f) {
          log.debug("{} is dead!", targetId);
          DamageSettlement.finishDeath(world, event);
        } else if (dragonTalonLastKick
            && shouldDragonTalonKnockback(entityId, activeSkill, activeSkillLevel, targetId)) {
          applyDragonTalonKnockback(entityId, targetId);
        }
                  break;
      }
      case 83: { // native Fire Hit: S1 physical + mode-matched MonStats elemental profile
        resolveFireHit(entityId, targetId);
        break;
      }
      case 77: { // native Leap: mirrored landing point and collision-free airborne travel
        Casting leapCast = mCasting.get(entityId);
        // SrvDo077 is called by several MonSeq action points. Its native
        // flags transition from takeoff to flight to landing; later callbacks
        // must not mirror the destination again from the new position.
        if (leapCast != null && !leapCast.monsterLeapStarted) {
          startLeap(entityId, targetId, targetVec);
          leapCast.monsterLeapStarted = mLeap.has(entityId);
        }
        break;
      }
      case 78: { // Leap Attack: takeoff, airborne hold, then one landing attack.
        if (!mMonster.has(entityId) || !mCasting.has(entityId)) break;
        Casting leapCast = mCasting.get(entityId);
        if (!leapCast.monsterLeapStarted) {
          leapCast.monsterLeapStarted = true;
          startLeap(entityId, targetId, targetVec, false);
        } else if (!mLeap.has(entityId) && !leapCast.monsterLeapHit) {
          leapCast.monsterLeapHit = true;
          if (targetId >= 0 && isInMeleeRangeAtTick(entityId, targetId, 0, 0L))
            resolveCharge(entityId, targetId);
        }
        break;
      }
      case 84: { // native MaggotEgg: hatch children once, then consume the egg
        resolveMaggotEgg(entityId);
        break;
      }
      case 86: { // native MaggotDown: heal current life by calc1 percent
        resolveMaggotDown(entityId);
        break;
      }
      case 87: { // native MaggotLay: spawn the configured egg at a directional offset
        resolveMaggotLay(entityId, targetId);
        break;
      }
      case 90: { // native SwarmMove: advance animation to the configured frame
        resolveSwarmMove(entityId);
        break;
      }
      case 91: { // native Nest: spawn the configured monster at the reserved point
        resolveNest(entityId);
        break;
      }
      case 67: { // native Charge: authoritative melee hit with skill damage bonus
        if (mPlayer.has(entityId)) resolvePlayerCharge(entityId, targetId);
        else resolveCharge(entityId, targetId);
        break;
      }
      case 64: { // native Sacrifice: weapon hit followed by caster self-damage
        resolveSacrifice(entityId, targetId);
        break;
      }
      case 24: // Vampire Firewall projectile; emitted through SkillDoEvent
      case 28: // Vampire Meteor projectile; emitted through SkillDoEvent
        log.info("[MONSTER_VAMPIRE] phase=keyframe entity={} target={} srvdofunc={} delegated=ServerSkillSystem",
            entityId, targetId, srvdofunc);
        break;
      case 101: // FingerMageSpider: ServerSkillSystem emits srvMissileA from SkillDoEvent.
        break;
      case 108: { // RegurgitatorEat removes the corpse and heals from its max life.
        if (targetId < 0 || !mMonster.has(targetId) || mMercenary.has(targetId)
            || !mCofReference.has(targetId)
            || mCofReference.get(targetId).mode != Engine.Monster.MODE_DD
            || !mCorpse.has(targetId) || !mCorpse.get(targetId).usable
            || !mAttributesWrapper.has(targetId) || !mAttributesWrapper.has(entityId)) break;
        Casting cast = mCasting.get(entityId);
        Skills.Entry skill = cast == null ? null : files().skills.get(cast.skillId);
        if (skill == null) break;
        int corpseLife = mAttributesWrapper.get(targetId).attrs.getValue(Stat.maxhp, 0);
        mCorpse.get(targetId).usable = false;
        world.delete(targetId);
        if (corpseLife > 0) {
          com.riiablo.attributes.Attributes attrs = mAttributesWrapper.get(entityId).attrs;
          StatRef hp = attrs.get(Stat.hitpoints, StatRef.obtain());
          int percent = SkillFormula.evaluate(skill.calc1, skill, skillLevel(entityId, skill.Id));
          long restored = hp.asInt() + (long) corpseLife * percent / 100;
          hp.set((int) Math.max(1L, Math.min(attrs.getValue(Stat.maxhp, 0), restored)));
        }
        break;
      }
      case 135: { // Native MinionSpawner creates a no-reward, owned monster.
        Casting cast = mCasting.get(entityId);
        if (cast == null || cast.nativeSummonClass < 0 || factory == null || map == null) break;
        Vector2 position = cast.nativeSummonPosition.cpy();
        Map.Zone zone = map.getZone(position);
        if (zone == null) break;
        MonStats.Entry summonRow = files().monstats.get(cast.nativeSummonClass);
        com.riiablo.codec.excel.MonStats2.Entry dimensions = summonRow == null ? null
            : files().monstats2.get(summonRow.MonStatsEx);
        int footprint = dimensions == null ? 1 : Math.max(1, dimensions.SizeX);
        if (!zone.findFreeCoordinates(position, footprint, 0, false, position)
            && !zone.findFreeCoordinates(position, footprint, 4, false, position)) break;
        int spawned = factory.createMonster(cast.nativeSummonClass, position.x, position.y);
        if (spawned == Engine.INVALID_ENTITY) break;
        factory.applyNativeUnitFlags(spawned, NativeUnitFlags.NEST_SUMMON);
        mMonster.get(spawned).nativeOwnerId = entityId;
        com.riiablo.engine.server.component.NativePathIdentity ownerIdentity = world.getMapper(
            com.riiablo.engine.server.component.NativePathIdentity.class).get(entityId);
        mMonster.get(spawned).nativeOwnerIdentity = ownerIdentity == null ? null : ownerIdentity.token();
        if (cast.nativeSummonMode != Engine.Monster.MODE_NU)
          mSequence.create(spawned).sequence((byte) cast.nativeSummonMode, Engine.Monster.MODE_NU);
        cast.nativeSummonClass = -1;
        break;
      }
      case 96: { // native ZakarumHeal/Bestow: percentage heal on an allied target
        resolveBestow(entityId, targetId);
        break;
      }
      case 100: // DiabCold's direct elemental packet is resolved on SkillDoEvent.
        log.debug("[DIAB_COLD] phase=keyframe source={} target={} delegated=ServerSkillSystem",
            entityId, targetId);
        break;
      case 104: // SrvDo104 creates the four native prison monsters on SkillDoEvent.
        log.debug("[DIAB_PRISON] phase=keyframe source={} target={} delegated=ServerSkillSystem",
            entityId, targetId);
        break;
      case 102: // SrvDo102 creates native DiabWall makers on SkillDoEvent.
        log.debug("[DIAB_WALL] phase=keyframe source={} target={} delegated=ServerSkillSystem",
            entityId, targetId);
        break;
      case 30: { // native Necromancer curse dispatcher
        // ServerSkillSystem owns the shared data-driven SrvDo030 area path
        // for both players and monsters. Keeping a second name-based single
        // target implementation here caused divergent state/stat payloads.
        log.debug("[NECROMANCER_CURSE] phase=keyframe source={} delegated=ServerSkillSystem",
            entityId);
        break;
      }
      case 150: { // native monster Smite: A2 physical hit with stun
        if (mPlayer.has(entityId)) resolvePlayerSmite(entityId, targetId);
        else resolveSmite(entityId, targetId);
        break;
      }
      case 3: { // throw (srvdofunc for throw attacks)
        // Consume quantity FIRST - this should happen regardless of whether there's a target
        // Check if this is a throwing attack and consume quantity
        if (mCasting.has(entityId)) {
          Casting casting = mCasting.get(entityId);
          boolean isThrowSkill = (casting.skillId == SkillCodes.throw_ || casting.skillId == SkillCodes.left_hand_throw);
          
          // Check weapon type even if not a throw skill (might be equipped throwable weapon)
          if (mClass.has(entityId) && mClass.get(entityId).type == Class.Type.PLR) {
            Item weapon = getThrowableWeapon(entityId);
            
            if (weapon != null && weapon.base != null) {
              // Consume quantity if a throwable weapon is active
              StatRef quantity = weapon.attrs.base().get(Stat.quantity);
              if (quantity != null && quantity.asInt() > 0) {
                // Decrease quantity by 1
                quantity.sub(1);
              }
            }
          }
        }
        
        // For throw attacks, damage is applied when the missile hits the target
        // (handled by MissileCollisionSystem), not immediately here.
        // We only consume quantity here, and let the missile handle damage on collision.
        break;
      }
      case 27:  // player Teleport
      case 98:  // monster Teleport
        resolveTeleport(entityId, targetVec);
        break;
      case 129:
        resolveImpTeleport(entityId, targetId, targetVec);
        break;
      case 128: // CryHelp distributes expiring minion commands on SkillDoEvent.
      case 126: // ImpInferno's repeated emissions use the channel scheduler.
      case 131: // OverseerWhip rebuilds a minion or applies its buff on SkillDoEvent.
      case 132: // ImpFireMissile selects its chain-relative missile on SkillDoEvent.
      case 133: // Impregnate installs the death-removal callback on SkillDoEvent.
      case 134: // SiegeBeastStomp applies one direct area packet on SkillDoEvent.
        break;
      // These server functions are resolved by ServerSkillSystem from the
      // SkillDoEvent emitted immediately below.  Keep the Actioneer stage
      // explicitly no-op so native projectile skills are not reported as
      // unsupported before their authoritative missile is created.
      case 8:  // MultipleShot/Teeth shock wave
      case 12: // Strafe: one arrow per animation keyframe
      case 44: // Assassin Blade Sentinel trap placement
      case 45: // Assassin Sentry trap placement/attack callback
      case 48: // Blade Fury missile/resource cost is resolved by ServerSkillSystem
      case 18: // DefensiveBuff; Venom state is applied by ServerSkillSystem
      case 22: // Nova/radial missile skill
      case 54: // Blade Shield periodic pulse is applied by StateUpdater
      case 76: // Whirlwind periodic hits are applied by WhirlwindSystem
      case 85: // Fallen Shaman chain missile
      case 93: // Gargoyle Trap launch geometry is resolved by ServerSkillSystem.
      case 95: // Fetish Shaman inferno missile
      case 114: // Druid Raven summon is resolved by ServerSkillSystem
      case 115: // Druid vine summon is resolved by ServerSkillSystem
      case 119: // Druid summon is resolved by ServerSkillSystem
      case 130: // Druid Vine Attack missile is resolved by ServerSkillSystem
      case 136: // DeathMaul target-position missile is resolved by ServerSkillSystem
      case 56:  // Golem creation is resolved by ServerSkillSystem.
      case 57:  // Iron Golem creation is resolved by ServerSkillSystem.
      case 58:  // Revive is resolved by ServerSkillSystem.
      case 59:  // Necromancer curse state is resolved by ServerSkillSystem.
      case 60:  // Bone Wall creation is resolved by ServerSkillSystem.
      case 61:  // Necromancer curse state is resolved by ServerSkillSystem.
      case 62:  // Bone Prison creation is resolved by ServerSkillSystem.
      case 63:  // Poison Explosion is resolved by ServerSkillSystem.
        break;
      case 97: { // native monster Resurrect
        boolean restored = targetId != Engine.INVALID_ENTITY
            && factory != null
            && factory.resurrectMonster(targetId, entityId);
        log.info("[MONSTER_RAISE] phase=keyframe source={} target={} restored={}",
            entityId, targetId, restored);
        break;
      }
      case 116: { // SKILLS_SrvDo116_Wearwolf_Wearbear
        Casting casting = mCasting.get(entityId);
        Skills.Entry shapeSkill = casting != null
            ? files().skills.get(casting.skillId) : null;
        if (shapeSkill == null || !mUnitStates.has(entityId)) {
          log.info("[DRUID_SHAPE] phase=reject entity={} skill={} reason=missing_skill_or_state",
              entityId, casting != null ? casting.skillId : -1);
          break;
        }
        UnitStates unitStates = mUnitStates.get(entityId);
        if (unitStates.stateList == null) unitStates.init(world, entityId);
        int level = Math.max(1, skillLevel(entityId, shapeSkill.Id));
        DruidSkills.ShapeShiftResult result = DruidSkills.applyShapeShiftState(
            unitStates.stateList, shapeSkill, level, entityId,
            name -> baseSkillLevel(entityId, name),
            name -> files().skills.get(name));
        UnitState state = result.appliedState;
        log.info("[DRUID_SHAPE] phase={} entity={} skill={} level={} state={} removed={} "
                + "duration={} damage={} defense={} attackRating={} animationRate={} "
                + "maxLife={} maxStamina={}",
            result.transformed() ? "apply" : result.removedStateId != StateId.NONE
                ? "remove" : "reject",
            entityId, shapeSkill.skill, level,
            state != null ? StateId.getName(state.stateId) : "none",
            StateId.getName(result.removedStateId), state != null ? state.duration : 0,
            state != null ? state.damageModifier : 0,
            state != null ? state.defenseModifier : 0,
            state != null ? state.attackModifier : 0,
            state != null ? state.animationRateModifier : 0,
            state != null ? state.maxLifeModifier : 0,
            state != null ? state.maxStaminaModifier : 0);
        break;
      }
      case 74: // Double Throw projectiles are dispatched by ServerSkillSystem.
        break;
      default:
        log.warn("Unsupported srvdofunc({}) for {}", srvdofunc, entityId);
        // TODO: default case will log an error when all valid cases are enumerated
        //log.error("Invalid srvdofunc({}) for {}", srvdofunc, entityId);
    }
  }

  private boolean isDemonTarget(int entityId) {
    return mMonster.has(entityId) && mMonster.get(entityId).monstats != null
        && mMonster.get(entityId).monstats.demon;
  }

  private boolean isMonsterMeleeMode(int entityId) {
    return mMonster.has(entityId) && mCofReference.has(entityId)
        && Monster.isMeleeMode(mCofReference.get(entityId).mode);
  }

  /** Native ITD excludes players, hirelings, bosses, and unique monsters. */
  private boolean isIgnoreTargetDefenseAllowed(int entityId) {
    if (mPlayer.has(entityId) || mMercenary.has(entityId)) return false;
    Monster monster = mMonster.get(entityId);
    if (monster == null) return true;
    if (MonsterRank.isUnique(monster.rank) || monster.rank == MonsterRank.BOSS) return false;
    return monster.monstats == null || !monster.monstats.boss && !monster.monstats.primeevil;
  }

  private String monsterModeName(int entityId) {
    return mCofReference.has(entityId)
        ? Monster.modeName(mCofReference.get(entityId).mode) : "UNKNOWN";
  }

  private static String monsterName(Monster monster) {
    return monster != null && monster.monstats != null ? monster.monstats.Id : "unknown";
  }

  private void logMonsterMeleeReject(
      int entityId, Monster monster, int targetId, String reason) {
    if (monster == null) return;
    log.info("[MONSTER_MELEE] phase=reject entity={} monster={} mode={} target={} reason={} "
            + "resurrected={} resurrectedBy={} playerRevive={}",
        entityId, monsterName(monster), monsterModeName(entityId), targetId, reason,
        monster.resurrected, monster.resurrectedBy, monster.playerRevive);
  }

  private boolean isUndeadTarget(int entityId) {
    return mMonster.has(entityId) && mMonster.get(entityId).monstats != null
        && (mMonster.get(entityId).monstats.lUndead
            || mMonster.get(entityId).monstats.hUndead);
  }

  /** Native SrvSt06: roll Power/Charged Strike once and retain its combat record. */
  private void prepareAmazonElementalStrike(int entityId, int targetId) {
    Casting casting = mCasting.get(entityId);
    Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
    if (casting == null || !AmazonSkills.usesNativeMeleeDurability(skill)
        || targetId == Engine.INVALID_ENTITY || !mAttributesWrapper.has(entityId)
        || !mAttributesWrapper.has(targetId) || !isAlive(entityId) || !isAlive(targetId)
        || !isInMeleeRangeAtTick(entityId, targetId, 0, casting.positionSnapshotTick)) {
      log.info("[AMAZON_ELEMENTAL_MELEE] phase=start_reject source={} target={} reason=target_or_range",
          entityId, targetId);
      if (casting != null) mCasting.remove(entityId);
      if (mSequence.has(entityId)) mSequence.remove(entityId);
      return;
    }
    Attributes attacker = mAttributesWrapper.get(entityId).attrs;
    Attributes defender = mAttributesWrapper.get(targetId).attrs;
    Item weapon = activeAttackWeapon(entityId);
    int level = Math.max(1, skillLevel(entityId, skill.Id));
    int[] physical = AmazonSkills.calculateWeaponDamage(
        skill, level, attacker, weapon, stateList(entityId));
    int[] elementalMin = new int[CombatSystem.DAMAGE_TYPE_COUNT];
    int[] elementalMax = new int[CombatSystem.DAMAGE_TYPE_COUNT];
    elementalMin[CombatSystem.DAMAGE_LIGHTNING] = MissileDamageResolver.skillElementalDamage(
        skill, level, true, name -> baseSkillLevel(entityId, name));
    elementalMax[CombatSystem.DAMAGE_LIGHTNING] = MissileDamageResolver.skillElementalDamage(
        skill, level, false, name -> baseSkillLevel(entityId, name));
    int conversion = skill.EType != null && !skill.EType.isEmpty()
        ? Math.max(0, Math.min(100, SkillFormula.evaluate(skill.calc4, skill, level))) : 0;
    CombatSystem.CombatResult combat = combatSystemResolver
        .calculatePrecomputedMeleeElementalAttackWithContext(
            attacker, defender, isPlayerEntity(entityId), isPlayerEntity(targetId),
            physical[0], physical[1], amazonAttackRating(
                entityId, skill, level, attacker, isPlayerEntity(entityId)),
            elementalMin, elementalMax, 0, 0, conversion,
            lightningDamageType(skill.EType), stateList(entityId), stateList(targetId),
            isEntityMoving(targetId), nativeDifficultyContext());
    casting.amazonElementalCombat = combat;
    casting.amazonElementalTargetId = targetId;
    casting.amazonElementalWeapon = weapon;
    casting.amazonElementalPrepared = true;
    log.info("[AMAZON_ELEMENTAL_MELEE] phase=start source={} skill={} target={} level={} "
            + "physical={}..{} lightning={}..{} conversion={} chance={} hit={} blocked={}",
        entityId, skill.skill, targetId, level, physical[0], physical[1],
        elementalMin[CombatSystem.DAMAGE_LIGHTNING],
        elementalMax[CombatSystem.DAMAGE_LIGHTNING], conversion,
        combat.hitChance, combat.hit, combat.blocked);
  }

  /** Native SrvSt07: roll Impale once and retain the combat record for SrvDo002. */
  private void prepareImpale(int entityId, int targetId) {
    Casting casting = mCasting.get(entityId);
    Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
    if (casting == null || skill == null || skill.Id != SkillId.IMPALE
        || targetId == Engine.INVALID_ENTITY || !mAttributesWrapper.has(entityId)
        || !mAttributesWrapper.has(targetId) || !isAlive(entityId) || !isAlive(targetId)
        || !isInMeleeRangeAtTick(entityId, targetId, 0, casting.positionSnapshotTick)) {
      log.info("[AMAZON_IMPALE] phase=start_reject source={} target={} reason=target_or_range",
          entityId, targetId);
      mCasting.remove(entityId);
      if (mSequence.has(entityId)) mSequence.remove(entityId);
      return;
    }
    Attributes attacker = mAttributesWrapper.get(entityId).attrs;
    Attributes defender = mAttributesWrapper.get(targetId).attrs;
    Item weapon = activeAttackWeapon(entityId);
    int level = Math.max(1, skillLevel(entityId, skill.Id));
    int[] damage = AmazonSkills.calculateWeaponDamage(
        skill, level, attacker, weapon, stateList(entityId));
    int attackRating = amazonAttackRating(
        entityId, skill, level, attacker, isPlayerEntity(entityId));
    int conversion = skill.EType != null && !skill.EType.isEmpty()
        ? Math.max(0, Math.min(100, SkillFormula.evaluate(
            skill.calc4, skill, level))) : 0;
    CombatSystem.CombatResult combat = combatSystemResolver.calculatePrecomputedMeleeAttackWithContext(
        attacker, defender, isPlayerEntity(entityId), isPlayerEntity(targetId),
        damage[0], damage[1], attackRating, conversion,
        lightningDamageType(skill.EType), stateList(entityId), stateList(targetId),
        isEntityMoving(targetId), weaponMastery(entityId, weapon, false), nativeDifficultyContext());
    casting.impaleCombat = combat;
    casting.impaleTargetId = targetId;
    casting.impaleWeapon = weapon;
    casting.impalePrepared = true;
    log.info("[AMAZON_IMPALE] phase=start source={} target={} level={} damageRange={}..{} "
            + "attackRating={} chance={} hit={} blocked={}", entityId, targetId, level,
        damage[0], damage[1], attackRating, combat.hitChance, combat.hit, combat.blocked);
  }

  /** Native SrvDo002 consumer for Impale's retained combat record. */
  private void resolveImpale(int entityId, int targetId) {
    Casting casting = mCasting.get(entityId);
    if (casting == null || !casting.impalePrepared || casting.impaleCombat == null
        || casting.impaleTargetId != targetId) {
      log.info("[AMAZON_IMPALE] phase=keyframe_reject source={} target={} reason=not_prepared",
          entityId, targetId);
      return;
    }
    CombatSystem.CombatResult combat = casting.impaleCombat;
    Skills.Entry skill = files().skills.get(casting.skillId);
    Item weapon = casting.impaleWeapon;
    casting.impaleCombat = null;
    casting.impaleTargetId = Engine.INVALID_ENTITY;
    casting.impaleWeapon = null;
    casting.impalePrepared = false;
    if (!mAttributesWrapper.has(targetId) || !isAlive(targetId)
        || !isInMeleeRange(entityId, targetId, isPlayerEntity(entityId) ? 3 : 0)) return;
    events.dispatch(MeleeAttackEvent.obtain(entityId, targetId, combat.hit, combat.blocked));
    if (!combat.hit || combat.blocked) {
      if (combat.blocked) queueHitReaction(targetId, combat);
      log.info("[AMAZON_IMPALE] phase=keyframe source={} target={} result={}", entityId,
          targetId, combat.blocked ? "blocked" : "miss");
      return;
    }
    drainImpaleDurability(weapon, skill, Math.max(1, skillLevel(entityId, skill.Id)));
    Attributes defender = mAttributesWrapper.get(targetId).attrs;
    StatRef hp = defender.get(Stat.hitpoints, StatRef.obtain());
    if (hp == null || hp.asFixed() <= 0f) return;
    float before = hp.asFixed();
    DamageEvent damageEvent = DamageEvent.obtainMelee(
        entityId, targetId, Math.max(0, combat.totalDamageHp()), combat.physicalDamageHp(), combat);
    DamageSettlement.prepare(world, damageEvent);
    float applied = Math.max(0f, damageEvent.damage);
    DamageSettlement.commit(world, damageEvent);
    if (hp.asFixed() < 0f) hp.set(0f);
    applyCombatStates(entityId, targetId, combat);
    if (hp.asFixed() > 0f) queueHitReaction(targetId, false);
    if (hp.asFixed() <= 0f) DamageSettlement.finishDeath(world, damageEvent);
    log.info("[AMAZON_IMPALE] phase=keyframe source={} target={} result=hit damage={} hp={} -> {}",
        entityId, targetId, applied, before, hp.asFixed());
  }

  /** Impale's native calc2/calc3 weapon quantity/durability roll. */
  private void drainImpaleDurability(Item weapon, Skills.Entry skill, int level) {
    if (weapon != null && weapon.base != null && weapon.attrs != null) {
      int chance = Math.max(0, Math.min(100,
          SkillFormula.evaluate(skill.calc2, skill, level)));
      int amount = Math.max(1, SkillFormula.evaluate(skill.calc3, skill, level));
      if (roll(100) < chance) {
        if (weapon.base.stackable) {
          StatRef quantity = weapon.attrs.base().get(Stat.quantity);
          if (quantity != null && quantity.asInt() > 0) {
            int next = quantity.asInt() - 1;
            weapon.attrs.base().put(Stat.quantity, next);
            weapon.attrs.aggregate().put(Stat.quantity, next);
          }
        } else {
          itemDurabilityManagerResolver.drainDurability(weapon, amount);
        }
      }
    }
  }

  /** Native SrvSt09: choose the first target and cap attacks by nearby targets/calc1. */
  private void prepareFend(int entityId, int targetId) {
    Casting casting = mCasting.get(entityId);
    Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
    int resolved = targetId != Engine.INVALID_ENTITY && isAlive(targetId)
        && isValidFrenzyTarget(entityId, targetId) ? targetId
        : findNextFendTarget(entityId, Engine.INVALID_ENTITY);
    int level = casting != null ? Math.max(1, skillLevel(entityId, casting.skillId)) : 1;
    int attacks = AmazonSkills.getFendHitCount(skill, level);
    int nearby = countFendTargets(entityId);
    if (casting == null || skill == null || skill.Id != SkillId.FEND
        || resolved == Engine.INVALID_ENTITY || attacks <= 0 || nearby <= 0) {
      log.info("[AMAZON_FEND] phase=start_reject source={} target={} reason=no_target",
          entityId, targetId);
      mCasting.remove(entityId);
      if (mSequence.has(entityId)) mSequence.remove(entityId);
      return;
    }
    casting.fendInitialized = true;
    casting.fendStrikeProcessed = false;
    casting.fendStrikeIndex = 0;
    casting.fendRemainingStrikes = Math.min(attacks, nearby);
    casting.fendCurrentTargetId = resolved;
    casting.targetId = resolved;
    if (mPosition.has(resolved)) casting.targetVec.set(mPosition.get(resolved).position);
    log.info("[AMAZON_FEND] phase=start source={} target={} level={} attacks={} nearby={}",
        entityId, resolved, level, casting.fendRemainingStrikes, nearby);
  }

  private int countFendTargets(int sourceId) {
    if (!mPosition.has(sourceId)) return 0;
    Vector2 source = mPosition.get(sourceId).position;
    float range = getMeleeRange(sourceId) + 4f;
    float range2 = range * range;
    int count = 0;
    IntBag entities = world.getAspectSubscriptionManager()
        .get(Aspect.all(Position.class, AttributesWrapper.class)).getEntities();
    int[] ids = entities.getData();
    for (int i = 0; i < entities.size(); i++) {
      int candidate = ids[i];
      if (candidate != sourceId && isAlive(candidate)
          && source.dst2(mPosition.get(candidate).position) <= range2
          && isValidFrenzyTarget(sourceId, candidate)) count++;
    }
    return count;
  }

  private int findNextFendTarget(int sourceId, int previousTargetId) {
    int next = findNextFrenzyTarget(sourceId, previousTargetId);
    return next == previousTargetId ? Engine.INVALID_ENTITY : next;
  }

  /** Native SrvDo013 Fend: resolve one hit, then advance to the next target. */
  private void resolveFend(int entityId) {
    Casting casting = mCasting.get(entityId);
    Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
    if (casting == null || !casting.fendInitialized || skill == null
        || skill.Id != SkillId.FEND || casting.fendRemainingStrikes <= 0
        || !mAttributesWrapper.has(entityId) || !isAlive(entityId)) return;
    int target = casting.fendCurrentTargetId;
    if (target == Engine.INVALID_ENTITY || !isAlive(target)
        || !isValidFrenzyTarget(entityId, target)
        || !isInMeleeRange(entityId, target, 0)) {
      target = findNextFendTarget(entityId, target);
    }
    if (target == Engine.INVALID_ENTITY || !mAttributesWrapper.has(target)) {
      casting.fendRemainingStrikes = 0;
      casting.fendStrikeProcessed = true;
      return;
    }
    if (mAngle.has(entityId) && mPosition.has(target)) {
      mAngle.get(entityId).target.set(mPosition.get(target).position)
          .sub(mPosition.get(entityId).position).nor();
    }
    int level = Math.max(1, skillLevel(entityId, skill.Id));
    Attributes attacker = mAttributesWrapper.get(entityId).attrs;
    Attributes defender = mAttributesWrapper.get(target).attrs;
    Item weapon = activeAttackWeapon(entityId);
    CombatSystem.CombatResult combat = rollWeaponSkill(entityId, target, skill, level, false);
    int strike = ++casting.fendStrikeIndex;
    casting.fendRemainingStrikes--;
    casting.fendStrikeProcessed = true;
    casting.fendCurrentTargetId = target;
    casting.targetId = target;
    events.dispatch(MeleeAttackEvent.obtain(entityId, target, combat.hit, combat.blocked));
    if (weapon != null) drainPlayerMeleeDurability(entityId, weapon, target);
    StatRef hp = defender.get(Stat.hitpoints, StatRef.obtain());
    float before = hp != null ? hp.asFixed() : 0f;
    float applied = 0f;
    if (combat.blocked) queueHitReaction(target, combat);
    else if (combat.hit && hp != null && before > 0f) {
      DamageEvent damageEvent = DamageEvent.obtainMelee(
          entityId, target, Math.max(0, combat.totalDamageHp()), combat.physicalDamageHp(), combat);
      DamageSettlement.prepare(world, damageEvent);
      applied = Math.max(0f, damageEvent.damage);
      DamageSettlement.commit(world, damageEvent);
      if (hp.asFixed() < 0f) hp.set(0f);
      applyCombatStates(entityId, target, combat);
      if (hp.asFixed() > 0f) queueHitReaction(target, false);
      if (hp.asFixed() <= 0f) DamageSettlement.finishDeath(world, damageEvent);
    }
    int next = Engine.INVALID_ENTITY;
    if (casting.fendRemainingStrikes > 0) next = findNextFendTarget(entityId, target);
    if (next == Engine.INVALID_ENTITY) casting.fendRemainingStrikes = 0;
    casting.fendCurrentTargetId = next;
    casting.targetId = next;
    if (next != Engine.INVALID_ENTITY && mPosition.has(next)) {
      casting.targetVec.set(mPosition.get(next).position);
    }
    log.info("[AMAZON_FEND] phase=strike source={} index={} target={} result={} damage={} "
            + "hp={} -> {} physicalFixed={} scale={} attackRating={} chance={} remaining={} nextTarget={}",
        entityId, strike, target, combat.blocked ? "blocked" : combat.hit ? "hit" : "miss",
        applied, before, hp != null ? hp.asFixed() : before, combat.physicalDamage, combat.physicalScale,
        combat.attackRating, combat.hitChance, casting.fendRemainingStrikes, next);
  }

  /** Native SrvSt16: roll one dagger combat record before the attack keyframe. */
  private void preparePoisonDagger(int entityId, int targetId) {
    Casting casting = mCasting.get(entityId);
    Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
    Item weapon = activeAttackWeapon(entityId);
    if (casting == null || !NecromancerSkills.isPoisonDagger(skill)
        || !NecromancerSkills.isPoisonDaggerWeapon(weapon)
        || targetId == Engine.INVALID_ENTITY
        || !mAttributesWrapper.has(entityId) || !mAttributesWrapper.has(targetId)
        || !isAlive(entityId) || !isAlive(targetId)
        || !isInMeleeRange(entityId, targetId, isPlayerEntity(entityId) ? 3 : 0)) {
      log.info("[NECRO_POISON_DAGGER] phase=start_reject source={} target={} "
              + "weapon={} reason=invalid_context",
          entityId, targetId, weapon != null ? weapon.code : "none");
      return;
    }
    Map.Zone targetZone = map != null ? map.getZone(mPosition.get(targetId).position) : null;
    if (targetZone != null && targetZone.isTown()) {
      log.info("[NECRO_POISON_DAGGER] phase=start_reject source={} target={} reason=town",
          entityId, targetId);
      return;
    }
    boolean sourceAligned = mPlayer.has(entityId) || mMercenary.has(entityId)
        || mSummonedPet.has(entityId);
    boolean targetAligned = mPlayer.has(targetId) || mMercenary.has(targetId)
        || mSummonedPet.has(targetId);
    if (!canDamageRelation(entityId, targetId, sourceAligned, targetAligned)) {
      log.info("[NECRO_POISON_DAGGER] phase=start_reject source={} target={} reason=relation",
          entityId, targetId);
      return;
    }

    int level = Math.max(1, skillLevel(entityId, skill.Id));
    Attributes attacker = mAttributesWrapper.get(entityId).attrs;
    Attributes defender = mAttributesWrapper.get(targetId).attrs;
    StateList attackerStates = stateList(entityId);
    int[] physical = NecromancerSkills.getPoisonDaggerPhysicalDamage(
        skill, level, attacker, weapon, attackerStates);
    CombatSystem.CombatResult combat = combatSystemResolver
        .calculatePrecomputedMeleeElementalAttackWithContext(
            attacker, defender, isPlayerEntity(entityId), isPlayerEntity(targetId),
            physical[0], physical[1], NecromancerSkills.getPoisonDaggerAttackRating(
                skill, level, attacker, isPlayerEntity(entityId)),
            new int[CombatSystem.DAMAGE_TYPE_COUNT],
            new int[CombatSystem.DAMAGE_TYPE_COUNT], 0,
            NecromancerSkills.getPoisonDaggerDurationFrames(
                skill, level, name -> baseSkillLevel(entityId, name)),
            attackerStates, stateList(targetId), isEntityMoving(targetId), nativeDifficultyContext());
    int[] poisonRange = NecromancerSkills.getPoisonDaggerDamage(
        skill, level, name -> baseSkillLevel(entityId, name));
    int poisonDuration = NecromancerSkills.getPoisonDaggerDurationFrames(
        skill, level, name -> baseSkillLevel(entityId, name));
    if (combat.hit && !combat.blocked) {
      CombatSystem.CombatResult poison = combatSystemResolver.calculateFixedPoisonDamage(
          attacker, defender, isPlayerEntity(targetId), isPlayerEntity(entityId),
          rollRange(poisonRange[0], poisonRange[1]), poisonDuration,
          stateList(targetId), nativeDifficultyContext());
      int itemPoisonDuration = statInt(attacker, Stat.poisonlength);
      float itemPoisonPerFrame = CombatSystem.totalPoisonToPerFrame(
          combat.elementalDamage[CombatSystem.DAMAGE_POISON], itemPoisonDuration);
      combat.elementalDamage[CombatSystem.DAMAGE_POISON] +=
          poison.elementalDamage[CombatSystem.DAMAGE_POISON];
      combat.poisonDamagePerFrame = itemPoisonPerFrame + poison.poisonDamagePerFrame;
      combat.poisonDuration = poison.poisonDuration;
      combat.poisonRawDamageFixed = poison.poisonRawDamageFixed;
      combat.poisonPiercePercent = poison.poisonPiercePercent;
      combat.poisonBaseDuration = poison.poisonBaseDuration;
    }
    casting.poisonDaggerCombat = combat;
    casting.poisonDaggerTargetId = targetId;
    casting.poisonDaggerWeapon = weapon;
    // Native AllocCombat retains misses and blocks so SrvDo032 consumes the
    // exact result once; only successful hits execute damage and durability.
    casting.poisonDaggerPrepared = true;
    log.info("[NECRO_POISON_DAGGER] phase=start source={} target={} level={} weapon={} "
            + "physical={}..{} poisonFixed={}..{} duration={} chance={} hit={} blocked={}",
        entityId, targetId, level, weapon.code, physical[0], physical[1],
        poisonRange[0], poisonRange[1], poisonDuration, combat.hitChance,
        combat.hit, combat.blocked);
  }

  /** Native SrvDo032/SUNITDMG_DrainItemDurability: consume and execute once. */
  private void resolvePoisonDagger(int entityId, int targetId) {
    Casting casting = mCasting.get(entityId);
    if (casting == null || !casting.poisonDaggerPrepared
        || casting.poisonDaggerTargetId != targetId
        || casting.poisonDaggerCombat == null) {
      log.info("[NECRO_POISON_DAGGER] phase=keyframe_reject source={} target={} "
              + "reason=not_prepared",
          entityId, targetId);
      return;
    }
    CombatSystem.CombatResult combat = casting.poisonDaggerCombat;
    Item weapon = casting.poisonDaggerWeapon;
    casting.poisonDaggerCombat = null;
    casting.poisonDaggerTargetId = Engine.INVALID_ENTITY;
    casting.poisonDaggerWeapon = null;
    casting.poisonDaggerPrepared = false;

    if (!mAttributesWrapper.has(targetId) || !isAlive(targetId)
        || !isInMeleeRange(entityId, targetId, isPlayerEntity(entityId) ? 3 : 0)) {
      log.info("[NECRO_POISON_DAGGER] phase=keyframe_reject source={} target={} "
              + "reason=target_or_range",
          entityId, targetId);
      return;
    }
    events.dispatch(MeleeAttackEvent.obtain(entityId, targetId, combat.hit, combat.blocked));
    if (!combat.hit || combat.blocked) {
      if (combat.blocked) queueHitReaction(targetId, combat);
      log.info("[NECRO_POISON_DAGGER] phase=keyframe source={} target={} result={} chance={}",
          entityId, targetId, combat.blocked ? "blocked" : "miss", combat.hitChance);
      return;
    }

    // SUNITDMG_DrainItemDurability updates both sides only for a successful hit.
    drainPlayerMeleeDurability(entityId, weapon, targetId);
    Attributes defender = mAttributesWrapper.get(targetId).attrs;
    StatRef hitpoints = defender.get(Stat.hitpoints, StatRef.obtain());
    if (hitpoints == null || hitpoints.asFixed() <= 0f) return;
    float before = hitpoints.asFixed();
    DamageEvent event = DamageEvent.obtainMelee(
        entityId, targetId, Math.max(0, combat.totalDamageHp()), combat.physicalDamageHp(), combat);
    DamageSettlement.prepare(world, event);
    float applied = Math.max(0f, event.damage);
    DamageSettlement.commit(world, event);
    if (hitpoints.asFixed() < 0f) hitpoints.set(0f);
    applyCombatStates(entityId, targetId, combat);
    if (hitpoints.asFixed() > 0f) queueHitReaction(targetId, false);
    if (hitpoints.asFixed() <= 0f) DamageSettlement.finishDeath(world, event);
    log.info("[NECRO_POISON_DAGGER] phase=keyframe source={} target={} result=hit "
            + "damage={} physical={} poisonPerFrame={} duration={} hp={} -> {}",
        entityId, targetId, applied, combat.physicalDamageHp(),
        combat.poisonDamagePerFrame, combat.poisonDuration, before, hitpoints.asFixed());
  }

  /** Native SrvSt32 allocates one hit record before Conversion's keyframe. */
  private void prepareConversion(int entityId, int targetId) {
    Casting casting = mCasting.get(entityId);
    Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
    if (casting == null || skill == null || skill.srvdofunc != 79
        || targetId == Engine.INVALID_ENTITY || !mMonster.has(targetId)
        || !mAttributesWrapper.has(entityId) || !mAttributesWrapper.has(targetId)
        || !isAlive(entityId) || !isAlive(targetId)
        || !isInMeleeRangeAtTick(entityId, targetId, 0, casting.positionSnapshotTick)) {
      if (casting != null) {
        casting.conversionPrepared = false;
        casting.conversionHit = false;
      }
      log.info("[PALADIN_CONVERSION] phase=start_reject source={} target={} reason=target_or_range",
          entityId, targetId);
      if (mCasting.has(entityId)) mCasting.remove(entityId);
      if (mSequence.has(entityId)) mSequence.remove(entityId);
      return;
    }
    if (isTownTarget(targetId)) {
      mCasting.remove(entityId);
      if (mSequence.has(entityId)) mSequence.remove(entityId);
      log.info("[PALADIN_CONVERSION] phase=start_reject source={} target={} reason=town",
          entityId, targetId);
      return;
    }
    Attributes attacker = mAttributesWrapper.get(entityId).attrs;
    Attributes defender = mAttributesWrapper.get(targetId).attrs;
    int level = Math.max(1, skillLevel(entityId, skill.Id));
    int toHit = statInt(attacker, Stat.tohit) + skill.ToHit
        + Math.max(0, level - 1) * skill.LevToHit;
    CombatSystem.CombatResult combat = combatSystemResolver.calculatePrecomputedMeleeAttackWithContext(
        attacker, defender, true, false,
        statInt(attacker, Stat.mindamage), statInt(attacker, Stat.maxdamage), toHit,
        stateList(entityId), stateList(targetId), isEntityMoving(targetId), nativeDifficultyContext());
    casting.conversionPrepared = true;
    casting.conversionTargetId = targetId;
    casting.conversionHit = combat.hit && !combat.blocked;
    log.info("[PALADIN_CONVERSION] phase=start source={} target={} level={} chanceToHit={} "
            + "hit={} blocked={}",
        entityId, targetId, level, combat.hitChance, combat.hit, combat.blocked);
  }

  private boolean isTownTarget(int entityId) {
    if (map == null || !mPosition.has(entityId)) return false;
    Map.Zone zone = map.getZone(mPosition.get(entityId).position);
    return zone != null && zone.isTown();
  }

  /**
   * Native {@code SKILLS_SrvDo079_Conversion}.  Conversion is deliberately
   * resolved on the server at the animation keyframe: the roll, temporary
   * allegiance, AI target policy and level/max-life save-list are all part of
   * one atomic state transition.  A failed roll still drains weapon/armor
   * durability in the same way as D2Game's SUNITDMG cleanup.
   */
  private void resolveConversion(int entityId, int targetId) {
    Casting casting = mCasting.get(entityId);
    Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
    int level = casting != null ? Math.max(1, skillLevel(entityId, casting.skillId)) : 1;
    String reject = null;
    if (casting == null || !casting.conversionPrepared
        || casting.conversionTargetId != targetId
        || skill == null || targetId == Engine.INVALID_ENTITY
        || !mMonster.has(targetId) || mMercenary.has(targetId)
        || !mAttributesWrapper.has(entityId) || !mAttributesWrapper.has(targetId)
        || !isAlive(entityId) || !isAlive(targetId)) {
      reject = "missing_dead_or_missed_target";
    }
    Monster targetMonster = reject == null ? mMonster.get(targetId) : null;
    if (casting != null) casting.conversionPrepared = false;
    if (reject == null && (targetMonster.monstats == null || targetMonster.monstats.npc
        || targetMonster.monstats.Align != 0 || targetMonster.monstats.killable == false
        || targetMonster.monstats.inTown || targetMonster.converted
        || !BarbarianSkills.canSwitchWarCryAi(targetMonster, stateList(targetId)))) {
      reject = "target_not_evil_monster";
    }
    if (reject == null && !canDamageRelation(entityId, targetId, true, false)) {
      reject = "relation";
    }
    int chance = reject == null ? conversionChance(skill, level, entityId) : 0;
    int roll = -1;
    boolean success = false;
    if (reject == null) {
      int seed = conversionSeeds.get(entityId,
          NativeRng.forUnit(gameSeed() ^ skill.Id, entityId).state());
      NativeRng rng = new NativeRng(seed);
      roll = rng.nextInt(100);
      conversionSeeds.put(entityId, rng.state());
      success = roll < chance;
      if (!success) reject = "roll_failed";
    }

    // Native SrvDo079 performs this cleanup regardless of the conversion roll.
    drainPlayerMeleeDurability(entityId, activeAttackWeapon(entityId), targetId);
    if (!success) {
      log.info("[PALADIN_CONVERSION] phase=fail source={} target={} skill={} level={} "
              + "chance={} roll={} reason={}",
          entityId, targetId, skill != null ? skill.Id : -1, level, chance, roll, reject);
      return;
    }

    UnitStates targetStates = mUnitStates.has(targetId) ? mUnitStates.get(targetId) : null;
    if (targetStates == null) {
      log.warn("[PALADIN_CONVERSION] phase=fail source={} target={} reason=state_component_missing",
          entityId, targetId);
      return;
    }
    if (targetStates.stateList == null) targetStates.init(world, targetId);
    // Recasting the same state refreshes the native stat-list rather than
    // stacking two ownership overlays.
    targetStates.stateList.removeState(StateId.CONVERSION);
    targetStates.stateList.removeState(StateId.CONVERSION_SAVE);
    UnitState conversion = targetStates.stateList.addState(StateId.CONVERSION,
        conversionDuration(skill, level), level, entityId);
    UnitState save = targetStates.stateList.addPermanentState(StateId.CONVERSION_SAVE);
    if (conversion == null || save == null) {
      targetStates.stateList.removeState(StateId.CONVERSION);
      targetStates.stateList.removeState(StateId.CONVERSION_SAVE);
      log.warn("[PALADIN_CONVERSION] phase=fail source={} target={} reason=state_allocation",
          entityId, targetId);
      return;
    }
    Attributes sourceAttrs = mAttributesWrapper.get(entityId).attrs;
    Attributes targetAttrs = mAttributesWrapper.get(targetId).attrs;
    int sourceLevel = Math.max(1, statInt(sourceAttrs, Stat.level));
    int targetLevel = Math.max(1, statInt(targetAttrs, Stat.level));
    StatRef targetHp = targetAttrs.get(Stat.hitpoints, StatRef.obtain());
    StatRef targetMaxHp = targetAttrs.get(Stat.maxhp, StatRef.obtain());
    save.conversionOriginalLevel = targetLevel;
    save.conversionOriginalMaxHpEncoded = targetMaxHp == null
        ? 0 : Math.max(1, Math.round(targetMaxHp.asFixed() * 256f));
    if (targetLevel > sourceLevel && targetHp != null && targetMaxHp != null) {
      float ratio = Math.min(1f, Math.max(0f, targetHp.asFixed() / Math.max(1f, targetMaxHp.asFixed())));
      float scaledMax = Math.max(1f, targetMaxHp.asFixed() * sourceLevel / (float) targetLevel);
      targetAttrs.get(Stat.level, StatRef.obtain()).set(sourceLevel);
      targetMaxHp.set(scaledMax);
      targetHp.set(Math.max(1f, Math.min(scaledMax, scaledMax * ratio)));
    }
    conversion.runtimeValue = entityId;
    conversion.needsSync = true;
    targetMonster.converted = true;
    targetMonster.conversionOwnerId = entityId;
    NativeConversionLifecycle.bind(conversion, targetMonster, mAttributesWrapper.get(targetId));
    if (mTarget.has(targetId)) mTarget.remove(targetId);
    if (mCasting.has(targetId)) mCasting.remove(targetId);
    if (mSequence.has(targetId)) mSequence.remove(targetId);
    log.info("[PALADIN_CONVERSION] phase=apply source={} target={} skill={} level={} "
            + "chance={} roll={} duration={} targetLevel={} sourceLevel={} status=PASS",
        entityId, targetId, skill.Id, level, chance, roll, conversion.duration,
        targetLevel, sourceLevel);
  }

  private int conversionChance(Skills.Entry skill, int level, int entityId) {
    return PaladinSkills.getConversionChance(
        skill, level, name -> baseSkillLevel(entityId, name));
  }

  private int conversionDuration(Skills.Entry skill, int level) {
    return PaladinSkills.getConversionDuration(skill, level);
  }

  /** Native SrvSt56: resolve hit once and retain the combat record for SrvDo120. */
  private void prepareFeralMaul(int entityId, int targetId) {
    Casting casting = mCasting.get(entityId);
    Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
    if (casting == null || !DruidSkills.isFeralRageOrMaul(skill)
        || !mUnitStates.has(entityId) || targetId == Engine.INVALID_ENTITY
        || !mAttributesWrapper.has(entityId) || !mAttributesWrapper.has(targetId)
        || !isAlive(entityId) || !isAlive(targetId)) {
      log.info("[DRUID_FERAL_MAUL] phase=start_reject source={} target={} reason=invalid_context",
          entityId, targetId);
      return;
    }
    UnitStates states = mUnitStates.get(entityId);
    if (states.stateList == null) states.init(world, entityId);
    if (!DruidSkills.isSkillAllowedInCurrentShape(skill, states.stateList)) {
      log.info("[DRUID_FERAL_MAUL] phase=start_reject source={} skill={} reason=shape_restriction",
          entityId, skill.skill);
      return;
    }
    if (!isInMeleeRange(entityId, targetId, isPlayerEntity(entityId) ? 3 : 0)) {
      log.info("[DRUID_FERAL_MAUL] phase=start_reject source={} target={} reason=out_of_range",
          entityId, targetId);
      return;
    }
    boolean attackerPlayer = isPlayerEntity(entityId);
    boolean targetPlayer = isPlayerEntity(targetId);
    boolean sourceAligned = mPlayer.has(entityId) || mMercenary.has(entityId)
        || mSummonedPet.has(entityId);
    boolean targetAligned = mPlayer.has(targetId) || mMercenary.has(targetId)
        || mSummonedPet.has(targetId);
    if (!canDamageRelation(entityId, targetId, sourceAligned, targetAligned)) {
      log.info("[DRUID_FERAL_MAUL] phase=start_reject source={} target={} reason=relation",
          entityId, targetId);
      return;
    }
    Attributes attacker = mAttributesWrapper.get(entityId).attrs;
    Attributes defender = mAttributesWrapper.get(targetId).attrs;
    int level = Math.max(1, skillLevel(entityId, skill.Id));
    Item weapon = activeAttackWeapon(entityId);
    int[] damage = DruidSkills.calculateFeralMaulWeaponDamage(
        skill, level, attacker, weapon, states.stateList);
    int attackRating = DruidSkills.getFeralMaulAttackRating(
        skill, level, attacker, attackerPlayer);
    casting.feralMaulCombat = combatSystemResolver.calculatePrecomputedMeleeAttackWithContext(
        attacker, defender, attackerPlayer, targetPlayer,
        damage[0], damage[1], attackRating,
        states.stateList, stateList(targetId), isEntityMoving(targetId),
        weaponMastery(entityId, weapon, false), nativeDifficultyContext());
    casting.feralMaulTargetId = targetId;
    // The SrvSt56 combat record sees the old Maul stat-list. The stack gained
    // by SrvDo120 must not stun or enhance the strike that created it.
    casting.feralMaulStunFrames = states.stateList.getTotalStunLength();
    casting.feralMaulPrepared = true;
    log.info("[DRUID_FERAL_MAUL] phase=start source={} target={} skill={} level={} weapon={} "
            + "damage={}..{} attackRating={} chance={} hit={} blocked={}",
        entityId, targetId, skill.skill, level, weapon != null ? weapon.code : "unarmed",
        damage[0], damage[1], attackRating, casting.feralMaulCombat.hitChance,
        casting.feralMaulCombat.hit, casting.feralMaulCombat.blocked);
  }

  /** Native SrvDo120: consume the SrvSt56 result, then build/refresh stacks. */
  private void resolveFeralMaul(int entityId, int targetId) {
    Casting casting = mCasting.get(entityId);
    if (casting == null || !casting.feralMaulPrepared
        || casting.feralMaulTargetId != targetId
        || casting.feralMaulCombat == null) {
      log.info("[DRUID_FERAL_MAUL] phase=keyframe_reject source={} target={} reason=not_prepared",
          entityId, targetId);
      return;
    }
    CombatSystem.CombatResult combat = casting.feralMaulCombat;
    int stunFrames = casting.feralMaulStunFrames;
    casting.feralMaulPrepared = false;
    casting.feralMaulCombat = null;
    casting.feralMaulTargetId = Engine.INVALID_ENTITY;
    casting.feralMaulStunFrames = 0;
    // Native SrvDo120 calls SUNITDMG_DrainItemDurability before Param1.
    Item weapon = activeAttackWeapon(entityId);
    if (weapon != null) drainPlayerMeleeDurability(entityId, weapon, targetId);
    events.dispatch(MeleeAttackEvent.obtain(entityId, targetId, combat.hit, combat.blocked));
    if (!combat.hit || combat.blocked || !mAttributesWrapper.has(targetId)) {
      log.info("[DRUID_FERAL_MAUL] phase=keyframe source={} target={} result={} blocked={}",
          entityId, targetId, combat.hit ? "blocked" : "miss", combat.blocked);
      if (combat.blocked) queueHitReaction(targetId, combat);
      return;
    }
    UnitStates states = mUnitStates.get(entityId);
    if (states == null) return;
    if (states.stateList == null) states.init(world, entityId);
    Skills.Entry skill = files().skills.get(casting.skillId);
    int level = Math.max(1, skillLevel(entityId, casting.skillId));
    Attributes defender = mAttributesWrapper.get(targetId).attrs;
    StatRef hitpoints = defender.get(Stat.hitpoints, StatRef.obtain());
    if (hitpoints == null || hitpoints.asFixed() <= 0f) return;
    float before = hitpoints.asFixed();
    DamageEvent event = DamageEvent.obtainMelee(
        entityId, targetId, Math.max(0, combat.totalDamageHp()), combat.physicalDamageHp(), combat);
    DamageSettlement.prepare(world, event);
    float applied = Math.max(0f, event.damage);
    DamageSettlement.commit(world, event);
    if (hitpoints.asFixed() < 0f) hitpoints.set(0f);
    float lifeStolen = event.lifeLeeched;
    // SrvDo120 settles the current hit before installing the next charge's
    // aura stats. The newly gained Feral Rage leech starts with the next hit.
    UnitState feralState = DruidSkills.applyFeralMaulState(
        states.stateList, skill, level, entityId);
    if (feralState == null) {
      log.warn("[DRUID_FERAL_MAUL] phase=state_reject source={} skill={} reason=invalid_shape_or_formula",
          entityId, skill != null ? skill.skill : "none");
    }
    if (stunFrames > 0) {
      StatusEffectApplier.forWorld(world).applyStun(targetId, stunFrames);
    }
    applyCombatStates(entityId, targetId, combat);
    if (hitpoints.asFixed() > 0f) queueHitReaction(targetId, false);
    if (hitpoints.asFixed() <= 0f) DamageSettlement.finishDeath(world, event);
    log.info("[DRUID_FERAL_MAUL] phase=keyframe source={} target={} skill={} "
            + "result=hit damage={} hp={} -> {} stacks={} state={} leech={} stun={}",
        entityId, targetId, skill != null ? skill.skill : "none", applied, before,
        hitpoints.asFixed(), feralState != null ? feralState.runtimeValue : 0,
        feralState != null ? StateId.getName(feralState.stateId) : "none",
        lifeStolen, stunFrames);
  }

  /** Native SrvSt57/SrvSt58: validate shape/range and retain one hit roll. */
  private void prepareDruidElementalMelee(int entityId, int targetId, boolean rabies) {
    Casting casting = mCasting.get(entityId);
    Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
    boolean matching = rabies ? DruidSkills.isRabies(skill) : DruidSkills.isFireClaws(skill);
    if (casting == null || !matching || targetId == Engine.INVALID_ENTITY
        || !mAttributesWrapper.has(entityId) || !mAttributesWrapper.has(targetId)
        || !mUnitStates.has(entityId) || !isAlive(entityId) || !isAlive(targetId)
        || !isInMeleeRange(entityId, targetId, isPlayerEntity(entityId) ? 3 : 0)) {
      log.info("[DRUID_{}] phase=start_reject source={} target={} reason=invalid_context",
          rabies ? "RABIES" : "FIRE_CLAWS", entityId, targetId);
      return;
    }
    UnitStates unitStates = mUnitStates.get(entityId);
    if (unitStates.stateList == null) unitStates.init(world, entityId);
    if (!DruidSkills.isSkillAllowedInCurrentShape(skill, unitStates.stateList)) {
      log.info("[DRUID_{}] phase=start_reject source={} target={} reason=shape_restriction",
          rabies ? "RABIES" : "FIRE_CLAWS", entityId, targetId);
      return;
    }
    boolean sourceAligned = mPlayer.has(entityId) || mMercenary.has(entityId)
        || mSummonedPet.has(entityId);
    boolean targetAligned = mPlayer.has(targetId) || mMercenary.has(targetId)
        || mSummonedPet.has(targetId);
    if (!canDamageRelation(entityId, targetId, sourceAligned, targetAligned)) return;

    int level = Math.max(1, skillLevel(entityId, skill.Id));
    Attributes attacker = mAttributesWrapper.get(entityId).attrs;
    Attributes defender = mAttributesWrapper.get(targetId).attrs;
    Item weapon = activeAttackWeapon(entityId);
    int[] physical = DruidSkills.calculateShapeWeaponDamage(
        skill, level, attacker, weapon, unitStates.stateList);
    int[] elemental = rabies
        ? DruidSkills.getRabiesPoisonDamage(
            skill, level, name -> baseSkillLevel(entityId, name))
        : DruidSkills.getFireClawsFireDamage(
            skill, level, name -> baseSkillLevel(entityId, name));
    int[] elementalMin = new int[CombatSystem.DAMAGE_TYPE_COUNT];
    int[] elementalMax = new int[CombatSystem.DAMAGE_TYPE_COUNT];
    int type = rabies ? CombatSystem.DAMAGE_POISON : CombatSystem.DAMAGE_FIRE;
    if (!rabies) {
      elementalMin[type] = elemental[0];
      elementalMax[type] = elemental[1];
    }
    int duration = rabies ? DruidSkills.getRabiesPoisonDuration(
        skill, level, name -> baseSkillLevel(entityId, name)) : 0;
    CombatSystem.CombatResult combat = combatSystemResolver
        .calculatePrecomputedMeleeElementalAttackWithContext(
            attacker, defender, isPlayerEntity(entityId), isPlayerEntity(targetId),
            physical[0], physical[1], DruidSkills.getShapeAttackRating(
                skill, level, attacker, isPlayerEntity(entityId)),
            elementalMin, elementalMax, 0, duration,
            unitStates.stateList, stateList(targetId), isEntityMoving(targetId), nativeDifficultyContext());
    if (rabies && combat.hit && !combat.blocked) {
      int rawFixed = rollRange(elemental[0], elemental[1]);
      CombatSystem.CombatResult poison = combatSystemResolver.calculateFixedPoisonDamage(
          attacker, defender, isPlayerEntity(targetId), isPlayerEntity(entityId),
          rawFixed, duration, stateList(targetId), nativeDifficultyContext());
      // Weapon poison was already resolved by the melee record. It is also an
      // 8.8 rate and must not be treated as whole damage per frame.
      int weaponPoisonDuration = statInt(attacker, Stat.poisonlength);
      float weaponPoisonPerFrame = CombatSystem.totalPoisonToPerFrame(
          combat.elementalDamage[CombatSystem.DAMAGE_POISON], weaponPoisonDuration);
      combat.elementalDamage[CombatSystem.DAMAGE_POISON] +=
          poison.elementalDamage[CombatSystem.DAMAGE_POISON];
      combat.poisonDamagePerFrame = weaponPoisonPerFrame + poison.poisonDamagePerFrame;
      combat.poisonDuration = poison.poisonDuration;
      combat.poisonRawDamageFixed = poison.poisonRawDamageFixed;
      combat.poisonPiercePercent = poison.poisonPiercePercent;
      combat.poisonBaseDuration = poison.poisonBaseDuration;
    }
    if (rabies) {
      casting.rabiesCombat = combat;
      casting.rabiesTargetId = targetId;
      casting.rabiesPrepared = combat.hit && !combat.blocked;
    } else {
      casting.fireClawsCombat = combat;
      casting.fireClawsTargetId = targetId;
      casting.fireClawsPrepared = true;
    }
    log.info("[DRUID_{}] phase=start source={} target={} level={} physical={}..{} "
            + "element={}..{} duration={} chance={} hit={} blocked={}",
        rabies ? "RABIES" : "FIRE_CLAWS", entityId, targetId, level,
        physical[0], physical[1], elemental[0], elemental[1], duration,
        combat.hitChance, combat.hit, combat.blocked);
  }

  private void resolveRabies(int entityId, int targetId) {
    Casting casting = mCasting.get(entityId);
    if (casting == null || !casting.rabiesPrepared || casting.rabiesTargetId != targetId
        || casting.rabiesCombat == null) {
      log.info("[DRUID_RABIES] phase=keyframe_reject source={} target={} reason=not_prepared",
          entityId, targetId);
      return;
    }
    CombatSystem.CombatResult combat = casting.rabiesCombat;
    casting.rabiesCombat = null;
    casting.rabiesTargetId = Engine.INVALID_ENTITY;
    casting.rabiesPrepared = false;
    Skills.Entry skill = files().skills.get(casting.skillId);
    resolveDruidElementalMeleeDamage(entityId, targetId, combat, "RABIES");
    if (!mUnitStates.has(targetId) || !isAlive(targetId)) return;
    UnitStates targetStates = mUnitStates.get(targetId);
    if (targetStates.stateList == null) targetStates.init(world, targetId);
    if (!targetStates.stateList.hasState(StateId.RABIES)) {
      UnitState infected = targetStates.stateList.addState(
          StateId.RABIES, Math.max(10, combat.poisonBaseDuration),
          Math.max(1, skillLevel(entityId, casting.skillId)), entityId);
      if (infected != null) {
        infected.skillId = casting.skillId;
        infected.needsSync = true;
      }
      createRabiesController(entityId, targetId, skill,
          Math.max(1, skillLevel(entityId, casting.skillId)), combat);
    }
  }

  private void resolveFireClaws(int entityId, int targetId) {
    Casting casting = mCasting.get(entityId);
    if (casting == null || !casting.fireClawsPrepared
        || casting.fireClawsTargetId != targetId || casting.fireClawsCombat == null) {
      log.info("[DRUID_FIRE_CLAWS] phase=keyframe_reject source={} target={} reason=not_prepared",
          entityId, targetId);
      return;
    }
    CombatSystem.CombatResult combat = casting.fireClawsCombat;
    casting.fireClawsCombat = null;
    casting.fireClawsTargetId = Engine.INVALID_ENTITY;
    casting.fireClawsPrepared = false;
    // Native SrvDo002 selects SrvOverlay from the prepared successful-hit
    // record, including zero-damage hits. A blocked hit clears that flag.
    if (combat.hit && !combat.blocked && isAlive(targetId)) {
      dispatchSkillHitOverlay(targetId, SkillId.FIRE_CLAWS);
    }
    resolveDruidElementalMeleeDamage(entityId, targetId, combat, "FIRE_CLAWS");
  }

  private void dispatchSkillHitOverlay(int targetId, int skillId) {
    com.riiablo.codec.excel.NativeSkills.Entry skill = files().NativeSkills == null
        ? null : files().NativeSkills.get(skillId);
    String overlay = skill == null ? null : skill.string("srvoverlay");
    if (overlay != null && !overlay.isEmpty()) {
      events.dispatch(com.riiablo.engine.server.event.UnitOverlayEvent.obtain(targetId, overlay));
    }
  }

  /**
   * Native SrvDo013 Fury: resolve one combat record, decrement Param1, then
   * select the next GUID in melee+4 range. The animation sequence repeats
   * while Param1 remains positive and a valid hostile target exists.
   */
  private void resolveZeal(int entityId) {
    Casting casting = mCasting.get(entityId);
    Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
    if (casting == null || !casting.zealInitialized || skill == null
        || skill.Id != SkillId.ZEAL || casting.zealRemainingStrikes <= 0
        || !mAttributesWrapper.has(entityId) || !isAlive(entityId)) return;
    int target = casting.zealCurrentTargetId;
    if (target == Engine.INVALID_ENTITY || !isAlive(target)
        || !isValidFrenzyTarget(entityId, target)
        || !isInMeleeRange(entityId, target, 0)) {
      target = findNextFrenzyTarget(entityId, target);
    }
    if (target == Engine.INVALID_ENTITY || !mAttributesWrapper.has(target)) {
      casting.zealRemainingStrikes = 0;
      casting.zealStrikeProcessed = true;
      return;
    }
    int level = Math.max(1, skillLevel(entityId, skill.Id));
    Attributes attacker = mAttributesWrapper.get(entityId).attrs;
    Attributes defender = mAttributesWrapper.get(target).attrs;
    if (attacker == null || defender == null) return;
    Item weapon = activeAttackWeapon(entityId);
    CombatSystem.CombatResult combat = rollWeaponSkill(entityId, target, skill, level, false);
    casting.zealStrikeIndex++;
    casting.zealRemainingStrikes--;
    casting.zealStrikeProcessed = true;
    casting.zealCurrentTargetId = target;
    events.dispatch(MeleeAttackEvent.obtain(entityId, target, combat.hit, combat.blocked));
    StatRef hp = defender.get(Stat.hitpoints, StatRef.obtain());
    float before = hp != null ? hp.asFixed() : 0f;
    float applied = 0f;
    if (combat.blocked) queueHitReaction(target, combat);
    if (combat.hit && !combat.blocked && hp != null && before > 0f) {
      drainSharedMeleeDurability(entityId, weapon, target);
      DamageEvent event = DamageEvent.obtainMelee(entityId, target,
          combat.totalDamageHp(), combat.physicalDamageHp(), combat);
      DamageSettlement.prepare(world, event);
      applied = Math.max(0f, event.damage);
      DamageSettlement.commit(world, event);
      if (hp.asFixed() < 0f) hp.set(0f);
      applyCombatStates(entityId, target, combat);
      if (hp.asFixed() > 0f) queueHitReaction(target, false);
      if (hp.asFixed() <= 0f) DamageSettlement.finishDeath(world, event);
    }
    if (casting.zealRemainingStrikes > 0) {
      int next = findNextFrenzyTarget(entityId, target);
      if (next != Engine.INVALID_ENTITY) {
        casting.zealCurrentTargetId = next;
        AnimData anim = mAnimData.get(entityId);
        if (anim != null && mSequence.has(entityId) && skill.Param != null && skill.Param.length > 1) {
          // SrvDo013 rolls back the elapsed whole frames at the attack marker.
          int rollback = Math.max(0, Math.min(100, skill.Param[1]));
          int frame = anim.frame >>> 8;
          int rewound = frame * (100 - rollback) / 100;
          if (rewound < frame) anim.frame = rewound << 8;
        }
      } else {
        casting.zealRemainingStrikes = 0;
      }
    }
    log.info("[PALADIN_ZEAL] phase=strike source={} index={} target={} result={} damage={} hp={} -> {} remaining={}",
        entityId, casting.zealStrikeIndex, target,
        combat.blocked ? "blocked" : combat.hit ? "hit" : "miss", applied,
        before, hp != null ? hp.asFixed() : before, casting.zealRemainingStrikes);
  }

  private void resolveFury(int entityId) {
    Casting casting = mCasting.get(entityId);
    Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
    if (casting == null || !casting.furyInitialized || !DruidSkills.isFury(skill)
        || casting.furyRemainingStrikes <= 0 || !mAttributesWrapper.has(entityId)
        || !mUnitStates.has(entityId) || !isAlive(entityId)) {
      log.info("[DRUID_FURY] phase=strike_reject source={} reason=invalid_context", entityId);
      return;
    }
    UnitStates unitStates = mUnitStates.get(entityId);
    if (unitStates.stateList == null) unitStates.init(world, entityId);
    if (!DruidSkills.isSkillAllowedInCurrentShape(skill, unitStates.stateList)) {
      casting.furyRemainingStrikes = 0;
      log.info("[DRUID_FURY] phase=strike_reject source={} reason=shape_lost", entityId);
      return;
    }

    int current = casting.furyCurrentTargetId;
    if (current == Engine.INVALID_ENTITY || !isAlive(current)
        || !mAttributesWrapper.has(current) || !isValidFrenzyTarget(entityId, current)
        || !isInMeleeRange(entityId, current, 0)) {
      current = findNextFrenzyTarget(entityId, current);
    }
    if (current == Engine.INVALID_ENTITY || !mAttributesWrapper.has(current)) {
      casting.furyRemainingStrikes = 0;
      casting.furyStrikeProcessed = true;
      casting.furyCurrentTargetId = Engine.INVALID_ENTITY;
      log.info("[DRUID_FURY] phase=strike_reject source={} index={} reason=no_target",
          entityId, casting.furyStrikeIndex + 1);
      return;
    }
    if (mAngle.has(entityId) && mPosition.has(current)) {
      mAngle.get(entityId).target.set(mPosition.get(current).position)
          .sub(mPosition.get(entityId).position).nor();
    }

    int level = Math.max(1, skillLevel(entityId, skill.Id));
    Attributes attacker = mAttributesWrapper.get(entityId).attrs;
    Attributes defender = mAttributesWrapper.get(current).attrs;
    Item weapon = activeAttackWeapon(entityId);
    int[] damage = DruidSkills.calculateFuryWeaponDamage(
        skill, level, attacker, weapon, unitStates.stateList);
    int attackRating = DruidSkills.getShapeAttackRating(
        skill, level, attacker, isPlayerEntity(entityId));
    CombatSystem.CombatResult combat = combatSystemResolver.calculatePrecomputedMeleeAttackWithContext(
        attacker, defender, isPlayerEntity(entityId), isPlayerEntity(current),
        damage[0], damage[1], attackRating,
        unitStates.stateList, stateList(current), isEntityMoving(current),
        weaponMastery(entityId, weapon, false), nativeDifficultyContext());

    int strike = ++casting.furyStrikeIndex;
    casting.furyRemainingStrikes--;
    casting.furyStrikeProcessed = true;
    events.dispatch(MeleeAttackEvent.obtain(entityId, current, combat.hit, combat.blocked));
    if (weapon != null) drainPlayerMeleeDurability(entityId, weapon, current);

    StatRef hp = defender.get(Stat.hitpoints, StatRef.obtain());
    float before = hp != null ? hp.asFixed() : 0f;
    float applied = 0f;
    if (combat.blocked) {
      queueHitReaction(current, combat);
    } else if (combat.hit && hp != null && before > 0f) {
      DamageEvent damageEvent = DamageEvent.obtainMelee(
          entityId, current, Math.max(0, combat.totalDamageHp()), combat.physicalDamageHp(), combat);
      DamageSettlement.prepare(world, damageEvent);
      applied = Math.max(0f, damageEvent.damage);
      DamageSettlement.commit(world, damageEvent);
      if (hp.asFixed() < 0f) hp.set(0f);
      applyCombatStates(entityId, current, combat);
      if (hp.asFixed() > 0f) queueHitReaction(current, false);
      if (hp.asFixed() <= 0f) DamageSettlement.finishDeath(world, damageEvent);
    }

    int next = Engine.INVALID_ENTITY;
    if (casting.furyRemainingStrikes > 0) {
      next = findNextFrenzyTarget(entityId, current);
      if (next == Engine.INVALID_ENTITY) casting.furyRemainingStrikes = 0;
    }
    casting.furyCurrentTargetId = next;
    if (next != Engine.INVALID_ENTITY) {
      casting.targetId = next;
      if (mPosition.has(next)) casting.targetVec.set(mPosition.get(next).position);
    }
    if (next != Engine.INVALID_ENTITY) {
      SequenceHandler sequences = world.getSystem(SequenceHandler.class);
      if (sequences != null) sequences.rewindFuryAnimation(entityId);
    }
    log.info("[DRUID_FURY] phase=strike source={} index={} target={} result={} "
            + "damage={} hp={} -> {} damageRange={}..{} attackRating={} chance={} "
            + "remaining={} nextTarget={} rollbackPercent={}",
        entityId, strike, current,
        combat.blocked ? "blocked" : combat.hit ? "hit" : "miss",
        applied, before, hp != null ? hp.asFixed() : before,
        damage[0], damage[1], attackRating, combat.hitChance,
        casting.furyRemainingStrikes, next, DruidSkills.getFuryRollbackPercent(skill));
  }

  /** Native SrvDo122: wolf/bear melee hit with post-hit life/mana steal. */
  private void resolveHunger(int entityId, int targetId) {
    Casting casting = mCasting.get(entityId);
    Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
    if (casting == null || !DruidSkills.isHunger(skill)
        || targetId == Engine.INVALID_ENTITY || !mAttributesWrapper.has(entityId)
        || !mAttributesWrapper.has(targetId) || !mUnitStates.has(entityId)
        || !isAlive(entityId) || !isAlive(targetId)) {
      log.info("[DRUID_HUNGER] phase=reject source={} target={} reason=invalid_context",
          entityId, targetId);
      return;
    }
    UnitStates states = mUnitStates.get(entityId);
    if (states.stateList == null) states.init(world, entityId);
    if (!DruidSkills.isSkillAllowedInCurrentShape(skill, states.stateList)
        || !isInMeleeRange(entityId, targetId, isPlayerEntity(entityId) ? 3 : 0)) {
      log.info("[DRUID_HUNGER] phase=reject source={} target={} reason=shape_or_range",
          entityId, targetId);
      return;
    }
    Attributes attacker = mAttributesWrapper.get(entityId).attrs;
    Attributes defender = mAttributesWrapper.get(targetId).attrs;
    int level = Math.max(1, skillLevel(entityId, skill.Id));
    Item weapon = activeAttackWeapon(entityId);
    int[] damage = DruidSkills.calculateShapeWeaponDamage(
        skill, level, attacker, weapon, states.stateList);
    CombatSystem.CombatResult combat = combatSystemResolver
        .calculatePrecomputedMeleeAttackWithContext(attacker, defender,
            isPlayerEntity(entityId), isPlayerEntity(targetId), damage[0], damage[1],
            DruidSkills.getShapeAttackRating(skill, level, attacker, isPlayerEntity(entityId)),
            states.stateList, stateList(targetId), isEntityMoving(targetId), nativeDifficultyContext());
    events.dispatch(MeleeAttackEvent.obtain(entityId, targetId, combat.hit, combat.blocked));
    if (!combat.hit || combat.blocked) {
      if (combat.blocked) queueHitReaction(targetId, combat);
      log.info("[DRUID_HUNGER] phase=result source={} target={} result={} chance={}",
          entityId, targetId, combat.blocked ? "blocked" : "miss", combat.hitChance);
      return;
    }
    StatRef hp = defender.get(Stat.hitpoints, StatRef.obtain());
    if (hp == null || hp.asFixed() <= 0f) return;
    float before = hp.asFixed();
    DamageEvent event = DamageEvent.obtainMelee(entityId, targetId,
        Math.max(0, combat.totalDamageHp()), combat.physicalDamageHp(), combat);
    int lifePct = DruidSkills.getHungerLifeLeech(
        skill, level, name -> baseSkillLevel(entityId, name));
    int manaPct = DruidSkills.getHungerManaLeech(
        skill, level, name -> baseSkillLevel(entityId, name));
    event.extraLifeLeechPercent = Math.max(0, lifePct);
    event.extraManaLeechPercent = Math.max(0, manaPct);
    DamageSettlement.prepare(world, event);
    float applied = Math.max(0f, event.damage);
    DamageSettlement.commit(world, event);
    if (hp.asFixed() < 0f) hp.set(0f);
    float life = event.lifeLeeched;
    float mana = event.manaLeeched;
    if (weapon != null) drainPlayerMeleeDurability(entityId, weapon, targetId);
    applyCombatStates(entityId, targetId, combat);
    if (hp.asFixed() > 0f) queueHitReaction(targetId, false);
    if (hp.asFixed() <= 0f) DamageSettlement.finishDeath(world, event);
    log.info("[DRUID_HUNGER] phase=result source={} target={} damage={} hp={} -> {} "
            + "lifePct={} manaPct={} lifeGain={} manaGain={}", entityId, targetId,
        applied, before, hp.asFixed(), lifePct, manaPct, life, mana);
  }

  private void resolveDruidElementalMeleeDamage(int sourceId, int targetId,
      CombatSystem.CombatResult combat, String tag) {
    if (combat != null) {
      events.dispatch(MeleeAttackEvent.obtain(sourceId, targetId, combat.hit, combat.blocked));
    }
    if (combat == null || !combat.hit || combat.blocked
        || !mAttributesWrapper.has(targetId)) {
      if (combat != null && combat.blocked) queueHitReaction(targetId, combat);
      return;
    }
    Item weapon = activeAttackWeapon(sourceId);
    if (weapon != null) drainPlayerMeleeDurability(sourceId, weapon, targetId);
    Attributes defender = mAttributesWrapper.get(targetId).attrs;
    StatRef hp = defender.get(Stat.hitpoints, StatRef.obtain());
    if (hp == null || hp.asFixed() <= 0f) return;
    float before = hp.asFixed();
    DamageEvent event = DamageEvent.obtainMelee(
        sourceId, targetId, Math.max(0, combat.totalDamageHp()), combat.physicalDamageHp(), combat);
    DamageSettlement.prepare(world, event);
    DamageSettlement.commit(world, event);
    if (hp.asFixed() < 0f) hp.set(0f);
    applyCombatStates(sourceId, targetId, combat);
    if (hp.asFixed() > 0f) queueHitReaction(targetId, false);
    if (hp.asFixed() <= 0f) DamageSettlement.finishDeath(world, event);
    log.info("[DRUID_{}] phase=keyframe source={} target={} physical={} fire={} "
            + "poison={} poisonDuration={} hp={} -> {}",
        tag, sourceId, targetId, combat.physicalDamageHp(),
        combat.elementalDamage[CombatSystem.DAMAGE_FIRE],
        combat.elementalDamage[CombatSystem.DAMAGE_POISON], combat.poisonDuration,
        before, hp.asFixed());
  }

  private void createRabiesController(int sourceId, int infectedId, Skills.Entry skill,
      int level, CombatSystem.CombatResult combat) {
    if (factory == null || skill == null || !mPosition.has(infectedId)
        || skill.srvmissilea == null || skill.srvmissilea.isEmpty()) return;
    Missiles.Entry row = files().Missiles.get(skill.srvmissilea);
    if (row == null) return;
    int missileId = factory.createMissile(
        row, Vector2.X, mPosition.get(infectedId).position, sourceId);
    if (missileId == Engine.INVALID_ENTITY || !mMissile.has(missileId)) return;
    com.riiablo.engine.server.component.Missile controller = mMissile.get(missileId);
    controller.skillId = skill.Id;
    controller.damageLevel = level;
    controller.attached = true;
    controller.attachedEntityId = infectedId;
    controller.rabiesController = true;
    controller.rabiesSourceId = sourceId;
    controller.remainingFrames = Math.max(10, combat.poisonBaseDuration);
    controller.rabiesNextPulseFrame = 0;
    controller.damageMultiplier = Math.max(0f, combat.poisonDamagePerFrame);
    controller.rabiesRawDamageFixed = combat.poisonRawDamageFixed;
    controller.rabiesPoisonPierce = combat.poisonPiercePercent;
    controller.rabiesAttackerPlayer = isPlayerEntity(sourceId);
    log.info("[DRUID_RABIES] phase=controller_create source={} infected={} missileId={} "
            + "missile={} duration={}", sourceId, infectedId, missileId,
        row.Missile, controller.remainingFrames);
  }

  static boolean allowsDeadTarget(Skills.Entry skill) {
    // Native corpse skills deliberately target a completed death unit.  Keep
    // the animation/keyframe alive so ServerSkillSystem can consume the corpse
    // exactly once (SrvDo069/072/075), just like native Resurrect (097).
    return NativeSkillResolver.requiresCorpse(skill)
        || skill != null && skill.srvdofunc == 97;
  }

  /** D2MOO SKILLS_SrvSt12 validation for the Dragon Flight table row. */
  private String dragonFlightStartRejection(
      int entityId, int targetId, Skills.Entry skill, int skillLevel) {
    if (targetId == Engine.INVALID_ENTITY || !mPosition.has(entityId)
        || !mPosition.has(targetId) || !isAlive(entityId) || !isAlive(targetId)) {
      return "invalid_target";
    }
    if (!mPlayer.has(targetId) && !mMonster.has(targetId)
        && !mMercenary.has(targetId) && !mSummonedPet.has(targetId)) {
      return "invalid_unit_type";
    }
    if (mNativeUnitFlags.has(targetId)
        && !NativeTargeting.isValidCombatTarget(mNativeUnitFlags.get(targetId))) {
      return "not_attackable";
    }
    int range = Math.max(0,
        SkillFormula.evaluate(skill.aurarangecalc, skill, Math.max(1, skillLevel)));
    if (mPosition.get(entityId).position.dst2(mPosition.get(targetId).position)
        > (float) range * range) {
      return "out_of_range";
    }
    boolean sourcePlayerAligned = mPlayer.has(entityId) || mMercenary.has(entityId)
        || mSummonedPet.has(entityId);
    boolean targetPlayerAligned = mPlayer.has(targetId) || mMercenary.has(targetId)
        || mSummonedPet.has(targetId);
    if (!canDamageRelation(entityId, targetId, sourcePlayerAligned, targetPlayerAligned)) {
      return "relation";
    }
    Map.Zone sourceZone = map != null ? map.getZone(mPosition.get(entityId).position) : null;
    Map.Zone targetZone = map != null ? map.getZone(mPosition.get(targetId).position) : null;
    if ((sourceZone != null && sourceZone.isTown())
        || (targetZone != null && targetZone.isTown())) {
      return "town";
    }
    return null;
  }

  /** First SrvDo052 sequence event: find a native free coordinate and warp. */
  private boolean resolveDragonFlightWarp(int entityId, int targetId) {
    if (map == null || !mPosition.has(entityId) || !mPosition.has(targetId)
        || !isAlive(entityId) || !isAlive(targetId)) {
      return false;
    }
    Vector2 source = mPosition.get(entityId).position;
    Vector2 target = mPosition.get(targetId).position;
    Map.Zone sourceZone = map.getZone(source);
    Map.Zone targetZone = map.getZone(target);
    if (sourceZone == null || sourceZone.level == null || targetZone == null
        || sourceZone.level.Teleport == 0) {
      log.info("[ASSASSIN_DRAGON_FLIGHT] phase=warp_reject entity={} target={} "
              + "reason=level_teleport sourceLevel={} teleport={}",
          entityId, targetId,
          sourceZone != null && sourceZone.level != null ? sourceZone.level.Id : -1,
          sourceZone != null && sourceZone.level != null ? sourceZone.level.Teleport : -1);
      return false;
    }
    int targetFlags = map.flags(target);
    if (sourceZone.level.Teleport == 2
        && (targetFlags & (DT1.Tile.FLAG_BLOCK_JUMP | DT1.Tile.FLAG_BLOCK_WALK)) != 0) {
      log.info("[ASSASSIN_DRAGON_FLIGHT] phase=warp_reject entity={} target={} "
              + "reason=flying_collision flags={}",
          entityId, targetId, targetFlags);
      return false;
    }
    int unitSize = mSize.has(entityId) ? mSize.get(entityId).size : Size.MEDIUM;
    Vector2 landing = new Vector2();
    // Native sub_6FCBDFE0 searches with mask 0x1C09. Its DT1 portion is wall
    // plus no-player collision; dynamic objects/doors are represented by the
    // map's walk-block references. The mask deliberately excludes unit
    // presence, so the selected enemy itself does not invalidate the search.
    int collisionMask = DT1.Tile.FLAG_BLOCK_WALK | DT1.Tile.FLAG_BLOCK_PLAYER_WALK;
    if (!targetZone.findFreeCoordinates(
        target, unitSize, 50, collisionMask, false, landing)) {
      log.info("[ASSASSIN_DRAGON_FLIGHT] phase=warp_reject entity={} target={} "
              + "reason=no_free_coordinate level={} requested=({}, {}) size={}",
          entityId, targetId, targetZone.level != null ? targetZone.level.Id : -1,
          target.x, target.y, unitSize);
      return false;
    }
    if (!resolveTeleport(entityId, landing)) return false;
    if (mAngle.has(entityId)) {
      mAngle.get(entityId).target.set(target).sub(landing).nor();
    }
    log.info("[ASSASSIN_DRAGON_FLIGHT] phase=warp entity={} target={} "
            + "requested=({}, {}) landing=({}, {}) level={} size={}",
        entityId, targetId, target.x, target.y, landing.x, landing.y,
        targetZone.level != null ? targetZone.level.Id : -1, unitSize);
    return true;
  }

  /** D2MOO SrvDo129: mounting preserves the imp's collision pattern and footprint. */
  private void resolveImpTeleport(int entityId, int targetId, Vector2 targetVec) {
    Monster imp = mMonster.get(entityId);
    if (imp == null || !"imp1".equals(imp.monstats.BaseId)) return;
    int ownerId = imp.nativeOwnerId;
    if (ownerId >= 0) {
      if (!resolveTeleport(entityId, targetVec)) return;
      Monster owner = imp.nativeOwnerIdentity != null && !imp.nativeOwnerIdentity.isCurrent(world, ownerId)
          ? null : mMonster.get(ownerId);
      if (owner != null && owner.nativeOwnerId == entityId) owner.nativeOwnerId = -1;
      imp.nativeOwnerId = -1;
      imp.nativeOwnerIdentity = null;
      imp.nativeRequestedMountId = -1;
      imp.nativeRequestedMountIdentity = null;
      UnitStates states = mUnitStates.get(entityId);
      if (states != null && states.stateList != null) states.stateList.removeState(StateId.ATTACHED);
      if (mAttributesWrapper.has(entityId)) {
        com.riiablo.attributes.Attributes attrs = mAttributesWrapper.get(entityId).attrs;
        if (attrs.getValue(Stat.hitpoints, 0f) * 10 < attrs.getValue(Stat.maxhp, 0f)) {
          StatRef hp = attrs.get(Stat.hitpoints);
          if (hp != null) hp.set(0);
          if (events != null) events.dispatch(DeathEvent.obtain(entityId, entityId));
          return;
        }
      }
      mNativeUnitFlags.create(entityId).set(NativeUnitFlags.MONSTER_TARGET);
      Box2DBody physics = mBox2DBody.get(entityId);
      if (physics != null && physics.body != null) physics.body.setActive(true);
      reserveImpTeleportPresence(entityId);
      return;
    }
    if (targetId == Engine.INVALID_ENTITY) { resolveTeleport(entityId, targetVec); return; }
    Monster mount = mMonster.get(targetId);
    if (mount == null || mount.nativeOwnerId >= 0 || !mPosition.has(targetId)) return;
    com.riiablo.engine.server.component.UnitLifecycle mountLifecycle = world.getMapper(
        com.riiablo.engine.server.component.UnitLifecycle.class).get(targetId);
    if (mCorpse.has(targetId) || mountLifecycle != null && mountLifecycle.isDead()) return;
    if (mAttributesWrapper.has(targetId) && mAttributesWrapper.get(targetId).attrs
        .getValue(Stat.hitpoints, 0f) <= 0f) return;
    String base = mount.monstats.BaseId;
    if (!"barricadetower".equals(base) && !"siegebeast1".equals(base)) return;
    MapWrapper sourceMap = mMapWrapper.get(entityId);
    MapWrapper mountMap = mMapWrapper.get(targetId);
    if (sourceMap == null || mountMap == null || sourceMap.zone != mountMap.zone
        || sourceMap.map != mountMap.map) return;
    Vector2 mountPosition = mPosition.get(targetId).position;
    mPosition.get(entityId).invalidateNativePrecision();
    mPosition.get(entityId).position.set(mountPosition);
    mPathfind.remove(entityId);
    mTarget.remove(entityId);
    if (mVelocity.has(entityId)) mVelocity.get(entityId).velocity.setZero();
    Box2DBody mountedPhysics = mBox2DBody.get(entityId);
    if (mountedPhysics != null && mountedPhysics.body != null)
      mountedPhysics.body.setTransform(mountPosition, mountedPhysics.body.getAngle());
    UnitStates states = mUnitStates.create(entityId);
    if (states.stateList == null) states.init(world, entityId);
    states.stateList.addState(StateId.ATTACHED, 0, 1, targetId);
    imp.nativeOwnerId = targetId;
    mount.nativeOwnerId = entityId;
    com.riiablo.engine.server.component.NativePathIdentity mountIdentity = world.getMapper(
        com.riiablo.engine.server.component.NativePathIdentity.class).get(targetId);
    com.riiablo.engine.server.component.NativePathIdentity impIdentity = world.getMapper(
        com.riiablo.engine.server.component.NativePathIdentity.class).get(entityId);
    imp.nativeOwnerIdentity = mountIdentity == null ? null : mountIdentity.token();
    mount.nativeOwnerIdentity = impIdentity == null ? null : impIdentity.token();
    Box2DBody physics = mBox2DBody.get(entityId);
    if (physics != null && physics.body != null) physics.body.setActive(false);
    mNativeUnitFlags.create(entityId).clear(NativeUnitFlags.MONSTER_TARGET);
    reserveImpTeleportPresence(entityId);
  }

  private void reserveImpTeleportPresence(int entityId) {
    DynamicUnitCollisionSystem collision = world.getSystem(DynamicUnitCollisionSystem.class);
    if (collision == null || !mPosition.has(entityId)) return;
    Vector2 position = mPosition.get(entityId).position;
    collision.reserveMonsterSpawn(entityId, Map.round(position.x), Map.round(position.y),
        mSize.has(entityId) ? mSize.get(entityId).size : 1);
  }

  boolean resolveTeleport(int entityId, Vector2 targetVec) {
    if (!mPosition.has(entityId) || targetVec == null
        || !Float.isFinite(targetVec.x) || !Float.isFinite(targetVec.y)) {
      log.warn("[TELEPORT] phase=reject entity={} target={} reason=invalid_target",
          entityId, targetVec);
      return false;
    }
    Vector2 from = new Vector2(mPosition.get(entityId).position);
    Vector2 landing = targetVec;
    int flags = map != null ? map.flags(targetVec) : 0xFF;

    // 原生 SrvDo027 首先检查当前关卡的 Levels.Teleport 标志。
    // 对没有构造 Zone 的隔离 ECS 调用保留兼容回退；真实地图请求不能绕过
    // 关卡和 RoomEx 拓扑校验。
    Map.Zone sourceZone = map != null ? map.getZone(from) : null;
    if (sourceZone != null) {
      if (!mMonster.has(entityId) && (sourceZone.level == null || sourceZone.level.Teleport == 0)) {
        log.info("[TELEPORT] phase=reject entity={} level={} teleport={} reason=level_disabled",
            entityId, sourceZone.level != null ? sourceZone.level.Id : -1,
            sourceZone.level != null ? sourceZone.level.Teleport : -1);
        return false;
      }
      Map.Zone targetZone = map.getZone(targetVec);
      if (targetZone == null || targetZone != sourceZone) {
        log.info("[TELEPORT] phase=reject entity={} level={} reason=outside_source_zone",
            entityId, sourceZone.level.Id);
        return false;
      }

      // Levels.Teleport == 2 时使用 COLLIDE_MASK_PLAYER_FLYING 特殊限制
      // （导弹屏障和关闭的门）；普通落点仍继续走下面的安全坐标搜索。
      int flyingFlags = map.playerFlyingFlags(Map.round(targetVec.x), Map.round(targetVec.y));
      if (!mMonster.has(entityId) && sourceZone.level != null && sourceZone.level.Teleport == 2
          && (flyingFlags & DT1.Tile.FLAG_BLOCK_JUMP) != 0) {
        log.info("[TELEPORT] phase=reject entity={} level={} target=({}, {}) flags={} reason=flying_collision",
            entityId, sourceZone.level.Id, targetVec.x, targetVec.y, flyingFlags);
        return false;
      }

      int unitSize = mSize.has(entityId) ? Math.max(1, mSize.get(entityId).size) : Size.MEDIUM;
      Vector2 safeLanding = new Vector2();
      int collisionMask = DT1.Tile.FLAG_BLOCK_WALK | DT1.Tile.FLAG_BLOCK_PLAYER_WALK;
      if (!targetZone.findFreeCoordinates(targetVec, unitSize, 50, collisionMask,
          false, safeLanding)) {
        log.info("[TELEPORT] phase=reject entity={} level={} target=({}, {}) size={} flags={} reason=no_free_coordinate",
            entityId, sourceZone.level.Id, targetVec.x, targetVec.y, unitSize, flags);
        return false;
      }
      landing = safeLanding;
      flags = map.flags(landing);
    } else if ((flags & DT1.Tile.FLAG_BLOCK_WALK) != 0) {
      // 无 Zone 的无渲染/单元测试夹具使用兼容路径；生产地图始终走上面的原生路径。
      log.info("[TELEPORT] phase=reject entity={} target=({}, {}) flags={} reason=blocked",
          entityId, targetVec.x, targetVec.y, flags);
      return false;
    }

    mPosition.get(entityId).invalidateNativePrecision();
    mPosition.get(entityId).position.set(landing);
    if (mPathfind.has(entityId)) mPathfind.remove(entityId);
    if (mTarget.has(entityId)) mTarget.remove(entityId);
    if (mVelocity.has(entityId)) mVelocity.get(entityId).velocity.setZero();
    Box2DBody box2dWrapper = mBox2DBody.get(entityId);
    if (box2dWrapper != null && box2dWrapper.body != null) {
      box2dWrapper.body.setTransform(landing, box2dWrapper.body.getAngle());
    }
    if (mMapWrapper != null && sourceZone != null) {
      MapWrapper wrapper = mMapWrapper.has(entityId)
          ? mMapWrapper.get(entityId) : mMapWrapper.create(entityId);
      wrapper.set(map, sourceZone);
      Map.RoomEx room = sourceZone.findRoomEx(landing.x, landing.y);
      wrapper.roomId = room == null ? -1 : room.id;
    }
    if (mUnitStates.has(entityId)) {
      UnitStates states = mUnitStates.get(entityId);
      if (states.stateList == null) states.init(world, entityId);
      states.stateList.addState(StateId.SYNC_WARPED, 2, 1, entityId);
    }
    log.info("[TELEPORT] phase=warp entity={} from=({}, {}) requested=({}, {}) landing=({}, {}) flags={} status=PASS",
        entityId, from.x, from.y, targetVec.x, targetVec.y, landing.x, landing.y, flags);
    return true;
  }

  private int skillLevel(int entityId, int skillId) {
    Casting cast = mCasting.has(entityId) ? mCasting.get(entityId) : null;
    if (cast != null && cast.skillId == skillId && cast.monsterSkillLevel > 0) {
      return cast.monsterSkillLevel;
    }
    if (mPlayer.has(entityId) && mPlayer.get(entityId).data != null) {
      int bonus = mUnitStates.has(entityId)
          && mUnitStates.get(entityId).stateList != null
          ? mUnitStates.get(entityId).stateList.getTotalSkillModifier() : 0;
      return Math.max(1, mPlayer.get(entityId).data.getSkill(skillId) + bonus);
    }
    if (mMonster.has(entityId) && mMonster.get(entityId).monstats != null) {
      MonStats.Entry row = mMonster.get(entityId).monstats;
      String name = files().skills.get(skillId) != null
          ? files().skills.get(skillId).skill : null;
      String[] names = {row.Skill1, row.Skill2, row.Skill3, row.Skill4,
          row.Skill5, row.Skill6, row.Skill7, row.Skill8};
      int[] levels = {row.Sk1lvl, row.Sk2lvl, row.Sk3lvl, row.Sk4lvl,
          row.Sk5lvl, row.Sk6lvl, row.Sk7lvl, row.Sk8lvl};
      for (int i = 0; i < names.length; i++) if (name != null && name.equals(names[i])) {
        return Math.max(1, levels[i]);
      }
    }
    return 1;
  }

  /** Skills.txt .blvl references hard points and deliberately excludes +skills. */
  private int baseSkillLevel(int entityId, String skillName) {
    Skills.Entry skill = skillName == null ? null : files().skills.get(skillName);
    if (skill == null) return 0;
    if (mPlayer.has(entityId) && mPlayer.get(entityId).data != null) {
      return Math.max(0, mPlayer.get(entityId).data.getSkill(skill.Id));
    }
    return Math.max(0, skillLevel(entityId, skill.Id));
  }

  private boolean isPlayerEntity(int entityId) {
    return mClass.has(entityId) && mClass.get(entityId).type == Class.Type.PLR;
  }

  /** Resolves the player base AR that D2MOO's UNITS_GetAttackRate uses. */
  private int amazonAttackRating(int entityId, Skills.Entry skill, int level,
      Attributes attacker, boolean player) {
    if (!player || !mPlayer.has(entityId) || mPlayer.get(entityId).data == null
        || mPlayer.get(entityId).data.classId == null) {
      return AmazonSkills.getAttackRating(skill, level, attacker, player);
    }
    com.riiablo.codec.excel.CharStats.Entry charStats =
        mPlayer.get(entityId).data.classId.entry();
    int classFactor = charStats == null ? 0 : charStats.ToHitFactor;
    return AmazonSkills.getPlayerAttackRating(skill, level, attacker, classFactor);
  }

  /** SUNITDMG source stats + additive skill/mastery AR percentages, no early HP rounding. */
  private CombatSystem.CombatResult rollWeaponSkill(int entityId, int targetId,
      Skills.Entry skill, int level, boolean left) {
    syncCombatDefenderContext(targetId);
    com.riiablo.engine.server.combat.WeaponAttackSource source =
        com.riiablo.engine.server.combat.WeaponAttackSource.forUnit(world, entityId, false, left);
    com.riiablo.engine.server.combat.WeaponSkillAttackProfile profile =
        com.riiablo.engine.server.combat.WeaponSkillAttackProfile.create(
            skill, level, name -> baseSkillLevel(entityId, name));
    Attributes attacker = mAttributesWrapper.get(entityId).attrs;
    // Non-player callers have no equipment ownership adapter. Keep an explicit
    // unarmed/source-stat profile rather than dereferencing a missing hand.
    if (source == null) source = new com.riiablo.engine.server.combat.WeaponAttackSource(
        attacker, null, activeAttackWeapon(entityId), false, false);
    boolean player = mPlayer.has(entityId);
    int baseRating = source.stat(Stat.tohit);
    if (player) {
      com.riiablo.save.CharData data = mPlayer.get(entityId).data;
      if (data != null && data.classId != null) {
        baseRating += 5 * (statInt(attacker, Stat.dexterity) - 7)
            + data.classId.entry().ToHitFactor;
      }
    } else baseRating += 5 * statInt(attacker, Stat.dexterity) + profile.toHitPercent;
    CombatSystem resolver = serverContext == null ? combatSystemResolver
        : new CombatSystem(NativeUnitRandom.unit(world, gameSeed(), entityId),
            NativeUnitRandom.unit(world, gameSeed(), targetId));
    return resolver.calculateWeaponSkillAttack(attacker, mAttributesWrapper.get(targetId).attrs,
        player, isPlayerEntity(targetId), source, profile, baseRating,
        stateList(entityId), stateList(targetId), isEntityMoving(targetId),
        nativeDifficultyContext(), isDemonTarget(targetId), isUndeadTarget(targetId),
        isIgnoreTargetDefenseAllowed(targetId));
  }

  private Armor.Entry equippedBoots(int entityId) {
    if (!mPlayer.has(entityId) || mPlayer.get(entityId).data == null) return null;
    Item item = mPlayer.get(entityId).data.getItems().getEquipped(BodyLoc.FEET);
    return item != null && item.base instanceof Armor.Entry
        ? (Armor.Entry) item.base : null;
  }

  private Item equippedClaw(int entityId, BodyLoc bodyLoc) {
    if (!mPlayer.has(entityId) || mPlayer.get(entityId).data == null) return null;
    Item item = mPlayer.get(entityId).data.getItems().getEquipped(bodyLoc);
    return item != null && item.type != null && item.type.is(Type.H2H) ? item : null;
  }

  private Item equippedFrenzyWeapon(int entityId, BodyLoc bodyLoc) {
    if (!mPlayer.has(entityId) || mPlayer.get(entityId).data == null) return null;
    Item item = mPlayer.get(entityId).data.getItems().getEquipped(bodyLoc);
    if (item == null || !(item.base instanceof Weapons.Entry) || item.type == null) return null;
    return item.type.is(Type.BOW) || item.type.is(Type.XBOW) ? null : item;
  }

  private void startWhirlwind(int entityId, int targetId, Vector2 targetVec) {
    Casting casting = mCasting.get(entityId);
    Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
    if (casting == null || skill == null || !mPosition.has(entityId)
        || !mVelocity.has(entityId) || !isAlive(entityId)) {
      rejectWhirlwind(entityId, "missing_runtime_data");
      return;
    }
    // A held skill can deliver another SkillStartEvent while the previous
    // native skill-move is still active.  SrvSt38 is an initializer, not a
    // per-frame retarget operation: restarting it resets the attack timer and
    // spin state, and the new target may already be in melee range, which used
    // to call rejectWhirlwind and tear down the active cast altogether.
    WhirlwindRuntime active = mWhirlwindRuntime.get(entityId);
    if (active != null && active.skillId == casting.skillId) {
      log.debug("[WHIRLWIND] phase=start_ignored entity={} skill={} target={} reason=already_active",
          entityId, casting.skillId, targetId);
      return;
    }
    if (targetId != Engine.INVALID_ENTITY && mPosition.has(targetId)
        && isInMeleeRange(entityId, targetId, 0)) {
      rejectWhirlwind(entityId, "target_in_melee_range");
      return;
    }

    Vector2 requested = targetId != Engine.INVALID_ENTITY && mPosition.has(targetId)
        ? mPosition.get(targetId).position : targetVec;
    Vector2 start = mPosition.get(entityId).position;
    Vector2 destination = new Vector2();
    int size = mSize.has(entityId) ? mSize.get(entityId).size : Size.INSIGNIFICANT;
    if (!WhirlwindSystem.resolveDestination(map, start, requested, size, destination)) {
      rejectWhirlwind(entityId, "invalid_straight_path");
      return;
    }

    if (mPathfind.has(entityId)) mPathfind.remove(entityId);
    if (mTarget.has(entityId)) mTarget.remove(entityId);
    int level = Math.max(1, skillLevel(entityId, casting.skillId));
    mWhirlwindRuntime.create(entityId).set(
        casting.skillId, level, destination, start);
    if (mUnitStates.has(entityId)) {
      UnitStates states = mUnitStates.get(entityId);
      if (states.stateList == null) states.init(world, entityId);
      UnitState state = states.stateList.addState(
          StateId.WHIRLWIND, 0, level, entityId);
      state.skillId = casting.skillId;
      state.needsSync = true;
    }
    Vector2 direction = new Vector2(destination).sub(start).nor();
    mVelocity.get(entityId).movementRunning = false;
    mVelocity.get(entityId).velocity.set(direction)
        .setLength(mVelocity.get(entityId).speed(false));
    if (mAngle.has(entityId)) mAngle.get(entityId).target.set(direction);
    log.info("[WHIRLWIND] phase=start entity={} skill={} level={} target={} "
            + "start=({}, {}) requested=({}, {}) destination=({}, {}) interval={}",
        entityId, casting.skillId, level, targetId,
        start.x, start.y, requested.x, requested.y, destination.x, destination.y,
        whirlwindAttackInterval(entityId));
  }

  private void startBerserk(int entityId, int targetId) {
    Casting casting = mCasting.get(entityId);
    Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
    if (casting == null || skill == null || skill.srvdofunc != 2
        || targetId == Engine.INVALID_ENTITY || !mPosition.has(entityId)
        || !mPosition.has(targetId) || !isAlive(entityId) || !isAlive(targetId)
        || !mAttributesWrapper.has(entityId) || !mAttributesWrapper.has(targetId)
        || mAttributesWrapper.get(entityId).attrs == null
        || mAttributesWrapper.get(targetId).attrs == null) {
      rejectBerserk(entityId, "invalid_target");
      return;
    }
    if (!canDamageRelation(
        entityId, targetId,
        mPlayer.has(entityId) || mMercenary.has(entityId) || mSummonedPet.has(entityId),
        mPlayer.has(targetId) || mMercenary.has(targetId) || mSummonedPet.has(targetId))) {
      rejectBerserk(entityId, "invalid_combat_relation");
      return;
    }
    if (!isInMeleeRange(entityId, targetId, mPlayer.has(entityId) ? 3 : 0)) {
      rejectBerserk(entityId, "target_out_of_melee_range");
      return;
    }
    int level = Math.max(1, skillLevel(entityId, casting.skillId));
    if (casting.weaponSkillPrepared || casting.weaponSkillProcessed) return;
    casting.weaponSkillCombat = rollWeaponSkill(entityId, targetId, skill, level, false);
    casting.weaponSkillTargetId = targetId;
    casting.weaponSkillPrepared = true;
    int duration = BarbarianSkills.getBerserkDuration(
        skill, level, name -> baseSkillLevel(entityId, name));
    if (mUnitStates.has(entityId)) {
      UnitStates states = mUnitStates.get(entityId);
      if (states.stateList == null) states.init(world, entityId);
      UnitState state = states.stateList.addState(
          StateId.BERSERK, duration, level, entityId);
      if (state != null) {
        state.skillId = casting.skillId;
        // D2MOO's berserk stat list contributes -100% defense while active.
        state.setNativeModifier(Stat.skill_armor_percent, -100);
        state.needsSync = true;
      }
    }
    log.info("[BERSERK] phase=start entity={} target={} level={} duration={} "
            + "damagePercent={} conversion={}",
        entityId, targetId, level, duration,
        BarbarianSkills.calculateBerserkDamageBonus(
            skill, level, name -> baseSkillLevel(entityId, name)),
        BarbarianSkills.getBerserkMagicConversion(
            skill, level, name -> baseSkillLevel(entityId, name)));
  }

  private void applyBarbarianStun(int attacker, int target, Skills.Entry skill, int level) {
    int duration = BarbarianSkills.getStunDuration(skill, level, name -> baseSkillLevel(attacker, name));
    if (duration <= 0) return;
    Monster monster = mMonster.get(target);
    int uniqueRoll = monster != null && MonsterRank.isUnique(monster.rank)
        ? NativeUnitRandom.unit(world, gameSeed(), attacker).nextInt(100) : 99;
    duration = BarbarianSkills.resolveWarCryStunDuration(
        monster, mPlayer.has(target), mMercenary.has(target), duration, uniqueRoll);
    if (duration <= 0) return;
    if (!mUnitStates.has(target)) mUnitStates.create(target).init(world, target);
    UnitState stun = mUnitStates.get(target).stateList.addState(StateId.STUNNED, duration, level, attacker);
    if (stun == null) return;
    // The native hit replaces the expiry even when the new stun is shorter.
    stun.duration = duration;
    stun.initialDuration = duration;
    stun.sourceEntityId = attacker;
    stun.skillId = skill.Id;
    stun.needsSync = true;
  }

  private boolean startBashKnockback(int attacker, int target) {
    Monster monster = mMonster.get(target);
    CofReference reference = mCofReference.get(target);
    CofManager manager = world.getSystem(CofManager.class);
    if (monster != null && monster.monstats2 != null && monster.monstats2.mMode != null
        && monster.monstats2.mMode.length > Engine.Monster.MODE_KNOCKBACK
        && monster.monstats2.mMode[Engine.Monster.MODE_GH]
        && monster.monstats2.mMode[Engine.Monster.MODE_KNOCKBACK]
        && reference != null && manager != null && pathfinder != null) {
      mCasting.remove(target);
      pathfinder.findNativeKnockbackServer(target, attacker, 5);
      mSequence.create(target).sequence(Engine.Monster.MODE_KNOCKBACK, Engine.Monster.MODE_GH).started = true;
      manager.setMode(target, Engine.Monster.MODE_KNOCKBACK, true);
      return true;
    }
    if (monster == null && mPosition.has(attacker) && mPosition.has(target)) {
      Vector2 source = mPosition.get(attacker).position;
      Vector2 victim = mPosition.get(target).position;
      StatusEffectApplier.forWorld(world).applyKnockback(attacker, target,
          source.x, source.y, victim.x, victim.y);
    }
    return false;
  }

  /** Native SrvSt32 setup for player Bash/Stun/Concentrate. */
  private void prepareBarbarianWeaponSkill(int entityId, int targetId) {
    Casting casting = mCasting.get(entityId);
    Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
    if (casting == null || !isBarbarianSrvDo002Skill(skill)
        || targetId == Engine.INVALID_ENTITY || !mPosition.has(entityId)
        || !mPosition.has(targetId) || !isAlive(entityId) || !isAlive(targetId)
        || !mAttributesWrapper.has(entityId) || !mAttributesWrapper.has(targetId)
        || mAttributesWrapper.get(entityId).attrs == null
        || mAttributesWrapper.get(targetId).attrs == null
        || !canDamageRelation(entityId, targetId,
            mPlayer.has(entityId) || mMercenary.has(entityId) || mSummonedPet.has(entityId),
            mPlayer.has(targetId) || mMercenary.has(targetId) || mSummonedPet.has(targetId))
        || !isInMeleeRangeAtTick(entityId, targetId, 0, casting.positionSnapshotTick)) {
      log.info("[BARBARIAN_MELEE] phase=start_reject source={} target={} reason=invalid_target",
          entityId, targetId);
      if (mCasting.has(entityId)) mCasting.remove(entityId);
      if (mSequence.has(entityId)) mSequence.remove(entityId);
      return;
    }
    if (casting.weaponSkillPrepared || casting.weaponSkillProcessed) return;
    int level = Math.max(1, skillLevel(entityId, casting.skillId));
    casting.weaponSkillCombat = rollWeaponSkill(entityId, targetId, skill, level, false);
    casting.weaponSkillTargetId = targetId;
    casting.weaponSkillPrepared = true;
    if (skill.Id == SkillId.CONCENTRATE && "concentrate".equalsIgnoreCase(skill.aurastate)) {
      UnitStates states = mUnitStates.create(entityId);
      if (states.stateList == null) states.init(world, entityId);
      UnitState state = states.stateList.addState(StateId.CONCENTRATE, 0, level, entityId);
      if (state != null) {
        state.skillId = skill.Id;
        String formula = skill.aurastatcalc == null || skill.aurastatcalc.length == 0
            ? null : skill.aurastatcalc[0];
        int defense = SkillFormula.evaluate(formula, skill, level,
            name -> baseSkillLevel(entityId, name));
        state.setNativeModifier(Stat.skill_armor_percent, defense);
        state.needsSync = true;
      }
    }
    log.info("[BARBARIAN_MELEE] phase=start source={} target={} skill={} level={} "
            + "damagePercent={} attackRating={} chance={} hit={}",
        entityId, targetId, skill.skill, level,
        com.riiablo.engine.server.combat.WeaponSkillAttackProfile.create(
            skill, level, name -> baseSkillLevel(entityId, name)).enhancedDamage,
        casting.weaponSkillCombat.attackRating, casting.weaponSkillCombat.hitChance,
        casting.weaponSkillCombat.hit);
  }

  private void clearConcentrate(int entityId) {
    StateList states = stateList(entityId);
    if (states != null) states.removeState(StateId.CONCENTRATE);
  }

  private static boolean isBarbarianSrvDo002Skill(Skills.Entry skill) {
    if (skill == null || skill.srvdofunc != 2) return false;
    return skill.Id == SkillId.BASH || skill.Id == SkillId.STUN
        || skill.Id == SkillId.CONCENTRATE;
  }

  private void rejectBerserk(int entityId, String reason) {
    if (mCasting.has(entityId)) mCasting.remove(entityId);
    if (mSequence.has(entityId)) mSequence.remove(entityId);
    log.info("[BERSERK] phase=start_reject entity={} reason={}", entityId, reason);
  }

  private void rejectWhirlwind(int entityId, String reason) {
    if (mWhirlwindRuntime.has(entityId)) mWhirlwindRuntime.remove(entityId);
    if (mCasting.has(entityId)) mCasting.remove(entityId);
    if (mSequence.has(entityId)) mSequence.remove(entityId);
    if (mVelocity.has(entityId)) mVelocity.get(entityId).velocity.setZero();
    log.info("[WHIRLWIND] phase=start_reject entity={} reason={}", entityId, reason);
  }

  /** One native SrvDo076 attack window; dual wielding resolves two hands. */
  void resolveWhirlwindPulse(int entityId, WhirlwindRuntime runtime) {
    resolveWhirlwindPulse(entityId, runtime, false);
  }

  void resolveWhirlwindPulse(int entityId, WhirlwindRuntime runtime, boolean initialWindow) {
    if (runtime == null || !mAttributesWrapper.has(entityId)) return;
    Skills.Entry skill = files().skills.get(runtime.skillId);
    if (skill == null) return;
    int count = !initialWindow && hasTwoWhirlwindWeapons(entityId) ? 2 : 1;
    for (int i = 0; i < count; i++) {
      int hand = runtime.handIndex++;
      int targetId = findNextWhirlwindTarget(entityId, runtime.previousTargetId);
      if (targetId == Engine.INVALID_ENTITY) {
        runtime.previousTargetId = Engine.INVALID_ENTITY;
        break;
      }
      runtime.previousTargetId = targetId;
      Item weapon = whirlwindWeapon(entityId, hand);
      int strike = ++runtime.strikeIndex;
      resolveWhirlwindStrike(entityId, targetId, skill, runtime.skillLevel, weapon, strike, hand);
    }
  }

  private void resolveWhirlwindStrike(
      int entityId, int targetId, Skills.Entry skill, int level,
      Item weapon, int strike, int hand) {
    if (!mAttributesWrapper.has(entityId) || !mAttributesWrapper.has(targetId)
        || !isAlive(entityId) || !isAlive(targetId)) return;
    Attributes attacker = mAttributesWrapper.get(entityId).attrs;
    Attributes defender = mAttributesWrapper.get(targetId).attrs;
    int[] damage = BarbarianSkills.calculateWhirlwindDamage(
        skill, level, attacker, weapon, name -> baseSkillLevel(entityId, name),
        stateList(entityId));
    int attackRating = BarbarianSkills.getWeaponMasteryAttackRating(
        skill, level, attacker, isPlayerEntity(entityId), weapon, stateList(entityId));
    CombatSystem.CombatResult combat = combatSystemResolver.calculatePrecomputedMeleeAttackWithContext(
        attacker, defender, isPlayerEntity(entityId), isPlayerEntity(targetId),
        damage[0], damage[1], attackRating,
        stateList(entityId), stateList(targetId), isEntityMoving(targetId),
        weaponMastery(entityId, weapon, false), nativeDifficultyContext());
    events.dispatch(MeleeAttackEvent.obtain(entityId, targetId, combat.hit, combat.blocked));
    if (!combat.hit) {
      log.info("[WHIRLWIND] phase=strike entity={} target={} strike={} hand={} "
              + "result=miss attackRating={} defense={} chance={} roll={}",
          entityId, targetId, strike, whirlwindHand(entityId, hand),
          combat.attackRating, combat.targetDefense, combat.hitChance, combat.hitRoll);
      return;
    }
    if (combat.blocked) {
      log.info("[WHIRLWIND] phase=strike entity={} target={} strike={} hand={} result=blocked",
          entityId, targetId, strike, whirlwindHand(entityId, hand));
      queueHitReaction(targetId, combat);
      return;
    }
    if (weapon != null) drainPlayerMeleeDurability(entityId, weapon, targetId);
    StatRef hp = defender.get(Stat.hitpoints, StatRef.obtain());
    if (hp == null || hp.asFixed() <= 0f) return;
    float before = hp.asFixed();
    DamageEvent event = DamageEvent.obtainMelee(entityId, targetId,
        Math.max(0f, combat.totalDamageHp()), combat.physicalDamageHp(), combat);
    DamageSettlement.prepare(world, event);
    float applied = Math.max(0f, event.damage);
    DamageSettlement.commit(world, event);
    if (hp.asFixed() < 0f) hp.set(0f);
    if (hp.asFixed() > 0f) queueHitReaction(targetId, false);
    applyCombatStates(entityId, targetId, combat);
    log.info("[WHIRLWIND] phase=strike entity={} target={} strike={} hand={} "
            + "weapon={} result=hit damage={} hp={} -> {} chance={}",
        entityId, targetId, strike, whirlwindHand(entityId, hand),
        weapon != null ? weapon.code : "unarmed", applied, before, hp.asFixed(),
        combat.hitChance);
    if (hp.asFixed() <= 0f) DamageSettlement.finishDeath(world, event);
  }

  int whirlwindAttackInterval(int entityId) {
    WhirlwindRuntime runtime = mWhirlwindRuntime.get(entityId);
    Item weapon = runtime != null ? whirlwindWeapon(entityId, runtime.handIndex)
        : whirlwindPrimaryWeapon(entityId);
    if (weapon == null) return 10;
    int nativeAttackSpeed = 45;
    com.riiablo.codec.D2 animations = serverContext != null ? serverContext.animations() : Riiablo.anim;
    if (animations != null && mCofReference.has(entityId)) {
      CofReference cof = mCofReference.get(entityId);
      com.riiablo.codec.D2.Entry anim = animations.getEntry(
          cof.token + "A1" + Engine.getWClass(cof.wclass));
      if (anim != null && anim.framesPerDir > 0 && anim.speed > 0) {
        int baseAttackRate = weapon.base instanceof Weapons.Entry
            ? -((Weapons.Entry) weapon.base).speed : 0;
        int attackRate = 100
            + itemStatInt(weapon, Stat.attackrate, baseAttackRate)
            + itemStatInt(weapon, Stat.item_fasterattackrate, 0);
        int scaledAnimSpeed = Math.max(1, anim.speed * Math.max(1, attackRate) / 100);
        nativeAttackSpeed = Math.max(1, (anim.framesPerDir << 8) / scaledAnimSpeed);
      }
    }
    return BarbarianSkills.getWhirlwindAttackInterval(nativeAttackSpeed);
  }

  private int findNextWhirlwindTarget(int sourceId, int previousTargetId) {
    if (!mPosition.has(sourceId)) return Engine.INVALID_ENTITY;
    Vector2 source = mPosition.get(sourceId).position;
    int next = Engine.INVALID_ENTITY;
    int wrapped = Engine.INVALID_ENTITY;
    IntBag entities = world.getAspectSubscriptionManager()
        .get(Aspect.all(Position.class, AttributesWrapper.class)).getEntities();
    int[] ids = entities.getData();
    for (int i = 0, size = entities.size(); i < size; i++) {
      int candidate = ids[i];
      if (candidate == sourceId || !isAlive(candidate)
          || source.dst2(mPosition.get(candidate).position) > 25f
          || !isValidFrenzyTarget(sourceId, candidate)) continue;
      if (candidate > previousTargetId) {
        if (next == Engine.INVALID_ENTITY || candidate < next) next = candidate;
      } else if (wrapped == Engine.INVALID_ENTITY || candidate < wrapped) {
        wrapped = candidate;
      }
    }
    if (next != Engine.INVALID_ENTITY) return next;
    if (wrapped != Engine.INVALID_ENTITY) return wrapped;
    return Engine.INVALID_ENTITY;
  }

  private Item whirlwindPrimaryWeapon(int entityId) {
    Item right = equippedWhirlwindWeapon(entityId, BodyLoc.RARM);
    return right != null ? right : equippedWhirlwindWeapon(entityId, BodyLoc.LARM);
  }

  private Item equippedWhirlwindWeapon(int entityId, BodyLoc slot) {
    Item item = equippedFrenzyWeapon(entityId, slot);
    return item != null && (item.flags & (Item.ITEMFLAG_BROKEN | Item.ITEMFLAG__DISABLED)) == 0
        ? item : null;
  }

  private boolean hasTwoWhirlwindWeapons(int entityId) {
    return equippedWhirlwindWeapon(entityId, BodyLoc.RARM) != null
        && equippedWhirlwindWeapon(entityId, BodyLoc.LARM) != null;
  }

  private Item whirlwindWeapon(int entityId, int strikeIndex) {
    Item right = equippedWhirlwindWeapon(entityId, BodyLoc.RARM);
    Item left = equippedWhirlwindWeapon(entityId, BodyLoc.LARM);
    if (right != null && left != null) return (strikeIndex & 1) == 0 ? right : left;
    return right != null ? right : left;
  }

  private String whirlwindHand(int entityId, int strikeIndex) {
    if (!hasTwoWhirlwindWeapons(entityId)) return "primary";
    return (strikeIndex & 1) == 0 ? "right" : "left";
  }

  private static int itemStatInt(Item item, short stat, int fallback) {
    if (item == null || item.attrs == null) return fallback;
    StatRef ref = item.attrs.get(stat, StatRef.obtain());
    if (ref == null) ref = item.attrs.base().get(stat, StatRef.obtain());
    return ref == null ? fallback : ref.asInt();
  }

  private boolean hasTwoFrenzyWeapons(int entityId) {
    return equippedFrenzyWeapon(entityId, BodyLoc.RARM) != null
        && equippedFrenzyWeapon(entityId, BodyLoc.LARM) != null;
  }

  private Item frenzyWeapon(int entityId, int strikeIndex) {
    if (!mPlayer.has(entityId)) return null;
    return equippedFrenzyWeapon(entityId,
        (strikeIndex & 1) == 0 ? BodyLoc.RARM : BodyLoc.LARM);
  }

  private void drainPlayerMeleeDurability(int attackerId, Item weapon, int targetId) {
    if (mPlayer.has(attackerId) && mPlayer.get(attackerId).data != null
        && itemDurabilityManagerResolver.drainWeaponDurability(weapon, true)) {
      mPlayer.get(attackerId).data.getItems().updateStats();
    }
    if (mPlayer.has(targetId) && mPlayer.get(targetId).data != null) {
      ItemData items = mPlayer.get(targetId).data.getItems();
      if (itemDurabilityManagerResolver.drainArmorDurability(items) != null) {
        items.updateStats();
      }
    }
  }

  /** Player-only shared SUNITDMG_DrainItemDurability boundary. */
  private void drainSharedMeleeDurability(int attackerId, Item weapon, int targetId) {
    drainPlayerMeleeDurability(attackerId, weapon, targetId);
  }

  boolean selectLeapAttackLandingTarget(int entityId) {
    Casting casting = mCasting.get(entityId);
    if (casting == null || casting.skillId != SkillId.LEAP_ATTACK) return false;
    int target = casting.targetId;
    if (target != Engine.INVALID_ENTITY && isAlive(target)
        && mPosition.has(target) && isValidFrenzyTarget(entityId, target)) return true;
    // SrvDo078 searches melee range + 4 around the landing point if the
    // original target is unavailable.
    casting.targetId = findNextMeleeSearchTarget(entityId, Engine.INVALID_ENTITY);
    return casting.targetId != Engine.INVALID_ENTITY;
  }

  /** D2MOO sub_6FD107F0: next GUID in melee+4 range, wrapping to the first. */
  private int findNextFrenzyTarget(int sourceId, int previousTargetId) {
    return findNextMeleeSearchTarget(sourceId, previousTargetId);
  }

  private int findNextMeleeSearchTarget(int sourceId, int previousTargetId) {
    if (!mPosition.has(sourceId)) return Engine.INVALID_ENTITY;
    Vector2 source = mPosition.get(sourceId).position;
    float range = getMeleeRange(sourceId) + 4f;
    float range2 = range * range;
    int next = Engine.INVALID_ENTITY;
    int wrapped = Engine.INVALID_ENTITY;
    IntBag entities = world.getAspectSubscriptionManager()
        .get(Aspect.all(Position.class, AttributesWrapper.class)).getEntities();
    int[] ids = entities.getData();
    for (int i = 0, size = entities.size(); i < size; i++) {
      int candidate = ids[i];
      if (candidate == sourceId || !isAlive(candidate)
          || source.dst2(mPosition.get(candidate).position) > range2
          || !isValidFrenzyTarget(sourceId, candidate)) continue;
      if (candidate > previousTargetId) {
        if (next == Engine.INVALID_ENTITY || candidate < next) next = candidate;
      } else if (wrapped == Engine.INVALID_ENTITY || candidate < wrapped) {
        wrapped = candidate;
      }
    }
    return next != Engine.INVALID_ENTITY ? next : wrapped;
  }

  private boolean isValidFrenzyTarget(int sourceId, int targetId) {
    NativeUnitFlags flags = mNativeUnitFlags.get(targetId);
    if (flags != null && !NativeTargeting.isValidCombatTarget(flags)) return false;
    boolean sourcePlayerAligned = mPlayer.has(sourceId) || mMercenary.has(sourceId)
        || mSummonedPet.has(sourceId);
    boolean targetPlayerAligned = mPlayer.has(targetId) || mMercenary.has(targetId)
        || mSummonedPet.has(targetId);
    return canDamageRelation(sourceId, targetId, sourcePlayerAligned, targetPlayerAligned);
  }

  private Item dragonClawWeapon(int entityId, int strikeIndex) {
    Item right = equippedClaw(entityId, BodyLoc.RARM);
    Item left = equippedClaw(entityId, BodyLoc.LARM);
    if (strikeIndex <= 0) return right != null ? right : left;
    return left != null ? left : right;
  }

  private boolean shouldDragonTalonKnockback(
      int attackerId, Skills.Entry skill, int skillLevel, int targetId) {
    boolean playerOrHireling = mPlayer.has(targetId) || mMercenary.has(targetId);
    Monster monster = mMonster.get(targetId);
    boolean boss = monster != null && (monster.rank == MonsterRank.BOSS
        || monster.monstats != null && (monster.monstats.boss || monster.monstats.primeevil));
    boolean unique = monster != null && MonsterRank.isUnique(monster.rank);
    int chance = AssassinSkills.dragonTalonKnockbackChance(
        skill, skillLevel, playerOrHireling, boss, unique);
    // Knockback belongs to the attacker's native unit stream. Using the
    // Actioneer stream made this result depend on unrelated combat actions.
    boolean applied = chance > 0
        && NativeUnitRandom.unit(world, gameSeed(), attackerId).nextInt(100) < chance;
    log.info("[ASSASSIN_DRAGON_TALON] phase=knockback_roll target={} class={} chance={} applied={}",
        targetId, playerOrHireling ? "player_or_hireling" : boss ? "boss" : unique ? "unique" : "normal",
        chance, applied);
    return applied;
  }

  /** Collision-clamped authoritative displacement for Dragon Talon's final kick. */
  private boolean applyDragonTalonKnockback(int attackerId, int targetId) {
    if (!mPosition.has(attackerId) || !mPosition.has(targetId)) return false;
    Vector2 attacker = mPosition.get(attackerId).position;
    Vector2 target = mPosition.get(targetId).position;
    Vector2 direction = new Vector2(target).sub(attacker);
    if (direction.isZero(0.0001f)) return false;
    direction.nor();
    Vector2 destination = new Vector2();
    boolean found = false;
    for (float distance = StatusEffectApplier.KNOCKBACK_DISTANCE;
         distance >= 0.5f; distance -= 0.5f) {
      destination.set(target).mulAdd(direction, distance);
      int flags = map != null ? map.flags(destination) : 0;
      if ((flags & DT1.Tile.FLAG_BLOCK_WALK) == 0) {
        found = true;
        break;
      }
    }
    if (!found) {
      log.info("[ASSASSIN_DRAGON_TALON] phase=knockback_blocked source={} target={}",
          attackerId, targetId);
      return false;
    }
    target.set(destination);
    if (mPathfind.has(targetId)) mPathfind.remove(targetId);
    if (mVelocity.has(targetId)) mVelocity.get(targetId).velocity.setZero();
    Box2DBody body = mBox2DBody.get(targetId);
    if (body != null && body.body != null) body.body.setTransform(destination, 0);
    log.info("[ASSASSIN_DRAGON_TALON] phase=knockback source={} target={} destination=({}, {})",
        attackerId, targetId, destination.x, destination.y);
    return true;
  }

  private Item getThrowableWeapon(int entityId) {
    if (mPlayer.has(entityId) && mPlayer.get(entityId).data != null) {
      return mPlayer.get(entityId).data.getItems().getEquippedThrowableWeapon();
    }
    // Legacy local tests may construct a player without the Player component.
    com.riiablo.save.CharData character = serverContext != null
        ? serverContext.character() : Riiablo.charData;
    return character == null ? null : character.getItems().getEquippedThrowableWeapon();
  }

  private static boolean hasPositiveQuantity(Item item) {
    if (item == null || item.attrs == null) return false;
    StatRef quantity = item.attrs.base().get(Stat.quantity, StatRef.obtain());
    return quantity != null && quantity.asInt() > 0;
  }

  private boolean isPlayerRangedNormalAttack(int entityId) {
    if (!mPlayer.has(entityId) || mPlayer.get(entityId).data == null) return false;
    Item weapon = mPlayer.get(entityId).data.getItems().getEquipped(BodyLoc.RARM);
    if (weapon == null) weapon = mPlayer.get(entityId).data.getItems().getEquipped(BodyLoc.LARM);
    return weapon != null && weapon.type != null
        && (weapon.type.is(Type.BOW) || weapon.type.is(Type.XBOW));
  }

  static boolean requiresNormalMeleeCastRange(
      int skillId, int targetId, boolean player, boolean rangedNormalAttack) {
    return player && skillId == SkillCodes.attack
        && targetId != Engine.INVALID_ENTITY && !rangedNormalAttack;
  }

  private static boolean isLightningStrikeSkill(Skills.Entry skill) {
    return skill != null
        && (skill.Id == SkillId.LIGHTNING_STRIKE
            || "Lightning Strike".equalsIgnoreCase(skill.skill));
  }

  private static int statInt(Attributes attrs, short stat) {
    if (attrs == null) return 0;
    StatRef ref = attrs.get(stat, StatRef.obtain());
    return ref == null ? 0 : ref.asInt();
  }

  /** Returns the authoritative runtime states for combat modifiers. */
  private com.riiablo.engine.server.state.StateList stateList(int entityId) {
    if (!mUnitStates.has(entityId)) return null;
    UnitStates states = mUnitStates.get(entityId);
    return states != null ? states.stateList : null;
  }

  private StateList.WeaponMasteryBonus weaponMastery(
      int entityId, Item weapon, boolean throwingAttack) {
    StateList states = stateList(entityId);
    if (states == null || weapon == null) return null;
    StateList.WeaponMasteryBonus mastery = states.getWeaponMastery(
        weapon, throwingAttack, new StateList.WeaponMasteryBonus());
    return mastery.isEmpty() ? null : mastery;
  }

  /** Resolves the concrete hand whose weapon supplies this melee packet. */
  private Item activeAttackWeapon(int entityId) {
    if (!mPlayer.has(entityId) || mPlayer.get(entityId).data == null) return null;
    ItemData items = mPlayer.get(entityId).data.getItems();
    int skillId = mCasting.has(entityId) ? mCasting.get(entityId).skillId : SkillCodes.attack;
    BodyLoc preferred = skillId == SkillCodes.left_hand_swing
        || skillId == SkillCodes.left_hand_throw ? BodyLoc.LARM : BodyLoc.RARM;
    Item weapon = items.getEquipped(preferred);
    if (!items.isActive(weapon)) weapon = null;
    if (weapon == null) {
      BodyLoc alternate = preferred == BodyLoc.RARM ? BodyLoc.LARM : BodyLoc.RARM;
      weapon = items.getEquipped(alternate);
      if (!items.isActive(weapon)) weapon = null;
    }
    return weapon != null && weapon.base instanceof Weapons.Entry ? weapon : null;
  }

  private boolean isEntityMoving(int entityId) {
    return mVelocity.has(entityId) && !mVelocity.get(entityId).velocity.isZero(0.0001f);
  }

  /** Compatibility entry used by existing skill tests. */
  static boolean blockReactionMayInterrupt(Skills.Entry skill) {
    return HitReactionResolver.blockMayInterrupt(skill);
  }

  void queueHitReaction(int victimId, CombatSystem.CombatResult combat) {
    HitReactionResolver.queue(world, files(), victimId, combat, HitReactionResolver.Source.MELEE);
  }

  private void queueHitReaction(int victimId, boolean blocked) {
    HitReactionResolver.queue(world, files(), victimId, blocked, HitReactionResolver.Source.MELEE);
  }

  private void applyCombatStates(int attackerId, int targetId,
      CombatSystem.CombatResult combat) {
    com.riiablo.engine.server.combat.NativeOpenWoundsApplier.apply(
        world, attackerId, targetId, false, gameSeed());
    if (!mUnitStates.has(targetId)) return;
    if (combat.poisonDuration > 0
        && (combat.poisonDamagePerFrame > 0f
            || combat.elementalDamage[CombatSystem.DAMAGE_POISON] > 0)) {
      // Item poison stats are stored as total damage over poisonlength frames,
      // while skill poison records already carry an 8.8 rate.  Never feed the
      // item's total packet directly to the per-frame state payload.
      float poisonPerFrame = combat.poisonDamagePerFrame > 0f
          ? combat.poisonDamagePerFrame
          : CombatSystem.totalPoisonToPerFrame(
              combat.elementalDamage[CombatSystem.DAMAGE_POISON],
              combat.poisonDuration, combat.elementalScale);
      StatusEffectApplier.forWorld(world).applyPoison(targetId,
          poisonPerFrame,
          combat.poisonDuration, attackerId);
    }
    if (combat.coldDuration > 0
        && (combat.nativeElementalSettlement
            || combat.elementalDamage[CombatSystem.DAMAGE_COLD] > 0)) {
      StatusEffectApplier.forWorld(world).applyCold(targetId, combat.coldDuration, attackerId);
    }
  }

  /** D2MOO sub_6FCF5680/sub_6FCF5BC0 progressive preparation for precomputed
   * player profiles only: these mutable packets retain whole-HP channels. */
  private void applyAssassinProgressiveDamage(int sourceId, int targetId,
      AssassinSkills.ProgressiveRelease release, CombatSystem.CombatResult combat,
      Attributes defender, com.riiablo.engine.server.state.StateList defenderStates) {
    if (release == null || combat == null) return;
    if (release.tigerDamagePercent > 0 && combat.physicalDamage > 0) {
      int extra = combat.physicalDamage * release.tigerDamagePercent / 100;
      combat.physicalDamage += Math.max(0, extra);
    }

    int converted = 0;
    if (release.fireConversionPercent > 0 && combat.physicalDamage > 0) {
      converted = Math.min(combat.physicalDamage,
          combat.physicalDamage * release.fireConversionPercent / 100);
      combat.physicalDamage -= converted;
    }
    int rawFire = converted + AssassinSkills.rollFireDamage(release);
    addProgressiveElementalDamage(sourceId, targetId, combat, defender, defenderStates,
        CombatSystem.DAMAGE_FIRE, rawFire);

    int rawLightning = AssassinSkills.rollLightningDamage(release);
    addProgressiveElementalDamage(sourceId, targetId, combat, defender, defenderStates,
        CombatSystem.DAMAGE_LIGHTNING, rawLightning);

    int rawCold = AssassinSkills.rollColdDamage(release);
    int coldBefore = combat.elementalDamage[CombatSystem.DAMAGE_COLD];
    addProgressiveElementalDamage(sourceId, targetId, combat, defender, defenderStates,
        CombatSystem.DAMAGE_COLD, rawCold);
    if (combat.elementalDamage[CombatSystem.DAMAGE_COLD] > coldBefore)
      combat.coldDuration = Math.max(combat.coldDuration, release.coldLength);

    combat.totalDamage = combat.physicalDamage;
    for (int i = 1; i < CombatSystem.DAMAGE_TYPE_COUNT; i++) {
      if (i != CombatSystem.DAMAGE_POISON || combat.poisonDuration <= 0) {
        combat.totalDamage += combat.elementalDamage[i];
      }
    }
  }

  private void addProgressiveElementalDamage(int sourceId, int targetId,
      CombatSystem.CombatResult combat, Attributes defender, StateList defenderStates,
      int damageType, int rawDamage) {
    if (rawDamage <= 0) return;
    CombatSystem.CombatResult elemental = combatSystemResolver.calculateFixedElementalDamage(
        defender, isPlayerEntity(targetId), isPlayerEntity(sourceId), damageType,
        rawDamage, 0, defenderStates, nativeDifficultyContext());
    combat.elementalDamage[damageType] += elemental.elementalDamage[damageType];
    combat.absorbedLife += elemental.absorbedLife;
  }

  private void applyAssassinProgressiveStageEffects(int sourceId, int primaryTargetId,
      AssassinSkills.ProgressiveRelease release, Attributes sourceAttrs) {
    applyFistsOfFireStageEffects(sourceId, primaryTargetId, release, sourceAttrs);
    applyClawsOfThunderStageEffects(sourceId, primaryTargetId, release, sourceAttrs);
    applyBladesOfIceStageEffects(sourceId, primaryTargetId, release, sourceAttrs);
    applyPhoenixStrikeStageEffect(sourceId, primaryTargetId, release, sourceAttrs);
  }

  /**
   * D2MOO SrvDo038/SrvDo039. Fists of Fire has PrgStack enabled, therefore
   * charge three releases both the charge-two blast and charge-three field.
   */
  private void applyFistsOfFireStageEffects(int sourceId, int primaryTargetId,
      AssassinSkills.ProgressiveRelease release, Attributes sourceAttrs) {
    if (release == null || release.fireCharges < 2 || !mPosition.has(primaryTargetId)) return;
    Vector2 origin = mPosition.get(primaryTargetId).position;
    applyFistsOfFireArea(sourceId, primaryTargetId, origin, release, sourceAttrs);
    if (release.fireCharges >= 3) {
      createFistsOfFireField(sourceId, origin, release, sourceAttrs);
    }
  }

  /** Applies one rolled physical/elemental record to every valid nearby enemy. */
  private void applyFistsOfFireArea(int sourceId, int primaryTargetId, Vector2 origin,
      AssassinSkills.ProgressiveRelease release, Attributes sourceAttrs) {
    int range = Math.max(0, release.fireAreaRange);
    if (range <= 0) return;
    int sourceMin = statInt(sourceAttrs, Stat.mindamage);
    int sourceMax = Math.max(sourceMin, statInt(sourceAttrs, Stat.maxdamage));
    int physicalMin = release.firePhysicalMinDamage
        + sourceMin * release.fireSourceDamageScale / 128;
    int physicalMax = release.firePhysicalMaxDamage
        + sourceMax * release.fireSourceDamageScale / 128;
    int rawPhysical = rollRange(physicalMin, physicalMax);
    int rawFire = rollRange(release.fireMinDamage, release.fireMaxDamage);
    if (rawPhysical <= 0 && rawFire <= 0) return;

    IntBag entities = world.getAspectSubscriptionManager()
        .get(Aspect.all(Position.class, AttributesWrapper.class)).getEntities();
    int[] ids = entities.getData();
    int affected = 0;
    for (int i = 0, size = entities.size(); i < size; i++) {
      int targetId = ids[i];
      if (targetId == sourceId) continue;
      if (!isValidFistsTarget(sourceId, targetId)) continue;
      if (mPosition.get(targetId).position.dst2(origin) > range * range) continue;
      Attributes targetAttrs = mAttributesWrapper.get(targetId).attrs;
      int physical = scalePvpPhysical(
          resistedDamage(rawPhysical, targetAttrs, stateList(targetId),
              Stat.damageresist, -1), sourceId, targetId);
      CombatSystem.CombatResult fireResult = combatSystemResolver.calculateFixedElementalDamage(
          targetAttrs, isPlayerEntity(targetId), isPlayerEntity(sourceId),
          CombatSystem.DAMAGE_FIRE, rawFire, 0, stateList(targetId), nativeDifficultyContext());
      int fire = fireResult.elementalDamage[CombatSystem.DAMAGE_FIRE];
      float damage = physical + fire;
      if (damage <= 0f && fireResult.absorbedLife <= 0) continue;
      DamageEvent event = DamageEvent.obtain(sourceId, targetId, damage);
      event.withElementalDamage(fireResult, 1f);
      DamageSettlement.prepare(world, event);
      float applied = Math.max(0f, event.damage);
      StatRef hp = targetAttrs.get(Stat.hitpoints, StatRef.obtain());
      if (hp == null || applied <= 0f) continue;
      DamageSettlement.commit(world, event);
      if (hp.asFixed() <= 0f) {
        hp.set(0f);
        // The caller owns the primary finishing target's single DeathEvent.
        if (targetId != primaryTargetId) {
          DamageSettlement.finishDeath(world, event);
        }
      }
      affected++;
      log.info("[ASSASSIN_FISTS] phase=stage2_area source={} primary={} target={} "
              + "range={} physical={} fire={} applied={}",
          sourceId, primaryTargetId, targetId, range, physical, fire, applied);
    }
    log.info("[ASSASSIN_FISTS] phase=stage2_complete source={} primary={} range={} "
            + "rawPhysical={} rawFire={} affected={}",
        sourceId, primaryTargetId, range, rawPhysical, rawFire, affected);
  }

  /** Creates the charge-three random fire field as server-owned missile entities. */
  private void createFistsOfFireField(int sourceId, Vector2 origin,
      AssassinSkills.ProgressiveRelease release, Attributes sourceAttrs) {
    int range = Math.max(0, release.fireFieldRange);
    if (range <= 0 || release.fireStageMissile == null
        || release.fireStageMissile.isEmpty()) return;
    Missiles.Entry row = files().Missiles.get(release.fireStageMissile);
    Skills.Entry skill = files().skills.get(release.fireSkillId);
    if (row == null || skill == null) {
      log.warn("[ASSASSIN_FISTS] phase=stage3_reject source={} missile={} reason=missing_data",
          sourceId, release.fireStageMissile);
      return;
    }

    int seed = assassinProgressiveSeeds.get(sourceId,
        gameSeed() ^ sourceId * 0x45D9F3B ^ release.fireSkillId * 31);
    NativeRng rng = new NativeRng(seed);
    int area = range * range;
    int created = 0;
    for (int i = 0; i < area; i++) {
      int dx = range - rng.nextInt(2 * range);
      int dy = range - rng.nextInt(2 * range);
      if (dx * dx + dy * dy > area) continue;
      Vector2 position = new Vector2(origin.x + dx, origin.y + dy);
      // D2MOO checks that the coordinate resolves to an active room. Empty
      // maps used by isolated tests have no act and intentionally skip this.
      if (map != null && map.getAct() >= 0) {
        Map.Zone zone = map.getZone(position);
        if (zone == null || zone.findRoomEx(position.x, position.y) == null) continue;
      }
      int missileId = factory.createMissile(row, Vector2.X, position, sourceId);
      if (missileId == Engine.INVALID_ENTITY || !mMissile.has(missileId)) continue;
      com.riiablo.engine.server.component.Missile projectile = mMissile.get(missileId);
      MissileDamageResolver.initializeSkillArea(
          projectile, skill, sourceAttrs, release.fireSkillLevel);
      // Vel=0 basic missiles still advance their native frame lifetime. Mark
      // them persistent so the ECS expires them after Range frames; retaining
      // hitTargets for that whole lifetime matches NextHit=false semantics.
      projectile.persistent = true;
      projectile.remainingFrames = Math.max(1, row.Range);
      projectile.tickInterval = projectile.remainingFrames + 1;
      created++;
    }
    assassinProgressiveSeeds.put(sourceId, rng.state());
    log.info("[ASSASSIN_FISTS] phase=stage3_field source={} skill={} missile={} "
            + "range={} attempts={} created={} seed={}",
        sourceId, release.fireSkillId, release.fireStageMissile,
        range, area, created, rng.state());
  }

  /** D2MOO SrvDo036/SrvDo037 stacked Claws of Thunder missile stages. */
  private void applyClawsOfThunderStageEffects(int sourceId, int primaryTargetId,
      AssassinSkills.ProgressiveRelease release, Attributes sourceAttrs) {
    if (release == null || release.lightningCharges < 2
        || !mPosition.has(primaryTargetId)) return;
    Vector2 origin = mPosition.get(primaryTargetId).position;
    int novaCount = createClawsNova(
        sourceId, origin, release, sourceAttrs);
    int boltCount = release.lightningCharges >= 3
        ? createClawsChargedBolts(sourceId, origin, release, sourceAttrs) : 0;
    log.info("[ASSASSIN_CLAWS] phase=release source={} primary={} charges={} "
            + "nova={} chargedBolts={}",
        sourceId, primaryTargetId, release.lightningCharges, novaCount, boltCount);
  }

  /** Native sub_6FD14170 emits all 64 quantized radial nova paths. */
  private int createClawsNova(int sourceId, Vector2 origin,
      AssassinSkills.ProgressiveRelease release, Attributes sourceAttrs) {
    if (release.lightningNovaMissile == null || release.lightningNovaMissile.isEmpty()) return 0;
    Missiles.Entry row = files().Missiles.get(release.lightningNovaMissile);
    Skills.Entry skill = files().skills.get(release.lightningSkillId);
    if (row == null || skill == null) {
      log.warn("[ASSASSIN_CLAWS] phase=stage2_reject source={} missile={} reason=missing_data",
          sourceId, release.lightningNovaMissile);
      return 0;
    }
    IntSet sharedHits = new IntSet();
    int velocity = row.Vel + Math.max(0,
        SkillFormula.evaluate(skill.calc1, skill, release.lightningSkillLevel));
    int created = 0;
    for (int i = 0; i < 64; i++) {
      Vector2 direction = clawsRadialDirection(i, new Vector2());
      int missileId = factory.createMissile(row, direction, origin, sourceId);
      if (missileId == Engine.INVALID_ENTITY || !mMissile.has(missileId)) continue;
      com.riiablo.engine.server.component.Missile projectile = mMissile.get(missileId);
      projectile.shareHitTargets(sharedHits);
      MissileDamageResolver.initializeSkill(
          projectile, skill, sourceAttrs, release.lightningSkillLevel);
      if (velocity > 0 && mVelocity.has(missileId)) {
        mVelocity.get(missileId).velocity.set(direction).setLength(velocity);
      }
      created++;
    }
    log.info("[ASSASSIN_CLAWS] phase=stage2_nova source={} skill={} missile={} "
            + "requested=64 created={} velocity={}",
        sourceId, release.lightningSkillId, release.lightningNovaMissile,
        created, velocity);
    return created;
  }

  /** Native sub_6FCF6600 emits every PrgCalc3-th path with charged-bolt motion. */
  private int createClawsChargedBolts(int sourceId, Vector2 origin,
      AssassinSkills.ProgressiveRelease release, Attributes sourceAttrs) {
    if (release.lightningBoltMissile == null || release.lightningBoltMissile.isEmpty()) return 0;
    Missiles.Entry row = files().Missiles.get(release.lightningBoltMissile);
    Skills.Entry skill = files().skills.get(release.lightningSkillId);
    if (row == null || skill == null) {
      log.warn("[ASSASSIN_CLAWS] phase=stage3_reject source={} missile={} reason=missing_data",
          sourceId, release.lightningBoltMissile);
      return 0;
    }
    int step = Math.max(1, Math.min(64, release.lightningBoltStep));
    int seed = assassinProgressiveSeeds.get(sourceId,
        gameSeed() ^ sourceId * 0x45D9F3B ^ release.lightningSkillId * 31);
    NativeRng rng = new NativeRng(seed);
    int created = 0;
    for (int i = 0; i < 64; i += step) {
      Vector2 direction = clawsRadialDirection(i, new Vector2());
      int missileId = factory.createMissile(row, direction, origin, sourceId);
      if (missileId == Engine.INVALID_ENTITY || !mMissile.has(missileId)) continue;
      com.riiablo.engine.server.component.Missile projectile = mMissile.get(missileId);
      int seedLow = rng.nextInt();
      long rolled = AssassinTrapSystem.chargedBoltRoll(seedLow, 666);
      projectile.chargedBoltPath = true;
      projectile.chargedBoltMainDirection =
          AssassinTrapSystem.chargedBoltMainDirection(direction);
      projectile.chargedBoltSeedLow = (int) rolled;
      projectile.chargedBoltSeedHigh = (int) (rolled >>> 32);
      projectile.chargedBoltNextTurnDistance = 2f;
      projectile.nativeLifetimeFrames =
          com.riiablo.engine.server.component.Missile.clawsOfThunderLifetimeFrames(
              row, release.lightningSkillLevel);
      projectile.range = Math.min(77f, Math.max(1f, projectile.range));
      MissileDamageResolver.initializeSkill(
          projectile, skill, sourceAttrs, release.lightningSkillLevel);
      created++;
    }
    assassinProgressiveSeeds.put(sourceId, rng.state());
    log.info("[ASSASSIN_CLAWS] phase=stage3_bolts source={} skill={} missile={} "
            + "step={} requested={} created={} seed={}",
        sourceId, release.lightningSkillId, release.lightningBoltMissile,
        step, (64 + step - 1) / step, created, rng.state());
    return created;
  }

  /** Unit vector corresponding to D2MOO's 64-entry radius-30 offset table. */
  static Vector2 clawsRadialDirection(int index, Vector2 out) {
    float radians = MathUtils.PI2 * (index & 63) / 64f;
    // Native table entries are trunc(30*cos/sin), not ideal continuous angles.
    int x = (int) (30f * MathUtils.cos(radians));
    int y = (int) (30f * MathUtils.sin(radians));
    return out.set(x, y).nor();
  }

  /** D2MOO SrvDo038/SrvDo039 stacked Blades of Ice release stages. */
  private void applyBladesOfIceStageEffects(int sourceId, int primaryTargetId,
      AssassinSkills.ProgressiveRelease release, Attributes sourceAttrs) {
    if (release == null || release.coldCharges <= 0 || !mPosition.has(primaryTargetId)) return;
    if (release.coldCharges < 2) return;
    Vector2 origin = mPosition.get(primaryTargetId).position;
    applyBladesOfIceArea(sourceId, primaryTargetId, origin, release, sourceAttrs);
    int cubes = release.coldCharges >= 3
        ? createBladesOfIceCubes(sourceId, origin, release, sourceAttrs) : 0;
    log.info("[ASSASSIN_BLADES] phase=release source={} primary={} charges={} cubes={}",
        sourceId, primaryTargetId, release.coldCharges, cubes);
  }

  /** Native SrvDo038 rolls one physical/cold record shared by all targets in range. */
  private void applyBladesOfIceArea(int sourceId, int primaryTargetId, Vector2 origin,
      AssassinSkills.ProgressiveRelease release, Attributes sourceAttrs) {
    int range = Math.max(0, release.coldAreaRange);
    if (range <= 0) return;
    int sourceMin = statInt(sourceAttrs, Stat.mindamage);
    int sourceMax = Math.max(sourceMin, statInt(sourceAttrs, Stat.maxdamage));
    int rawPhysical = rollRange(
        release.coldPhysicalMinDamage + sourceMin * release.coldSourceDamageScale / 128,
        release.coldPhysicalMaxDamage + sourceMax * release.coldSourceDamageScale / 128);
    int rawCold = rollRange(release.coldMinDamage, release.coldMaxDamage);
    if (rawPhysical <= 0 && rawCold <= 0) return;

    IntBag entities = world.getAspectSubscriptionManager()
        .get(Aspect.all(Position.class, AttributesWrapper.class)).getEntities();
    int[] ids = entities.getData();
    int affected = 0;
    for (int i = 0, size = entities.size(); i < size; i++) {
      int targetId = ids[i];
      if (targetId == sourceId || !isValidFistsTarget(sourceId, targetId)) continue;
      if (mPosition.get(targetId).position.dst2(origin) > range * range) continue;
      Attributes targetAttrs = mAttributesWrapper.get(targetId).attrs;
      int physical = scalePvpPhysical(
          resistedDamage(rawPhysical, targetAttrs, stateList(targetId),
              Stat.damageresist, -1), sourceId, targetId);
      CombatSystem.CombatResult coldResult = combatSystemResolver.calculateFixedElementalDamage(
          targetAttrs, isPlayerEntity(targetId), isPlayerEntity(sourceId),
          CombatSystem.DAMAGE_COLD, rawCold, 0, stateList(targetId), nativeDifficultyContext());
      int cold = coldResult.elementalDamage[CombatSystem.DAMAGE_COLD];
      float damage = physical + cold;
      if (damage <= 0f && coldResult.absorbedLife <= 0) continue;
      DamageEvent event = DamageEvent.obtain(sourceId, targetId, damage);
      event.withElementalDamage(coldResult, 1f);
      DamageSettlement.prepare(world, event);
      float applied = Math.max(0f, event.damage);
      StatRef hp = targetAttrs.get(Stat.hitpoints, StatRef.obtain());
      if (hp == null || applied <= 0f) continue;
      DamageSettlement.commit(world, event);
      if (cold > 0 && release.coldLength > 0) {
        StatusEffectApplier.forWorld(world).applyCold(targetId, release.coldLength, sourceId);
      }
      if (hp.asFixed() <= 0f) {
        hp.set(0f);
        if (targetId != primaryTargetId) {
          DamageSettlement.finishDeath(world, event);
        }
      }
      affected++;
      log.info("[ASSASSIN_BLADES] phase=stage2_area source={} primary={} target={} "
              + "range={} physical={} cold={} coldLength={} applied={}",
          sourceId, primaryTargetId, targetId, range, physical, cold,
          release.coldLength, applied);
    }
    log.info("[ASSASSIN_BLADES] phase=stage2_complete source={} primary={} range={} "
            + "rawPhysical={} rawCold={} affected={}",
        sourceId, primaryTargetId, range, rawPhysical, rawCold, affected);
  }

  /** Native SrvDo039 scatters Range^2 freeze-cube attempts inside a circle. */
  private int createBladesOfIceCubes(int sourceId, Vector2 origin,
      AssassinSkills.ProgressiveRelease release, Attributes sourceAttrs) {
    int range = Math.max(0, release.coldCubeRange);
    if (range <= 0 || release.coldCubeMissile == null
        || release.coldCubeMissile.isEmpty()) return 0;
    Missiles.Entry row = files().Missiles.get(release.coldCubeMissile);
    Skills.Entry skill = files().skills.get(release.coldSkillId);
    if (row == null || skill == null) {
      log.warn("[ASSASSIN_BLADES] phase=stage3_reject source={} missile={} reason=missing_data",
          sourceId, release.coldCubeMissile);
      return 0;
    }
    int seed = assassinProgressiveSeeds.get(sourceId,
        gameSeed() ^ sourceId * 0x45D9F3B ^ release.coldSkillId * 31);
    NativeRng rng = new NativeRng(seed);
    int area = range * range;
    int created = 0;
    for (int i = 0; i < area; i++) {
      int dx = range - rng.nextInt(2 * range);
      int dy = range - rng.nextInt(2 * range);
      if (dx * dx + dy * dy > area) continue;
      Vector2 position = new Vector2(origin.x + dx, origin.y + dy);
      if (map != null && map.getAct() >= 0) {
        Map.Zone zone = map.getZone(position);
        if (zone == null || zone.findRoomEx(position.x, position.y) == null) continue;
      }
      int missileId = factory.createMissile(row, Vector2.X, position, sourceId);
      if (missileId == Engine.INVALID_ENTITY || !mMissile.has(missileId)) continue;
      com.riiablo.engine.server.component.Missile projectile = mMissile.get(missileId);
      MissileDamageResolver.initializeSkillArea(
          projectile, skill, sourceAttrs, release.coldSkillLevel);
      projectile.freezesTarget = true; // MISSMODE_SrvDmg10_BladesOfIceCubes
      projectile.nativeLifetimeFrames = Math.max(1, row.Range);
      created++;
    }
    assassinProgressiveSeeds.put(sourceId, rng.state());
    log.info("[ASSASSIN_BLADES] phase=stage3_cubes source={} skill={} missile={} "
            + "range={} attempts={} created={} lifetime={} seed={}",
        sourceId, release.coldSkillId, release.coldCubeMissile,
        range, area, created, Math.max(1, row.Range), rng.state());
    return created;
  }

  /** D2MOO SrvDo040/143/041. Royal Strike deliberately has PrgStack disabled. */
  private void applyPhoenixStrikeStageEffect(int sourceId, int primaryTargetId,
      AssassinSkills.ProgressiveRelease release, Attributes sourceAttrs) {
    if (release == null || release.phoenixCharges <= 0
        || !mPosition.has(primaryTargetId)
        || release.phoenixStageMissile == null
        || release.phoenixStageMissile.isEmpty()) return;
    Vector2 origin = mPosition.get(primaryTargetId).position;
    int created;
    switch (release.phoenixCharges) {
      case 1:
        created = createPhoenixMeteor(sourceId, origin, release);
        break;
      case 2:
        created = createPhoenixChainLightning(sourceId, origin, release, sourceAttrs);
        break;
      default:
        created = createPhoenixChaosIce(sourceId, origin, release, sourceAttrs);
        break;
    }
    log.info("[ASSASSIN_PHOENIX] phase=release source={} primary={} charges={} "
            + "missile={} stageValue={} created={} prgStack=false",
        sourceId, primaryTargetId, release.phoenixCharges,
        release.phoenixStageMissile, release.phoenixStageValue, created);
  }

  /** SrvDo040 creates one meteor-center controller at the finishing target. */
  private int createPhoenixMeteor(int sourceId, Vector2 origin,
      AssassinSkills.ProgressiveRelease release) {
    Missiles.Entry row = files().Missiles.get(release.phoenixStageMissile);
    if (row == null) return 0;
    int missileId = factory.createMissile(row, Vector2.X, origin, sourceId);
    if (missileId == Engine.INVALID_ENTITY || !mMissile.has(missileId)) return 0;
    com.riiablo.engine.server.component.Missile projectile = mMissile.get(missileId);
    projectile.skillId = release.phoenixSkillId;
    projectile.damageLevel = Math.max(1, release.phoenixSkillLevel);
    projectile.nativeLifetimeFrames = Math.max(1, row.Range);
    return 1;
  }

  /** SrvDo143/sub_6FCF6D70 emits every PrgCalc2-th direction in the 64 table. */
  private int createPhoenixChainLightning(int sourceId, Vector2 origin,
      AssassinSkills.ProgressiveRelease release, Attributes sourceAttrs) {
    Missiles.Entry row = files().Missiles.get(release.phoenixStageMissile);
    if (row == null) return 0;
    Skills.Entry skill = files().skills.get(release.phoenixSkillId);
    int step = Math.max(1, Math.min(64, release.phoenixStageValue));
    int seed = assassinProgressiveSeeds.get(sourceId,
        gameSeed() ^ sourceId * 0x45D9F3B ^ release.phoenixSkillId * 31);
    NativeRng rng = new NativeRng(seed);
    int created = 0;
    for (int i = 0; i < 64; i += step) {
      Vector2 direction = clawsRadialDirection(i, new Vector2());
      int missileId = factory.createMissile(row, direction, origin, sourceId);
      if (missileId == Engine.INVALID_ENTITY || !mMissile.has(missileId)) continue;
      com.riiablo.engine.server.component.Missile projectile = mMissile.get(missileId);
      projectile.skillId = release.phoenixSkillId;
      projectile.damageLevel = Math.max(1, release.phoenixSkillLevel);
      MissileDamageResolver.initialize(projectile, sourceAttrs, null,
          -1, projectile.damageLevel, 0);
      projectile.chainHitsRemaining = skill != null && skill.Param != null
          && skill.Param.length > 1 ? Math.max(1, skill.Param[1] + 1) : 1;
      projectile.shareHitTargets(new IntSet());
      int seedLow = rng.nextInt();
      long rolled = AssassinTrapSystem.chargedBoltRoll(seedLow, 666);
      projectile.chargedBoltPath = true;
      projectile.chargedBoltMainDirection =
          AssassinTrapSystem.chargedBoltMainDirection(direction);
      projectile.chargedBoltSeedLow = (int) rolled;
      projectile.chargedBoltSeedHigh = (int) (rolled >>> 32);
      projectile.chargedBoltNextTurnDistance = 2f;
      projectile.nativeLifetimeFrames =
          com.riiablo.engine.server.component.Missile.phoenixChainLifetimeFrames(
              row, projectile.damageLevel);
      created++;
    }
    assassinProgressiveSeeds.put(sourceId, rng.state());
    return created;
  }

  /** SrvDo041 creates PrgCalc3 chaos-ice missiles with independent target offsets. */
  private int createPhoenixChaosIce(int sourceId, Vector2 origin,
      AssassinSkills.ProgressiveRelease release, Attributes sourceAttrs) {
    Missiles.Entry row = files().Missiles.get(release.phoenixStageMissile);
    if (row == null) return 0;
    int count = Math.max(0, release.phoenixStageValue);
    int seed = assassinProgressiveSeeds.get(sourceId,
        gameSeed() ^ sourceId * 0x45D9F3B ^ release.phoenixSkillId * 31);
    NativeRng rng = new NativeRng(seed);
    int created = 0;
    for (int i = 0; i < count; i++) {
      int dx = rng.nextInt(40) - 20;
      int dy = rng.nextInt(40) - 20;
      if (dx == 0 && dy == 0) dx = 20;
      Vector2 direction = new Vector2(dx, dy).nor();
      int missileId = factory.createMissile(row, direction, origin, sourceId);
      if (missileId == Engine.INVALID_ENTITY || !mMissile.has(missileId)) continue;
      com.riiablo.engine.server.component.Missile projectile = mMissile.get(missileId);
      projectile.skillId = release.phoenixSkillId;
      projectile.damageLevel = Math.max(1, release.phoenixSkillLevel);
      MissileDamageResolver.initialize(projectile, sourceAttrs, null,
          -1, projectile.damageLevel, 0);
      projectile.freezesTarget = true;
      projectile.chaosIcePath = true;
      projectile.chaosIceSeed = rng.nextInt();
      projectile.chaosIceX = dx;
      projectile.chaosIceY = dy;
      projectile.chaosIceNextTurnFrame = Math.max(1,
          row.Param != null && row.Param.length > 0 ? row.Param[0] : 1);
      created++;
    }
    assassinProgressiveSeeds.put(sourceId, rng.state());
    return created;
  }

  /**
   * D2MOO SKILLS_SrvDo050_DragonTail. The kick's resolved physical damage is
   * copied before the primary combat record is applied, then converted into
   * an always-hit fire record around the primary target.
   */
  private void applyDragonTailExplosion(int sourceId, int primaryTargetId,
      Skills.Entry skill, int skillLevel, Attributes sourceAttrs, int physicalDamage) {
    if (skill == null || !mPosition.has(primaryTargetId)) return;
    Vector2 origin = mPosition.get(primaryTargetId).position;
    int radius = AssassinSkills.getDragonTailRadius(skill, skillLevel);
    int rawFire = AssassinSkills.calculateDragonTailExplosionDamage(
        skill, skillLevel, sourceAttrs, physicalDamage);
    int visualId = createDragonTailExplosionVisual(sourceId, origin);
    if (radius <= 0 || rawFire <= 0) {
      log.info("[ASSASSIN_DRAGON_TAIL] phase=explosion source={} primary={} "
              + "physical={} rawFire={} radius={} visual={} affected=0",
          sourceId, primaryTargetId, physicalDamage, rawFire, radius, visualId);
      return;
    }

    IntBag entities = world.getAspectSubscriptionManager()
        .get(Aspect.all(Position.class, AttributesWrapper.class)).getEntities();
    int[] ids = entities.getData();
    int affected = 0;
    for (int i = 0, size = entities.size(); i < size; i++) {
      int targetId = ids[i];
      if (targetId == sourceId || !isValidFistsTarget(sourceId, targetId)) continue;
      if (mPosition.get(targetId).position.dst2(origin) > radius * radius) continue;
      Attributes targetAttrs = mAttributesWrapper.get(targetId).attrs;
      CombatSystem.CombatResult fireResult = combatSystemResolver.calculateFixedElementalDamage(
          targetAttrs, isPlayerEntity(targetId), isPlayerEntity(sourceId),
          CombatSystem.DAMAGE_FIRE, rawFire, 0, stateList(targetId), nativeDifficultyContext());
      int fire = fireResult.elementalDamage[CombatSystem.DAMAGE_FIRE];
      if (fire <= 0 && fireResult.absorbedLife <= 0) continue;
      DamageEvent event = DamageEvent.obtain(sourceId, targetId, fire);
      event.withElementalDamage(fireResult, 1f);
      DamageSettlement.prepare(world, event);
      float applied = Math.max(0f, event.damage);
      StatRef hp = targetAttrs.get(Stat.hitpoints, StatRef.obtain());
      if (hp == null || (applied <= 0f && fireResult.absorbedLife <= 0)) continue;
      DamageSettlement.commit(world, event);
      if (hp.asFixed() <= 0f) {
        hp.set(0f);
        // The shared melee path emits the primary target's DeathEvent once.
        if (targetId != primaryTargetId) {
          DamageSettlement.finishDeath(world, event);
        }
      }
      affected++;
      log.info("[ASSASSIN_DRAGON_TAIL] phase=area_hit source={} primary={} target={} "
              + "radius={} rawFire={} fire={} applied={}",
          sourceId, primaryTargetId, targetId, radius, rawFire, fire, applied);
    }
    log.info("[ASSASSIN_DRAGON_TAIL] phase=explosion source={} primary={} "
            + "physical={} firePercent={} fireMastery={} rawFire={} radius={} visual={} affected={}",
        sourceId, primaryTargetId, physicalDamage,
        AssassinSkills.getDragonTailFirePercent(skill, skillLevel),
        statInt(sourceAttrs, Stat.passive_fire_mastery), rawFire, radius, visualId, affected);
  }

  /** Server-owned one-shot visual so every connected client sees the same blast. */
  private int createDragonTailExplosionVisual(int sourceId, Vector2 origin) {
    Missiles.Entry row = files().Missiles.get("dragontail missile");
    if (row == null || factory == null) return Engine.INVALID_ENTITY;
    int missileId = factory.createMissile(row, Vector2.X, origin, sourceId);
    if (missileId != Engine.INVALID_ENTITY && mMissile.has(missileId)) {
      com.riiablo.engine.server.component.Missile visual = mMissile.get(missileId);
      visual.nativeLifetimeFrames = Math.max(1, row.Range);
    }
    return missileId;
  }

  private boolean isAlive(int entityId) {
    if (!mAttributesWrapper.has(entityId)) return false;
    Attributes attrs = mAttributesWrapper.get(entityId).attrs;
    StatRef hp = attrs != null ? attrs.get(Stat.hitpoints, StatRef.obtain()) : null;
    return hp != null && hp.asFixed() > 0f;
  }

  private boolean isValidFistsTarget(int sourceId, int targetId) {
    Attributes attrs = mAttributesWrapper.get(targetId).attrs;
    StatRef hp = attrs != null ? attrs.get(Stat.hitpoints, StatRef.obtain()) : null;
    if (hp == null || hp.asFixed() <= 0f) return false;
    if (mMonster.has(targetId) && mNativeUnitFlags.has(targetId)
        && !NativeTargeting.isValidCombatTarget(mNativeUnitFlags.get(targetId))) {
      return false;
    }
    boolean sourcePlayerAligned = mPlayer.has(sourceId) || mMercenary.has(sourceId)
        || mSummonedPet.has(sourceId);
    boolean targetPlayerAligned = mPlayer.has(targetId) || mMercenary.has(targetId)
        || mSummonedPet.has(targetId);
    return canDamageRelation(sourceId, targetId, sourcePlayerAligned, targetPlayerAligned);
  }

  /** Player-owned units use their owner's PLAYERLIST relation for PvP. */
  private boolean canDamageRelation(
      int sourceId, int targetId, boolean sourcePlayerAligned, boolean targetPlayerAligned) {
    // Conversion changes only the temporary allegiance; do not let a player
    // damage a converted monster or let the converted unit strike its caster.
    boolean sourceConverted = mMonster.has(sourceId) && mMonster.get(sourceId).converted;
    boolean targetConverted = mMonster.has(targetId) && mMonster.get(targetId).converted;
    if (targetConverted && sourcePlayerAligned) return false;
    if (sourceConverted && targetPlayerAligned) return false;
    if (sourceConverted && targetConverted) return false;
    if (sourceConverted) return mMonster.has(targetId);
    if (targetConverted) return mMonster.has(sourceId);
    return CombatOwnership.canDamage(world, partyManager, sourceId, targetId,
        sourcePlayerAligned, targetPlayerAligned);
  }

  private int rollRange(int min, int max) {
    min = Math.max(0, min);
    max = Math.max(min, max);
    return max > min ? min + roll(max - min + 1) : min;
  }

  private static int lightningDamageType(String eType) {
    if (eType == null) return CombatSystem.DAMAGE_LIGHTNING;
    if ("fire".equalsIgnoreCase(eType)) return CombatSystem.DAMAGE_FIRE;
    if ("cold".equalsIgnoreCase(eType) || "freeze".equalsIgnoreCase(eType)
        || "frze".equalsIgnoreCase(eType)) return CombatSystem.DAMAGE_COLD;
    if ("pois".equalsIgnoreCase(eType) || "poison".equalsIgnoreCase(eType)) {
      return CombatSystem.DAMAGE_POISON;
    }
    if ("mag".equalsIgnoreCase(eType) || "magic".equalsIgnoreCase(eType)) {
      return CombatSystem.DAMAGE_MAGIC;
    }
    return CombatSystem.DAMAGE_LIGHTNING;
  }

  private static int resistedDamage(int rawDamage, Attributes defender,
      com.riiablo.engine.server.state.StateList defenderStates,
      short resistStat, int stateResistType) {
    if (rawDamage <= 0 || defender == null) return 0;
    int resistance = statInt(defender, resistStat);
    if (stateResistType >= 0 && defenderStates != null) {
      resistance += defenderStates.getTotalResistModifier(stateResistType);
    }
    if (resistance >= 100) return 0;
    int flatReduction = statInt(defender, Stat.normal_damage_reduction);
    if (defenderStates != null) {
      flatReduction += defenderStates.getTotalStatContribution(Stat.normal_damage_reduction);
    }
    // Native physical mitigation applies Damage Reduced by X before the
    // resistance percentage. Keep this path aligned with attack snapshots.
    int afterFlat = Math.max(0, rawDamage - Math.max(0, flatReduction));
    return Math.max(0, afterFlat * (100 - Math.min(75, resistance)) / 100);
  }

  /** Applies D2's global 17% scalar to the physical portion of player-vs-player
   * range releases. Elemental portions are already scaled by CombatSystem. */
  private int scalePvpPhysical(int damage, int sourceId, int targetId) {
    if (damage <= 0) return 0;
    // Actioneer's player classification is authoritative for these skills;
    // summons/mercenaries are intentionally excluded from the PvP scalar.
    return isPlayerEntity(sourceId) && isPlayerEntity(targetId)
        ? damage * CombatSystem.PVP_DAMAGE_PERCENT / 100 : damage;
  }

  private com.riiablo.engine.server.combat.NativeCombatContext nativeDifficultyContext() {
    int difficulty = combatDifficulty();
    return serverContext != null ? serverContext.combatContext(difficulty)
        : com.riiablo.engine.server.ServerGameplayContext.legacyCombatContext(difficulty);
  }

  private int combatDifficulty() {
    return map == null ? 0 : map.getDifficulty();
  }

  private static float restoreUpToMaximum(
      Attributes attrs, short currentStat, short maximumStat, float amount) {
    if (attrs == null || amount <= 0f) return 0f;
    StatRef current = attrs.get(currentStat, StatRef.obtain());
    StatRef maximum = attrs.get(maximumStat, StatRef.obtain());
    if (current == null || maximum == null) return 0f;
    float before = current.asFixed();
    float restored = com.riiablo.engine.server.combat.NativeResourceMath.restoreAfterAddition(
        before, maximum.asFixed(), amount);
    if (restored <= 0f) return 0f;
    current.add(restored);
    return restored;
  }

  private void resolveFireHit(int entityId, int targetId) {
    if (targetId == Engine.INVALID_ENTITY || !mMonster.has(entityId)
        || !mAttributesWrapper.has(entityId) || !mAttributesWrapper.has(targetId)) {
      log.info("[MONSTER_SKILL] phase=fire_hit_skipped entity={} target={} reason=missing_entity_data",
          entityId, targetId);
      return;
    }
    Monster monster = mMonster.get(entityId);
    if (monster.monstats == null) return;
    Attributes attacker = mAttributesWrapper.get(entityId).attrs;
    Attributes defender = mAttributesWrapper.get(targetId).attrs;
    int level = Math.max(1, statInt(attacker, Stat.level));
    int connectedPlayers = world.getAspectSubscriptionManager()
        .get(Aspect.all(Player.class)).getEntities().size();
    int playerCount = MonsterStatsCalculator.nativePlayerCount(
        monster.monstats, connectedPlayers);
    NativeUnitRandom profileRng = NativeUnitRandom.monster(monster, gameSeed(), entityId);
    MonsterModeDamageResolver.Profile profile = monster.modeElements == null
        ? MonsterModeDamageResolver.resolve(files(), profileRng::nextInt, monster.monstats,
            level, combatDifficulty(), Engine.Monster.MODE_S1, playerCount,
            nativeDifficultyContext().expansion())
        : MonsterModeDamageResolver.resolveWithElements(files(), monster.monstats,
            level, combatDifficulty(), Engine.Monster.MODE_S1, playerCount,
            nativeDifficultyContext().expansion(), monster.modeElements);
    monster.rngState = profileRng.state();
    log.info("[MONSTER_SKILL] phase=fire_hit_profile entity={} monster={} target={} "
            + "source=monstats_s1 physical={}..{} ar={} fire={}..{} lightning={}..{} "
            + "cold={}..{} poison={}..{} magic={}..{} elements={}",
        entityId, monster.monstats.Id, targetId,
        profile.minDamage, profile.maxDamage, profile.attackRating,
        profile.elementalMin[CombatSystem.DAMAGE_FIRE],
        profile.elementalMax[CombatSystem.DAMAGE_FIRE],
        profile.elementalMin[CombatSystem.DAMAGE_LIGHTNING],
        profile.elementalMax[CombatSystem.DAMAGE_LIGHTNING],
        profile.elementalMin[CombatSystem.DAMAGE_COLD],
        profile.elementalMax[CombatSystem.DAMAGE_COLD],
        profile.elementalMin[CombatSystem.DAMAGE_POISON],
        profile.elementalMax[CombatSystem.DAMAGE_POISON],
        profile.elementalMin[CombatSystem.DAMAGE_MAGIC],
        profile.elementalMax[CombatSystem.DAMAGE_MAGIC],
        profile.matchedElementProfiles);

    NativeUnitRandom hitRng = NativeUnitRandom.monster(monster, gameSeed(), entityId);
    CombatSystem hitCombat = serverContext == null ? combatSystemResolver
        : new CombatSystem(hitRng, NativeUnitRandom.unit(world, gameSeed(), targetId));
    CombatSystem.CombatResult combat = hitCombat.calculateMonsterMeleeAttack(
            attacker, defender, isPlayerEntity(targetId),
            profile.minDamage, profile.maxDamage, profile.attackRating, monster.modeElements,
            monster.modeElements == null ? profile.elementalMin : null,
            monster.modeElements == null ? profile.elementalMax : null,
            monster.modeElements == null ? profile.coldLength : 0,
            monster.modeElements == null ? profile.poisonLength : 0,
            stateList(entityId), stateList(targetId), isEntityMoving(targetId),
            nativeDifficultyContext(), isDemonTarget(targetId), isUndeadTarget(targetId),
            isIgnoreTargetDefenseAllowed(targetId), monster.monstats.Crit);
    if (serverContext != null && monster.modeElements != null) monster.rngState = hitRng.state();
    events.dispatch(MeleeAttackEvent.obtain(entityId, targetId, combat.hit, combat.blocked));
    if (!combat.hit) {
      log.info("[MONSTER_SKILL] phase=fire_hit_result entity={} target={} result=miss chance={}",
          entityId, targetId, combat.hitChance);
      return;
    }
    if (combat.blocked) {
      log.info("[MONSTER_SKILL] phase=fire_hit_result entity={} target={} result=blocked chance={}",
          entityId, targetId, combat.hitChance);
      return;
    }
    float damage = combat.totalDamageHp();
    log.info("[MONSTER_SKILL] phase=fire_hit_result entity={} target={} result=hit chance={} "
            + "physical={} fire={} total={}",
        entityId, targetId, combat.hitChance, combat.physicalDamageHp(),
        combat.elementalDamage[CombatSystem.DAMAGE_FIRE], damage);
    if (damage <= 0 && combat.absorbedLife <= 0 && !combat.hasResourceDrain()) {
      if (combat.nativeElementalSettlement) applyCombatStates(entityId, targetId, combat);
      return;
    }

    StatRef hitpoints = defender.get(Stat.hitpoints, StatRef.obtain());
    if (hitpoints == null || hitpoints.asFixed() <= 0f) return;
    DamageEvent event = DamageEvent.obtainMelee(
        entityId, targetId, damage, combat.physicalDamageHp(), combat);
    DamageSettlement.prepare(world, event);
    DamageSettlement.commit(world, event);
    if (hitpoints.asFixed() < 0f) hitpoints.set(0f);
    applyCombatStates(entityId, targetId, combat);
    if (hitpoints.asFixed() <= 0f) DamageSettlement.finishDeath(world, event);
  }

  /**
   * D2MOO SKILLS_SrvDo096_ZakarumHeal_Bestow.  Bestow is intentionally not
   * modelled as a state/buff: it immediately restores a random percentage of
   * the target's maximum life at the animation keyframe.  The native function
   * uses calc1/calc2 as a half-open percentage range (max is exclusive); the hidden monster
   * row has those columns empty in some data exports, so fall back to the
   * shared ZakarumHeal formulas (15 + 5 * level .. 50) used by the original
   * binary table.
   */
  private void resolveBestow(int entityId, int targetId) {
    if (targetId == Engine.INVALID_ENTITY || !mMonster.has(entityId)
        || !mAttributesWrapper.has(targetId)) {
      log.info("[MONSTER_BESTOW] phase=skipped source={} target={} reason=missing_entity_data",
          entityId, targetId);
      return;
    }
    Attributes target = mAttributesWrapper.get(targetId).attrs;
    if (target == null) {
      log.info("[MONSTER_BESTOW] phase=skipped source={} target={} reason=missing_attributes",
          entityId, targetId);
      return;
    }
    StatRef currentRef = target.get(Stat.hitpoints, StatRef.obtain());
    StatRef maxRef = target.get(Stat.maxhp, StatRef.obtain());
    if (currentRef == null || maxRef == null || maxRef.asFixed() <= 0f) {
      log.info("[MONSTER_BESTOW] phase=skipped source={} target={} reason=missing_life_stats",
          entityId, targetId);
      return;
    }
    float current = Math.max(0f, currentRef.asFixed());
    float max = Math.max(0f, maxRef.asFixed());
    if (current <= 0f || current >= max) {
      log.info("[MONSTER_BESTOW] phase=skipped source={} target={} reason=target_not_wounded hp={} maxHp={}",
          entityId, targetId, current, max);
      return;
    }

    Skills.Entry skill = mCasting.has(entityId)
        ? files().skills.get(mCasting.get(entityId).skillId) : null;
    int level = monsterSkillLevelFor(entityId, skill);
    int[] range = resolveBestowPercentRange(files(), skill, level);
    int minPercent = range[0];
    int maxPercent = range[1];
    boolean fallback = range[2] != 0;
    minPercent = Math.max(0, Math.min(100, minPercent));
    maxPercent = Math.max(minPercent, Math.min(100, maxPercent));
    // ITEMS_RollLimitedRandomNumber(seed, max-min) returns [0, max-min), so
    // preserve the native half-open upper bound rather than using LibGDX's
    // inclusive random(min,max) overload.
    int percent = maxPercent > minPercent
        ? (minPercent + roll(maxPercent - minPercent)) : minPercent;
    float before = current;
    float restored = max * percent / 100f;
    float after = Math.min(max, current + restored);
    currentRef.set(after);
    log.info("[MONSTER_BESTOW] phase=result source={} target={} level={} percent={} range={}..{} "
            + "fallbackZakarumHeal={} restored={} hp={} -> {} maxHp={}",
        entityId, targetId, level, percent, minPercent, maxPercent, fallback,
        after - before, before, after, max);
  }

  /** D2MOO SKILLS_SrvDo150_Smite monster branch. */
  private void resolveSmite(int entityId, int targetId) {
    if (targetId == Engine.INVALID_ENTITY || !mMonster.has(entityId)
        || !mAttributesWrapper.has(entityId) || !mAttributesWrapper.has(targetId)
        || !mPosition.has(entityId) || !mPosition.has(targetId)) {
      log.info("[MONSTER_SMITE] phase=skipped source={} target={} reason=missing_entity_data",
          entityId, targetId);
      return;
    }
    Monster monster = mMonster.get(entityId);
    float distance = mPosition.get(entityId).position.dst(mPosition.get(targetId).position);
    float meleeRange = 1f + (monster.monstats2 != null ? monster.monstats2.MeleeRng : 0);
    if (distance > meleeRange) {
      log.info("[MONSTER_SMITE] phase=skipped source={} target={} reason=out_of_melee_range distance={} range={}",
          entityId, targetId, distance, meleeRange);
      return;
    }
    Attributes attacker = mAttributesWrapper.get(entityId).attrs;
    Attributes defender = mAttributesWrapper.get(targetId).attrs;
    if (attacker == null || defender == null) return;
    int minDamage = monster.attack2MinDamage;
    int maxDamage = monster.attack2MaxDamage;
    int attackRating = monster.attack2ToHit;
    if (maxDamage <= 0) {
      minDamage = statInt(attacker, Stat.mindamage);
      maxDamage = statInt(attacker, Stat.maxdamage);
      attackRating = statInt(attacker, Stat.tohit);
    }
    CombatSystem.CombatResult combat = combatSystemResolver.calculateAttackWithContext(
        attacker, defender, false, isPlayerEntity(targetId), false,
        minDamage, maxDamage, attackRating,
        stateList(entityId), stateList(targetId), isEntityMoving(targetId), nativeDifficultyContext());
    events.dispatch(MeleeAttackEvent.obtain(entityId, targetId, combat.hit, combat.blocked));
    if (!combat.hit) {
      log.info("[MONSTER_SMITE] phase=result source={} target={} result=miss chance={} distance={}",
          entityId, targetId, combat.hitChance, distance);
      return;
    }
    if (combat.blocked) {
      log.info("[MONSTER_SMITE] phase=result source={} target={} result=blocked chance={}",
          entityId, targetId, combat.hitChance);
      return;
    }
    StatRef hitpoints = defender.get(Stat.hitpoints, StatRef.obtain());
    if (hitpoints == null || hitpoints.asFixed() <= 0f) return;
    float before = hitpoints.asFixed();
    DamageEvent event = DamageEvent.obtainMelee(
        entityId, targetId, Math.max(0f, combat.totalDamageHp()), combat.physicalDamageHp(), combat);
    DamageSettlement.prepare(world, event);
    float damage = Math.max(0f, event.damage);
    DamageSettlement.commit(world, event);
    if (hitpoints.asFixed() < 0f) hitpoints.set(0f);

    Skills.Entry skill = mCasting.has(entityId)
        ? files().skills.get(mCasting.get(entityId).skillId) : null;
    int stunFrames = SkillFormula.evaluate(skill != null ? skill.calc2 : null, skill,
        monsterSkillLevelFor(entityId, skill));
    if (stunFrames > 0) StatusEffectApplier.forWorld(world).applyStun(targetId, stunFrames);
    log.info("[MONSTER_SMITE] phase=result source={} target={} result=hit damage={} hp={} -> {} "
            + "chance={} stunFrames={} a2Profile={}..{} ar={}",
        entityId, targetId, damage, before, hitpoints.asFixed(), combat.hitChance,
        stunFrames, minDamage, maxDamage, attackRating);
    if (hitpoints.asFixed() <= 0f) DamageSettlement.finishDeath(world, event);
  }

  /** D2MOO SKILLS_SrvDo086_MaggotDown. */
  private void resolveMaggotDown(int entityId) {
    if (!mMonster.has(entityId) || !mAttributesWrapper.has(entityId)) {
      log.info("[MONSTER_MAGGOT] phase=down_heal source={} result=skipped reason=missing_components",
          entityId);
      return;
    }
    Attributes attrs = mAttributesWrapper.get(entityId).attrs;
    StatRef hp = attrs != null ? attrs.get(Stat.hitpoints, StatRef.obtain()) : null;
    StatRef maxHp = attrs != null ? attrs.get(Stat.maxhp, StatRef.obtain()) : null;
    if (hp == null || maxHp == null || maxHp.asFixed() <= 0f || hp.asFixed() <= 0f) {
      log.info("[MONSTER_MAGGOT] phase=down_heal source={} result=skipped reason=invalid_life hp={} maxHp={}",
          entityId, hp != null ? hp.asFixed() : -1f, maxHp != null ? maxHp.asFixed() : -1f);
      return;
    }
    Skills.Entry skill = mCasting.has(entityId)
        ? files().skills.get(mCasting.get(entityId).skillId) : null;
    int level = monsterSkillLevelFor(entityId, skill);
    int percent = SkillFormula.evaluate(skill != null ? skill.calc1 : null, skill, level);
    percent = Math.max(0, percent);
    float before = hp.asFixed();
    float after = calculateMaggotHeal(before, maxHp.asFixed(), percent);
    hp.set(after);
    log.info("[MONSTER_MAGGOT] phase=down_heal source={} result=healed level={} percent={} hp={} -> {} maxHp={}",
        entityId, level, percent, before, after, maxHp.asFixed());
  }

  /** D2MOO SKILLS_SrvDo084_MaggotEgg; placement uses the host collision adapter. */
  private void resolveMaggotEgg(int entityId) {
    if (!mMonster.has(entityId) || !mPosition.has(entityId) || !mCasting.has(entityId)
        || factory == null) return;
    Casting cast = mCasting.get(entityId);
    if (cast.monsterHatchResolved) return;
    Skills.Entry skill = files().skills.get(cast.skillId);
    Monster egg = mMonster.get(entityId);
    MonStats.Entry child = egg.monstats == null || !hasText(egg.monstats.spawn) ? null
        : files().monstats.get(egg.monstats.spawn);
    if (skill == null || child == null) return;
    cast.monsterHatchResolved = true;
    Vector2 origin = mPosition.get(entityId).position;
    int count = Math.max(0, SkillFormula.evaluate(skill.calc1, skill,
        Math.max(1, skillLevel(entityId, skill.Id))));
    int mode = files().MonMode.index(egg.monstats.spawnmode);
    if (mode < 0 || mode >= 16) mode = Engine.Monster.MODE_NU;
    int produced = 0;
    if (count > 0 && factory.createMonsterChild(entityId, child.hcIdx, mode,
        origin.x, origin.y, 0, true, NativeUnitFlags.NO_EXPERIENCE) >= 0) produced++;
    int ring = 1;
    for (int attempt = 0; produced < count && ring < 5 && attempt < 2L * count; attempt++) {
      int id = factory.createMonsterChild(entityId, child.hcIdx, Engine.Monster.MODE_S1,
          origin.x, origin.y, ring * 3, true, NativeUnitFlags.NO_EXPERIENCE);
      if (id >= 0) produced++;
      else ring++;
    }
    if (mAttributesWrapper.has(entityId)) {
      StatRef hp = mAttributesWrapper.get(entityId).attrs.get(Stat.hitpoints, StatRef.obtain());
      if (hp != null) hp.set(0f);
    }
    events.dispatch(DeathEvent.obtain(entityId, entityId));
  }

  /** D2MOO SKILLS_SrvDo087_MaggotLay. */
  private void resolveMaggotLay(int entityId, int targetId) {
    if (!mMonster.has(entityId) || factory == null || !mPosition.has(entityId)
        || targetId == Engine.INVALID_ENTITY || !mPosition.has(targetId)) {
      log.info("[MONSTER_MAGGOT] phase=lay_rejected source={} target={} reason=missing_components",
          entityId, targetId);
      return;
    }
    Monster source = mMonster.get(entityId);
    String spawnId = source.monstats != null ? source.monstats.spawn : null;
    // D2GAME_GetSummonIdFromSkill falls back to the monster minion chain when
    // the row has no explicit spawn column (common for crow nests).
    if (!hasText(spawnId) && source.monstats != null) {
      spawnId = hasText(source.monstats.minion1) ? source.monstats.minion1
          : source.monstats.minion2;
    }
    if (spawnId == null || spawnId.isEmpty()) {
      log.info("[MONSTER_MAGGOT] phase=lay_rejected source={} target={} reason=missing_spawn_row",
          entityId, targetId);
      return;
    }
    MonStats.Entry egg = files().monstats.get(spawnId);
    if (egg == null) {
      log.warn("[MONSTER_MAGGOT] phase=lay_rejected source={} target={} reason=spawn_lookup_failed spawn={}",
          entityId, targetId, spawnId);
      return;
    }
    Vector2 origin = mPosition.get(entityId).position;
    Vector2 target = mPosition.get(targetId).position;
    int direction = maggotDirectionIndex(target.x - origin.x, target.y - origin.y);
    int offsetX = MAGGOT_OFFSET_X[direction];
    int offsetY = MAGGOT_OFFSET_Y[direction];
    float spawnX = origin.x + offsetX;
    float spawnY = origin.y + offsetY;
    int spawned;
    try {
      int mode = files().MonMode.index(source.monstats.spawnmode);
      if (mode < 0 || mode >= 16) mode = Engine.Monster.MODE_NU;
      spawned = factory.createMonsterChild(entityId, egg.hcIdx, mode, spawnX, spawnY,
          0, false, NativeUnitFlags.MAGGOT_LAY_SUMMON);
    } catch (RuntimeException ex) {
      log.warn("[MONSTER_MAGGOT] phase=lay_rejected source={} target={} reason=spawn_exception spawn={} error={}",
          entityId, targetId, spawnId, ex.toString());
      return;
    }
    if (spawned == Engine.INVALID_ENTITY) {
      log.info("[MONSTER_MAGGOT] phase=lay_rejected source={} target={} reason=spawn_failed spawn={} position=({}, {})",
          entityId, targetId, spawnId, spawnX, spawnY);
      return;
    }
    factory.applyNativeUnitFlags(spawned, NativeUnitFlags.MAGGOT_LAY_SUMMON);
    log.info("[MONSTER_MAGGOT] phase=lay_spawn source={} target={} spawn={} entity={} direction={} offset=({}, {}) position=({}, {})",
        entityId, targetId, spawnId, spawned, direction, offsetX, offsetY, spawnX, spawnY);
  }

  /** D2MOO SKILLS_SrvSt48_SwarmMove. */
  private void prepareSwarmMove(int entityId, int targetId, Vector2 targetVec) {
    if (targetId == Engine.INVALID_ENTITY || !mPosition.has(entityId)
        || !mPosition.has(targetId)) {
      log.info("[MONSTER_SWARM] phase=prepare_rejected source={} target={} reason=missing_target",
          entityId, targetId);
      return;
    }
    Vector2 target = targetVec != null ? targetVec : mPosition.get(targetId).position;
    boolean found = pathfinder.findPath(entityId, target, false, targetId);
    log.info("[MONSTER_SWARM] phase=prepare source={} target={} pathFound={} targetPos=({}, {})",
        entityId, targetId, found, target.x, target.y);
  }

  /** D2MOO SKILLS_SrvDo090_SwarmMove. */
  private void resolveSwarmMove(int entityId) {
    if (!mAnimData.has(entityId) || !mCasting.has(entityId)) return;
    Casting casting = mCasting.get(entityId);
    Skills.Entry skill = files().skills.get(casting.skillId);
    if (skill == null) return;
    int level = monsterSkillLevelFor(entityId, skill);
    int frame = SkillFormula.evaluate(skill.calc1, skill, level);
    if (frame <= 0) frame = SkillFormula.evaluate(skill.calc2, skill, level);
    if (frame > 0) {
      AnimData anim = mAnimData.get(entityId);
      anim.frame = Math.min(anim.numFrames > 0 ? anim.numFrames - 1 : frame << 8, frame << 8);
      log.info("[MONSTER_SWARM] phase=frame source={} skill={} level={} frame={}",
          entityId, skill.skill, level, frame);
    }
  }

  /** D2MOO SKILLS_SrvDo091_Nest_EvilHutSpawner. */
  private void resolveNest(int entityId) {
    if (!mMonster.has(entityId) || factory == null || !mPosition.has(entityId)) {
      log.info("[MONSTER_NEST] phase=spawn_rejected source={} reason=missing_components", entityId);
      return;
    }
    Monster source = mMonster.get(entityId);
    String spawnId = source.monstats != null ? source.monstats.spawn : null;
    if (!hasText(spawnId) && source.nativeSpawnClassId >= 0) {
      MonStats.Entry selected = files().monstats.get(source.nativeSpawnClassId);
      if (selected != null) spawnId = selected.Id;
    }
    // Native MONSTERS_GetSpawnMode_XY falls back to the minion chain when a
    // nest row has no explicit spawn field.
    if (!hasText(spawnId) && source.monstats != null) {
      spawnId = hasText(source.monstats.minion1) ? source.monstats.minion1
          : source.monstats.minion2;
    }
    if (spawnId == null || spawnId.isEmpty()) {
      log.info("[MONSTER_NEST] phase=spawn_rejected source={} reason=missing_spawn_row", entityId);
      return;
    }
    MonStats.Entry spawn = files().monstats.get(spawnId);
    if (spawn == null) {
      log.warn("[MONSTER_NEST] phase=spawn_rejected source={} reason=spawn_lookup_failed spawn={}",
          entityId, spawnId);
      return;
    }
    Vector2 sourcePosition = mPosition.get(entityId).position;
    float preferredX = sourcePosition.x + source.monstats.spawnx;
    float preferredY = sourcePosition.y + source.monstats.spawny;
    Vector2 position = map != null
        ? findNestSpawnPosition(map, preferredX, preferredY, new Vector2())
        // Detached/headless worlds may not register a Map; preserve the
        // native spawn request while making the degraded collision check
        // explicit in the log.
        : new Vector2(preferredX, preferredY);
    if (map == null) {
      log.warn("[MONSTER_NEST] phase=collision_check_skipped source={} reason=map_missing", entityId);
    }
    if (position == null) {
      log.info("[MONSTER_NEST] phase=spawn_rejected source={} reason=no_free_position "
              + "spawn={} preferred=({}, {}) offset=({}, {})",
          entityId, spawnId, preferredX, preferredY,
          source.monstats.spawnx, source.monstats.spawny);
      return;
    }
    int spawned;
    try {
      spawned = factory.createMonster(spawn, position.x, position.y);
    } catch (RuntimeException ex) {
      log.warn("[MONSTER_NEST] phase=spawn_rejected source={} reason=spawn_exception spawn={} error={}",
          entityId, spawnId, ex.toString());
      return;
    }
    if (spawned == Engine.INVALID_ENTITY) {
      log.info("[MONSTER_NEST] phase=spawn_rejected source={} reason=spawn_failed spawn={}",
          entityId, spawnId);
      return;
    }
    factory.applyNativeUnitFlags(spawned, NativeUnitFlags.NEST_SUMMON);
    if (mMonster.has(spawned)) {
      mMonster.get(spawned).minionOwnerId = entityId;
    }
    log.info("[MONSTER_NEST] phase=spawn source={} spawn={} entity={} position=({}, {})",
        entityId, spawnId, spawned, position.x, position.y);
  }

  static Vector2 findNestSpawnPosition(Map map, float preferredX, float preferredY, Vector2 out) {
    if (map == null) return null;
    return findNestSpawnPosition(preferredX, preferredY, out,
        (x, y) -> (map.flags(x, y) & DT1.Tile.FLAG_BLOCK_WALK) == 0);
  }

  interface NestWalkability {
    boolean isWalkable(int x, int y);
  }

  static Vector2 findNestSpawnPosition(float preferredX, float preferredY, Vector2 out,
      NestWalkability walkability) {
    if (out == null || walkability == null) return null;
    int centerX = MathUtils.round(preferredX);
    int centerY = MathUtils.round(preferredY);
    for (int radius = 0; radius <= 3; radius++) {
      for (int dy = -radius; dy <= radius; dy++) {
        for (int dx = -radius; dx <= radius; dx++) {
          if (radius > 0 && Math.abs(dx) != radius && Math.abs(dy) != radius) continue;
          int x = centerX + dx;
          int y = centerY + dy;
          if (walkability.isWalkable(x, y)) {
            return out.set(x, y);
          }
        }
      }
    }
    return null;
  }

  /** Native SrvSt35_Vengeance: reserve one rotating elemental hit record. */
  private void prepareVengeance(int entityId, int targetId) {
    Casting casting = mCasting.get(entityId);
    Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
    if (casting == null || skill == null || skill.Id != SkillId.VENGEANCE
        || targetId == Engine.INVALID_ENTITY || !mPlayer.has(entityId)
        || !mAttributesWrapper.has(entityId) || !mAttributesWrapper.has(targetId)
        || !mPosition.has(entityId) || !mPosition.has(targetId)
        || !isAlive(entityId) || !isAlive(targetId)
        || !isInMeleeRangeAtTick(entityId, targetId, 3, casting.positionSnapshotTick)
        || !canDamageRelation(entityId, targetId, true, isPlayerEntity(targetId))) {
      log.info("[PALADIN_VENGEANCE] phase=start_reject source={} target={} reason=invalid_context",
          entityId, targetId);
      return;
    }
    Attributes attacker = mAttributesWrapper.get(entityId).attrs;
    Attributes defender = mAttributesWrapper.get(targetId).attrs;
    int level = Math.max(1, skillLevel(entityId, skill.Id));
    int physicalMin = Math.max(1, statInt(attacker, Stat.mindamage));
    int physicalMax = Math.max(physicalMin, statInt(attacker, Stat.maxdamage));
    int hitClassElement = Math.max(0, Math.min(2,
        mPlayer.get(entityId).vengeanceHitClass));
    // Native Vengeance rolls one weapon base value and derives all three
    // elemental packets from it. Param1 only rotates the visual hit class.
    int elementalBase = rollRange(physicalMin, physicalMax);
    int[] elementalMin = new int[CombatSystem.DAMAGE_TYPE_COUNT];
    int[] elementalMax = new int[CombatSystem.DAMAGE_TYPE_COUNT];
    int[] damageTypes = {CombatSystem.DAMAGE_FIRE, CombatSystem.DAMAGE_COLD,
        CombatSystem.DAMAGE_LIGHTNING};
    short[] masteryStats = {Stat.passive_fire_mastery, Stat.passive_cold_mastery,
        Stat.passive_ltng_mastery};
    int[] percentages = new int[3];
    for (int element = 0; element < 3; element++) {
      int percent = PaladinSkills.getVengeanceElementPercent(skill, level, element);
      int mastery = statInt(attacker, masteryStats[element]);
      if (percent > 0 && mastery != 0) percent += percent * mastery / 100;
      percentages[element] = Math.max(0, percent);
      int damage = Math.max(0, elementalBase * percentages[element] / 100);
      elementalMin[damageTypes[element]] = damage;
      elementalMax[damageTypes[element]] = damage;
    }
    int coldLength = PaladinSkills.getVengeanceColdLength(
        skill, level, name -> baseSkillLevel(entityId, name));
    int attackRating = PaladinSkills.getChargeAttackRating(skill, level,
        statInt(attacker, Stat.tohit));
    Item weapon = activeAttackWeapon(entityId);
    casting.vengeanceCombat = combatSystemResolver.calculateAttackWithContext(
        attacker, defender, true, isPlayerEntity(targetId), false,
        physicalMin, physicalMax, attackRating, false,
        elementalMin, elementalMax, coldLength, 0,
        stateList(entityId), stateList(targetId), isEntityMoving(targetId),
        weaponMastery(entityId, weapon, false), nativeDifficultyContext());
    casting.vengeanceTargetId = targetId;
    casting.vengeanceElementType = hitClassElement;
    casting.vengeancePrepared = true;
    log.info("[PALADIN_VENGEANCE] phase=start source={} target={} level={} hitClass={} "
            + "physical={}..{} elementalBase={} firePct={} coldPct={} lightningPct={} "
            + "coldLength={} attackRating={} hit={} chance={}",
        entityId, targetId, level, hitClassElement, physicalMin, physicalMax, elementalBase,
        percentages[0], percentages[1], percentages[2], coldLength, attackRating,
        casting.vengeanceCombat.hit, casting.vengeanceCombat.hitChance);
  }

  /** Native SrvDo002 Vengeance consumer; the precomputed record is applied once. */
  private void resolveVengeance(int entityId, int targetId) {
    Casting casting = mCasting.get(entityId);
    int resolvedTarget = casting != null && casting.vengeanceTargetId != Engine.INVALID_ENTITY
        ? casting.vengeanceTargetId : targetId;
    if (casting == null || !casting.vengeancePrepared || casting.vengeanceCombat == null
        || resolvedTarget == Engine.INVALID_ENTITY || !mAttributesWrapper.has(resolvedTarget)) {
      log.info("[PALADIN_VENGEANCE] phase=hit_reject source={} target={} reason=missing_record",
          entityId, resolvedTarget);
      return;
    }
    CombatSystem.CombatResult combat = casting.vengeanceCombat;
    casting.vengeancePrepared = false;
    casting.vengeanceCombat = null;
    events.dispatch(MeleeAttackEvent.obtain(
        entityId, resolvedTarget, combat.hit, combat.blocked));
    if (!combat.hit || combat.blocked) {
      if (combat.blocked) queueHitReaction(resolvedTarget, combat);
      log.info("[PALADIN_VENGEANCE] phase=hit_result source={} target={} result={} chance={}",
          entityId, resolvedTarget, combat.blocked ? "blocked" : "miss", combat.hitChance);
      return;
    }
    Attributes defender = mAttributesWrapper.get(resolvedTarget).attrs;
    StatRef hp = defender.get(Stat.hitpoints, StatRef.obtain());
    if (hp == null || hp.asFixed() <= 0f) return;
    float before = hp.asFixed();
    DamageEvent damageEvent = DamageEvent.obtainMelee(entityId, resolvedTarget,
        Math.max(0, combat.totalDamageHp()), combat.physicalDamageHp(), combat);
    DamageSettlement.prepare(world, damageEvent);
    float applied = Math.max(0f, damageEvent.damage);
    DamageSettlement.commit(world, damageEvent);
    if (hp.asFixed() < 0f) hp.set(0f);
    Item weapon = activeAttackWeapon(entityId);
    if (weapon != null) drainPlayerMeleeDurability(entityId, weapon, resolvedTarget);
    applyCombatStates(entityId, resolvedTarget, combat);
    casting.vengeanceElementType = (casting.vengeanceElementType + 1) % 3;
    mPlayer.get(entityId).vengeanceHitClass = casting.vengeanceElementType;
    log.info("[PALADIN_VENGEANCE] phase=hit_result source={} target={} result=hit hitClass={} "
            + "fire={} cold={} lightning={} damage={} hp={} -> {} nextHitClass={} chance={}",
        entityId, resolvedTarget, (casting.vengeanceElementType + 2) % 3,
        combat.elementalDamage[CombatSystem.DAMAGE_FIRE],
        combat.elementalDamage[CombatSystem.DAMAGE_COLD],
        combat.elementalDamage[CombatSystem.DAMAGE_LIGHTNING], applied, before, hp.asFixed(),
        casting.vengeanceElementType, combat.hitChance);
    if (hp.asFixed() > 0f) queueHitReaction(resolvedTarget, false);
    if (hp.asFixed() <= 0f) DamageSettlement.finishDeath(world, damageEvent);
  }

  /** Native player branch of SKILLS_SrvDo067_Charge. */
  private void resolvePlayerCharge(int entityId, int targetId) {
    Casting casting = mCasting.get(entityId);
    Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
    int resolvedTarget = targetId != Engine.INVALID_ENTITY ? targetId
        : casting != null ? casting.chargeTargetId : Engine.INVALID_ENTITY;
    if (casting == null || skill == null || skill.Id != SkillId.CHARGE
        || resolvedTarget == Engine.INVALID_ENTITY || !mAttributesWrapper.has(entityId)
        || !mAttributesWrapper.has(resolvedTarget) || !mPosition.has(entityId)
        || !mPosition.has(resolvedTarget) || !isAlive(entityId) || !isAlive(resolvedTarget)
        || !canDamageRelation(entityId, resolvedTarget, true, isPlayerEntity(resolvedTarget))) {
      log.info("[PALADIN_CHARGE] phase=hit_reject source={} target={} reason=invalid_context",
          entityId, resolvedTarget);
      return;
    }
    // SrvDo067 uses the player's live weapon range with no range bonus.
    if (!isInLiveMeleeRange(entityId, resolvedTarget)) {
      log.info("[PALADIN_CHARGE] phase=hit_reject source={} target={} reason=not_in_range",
          entityId, resolvedTarget);
      return;
    }
    Attributes attacker = mAttributesWrapper.get(entityId).attrs;
    Attributes defender = mAttributesWrapper.get(resolvedTarget).attrs;
    int level = Math.max(1, skillLevel(entityId, skill.Id));
    Item weapon = activeAttackWeapon(entityId);
    int minDamage = statInt(attacker, Stat.mindamage);
    int maxDamage = Math.max(minDamage, statInt(attacker, Stat.maxdamage));
    int attackRating = PaladinSkills.getChargeAttackRating(skill, level,
        statInt(attacker, Stat.tohit));
    CombatSystem.CombatResult combat = combatSystemResolver.calculatePrecomputedMeleeAttackWithContext(
        attacker, defender, true, isPlayerEntity(resolvedTarget), minDamage, maxDamage,
        attackRating, stateList(entityId), stateList(resolvedTarget), isEntityMoving(resolvedTarget),
        weaponMastery(entityId, weapon, false), nativeDifficultyContext());
    casting.chargeHitProcessed = true;
    casting.chargeTargetId = resolvedTarget;
    pathfinder.findPath(entityId, null);
    int bonus = Math.max(0, PaladinSkills.getChargeDamagePercent(skill, level));
    float multiplier = (100f + bonus) / 100f;
    events.dispatch(MeleeAttackEvent.obtain(
        entityId, resolvedTarget, combat.hit, combat.blocked));
    if (!combat.hit || combat.blocked) {
      if (combat.blocked) queueHitReaction(resolvedTarget, combat);
      log.info("[PALADIN_CHARGE] phase=hit_result source={} target={} result={} chance={} bonusPct={}",
          entityId, resolvedTarget, combat.blocked ? "blocked" : "miss", combat.hitChance, bonus);
      return;
    }
    StatRef hp = defender.get(Stat.hitpoints, StatRef.obtain());
    if (hp == null || hp.asFixed() <= 0f) return;
    float before = hp.asFixed();
    float totalDamage = combat.totalDamageHp() * multiplier;
    float physicalDamage = combat.physicalDamageHp() * multiplier;
    DamageEvent damageEvent = DamageEvent.obtainMelee(entityId, resolvedTarget,
        totalDamage, physicalDamage, combat, multiplier);
    DamageSettlement.prepare(world, damageEvent);
    float applied = Math.max(0f, damageEvent.damage);
    DamageSettlement.commit(world, damageEvent);
    if (hp.asFixed() < 0f) hp.set(0f);
    applyCombatStates(entityId, resolvedTarget, combat);
    log.info("[PALADIN_CHARGE] phase=hit_result source={} target={} result=hit chance={} "
            + "damage={} hp={} -> {} bonusPct={} attackRating={}", entityId, resolvedTarget,
        combat.hitChance, applied, before, hp.asFixed(), bonus, attackRating);
    if (hp.asFixed() > 0f) queueHitReaction(resolvedTarget, false);
    if (hp.asFixed() <= 0f) DamageSettlement.finishDeath(world, damageEvent);
  }

  /** D2MOO SKILLS_SrvDo067_Charge (monster branch). */
  private void resolveCharge(int entityId, int targetId) {
    if (targetId == Engine.INVALID_ENTITY || !mMonster.has(entityId)
        || !mAttributesWrapper.has(entityId) || !mAttributesWrapper.has(targetId)) {
      log.info("[MONSTER_CHARGE] phase=hit_rejected source={} target={} reason=missing_components",
          entityId, targetId);
      return;
    }
    Attributes attacker = mAttributesWrapper.get(entityId).attrs;
    Attributes defender = mAttributesWrapper.get(targetId).attrs;
    CombatSystem.CombatResult combat = combatSystemResolver.calculateMonsterChargeWithContext(
        attacker, defender, isPlayerEntity(targetId),
        stateList(entityId), stateList(targetId), isEntityMoving(targetId), nativeDifficultyContext());
    events.dispatch(MeleeAttackEvent.obtain(entityId, targetId, combat.hit, combat.blocked));
    if (!combat.hit || combat.blocked) {
      log.info("[MONSTER_CHARGE] phase=hit_result source={} target={} result={} chance={}",
          entityId, targetId, combat.blocked ? "blocked" : "miss", combat.hitChance);
      return;
    }
    Skills.Entry skill = mCasting.has(entityId)
        ? files().skills.get(mCasting.get(entityId).skillId) : null;
    int level = monsterSkillLevelFor(entityId, skill);
    int bonusPercent = Math.max(0, SkillFormula.evaluate(skill != null ? skill.calc1 : null, skill, level));
    float damage = combat.totalDamageHp() * (100f + bonusPercent) / 100f;
    StatRef hp = defender.get(Stat.hitpoints, StatRef.obtain());
    if (hp == null || hp.asFixed() <= 0f) return;
    float before = hp.asFixed();
    float damageScale = (100f + bonusPercent) / 100f;
    DamageEvent event = DamageEvent.obtainMelee(
        entityId, targetId, damage, combat.physicalDamageHp() * damageScale, combat, damageScale);
    DamageSettlement.prepare(world, event);
    DamageSettlement.commit(world, event);
    if (hp.asFixed() < 0f) hp.set(0f);
    log.info("[MONSTER_CHARGE] phase=hit_result source={} target={} result=hit baseDamage={} bonusPct={} damage={} hp={} -> {}",
        entityId, targetId, combat.totalDamageHp(), bonusPercent, event.damage, before, hp.asFixed());
    if (hp.asFixed() <= 0f) DamageSettlement.finishDeath(world, event);
  }

  /** Native player branch of SKILLS_SrvDo150_Smite. */
  private void resolvePlayerSmite(int entityId, int targetId) {
    if (targetId == Engine.INVALID_ENTITY || !mAttributesWrapper.has(entityId)
        || !mAttributesWrapper.has(targetId) || !mPosition.has(entityId)
        || !mPosition.has(targetId)) return;
    Casting casting = mCasting.get(entityId);
    Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
    if (skill == null || skill.srvdofunc != 150
        || !isInMeleeRangeAtTick(entityId, targetId, 0,
            casting != null ? casting.positionSnapshotTick : 0L)) return;
    Item shield = equippedShield(entityId);
    if (shield == null || shield.base == null) {
      log.info("[PALADIN_SMITE] phase=reject source={} target={} reason=no_shield", entityId, targetId);
      return;
    }
    Attributes attacker = mAttributesWrapper.get(entityId).attrs;
    Attributes defender = mAttributesWrapper.get(targetId).attrs;
    if (attacker == null || defender == null || !canDamageRelation(
        entityId, targetId, true, isPlayerEntity(targetId))) return;
    int level = Math.max(1, skillLevel(entityId, skill.Id));
    int min = Math.max(0, shield.base.mindam);
    int max = Math.max(min, shield.base.maxdam);
    UnitState holyShield = stateList(entityId) != null
        ? stateList(entityId).getState(StateId.HOLYSHIELD) : null;
    if (holyShield != null && holyShield.skillId >= 0) {
      Skills.Entry hs = files().skills.get(holyShield.skillId);
      int hsLevel = Math.max(1, holyShield.level);
      int[] hsDamage = PaladinSkills.getHolyShieldPhysicalDamage(hs, hsLevel);
      min += hsDamage[0];
      max += hsDamage[1];
    }
    int smiteBonus = PaladinSkills.getSmiteDamageBonus(skill, level);
    min = (int) ((long) min * (100L + smiteBonus) / 100L);
    max = (int) ((long) max * (100L + smiteBonus) / 100L);
    CombatSystem.CombatResult combat = combatSystemResolver.calculatePrecomputedMeleeAttackWithContext(
        attacker, defender, true, isPlayerEntity(targetId), min, max,
        statInt(attacker, Stat.tohit), 0, 0, stateList(entityId), stateList(targetId),
        isEntityMoving(targetId), null, true, nativeDifficultyContext());
    events.dispatch(MeleeAttackEvent.obtain(entityId, targetId, combat.hit, combat.blocked));
    if (!combat.hit || combat.blocked) {
      log.info("[PALADIN_SMITE] phase=result source={} target={} result={} chance={}",
          entityId, targetId, combat.blocked ? "blocked" : "miss", combat.hitChance);
      return;
    }
    float before = defender.get(Stat.hitpoints, StatRef.obtain()).asFixed();
    DamageEvent damageEvent = DamageEvent.obtainMelee(entityId, targetId,
        combat.totalDamageHp(), combat.physicalDamageHp(), combat);
    DamageSettlement.prepare(world, damageEvent);
    StatRef hp = defender.get(Stat.hitpoints, StatRef.obtain());
    DamageSettlement.commit(world, damageEvent);
    if (hp.asFixed() < 0f) hp.set(0f);
    int stunFrames = Math.max(0, SkillFormula.evaluate(skill.calc2, skill, level));
    if (stunFrames > 0) StatusEffectApplier.forWorld(world).applyStun(targetId, stunFrames);
    if (mPosition.has(entityId) && mPosition.has(targetId)) {
      StatusEffectApplier.forWorld(world).applyKnockback(entityId, targetId,
          mPosition.get(entityId).position.x, mPosition.get(entityId).position.y,
          mPosition.get(targetId).position.x, mPosition.get(targetId).position.y);
    }
    log.info("[PALADIN_SMITE] phase=result source={} target={} level={} shield={}..{} "
            + "damage={} hp={} -> {} stunFrames={}", entityId, targetId, level,
        min, max, damageEvent.damage, before, hp.asFixed(), stunFrames);
    if (hp.asFixed() <= 0f) DamageSettlement.finishDeath(world, damageEvent);
  }

  private Item equippedShield(int entityId) {
    if (!mPlayer.has(entityId) || mPlayer.get(entityId).data == null) return null;
    com.riiablo.save.ItemData items = mPlayer.get(entityId).data.getItems();
    if (items == null) return null;
    Item left = items.getEquipped(BodyLoc.LARM);
    if (left != null && left.type != null && left.type.is(Type.SHLD)) return left;
    Item right = items.getEquipped(BodyLoc.RARM);
    return right != null && right.type != null && right.type.is(Type.SHLD) ? right : null;
  }

  /** SrvDo064 consumes SrvSt29's mitigated record once. Self-damage executes
   * before target life loss/leech, capped by the target's current life. */
  private void resolveSacrifice(int entityId, int targetId) {
    if (!mPlayer.has(entityId) || targetId == Engine.INVALID_ENTITY
        || !mAttributesWrapper.has(entityId) || !mAttributesWrapper.has(targetId)
        || !mPosition.has(entityId) || !mPosition.has(targetId)) {
      log.info("[PALADIN_SACRIFICE] phase=hit_reject source={} target={} reason=missing_components",
          entityId, targetId);
      return;
    }
    Casting casting = mCasting.get(entityId);
    Skills.Entry skill = casting != null ? files().skills.get(casting.skillId) : null;
    if (skill == null || skill.srvdofunc != 64
        || !isInMeleeRangeAtTick(entityId, targetId, 0,
            casting != null ? casting.positionSnapshotTick : 0L)) {
      log.info("[PALADIN_SACRIFICE] phase=hit_reject source={} target={} reason=skill_or_range",
          entityId, targetId);
      return;
    }
    if (!casting.weaponSkillPrepared || casting.weaponSkillProcessed
        || casting.weaponSkillTargetId != targetId || casting.weaponSkillCombat == null) return;
    Attributes attacker = mAttributesWrapper.get(entityId).attrs;
    Attributes defender = mAttributesWrapper.get(targetId).attrs;
    if (attacker == null || defender == null || !canDamageRelation(
        entityId, targetId, true, isPlayerEntity(targetId))) return;
    int level = Math.max(1, skillLevel(entityId, skill.Id));
    CombatSystem.CombatResult combat = casting.weaponSkillCombat;
    casting.weaponSkillCombat = null;
    casting.weaponSkillPrepared = false;
    casting.weaponSkillProcessed = true;
    events.dispatch(MeleeAttackEvent.obtain(entityId, targetId, combat.hit, combat.blocked));
    if (!combat.hit || combat.blocked) {
      log.info("[PALADIN_SACRIFICE] phase=hit_result source={} target={} result={} chance={}",
          entityId, targetId, combat.blocked ? "blocked" : "miss", combat.hitChance);
      return;
    }
    float targetBefore = defender.get(Stat.hitpoints, StatRef.obtain()).asFixed();
    int selfPercent = casting.weaponSkillSelfPercent;
    int selfFixed = com.riiablo.engine.server.combat.NativeSacrificeMath.selfDamage(
        combat.physicalDamage, (int) Math.min(Integer.MAX_VALUE, Math.max(0d, targetBefore * 256d)),
        selfPercent);
    float selfDamage = selfFixed / 256f;
    if (selfFixed > 0) {
      DamageEvent self = DamageEvent.obtain(entityId, entityId, selfDamage);
      self.physicalDamage = selfDamage;
      self.suppressLeech = true;
      DamageSettlement.commit(world, self);
      DamageSettlement.finishDeath(world, self);
    }
    DamageEvent damageEvent = DamageEvent.obtainMelee(
        entityId, targetId, combat.totalDamageHp(), combat.physicalDamageHp(), combat);
    DamageSettlement.prepare(world, damageEvent);
    StatRef targetHp = defender.get(Stat.hitpoints, StatRef.obtain());
    if (targetHp != null) {
      DamageSettlement.commit(world, damageEvent);
      if (targetHp.asFixed() < 0f) targetHp.set(0f);
    }
    drainSharedMeleeDurability(entityId, activeAttackWeapon(entityId), targetId);
    applyCombatStates(entityId, targetId, combat);
    if (targetHp != null && targetHp.asFixed() > 0f) queueHitReaction(targetId, false);
    log.info("[PALADIN_SACRIFICE] phase=hit_result source={} target={} level={} "
            + "damage={} selfPct={} selfDamage={} hp={} -> {}",
        entityId, targetId, level, damageEvent.damage, selfPercent, selfDamage,
        targetBefore, targetHp != null ? targetHp.asFixed() : -1f);
    if (targetHp != null && targetHp.asFixed() <= 0f) {
      DamageSettlement.finishDeath(world, damageEvent);
    }
  }

  private static final int[] MAGGOT_OFFSET_X = {
      0, -1, -1, -1, 0, 1, 1, 1,
      0, -1, -2, -2, -2, -2, -2, -1,
      0, 1, 2, 2, 2, 2, 2, 1,
      0, -3, -3, -3, 0, 3, 3, 3};
  private static final int[] MAGGOT_OFFSET_Y = {
      -1, -1, 0, 1, 1, 1, 0, -1,
      -2, -2, -2, -1, 0, 1, 2, 2,
      2, 2, 2, 1, 0, -1, -2, -2,
      -3, -3, 0, 3, 3, 3, 0, -3};

  static float calculateMaggotHeal(float currentHp, float maxHp, int percent) {
    if (currentHp <= 0f || maxHp <= 0f) return Math.max(0f, currentHp);
    float healed = currentHp + currentHp * Math.max(0, percent) / 100f;
    return Math.min(maxHp, healed);
  }

  /** Maps world direction to the D2Common_11055 lookup index used by MaggotLay. */
  static int maggotDirectionIndex(float dx, float dy) {
    if (Math.abs(dx) < 0.0001f && Math.abs(dy) < 0.0001f) return 0;
    // D2's direction 0 points north and direction numbers advance clockwise;
    // world Y therefore uses the opposite sign from the usual atan2 X axis.
    double angle = Math.atan2(-dx, -dy);
    int direction = ((int) Math.round(angle / (Math.PI / 4.0))) & 7;
    // D2MOO byte_6FD296C8: direction -> D2Common_11055 argument.
    return new int[] {10, 8, 22, 20, 18, 16, 14, 12}[direction];
  }

  /** Returns {minPercent, maxPercent, fallbackToZakarumHeal(0/1)}. */
  static int[] resolveBestowPercentRange(Skills.Entry skill, int level) {
    return resolveBestowPercentRange(Riiablo.files, skill, level);
  }

  static int[] resolveBestowPercentRange(com.riiablo.Files files, Skills.Entry skill, int level) {
    int min = SkillFormula.evaluate(skill != null ? skill.calc1 : null, skill, level);
    int max = SkillFormula.evaluate(skill != null ? skill.calc2 : null, skill, level);
    int fallback = 0;
    if (min <= 0 && max <= 0) {
      Skills.Entry heal = files == null ? null : files.skills.get("ZakarumHeal");
      min = SkillFormula.evaluate(heal != null ? heal.calc1 : "15+5*lvl", heal, level);
      max = SkillFormula.evaluate(heal != null ? heal.calc2 : "50", heal, level);
      fallback = 1;
    }
    min = Math.max(0, Math.min(100, min));
    max = Math.max(min, Math.min(100, max));
    return new int[] {min, max, fallback};
  }

  private int monsterSkillLevelFor(int entityId, Skills.Entry skill) {
    if (!mMonster.has(entityId) || skill == null || mMonster.get(entityId).monstats == null) {
      return 1;
    }
    Monster row = mMonster.get(entityId);
    String name = skill.skill;
    String[] skills = {row.monstats.Skill1, row.monstats.Skill2, row.monstats.Skill3,
        row.monstats.Skill4, row.monstats.Skill5, row.monstats.Skill6,
        row.monstats.Skill7, row.monstats.Skill8};
    int[] levels = {row.monstats.Sk1lvl, row.monstats.Sk2lvl, row.monstats.Sk3lvl,
        row.monstats.Sk4lvl, row.monstats.Sk5lvl, row.monstats.Sk6lvl,
        row.monstats.Sk7lvl, row.monstats.Sk8lvl};
    for (int i = 0; i < skills.length; i++) {
      if (name != null && name.equals(skills[i])) return Math.max(1, levels[i]);
    }
    return 1;
  }

  private void startLeap(int entityId, int targetId, Vector2 requestedTarget) {
    startLeap(entityId, targetId, requestedTarget, true);
  }

  private void startLeap(int entityId, int targetId, Vector2 requestedTarget, boolean vault) {
    if (!mPosition.has(entityId) || mLeap.has(entityId)) {
      log.info("[MONSTER_LEAP] phase=rejected entity={} target={} reason={}",
          entityId, targetId,
          mLeap.has(entityId) ? "already_airborne" : "missing_position");
      return;
    }
    Vector2 start = mPosition.get(entityId).position;
    Vector2 target = null;
    if (targetId != Engine.INVALID_ENTITY && mPosition.has(targetId)) {
      target = mPosition.get(targetId).position;
    } else if (requestedTarget != null) {
      target = requestedTarget;
    }
    if (target == null) {
      log.info("[MONSTER_LEAP] phase=rejected entity={} target={} reason=missing_target",
          entityId, targetId);
      return;
    }

    // D2MOO SrvSt40 uses 2 * target - unit for monsters, making a sand
    // leaper vault across the target instead of landing on top of it.
    Vector2 desired = new Vector2(target);
    if (vault) desired.scl(2f).sub(start);
    int size = mSize.has(entityId) ? mSize.get(entityId).size : 0;
    Vector2 landing = new Vector2();
    if (!LeapSystem.findLanding(map, desired, size, landing)) {
      log.info("[MONSTER_LEAP] phase=rejected entity={} target={} reason=no_free_landing "
              + "desired=({}, {}) size={}",
          entityId, targetId, desired.x, desired.y, size);
      return;
    }

    pathfinder.findPath(entityId, null);
    if (mAngle.has(entityId)) mAngle.get(entityId).target.set(landing).sub(start).nor();
    float distance = start.dst(landing);
    float nativeRun = 0f;
    String monsterId = "unknown";
    if (mMonster.has(entityId) && mMonster.get(entityId).monstats != null) {
      nativeRun = mMonster.get(entityId).monstats.Run;
      monsterId = mMonster.get(entityId).monstats.Id;
    }
    if (nativeRun <= 0f && mVelocity.has(entityId)) {
      nativeRun = Math.max(mVelocity.get(entityId).runSpeed, mVelocity.get(entityId).walkSpeed);
    }
    float duration = MathUtils.clamp(distance / Math.max(8f, nativeRun), 0.18f, 0.65f);
    mLeap.create(entityId).set(start, landing, duration, targetId);
    log.info("[MONSTER_LEAP] phase=takeoff entity={} monster={} target={} start=({}, {}) "
            + "targetPos=({}, {}) desired=({}, {}) landing=({}, {}) distance={} "
            + "nativeRun={} duration={} size={}",
        entityId, monsterId, targetId, start.x, start.y, target.x, target.y,
        desired.x, desired.y, landing.x, landing.y, distance, nativeRun, duration, size);
  }

  private boolean spawnMonsterAttackMissile(int entityId, int targetId) {
    boolean positionedTarget = targetId != Engine.INVALID_ENTITY && mPosition.has(targetId);
    if (!mMonster.has(entityId) || factory == null || !mPosition.has(entityId)
        || (!positionedTarget && !mCasting.has(entityId))) {
      return false;
    }
    if (mCasting.has(entityId) && mCasting.get(entityId).skillId != SkillCodes.attack) {
      // Skills.txt projectiles are created by ServerSkillSystem from the
      // SkillDoEvent. MissA1/MissA2 belong only to the native basic attack.
      return false;
    }
    if (mCasting.has(entityId) && mCasting.get(entityId).monsterMissileCreated) {
      return true;
    }

    Monster monster = mMonster.get(entityId);
    if (monster.monstats == null) return false;
    boolean attack2 = currentMonsterAttackMode(entityId) == Engine.Monster.MODE_A2;
    String missileName = monsterAttackMissileName(entityId);
    if (missileName == null || missileName.isEmpty()) return false;

    Missiles.Entry missile = files().Missiles.get(missileName);
    if (missile == null) {
      log.warn("[MONSTER_MISSILE] lookup_failed entity={} target={} missile={}",
          entityId, targetId, missileName);
      return false;
    }

    Vector2 start = mPosition.get(entityId).position;
    Vector2 targetPosition = positionedTarget
        ? mPosition.get(targetId).position : mCasting.get(entityId).targetVec;
    Vector2 direction = new Vector2(targetPosition).sub(start);
    if (direction.isZero(0.0001f)) direction.set(1f, 0f);
    direction.nor();
    com.riiablo.codec.excel.DifficultyLevels.Entry difficulty =
        files().DifficultyLevels.get(combatDifficulty());
    int missileLevel = mMercenary.has(entityId) && mAttributesWrapper.has(entityId)
        ? Math.max(1, statInt(mAttributesWrapper.get(entityId).attrs, Stat.level))
        : difficulty == null ? 1 : difficulty.MonsterSkillBonus + 1;
    int missileId = createMonsterAttackProjectile(entityId, monster, attack2,
        missile, direction, start, missileLevel);
    if (missileId < 0) {
      log.warn("[MONSTER_MISSILE] create_failed entity={} target={} missile={}",
          entityId, targetId, missileName);
      return false;
    }
    if (mCasting.has(entityId)) mCasting.get(entityId).monsterMissileCreated = true;
    if ("quillrat1".equals(monster.monstats.BaseId)) {
      // MonsterMode::sub_6FC64790: local two-word seed reset for EACH attack.
      // The server ECS ID is our authoritative unit identity; this does not
      // claim parity with the original game's unit-allocation sequence.
      com.d2moo.common.drlg.D2Seed seed =
          new com.d2moo.common.drlg.D2Seed(0x53454953, entityId);
      int xOffset = 5, yOffset = 5;
      Vector2 target = targetPosition;
      int targetX = MathUtils.floor(target.x), targetY = MathUtils.floor(target.y);
      int[] params = monster.monstats.aip3;
      int count = params == null || params.length == 0 ? 0
          : params[MathUtils.clamp(combatDifficulty(), 0, params.length - 1)];
      for (int i = 0; i < count; i++) {
        if ((com.d2moo.common.seed.Seed.rollRandomNumber(seed) & 1) != 0) xOffset = -xOffset;
        if ((com.d2moo.common.seed.Seed.rollRandomNumber(seed) & 1) != 0) yOffset = -yOffset;
        // Supply the path-point target directly; do not change the live target
        // component. Each failed secondary still consumes its two rolls.
        int x = targetX + xOffset, y = targetY + yOffset;
        if (x == 0 || y == 0) continue; // sub_6FD11420 rejects zero target coordinates.
        Vector2 extraDirection = new Vector2(x, y).sub(start);
        if (extraDirection.isZero(0.0001f)) extraDirection.set(1f, 0f);
        createMonsterAttackProjectile(entityId, monster, attack2,
            missile, extraDirection.nor(), start, 1);
      }
    }
    log.info("[MONSTER_MISSILE] created entity={} target={} mode={} missileId={} missile={} "
            + "speed={} range={} damage={}..{} ar={} start=({}, {}) direction=({}, {})",
        entityId, targetId, attack2 ? "A2" : "A1", missileId, missile.Missile,
        missile.Vel, missile.Range, monsterAttackMinDamage(entityId),
        monsterAttackMaxDamage(entityId), monsterAttackRating(entityId),
        start.x, start.y, direction.x, direction.y);
    return true;
  }

  private int createMonsterAttackProjectile(int entityId, Monster monster, boolean attack2,
      Missiles.Entry missile, Vector2 direction, Vector2 start, int skillLevel) {
    int id = factory.createMissile(missile, direction, start, entityId, skillLevel);
    if (id >= 0 && attack2 && mMissile.has(id)) {
      // Snapshot A2 for every projectile, without overwriting shared A1 stats.
      MissileDamageResolver.applySourceAttackProfile(mMissile.get(id),
          monster.attack2MinDamage, monster.attack2MaxDamage, monster.attack2ToHit);
    }
    return id;
  }

  private boolean hasMonsterAttackMissile(int entityId) {
    return hasText(monsterAttackMissileName(entityId));
  }

  /** MonStats assigns a separate native projectile to each animation mode. */
  private String monsterAttackMissileName(int entityId) {
    if (!mMonster.has(entityId)) return null;
    Monster monster = mMonster.get(entityId);
    if (monster.monstats == null) return null;
    switch (currentMonsterAttackMode(entityId)) {
      case Engine.Monster.MODE_A1:
        return hasText(monster.monstats.MissA1)
            ? monster.monstats.MissA1 : monster.monstats.MissA2;
      case Engine.Monster.MODE_A2:
        return hasText(monster.monstats.MissA2)
            ? monster.monstats.MissA2 : monster.monstats.MissA1;
      case Engine.Monster.MODE_SC: return monster.monstats.MissC;
      case Engine.Monster.MODE_S1: return monster.monstats.MissS1;
      case Engine.Monster.MODE_S2: return monster.monstats.MissS2;
      case Engine.Monster.MODE_S3: return monster.monstats.MissS3;
      case Engine.Monster.MODE_S4: return monster.monstats.MissS4;
      default: return null;
    }
  }

  private boolean isMonsterProjectileSkill(int entityId) {
    if (!mMonster.has(entityId) || !mCasting.has(entityId)) return false;
    int skillId = mCasting.get(entityId).skillId;
    if (skillId == SkillCodes.attack) return false;
    Skills.Entry skill = files().skills.get(skillId);
    return skill != null && (hasText(skill.srvmissilea) || hasText(skill.srvmissileb)
        || hasText(skill.srvmissilec) || hasText(skill.srvmissiled)
        || hasText(skill.cltmissilea) || hasText(skill.cltmissileb)
        || hasText(skill.cltmissilec) || hasText(skill.cltmissiled));
  }

  private static boolean hasText(String value) {
    return value != null && !value.isEmpty();
  }

  private byte currentMonsterAttackMode(int entityId) {
    return mCofReference.has(entityId)
        ? mCofReference.get(entityId).mode : Engine.Monster.MODE_A1;
  }

  private int monsterAttackMinDamage(int entityId) {
    Monster monster = mMonster.has(entityId) ? mMonster.get(entityId) : null;
    if (monster == null) return 0;
    if (currentMonsterAttackMode(entityId) == Engine.Monster.MODE_A2) return monster.attack2MinDamage;
    return mAttributesWrapper.has(entityId)
        ? Math.max(0, mAttributesWrapper.get(entityId).attrs.getValue(Stat.mindamage, 0)) : 0;
  }

  private int monsterAttackMaxDamage(int entityId) {
    Monster monster = mMonster.has(entityId) ? mMonster.get(entityId) : null;
    if (monster == null) return 0;
    if (currentMonsterAttackMode(entityId) == Engine.Monster.MODE_A2) return monster.attack2MaxDamage;
    return mAttributesWrapper.has(entityId)
        ? Math.max(0, mAttributesWrapper.get(entityId).attrs.getValue(Stat.maxdamage, 0)) : 0;
  }

  private int monsterAttackRating(int entityId) {
    Monster monster = mMonster.has(entityId) ? mMonster.get(entityId) : null;
    if (monster == null) return 0;
    if (currentMonsterAttackMode(entityId) == Engine.Monster.MODE_A2) return monster.attack2ToHit;
    return mAttributesWrapper.has(entityId)
        ? Math.max(0, mAttributesWrapper.get(entityId).attrs.getValue(Stat.tohit, 0)) : 0;
  }
}
