package com.riiablo.engine.server;

import com.riiablo.engine.server.missile.NativeFirestormMotion;
import java.util.HashSet;
import java.util.Set;

import com.artemis.ComponentMapper;
import com.artemis.Aspect;
import com.artemis.utils.IntBag;
import com.artemis.annotations.Wire;
import com.riiablo.Riiablo;
import com.riiablo.attributes.Attributes;
import com.riiablo.attributes.Stat;
import com.riiablo.attributes.StatRef;
import com.riiablo.attributes.NativeStatResolver;
import com.riiablo.codec.excel.Missiles;
import com.riiablo.codec.excel.MonStats;
import com.riiablo.codec.excel.Skills;
import com.riiablo.codec.excel.States;
import com.riiablo.engine.EntityFactory;
import com.riiablo.engine.server.component.AttributesWrapper;
import com.riiablo.engine.server.component.Angle;
import com.riiablo.engine.server.component.Casting;
import com.riiablo.engine.server.component.CofReference;
import com.riiablo.engine.server.component.Missile;
import com.riiablo.engine.server.component.Monster;
import com.riiablo.engine.server.component.Mercenary;
import com.riiablo.engine.server.component.NativeTargeting;
import com.riiablo.engine.server.component.NativeAiTargetOverride;
import com.riiablo.engine.server.component.NativeUnitFlags;
import com.riiablo.engine.server.component.Player;
import com.riiablo.engine.server.component.Position;
import com.riiablo.engine.server.component.SummonedPet;
import com.riiablo.engine.server.component.UnitStates;
import com.riiablo.engine.server.component.Velocity;
import com.riiablo.engine.server.component.Corpse;
import com.riiablo.engine.server.component.MapWrapper;
import com.riiablo.engine.server.state.StateId;
import com.riiablo.engine.server.state.StateList;
import com.riiablo.engine.server.state.UnitState;
import com.riiablo.engine.server.event.SkillCastEvent;
import com.riiablo.engine.server.event.SkillDoEvent;
import com.riiablo.engine.server.event.DamageEvent;
import com.riiablo.engine.server.combat.DamageSettlement;
import com.riiablo.engine.server.event.DeathEvent;
import com.riiablo.item.Item;
import com.riiablo.item.ItemGenerator;
import com.riiablo.item.Quality;
import com.riiablo.engine.server.item.LootManager;
import com.riiablo.engine.server.item.GroundDropOwnership;
import com.riiablo.engine.server.item.GroundDropPosition;
import com.riiablo.item.BodyLoc;
import com.riiablo.item.Type;
import com.riiablo.logger.LogManager;
import com.riiablo.logger.Logger;
import com.riiablo.save.ItemData;
import com.riiablo.skill.SkillCodes;
import com.riiablo.engine.Engine;
import com.riiablo.engine.server.skill.SkillFormula;
import com.riiablo.engine.server.skill.SkillId;
import com.riiablo.engine.server.skill.NativeSkillResolver;
import com.riiablo.engine.server.skill.AmazonSkills;
import com.riiablo.engine.server.skill.AssassinSkills;
import com.riiablo.engine.server.skill.BarbarianSkills;
import com.riiablo.engine.server.skill.DruidSkills;
import com.riiablo.engine.server.skill.NecromancerSkills;
import com.riiablo.engine.server.skill.PaladinSkills;
import com.riiablo.engine.server.skill.SorceressSkills;
import com.riiablo.engine.server.skill.CorpseConsumption;
import com.riiablo.engine.server.pet.PetType;
import com.riiablo.engine.server.party.PartyManager;
import com.riiablo.engine.server.party.PvpCombatRules;
import com.riiablo.engine.server.party.CombatOwnership;
import com.riiablo.engine.server.missile.MissileDamageResolver;
import com.riiablo.engine.server.combat.CombatSystem;
import com.riiablo.engine.server.monster.MonsterRank;
import com.riiablo.map.DT1;
import com.riiablo.map.Map;
import net.mostlyoriginal.api.event.common.Subscribe;
import net.mostlyoriginal.api.system.core.PassiveSystem;

import com.badlogic.gdx.ai.utils.Collision;
import com.badlogic.gdx.ai.utils.Ray;
import com.badlogic.gdx.math.Vector2;
import com.d2moo.common.drlg.D2Seed;
import com.d2moo.common.seed.Seed;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.utils.IntSet;
import com.badlogic.gdx.utils.IntIntMap;

/**
 * Server-authoritative part of the player skill pipeline.
 *
 * <p>Actioneer owns animation state and emits skill events. This system keeps
 * validation and projectile creation on the server, while the client remains
 * responsible for presentation. Effects are created on {@link SkillDoEvent}
 * so a projectile cannot be spawned before the cast animation reaches its
 * active frame.</p>
 */
public class ServerSkillSystem extends PassiveSystem {
  private CombatSystem combatSystemResolver = new CombatSystem();
  @Wire(name = "serverContext", failOnNull = false)
  protected ServerGameplayContext serverContext;

  private com.riiablo.Files files() {
    return serverContext != null ? serverContext.files() : Riiablo.files;
  }

  private int gameSeed() {
    return serverContext != null ? serverContext.gameSeed() : Riiablo.gameSeed;
  }

  private double nativeElapsedFrames;
  private final java.util.List<FireDeathEvent> fireDeaths = new java.util.ArrayList<>();

  private static final class FireDeathEvent {
    int source;
    boolean cold;
    boolean lightning;
    double due;
    com.riiablo.engine.server.component.NativePathIdentity.Token identity;
  }

  @Subscribe
  public void onLightningEnchantedMode(com.riiablo.engine.server.event.ModeChangeEvent event) {
    if (event.mode != Engine.Monster.MODE_GH || !mMonster.has(event.entityId)) return;
    Monster monster = mMonster.get(event.entityId);
    if (!MonsterRank.isUnique(monster.rank)
        || !com.riiablo.engine.server.monster.MonsterAffix.hasAffix(monster.affixes,
            com.riiablo.engine.server.monster.MonsterAffix.LIGHTNING_ENCHANTED)) return;
    com.riiablo.engine.server.component.NativePathIdentity identity = world.getMapper(
        com.riiablo.engine.server.component.NativePathIdentity.class).get(event.entityId);
    if (identity == null || identity.token() == null) return;
    for (FireDeathEvent pending : fireDeaths) {
      if (pending.lightning && pending.identity == identity.token()) return;
    }
    FireDeathEvent pending = new FireDeathEvent();
    pending.source = event.entityId;
    pending.identity = identity.token();
    pending.due = nativeElapsedFrames + 2;
    pending.lightning = true;
    fireDeaths.add(pending);
  }

  private void resolveLightningEnchantedHit(int source) {
    Monster monster = mMonster.get(source);
    if (monster == null || nativeElapsedFrames - monster.lightningEnchantedLastFrame + .00001 < 10) return;
    monster.lightningEnchantedLastFrame = nativeElapsedFrames;
    emitLightningEnchantedBolts(source);
  }

  /** Native sub_6FC6CD30: a soft reaction releases immediately unless already GH. */
  @Subscribe
  public void onLightningEnchantedSoftHit(com.riiablo.engine.server.event.MonsterSoftHitEvent event) {
    int source = event.victim;
    if (!mMonster.has(source) || !mCofReference.has(source)) return;
    int mode = mCofReference.get(source).mode;
    if (mode == Engine.Monster.MODE_GH || mode == Engine.Monster.MODE_DT
        || mode == Engine.Monster.MODE_DD) return;
    Monster monster = mMonster.get(source);
    if (!MonsterRank.isUnique(monster.rank)
        || !com.riiablo.engine.server.monster.MonsterAffix.hasAffix(monster.affixes,
            com.riiablo.engine.server.monster.MonsterAffix.LIGHTNING_ENCHANTED)) return;
    resolveLightningEnchantedHit(source);
  }

  @Subscribe
  public void onFireEnchantedDeath(DeathEvent event) {
    if (!mMonster.has(event.victim) || !mPosition.has(event.victim)) return;
    Monster monster = mMonster.get(event.victim);
    if (monster.fireDeathExplosionScheduled || !MonsterRank.isUnique(monster.rank)
        || !com.riiablo.engine.server.monster.MonsterAffix.hasAffix(monster.affixes,
            com.riiablo.engine.server.monster.MonsterAffix.FIRE_ENCHANTED)) return;
    com.riiablo.engine.server.component.NativePathIdentity identity = world.getMapper(
        com.riiablo.engine.server.component.NativePathIdentity.class).get(event.victim);
    // Production births allocate this token. Never retain a bare recycled entity id.
    if (identity == null || identity.token() == null) return;
    monster.fireDeathExplosionScheduled = true;
    FireDeathEvent pending = new FireDeathEvent();
    pending.source = event.victim;
    pending.identity = identity.token();
    pending.due = nativeElapsedFrames + 4;
    fireDeaths.add(pending);
  }

  @Subscribe
  public void onColdEnchantedDeath(DeathEvent event) {
    if (!mMonster.has(event.victim) || !mPosition.has(event.victim)) return;
    Monster monster = mMonster.get(event.victim);
    if (monster.coldDeathNovaScheduled || !MonsterRank.isUnique(monster.rank)
        || !com.riiablo.engine.server.monster.MonsterAffix.hasAffix(monster.affixes,
            com.riiablo.engine.server.monster.MonsterAffix.COLD_ENCHANTED)) return;
    com.riiablo.engine.server.component.NativePathIdentity identity = world.getMapper(
        com.riiablo.engine.server.component.NativePathIdentity.class).get(event.victim);
    if (identity == null || identity.token() == null) return;
    monster.coldDeathNovaScheduled = true;
    FireDeathEvent pending = new FireDeathEvent();
    pending.source = event.victim;
    pending.identity = identity.token();
    pending.due = nativeElapsedFrames + 4;
    pending.cold = true;
    fireDeaths.add(pending);
  }

  /** MonUMod 18 uses missile-table damage, not the Sorceress Frost Nova skill. */
  protected void resolveColdEnchantedDeath(int source) {
    if (!mMonster.has(source) || !mPosition.has(source) || !mAttributesWrapper.has(source)) return;
    Missiles.Entry row = files().Missiles.get("coldunique");
    Missiles.Entry frost = files().Missiles.get("frostnova");
    if (row == null || frost == null) return;
    int level = Math.max(1, (int) mAttributesWrapper.get(source).attrs.getValue(Stat.level, 1) / 2);
    Vector2 origin = new Vector2(mPosition.get(source).position);
    IntSet shared = new IntSet();
    for (int i = 0; i < 64; i++) {
      Vector2 direction = new Vector2(NATIVE_NOVA_X[i], NATIVE_NOVA_Y[i]).nor();
      int id = createMissile(row, direction, origin, source, shared, level);
      if (id >= 0 && mVelocity.has(id)) {
        mVelocity.get(id).velocity.set(direction).setLength(frost.Vel);
      }
    }
  }

  static int fireDeathMaximum(int baseHp, int percentage) {
    return com.riiablo.engine.server.combat.NativeDifficultyRules
        .monsterCorpseExplosionMaximumForPercent(baseHp, percentage);
  }

  protected void resolveFireEnchantedDeath(int source) {
    if (!mMonster.has(source) || !mPosition.has(source) || !mAttributesWrapper.has(source)) return;
    Monster monster = mMonster.get(source);
    int difficulty = combatDifficulty(source, source);
    MonsterStatsCalculator.MonsterStatsInit base = new MonsterStatsCalculator.MonsterStatsInit();
    int level = (int) mAttributesWrapper.get(source).attrs.getValue(Stat.level, 1);
    if (!MonsterStatsCalculator.calculateMonsterStatsByLevel(files(), monster.monstats.hcIdx,
        1, difficulty, level, (short) 1, base)) return;
    com.riiablo.engine.server.combat.NativeCombatContext combatContext =
        nativeDifficultyContext(difficulty);
    int maximum = com.riiablo.engine.server.combat.NativeDifficultyRules
        .monsterCorpseExplosionMaximum(base.maxHP, combatContext);
    int minimum = (int) ((long) maximum * 60 / 100);
    NativeUnitRandom rng = NativeUnitRandom.monster(monster, gameSeed(), source);
    int rolled = minimum + (maximum > minimum ? rng.nextInt(maximum - minimum) : 0);
    monster.rngState = rng.state();
    Missiles.Entry row = files().Missiles.get("monstercorpseexplode");
    if (row == null || factory == null) return;
    Vector2 origin = new Vector2(mPosition.get(source).position);
    int visual = factory.createMissile(row, Vector2.X, origin, source, 1);
    if (visual < 0) return;
    if (mMissile.has(visual)) mMissile.get(visual).presentationOnly = true;
    IntBag units = world.getAspectSubscriptionManager().get(
        Aspect.all(AttributesWrapper.class, Position.class)).getEntities();
    int[] targets = java.util.Arrays.copyOf(units.getData(), units.size());
    // Native <<6 per channel is one quarter of the rolled integer in 8.8.
    // Existing direct combat helpers project this to integer damage.
    int channel = rolled / 4;
    int radius = difficulty + 4;
    for (int target : targets) {
      if (target == source || !world.getEntityManager().isActive(target)
          || !hasPositiveLife(target) || !sameZone(source, target) || isTownUnit(target)
          || !isHostile(source, target) || !mNativeUnitFlagsValid(target)
          || mPosition.get(target).position.dst2(origin) > radius * radius) continue;
      Attributes defender = mAttributesWrapper.get(target).attrs;
      StateList states = stateList(target);
      CombatSystem.CombatResult physical = combatSystemResolver.calculateNativeFixedPhysicalDamage(
          defender, mPlayer.has(target), channel, states);
      CombatSystem.CombatResult fire = combatSystemResolver.calculateNativeFixedElementalDamage(
          defender, mPlayer.has(target), false, CombatSystem.DAMAGE_FIRE, channel, 0, states, combatContext);
      DamageEvent damage = DamageEvent.obtainMissile(source, target,
          physical.totalDamage + fire.totalDamage, physical.physicalDamage, null);
      damage.fireDamage = fire.totalDamage;
      damage.absorbedLife = fire.absorbedLifeHp();
      DamageSettlement.prepare(world, damage);
      StatRef hp = defender.get(Stat.hitpoints, StatRef.obtain());
      DamageSettlement.commit(world, damage);
      if (hp.asFixed() <= 0f) {
        hp.set(0f);
        DamageSettlement.finishDeath(world, damage);
      }
    }
  }


  @Subscribe
  public void onMonsterMeleeHit(com.riiablo.engine.server.event.MeleeAttackEvent event) {
    if (event.hit && !event.blocked) onCursedMonsterHit(event.attacker);
  }

  /** MonsterUnique.cpp 0x6FC6C4F0, called after a successful monster hit,
   * including a hit whose resolved damage is zero. */
  public void onCursedMonsterHit(int source) {
    if (!mMonster.has(source) || !mPosition.has(source)
        || !mAttributesWrapper.has(source)) return;
    Monster monster = mMonster.get(source);
    if (!MonsterRank.isUnique(monster.rank)
        || !com.riiablo.engine.server.monster.MonsterAffix.hasAffix(monster.affixes,
            com.riiablo.engine.server.monster.MonsterAffix.CURSED)) return;
    NativeUnitRandom rng = NativeUnitRandom.monster(monster, gameSeed(), source);
    int roll = (int) rng.nextUnsigned();
    monster.rngState = rng.state();
    if (!cursedHitRollSucceeds(roll)) return;
    Skills.Entry skill = files().skills.get(SkillId.AMPLIFY_DAMAGE);
    if (skill == null) return;
    int level = Math.max(1, (int) mAttributesWrapper.get(source).attrs.getValue(Stat.level, 1) / 5 + 1);
    int range = Math.max(1, Math.min(40,
        SkillFormula.evaluate(skill.aurarangecalc, skill, level)));
    Vector2 center = mPosition.get(source).position;
    IntBag entities = world.getAspectSubscriptionManager().get(Aspect.all(Position.class)).getEntities();
    int[] candidates = java.util.Arrays.copyOf(entities.getData(), entities.size());
    for (int target : candidates) {
      if (center.dst2(mPosition.get(target).position) > range * range
          || !isNecromancerCurseTarget(source, target, 3, false)) continue;
      UnitStates states = mUnitStates.has(target) ? mUnitStates.get(target)
          : mUnitStates.create(target).init(world, target);
      if (states.stateList == null) states.init(world, target);
      // Unique-mod callback uses AuraLen directly; player curse difficulty
      // scaling is not applied here.
      NecromancerSkills.applyCurse(states.stateList, files().States, skill, level,
          source, null, mAttributesWrapper.has(target) ? mAttributesWrapper.get(target).attrs : null,
          mPlayer.has(target) || mMercenary.has(target));
    }
  }

  static boolean cursedHitRollSucceeds(int roll) { return (roll & 3) != 0; }
  /** MonsterUnique suicide modifier: one direct packet, visual missile only. */
  public void resolveSuicideExplosion(int source, int coldLength, int radius, long seedRoll) {
    if (!mMonster.has(source) || !mAttributesWrapper.has(source) || !mPosition.has(source)) return;
    Monster owner = mMonster.get(source);
    MonsterStatsCalculator.MonsterStatsInit base = new MonsterStatsCalculator.MonsterStatsInit();
    int difficulty = combatDifficulty(source, source);
    int level = (int) mAttributesWrapper.get(source).attrs.getValue(Stat.level, 1);
    if (!MonsterStatsCalculator.calculateMonsterStatsByLevel(files(), owner.monstats.hcIdx,
        1, difficulty, level, (short) 8, base)) return;
    int span = base.A1MaxD - base.A1MinD;
    int raw = base.A1MinD + (span > 0 ? (int) (seedRoll % span) : 0);
    String name = coldLength == 1 ? "suicidefireexplode"
        : coldLength < 2 ? "suicidecorpseexplode" : "suicideiceexplode";
    Missiles.Entry row = files().Missiles.get(name);
    if (row == null || factory == null) return;
    Vector2 origin = mPosition.get(source).position;
    int visual = factory.createMissile(row, new Vector2(1, 0), origin, source, 1);
    if (visual < 0) return;
    if (mMissile.has(visual)) mMissile.get(visual).presentationOnly = true;
    IntBag units = world.getAspectSubscriptionManager().get(
        Aspect.all(AttributesWrapper.class, Position.class)).getEntities();
    // Damage callbacks may mutate subscriptions; freeze the affected candidate ids.
    int[] candidates = java.util.Arrays.copyOf(units.getData(), units.size());
    for (int target : candidates) {
      if (target == source || !world.getEntityManager().isActive(target)
          || (!mPlayer.has(target) && !mMonster.has(target) && !mMercenary.has(target))
          || !hasPositiveLife(target) || !sameZone(source, target)
          || isTownUnit(target) || !isHostile(source, target) || !mNativeUnitFlagsValid(target)
          || mPosition.get(target).position.dst2(origin) > (long) radius * radius) continue;
      Attributes defender = mAttributesWrapper.get(target).attrs;
      StateList states = stateList(target);
      boolean player = mPlayer.has(target);
      CombatSystem.CombatResult physical = combatSystemResolver.calculateNativeFixedPhysicalDamage(
          defender, player, raw, states);
      CombatSystem.CombatResult elemental = coldLength <= 0 ? new CombatSystem.CombatResult()
          : combatSystemResolver.calculateNativeFixedElementalDamage(defender, player, false,
              coldLength == 1 ? CombatSystem.DAMAGE_FIRE : CombatSystem.DAMAGE_COLD,
              raw, 0, states, nativeDifficultyContext(difficulty));
      StatRef hp = defender.get(Stat.hitpoints, StatRef.obtain());
      DamageEvent damage = DamageEvent.obtainMissile(source, target,
          physical.totalDamage + elemental.totalDamage, physical.physicalDamage, null);
      damage.withElementalDamage(elemental, 1f);
      DamageSettlement.prepare(world, damage);
      DamageSettlement.commit(world, damage);
      if (hp.asFixed() <= 0f) {
        hp.set(0f);
        DamageSettlement.finishDeath(world, damage);
      } else if (coldLength >= 2) {
        int duration = combatSystemResolver.resolveColdLengthBeforeState(defender,
            player, coldLength, 0, states, nativeDifficultyContext(difficulty));
        if (duration > 0) com.riiablo.engine.server.combat.StatusEffectApplier.forWorld(world)
            .applyCold(target, duration, source);
      }
    }
  }

  /** Native MONSTERUNIQUE_CastBugLightningMissile: eight charged-bolt missiles
   * emitted from a scarab carrying MonUMod 20 after a real damaging hit. */
  public void emitScarabChargedBolts(int source) {
    if (!mMonster.has(source) || !mPosition.has(source) || factory == null) return;
    Missiles.Entry row = files() == null || files().Missiles == null
        ? null : files().Missiles.get("buglightning");
    if (row == null) return;
    int level = mAttributesWrapper.has(source)
        ? Math.max(1, mAttributesWrapper.get(source).attrs.get(Stat.level, StatRef.obtain()).asInt())
        : 1;
    int created = emitNativeMonsterChargedBolts(source, row, level);
    log.info("[SCARAB_BOLTS] source={} missile=buglightning created={}", source, created);
  }

  /** Native MONSTERUNIQUE_CastLightUniqueMissile for Lightning Enchanted
   * uniques: two bolts along each cardinal direction. */
  public void emitLightningEnchantedBolts(int source) {
    if (!mMonster.has(source) || !mPosition.has(source) || factory == null) return;
    Missiles.Entry row = files() == null || files().Missiles == null
        ? null : files().Missiles.get("lightunique");
    if (row == null) return;
    int level = mAttributesWrapper.has(source)
        ? Math.max(1, mAttributesWrapper.get(source).attrs.get(Stat.level, StatRef.obtain()).asInt() / 2)
        : 1;
    emitNativeMonsterChargedBolts(source, row, level);
  }

  /** MonsterUnique's cardinal pairs, initialized by SkillSor's charged-bolt seed policy. */
  private int emitNativeMonsterChargedBolts(int source, Missiles.Entry row, int level) {
    Vector2 position = mPosition.get(source).position;
    int x = MathUtils.floor(position.x), y = MathUtils.floor(position.y);
    Vector2 origin = new Vector2(x, y);
    int[] dx = {0, 1, 0, -1}, dy = {-1, 0, 1, 0};
    int created = 0;
    for (int i = 0; i < 4; i++) {
      int main = AssassinTrapSystem.chargedBoltMainDirection(x, y, x + dx[i], y + dy[i]);
      for (int ordinal = 0; ordinal < 2; ordinal++) {
        long seed = AssassinTrapSystem.chargedBoltRoll(x + ordinal, 666);
        Vector2 direction = AssassinTrapSystem.chargedBoltVector(
            AssassinTrapSystem.chargedBoltDirection(main, (int) seed), new Vector2());
        int id = createMissile(row, direction, origin, source, null, level);
        if (id < 0 || !mMissile.has(id)) continue;
        Missile bolt = mMissile.get(id);
        bolt.chargedBoltPath = true;
        bolt.chargedBoltMainDirection = main;
        bolt.chargedBoltSeedLow = (int) seed;
        bolt.chargedBoltSeedHigh = (int) (seed >>> 32);
        bolt.chargedBoltNextTurnDistance = 2f;
        bolt.chargedBoltTargetX = x + dx[i];
        bolt.chargedBoltTargetY = y + dy[i];
        bolt.nativeLifetimeFrames = Missile.chargedBoltLifetimeFrames(row, level);
        bolt.range = Math.min(77f, Math.max(1f, bolt.range));
        created++;
      }
    }
    return created;
  }
  private static final Logger log = LogManager.getLogger(ServerSkillSystem.class);
  private static final float MULTI_MISSILE_SPREAD_RADIANS = 0.12f;
  private static final int NOVA_MISSILE_COUNT = 64;
  /** Exact target offsets used by D2Game {@code sub_6FD14170}. */
  private static final int[] NATIVE_NOVA_X = {
      30, 29, 29, 28, 27, 26, 24, 23, 21, 19, 16, 14, 11, 8, 5, 2,
      0, -2, -5, -8, -11, -14, -16, -19, -21, -23, -24, -26, -27, -28, -29, -29,
      -30, -29, -29, -28, -27, -26, -24, -23, -21, -19, -16, -14, -11, -8, -5, -2,
      0, 2, 5, 8, 11, 14, 16, 19, 21, 23, 24, 26, 27, 28, 29, 29
  };
  private static final int[] NATIVE_NOVA_Y = {
      0, 2, 5, 8, 11, 14, 16, 19, 21, 23, 24, 26, 27, 28, 29, 29,
      30, 29, 29, 28, 27, 26, 24, 23, 21, 19, 16, 14, 11, 8, 5, 2,
      0, -2, -5, -8, -11, -14, -16, -19, -21, -23, -24, -26, -27, -28, -29, -29,
      -30, -29, -29, -28, -27, -26, -24, -23, -21, -19, -16, -14, -11, -8, -5, -2
  };
  private static final float CHAIN_LIGHTNING_JUMP_RANGE2 = 13f * 13f;
  private final boolean monstersOnly;
  private com.riiablo.engine.server.item.AuthoritativeItemMoveService skillItemMoves =
      new com.riiablo.engine.server.item.AuthoritativeItemMoveService();
  @com.artemis.annotations.SkipWire
  private java.util.function.IntConsumer skillInventoryChanged = entity -> {};

  /** Dedicated hosts share item revisions and publish the resulting inventory snapshot. */
  public void configureSkillItemMoves(
      com.riiablo.engine.server.item.AuthoritativeItemMoveService service,
      java.util.function.IntConsumer inventoryChanged) {
    skillItemMoves = java.util.Objects.requireNonNull(service, "service");
    skillInventoryChanged = java.util.Objects.requireNonNull(inventoryChanged, "inventoryChanged");
  }
  private final Ray<Vector2> auraRay = new Ray<>(new Vector2(), new Vector2());
  private final Collision<Vector2> auraCollision =
      new Collision<>(new Vector2(), new Vector2());
  /** Native Cast Delay survives removal of the transient Casting component. */
  private final IntIntMap poisonJavelinDelayFrames = new IntIntMap();
  /** Native Blade Fury Param4 cadence survives removal of the transient cast. */
  private final IntIntMap bladeFuryDelayFrames = new IntIntMap();

  public ServerSkillSystem() {
    this(false);
  }

  /** Local games use this mode because legacy player presentation owns its projectiles. */
  public ServerSkillSystem(boolean monstersOnly) {
    this.monstersOnly = monstersOnly;
  }

  @Override
  protected void processSystem() {
    nativeElapsedFrames += Math.max(0f, world.delta) * 25.0;
    java.util.List<FireDeathEvent> ready = new java.util.ArrayList<>();
    for (java.util.Iterator<FireDeathEvent> it = fireDeaths.iterator(); it.hasNext();) {
      FireDeathEvent pending = it.next();
      if (!pending.identity.isCurrent(world, pending.source)) { it.remove(); continue; }
      if (nativeElapsedFrames + .00001 >= pending.due) { ready.add(pending); it.remove(); }
    }
    // Death explosions may enqueue more deaths; resolve outside the queue iterator.
    for (FireDeathEvent pending : ready) {
      if (pending.identity.isCurrent(world, pending.source)) {
        if (pending.lightning) resolveLightningEnchantedHit(pending.source);
        else if (pending.cold) resolveColdEnchantedDeath(pending.source);
        else resolveFireEnchantedDeath(pending.source);
      }
    }
    int elapsed = Math.max(1, Math.round(world.delta * 25f));
    IntIntMap.Entries entries = poisonJavelinDelayFrames.entries();
    while (entries.hasNext) {
      IntIntMap.Entry entry = entries.next();
      int remaining = entry.value - elapsed;
      if (remaining <= 0) poisonJavelinDelayFrames.remove(entry.key, 0);
      else poisonJavelinDelayFrames.put(entry.key, remaining);
    }
    IntIntMap.Entries bladeEntries = bladeFuryDelayFrames.entries();
    while (bladeEntries.hasNext) {
      IntIntMap.Entry entry = bladeEntries.next();
      int remaining = entry.value - elapsed;
      if (remaining <= 0) bladeFuryDelayFrames.remove(entry.key, 0);
      else bladeFuryDelayFrames.put(entry.key, remaining);
    }
  }

  /**
   * PassiveSystem disables its per-frame processing by default.  Poison and
   * Plague Javelin keep a native Cast Delay in this system, so wake the system
   * only while at least one caster has an active delay timer.
   */
  @Override
  protected boolean checkProcessing() {
    // LE compares absolute game frames even when no callback or cast delay is queued.
    return true;
  }

  @Override
  protected void initialize() {
    if (serverContext != null) combatSystemResolver = new CombatSystem(
        NativeRng.forUnit(serverContext.gameSeed(), 3));

    itemGenerator = world.getSystem(ItemGenerator.class);
    barbarianLoot = new LootManager(serverContext);
  }

  protected ComponentMapper<AttributesWrapper> mAttributesWrapper;
  protected ComponentMapper<Angle> mAngle;
  protected ComponentMapper<Casting> mCasting;
  protected ComponentMapper<com.riiablo.engine.server.component.Sequence> mSequence;
  protected ComponentMapper<com.riiablo.engine.server.component.SkillRandom> mSkillRandom;
  protected ComponentMapper<Player> mPlayer;
  protected ComponentMapper<Monster> mMonster;
  protected ComponentMapper<Mercenary> mMercenary;
  protected ComponentMapper<CofReference> mCofReference;
  protected ComponentMapper<Position> mPosition;
  protected ComponentMapper<Missile> mMissile;
  protected ComponentMapper<Velocity> mVelocity;
  protected ComponentMapper<com.riiablo.engine.server.component.Pathfind> mPathfind;
  private volatile int mercenaryMissileCount;
  private volatile int mercenarySkillDoCount;
  private volatile int mercenaryConfiguredMissiles;
  private volatile int mercenaryLastSrvDoFunc;
  protected ComponentMapper<UnitStates> mUnitStates;
  protected ComponentMapper<NativeUnitFlags> mNativeUnitFlags;
  protected ComponentMapper<NativeAiTargetOverride> mNativeAiTargetOverride;
  protected ComponentMapper<SummonedPet> mSummonedPet;
  protected ComponentMapper<Corpse> mCorpse;
  protected ComponentMapper<MapWrapper> mMapWrapper;
  protected ComponentMapper<com.riiablo.engine.server.component.Object> mObject;
  protected ComponentMapper<com.riiablo.engine.server.component.Item> mItem;
  protected net.mostlyoriginal.api.event.common.EventSystem events;

  /** Item generator is wired by both local and dedicated server worlds. */
  @com.artemis.annotations.SkipWire
  protected ItemGenerator itemGenerator;
  private LootManager barbarianLoot;

  @com.artemis.annotations.Wire(name = "partyManager", failOnNull = false)
  protected PartyManager partyManager;

  /** Registered as "factory" by D2GS. */
  @Wire(name = "factory")
  protected EntityFactory factory;

  @Wire(name = "map", failOnNull = false)
  protected Map map;

  @Subscribe
  public void onSkillCast(SkillCastEvent event) {
    // Monsters use their existing AI/casting path and do not have player mana.
    if (!mPlayer.has(event.entityId)) return;

    Skills.Entry skill = files().skills.get(event.skillId);
    if (skill == null) {
      reject(event, 7, "skill data is missing");
      return;
    }

    boolean unsummonSkill = isUnsummonSkill(skill, event.skillId);
    // D2MOO SKILLS_SrvSt03_Unsummon performs this ownership and PetType flag
    // check before the animation is accepted.  Do it before generic hostile
    // target validation because the target is intentionally a friendly unit.
    if (unsummonSkill) {
      if (!isValidUnsummonTarget(event.entityId, event.targetId)) {
        reject(event, 3, "Unsummon requires the caster's unsummonable pet");
        log.info("[UNSUMMON] phase=cast_reject source={} target={} reason=ownership_or_pettype",
            event.entityId, event.targetId);
        return;
      }
    }

    Player player = mPlayer.get(event.entityId);
    if (!unsummonSkill && event.targetId >= 0 && (mPlayer.has(event.targetId)
        || mMercenary.has(event.targetId) || mSummonedPet.has(event.targetId))
        && !PvpCombatRules.canTarget(partyManager, event.entityId,
            playerAlignmentOwner(event.targetId), true, true)) {
      reject(event, 8, "target player or owned unit is not hostile");
      log.info("[PVP] phase=skill_reject source={} target={} skill={} reason=not_hostile",
          event.entityId, event.targetId, event.skillId);
      return;
    }
    boolean corpseSkill = NativeSkillResolver.requiresCorpse(skill);
    if (!unsummonSkill && event.targetId >= 0 && mMonster.has(event.targetId) && !corpseSkill
        && mNativeUnitFlags.has(event.targetId)
        && !NativeTargeting.isValidCombatTarget(mNativeUnitFlags.get(event.targetId))) {
      reject(event, 8, "target is not a native combat target");
      log.info("[SKILL_CAST] phase=reject source={} target={} skill={} reason=native_target_flags",
          event.entityId, event.targetId, event.skillId);
      return;
    }
    int skillLevel = player.data != null ? player.data.getSkill(event.skillId) : 1;
    if (mUnitStates.has(event.entityId)
        && mUnitStates.get(event.entityId).stateList != null) {
      skillLevel += mUnitStates.get(event.entityId).stateList.getTotalSkillModifier();
    }
    skillLevel = Math.max(1, skillLevel);
    int casterLevel = 1;
    Attributes attrs = mAttributesWrapper.has(event.entityId)
        ? mAttributesWrapper.get(event.entityId).attrs : null;
    if (attrs == null) {
      reject(event, 7, "caster attributes are missing");
      return;
    }
    StatRef level = attrs.get(Stat.level, StatRef.obtain());
    if (level != null) casterLevel = Math.max(1, level.asInt());
    int validation = NativeSkillResolver.validatePlayerCast(files(),
        player.data, skill, skillLevel, casterLevel);
    if (validation != NativeSkillResolver.OK) {
      String reason;
      switch (validation) {
        case NativeSkillResolver.WRONG_CLASS: reason = "skill does not belong to character class"; break;
        case NativeSkillResolver.MISSING_PREREQUISITE: reason = "skill prerequisite is missing"; break;
        case NativeSkillResolver.LEVEL_TOO_LOW: reason = "caster level is below skill requirement"; break;
        default: reason = "skill has not been learned"; break;
      }
      reject(event, validation, reason);
      return;
    }

    // Native D2 rejects skills whose Skills.txt InTown bit is clear while the
    // caster is in a town.  Keep this authoritative check alongside the
    // client red-tint gate so a forged network cast cannot bypass the UI.
    if (isTownUnit(event.entityId) && !NativeSkillResolver.isAllowedInTown(files(), skill)) {
      reject(event, 3, "skill is not usable in town");
      log.info("[SKILL_CAST] phase=reject source={} skill={} reason=town_in_town_flag",
          event.entityId, skill.skill);
      return;
    }

    // Poison Javelin and Plague Javelin use Skills.txt's native Cast Delay.
    // This cannot live in Casting: that component is removed when the attack
    // animation finishes, while D2 keeps the delay on the caster.
    if (AmazonSkills.isPoisonJavelin(skill)) {
      int remaining = poisonJavelinDelayFrames.get(event.entityId, 0);
      if (remaining > 0) {
        reject(event, 2, "poison javelin cast delay");
        log.info("[AMAZON_POISON_DELAY] phase=reject entity={} skill={} remaining={}",
            event.entityId, event.skillId, remaining);
        return;
      }
    }

    UnitStates casterStates = mUnitStates.has(event.entityId)
        ? mUnitStates.get(event.entityId) : null;
    StateList casterStateList = casterStates != null ? casterStates.stateList : null;
    if (skill.srvdofunc == 47 && casterStateList != null
        && casterStateList.hasState(StateId.CLOAK_OF_SHADOWS)) {
      reject(event, 2, "Cloak of Shadows is already active");
      return;
    }
    if (skill.srvstfunc == 22 && !validPsychicTarget(event.entityId, event.targetId)) {
      reject(event, 8, "Psychic Hammer requires a living non-town unit target");
      return;
    }
    boolean transformed = casterStateList != null
        && (casterStateList.hasState(StateId.WOLF) || casterStateList.hasState(StateId.BEAR));
    if ((skill.restrict == 2 || transformed)
        && !DruidSkills.isSkillAllowedInCurrentShape(skill, casterStateList)) {
      reject(event, 10, "skill is restricted to the current druid shape");
      log.info("[DRUID_SHAPE_RESTRICT] phase=cast_reject source={} skill={} restrict={} "
              + "wolf={} bear={}",
          event.entityId, skill.skill, skill.restrict,
          casterStateList != null && casterStateList.hasState(StateId.WOLF),
          casterStateList != null && casterStateList.hasState(StateId.BEAR));
      return;
    }

    if (corpseSkill) {
      boolean requiresMonster = skill.srvdofunc == 31 || skill.srvdofunc == 55
          || skill.srvdofunc == 58 || skill.srvdofunc == 63
          || skill.srvdofunc == 72
          || skill.srvdofunc == 75;
      if (!selectableCorpse(event.targetId)
          || requiresMonster && !mMonster.has(event.targetId)
          || (skill.srvdofunc == 31 || skill.srvdofunc == 55
              || skill.srvdofunc == 58 || skill.srvdofunc == 63)
              && isTownCorpse(event.targetId)
          || skill.srvdofunc == 58 && !isReviveableMonster(event.targetId)) {
        reject(event, 3, "skill requires a selectable monster corpse");
        log.info("[CORPSE_SKILL] phase=cast_reject source={} target={} skill={} reason=corpse_eligibility",
            event.entityId, event.targetId, skill.skill);
        return;
      }
    }

    if (skill.srvdofunc == 57 && !isValidIronGolemItem(event.targetId)) {
      reject(event, 3, "Iron Golem requires an identified metal ground item");
      log.info("[NECRO_IRON_GOLEM] phase=cast_reject source={} item={} reason=item_eligibility",
          event.entityId, event.targetId);
      return;
    }

    if (NecromancerSkills.isBoneWall(skill)) {
      Vector2 target = castTargetPoint(event);
      if (target == null || invalidBoneWallPoint(event.entityId, target)) {
        reject(event, 3, "Bone Wall requires a valid non-town ground position");
        log.info("[NECRO_BONE_WALL] phase=cast_reject source={} target={} reason=ground_or_town",
            event.entityId, target);
        return;
      }
    }
    if (NecromancerSkills.isBonePrison(skill)
        && (event.targetId < 0 || !mPosition.has(event.targetId)
            || isTownUnit(event.targetId))) {
      reject(event, 3, "Bone Prison requires a non-town unit target");
      log.info("[NECRO_BONE_PRISON] phase=cast_reject source={} target={} reason=unit_or_town",
          event.entityId, event.targetId);
      return;
    }

    // Native SrvDo080 has no ground-target fallback: it obtains the caster's
    // selected Unit and fails before creating the delay missile when absent.
    if (PaladinSkills.isFistOfTheHeavens(skill)
        && (event.targetId < 0 || !mPosition.has(event.targetId)
            || !hasPositiveLife(event.targetId)
            || !isHostile(event.entityId, event.targetId))) {
      reject(event, 8, "Fist of the Heavens requires a living hostile unit target");
      log.info("[FIST_OF_HEAVENS] phase=cast_reject source={} target={} reason=unit_target",
          event.entityId, event.targetId);
      return;
    }

    ItemData items = player.data != null ? player.data.getItems() : null;
    if (NativeSkillResolver.isAmazonJavelinSkill(skill)
        && (items == null || items.getEquippedJavelinWeapon() == null)) {
      reject(event, 9, "Amazon javelin/spear skill requires an equipped javelin or spear");
      log.info("[AMAZON_WEAPON] phase=cast_reject source={} skill={} reason=requires_javelin_or_spear",
          event.entityId, skill.skill);
      return;
    }
    if (NativeSkillResolver.consumesJavelinQuantity(skill)
        && !hasQuantity(items.getEquippedThrowableWeapon())) {
      reject(event, 9, "Amazon javelin quantity is empty");
      log.info("[JAVELIN_AMMO] phase=cast_reject entity={} skill={} reason=empty_quantity",
          event.entityId, skill.skill);
      return;
    }
    if (NecromancerSkills.isPoisonDagger(skill)) {
      Item weapon = activeMeleeWeapon(items);
      if (!NecromancerSkills.isPoisonDaggerWeapon(weapon)) {
        reject(event, 9, "Poison Dagger requires an equipped melee dagger");
        log.info("[NECRO_POISON_DAGGER] phase=cast_reject source={} skill={} "
                + "weapon={} reason=requires_dagger",
            event.entityId, event.skillId, weapon != null ? weapon.code : "none");
        return;
      }
      if (event.targetId < 0 || !hasPositiveLife(event.targetId)
          || isTownUnit(event.targetId)) {
        reject(event, 8, "Poison Dagger requires a living non-town target");
        log.info("[NECRO_POISON_DAGGER] phase=cast_reject source={} target={} "
                + "reason=invalid_or_town_target",
            event.entityId, event.targetId);
        return;
      }
    }
    Item rangedWeapon = items != null ? items.getEquippedRangedWeapon() : null;
    if (isAmazonBowSkill(skill) && rangedWeapon == null) {
      reject(event, 9, "skill requires an equipped bow or crossbow");
      return;
    }
    if (requiresRangedAmmo(skill, rangedWeapon)) {
      Item ammo = items.getEquippedAmmo(rangedWeapon);
      if (!hasQuantity(ammo)) {
        reject(event, 9, ammo == null
            ? "matching arrow or bolt quiver is not equipped"
            : "equipped arrow or bolt quiver is empty");
        log.info("[RANGED_AMMO] phase=cast_reject entity={} skill={} weapon={} ammo={} reason={}",
            event.entityId, event.skillId, rangedWeapon.code,
            ammo != null ? ammo.code : "none", ammo == null ? "missing" : "empty");
        return;
      }
    }

    StatRef mana = attrs.get(Stat.mana, StatRef.obtain());
    if (mana == null) {
      reject(event, 1, "caster has no mana stat");
      return;
    }

    boolean bladeFury = isBladeFurySkill(skill);
    // Inferno/Arctic Blast consume after SrvSt11 succeeds, because StartMana is
    // tested before that native consume and a refresh executes DoInferno first.
    float manaCost = bladeFury || isInfernoChannelSkill(skill)
        ? 0f : NativeSkillResolver.manaCost(skill, skillLevel);
    if (event.targetId == Engine.INVALID_ENTITY
        && NativeSkillResolver.isTargetableOnly(files(), skill)
        && skill.srvstfunc != 38) {
      // Shift-forced target-only attacks retain their presentation animation,
      // but no valid skill execution occurred and native D2 spends no mana.
      // SrvSt38 is different: Whirlwind executes a real coordinate-targeted
      // skill move even though its native row also has TargetableOnly set.
      manaCost = 0f;
    }
    event.manaCost = manaCost;
    if ((bladeFury || isInfernoChannelSkill(skill)) && !bladeFuryStateActive(event.entityId)
        && !NativeSkillResolver.hasEnoughMana(mana.asFixed(), Math.max(0, skill.startmana))) {
      reject(event, 1, "not enough channel start mana");
      return;
    }
    boolean bloodMana = com.riiablo.engine.server.skill.BloodMana.active(casterStateList);
    if (!bloodMana && !NativeSkillResolver.hasEnoughMana(mana.asFixed(), manaCost)) {
      reject(event, 1, "not enough mana");
      return;
    }
    if (manaCost > 0) {
      if (bloodMana) {
        if (!com.riiablo.engine.server.skill.BloodMana.consumeLife(attrs, casterStateList, manaCost)) {
          reject(event, 1, "not enough life for Blood Mana");
          return;
        }
      } else {
        mana.sub(manaCost);
      }
      log.debug("Server skill accepted: entity={}, skill={}, level={}, manaCost={}, manaLeft={}",
          event.entityId, event.skillId, skillLevel, manaCost, mana.asFixed());
    }
    if (AmazonSkills.isPoisonJavelin(skill)) {
      int delay = nativeCastDelayFrames(skill);
      if (delay > 0) {
        poisonJavelinDelayFrames.put(event.entityId, delay);
        log.info("[AMAZON_POISON_DELAY] phase=start entity={} skill={} delay={}",
            event.entityId, event.skillId, delay);
      }
    }
  }

  private int nativeCastDelayFrames(Skills.Entry skill) {
    if (skill == null || files() == null || files().NativeSkills == null) return 0;
    com.riiablo.codec.excel.NativeSkills.Entry row =
        files().NativeSkills.get(skill.Id);
    Integer delay = row == null ? null : row.integer("delay");
    return delay == null ? 0 : Math.max(0, delay);
  }

  static boolean isBladeFurySkill(Skills.Entry skill) {
    return skill != null && (skill.Id == SkillId.BLADE_FURY
        || "Blade Fury".equalsIgnoreCase(skill.skill)
        || skill.srvstfunc == 26 && skill.srvdofunc == 48);
  }

  static boolean isInfernoChannelSkill(Skills.Entry skill) {
    return skill != null && skill.srvstfunc == 11 && skill.srvdofunc == 19
        && (skill.Id == SkillId.INFERNO || skill.Id == SkillId.ARCTIC_BLAST);
  }

  private boolean bladeFuryStateActive(int entityId) {
    return mUnitStates.has(entityId)
        && mUnitStates.get(entityId).stateList != null
        && mUnitStates.get(entityId).stateList.hasState(StateId.INFERNO);
  }

  private static Item activeMeleeWeapon(ItemData items) {
    if (items == null) return null;
    Item right = items.getEquipped(BodyLoc.RARM);
    return right != null ? right : items.getEquipped(BodyLoc.LARM);
  }

  private boolean isTownUnit(int entityId) {
    if (!mMapWrapper.has(entityId)) return false;
    MapWrapper wrapper = mMapWrapper.get(entityId);
    return wrapper != null && wrapper.zone != null && wrapper.zone.isTown();
  }

  private Vector2 castTargetPoint(SkillCastEvent event) {
    if (event.targetId >= 0 && mPosition.has(event.targetId)) {
      return new Vector2(mPosition.get(event.targetId).position);
    }
    return event.targetVec != null ? new Vector2(event.targetVec) : null;
  }

  private boolean invalidBoneWallPoint(int source, Vector2 target) {
    if (target == null || !Float.isFinite(target.x) || !Float.isFinite(target.y)) return true;
    if (!mMapWrapper.has(source)) return false;
    MapWrapper wrapper = mMapWrapper.get(source);
    if (wrapper == null || wrapper.map == null) return false;
    com.riiablo.map.Map.Zone zone = wrapper.map.getZone(target);
    return zone == null || zone.isTown();
  }

  private boolean hasPositiveLife(int entityId) {
    if (!mAttributesWrapper.has(entityId)) return false;
    Attributes attrs = mAttributesWrapper.get(entityId).attrs;
    StatRef life = attrs != null ? attrs.get(Stat.hitpoints, StatRef.obtain()) : null;
    return life != null && life.asFixed() > 0f;
  }

  @Subscribe
  public void onSkillDo(SkillDoEvent event) {
    if (mMercenary.has(event.entityId)) mercenarySkillDoCount++;
    if (mPlayer.has(event.entityId)) {
      com.badlogic.gdx.Gdx.app.log("ServerSkillSystem", String.format(
          "[SKILL_DO] phase=receive entity=%d skill=%d target=%d srvDoFunc=%d cltDoFunc=%d",
          event.entityId, event.skillId, event.targetId, event.srvdofunc, event.cltdofunc));
    }
    if (!mPosition.has(event.entityId)) return;
    if (!mPlayer.has(event.entityId) && !mMonster.has(event.entityId)
        && !mMercenary.has(event.entityId)) return;
    Skills.Entry skill = files().skills.get(event.skillId);
    if (skill == null) return;
    if (skill.Id == SkillId.DOUBLE_THROW) {
      spawnDoubleThrow(event, skill);
      return;
    }
    if (skill.srvdofunc == 137) {
      applyFenrisRage(event, skill);
      return;
    }
    if (skill.Id == 286) { // Native Baal Monster Spawn: stationary target controller.
      Missiles.Entry row = files().Missiles.get(skill.srvmissile);
      if (row == null || row.pSrvHitFunc != 54) return;
      Vector2 origin = resolveTargetPoint(event, mPosition.get(event.entityId).position, new Vector2());
      int level = Math.max(1, getSkillLevel(event.entityId, skill.Id));
      int id = createMissile(row, Vector2.X, origin, event.entityId, null, level);
      if (id >= 0 && mMissile.has(id)) {
        Missile controller = mMissile.get(id);
        controller.skillId = skill.Id;
        com.riiablo.engine.server.quest.Act5QuestSystem quests = world.getSystem(
            com.riiablo.engine.server.quest.Act5QuestSystem.class);
        controller.nativeBaalWave = quests == null ? -1 : quests.pendingBaalWaveForAi();
        com.riiablo.engine.server.component.NativePathIdentity identity = world.getMapper(
            com.riiablo.engine.server.component.NativePathIdentity.class).get(event.entityId);
        controller.nativeBaalOwnerIdentity = identity == null ? null : identity.token();
        controller.damageLevel = level;
        controller.range = 0f;
        controller.nativeLifetimeFrames = Missile.nativeRangeFrames(row, level);
        if (mVelocity.has(id)) mVelocity.get(id).velocity.setZero();
      }
      return;
    }
    if (skill.srvdofunc == 134) {
      applySiegeBeastStomp(event, skill);
      return;
    }
    if (skill.srvdofunc == 131) {
      int target = event.targetId;
      if (target < 0 || !hasPositiveLife(target)) return;
      com.riiablo.codec.excel.States.Entry definition = files().States.get(skill.auratargetstate);
      if (definition == null) return;
      int level = getSkillLevel(event.entityId, skill.Id);
      UnitStates holder = mUnitStates.get(target);
      if (holder == null || holder.stateList == null) holder = mUnitStates.create(target).init(world, target);
      if (mMonster.has(target) && "minion1".equals(mMonster.get(target).monstats.BaseId)) {
        com.riiablo.engine.server.component.AIWrapper sourceAi = world.getMapper(
            com.riiablo.engine.server.component.AIWrapper.class).get(event.entityId);
        long roll = sourceAi == null ? 0 : sourceAi.ai.rollNativeSkillRandomNumber() % 100;
        int chance = SkillFormula.evaluate(skill.calc1, skill, level,
            name -> getBaseSkillLevel(event.entityId, name));
        if (roll >= chance && !holder.stateList.hasState(definition.id)) {
          MonStats.Entry old = mMonster.get(target).monstats;
          MonStats.Entry variant = files().monstats.get(old.BaseId);
          int depth = 0;
          while (variant != null && variant.hcIdx != old.hcIdx && depth < 128) {
            variant = files().monstats.get(variant.NextInClass); depth++;
          }
          MonStats.Entry summon = files().monstats.get(skill.summon);
          if (summon != null) summon = files().monstats.get(summon.BaseId);
          for (int i = 0; i < depth && summon != null; i++)
            summon = files().monstats.get(summon.NextInClass);
          int mode = hasText(skill.summode) ? files().MonMode.index(skill.summode) : Engine.Monster.MODE_NU;
          if (summon != null && factory != null && factory.reinitializeMonster(target,
              summon.hcIdx, mode >= 0 && mode < 16 ? mode : Engine.Monster.MODE_NU)) {
            UnitStates transformed = mUnitStates.get(target);
            UnitState changed = transformed.stateList.addStateLayer(
                StateId.CHANGECLASS, 0, level, event.entityId, skill.Id);
            changed.setStatContribution(Stat.shortparam1, 0,
                NativeStatResolver.Operation.ADD, summon.hcIdx);
          }
          return;
        }
      }
      int duration = SkillFormula.evaluate(skill.auralencalc, skill, level,
          name -> getBaseSkillLevel(event.entityId, name));
      UnitState buff = holder.stateList.addStateLayer(definition.id, duration, level, event.entityId, skill.Id);
      buff.clearModifiers();
      int length = Math.min(skill.aurastat == null ? 0 : skill.aurastat.length,
          skill.aurastatcalc == null ? 0 : skill.aurastatcalc.length);
      for (int i = 0; i < length; i++) {
        if (!hasText(skill.aurastat[i])) continue;
        int stat = Stat.index(skill.aurastat[i]);
        if (stat < 0) continue;
        int value = SkillFormula.evaluate(skill.aurastatcalc[i], skill, level,
            name -> getBaseSkillLevel(event.entityId, name));
        buff.setStatContribution(stat, 0, com.riiablo.attributes.NativeStatResolver.Operation.ADD, value);
      }
      return;
    }
    if (skill.srvdofunc == 132) {
      if (!mMonster.has(event.entityId)) return;
      Missiles.Entry base = files().Missiles.get(skill.srvmissilea);
      if (base == null || base.Id <= 0) return;
      Monster monster = mMonster.get(event.entityId);
      MonStats.Entry variant = files().monstats.get(monster.monstats.BaseId);
      int depth = 0;
      while (variant != null && variant.hcIdx != monster.monstats.hcIdx && depth < 128) {
        variant = files().monstats.get(variant.NextInClass);
        depth++;
      }
      Missiles.Entry row = files().Missiles.get(base.Id + depth);
      if (row == null) return;
      Vector2 start = mPosition.get(event.entityId).position;
      Vector2 direction = resolveTargetPoint(event, start, new Vector2()).sub(start);
      if (direction.isZero()) direction.set(1, 0);
      int level = getSkillLevel(event.entityId, skill.Id);
      int id = createMissile(row, direction.nor(), start, event.entityId, null, level);
      if (id >= 0) initializeSkillDamage(id, skill, event.entityId, level);
      return;
    }
    if (skill.srvdofunc == 133) {
      int target = event.targetId;
      if (target < 0 || !mMonster.has(target) || !hasPositiveLife(target)) return;
      Monster victim = mMonster.get(target);
      if (victim.monstats.Align == 1 || "putriddefiler1".equals(victim.monstats.BaseId)
          || "painworm1".equals(victim.monstats.BaseId)) return;
      UnitStates holder = mUnitStates.get(target);
      if (holder == null || holder.stateList == null) holder = mUnitStates.create(target).init(world, target);
      if (holder.stateList.hasState(StateId.PREGNANT)) return;
      UnitState state = holder.stateList.addStateLayer(StateId.PREGNANT, 0,
          getSkillLevel(event.entityId, skill.Id), event.entityId, skill.Id);
      NativePregnancyLifecycle.bind(state, world, target, factory, files(), skill);
      return;
    }
    if (skill.srvdofunc == 128) {
      if (!mMonster.has(event.entityId) || event.targetId < 0
          || !world.getEntityManager().isActive(event.targetId)) return;
      int timeout = Math.max(1, SkillFormula.evaluate(skill.calc1, skill,
          getSkillLevel(event.entityId, skill.Id), name -> getBaseSkillLevel(event.entityId, name)));
      AuthoritativeSimulation simulation = AuthoritativeSimulation.current();
      long frame = simulation == null ? (long) (nativeElapsedFrames + .00001) : simulation.tickNumber();
      IntBag minions = world.getAspectSubscriptionManager().get(Aspect.all(Monster.class)).getEntities();
      for (int i = 0; i < minions.size(); i++) {
        int id = minions.get(i);
        if (mMonster.get(id).minionOwnerId != event.entityId) continue;
        com.riiablo.engine.server.component.NativeAiCommand command = world.getMapper(
            com.riiablo.engine.server.component.NativeAiCommand.class).create(id);
        command.copy(world, event.entityId,
            com.riiablo.engine.server.component.NativeAiCommand.ATTACK, event.targetId);
        command.expiresAtFrame = frame + timeout;
      }
      return;
    }
    if (skill.srvdofunc == 93) {
      spawnGargoyleTrap(event, skill);
      return;
    }
    if (skill.srvdofunc == 136) {
      spawnDeathMaul(event, skill);
      return;
    }
    if (skill.srvdofunc == 104) {
      spawnDiabPrison(event, skill);
      return;
    }
    if (NativeDiabRun.supports(skill)) {
      applyDiabRun(event, skill, getSkillLevel(event.entityId, skill.Id));
      return;
    }
    if (NativeDiabWall.supports(skill)) {
      spawnDiabWall(event, skill, getSkillLevel(event.entityId, skill.Id));
      return;
    }
    if (NativeDiabCold.supports(skill)) {
      applyDiabCold(event, skill, getSkillLevel(event.entityId, skill.Id));
      return;
    }
    if ((skill.srvdofunc == 95 || skill.srvdofunc == 152 || skill.srvdofunc == 126) && mCasting.has(event.entityId)
        && mCasting.get(event.entityId).monInferno != null) {
      event.monInfernoMissileId = spawnMonInferno(event, skill);
      return;
    }
    // D2MOO SrvSt63_Corpse_VineCycler performs its complete effect during
    // monster skill-start: Actioneer selects the corpse and creates
    // SrvMissileA at that corpse.  There is no later SrvDo projectile to
    // replay here; falling through would launch a duplicate from the vine.
    if (skill.srvstfunc == 63) {
      log.debug("[VINE_CORPSE] phase=do_skip source={} skill={} reason=start_function",
          event.entityId, event.skillId);
      return;
    }
    if (isUnsummonSkill(skill, event.skillId)) {
      // Actioneer normally consumes SrvDo004 at the same keyframe.  Keeping
      // this idempotent fallback also covers dedicated-server casts whose
      // animation callback is routed directly to ServerSkillSystem.
      if (isValidUnsummonTarget(event.entityId, event.targetId)) {
        SummonedPetSystem pets = world.getSystem(SummonedPetSystem.class);
        if (pets != null) pets.beginUnsummon(event.targetId, "skill");
        log.info("[UNSUMMON] phase=keyframe source={} target={} reason=skill",
            event.entityId, event.targetId);
      }
      return;
    }
    if (skill.srvdofunc == 33 || skill.srvdofunc == 51) {
      applyAssassinMindSkill(event, skill, getSkillLevel(event.entityId, skill.Id));
      return;
    }
    boolean rangedNormalAttack = isPlayerRangedNormalAttack(event.entityId, event.skillId);
    if (mPlayer.has(event.entityId) && mPlayer.get(event.entityId).data != null) {
      ItemData items = mPlayer.get(event.entityId).data.getItems();
      Item weapon = items.getEquippedRangedWeapon();
      boolean strafeContinuation = skill.Id == SkillId.STRAFE
          && mCasting.has(event.entityId)
          && mCasting.get(event.entityId).strafeInitialized;
      if (requiresRangedAmmo(skill, weapon) && !hasQuantity(items.getEquippedAmmo(weapon))
          && !strafeContinuation) {
        log.info("[RANGED_AMMO] phase=do_reject entity={} skill={} weapon={} reason=missing_or_empty",
            event.entityId, event.skillId, weapon != null ? weapon.code : "none");
        return;
      }
      if (NativeSkillResolver.consumesJavelinQuantity(skill)
          && !hasQuantity(items.getEquippedThrowableWeapon())) {
        log.info("[JAVELIN_AMMO] phase=do_reject entity={} skill={} reason=empty_quantity",
            event.entityId, skill.skill);
        return;
      }
    }
    // Local games retain their legacy player projectile presentation, but
    // native summons are server entities rather than visual projectiles and
    // must still be created in the local authoritative world.
    if (monstersOnly && !mMonster.has(event.entityId)
        // Amazon bow skills must use the authoritative local missile path so
        // Skills.txt elemental damage/cold length is captured before impact.
        && !NativeSkillResolver.isAmazonBowSkill(skill)
        // Elemental Amazon javelins (Lightning Bolt/Poison Javelin/Plague
        // Javelin/Lightning Fury) also use SrvDoFunc=0, but their missile
        // damage must be initialized from Skills.txt before collision.
        && !NativeSkillResolver.isAmazonElementalMissileSkill(skill)
        && skill.Id != SkillId.MOLTEN_BOULDER
        // Normal bow/crossbow Attack has no legacy client projectile. It must
        // reach the authoritative missile path below just like Throw does.
        && !rangedNormalAttack
        && event.srvdofunc != 15 && event.srvdofunc != 16
        && event.srvdofunc != 18 && event.srvdofunc != 25
        && event.srvdofunc != 44 && event.srvdofunc != 45
        && event.srvdofunc != 43
        && event.srvdofunc != 48
        && event.srvdofunc != 47
        && event.srvdofunc != 22 && event.srvdofunc != 23 && event.srvdofunc != 24
        && event.srvdofunc != 28
        && event.srvdofunc != 49 && event.srvdofunc != 54
        && event.srvdofunc != 68 && event.srvdofunc != 71
        && event.srvdofunc != 31 && event.srvdofunc != 55 && event.srvdofunc != 56
        && event.srvdofunc != 57 && event.srvdofunc != 58
        && event.srvdofunc != 30 && event.srvdofunc != 59 && event.srvdofunc != 61
        && event.srvdofunc != 60 && event.srvdofunc != 62 && event.srvdofunc != 63
        && event.srvdofunc != 20 && event.srvdofunc != 21
        && event.srvdofunc != 73 && event.srvdofunc != 80
        && event.srvdofunc != 29
        && event.srvdofunc != 6
        && event.srvdofunc != 117
        && event.srvdofunc != 118
        && event.srvdofunc != 123
        && event.srvdofunc != 124
        && event.srvdofunc != 114 && event.srvdofunc != 115 && event.srvdofunc != 119
        && event.srvdofunc != 130
        && event.srvdofunc != 144
        // Local GameScreen uses the monstersOnly adapter to avoid duplicating
        // ordinary player effects, but Throw is now authoritative as well.
        // Keep the explicit Throw functions in the server path so the
        // javelin missile is created at the MIS keyframe instead of merely
        // consuming quantity and returning here.
        && event.skillId != SkillCodes.throw_ && event.skillId != SkillCodes.left_hand_throw
        && event.srvdofunc != 3 && event.srvdofunc != 5
        // Multiple Shot (SrvDo008) is authoritative in local games too. If
        // it is filtered here, SkillCastHandler falls back to client-only
        // fan arrows created without an owner, so they can never collide.
        && event.srvdofunc != 8
        // Guided Arrow (SrvDo010) and Strafe (SrvDo012) also have native
        // authoritative local-game paths. They must reach spawnGuidedArrow /
        // spawnStrafe instead of being reduced to ammo consumption.
        && event.srvdofunc != 10 && event.srvdofunc != 12
        // Lightning Strike's cltDoFunc=22 is the shared Nova fan.  Its real
        // directional chain is owned by SrvDo014, so local games must create
        // the same authoritative root missile as dedicated servers.
        && event.srvdofunc != 11 && event.srvdofunc != 14
        && event.srvdofunc != 19
        // Charged Bolt / Chain Lightning need their native owned missiles.
        && event.srvdofunc != 17 && event.srvdofunc != 26
        && skill.srvdofunc != 15 && skill.srvdofunc != 16
        && skill.srvdofunc != 18 && skill.srvdofunc != 25
        && skill.srvdofunc != 44 && skill.srvdofunc != 45
        && skill.srvdofunc != 43
        && skill.srvdofunc != 48
        && skill.srvdofunc != 22 && skill.srvdofunc != 23 && skill.srvdofunc != 24
        && skill.srvdofunc != 28
        && skill.srvdofunc != 49 && skill.srvdofunc != 54
        && skill.srvdofunc != 68 && skill.srvdofunc != 71
        && skill.srvdofunc != 31 && skill.srvdofunc != 55 && skill.srvdofunc != 56
        && skill.srvdofunc != 57 && skill.srvdofunc != 58
        && skill.srvdofunc != 30 && skill.srvdofunc != 59 && skill.srvdofunc != 61
        && skill.srvdofunc != 60 && skill.srvdofunc != 62 && skill.srvdofunc != 63
        && skill.srvdofunc != 20 && skill.srvdofunc != 21
        && skill.srvdofunc != 73 && skill.srvdofunc != 80
        && skill.srvdofunc != 29
        && skill.srvdofunc != 6
        && skill.srvdofunc != 117
        && skill.srvdofunc != 118
        && skill.srvdofunc != 123
        && skill.srvdofunc != 124
        && skill.srvdofunc != 114 && skill.srvdofunc != 115 && skill.srvdofunc != 119
        && skill.srvdofunc != 130
        && skill.srvdofunc != 144
        && !NativeSkillResolver.isAmazonElementalMissileSkill(skill)
        && skill.srvdofunc != 3 && skill.srvdofunc != 5
        && skill.srvdofunc != 8
        && skill.srvdofunc != 10 && skill.srvdofunc != 12
        && skill.srvdofunc != 11 && skill.srvdofunc != 14
        && skill.srvdofunc != 19
        && skill.srvdofunc != 17 && skill.srvdofunc != 26
        && event.skillId != SkillId.FROZEN_ORB && skill.Id != SkillId.FROZEN_ORB
        && !PaladinSkills.isHolyBolt(skill)) {
      consumeRangedAmmoForSkill(event, skill);
      return;
    }
    int skillLevel = getSkillLevel(event.entityId, event.skillId);

    Vector2 start = mPosition.get(event.entityId).position;
    if (isBladeFurySkill(skill) || event.srvdofunc == 48) {
      spawnBladeFury(event, skill, skillLevel, start);
      return;
    }
    // D2MOO SKILLS_SrvDo029_ThunderStorm installs/refreshes the aura.  The
    // periodic strike itself is emitted by StateUpdater so it runs in the
    // authoritative fixed-tick phase instead of the render/cast callback.
    if (event.srvdofunc == 29 || skill.srvdofunc == 29
        || event.skillId == SkillId.THUNDER_STORM
        || "Thunder Storm".equalsIgnoreCase(skill.skill)) {
      applyThunderStormState(event, skill, skillLevel);
      return;
    }
    if (event.srvdofunc == 6 || skill.srvdofunc == 6
        || "Inner Sight".equalsIgnoreCase(skill.skill)) {
      if (AmazonSkills.isSlowMissiles(skill)) {
        applySlowMissiles(event, skill, skillLevel, start);
      } else {
        applyInnerSight(event, skill, skillLevel, start);
      }
      return;
    }
    if (event.srvdofunc == 20 || skill.srvdofunc == 20) {
      applyStaticField(event, skill, skillLevel, start);
      return;
    }
    if (event.srvdofunc == 21 || skill.srvdofunc == 21) {
      applyTelekinesis(event, skill, skillLevel);
      return;
    }
    if (event.srvdofunc == 80 || skill.srvdofunc == 80) {
      spawnPaladinFistOfTheHeavens(event, skill, skillLevel);
      return;
    }
    if (event.srvdofunc == 73 || skill.srvdofunc == 73) {
      spawnPaladinBlessedHammer(event, skill, skillLevel, start);
      return;
    }
    if (event.srvdofunc == 31 || skill.srvdofunc == 31) {
      raiseNecromancerSkeleton(event, skill, skillLevel);
      return;
    }
    if (event.srvdofunc == 56 || skill.srvdofunc == 56) {
      spawnNecromancerGolem(event, skill, skillLevel, start, false);
      return;
    }
    if (event.srvdofunc == 57 || skill.srvdofunc == 57) {
      spawnNecromancerGolem(event, skill, skillLevel, start, true);
      return;
    }
    if (event.srvdofunc == 58 || skill.srvdofunc == 58) {
      reviveNecromancerMonster(event, skill, skillLevel);
      return;
    }
    if (event.srvdofunc == 55 || skill.srvdofunc == 55) {
      explodeNecromancerCorpse(event, skill, skillLevel);
      return;
    }
    if (event.srvdofunc == 63 || skill.srvdofunc == 63) {
      spawnNecromancerPoisonExplosion(event, skill, skillLevel);
      return;
    }
    if (event.srvdofunc == 60 || skill.srvdofunc == 60) {
      spawnNecromancerBoneWall(event, skill, skillLevel, start);
      return;
    }
    if (event.srvdofunc == 62 || skill.srvdofunc == 62) {
      spawnNecromancerBonePrison(event, skill, skillLevel);
      return;
    }
    if (NecromancerSkills.isPoisonNova(skill)) {
      spawnNecromancerPoisonNova(event, skill, skillLevel, start);
      return;
    }
    if (handleBarbarianCorpseSkill(event, skill, skillLevel)) return;
    if ((event.srvdofunc == 30 || skill.srvdofunc == 30
        || event.srvdofunc == 59 || skill.srvdofunc == 59
        || event.srvdofunc == 61 || skill.srvdofunc == 61)) {
      applyNecromancerCurse(event, skill, skillLevel, start);
      return;
    }
    if (event.srvdofunc == 71 || skill.srvdofunc == 71) {
      applyTaunt(event, skill, skillLevel, start);
      return;
    }
    if (event.srvdofunc == 68 || skill.srvdofunc == 68) {
      applyBasicWarCry(event, skill, skillLevel);
      spawnNova(event, skill, start);
      return;
    }
    if (event.srvdofunc == 18 || skill.srvdofunc == 18) {
      if (DruidSkills.isCycloneArmor(skill)) {
        UnitStates holder = mUnitStates.has(event.entityId) ? mUnitStates.get(event.entityId)
            : mUnitStates.create(event.entityId).init(world, event.entityId);
        if (holder.stateList == null) holder.init(world, event.entityId);
        DruidSkills.applyCycloneArmorState(holder.stateList, skill, skillLevel, event.entityId,
            name -> getBaseSkillLevel(event.entityId, name));
        return;
      }
      if (AssassinSkills.isSpeedOrFade(skill)) {
        if (!mUnitStates.has(event.entityId)) mUnitStates.create(event.entityId).init(world, event.entityId);
        UnitStates states = mUnitStates.get(event.entityId);
        if (states.stateList == null) states.init(world, event.entityId);
        AssassinSkills.applySpeedOrFade(states.stateList, skill, skillLevel, event.entityId);
        return;
      }
      if (SorceressSkills.isDefensiveArmor(skill)) {
        applySorceressDefensiveArmor(event, skill, skillLevel);
        return;
      }
      if (isVenom(skill)) {
        applyVenom(event, skill, skillLevel);
        return;
      }
      if (isBoneArmor(skill)) {
        applyBoneArmor(event, skill, skillLevel);
        return;
      }
      if (PaladinSkills.isHolyShield(skill)) {
        applyHolyShield(event, skill, skillLevel);
        return;
      }
    }
    if (event.srvdofunc == 25 || skill.srvdofunc == 25) {
      if (SorceressSkills.isEnchant(skill)) {
        applyEnchant(event, skill, skillLevel);
      }
      return;
    }
    if (event.srvdofunc == 54 || skill.srvdofunc == 54) {
      armBladeShield(event, skill, skillLevel);
      return;
    }
    // Actioneer owns Rabies' precomputed melee packet and creates its
    // target-attached SrvDo30 controller. Generic projectile creation would
    // incorrectly launch rabiesplague from the caster a second time.
    if (event.srvdofunc == 121 || skill.srvdofunc == 121) return;
    // D2MOO SrvDo034/SrvDo035 are melee combat records. Actioneer resolves
    // their hit and progressive-state update at this same keyframe. Their
    // SrvMissileA-D columns describe charge-release stages and must not be
    // spawned as generic projectiles while building a charge.
    if (AssassinSkills.isProgressiveStrike(event.srvdofunc)
        || AssassinSkills.isProgressiveStrike(skill.srvdofunc)) {
      log.info("[ASSASSIN_CHARGE] phase=projectile_skip source={} skill={} srvDoFunc={} reason=charge_up",
          event.entityId, event.skillId, event.srvdofunc);
      return;
    }
    if (event.srvdofunc == 23 || skill.srvdofunc == 23) {
      if (event.skillId == SkillId.ENERGY_SHIELD) {
        applyEnergyShieldState(event, skill, skillLevel);
        return;
      }
      if (SorceressSkills.isBlaze(skill)) {
        applyBlazeState(event, skill, skillLevel);
        return;
      }
      if ("SpiderLay".equalsIgnoreCase(skill.skill)) {
        applySpiderLayState(event, skill, skillLevel);
        return;
      }
    }
    // D2MOO SKILLS_SrvDo047_CloakOfShadows applies Dim Vision through an
    // aura callback.  It does not create a projectile; the state snapshot is
    // the authoritative multiplayer effect and is consumed by clients.
    if (event.srvdofunc == 47 || skill.srvdofunc == 47 || isCloakOfShadows(skill)) {
      applyCloakOfShadows(event, skill, skillLevel, start);
      return;
    }
    // D2MOO SrvDo049 creates one owned Shadow Warrior/Master pet.  Keep the
    // summon data-driven because this project’s Skills.txt uses the native
    // ids 268/279 rather than the legacy SkillId constants.
    if (event.srvdofunc == 49 || skill.srvdofunc == 49) {
      spawnAssassinShadow(event, skill, skillLevel, start);
      return;
    }
    // D2MOO SrvDo044/SrvDo045 create an owned Blade Sentinel/Sentry unit.
    // The trap entity owns its later attack cadence; do not treat this as a
    // normal player missile or the trap would recursively summon itself.
    if ((event.srvdofunc == 44 || skill.srvdofunc == 44
        || event.srvdofunc == 45 || skill.srvdofunc == 45)
        && mPlayer.has(event.entityId)) {
      spawnAssassinTrap(event, skill, skillLevel, start);
      return;
    }
    // D2MOO SrvDo043 evaluates the progressive count, then scatters the
    // authoritative SrvMissileA row around the selected target point.  It is
    // not a generic single projectile and must remain in the local-game
    // authoritative path just like the owned trap callbacks above.
    if (event.srvdofunc == 43 || skill.srvdofunc == 43) {
      spawnAssassinShockField(event, skill, skillLevel, start);
      return;
    }
    if (event.srvdofunc == 99 || skill.srvdofunc == 99) {
      spawnPrimePoisonNova(event, skill, start, skillLevel);
      return;
    }
    if (event.srvdofunc == 22 || skill.srvdofunc == 22) {
      if (isDruidFissure(skill)) {
        spawnDruidFissure(event, skill, start);
        return;
      }
      spawnNova(event, skill, start);
      return;
    }
    // D2MOO SKILLS_SrvDo017_ChargedBolt_BoltSentry is also used by the
    // Sorceress Charged Bolt row.  The native callback evaluates calc1 and
    // creates one independently collidable missile per count; falling through
    // to the generic path would create only one bolt and lose the native
    // Charged-Bolt path initialiser.
    if (event.skillId == SkillId.CHARGED_BOLT
        || "Charged Bolt".equalsIgnoreCase(skill.skill)) {
      spawnSorceressChargedBolt(event, skill, start, skillLevel);
      return;
    }
    if (event.srvdofunc == 8 || skill.srvdofunc == 8) {
      spawnMultipleShotTeethShockWave(event, skill, start);
      return;
    }
    if (event.srvdofunc == 10 || skill.srvdofunc == 10
        || event.skillId == SkillId.GUIDED_ARROW) {
      spawnGuidedArrow(event, skill, start, skillLevel);
      return;
    }
    if (event.srvdofunc == 12 || skill.srvdofunc == 12
        || event.skillId == SkillId.STRAFE) {
      spawnStrafe(event, skill, start, skillLevel);
      return;
    }
    if (event.srvdofunc == 11 || skill.srvdofunc == 11) {
      spawnChargedStrike(event, skill, start);
      return;
    }
    if (event.srvdofunc == 130 || skill.srvdofunc == 130) {
      spawnDruidVineAttack(event, skill, skillLevel, start);
      return;
    }
    if (event.srvdofunc == 14 || skill.srvdofunc == 14) {
      spawnLightningStrike(event, skill);
      return;
    }
    if (event.skillId == SkillId.INFERNO || skill.Id == SkillId.INFERNO) {
      spawnSorceressInferno(event, skill, skillLevel, start);
      return;
    }
    if (skill.Id == SkillId.ARCTIC_BLAST && skill.srvdofunc == 19) {
      spawnArcticBlast(event, skill, skillLevel, start);
      return;
    }
    if (skill.srvdofunc == 118) {
      spawnDruidTwisterTornado(event, skill, skillLevel, start);
      return;
    }
    if (event.srvdofunc == 15 || skill.srvdofunc == 15) {
      spawnAmazonSummon(event, skill, start, false);
      return;
    }
    if (event.srvdofunc == 16 || skill.srvdofunc == 16) {
      spawnAmazonSummon(event, skill, start, true);
      return;
    }
    // D2MOO SKILLS_SrvDo114/115/119 are all native Druid summon paths.  They
    // create monster units through the same owner/pet-list pipeline; only the
    // spawn position and post-spawn aura differ.  Keep them out of the generic
    // missile fallback so every client receives one authoritative entity.
    if (event.srvdofunc == 114 || skill.srvdofunc == 114
        || event.srvdofunc == 115 || skill.srvdofunc == 115
        || event.srvdofunc == 119 || skill.srvdofunc == 119) {
      spawnDruidSummon(event, skill, skillLevel, start);
      return;
    }
    if (event.srvdofunc == 117 || skill.srvdofunc == 117
        || event.skillId == SkillId.FIRESTORM) {
      spawnDruidFirestorm(event, skill, skillLevel, start);
      return;
    }
    // D2MOO SrvSt14/SrvDo144 creates three stationary Hydra units at the
    // target point.  They are real owned monster units (not client-only
    // missiles), so every client observes the same lifetime, ownership and
    // later AI-fired Hydra bolts.
    if (event.srvdofunc == 144 || skill.srvdofunc == 144
        || event.skillId == SkillId.HYDRA) {
      spawnSorceressHydra(event, skill, skillLevel, start);
      return;
    }
    if (event.srvdofunc == 24 || skill.srvdofunc == 24) {
      spawnFireWall(event, skill, start);
      return;
    }
    if (event.srvdofunc == 28 || skill.srvdofunc == 28) {
      if (isBlizzard(skill)) {
        spawnBlizzard(event, skill, start);
      } else if (isDruidFissure(skill)) {
        spawnDruidFissureController(event, skill, start);
      } else {
        spawnMeteor(event, skill, start);
      }
      return;
    }
    if (event.srvdofunc == 123 || skill.srvdofunc == 123
        || event.skillId == SkillId.VOLCANO) {
      spawnDruidVolcanoController(event, skill, start);
      return;
    }
    if (event.srvdofunc == 124 || skill.srvdofunc == 124
        || event.skillId == SkillId.ARMAGEDDON || event.skillId == SkillId.HURRICANE) {
      applyDruidStormState(event, skill, skillLevel);
      return;
    }
    if (event.skillId == SkillId.CHAIN_LIGHTNING
        || (skill.skill != null
            && skill.skill.toLowerCase(java.util.Locale.ROOT).contains("chain lightning"))) {
      spawnChainLightning(event, skill, start);
      return;
    }

    Vector2 target = new Vector2();
    if (event.targetId >= 0 && mPosition.has(event.targetId)) {
      target.set(mPosition.get(event.targetId).position);
    } else if (event.targetVec != null) {
      target.set(event.targetVec);
    } else {
      target.set(start).add(1, 0);
    }
    if (target.epsilonEquals(start, 0.0001f)) target.set(start).add(1, 0);

    String throwableMissile = resolveThrowableMissile(event.entityId, event.skillId, skill);
    String normalAttackMissile = resolveNormalAttackMissile(event.entityId, event.skillId);
    boolean hasGenericServerMissile = hasText(skill.srvmissile);
    boolean hasServerMissile = hasText(skill.srvmissilea) || hasText(skill.srvmissileb)
        || hasText(skill.srvmissilec) || hasText(skill.srvmissiled);
    // D2MOO's D2GAME_SKILLS_Handler always creates Skills.txt/SrvMissile
    // after dispatching SrvDoFunc. SrvMissileA-D are parameters consumed by
    // individual SrvDo functions and must not replace that generic missile.
    // Client missiles are presentation fallbacks, not additional
    // authoritative projectiles.  Mixing cltMissileB with srvMissileA made
    // skills such as FetishInferno spawn an extra damaging stream.
    String[] missileNames = hasGenericServerMissile
        ? new String[] {skill.srvmissile, null, null, null}
        : hasServerMissile
        ? new String[] {skill.srvmissilea, skill.srvmissileb,
            skill.srvmissilec, skill.srvmissiled}
        : hasText(skill.cltmissile)
        ? new String[] {skill.cltmissile, null, null, null}
        : new String[] {skill.cltmissilea, skill.cltmissileb,
            skill.cltmissilec, skill.cltmissiled};
    if ((event.srvdofunc == 85 || skill.srvdofunc == 85) && mMonster.has(event.entityId)) {
      missileNames[0] = resolveMonsterChainMissile(files(), mMonster.get(event.entityId), missileNames[0]);
      // SrvDo085 rejects an invalid upgraded ID; do not fall back to a basic attack missile.
      if (missileNames[0] == null) return;
    }
    int componentSlot = event.srvdofunc == 148 || skill.srvdofunc == 148 ? 10
        : event.srvdofunc == 149 || skill.srvdofunc == 149 ? 11 : -1;
    if (componentSlot >= 0) {
      // SrvDo148/149 require a unit target and add a native component ordinal
      // to SrvMissileA. B-D/client fields are not additional projectiles.
      if (event.targetId < 0 || !mPosition.has(event.targetId)) return;
      String missile = resolveMonsterComponentMissile(files(), mMonster.get(event.entityId),
          skill.srvmissilea, componentSlot);
      if (missile == null) return;
      missileNames = new String[] {missile};
    }
    int configuredCount = 0;
    for (String name : missileNames) {
      if (name != null && !name.isEmpty()) configuredCount++;
    }
    if (mMercenary.has(event.entityId)) {
      mercenaryConfiguredMissiles = configuredCount;
      mercenaryLastSrvDoFunc = event.srvdofunc;
    }
    if (configuredCount == 0 && throwableMissile != null && !throwableMissile.isEmpty()) {
      missileNames[0] = throwableMissile;
      configuredCount = 1;
    }
    if (configuredCount == 0 && normalAttackMissile != null) {
      missileNames[0] = normalAttackMissile;
      configuredCount = 1;
    }
    if (event.skillId == SkillCodes.throw_ || event.skillId == SkillCodes.left_hand_throw
        || event.srvdofunc == 3 || event.srvdofunc == 5) {
      com.badlogic.gdx.Gdx.app.log("ServerSkillSystem", String.format(
          "[MISSILE_CREATE] phase=resolve entity=%d skill=%d weaponMissile=%s configured=%d",
          event.entityId, event.skillId, throwableMissile, configuredCount));
    }
    if (event.skillId == SkillCodes.throw_ || event.skillId == SkillCodes.left_hand_throw
        || event.srvdofunc == 3 || event.srvdofunc == 5) {
      log.info("[THROW_ATTACK] phase=missile_resolve entity={} skill={} srvDoFunc={} "
              + "weaponCode={} configuredMissiles={} missileA={} missileB={} missileC={} missileD={}",
          event.entityId, event.skillId, event.srvdofunc, throwableMissile, configuredCount,
          missileNames[0], missileNames[1], missileNames[2], missileNames[3]);
    }
    if (configuredCount == 0) return;

    IntSet sharedHitTargets = configuredCount > 1 ? new IntSet() : null;
    int ordinal = 0;
    int created = 0;
    for (String missileName : missileNames) {
      if (missileName == null || missileName.isEmpty()) continue;
      Missiles.Entry missile = files().Missiles.get(missileName);
      if (missile == null) {
        log.warn("Server skill missile lookup failed: entity={}, skill={}, missile={}",
            event.entityId, event.skillId, missileName);
        continue;
      }

      // The target above is an absolute world position. Missile creation
      // expects a direction vector relative to the caster; using the absolute
      // coordinates makes normal bow/crossbow shots converge on one heading.
      Vector2 direction = new Vector2(target).sub(start);
      if (direction.isZero(0.0001f)) direction.set(1, 0);
      direction.nor();
      // Vine Attack uses the same target-facing vector as the other native
      // skill missiles.  Keep the generic launcher direction unchanged so a
      // rooted vine's plague-vines projectile travels toward its selected
      // target in world coordinates.
      if (configuredCount > 1) {
        float offset = (ordinal - (configuredCount - 1) * 0.5f)
            * MULTI_MISSILE_SPREAD_RADIANS;
        direction.rotateRad(offset);
      }
      int missileId = createMissile(missile, direction, start, event.entityId,
          sharedHitTargets, skillLevel);
      // SrvDo101 must retain the cast unit: native AI casting uses Casting,
      // not the owner's transient Target component. SrvDo11 repaths after
      // the cast/sequence has finished as the victim moves.
      if (missileId >= 0 && missile.pSrvDoFunc == 11 && mMissile.has(missileId)) {
        mMissile.get(missileId).targetId = event.targetId;
      }
      if (event.skillId == SkillCodes.throw_ || event.skillId == SkillCodes.left_hand_throw
          || event.srvdofunc == 3 || event.srvdofunc == 5) {
        com.badlogic.gdx.Gdx.app.log("ServerSkillSystem", String.format(
            "[MISSILE_CREATE] phase=create entity=%d skill=%d missile=%s missileId=%d owner=%d",
            event.entityId, event.skillId, missile.Missile, missileId, event.entityId));
      }
      if (missileId < 0) {
        log.warn("[MISSILE_CREATE] phase=failed entity={} owner={} skillId={} missile={}",
            event.entityId, event.entityId, event.skillId, missile.Missile);
        ordinal++;
        continue;
      }
      created++;
      if (isFrozenOrb(skill) && "frozenorb".equalsIgnoreCase(missile.Missile)
          && mMissile.has(missileId)) {
        Missile orb = mMissile.get(missileId);
        orb.frozenOrbController = true;
        orb.frozenOrbTargetPhase = 0;
        orb.skillId = skill.Id;
        orb.damageLevel = skillLevel;
        log.info("[SORCERESS_FROZEN_ORB] phase=root source={} missileId={} level={} "
                + "range={} interval={} phaseStep={} shard={} nova={}",
            event.entityId, missileId, skillLevel, missile.Range,
            firstParam(missile.Param, 0, 1), firstParam(missile.Param, 1, 19),
            missile.SubMissile != null && missile.SubMissile.length > 0
                ? missile.SubMissile[0] : "",
            missile.HitSubMissile != null && missile.HitSubMissile.length > 0
                ? missile.HitSubMissile[0] : "");
      }
      initializeSkillDamage(missileId, skill, event.entityId, skillLevel);
      // Native D2MOO SrvDo130 (Vine Attack) uses a MonStats dispatch row
      // whose Skills.txt damage columns are intentionally empty; the missile
      // still carries the authoritative source skill and SumSkill level.
      // Preserve that metadata even when initializeSkillDamage keeps the
      // table-owned missile snapshot instead of writing a Skills.txt packet.
      if (event.srvdofunc == 130 && mMissile.has(missileId)) {
        Missile vineAttack = mMissile.get(missileId);
        vineAttack.skillId = skill.Id;
        vineAttack.damageLevel = Math.max(1, skillLevel);
        log.info("[VINE_ATTACK] phase=configure source={} missileId={} skill={} level={} "
            + "row={} hitFunc={} dmgFunc={} eType={} eMin={} eMax={} eLen={} "
            + "size={} collision={} collideType={} collideKill={} nextHit={} "
            + "snapshot={} poisonFixed={} poison={}..{} duration={}",
            event.entityId, missileId, skill.skill, skillLevel,
            vineAttack.missile != null ? vineAttack.missile.Missile : "",
            vineAttack.missile != null ? vineAttack.missile.pSrvHitFunc : -1,
            vineAttack.missile != null ? vineAttack.missile.pSrvDmgFunc : -1,
            vineAttack.missile != null ? vineAttack.missile.EType : "",
            vineAttack.missile != null ? vineAttack.missile.EMin : 0,
            vineAttack.missile != null ? vineAttack.missile.Emax : 0,
            vineAttack.missile != null ? vineAttack.missile.ELen : 0,
            vineAttack.missile != null ? vineAttack.missile.Size : 0,
            vineAttack.missile != null && vineAttack.missile.Collision,
            vineAttack.missile != null ? vineAttack.missile.CollideType : 0,
            vineAttack.missile != null && vineAttack.missile.CollideKill,
            vineAttack.missile != null && vineAttack.missile.NextHit,
            vineAttack.damageSnapshot, vineAttack.fixedPoisonRate,
            vineAttack.poisonMinRateFixed, vineAttack.poisonMaxRateFixed,
            vineAttack.poisonDurationFrames);
      }
      // Fire Ball's SrvHit01 parent and its ExplosionMissile are one native
      // impact packet. Give the parent a cast-lifetime gate even though the
      // generic path creates only one travelling missile; the parent is
      // deleted immediately on contact, so its pooled hitTargets set cannot
      // safely be borrowed by the child impact entity.
      if (missile.pSrvHitFunc == 1 && mMissile.has(missileId)) {
        Missile projectile = mMissile.get(missileId);
        if (projectile.sharedHitTargets == null) {
          projectile.shareHitTargets(new IntSet());
        }
      }
      // Missiles.txt.Pierce is not a blanket property of the generic Throw
      // skill.  The native javelin row is shared by normal throwing and
      // Amazon skills, so ordinary player throws must override the factory's
      // row default and only use the character's actual Pierce skill.
      if (mPlayer.has(event.entityId)
          && (event.skillId == SkillCodes.throw_ || event.skillId == SkillCodes.left_hand_throw)
          && mMissile.has(missileId)) {
        log.info("[THROW_PIERCE] phase=configure entity={} missileId={} chance={} enabled={}",
            event.entityId, missileId, mMissile.get(missileId).pierceChance,
            mMissile.get(missileId).pierceEnabled);
      }
      if (event.skillId == SkillCodes.throw_ || event.skillId == SkillCodes.left_hand_throw
          || event.srvdofunc == 3 || event.srvdofunc == 5) {
        log.info("[MISSILE_CREATE] phase=throw entity={} missileId={} owner={} missile={} "
                + "speed={} range={} start=({}, {}) direction=({}, {})", event.entityId,
            missileId, event.entityId, missile.Missile, missile.Vel, missile.Range,
            start.x, start.y, direction.x, direction.y);
      }
      log.debug("Server skill projectile: entity={}, skill={}, missile={}, entityId={}, dir=({}, {})",
          event.entityId, event.skillId, missileName, missileId, direction.x, direction.y);
      if (mMonster.has(event.entityId)) {
        log.info("[MONSTER_SKILL] phase=missile entity={} skillId={} missileId={} missile={} "
                + "speed={} range={} direction=({}, {})",
            event.entityId, event.skillId, missileId, missile.Missile,
            missile.Vel, missile.Range, direction.x, direction.y);
      }
      if (normalAttackMissile != null) {
        log.info("[RANGED_NORMAL_ATTACK] phase=create entity={} target={} missileId={} "
                + "missile={} damageSnapshot={}",
            event.entityId, event.targetId, missileId, missile.Missile,
            mMissile.has(missileId) && mMissile.get(missileId).damageSnapshot);
      }
      ordinal++;
    }
    if (created > 0) {
      consumeJavelinQuantityForSkill(event, skill);
      consumeRangedAmmoForSkill(event, skill);
    }
  }

  /** Native SKILLS_SrvDo137_FenrisRage: reserve/hide a corpse and buff the wolf. */
  private void applyFenrisRage(SkillDoEvent event, Skills.Entry skill) {
    if (!mMonster.has(event.entityId) || event.targetId < 0
        || !mCorpse.has(event.targetId) || !mMonster.has(event.targetId)
        || !mAttributesWrapper.has(event.targetId)) return;
    UnitStates corpseStates = mUnitStates.has(event.targetId)
        ? mUnitStates.get(event.targetId) : mUnitStates.create(event.targetId).init(world, event.targetId);
    if (corpseStates.stateList == null) corpseStates.init(world, event.targetId);
    int level = Math.max(1, getSkillLevel(event.entityId, skill.Id));
    if (!CorpseConsumption.tryReserve(mCorpse.get(event.targetId), mMonster.get(event.targetId),
        mAttributesWrapper.get(event.targetId).attrs, corpseStates.stateList,
        true, level, event.entityId, skill.Id)) return;
    UnitStates wolfStates = mUnitStates.has(event.entityId)
        ? mUnitStates.get(event.entityId) : mUnitStates.create(event.entityId).init(world, event.entityId);
    if (wolfStates.stateList == null) wolfStates.init(world, event.entityId);
    int duration = Math.max(1, SkillFormula.evaluate(skill.auralencalc, skill, level,
        name -> getBaseSkillLevel(event.entityId, name)));
    UnitState rage = wolfStates.stateList.addStateLayer(
        StateId.FENRIS_RAGE, duration, level, event.entityId, skill.Id);
    if (rage != null) {
      int bonus = skill.aurastatcalc != null && skill.aurastatcalc.length > 0
          ? SkillFormula.evaluate(skill.aurastatcalc[0], skill, level,
              name -> getBaseSkillLevel(event.entityId, name)) : 0;
      if (bonus != 0) rage.setNativeModifier(Stat.damagepercent, bonus);
      rage.needsSync = true;
    }
    log.info("[FENRIS_RAGE] source={} corpse={} level={} duration={}",
        event.entityId, event.targetId, level, duration);
  }

  /** SrvDo134 rolls one packet, then applies it directly to the nearby units. */
  private void applySiegeBeastStomp(SkillDoEvent event, Skills.Entry skill) {
    Missiles.Entry missile = files().Missiles.get(skill.srvmissilea);
    if (missile == null || missile.Id <= 0 || !mAttributesWrapper.has(event.entityId)) return;
    int source = event.entityId;
    int level = getSkillLevel(source, skill.Id);
    java.util.function.ToIntFunction<String> levels = name -> getBaseSkillLevel(source, name);
    int physicalRaw = rollMonsterSkillDamage(source,
        MissileDamageResolver.skillPhysicalDamage(skill, level, true, levels),
        MissileDamageResolver.skillPhysicalDamage(skill, level, false, levels));
    int elementalRaw = rollMonsterSkillDamage(source,
        MissileDamageResolver.skillElementalDamage(skill, level, true, levels),
        MissileDamageResolver.skillElementalDamage(skill, level, false, levels));
    int radius = Math.max(0, SkillFormula.evaluate(skill.aurarangecalc, skill, level, levels));
    Vector2 origin = new Vector2(mPosition.get(source).position);
    IntBag units = world.getAspectSubscriptionManager().get(
        Aspect.all(AttributesWrapper.class, Position.class)).getEntities();
    int[] candidates = java.util.Arrays.copyOf(units.getData(), units.size());
    for (int target : candidates) {
      if (target == source || !world.getEntityManager().isActive(target)
          || (!mPlayer.has(target) && !mMonster.has(target) && !mMercenary.has(target))
          || !hasPositiveLife(target) || !sameZone(source, target) || isTownUnit(target)
          || !isHostile(source, target) || !mNativeUnitFlagsValid(target)
          || origin.dst2(mPosition.get(target).position) > (long) radius * radius) continue;
      Attributes defender = mAttributesWrapper.get(target).attrs;
      StateList states = stateList(target);
      boolean player = mPlayer.has(target);
      CombatSystem.CombatResult physical = combatSystemResolver.calculateNativeFixedPhysicalDamage(
          defender, player, physicalRaw, states);
      CombatSystem.CombatResult elemental = combatSystemResolver.calculateNativeFixedElementalDamage(
          defender, player, false, elementalDamageType(skill.EType), elementalRaw, 0,
          states, nativeDifficultyContext(combatDifficulty(source, target)));
      StatRef hp = defender.get(Stat.hitpoints, StatRef.obtain());
      if (hp == null) continue;
      DamageEvent damage = DamageEvent.obtainMissile(source, target,
          physical.totalDamage + elemental.totalDamage, physical.physicalDamage, null, elemental);
      DamageSettlement.prepare(world, damage);
      DamageSettlement.commit(world, damage);
      if (hp.asFixed() <= 0f) {
        hp.set(0f);
        DamageSettlement.finishDeath(world, damage);
      }
    }
  }

  private int rollMonsterSkillDamage(int source, int minimum, int maximum) {
    int min = Math.max(0, minimum);
    long span = (long) Math.max(min, maximum) - min;
    if (span == 0) return min;
    com.riiablo.engine.server.component.AIWrapper wrapper = world.getMapper(
        com.riiablo.engine.server.component.AIWrapper.class).get(source);
    if (wrapper != null && wrapper.ai != null)
      return (int) (min + wrapper.ai.rollNativeSkillRandomNumber() % span);
    return rollNativeDamage(source, min, maximum);
  }

  /** Native SKILLS_SrvDo029: create or refresh the self Thunder Storm aura. */
  private void applyThunderStormState(
      SkillDoEvent event, Skills.Entry skill, int skillLevel) {
    if (!mUnitStates.has(event.entityId) || skill == null) {
      log.warn("[SORCERESS_THUNDER_STORM] phase=reject source={} reason=missing_state_or_skill",
          event.entityId);
      return;
    }
    UnitStates unitStates = mUnitStates.get(event.entityId);
    if (unitStates.stateList == null) unitStates.init(world, event.entityId);
    int stateId = StateId.THUNDERSTORM;
    if (skill.aurastate != null && !skill.aurastate.isEmpty()
        && !"thunderstorm".equalsIgnoreCase(skill.aurastate.trim())) {
      States.Entry row = files() != null && files().States != null
          ? files().States.get(skill.aurastate.trim()) : null;
      if (row != null) stateId = row.id;
    }
    int duration = Math.max(1, SkillFormula.evaluate(skill.auralencalc, skill, skillLevel,
        name -> getSkillLevel(event.entityId, skillIdByName(name))));
    int delay = SkillFormula.evaluate(skill.perdelay, skill, skillLevel,
        name -> getSkillLevel(event.entityId, skillIdByName(name)));
    if (delay <= 0) delay = Math.max(1, skill.Param != null && skill.Param.length > 0
        ? skill.Param[0] : 25);
    UnitState state = unitStates.stateList.addState(
        stateId, duration, Math.max(1, skillLevel), event.entityId);
    if (state == null) return;
    state.sourceEntityId = event.entityId;
    state.skillId = skill.Id;
    state.periodicDelayFrames = delay;
    state.periodicCountdownFrames = delay;
    state.thunderStormTargetId = -1;
    state.needsSync = true;
    log.info("[SORCERESS_THUNDER_STORM] phase=state source={} skill={} level={} state={} "
            + "duration={} delay={} range={} missile={}",
        event.entityId, skill.Id, skillLevel, StateId.getName(stateId), duration, delay,
        SkillFormula.evaluate(skill.aurarangecalc, skill, skillLevel), skill.srvmissilea);
  }

  private int skillIdByName(String name) {
    if (name == null || files() == null || files().skills == null) return -1;
    Skills.Entry entry = files().skills.get(name);
    return entry != null ? entry.Id : -1;
  }

  /** D2MOO SrvDo020: immediate authoritative current-life area damage. */
  private void applyStaticField(
      SkillDoEvent event, Skills.Entry skill, int skillLevel, Vector2 origin) {
    if (!SorceressSkills.isStaticField(skill)) {
      log.warn("[STATIC_FIELD] phase=reject source={} skill={} reason=native_row_mismatch",
          event.entityId, event.skillId);
      return;
    }
    int range = SorceressSkills.getStaticFieldRadius(skill, skillLevel);
    int damagePercent = SorceressSkills.getStaticFieldDamagePercent(skill, skillLevel);
    int minimumDamageFixed =
        SorceressSkills.getStaticFieldMinimumDamageFixed(skill, skillLevel);
    int difficulty = combatDifficulty(event.entityId, event.entityId);
    com.riiablo.codec.excel.DifficultyLevels.Entry difficultyRow =
        files() != null && files().DifficultyLevels != null
            ? files().DifficultyLevels.get(difficulty) : null;
    boolean expansion = !mPlayer.has(event.entityId)
        || mPlayer.get(event.entityId).data == null
        || mPlayer.get(event.entityId).data.isExpansion();
    com.riiablo.engine.server.combat.NativeCombatContext combatContext =
        com.riiablo.engine.server.combat.NativeCombatContext.forGameplay(difficulty, difficultyRow, expansion);
    int floorPercent = com.riiablo.engine.server.combat.NativeDifficultyRules
        .staticFieldLifeFloorPercent(combatContext, expansion);
    int damageType = staticFieldDamageType(skill.EType);
    int auraFilter = skill.aurafilter != 0 ? skill.aurafilter : 0x8783;
    float range2 = (float) range * range;
    IntBag candidates = world.getAspectSubscriptionManager()
        .get(Aspect.all(Position.class, AttributesWrapper.class)).getEntities();
    int hit = 0;
    int skippedAtFloor = 0;
    for (int i = 0; i < candidates.size(); i++) {
      int targetId = candidates.get(i);
      if (!isStaticFieldTarget(event.entityId, targetId, auraFilter)
          || origin.dst2(mPosition.get(targetId).position) > range2) continue;
      Attributes target = mAttributesWrapper.get(targetId).attrs;
      StatRef hp = target != null ? target.get(Stat.hitpoints, StatRef.obtain()) : null;
      StatRef maxHp = target != null ? target.get(Stat.maxhp, StatRef.obtain()) : null;
      if (hp == null || maxHp == null) continue;
      int rawFixed = SorceressSkills.calculateStaticFieldRawDamageFixed(
          toFixed8(hp.asFixed()), toFixed8(maxHp.asFixed()), damagePercent,
          minimumDamageFixed, floorPercent);
      if (rawFixed <= 0) {
        skippedAtFloor++;
        continue;
      }
      StateList targetStates = mUnitStates.has(targetId)
          ? mUnitStates.get(targetId).stateList : null;
      CombatSystem.StaticFieldDamageResult resolved =
          combatSystemResolver.calculateStaticFieldDamage(
              target, mPlayer.has(targetId), mPlayer.has(event.entityId), damageType,
              rawFixed, targetStates, combatContext,
              elementalPierce(mAttributesWrapper.has(event.entityId)
                  ? mAttributesWrapper.get(event.entityId).attrs : null,
                  stateList(event.entityId), damageType));
      if (resolved.damageFixed <= 0 && resolved.absorbedLifeFixed <= 0) continue;
      DamageEvent damage = DamageEvent.obtain(
          event.entityId, targetId, resolved.damageFixed / 256f);
      damage.absorbedLife = resolved.absorbedLifeFixed / 256f;
      DamageSettlement.prepare(world, damage);
      DamageSettlement.commit(world, damage);
      if (hp.asFixed() <= 0f) {
        hp.set(0f);
        DamageSettlement.finishDeath(world, damage);
      }
      hit++;
    }
    log.info("[STATIC_FIELD] phase=apply source={} skill={} level={} range={} filter=0x{} "
            + "damagePercent={} minimumFixed={} floorPercent={} difficulty={} hit={} "
            + "skippedAtFloor={}",
        event.entityId, event.skillId, skillLevel, range,
        Integer.toHexString(auraFilter), damagePercent, minimumDamageFixed,
        floorPercent, difficulty, hit, skippedAtFloor);
  }

  private boolean isStaticFieldTarget(int sourceId, int targetId, int filter) {
    if (sourceId == targetId || mCorpse.has(targetId) || !mPosition.has(targetId)
        || !mAttributesWrapper.has(targetId) || !sameZone(sourceId, targetId)) return false;
    boolean player = mPlayer.has(targetId);
    boolean monster = mMonster.has(targetId);
    if (!player && !monster) return false;
    if ((player && (filter & 0x0001) == 0)
        || (monster && (filter & 0x0002) == 0)) return false;
    if (monster) {
      Monster target = mMonster.get(targetId);
      if (target.monstats != null && target.monstats.npc) return false;
      if ((filter & 0x0080) != 0 && mNativeUnitFlags.has(targetId)
          && !NativeTargeting.canBeAttacked(mNativeUnitFlags.get(targetId))) return false;
      if ((filter & 0x0400) != 0) {
        if (target.monstats2 != null && target.monstats2.noSel) return false;
        if (mNativeUnitFlags.has(targetId)
            && !NativeTargeting.isValidCombatTarget(mNativeUnitFlags.get(targetId))) return false;
      }
    }
    if ((filter & (0x0100 | 0x2000)) != 0 && isTownUnit(targetId)) return false;
    if ((filter & 0x8000) != 0 && !isHostile(sourceId, targetId)) return false;
    return (filter & 0x0200) == 0 || hasStaticFieldLineOfSight(sourceId, targetId);
  }

  private boolean hasStaticFieldLineOfSight(int sourceId, int targetId) {
    return hasStaticFieldLineOfSight(sourceId,
        mPosition.has(sourceId) ? mPosition.get(sourceId).position : null, targetId);
  }

  private boolean hasStaticFieldLineOfSight(int sourceId, Vector2 origin, int targetId) {
    if (origin == null || !mPosition.has(targetId)) return true;
    Map currentMap = null;
    if (mMapWrapper.has(sourceId)) currentMap = mMapWrapper.get(sourceId).map;
    if (currentMap == null && mMapWrapper.has(targetId)) {
      currentMap = mMapWrapper.get(targetId).map;
    }
    if (currentMap == null || currentMap.getZone(origin) == null) return true;
    auraRay.set(origin, mPosition.get(targetId).position);
    return !currentMap.castRay(auraRay, DT1.Tile.FLAG_BLOCK_JUMP, 0, auraCollision);
  }

  private static int staticFieldDamageType(String element) {
    if ("fire".equalsIgnoreCase(element)) return CombatSystem.DAMAGE_FIRE;
    if ("cold".equalsIgnoreCase(element)) return CombatSystem.DAMAGE_COLD;
    if ("pois".equalsIgnoreCase(element) || "poison".equalsIgnoreCase(element)) {
      return CombatSystem.DAMAGE_POISON;
    }
    if ("mag".equalsIgnoreCase(element) || "magic".equalsIgnoreCase(element)) {
      return CombatSystem.DAMAGE_MAGIC;
    }
    return CombatSystem.DAMAGE_LIGHTNING;
  }

  private static int toFixed8(float value) {
    if (!(value > 0f)) return 0;
    double fixed = Math.floor(value * 256d);
    return fixed >= Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) fixed;
  }

  /** D2MOO SrvDo023: SpiderLay installs a movement state; StateUpdater emits its trail. */
  private void applySpiderLayState(SkillDoEvent event, Skills.Entry skill, int skillLevel) {
    if (!mUnitStates.has(event.entityId)) {
      log.warn("[SPIDER_LAY] phase=reject entity={} reason=no_unit_states", event.entityId);
      return;
    }
    UnitStates states = mUnitStates.get(event.entityId);
    if (states.stateList == null) states.init(world, event.entityId);
    int duration = SkillFormula.evaluate(skill.auralencalc, skill, skillLevel);
    if (duration <= 0) duration = 250;
    UnitState state = states.stateList.addState(
        StateId.SPIDERLAY, duration, skillLevel, event.entityId);
    if (state != null) {
      state.skillId = event.skillId;
      state.needsSync = true;
    }
    log.info("[SPIDER_LAY] phase=state entity={} skill={} level={} duration={}",
        event.entityId, event.skillId, skillLevel, duration);
  }

  /** D2MOO SrvDo023: Blaze stores skill/level on its timed self state. */
  private void applyBlazeState(SkillDoEvent event, Skills.Entry skill, int skillLevel) {
    if (!mUnitStates.has(event.entityId)) {
      mUnitStates.create(event.entityId).init(world, event.entityId);
    }
    UnitStates states = mUnitStates.get(event.entityId);
    if (states.stateList == null) states.init(world, event.entityId);
    int duration = SorceressSkills.getBlazeDuration(skill, skillLevel,
        name -> getBaseSkillLevel(event.entityId, name));
    UnitState state = states.stateList.addStateLayer(
        StateId.BLAZE, duration, skillLevel, event.entityId, skill.Id);
    if (state == null) return;
    state.needsSync = true;
    log.info("[SORCERESS_BLAZE] phase=state source={} skill={} level={} duration={}",
        event.entityId, skill.Id, skillLevel, duration);
  }

  /** D2MOO SrvDo023: Energy Shield installs its timed EventFunc24 self state. */
  private void applyEnergyShieldState(SkillDoEvent event, Skills.Entry skill, int skillLevel) {
    if (!mUnitStates.has(event.entityId)) {
      mUnitStates.create(event.entityId).init(world, event.entityId);
    }
    UnitStates states = mUnitStates.get(event.entityId);
    if (states.stateList == null) states.init(world, event.entityId);
    int duration = Math.max(1,
        SkillFormula.evaluate(skill.auralencalc, skill, Math.max(1, skillLevel)));
    UnitState state = states.stateList.addStateLayer(
        StateId.ENERGYSHIELD, duration, skillLevel, event.entityId, skill.Id);
    if (state == null) return;
    state.needsSync = true;
    log.info("[SORCERESS_ENERGY_SHIELD] phase=state source={} skill={} level={} duration={}",
        event.entityId, skill.Id, skillLevel, duration);
  }

  private void applyVenom(SkillDoEvent event, Skills.Entry skill, int skillLevel) {
    if (!mUnitStates.has(event.entityId)) return;
    UnitStates states = mUnitStates.get(event.entityId);
    if (states.stateList == null) states.init(world, event.entityId);
    UnitState venom = AssassinSkills.applyVenomState(
        states.stateList, skill, skillLevel, event.entityId);
    if (venom == null) {
      log.warn("[ASSASSIN_VENOM] phase=reject entity={} skill={} reason=native_state_data",
          event.entityId, event.skillId);
      return;
    }
    log.info("[ASSASSIN_VENOM] phase=apply entity={} skill={} level={} duration={} "
            + "poison={}..{} poisonLength={}",
        event.entityId, event.skillId, skillLevel, venom.duration,
        venom.poisonMinDamage, venom.poisonMaxDamage, venom.poisonLengthOverride);
  }

  /** Native SrvDo018 defensive-buff path for Necromancer Bone Armor. */
  private void applyBoneArmor(SkillDoEvent event, Skills.Entry skill, int skillLevel) {
    if (!mUnitStates.has(event.entityId)) mUnitStates.create(event.entityId).init(world, event.entityId);
    UnitStates states = mUnitStates.get(event.entityId);
    if (states.stateList == null) states.init(world, event.entityId);
    UnitState armor = NecromancerSkills.applyBoneArmorState(
        states.stateList, skill, skillLevel, event.entityId,
        name -> getBaseSkillLevel(event.entityId, name),
        name -> files().skills.get(name));
    if (armor == null) {
      log.warn("[NECRO_BONE_ARMOR] phase=reject entity={} skill={} reason=native_state_data",
          event.entityId, event.skillId);
      return;
    }
    log.info("[NECRO_BONE_ARMOR] phase=apply entity={} skill={} level={} duration={} "
            + "absorb={}/{}",
        event.entityId, event.skillId, skillLevel, armor.duration,
        armor.runtimeValue, armor.getStatContributionValue(Stat.bonearmormax));
  }

  /** Native SrvDo018 defensive-buff path for Paladin Holy Shield. */
  private void applyHolyShield(SkillDoEvent event, Skills.Entry skill, int skillLevel) {
    if (!mPlayer.has(event.entityId) || !hasEquippedShield(event.entityId)) {
      log.info("[PALADIN_HOLY_SHIELD] phase=do_reject entity={} skill={} reason=no_shield",
          event.entityId, event.skillId);
      return;
    }
    if (!mUnitStates.has(event.entityId)) mUnitStates.create(event.entityId).init(world, event.entityId);
    UnitStates states = mUnitStates.get(event.entityId);
    if (states.stateList == null) states.init(world, event.entityId);
    UnitState shield = PaladinSkills.applyHolyShieldState(
        states.stateList, skill, skillLevel, event.entityId,
        name -> getBaseSkillLevel(event.entityId, name));
    if (shield == null) {
      log.warn("[PALADIN_HOLY_SHIELD] phase=do_reject entity={} skill={} reason=native_state_data",
          event.entityId, event.skillId);
      return;
    }
    log.info("[PALADIN_HOLY_SHIELD] phase=do_apply entity={} skill={} level={} duration={} "
            + "block={} defense={}", event.entityId, event.skillId, shield.level,
        shield.duration, shield.getStatContributionValue(Stat.toblock),
        shield.getStatContributionValue(Stat.skill_armor_percent));
    com.riiablo.engine.server.component.Sequence sequence = mSequence.get(event.entityId);
    if (sequence != null && sequence.playerHolyShield) sequence.holyShieldApplied = true;
  }

  /** Native SrvDo018 self buff for Frozen/Shiver/Chilling Armor. */
  private void applySorceressDefensiveArmor(
      SkillDoEvent event, Skills.Entry skill, int skillLevel) {
    if (!mUnitStates.has(event.entityId)) {
      mUnitStates.create(event.entityId).init(world, event.entityId);
    }
    UnitStates states = mUnitStates.get(event.entityId);
    if (states.stateList == null) states.init(world, event.entityId);
    UnitState armor = SorceressSkills.applyDefensiveArmorState(
        states.stateList, skill, skillLevel, event.entityId,
        name -> getBaseSkillLevel(event.entityId, name));
    if (armor == null) {
      log.warn("[SORCERESS_ARMOR] phase=do_reject source={} skill={} reason=native_state_data",
          event.entityId, event.skillId);
      return;
    }
    log.info("[SORCERESS_ARMOR] phase=do_apply source={} skill={} level={} state={} "
            + "duration={} defense={}",
        event.entityId, event.skillId, armor.level, StateId.getName(armor.stateId),
        armor.duration, armor.getStatContributionValue(Stat.skill_armor_percent));
  }

  /** Native SrvDo025: enchant an aligned unit, otherwise fall back to self. */
  private void applyEnchant(SkillDoEvent event, Skills.Entry skill, int skillLevel) {
    int targetId = event.targetId;
    if (targetId < 0 || !world.getEntityManager().isActive(targetId)
        || !hasPositiveLife(targetId) || !isPlayerAligned(targetId)
        || isHostile(event.entityId, targetId)) {
      targetId = event.entityId;
    }
    if (!mUnitStates.has(targetId)) mUnitStates.create(targetId).init(world, targetId);
    UnitStates targetStates = mUnitStates.get(targetId);
    if (targetStates.stateList == null) targetStates.init(world, targetId);
    int mastery = sorceressFireMasteryPercent(event.entityId);
    UnitState enchant = SorceressSkills.applyEnchantState(
        targetStates.stateList, skill, skillLevel, event.entityId,
        name -> getBaseSkillLevel(event.entityId, name), mastery);
    if (enchant == null) {
      log.warn("[SORCERESS_ENCHANT] phase=do_reject source={} target={} skill={} "
              + "reason=native_state_data",
          event.entityId, targetId, event.skillId);
      return;
    }
    log.info("[SORCERESS_ENCHANT] phase=do_apply source={} target={} requestedTarget={} "
            + "skill={} level={} duration={} fire={}..{} attackRating={} mastery={}",
        event.entityId, targetId, event.targetId, skill.Id, enchant.level,
        enchant.duration, enchant.getStatContributionValue(Stat.firemindam),
        enchant.getStatContributionValue(Stat.firemaxdam),
        enchant.getStatContributionValue(Stat.item_tohit_percent), mastery);
  }

  private int sorceressFireMasteryPercent(int entityId) {
    int value = 0;
    if (mAttributesWrapper.has(entityId)) {
      Attributes attrs = mAttributesWrapper.get(entityId).attrs;
      StatRef mastery = attrs != null
          ? attrs.get(Stat.passive_fire_mastery, StatRef.obtain()) : null;
      value = mastery != null ? Math.max(0, mastery.asInt()) : 0;
    }
    StateList states = mUnitStates.has(entityId)
        ? mUnitStates.get(entityId).stateList : null;
    if (states != null) {
      value += Math.max(0, states.getTotalStatContribution(Stat.passive_fire_mastery));
    }
    if (value == 0 && mPlayer.has(entityId) && mPlayer.get(entityId).data != null) {
      int level = Math.max(0, mPlayer.get(entityId).data.getSkill(SkillId.FIRE_MASTERY));
      if (level > 0) {
        Skills.Entry mastery = files().skills.get(SkillId.FIRE_MASTERY);
        value = SorceressSkills.getFireMasteryPercent(mastery, level);
      }
    }
    return Math.max(0, value);
  }

  private boolean hasEquippedShield(int entityId) {
    if (!mPlayer.has(entityId) || mPlayer.get(entityId).data == null) return false;
    ItemData items = mPlayer.get(entityId).data.getItems();
    if (items == null) return false;
    Item left = items.getEquipped(BodyLoc.LARM);
    Item right = items.getEquipped(BodyLoc.RARM);
    return (left != null && left.type != null && left.type.is(com.riiablo.item.Type.SHLD))
        || (right != null && right.type != null && right.type.is(com.riiablo.item.Type.SHLD));
  }

  /** D2MOO SrvDo060: central segment plus two perpendicular maker paths. */
  private void spawnNecromancerBoneWall(
      SkillDoEvent event, Skills.Entry skill, int skillLevel, Vector2 caster) {
    if (factory == null || !NecromancerSkills.isBoneWall(skill)) return;
    MonStats.Entry summon = resolveSummonMonster(skill.summon);
    if (summon == null) {
      log.warn("[NECRO_BONE_WALL] phase=reject source={} reason=missing_summon row={}",
          event.entityId, skill.summon);
      return;
    }
    Vector2 center = resolveTargetPoint(event, caster, new Vector2());
    int duration = NecromancerSkills.getBoneWallDurationFrames(skill);
    int controller = createBoneWallSegment(
        event.entityId, summon, skill, skillLevel, duration, center, center,
        Engine.INVALID_ENTITY);
    if (controller == Engine.INVALID_ENTITY) {
      log.info("[NECRO_BONE_WALL] phase=reject source={} position=({}, {}) reason=center_blocked",
          event.entityId, center.x, center.y);
      return;
    }
    SummonedPet root = mSummonedPet.has(controller) ? mSummonedPet.get(controller) : null;
    if (root != null) root.controllerId = controller;

    Vector2 direction = boneWallDirection(caster, center, new Vector2());
    int perSide = NecromancerSkills.getBoneWallSegmentsPerSide(skill, skillLevel);
    IntSet coordinates = new IntSet(perSide * 2 + 1);
    coordinates.add(coordinateKey(MathUtils.round(center.x), MathUtils.round(center.y)));
    int created = 1;
    for (int side : new int[] {-1, 1}) {
      for (int index = 1; index <= perSide; index++) {
        // SrvDo13 emits a segment whenever the maker crosses a new subtile.
        Vector2 position = new Vector2(center).mulAdd(direction, side * index);
        int x = MathUtils.round(position.x);
        int y = MathUtils.round(position.y);
        if (!coordinates.add(coordinateKey(x, y))) continue;
        if (createBoneWallSegment(event.entityId, summon, skill, skillLevel,
            duration, new Vector2(x, y), center, controller) != Engine.INVALID_ENTITY) {
          created++;
        }
      }
    }
    log.info("[NECRO_BONE_WALL] phase=created source={} skill={} level={} controller={} "
            + "requested={} created={} duration={} center=({}, {}) direction=({}, {})",
        event.entityId, skill.Id, skillLevel, controller, 1 + perSide * 2, created,
        duration, center.x, center.y, direction.x, direction.y);
  }

  /** D2MOO SrvDo062: twelve fixed offsets around the selected unit. */
  private void spawnNecromancerBonePrison(
      SkillDoEvent event, Skills.Entry skill, int skillLevel) {
    if (factory == null || !NecromancerSkills.isBonePrison(skill)
        || event.targetId < 0 || !mPosition.has(event.targetId)
        || isTownUnit(event.targetId)) {
      log.info("[NECRO_BONE_PRISON] phase=reject source={} target={} reason=target_or_town",
          event.entityId, event.targetId);
      return;
    }
    MonStats.Entry summon = resolveSummonMonster(skill.summon);
    if (summon == null) {
      log.warn("[NECRO_BONE_PRISON] phase=reject source={} reason=missing_summon row={}",
          event.entityId, skill.summon);
      return;
    }
    Vector2 center = new Vector2(mPosition.get(event.targetId).position);
    int duration = NecromancerSkills.getBoneWallDurationFrames(skill);
    int controller = Engine.INVALID_ENTITY;
    int created = 0;
    int[] offset = new int[2];
    for (int index = 0; index < NecromancerSkills.getBonePrisonSegmentCount(); index++) {
      NecromancerSkills.getBonePrisonOffset(index, offset);
      Vector2 position = new Vector2(center.x + offset[0], center.y + offset[1]);
      // SrvDo062 summons the same bonewall row at all twelve offsets. The
      // following hcIdx values are Council Members, not bone art variants.
      int segment = createBonePrisonSegment(event.entityId, summon, skill, skillLevel,
          duration, position, center, controller);
      if (segment == Engine.INVALID_ENTITY) continue;
      if (controller == Engine.INVALID_ENTITY) {
        controller = segment;
        SummonedPet root = mSummonedPet.has(segment) ? mSummonedPet.get(segment) : null;
        if (root != null) root.controllerId = segment;
      }
      created++;
    }
    log.info("[NECRO_BONE_PRISON] phase=created source={} target={} skill={} level={} "
            + "controller={} requested={} created={} duration={} center=({}, {})",
        event.entityId, event.targetId, skill.Id, skillLevel, controller,
        NecromancerSkills.getBonePrisonSegmentCount(), created, duration,
        center.x, center.y);
  }

  /** SkillMonst::Do104 -> MonsterSpawn::sub_6FC6A810 / sub_6FC6A350. */
  private void spawnDiabPrison(SkillDoEvent event, Skills.Entry skill) {
    if (factory == null) return;
    MonStats.Entry summon = resolveSummonMonster(skill.summon);
    if (summon == null || summon.hcIdx != 340) return;
    int target = event.targetId;
    // Native no-unit target encodes UNIT_OBJECT in firstPointY and its GUID in X.
    if (target < 0 && event.targetVec != null && event.targetVec.y == 2
        && event.targetVec.x == (int) event.targetVec.x) {
      int object = (int) event.targetVec.x;
      if (object >= 0 && mObject.has(object)) target = object;
    }
    if (target < 0 || !mPosition.has(target) || isTownUnit(target)
        || !mMapWrapper.has(target) || mMapWrapper.get(target).zone == null) return;
    Vector2 center = mPosition.get(target).position;
    int x = (int) center.x, y = (int) center.y;
    int[][] offsets = {{1, 1}, {1, -1}, {-1, -1}, {-1, 1}};
    com.badlogic.gdx.utils.IntArray members = new com.badlogic.gdx.utils.IntArray(4);
    ComponentMapper<com.riiablo.engine.server.component.DiabPrison> links =
        world.getMapper(com.riiablo.engine.server.component.DiabPrison.class);
    for (int i = 0; i < 4; i++) {
      int id = factory.createDiabPrisonSegment(summon.hcIdx + i,
          x + offsets[i][0], y + offsets[i][1]);
      if (id < 0) { if (i == 0) break; else continue; }
      members.add(id);
      links.create(id).members = members;
      if (mMonster.has(id)) mMonster.get(id).minionOwnerId = members.first();
    }
    log.info("[DIAB_PRISON] phase=created source={} target={} skill={} root={} created={} center=({}, {}) members={}",
        event.entityId, target, skill.Id, members.size == 0 ? -1 : members.first(),
        members.size, x, y, members);
  }

  private int createBoneWallSegment(int owner, MonStats.Entry summon, Skills.Entry skill,
      int skillLevel, int duration, Vector2 position, Vector2 facing, int controller) {
    int entity = factory.createBoneWallSegment(
        owner, summon, skill.Id, skillLevel, duration, position.x, position.y);
    if (entity == Engine.INVALID_ENTITY) return entity;
    if (mSummonedPet.has(entity)) {
      SummonedPet pet = mSummonedPet.get(entity);
      pet.boneWall = true;
      pet.controllerId = controller == Engine.INVALID_ENTITY ? entity : controller;
    }
    applySummonSkillStats(owner, entity, skill, skillLevel, true);
    if (mCofReference.has(entity) && skill.summode != null && !skill.summode.isEmpty()) {
      int mode = files().MonMode.index(skill.summode);
      if (mode >= 0) {
        mCofReference.get(entity).mode = (byte) mode;
        // Original Bone Wall renders the complete S1 birth, then holds NU.
        // A mode assignment alone leaves S1 looping without a completion path.
        if (mode == Engine.Monster.MODE_S1) {
          mSequence.create(entity).sequence(Engine.Monster.MODE_S1, Engine.Monster.MODE_NU);
        }
      }
    }
    if (mAngle.has(entity)) {
      Vector2 direction = mAngle.get(entity).target.set(facing).sub(position);
      if (direction.isZero(0.0001f)) direction.set(1f, 0f);
      direction.nor();
    }
    return entity;
  }

  private int createBonePrisonSegment(int owner, MonStats.Entry summon, Skills.Entry skill,
      int skillLevel, int duration, Vector2 position, Vector2 facing, int controller) {
    int entity = factory.createBonePrisonSegment(
        owner, summon, skill.Id, skillLevel, duration, position.x, position.y);
    if (entity == Engine.INVALID_ENTITY) return entity;
    if (mSummonedPet.has(entity)) {
      SummonedPet pet = mSummonedPet.get(entity);
      pet.boneWall = false;
      pet.controllerId = controller == Engine.INVALID_ENTITY ? entity : controller;
    }
    applySummonSkillStats(owner, entity, skill, skillLevel, true);
    if (mAngle.has(entity)) {
      // Original SrvDo062 faces each segment toward the targeted unit. These
      // stationary units have no movement update to initialize their facing.
      Vector2 direction = new Vector2(facing).sub(position);
      if (direction.isZero(0.0001f)) direction.set(1f, 0f);
      mAngle.get(entity).set(direction.nor());
    }
    return entity;
  }

  static Vector2 boneWallDirection(Vector2 caster, Vector2 target, Vector2 out) {
    out.set(target).sub(caster);
    if (out.isZero(0.0001f)) out.set(1f, 0f);
    return out.rotate90(1).nor();
  }

  private static int coordinateKey(int x, int y) {
    return x * 73856093 ^ y * 19349663;
  }

  private void armBladeShield(SkillDoEvent event, Skills.Entry skill, int skillLevel) {
    if (!mUnitStates.has(event.entityId)) return;
    UnitStates states = mUnitStates.get(event.entityId);
    if (states.stateList == null) states.init(world, event.entityId);
    UnitState bladeShield = states.stateList.getState(StateId.BLADESHIELD);
    if (bladeShield == null || bladeShield.skillId != event.skillId) {
      // Synthetic/server-only event paths may not have run Actioneer's start
      // callback. Recreate the same native stat list before arming it.
      bladeShield = AssassinSkills.applyBladeShieldState(
          states.stateList, skill, skillLevel, event.entityId);
    }
    if (bladeShield == null) {
      log.warn("[ASSASSIN_BLADE_SHIELD] phase=do_reject entity={} skill={} reason=missing_state",
          event.entityId, event.skillId);
      return;
    }
    bladeShield.periodicCountdownFrames = 0;
    bladeShield.needsSync = true;
    log.info("[ASSASSIN_BLADE_SHIELD] phase=armed entity={} skill={} level={} delay={}",
        event.entityId, event.skillId, bladeShield.level, bladeShield.periodicDelayFrames);
  }

  private static boolean isVenom(Skills.Entry skill) {
    return skill != null && skill.aurastate != null
        && "venomclaws".equalsIgnoreCase(skill.aurastate.trim());
  }

  static boolean isBoneArmor(Skills.Entry skill) {
    return skill != null && (skill.Id == SkillId.BONE_ARMOR
        || skill.aurastate != null
        && "bonearmor".equalsIgnoreCase(skill.aurastate.trim()));
  }

  /** Native SrvDo047: apply DIMVISION and defense reduction to hostile units in range. */
  private void applyCloakOfShadows(SkillDoEvent event, Skills.Entry skill, int skillLevel,
      Vector2 caster) {
    UnitStates selfStates = mUnitStates.has(event.entityId)
        ? mUnitStates.get(event.entityId) : mUnitStates.create(event.entityId);
    if (selfStates.stateList == null) selfStates.init(world, event.entityId);
    UnitState self = AssassinSkills.applyCloakSelf(
        selfStates.stateList, skill, Math.max(1, skillLevel), event.entityId);
    if (self == null) return;
    int duration = SkillFormula.evaluate(skill.auralencalc, skill, skillLevel);
    if (duration <= 0) {
      int base = firstParam(skill, 3, 200);
      int step = firstParam(skill, 4, 25);
      duration = base + skillLevel * step;
    }
    duration = Math.max(1, duration);
    int range = SkillFormula.evaluate(skill.aurarangecalc, skill, skillLevel);
    if (range <= 0) {
      int base = firstParam(skill, 1, 30);
      int step = firstParam(skill, 2, 30);
      range = base + skillLevel * step;
    }
    range = Math.max(1, Math.min(128, range));
    int defenseReduction = skill.aurastatcalc != null && skill.aurastatcalc.length > 0
        ? SkillFormula.evaluate(skill.aurastatcalc[0], skill, skillLevel) : 0;
    short defenseStat = skill.aurastat != null && skill.aurastat.length > 0
        && skill.aurastat[0] != null ? Stat.index(skill.aurastat[0]) : -1;
    int targetStateId = stateId(skill.auratargetstate);
    if (targetStateId < 0) targetStateId = StateId.DIMVISION;
    int affected = 0;
    IntBag entities = world.getAspectSubscriptionManager()
        .get(Aspect.all(Position.class)).getEntities();
    float range2 = range * (float) range;
    for (int i = 0; i < entities.size(); i++) {
      int targetId = entities.get(i);
      if (targetId == event.entityId || !isHostile(event.entityId, targetId)
          || !mPosition.has(targetId) || !hasPositiveLife(targetId)
          || caster.dst2(mPosition.get(targetId).position) > range2) continue;
      if (!mUnitStates.has(targetId)) mUnitStates.create(targetId).init(world, targetId);
      UnitStates states = mUnitStates.get(targetId);
      if (states.stateList == null) states.init(world, targetId);
      UnitState state = states.stateList.applyCurseState(
          files() != null ? files().States : null,
          targetStateId, duration, skillLevel, event.entityId, event.skillId,
          Math.abs(defenseReduction), defenseStat, defenseReduction,
          NativeStatResolver.Operation.ADD);
      if (state != null) {
        AssassinSkills.applyCloakTargetStats(state, skill, skillLevel);
        state.needsSync = true;
        affected++;
      }
    }
    log.info("[CLOAK_OF_SHADOWS] phase=apply source={} skill={} level={} range={} duration={} "
            + "defense={} affected={} status=PASS",
        event.entityId, event.skillId, skillLevel, range, duration, defenseReduction, affected);
  }

  /** SrvDo102: same target for every maker; only the seeded initializer spreads them. */
  private int nextDiabWallCastId;
  private void spawnDiabWall(SkillDoEvent event, Skills.Entry skill, int level) {
    Missiles.Entry row = skill.srvmissilea == null ? null : files().Missiles.get(skill.srvmissilea);
    if (row == null) return;
    Vector2 start = mPosition.get(event.entityId).position;
    Vector2 target = event.targetVec == null ? new Vector2() : new Vector2(event.targetVec);
    if (event.targetId >= 0 && world.getEntityManager().isActive(event.targetId)
        && mPosition.has(event.targetId)) target.set(mPosition.get(event.targetId).position);
    int sx = MathUtils.floor(start.x), sy = MathUtils.floor(start.y);
    int tx = MathUtils.floor(target.x), ty = MathUtils.floor(target.y);
    if (tx == 0 || ty == 0) return; // GetXAndYFromTargetUnit requires both coordinates.
    if (sx == tx && sy == ty) { tx++; ty++; }
    if (Math.abs(tx - sx) >= 100 || Math.abs(ty - sy) >= 100) return;
    int count = SkillFormula.evaluate(skill.calc1, skill, level, name -> getBaseSkillLevel(event.entityId, name));
    int created = 0;
    int castId = ++nextDiabWallCastId;
    for (int i = 0; i < count; i++) {
      Vector2 direction = new Vector2(tx - sx, ty - sy).nor();
      int id = createMissile(row, direction, new Vector2(sx, sy), event.entityId, null, level);
      if (id < 0 || !mMissile.has(id)) continue;
      Missile maker = mMissile.get(id);
      NativeDiabWall.initialize(maker, level, i, sx, sy, tx, ty, direction);
      maker.diabWallCastId = castId;
      float speed = row.Vel + level * row.VelLev / 8;
      int slow = ServerEntityFactory.slowMissileVelocityPercent(row, stateList(event.entityId));
      if (slow > 0) speed = speed * slow / 100f;
      if (mVelocity.has(id)) mVelocity.get(id).velocity.set(direction).setLength(speed);
      if (mAngle.has(id)) mAngle.get(id).target.set(direction);
      created++;
      log.info("[DIAB_WALL] phase=maker source={} maker={} ordinal={} level={} charged={} lifetime={} target=({}, {})",
          event.entityId, id, i, level, maker.chargedBoltPath, maker.nativeLifetimeFrames, tx, ty);
    }
    log.info("[DIAB_WALL] phase=create source={} requested={} created={} level={}", event.entityId, count, created, level);
  }

  /** SrvDo103's action1: original saved target, live melee range, skill-only packet. */
  private void applyDiabRun(SkillDoEvent event, Skills.Entry skill, int level) {
    int source = event.entityId, target = event.targetId;
    Casting cast = mCasting.get(source);
    if (cast == null || cast.diabRun == null || !cast.diabRun.hitProcessed
        || cast.diabRun.damageProcessed || !cast.diabRun.tail || cast.diabRun.cursor >>> 8 != 18
        || cast.skillId != 198) return;
    cast.diabRun.damageProcessed = true;
    if (target != cast.diabRun.targetId || !mMonster.has(source) || target < 0
        || !world.getEntityManager().isActive(target) || !mPosition.has(target)
        || !mAttributesWrapper.has(target) || !hasPositiveLife(target)
        || (!mPlayer.has(target) && !mMonster.has(target) && !mMercenary.has(target))
        || !sameZone(source, target) || isTownUnit(source) || isTownUnit(target)
        || !isHostile(source, target) || !mNativeUnitFlagsValid(target)
        || !world.getSystem(Actioneer.class).isInLiveMeleeRange(source, target)) {
      log.info("[DIAB_RUN] phase=hit_reject source={} target={} reason=invalid_or_out_of_range", source, target);
      return;
    }
    Attributes defender = mAttributesWrapper.get(target).attrs;
    // ResultFlags=5 already includes SUCCESSFULHIT: no AR, block, dodge or weapon roll.
    int min = MissileDamageResolver.skillPhysicalDamage(skill, level, true, name -> getBaseSkillLevel(source, name));
    int max = MissileDamageResolver.skillPhysicalDamage(skill, level, false, name -> getBaseSkillLevel(source, name));
    int raw = rollNativeDamage(source, min, max);
    CombatSystem.CombatResult physical = combatSystemResolver.calculateNativeFixedPhysicalDamage(
        defender, mPlayer.has(target), raw, stateList(target));
    StatRef hp = defender.get(Stat.hitpoints, StatRef.obtain());
    float before = hp.asFixed();
    DamageEvent damage = DamageEvent.obtainMissile(source, target, physical.totalDamage, physical.physicalDamage, null);
    DamageSettlement.prepare(world, damage);
    float applied = Math.max(0f, damage.damage);
    DamageSettlement.commit(world, damage, true);
    if (hp.asFixed() <= 0f || (applied > 0f && hp.asFixed() < 1f)) {
      hp.set(0f);
      DamageSettlement.finishDeath(world, damage);
    } else if (physical.totalDamage > 0) {
      world.getSystem(Actioneer.class).queueHitReaction(target, physical);
    }
    log.info("[DIAB_RUN] phase=hit source={} target={} level={} raw={} range={}..{} damage={} hp={}->{}",
        source, target, level, raw, min, max, damage.damage, before, hp.asFixed());
  }

  /** SrvDo100: elemental damage and FrzLen are independent (1.10f EType=mag). */
  private void applyDiabCold(SkillDoEvent event, Skills.Entry skill, int level) {
    int source = event.entityId, target = event.targetId;
    StateList targetStates = target < 0 ? null : stateList(target);
    if (!mMonster.has(source) || target < 0 || target == source
        || !world.getEntityManager().isActive(target)
        || (!mPlayer.has(target) && !mMonster.has(target) && !mMercenary.has(target))
        || !mPosition.has(target) || !mAttributesWrapper.has(target)
        || mCorpse.has(target) || !hasPositiveLife(target)
        || !sameZone(source, target) || isTownUnit(source) || isTownUnit(target)
        || !isHostile(source, target) || !mNativeUnitFlagsValid(target)
        || (targetStates != null && targetStates.hasState(StateId.UNINTERRUPTABLE))) {
      log.info("[DIAB_COLD] phase=reject source={} target={} reason=invalid_unit_target", source, target);
      return;
    }
    // No attack rating, melee-distance reroll, weapon/SrcDam, or missile
    // entity. Native SUNIT_GetTargetUnit never falls back to cast coordinates.
    Attributes defender = mAttributesWrapper.get(target).attrs;
    Attributes attacker = mAttributesWrapper.has(source) ? mAttributesWrapper.get(source).attrs : null;
    StateList sourceStates = stateList(source);
    int min = MissileDamageResolver.skillElementalDamage(skill, level, true, name -> getBaseSkillLevel(source, name));
    int max = MissileDamageResolver.skillElementalDamage(skill, level, false, name -> getBaseSkillLevel(source, name));
    int raw = rollNativeDamage(source, min, max);
    int type = elementalDamageType(skill.EType);
    int difficulty = combatDifficulty(source, target);
    boolean player = mPlayer.has(target) || mMercenary.has(target);
    CombatSystem.CombatResult result = combatSystemResolver.calculateNativeFixedElementalDamage(
        defender, player, false, type, raw, elementalPierce(attacker, sourceStates, type),
        targetStates, nativeDifficultyContext(difficulty));
    int baseLength = NativeDiabCold.freezeLength(skill, level);
    int length = combatSystemResolver.resolveColdLengthBeforeState(defender, player,
        baseLength, elementalPierce(attacker, sourceStates, CombatSystem.DAMAGE_COLD),
        targetStates, nativeDifficultyContext(difficulty));
    StatRef hp = defender.get(Stat.hitpoints, StatRef.obtain());
    if (hp == null) return;
    float before = hp.asFixed();
    DamageEvent damage = DamageEvent.obtainMissile(source, target, result.totalDamage, 0f, null, result);
    DamageSettlement.prepare(world, damage);
    // Apply control even when magic damage was resisted/absorbed to zero.
    UnitStates states = mUnitStates.create(target);
    if (states.stateList == null) states.init(world, target);
    StateUpdater updater = world.getSystem(StateUpdater.class);
    if (updater != null && length > 0)
      updater.applyState(target, StateId.FREEZE, length, level, source, 0, CombatSystem.DAMAGE_COLD);
    float applied = Math.max(0f, damage.damage);
    DamageSettlement.commit(world, damage, true);
    if (hp.asFixed() <= 0f || (applied > 0f && hp.asFixed() < 1f)) {
      hp.set(0f);
      DamageSettlement.finishDeath(world, damage);
    }
    log.info("[DIAB_COLD] phase=hit source={} target={} skill={} level={} type={} raw={} range={}..{} "
            + "resolved={} applied={} freezeLength={} resistedLength={} hp={}->{}", source, target,
        skill.Id, level, skill.EType, raw, min, max, result.totalDamage, damage.damage,
        baseLength, length, before, hp.asFixed());
  }

  private boolean validPsychicTarget(int source, int target) {
    return target >= 0 && source != target && mPosition.has(source) && mPosition.has(target)
        && (mPlayer.has(target) || mMonster.has(target) || mMercenary.has(target))
        && mAttributesWrapper.has(target) && hasPositiveLife(target) && !mCorpse.has(target)
        && sameZone(source, target) && !isTownUnit(source) && !isTownUnit(target)
        && isHostile(source, target) && mNativeUnitFlagsValid(target);
  }

  /** SrvDo033/051 are direct spell packets, resolved once at the cast keyframe. */
  private void applyAssassinMindSkill(SkillDoEvent event, Skills.Entry skill, int level) {
    int source = event.entityId;
    if (isTownUnit(source)) return;
    if (skill.srvdofunc == 33) {
      if (validPsychicTarget(source, event.targetId))
        applyAssassinMindDamage(source, event.targetId, skill, level, false);
      return;
    }
    Vector2 centre = resolveTargetPoint(event, mPosition.get(source).position, new Vector2());
    int range = Math.max(0, SkillFormula.evaluate(skill.aurarangecalc, skill, level));
    IntBag targets = world.getAspectSubscriptionManager()
        .get(Aspect.all(Position.class, AttributesWrapper.class)).getEntities();
    // Native SrvDo051 rolls a single shared area damage range before iteration.
    int min = MissileDamageResolver.skillPhysicalDamage(skill, level, true,
        name -> getBaseSkillLevel(source, name));
    int max = MissileDamageResolver.skillPhysicalDamage(skill, level, false,
        name -> getBaseSkillLevel(source, name));
    int sharedPhysical = rollAssassinDamage(source, min, max);
    for (int i = 0; i < targets.size(); i++) {
      int target = targets.get(i);
      if (!validPsychicTarget(source, target)
          || centre.dst2(mPosition.get(target).position) > (float) range * range) continue;
      if (!tryMindBlastConversion(source, target, skill, level))
        applyAssassinMindDamage(source, target, skill, level, true, sharedPhysical);
    }
  }

  private void applyAssassinMindDamage(int source, int target, Skills.Entry skill,
      int level, boolean blast) {
    int min = MissileDamageResolver.skillPhysicalDamage(skill, level, true,
        name -> getBaseSkillLevel(source, name));
    int max = MissileDamageResolver.skillPhysicalDamage(skill, level, false,
        name -> getBaseSkillLevel(source, name));
    applyAssassinMindDamage(source, target, skill, level, blast,
        rollAssassinDamage(source, min, max));
  }

  private void applyAssassinMindDamage(int source, int target, Skills.Entry skill,
      int level, boolean blast, int rawPhysical) {
    Attributes defender = mAttributesWrapper.get(target).attrs;
    StateList targetStates = stateList(target);
    boolean player = mPlayer.has(target), sourcePlayer = mPlayer.has(source);
    CombatSystem.CombatResult physical = combatSystemResolver.calculateFixedPhysicalDamage(
        defender, player, sourcePlayer, rawPhysical, targetStates);
    CombatSystem.CombatResult elemental = null;
    if (!blast) {
      int min = MissileDamageResolver.skillElementalDamage(skill, level, true,
          name -> getBaseSkillLevel(source, name));
      int max = MissileDamageResolver.skillElementalDamage(skill, level, false,
          name -> getBaseSkillLevel(source, name));
      elemental = combatSystemResolver.calculateNativeFixedElementalDamage(defender,
          player, sourcePlayer, elementalDamageType(skill.EType), rollAssassinDamage(source, min, max),
          0, targetStates, nativeDifficultyContext(combatDifficulty(source, target)));
    }
    float total = physical.totalDamageHp() + (elemental == null ? 0f : elemental.totalDamageHp());
    DamageEvent damage = DamageEvent.obtainMissile(source, target, total,
        physical.physicalDamageHp(), null, elemental);
    damage.suppressLeech = true;
    DamageSettlement.prepare(world, damage);
    DamageSettlement.commit(world, damage, true);
    if (!hasPositiveLife(target)) {
      DamageSettlement.finishDeath(world, damage);
      return;
    }
    boolean knockback = blast;
    if (blast) {
      int length = AssassinSkills.mindBlastStunLength(skill, level);
      if (mMonster.has(target)) {
        Monster monster = mMonster.get(target);
        if (monster.monstats == null || monster.monstats.Velocity == 0
            || monster.monstats.boss || monster.rank == MonsterRank.BOSS
            || (monster.rank != MonsterRank.NORMAL && monster.rank != MonsterRank.MINION
                && NativeUnitRandom.unit(world, gameSeed(), source).nextInt(100) < 90)) length = 0;
      }
      length = Math.min(length, mMercenary.has(target) ? 13 : 250);
      StateUpdater updater = world.getSystem(StateUpdater.class);
      if (updater != null && length > 0)
        updater.applyState(target, StateId.STUNNED, length, level, source, 0, 0);
    } else {
      Monster monster = mMonster.has(target) ? mMonster.get(target) : null;
      int category = player || mMercenary.has(target) ? 3
          : monster != null && (monster.monstats != null && monster.monstats.boss
              || monster.rank == MonsterRank.BOSS) ? 2
          : monster != null && monster.rank != MonsterRank.NORMAL ? 1 : 0;
      String calc = category == 3 ? skill.calc4 : category == 2 ? skill.calc3
          : category == 1 ? skill.calc2 : skill.calc1;
      int chance = SkillFormula.evaluate(calc, skill, level);
      knockback = chance > 0 && NativeUnitRandom.unit(world, gameSeed(), source).nextInt(100) < chance;
    }
    if (knockback) {
      Vector2 from = mPosition.get(source).position, to = mPosition.get(target).position;
      com.riiablo.engine.server.combat.StatusEffectApplier.forWorld(world)
          .applyKnockback(source, target, from.x, from.y, to.x, to.y);
    }
    Actioneer actioneer = world.getSystem(Actioneer.class);
    if (actioneer != null) actioneer.queueHitReaction(target, physical);
  }

  /** Native Mind Blast converts eligible monsters instead of applying its damage packet. */
  private boolean tryMindBlastConversion(int source, int target, Skills.Entry skill, int level) {
    if (!mMonster.has(target) || mMercenary.has(target) || mSummonedPet.has(target)) return false;
    Monster monster = mMonster.get(target);
    if (monster.monstats == null || monster.monstats.Align != 0 || monster.converted
        || !BarbarianSkills.canSwitchWarCryAi(monster, stateList(target))) return false;
    int chance = NecromancerSkills.nativeDiminishingPercent(skill, level, 4, 5);
    if (NativeUnitRandom.unit(world, gameSeed(), source).nextInt(100) > chance) return false;
    UnitStates holder = mUnitStates.create(target);
    if (holder.stateList == null) holder.init(world, target);
    // Mind Blast's conversion timer is the native 150..249 frame window.
    // Skills.txt carries small stun/knockback parameters in these slots, so
    // do not mistake those display values for the conversion lifetime.
    int duration = 150 + NativeUnitRandom.unit(world, gameSeed(), source).nextInt(100);
    UnitState conversion = holder.stateList.addState(StateId.CONVERSION, duration, level, source);
    if (conversion == null) return false;
    conversion.skillId = skill.Id;
    conversion.runtimeValue = source;
    Attributes attrs = mAttributesWrapper.get(target).attrs;
    Attributes owner = mAttributesWrapper.has(source) ? mAttributesWrapper.get(source).attrs : null;
    int ownerLevel = Math.max(1, statInt(owner, Stat.level));
    int targetLevel = Math.max(1, statInt(attrs, Stat.level));
    if (targetLevel > ownerLevel) {
      UnitState save = holder.stateList.addPermanentState(StateId.CONVERSION_SAVE);
      StatRef hp = attrs.get(Stat.hitpoints, StatRef.obtain());
      StatRef max = attrs.get(Stat.maxhp, StatRef.obtain());
      if (save != null && hp != null && max != null) {
        save.conversionOriginalLevel = targetLevel;
        save.conversionOriginalMaxHpEncoded = max.encodedValues();
        hp.set(Math.max(1f, hp.asFixed() * ownerLevel / targetLevel));
        max.set(Math.max(1f, max.asFixed() * ownerLevel / targetLevel));
        attrs.get(Stat.level, StatRef.obtain()).set(ownerLevel);
      }
    }
    monster.converted = true;
    monster.conversionOwnerId = source;
    monster.minionOwnerId = -1;
    NativeConversionLifecycle.bind(conversion, monster, mAttributesWrapper.get(target));
    world.getMapper(com.riiablo.engine.server.component.Target.class).remove(target);
    mCasting.remove(target);
    world.getMapper(com.riiablo.engine.server.component.Sequence.class).remove(target);
    conversion.needsSync = true;
    return true;
  }

  private int rollAssassinDamage(int source, int minimum, int maximum) {
    int min = Math.max(0, minimum), max = Math.max(min, maximum);
    return max - min > 1 ? min + NativeUnitRandom.unit(world, gameSeed(), source).nextInt(max - min) : min;
  }

  /** D2MOO SrvDo021: direct unit-target damage without creating a missile entity. */
  private void applyTelekinesis(SkillDoEvent event, Skills.Entry skill, int skillLevel) {
    int sourceId = event.entityId;
    int targetId = event.targetId;
    if (SorceressSkills.isTelekinesis(skill) && targetId >= 0 && mItem.has(targetId)) {
      pickupTelekinesisItem(event, skill, skillLevel);
      return;
    }
    if (!SorceressSkills.isTelekinesis(skill) || !mPlayer.has(sourceId)
        || targetId < 0 || (!mPlayer.has(targetId) && !mMonster.has(targetId))
        || !mPosition.has(sourceId) || !mPosition.has(targetId)
        || !mAttributesWrapper.has(sourceId) || !mAttributesWrapper.has(targetId)
        || sourceId == targetId || mCorpse.has(targetId)
        || !sameZone(sourceId, targetId) || isTownUnit(sourceId) || isTownUnit(targetId)
        || !isHostile(sourceId, targetId) || !mNativeUnitFlagsValid(targetId)
        || !hasPositiveLife(targetId)) {
      log.info("[TELEKINESIS] phase=reject source={} target={} skill={} reason=invalid_unit_target",
          sourceId, targetId, event.skillId);
      return;
    }
    int range = Math.max(0,
        SkillFormula.evaluate(skill.aurarangecalc, skill, skillLevel,
            name -> getBaseSkillLevel(sourceId, name)));
    if (mPosition.get(sourceId).position.dst2(mPosition.get(targetId).position)
        > (float) range * range) {
      log.info("[TELEKINESIS] phase=reject source={} target={} skill={} range={} reason=range",
          sourceId, targetId, event.skillId, range);
      return;
    }

    Attributes source = mAttributesWrapper.get(sourceId).attrs;
    Attributes target = mAttributesWrapper.get(targetId).attrs;
    StateList sourceStates = mUnitStates.has(sourceId)
        ? mUnitStates.get(sourceId).stateList : null;
    StateList targetStates = mUnitStates.has(targetId)
        ? mUnitStates.get(targetId).stateList : null;
    java.util.function.ToIntFunction<String> levels =
        name -> getBaseSkillLevel(sourceId, name);
    int physicalMin = MissileDamageResolver.skillPhysicalDamage(
        skill, skillLevel, true, levels);
    int physicalMax = MissileDamageResolver.skillPhysicalDamage(
        skill, skillLevel, false, levels);
    int physicalRaw = rollNativeDamage(sourceId, physicalMin, physicalMax);

    int elementalMin = MissileDamageResolver.skillElementalDamage(
        skill, skillLevel, true, levels);
    int elementalMax = MissileDamageResolver.skillElementalDamage(
        skill, skillLevel, false, levels);
    short masteryStat = elementalMasteryStat(skill.EType);
    int mastery = masteryStat == 0 ? 0 : Math.max(0, statInt(source, masteryStat)
        + (sourceStates != null ? sourceStates.getTotalStatContribution(masteryStat) : 0));
    elementalMin = saturatedScale(elementalMin, 100 + mastery, 100);
    elementalMax = saturatedScale(elementalMax, 100 + mastery, 100);
    int elementalRaw = rollNativeDamage(sourceId, elementalMin, elementalMax);
    int damageType = elementalDamageType(skill.EType);
    int pierce = elementalPierce(source, sourceStates, damageType);

    boolean sourcePlayer = true;
    boolean targetPlayer = mPlayer.has(targetId);
    CombatSystem.CombatResult physical =
        combatSystemResolver.calculateFixedPhysicalDamage(
            target, targetPlayer, sourcePlayer, physicalRaw, targetStates);
    CombatSystem.CombatResult elemental =
        combatSystemResolver.calculateFixedElementalDamage(
            target, targetPlayer, sourcePlayer, damageType, elementalRaw,
            pierce, targetStates, nativeDifficultyContext(combatDifficulty(sourceId, targetId)));
    StatRef hp = target.get(Stat.hitpoints, StatRef.obtain());
    if (hp == null) return;
    int resolved = physical.totalDamage + elemental.totalDamage;
    if (resolved <= 0 && elemental.absorbedLife <= 0) {
      log.info("[TELEKINESIS] phase=immune source={} target={} skill={} level={} raw={}..{}",
          sourceId, targetId, event.skillId, skillLevel, elementalMin, elementalMax);
      return;
    }
    DamageEvent damage = DamageEvent.obtainMissile(
        sourceId, targetId, resolved, physical.physicalDamage, null, elemental);
    DamageSettlement.prepare(world, damage);
    float applied = Math.max(0f, damage.damage);
    DamageSettlement.commit(world, damage, true);
    if (hp.asFixed() <= 0f || (applied > 0f && hp.asFixed() < 1f)) {
      hp.set(0f);
      DamageSettlement.finishDeath(world, damage);
    }
    log.info("[TELEKINESIS] phase=damage source={} target={} skill={} level={} range={} "
            + "physical={} elemental={} mastery={} pierce={} resolved={}",
        sourceId, targetId, event.skillId, skillLevel, range, physicalRaw,
        elementalRaw, mastery, pierce, resolved);
  }

  private int rollNativeDamage(int source, int minimum, int maximum) {
    com.riiablo.engine.server.component.SkillRandom state = mSkillRandom.create(source);
    NativeRng rng = state.state == 0 ? NativeRng.forUnit(gameSeed(), source) : new NativeRng(state.state);
    int value = rollNativeDamage(rng, minimum, maximum);
    state.state = rng.state();
    return value;
  }

  static int rollNativeDamage(NativeRng rng, int minimum, int maximum) {
    int min = Math.max(0, minimum);
    int max = Math.max(min, maximum);
    return max - min > 1 ? min + rng.nextInt(max - min) : min;
  }

  /** ITEMS_RollLimitedRandomNumber(seed, max-min) uses an exclusive upper bound. */
  static int rollNativeDamage(int minimum, int maximum) {
    int min = Math.max(0, minimum);
    int max = Math.max(min, maximum);
    long span = (long) max - min;
    if (span <= 1) return min;
    NativeRng rng = NamedRngStreams.open(0, "server-skill-damage", ((long) min << 32) ^ max);
    int offset = rng.nextInt((int) Math.min(Integer.MAX_VALUE, span - 1));
    return (int) Math.min(Integer.MAX_VALUE, (long) min + offset);
  }

  private static int elementalDamageType(String element) {
    if ("fire".equalsIgnoreCase(element)) return CombatSystem.DAMAGE_FIRE;
    if ("cold".equalsIgnoreCase(element) || "frze".equalsIgnoreCase(element)) {
      return CombatSystem.DAMAGE_COLD;
    }
    if ("pois".equalsIgnoreCase(element) || "poison".equalsIgnoreCase(element)) {
      return CombatSystem.DAMAGE_POISON;
    }
    if ("mag".equalsIgnoreCase(element) || "magic".equalsIgnoreCase(element)) {
      return CombatSystem.DAMAGE_MAGIC;
    }
    return CombatSystem.DAMAGE_LIGHTNING;
  }

  private static short elementalMasteryStat(String element) {
    if ("fire".equalsIgnoreCase(element)) return Stat.passive_fire_mastery;
    if ("ltng".equalsIgnoreCase(element) || "lightning".equalsIgnoreCase(element)) {
      return Stat.passive_ltng_mastery;
    }
    return 0;
  }

  private static int elementalPierce(
      Attributes source, StateList sourceStates, int damageType) {
    short itemStat;
    short passiveStat;
    switch (damageType) {
      case CombatSystem.DAMAGE_FIRE:
        itemStat = Stat.item_pierce_fire;
        passiveStat = Stat.passive_fire_pierce;
        break;
      case CombatSystem.DAMAGE_COLD:
        itemStat = Stat.item_pierce_cold;
        passiveStat = Stat.passive_cold_pierce;
        break;
      case CombatSystem.DAMAGE_POISON:
        itemStat = Stat.item_pierce_pois;
        passiveStat = Stat.passive_pois_pierce;
        break;
      case CombatSystem.DAMAGE_LIGHTNING:
        itemStat = Stat.item_pierce_ltng;
        passiveStat = Stat.passive_ltng_pierce;
        break;
      default:
        return 0;
    }
    int pierce = statInt(source, itemStat) + statInt(source, passiveStat);
    if (sourceStates != null) {
      pierce += sourceStates.getTotalStatContribution(itemStat);
      pierce += sourceStates.getTotalStatContribution(passiveStat);
    }
    return Math.max(0, pierce);
  }

  /**
   * Native SrvDo006 also services Slow Missiles.  The two skills share the
   * callback number in Skills.txt, but their aura target state/stat-list are
   * different: Inner Sight contributes armorclass while Slow Missiles only
   * installs the slowmissiles marker and skill_handofathena percentage.
   */
  private void applySlowMissiles(SkillDoEvent event, Skills.Entry skill, int skillLevel,
      Vector2 caster) {
    int duration = SkillFormula.evaluate(skill.auralencalc, skill, skillLevel);
    // 1.10f's level-one fallback is 12 seconds; each level adds 6 seconds.
    if (duration <= 0) duration = 300 + Math.max(0, skillLevel - 1) * 150;
    int range = SkillFormula.evaluate(skill.aurarangecalc, skill, skillLevel);
    if (range <= 0) range = 13 + Math.max(0, skillLevel - 1);
    duration = Math.max(1, duration);
    range = Math.max(1, Math.min(128, range));

    int slowPercent = 0;
    if (skill.aurastatcalc != null && skill.aurastatcalc.length > 0) {
      slowPercent = SkillFormula.evaluate(skill.aurastatcalc[0], skill, skillLevel);
    }
    if (slowPercent <= 0) slowPercent = AmazonSkills.getSlowMissilesPercent(skillLevel);
    slowPercent = Math.max(1, Math.min(100, slowPercent));

    int affected = 0;
    IntBag entities = world.getAspectSubscriptionManager()
        .get(Aspect.all(Position.class, AttributesWrapper.class)).getEntities();
    float range2 = range * (float) range;
    for (int i = 0; i < entities.size(); i++) {
      int targetId = entities.get(i);
      if (targetId == event.entityId || !isHostile(event.entityId, targetId)
          || !mPosition.has(targetId) || !hasPositiveLife(targetId)
          || caster.dst2(mPosition.get(targetId).position) > range2) continue;
      if (!mUnitStates.has(targetId)) mUnitStates.create(targetId).init(world, targetId);
      UnitStates states = mUnitStates.get(targetId);
      if (states.stateList == null) states.init(world, targetId);
      UnitState state = states.stateList.addStateLayer(
          StateId.SLOWMISSILES, duration, skillLevel, event.entityId, event.skillId);
      if (state == null) continue;
      state.setStatContribution(Stat.skill_handofathena, 0,
          NativeStatResolver.Operation.ADD, slowPercent);
      state.needsSync = true;
      affected++;
    }
    log.info("[SLOW_MISSILES] phase=apply source={} skill={} level={} range={} duration={} "
            + "velocityPercent={} affected={} status=PASS",
        event.entityId, event.skillId, skillLevel, range, duration, slowPercent, affected);
  }

  /** Native SrvDo006: apply Inner Sight's flat defense reduction to hostiles. */
  private void applyInnerSight(SkillDoEvent event, Skills.Entry skill, int skillLevel,
      Vector2 caster) {
    // Inner Sight is a timed aura in the 1.10 data.  Keep the data-driven
    // values when available, with the native level-one defaults as a guard for
    // stripped/modded Skills.txt rows.
    int duration = SkillFormula.evaluate(skill.auralencalc, skill, skillLevel);
    if (duration <= 0) duration = 200 + Math.max(0, skillLevel - 1) * 25;
    int range = SkillFormula.evaluate(skill.aurarangecalc, skill, skillLevel);
    if (range <= 0) range = 13 + Math.max(0, skillLevel - 1);
    duration = Math.max(1, duration);
    range = Math.max(1, Math.min(128, range));
    int defenseReduction = -AmazonSkills.calculateInnerSightDefenseReduce(skill, skillLevel);
    int affected = 0;
    IntBag entities = world.getAspectSubscriptionManager()
        .get(Aspect.all(Position.class, AttributesWrapper.class)).getEntities();
    float range2 = range * (float) range;
    for (int i = 0; i < entities.size(); i++) {
      int targetId = entities.get(i);
      if (targetId == event.entityId || !isHostile(event.entityId, targetId)
          || !mPosition.has(targetId) || !hasPositiveLife(targetId)
          || caster.dst2(mPosition.get(targetId).position) > range2) continue;
      if (!mUnitStates.has(targetId)) mUnitStates.create(targetId).init(world, targetId);
      UnitStates states = mUnitStates.get(targetId);
      if (states.stateList == null) states.init(world, targetId);
      UnitState state = states.stateList.addStateLayer(
          StateId.INNERSIGHT, duration, skillLevel, event.entityId, event.skillId);
      if (state == null) continue;
      // Unlike Cloak of Shadows, Inner Sight lowers armor by a fixed amount,
      // not a percentage.  Store it in the native armorclass stat-list so the
      // combat path can apply it before the attack-mode defense selection.
      state.setStatContribution(Stat.armorclass, 0,
          NativeStatResolver.Operation.ADD, defenseReduction);
      state.needsSync = true;
      affected++;
    }
    log.info("[INNER_SIGHT] phase=apply source={} skill={} level={} range={} duration={} "
            + "defense={} affected={} status=PASS",
        event.entityId, event.skillId, skillLevel, range, duration, defenseReduction, affected);
  }

  static boolean isCloakOfShadows(Skills.Entry skill) {
    return skill != null && skill.skill != null
        && "cloak of shadows".equalsIgnoreCase(skill.skill.trim());
  }

  /**
   * Native Necromancer SrvDo030/SrvDo059/SrvDo061 authority path. SrvDo030
   * and Confuse search around the selected point; Attract applies only to its
   * selected evil monster and lets the AI state drive later target selection.
   */
  private void applyNecromancerCurse(SkillDoEvent event, Skills.Entry skill, int skillLevel,
      Vector2 caster) {
    int function = event.srvdofunc != 0 ? event.srvdofunc : skill.srvdofunc;
    Vector2 center = resolveTargetPoint(event, caster, new Vector2());
    int nativeAuraRange = SkillFormula.evaluate(skill.aurarangecalc, skill, skillLevel);
    int range = function == 59 ? 0 : nativeAuraRange;
    range = Math.max(0, Math.min(128, range));
    float range2 = range * (float) range;
    int difficulty = curseDifficulty(event.entityId);
    com.riiablo.codec.excel.DifficultyLevels.Entry difficultyRow =
        files() != null && files().DifficultyLevels != null
            ? files().DifficultyLevels.get(difficulty) : null;
    int affected = 0;
    int curseStateId = NecromancerSkills.resolveCurseStateId(
        skill.auratargetstate, skill.skill);

    IntBag entities = world.getAspectSubscriptionManager()
        .get(Aspect.all(Position.class)).getEntities();
    for (int i = 0; i < entities.size(); i++) {
      int targetId = entities.get(i);
      if (function == 59 && targetId != event.targetId) continue;
      if (function != 59 && center.dst2(mPosition.get(targetId).position) > range2) continue;
      if (!isNecromancerCurseTarget(event.entityId, targetId, skill.aurafilter,
          function == 59 || function == 61)) continue;
      if ((curseStateId == StateId.DIMVISION || function == 61)
          && !canSwitchCurseAi(targetId)) continue;
      if (function == 59 && isNativeUnique(targetId)) continue;

      UnitStates targetStates = mUnitStates.has(targetId)
          ? mUnitStates.get(targetId) : mUnitStates.create(targetId).init(world, targetId);
      if (targetStates.stateList == null) targetStates.init(world, targetId);
      Attributes targetAttributes = mAttributesWrapper.has(targetId)
          ? mAttributesWrapper.get(targetId).attrs : null;
      boolean playerOrHireling = mPlayer.has(targetId) || mMercenary.has(targetId);
      UnitState state = NecromancerSkills.applyCurse(
          targetStates.stateList, files() != null ? files().States : null,
          skill, skillLevel, event.entityId, difficultyRow,
          targetAttributes, playerOrHireling);
      if (state != null) {
        affected++;
        if (function == 61) {
          int seed = gameSeed() ^ event.entityId * 0x45D9F3B
              ^ targetId * 31 ^ event.skillId;
          mNativeAiTargetOverride.create(targetId).setConfuse(
              event.entityId, event.skillId, state.duration, seed);
        } else if (function == 59) {
          installAttractTargetOverrides(event, skill, targetId, state.duration,
              Math.max(0, Math.min(128, nativeAuraRange)), caster);
        }
      }
    }
    log.info("[NECROMANCER_CURSE] phase=apply source={} skill={} function={} state={} "
            + "level={} difficulty={} center=({}, {}) range={} affected={} status={}",
        event.entityId, event.skillId, function,
        StateId.getName(NecromancerSkills.resolveCurseStateId(
            skill.auratargetstate, skill.skill)),
        skillLevel, difficulty, center.x, center.y, range, affected,
        affected > 0 ? "PASS" : "NO_TARGET");
  }

  /** Native SrvDo059: nearby switch-AI monsters receive a fixed monster target. */
  private void installAttractTargetOverrides(SkillDoEvent event, Skills.Entry skill,
      int attractedTargetId, int duration, int range, Vector2 caster) {
    if (range <= 0 || !mPosition.has(attractedTargetId)) return;
    int redirected = 0;
    float range2 = range * (float) range;
    IntBag entities = world.getAspectSubscriptionManager()
        .get(Aspect.all(Position.class, Monster.class)).getEntities();
    for (int i = 0; i < entities.size(); i++) {
      int candidate = entities.get(i);
      if (candidate == attractedTargetId || caster.dst2(mPosition.get(candidate).position) > range2
          || !isNecromancerCurseTarget(event.entityId, candidate, skill.aurafilter, true)) {
        continue;
      }
      Monster monster = mMonster.get(candidate);
      if (!canSwitchCurseAi(candidate)) continue;
      mNativeAiTargetOverride.create(candidate).setAttract(
          attractedTargetId, event.entityId, event.skillId, duration);
      redirected++;
    }
    log.info("[NECROMANCER_ATTRACT_AI] source={} skill={} target={} range={} duration={} "
            + "redirected={} status={}",
        event.entityId, event.skillId, attractedTargetId, range, duration, redirected,
        redirected > 0 ? "PASS" : "NO_NEARBY_MONSTER");
  }

  private boolean canSwitchCurseAi(int entityId) {
    if (!mMonster.has(entityId)) return false;
    Monster monster = mMonster.get(entityId);
    return monster.monstats != null && monster.monstats.switchai && !isNativeUnique(entityId);
  }

  private boolean isNativeUnique(int entityId) {
    Monster monster = mMonster.get(entityId);
    return monster.rank == MonsterRank.UNIQUE || monster.rank == MonsterRank.SUPER_UNIQUE;
  }

  private boolean isNecromancerCurseTarget(
      int sourceId, int targetId, int auraFilter, boolean monstersOnly) {
    if (targetId == sourceId || mCorpse.has(targetId) || mSummonedPet.has(targetId)) return false;
    boolean player = mPlayer.has(targetId);
    boolean monster = mMonster.has(targetId) && !mMercenary.has(targetId);
    if (!player && !monster) return false;
    if (monstersOnly && !monster) return false;
    int filter = auraFilter != 0 ? auraFilter : 0x583;
    if ((player && (filter & 1) == 0) || (monster && (filter & 2) == 0)) return false;
    if (monster) {
      Monster target = mMonster.get(targetId);
      if (target.monstats != null && target.monstats.npc) return false;
      if (!mNativeUnitFlagsValid(targetId)) return false;
    }
    if (!isHostile(sourceId, targetId)) return false;
    if (mAttributesWrapper.has(targetId)) {
      StatRef hp = mAttributesWrapper.get(targetId).attrs.get(Stat.hitpoints, StatRef.obtain());
      if (hp != null && hp.asFixed() <= 0f) return false;
    }
    if (mMapWrapper.has(sourceId) && mMapWrapper.has(targetId)) {
      MapWrapper sourceMap = mMapWrapper.get(sourceId);
      MapWrapper targetMap = mMapWrapper.get(targetId);
      if (sourceMap.map != null && targetMap.map != null && sourceMap.map != targetMap.map) {
        return false;
      }
      if ((filter & (0x100 | 0x2000)) != 0
          && targetMap.zone != null && targetMap.zone.isTown()) return false;
    }
    return true;
  }

  private int curseDifficulty(int sourceId) {
    if (mMapWrapper.has(sourceId) && mMapWrapper.get(sourceId).map != null) {
      return Math.max(0, Math.min(2, mMapWrapper.get(sourceId).map.getDifficulty()));
    }
    if (mPlayer.has(sourceId) && mPlayer.get(sourceId).data != null) {
      return Math.max(0, Math.min(2, mPlayer.get(sourceId).data.diff));
    }
    return 0;
  }

  private void spawnAssassinShadow(SkillDoEvent event, Skills.Entry skill, int skillLevel,
      Vector2 caster) {
    if (!mPlayer.has(event.entityId) || skill.summon == null || skill.summon.isEmpty()) {
      log.warn("[ASSASSIN_SHADOW] phase=reject owner={} skill={} reason=missing_owner_or_summon",
          event.entityId, event.skillId);
      return;
    }
    MonStats.Entry summon = files().monstats.get(skill.summon);
    if (summon == null) {
      log.warn("[ASSASSIN_SHADOW] phase=reject owner={} skill={} row={} reason=missing_monstats",
          event.entityId, event.skillId, skill.summon);
      return;
    }
    String petType = skill.pettype == null || skill.pettype.isEmpty()
        ? "shadowwarrior" : skill.pettype;
    int petMax = SkillFormula.evaluate(skill.petmax, skill, skillLevel);
    if (petMax <= 0) petMax = 1;
    Vector2 target = resolveTargetPoint(event, caster, new Vector2());
    int duration = Math.max(0, evaluateSummonFormula(event.entityId, skill.auralencalc,
        skill, skillLevel));
    int petId = factory.createSummonedPet(event.entityId, summon, petType, event.skillId,
        skillLevel, petMax, false, duration, target.x, target.y);
    if (petId < 0) {
      log.warn("[ASSASSIN_SHADOW] phase=reject owner={} skill={} reason=create_failed",
          event.entityId, event.skillId);
      return;
    }
    if (mAttributesWrapper.has(petId)) {
      Attributes petAttrs = mAttributesWrapper.get(petId).attrs;
      Attributes ownerAttrs = mAttributesWrapper.has(event.entityId)
          ? mAttributesWrapper.get(event.entityId).attrs : null;
      if (petAttrs != null) {
        petAttrs.base().put(Stat.level, Math.max(1, statInt(ownerAttrs, Stat.level)));
        if (skillLevel > 1) {
          int bonus = Math.max(0, firstParam(skill, 0, 15) * (skillLevel - 1));
          float life = Math.max(1f, statFixed(petAttrs, Stat.maxhp) * (100f + bonus) / 100f);
          petAttrs.base().put(Stat.maxhp, life);
          petAttrs.base().put(Stat.hitpoints, life);
          // Retail SrvDo049 uses the second formula for every valid entry.
          applyShadowStats(petId, petAttrs, skill, skillLevel, skill.aurastat, skill.aurastatcalc);
          applyShadowStats(petId, petAttrs, skill, skillLevel, skill.passivestat, skill.passivecalc);
        }
        petAttrs.reset();
      }
    }
    equipSummon(event.entityId, petId, summon, skillLevel,
        Math.max(1, Math.min(99, firstParam(skill, 4, 0)
            + (skillLevel - 1) * firstParam(skill, 5, 0))));
    if (mUnitStates.has(petId)) {
      UnitStates states = mUnitStates.get(petId);
      if (states.stateList == null) states.init(world, petId);
      UnitState state = states.stateList.addState(StateId.SHADOWWARRIOR, 0, skillLevel,
          event.entityId);
      if (state != null) {
        state.skillId = event.skillId;
        state.needsSync = true;
      }
    }
    log.info("[ASSASSIN_SHADOW] phase=spawn owner={} entity={} summon={} petType={} level={} max={} "
            + "position=({}, {}) status=PASS",
        event.entityId, petId, summon.Id, petType, skillLevel, petMax, target.x, target.y);
  }

  private void applyShadowStats(int petId, Attributes attrs, Skills.Entry skill, int level,
      String[] stats, String[] formulas) {
    if (stats == null || formulas == null || formulas.length < 2) return;
    int value = SkillFormula.evaluate(formulas[1], skill, level);
    for (String name : stats) {
      if (name == null || name.isEmpty()) continue;
      short stat = Stat.index(name);
      if (stat >= 0 && value != 0) addSummonStat(petId, attrs, stat, value);
    }
  }

  /** Native SKILLS_SrvDo044/SrvDo045 summon path (sub_6FCF8610). */
  private void spawnAssassinTrap(SkillDoEvent event, Skills.Entry skill, int skillLevel,
      Vector2 caster) {
    if (!mPlayer.has(event.entityId) || skill.summon == null || skill.summon.isEmpty()) {
      log.warn("[ASSASSIN_TRAP] phase=reject owner={} skill={} reason=missing_owner_or_summon",
          event.entityId, event.skillId);
      return;
    }
    MonStats.Entry summon = files().monstats.get(skill.summon);
    if (summon == null) {
      log.warn("[ASSASSIN_TRAP] phase=reject owner={} skill={} row={} reason=missing_monstats",
          event.entityId, event.skillId, skill.summon);
      return;
    }
    String petType = skill.pettype == null || skill.pettype.isEmpty()
        ? "assassintrap" : skill.pettype;
    int petMax = Math.max(1, SkillFormula.evaluate(skill.petmax, skill, skillLevel));
    boolean bladeSentinel = event.srvdofunc == 44 || skill.srvdofunc == 44;
    Vector2 target = resolveTargetPoint(event, caster, new Vector2());
    Vector2 spawn = bladeSentinel ? caster : target;
    int petId = factory.createSummonedPet(event.entityId, summon, petType, event.skillId,
        skillLevel, petMax, false, 0, spawn.x, spawn.y);
    if (petId < 0) {
      log.warn("[ASSASSIN_TRAP] phase=reject owner={} skill={} reason=create_failed",
          event.entityId, event.skillId);
      return;
    }
    applySummonSkillStats(event.entityId, petId, skill, skillLevel, true);
    applySummonGrantedSkills(event.entityId, petId, skill, skillLevel);
    if (mSummonedPet.has(petId)) {
      com.riiablo.engine.server.component.SummonedPet trap = mSummonedPet.get(petId);
      Skills.Entry attackSkill = summon.Skill1 == null || summon.Skill1.isEmpty()
          ? null : files().skills.get(summon.Skill1);
      int shots = attackSkill != null
          ? SkillFormula.evaluate(attackSkill.calc4, attackSkill, skillLevel,
              name -> getBaseSkillLevel(event.entityId, name)) : 0;
      if (shots <= 0) shots = attackSkill != null
          ? firstParam(attackSkill, 7, firstParam(skill, 0, 5))
          : firstParam(skill, 0, 5);
      trap.maxShots = bladeSentinel ? 1 : Math.max(1, shots);
      trap.attackCooldownFrames = bladeSentinel ? 1 : normalAiParam(summon.aip3, 1);
      trap.bladeSentinel = bladeSentinel;
      trap.hasTrapTarget = true;
      trap.trapTargetX = target.x;
      trap.trapTargetY = target.y;
      if (bladeSentinel) {
        trap.bladeOriginX = caster.x;
        trap.bladeOriginY = caster.y;
        trap.bladeMovingToTarget = true;
        trap.bladeMissileId = Engine.INVALID_ENTITY;
        int duration = Math.max(1, SkillFormula.evaluate(skill.calc4, skill, skillLevel));
        trap.durationFrames = duration;
      }
    }
    log.info("[ASSASSIN_TRAP] phase=spawn owner={} entity={} skill={} summon={} petType={} "
            + "level={} max={} shots={} position=({}, {}) status=PASS",
        event.entityId, petId, event.skillId, summon.Id, petType, skillLevel, petMax,
        mSummonedPet.has(petId) ? mSummonedPet.get(petId).maxShots : 0, spawn.x, spawn.y);
  }

  private static int normalAiParam(int[] values, int fallback) {
    return values != null && values.length > 0 && values[0] > 0 ? values[0] : fallback;
  }

  private int getBaseSkillLevel(int entityId, String name) {
    if (name == null || name.isEmpty() || !mPlayer.has(entityId)
        || mPlayer.get(entityId).data == null) return 0;
    Skills.Entry skill = resolveSkill(name);
    return skill != null ? mPlayer.get(entityId).data.getBaseSkillLevel(skill.Id) : 0;
  }

  /** D2MOO SrvDo071: target a switchable hostile, falling back to radius 20. */
  private void applyTaunt(
      SkillDoEvent event, Skills.Entry skill, int skillLevel, Vector2 caster) {
    int targetId = isTauntTarget(event.entityId, event.targetId)
        ? event.targetId : Engine.INVALID_ENTITY;
    if (targetId == Engine.INVALID_ENTITY) {
      float nearest = Float.MAX_VALUE;
      IntBag entities = world.getAspectSubscriptionManager()
          .get(Aspect.all(Monster.class, Position.class)).getEntities();
      for (int i = 0; i < entities.size(); i++) {
        int candidate = entities.get(i);
        if (!isTauntTarget(event.entityId, candidate)) continue;
        float distance = caster.dst2(mPosition.get(candidate).position);
        if (distance <= 20f * 20f && distance < nearest) {
          nearest = distance;
          targetId = candidate;
        }
      }
    }
    log.info("[BARBARIAN_TAUNT] phase=select source={} requested={} selected={}",
        event.entityId, event.targetId, targetId);
    if (targetId == Engine.INVALID_ENTITY) {
      log.info("[BARBARIAN_TAUNT] phase=reject source={} skill={} reason=no_switchable_target",
          event.entityId, event.skillId);
      return;
    }
    if (!mUnitStates.has(targetId)) mUnitStates.create(targetId).init(world, targetId);
    UnitStates states = mUnitStates.get(targetId);
    if (states.stateList == null) states.init(world, targetId);
    UnitState state = BarbarianSkills.applyWarCryState(
        states.stateList, skill, skillLevel, event.entityId, true,
        name -> getBaseSkillLevel(event.entityId, name));
    if (state == null) {
      log.warn("[BARBARIAN_TAUNT] phase=reject source={} target={} skill={} reason=state_data",
          event.entityId, targetId, event.skillId);
      return;
    }
    log.info("[BARBARIAN_TAUNT] phase=apply source={} target={} skill={} level={} duration={} "
            + "attack={} damage={} status=PASS",
        event.entityId, targetId, event.skillId, skillLevel, state.duration,
        state.attackModifier, state.damageModifier);
  }

  private boolean isTauntTarget(int sourceId, int targetId) {
    if (targetId < 0 || !mMonster.has(targetId) || !mPosition.has(targetId)
        || mMercenary.has(targetId) || mSummonedPet.has(targetId)
        || !isHostile(sourceId, targetId) || !mNativeUnitFlagsValid(targetId)) return false;
    Monster monster = mMonster.get(targetId);
    StateList stateList = mUnitStates.has(targetId) ? mUnitStates.get(targetId).stateList : null;
    if (!BarbarianSkills.canSwitchWarCryAi(monster, stateList)) return false;
    Attributes attrs = mAttributesWrapper.has(targetId)
        ? mAttributesWrapper.get(targetId).attrs : null;
    StatRef hp = attrs != null ? attrs.get(Stat.hitpoints, StatRef.obtain()) : null;
    return hp == null || hp.asFixed() > 0f;
  }

  /** SrvDo068 applies AuraState to the caster before its 64-way shout wave. */
  private void applyBasicWarCry(SkillDoEvent event, Skills.Entry skill, int skillLevel) {
    if (!mUnitStates.has(event.entityId)) mUnitStates.create(event.entityId).init(world, event.entityId);
    UnitStates states = mUnitStates.get(event.entityId);
    if (states.stateList == null) states.init(world, event.entityId);
    UnitState state = BarbarianSkills.applyWarCryState(
        states.stateList, skill, skillLevel, event.entityId, false,
        name -> getBaseSkillLevel(event.entityId, name));
    log.info("[BARBARIAN_WAR_CRY] phase=self source={} skill={} level={} state={} duration={}",
        event.entityId, event.skillId, skillLevel,
        state != null ? StateId.getName(state.stateId) : "none",
        state != null ? state.duration : 0);
  }

  /** Native SrvDo099: eight even offsets, then odd offsets at Calc2 spacing. */
  private void spawnPrimePoisonNova(
      SkillDoEvent event, Skills.Entry skill, Vector2 start, int level) {
    Missiles.Entry row = hasText(skill.srvmissilea)
        ? files().Missiles.get(skill.srvmissilea) : null;
    if (row == null) return;
    int[] x = {0, 1, 2, 2, 2, 2, 2, 1, 0, -1, -2, -2, -2, -2, -2, -1};
    int[] y = {2, 2, 2, 1, 0, -1, -2, -2, -2, -2, -2, -1, 0, 1, 2, 2};
    int loops = SkillFormula.evaluate(skill.calc1, skill, level);
    int step = Math.max(1, SkillFormula.evaluate(skill.calc2, skill, level));
    for (int i = 0; i < 16; i += 2) {
      createPrimePoisonCloud(event, skill, row, start, level, loops, x[i], y[i], 0);
    }
    if (step > 1) {
      for (int i = 0; i < 15; i += step) {
        createPrimePoisonCloud(event, skill, row, start, level, loops, x[i + 1], y[i + 1], 1);
      }
    }
  }

  private void createPrimePoisonCloud(SkillDoEvent event, Skills.Entry skill,
      Missiles.Entry row, Vector2 start, int level, int loops, int x, int y, int ring) {
    Vector2 direction = new Vector2(x, y).nor();
    int id = createMissile(row, direction, start, event.entityId, null, level);
    if (id < 0 || !mMissile.has(id)) return;
    Missile cloud = mMissile.get(id);
    cloud.skillId = skill.Id;
    cloud.damageLevel = level;
    cloud.poisonCloudLoops = loops;
    cloud.poisonCloudTarget.set(start).add(x, y);
    cloud.poisonCloudTraveling = true;
    // Native flags 0x1F keep Param[ring]<<6 precise velocity; the server
    // stores table velocity units (the default native velocity is Vel<<8).
    float speed = firstParam(row.Param, ring, 0) / 4f;
    int slow = ServerEntityFactory.slowMissileVelocityPercent(row, stateList(event.entityId));
    if (slow > 0) speed = speed * slow / 100f;
    if (mVelocity.has(id)) mVelocity.get(id).velocity.set(direction).scl(speed);
    initializeSkillDamage(id, skill, event.entityId, level);
  }

  private void spawnNova(SkillDoEvent event, Skills.Entry skill, Vector2 start) {
    // SKILLS_GetProgressiveSkillMissileId falls back to SrvMissileA. The
    // currently routed SrvDo022 class skills are non-progressive; progressive
    // Assassin releases are consumed before reaching this generic callback.
    String missileName = firstNonEmpty(skill.srvmissilea,
        firstNonEmpty(skill.srvmissile,
            firstNonEmpty(skill.cltmissile, skill.cltmissilea)));
    if (missileName == null) {
      log.warn("Server nova has no missile configured: entity={}, skill={}",
          event.entityId, event.skillId);
      return;
    }
    Missiles.Entry missile = files().Missiles.get(missileName);
    if (missile == null) {
      log.warn("Server nova missile lookup failed: entity={}, skill={}, missile={}",
          event.entityId, event.skillId, missileName);
      return;
    }

    IntSet sharedHitTargets = new IntSet();
    int skillLevel = getSkillLevel(event.entityId, event.skillId);
    int velocity = nativeNovaVelocity(missile, skill, skillLevel);
    int range = nativeMissileRange(missile, skillLevel);
    Vector2 direction = new Vector2();
    int created = 0;
    for (int i = 0; i < NOVA_MISSILE_COUNT; i++) {
      radialDirection(i, NOVA_MISSILE_COUNT, direction);
      int missileId = createMissile(missile, direction, start, event.entityId,
          sharedHitTargets, skillLevel);
      if (missileId >= 0) {
        initializeSkillDamage(missileId, skill, event.entityId, skillLevel);
        if (mMissile.has(missileId)) {
          Missile projectile = mMissile.get(missileId);
          // State-only waves still need their originating skill in SrvHit.
          if (projectile.skillId < 0) projectile.skillId = skill.Id;
          projectile.range = range;
        }
        if (mVelocity.has(missileId)) {
          mVelocity.get(missileId).velocity.set(direction).setLength(velocity);
        }
        created++;
      }
    }
    log.info("[NOVA] phase=create source={} skill={} level={} missile={} created={} "
            + "velocity={} range={} calc1={} sharedHitGate={}",
        event.entityId, event.skillId, skillLevel, missileName, created,
        velocity, range, skill.calc1, sharedHitTargets.size);
  }

  private static boolean isDruidFissure(Skills.Entry skill) {
    return skill != null && (skill.Id == SkillId.FISSURE
        || "Fissure".equalsIgnoreCase(skill.skill));
  }

  /** Native SrvDo028 controller used by the 1.10f Fissure row. */
  private void spawnDruidFissureController(SkillDoEvent event, Skills.Entry skill,
      Vector2 caster) {
    String missileName = firstNonEmpty(skill.srvmissilea,
        firstNonEmpty(skill.srvmissile, skill.cltmissilea));
    Missiles.Entry row = missileName != null ? files().Missiles.get(missileName) : null;
    if (row == null) {
      log.warn("[DRUID_FISSURE] phase=reject source={} reason=missing_controller name={}",
          event.entityId, missileName);
      return;
    }
    Vector2 target = resolveTargetPoint(event, caster, new Vector2());
    if (isTownPoint(event.entityId, target)) {
      log.info("[DRUID_FISSURE] phase=reject source={} reason=town target=({}, {})",
          event.entityId, target.x, target.y);
      return;
    }
    int level = Math.max(1, getSkillLevel(event.entityId, event.skillId));
    int id = createMissile(row, Vector2.X, target, event.entityId, null, level);
    if (id < 0 || !mMissile.has(id)) return;
    Missile controller = mMissile.get(id);
    controller.skillId = skill.Id;
    controller.damageLevel = level;
    controller.nativeLifetimeFrames = Math.max(1, nativeMissileRange(row, level));
    controller.druidFissureController = true;
    controller.druidFissureNextFrame = 1;
    controller.druidFissureSeed = event.entityId * 1103515245 + skill.Id * 31 + level;
    controller.range = 0f;
    if (mVelocity.has(id)) mVelocity.get(id).velocity.setZero();
    Attributes owner = mAttributesWrapper.has(event.entityId)
        ? mAttributesWrapper.get(event.entityId).attrs : null;
    MissileDamageResolver.initializeSorceressFireArea(files(), controller, skill, owner,
        mPlayer.has(event.entityId), level,
        name -> getBaseSkillLevel(event.entityId, name), stateList(event.entityId));
    log.info("[DRUID_FISSURE] phase=controller source={} skill={} level={} missile={} "
            + "id={} lifetime={} target=({}, {})",
        event.entityId, skill.Id, level, row.Missile, id,
        controller.nativeLifetimeFrames, target.x, target.y);
  }

  /** Native {@code SKILLS_SrvDo123_Volcano}: one stationary eruption controller. */
  private void spawnDruidVolcanoController(SkillDoEvent event, Skills.Entry skill,
      Vector2 caster) {
    String missileName = firstNonEmpty(skill.srvmissilea,
        firstNonEmpty(skill.srvmissile, skill.cltmissilea));
    Missiles.Entry row = missileName != null ? files().Missiles.get(missileName) : null;
    if (row == null) {
      log.warn("[DRUID_VOLCANO] phase=reject source={} reason=missing_controller name={}",
          event.entityId, missileName);
      return;
    }
    Vector2 target = resolveTargetPoint(event, caster, new Vector2());
    if (isTownPoint(event.entityId, target)) {
      log.info("[DRUID_VOLCANO] phase=reject source={} reason=town target=({}, {})",
          event.entityId, target.x, target.y);
      return;
    }
    int level = Math.max(1, getSkillLevel(event.entityId, event.skillId));
    int id = createMissile(row, Vector2.X, target, event.entityId, null, level);
    if (id < 0 || !mMissile.has(id)) return;
    Missile controller = mMissile.get(id);
    controller.skillId = skill.Id;
    controller.damageLevel = level;
    controller.nativeLifetimeFrames = Math.max(1, nativeMissileRange(row, level));
    controller.druidVolcanoController = true;
    controller.druidVolcanoNextFrame = 1;
    controller.druidVolcanoSeed = event.entityId * 1103515245 + skill.Id * 31 + level;
    controller.range = 0f;
    if (mVelocity.has(id)) mVelocity.get(id).velocity.setZero();
    Attributes owner = mAttributesWrapper.has(event.entityId)
        ? mAttributesWrapper.get(event.entityId).attrs : null;
    MissileDamageResolver.initializeSorceressFireArea(files(), controller, skill, owner,
        mPlayer.has(event.entityId), level,
        name -> getBaseSkillLevel(event.entityId, name), stateList(event.entityId));
    log.info("[DRUID_VOLCANO] phase=controller source={} skill={} level={} missile={} "
            + "id={} lifetime={} target=({}, {})",
        event.entityId, skill.Id, level, row.Missile, id,
        controller.nativeLifetimeFrames, target.x, target.y);
  }

  /** Native SrvDo124 state installation for Armageddon and Hurricane. */
  private void applyDruidStormState(SkillDoEvent event, Skills.Entry skill, int skillLevel) {
    if (!mUnitStates.has(event.entityId) || skill == null) return;
    if (isTownPoint(event.entityId, mPosition.get(event.entityId).position)) {
      log.info("[DRUID_STORM] phase=reject source={} skill={} reason=town",
          event.entityId, event.skillId);
      return;
    }
    UnitStates states = mUnitStates.get(event.entityId);
    if (states.stateList == null) states.init(world, event.entityId);
    int stateId = event.skillId == SkillId.HURRICANE ? StateId.HURRICANE : StateId.ARMAGEDDON;
    if (skill.aurastate != null && !skill.aurastate.isEmpty()) {
      States.Entry row = files().States.get(skill.aurastate.trim());
      if (row != null) stateId = row.id;
    }
    int duration = Math.max(1, SkillFormula.evaluate(skill.auralencalc, skill, skillLevel,
        name -> getSkillLevel(event.entityId, skillIdByName(name))));
    int delay = SkillFormula.evaluate(skill.perdelay, skill, skillLevel,
        name -> getSkillLevel(event.entityId, skillIdByName(name)));
    if (delay <= 0) delay = Math.max(1, firstParam(skill, 3, 25));
    UnitState state = states.stateList.addState(stateId, duration,
        Math.max(1, skillLevel), event.entityId);
    if (state == null) return;
    state.skillId = skill.Id;
    state.sourceEntityId = event.entityId;
    if (skill.Id == SkillId.ARMAGEDDON) {
      // SrvDo124's one cast-time ITEMS_RollRandomNumber becomes Param1 for
      // the subsequent SrvActive146 periodic random-cell stream.
      D2Seed seed = new D2Seed(gameSeed() ^ event.entityId * 0x45D9F3B, 666);
      state.runtimeValue = (int) (Seed.rollRandomNumber(seed) & 0xFFFF);
    }
    state.periodicDelayFrames = delay;
    state.periodicCountdownFrames = delay;
    state.needsSync = true;
    log.info("[DRUID_STORM] phase=state source={} skill={} level={} state={} duration={} delay={} missile={}",
        event.entityId, skill.Id, skillLevel, StateId.getName(stateId), duration, delay,
        skill.srvmissilea);
  }

  /** Native Fissure uses the shared SrvDo022 nova fan with a fire-owned packet. */
  private void spawnDruidFissure(SkillDoEvent event, Skills.Entry skill, Vector2 start) {
    String missileName = firstNonEmpty(skill.srvmissilea,
        firstNonEmpty(skill.srvmissile, skill.cltmissilea));
    Missiles.Entry missile = missileName != null ? files().Missiles.get(missileName) : null;
    if (missile == null) {
      log.warn("[DRUID_FISSURE] phase=reject source={} skill={} reason=missing_missile name={}",
          event.entityId, skill.Id, missileName);
      return;
    }
    int level = Math.max(1, getSkillLevel(event.entityId, event.skillId));
    int velocity = nativeNovaVelocity(missile, skill, level);
    int range = nativeMissileRange(missile, level);
    IntSet sharedHitTargets = new IntSet();
    Vector2 direction = new Vector2();
    int created = 0;
    for (int i = 0; i < NOVA_MISSILE_COUNT; i++) {
      radialDirection(i, NOVA_MISSILE_COUNT, direction);
      int id = createMissile(missile, direction, start, event.entityId,
          sharedHitTargets, level);
      if (id < 0 || !mMissile.has(id)) continue;
      Missile fissure = mMissile.get(id);
      fissure.range = range;
      if (mVelocity.has(id)) mVelocity.get(id).velocity.set(direction).setLength(velocity);
      Attributes owner = mAttributesWrapper.has(event.entityId)
          ? mAttributesWrapper.get(event.entityId).attrs : null;
      MissileDamageResolver.initializeSorceressFireArea(files(), fissure, skill, owner,
          mPlayer.has(event.entityId), level,
          name -> getBaseSkillLevel(event.entityId, name), stateList(event.entityId));
      created++;
    }
    log.info("[DRUID_FISSURE] phase=create source={} skill={} level={} missile={} "
            + "created={} velocity={} range={} sharedHitGate={}",
        event.entityId, skill.Id, level, missile.Missile, created, velocity, range,
        sharedHitTargets.size);
  }

  /** DATATBLS_GetMissileVelocityFromMissilesTxt + SrvDo022 Calc1. */
  static int nativeNovaVelocity(Missiles.Entry missile, Skills.Entry skill, int skillLevel) {
    if (missile == null) return 0;
    int level = Math.max(1, skillLevel);
    long velocity = (long) missile.Vel + (long) level * missile.VelLev / 8L;
    velocity += SkillFormula.evaluate(skill != null ? skill.calc1 : null, skill, level);
    return (int) Math.max(0L, Math.min(Integer.MAX_VALUE, velocity));
  }

  /** MISSILES_CreateMissileFromParams native level-scaled lifetime/range. */
  static int nativeMissileRange(Missiles.Entry missile, int skillLevel) {
    return Missile.nativeRangeFrames(missile, Math.max(1, skillLevel));
  }

  /** Native {@code SKILLS_SrvDo017_ChargedBolt_BoltSentry} for the Sorceress. */
  private void spawnSorceressChargedBolt(
      SkillDoEvent event, Skills.Entry skill, Vector2 start, int skillLevel) {
    String missileName = firstNonEmpty(skill.srvmissilea,
        firstNonEmpty(skill.srvmissile, skill.cltmissilea));
    Missiles.Entry row = missileName != null ? files().Missiles.get(missileName) : null;
    if (row == null) {
      log.warn("[SORCERESS_CHARGED_BOLT] phase=reject source={} skill={} "
              + "reason=missing_missile name={}",
          event.entityId, skill.Id, missileName);
      return;
    }

    Vector2 targetPoint = resolveTargetPoint(event, start, new Vector2());
    Vector2 base = targetPoint.sub(start);
    if (base.isZero(0.0001f)) base.set(Vector2.X);
    base.nor();

    int count = chargedBoltCount(skill, skillLevel);
    int mainDirection = AssassinTrapSystem.chargedBoltMainDirection(base);
    int originX = MathUtils.floor(start.x);
    int created = 0;
    for (int i = 0; i < count; i++) {
      Vector2 direction = chargedBoltDirection(base, i, count, new Vector2());
      int missileId = createMissile(row, direction, start, event.entityId, null, skillLevel);
      if (missileId < 0 || !mMissile.has(missileId)) continue;

      Missile bolt = mMissile.get(missileId);
      // SKILLS_MissileInit_ChargedBolt seeds the missile from ordinal + X,
      // changes the path type, and caps the path's total frames at 77.
      int seedLow = i + originX;
      long rolled = AssassinTrapSystem.chargedBoltRoll(seedLow, 666);
      bolt.chargedBoltPath = true;
      bolt.chargedBoltMainDirection = mainDirection;
      bolt.chargedBoltSeedLow = (int) rolled;
      bolt.chargedBoltSeedHigh = (int) (rolled >>> 32);
      bolt.chargedBoltNextTurnDistance = 2f;
      bolt.nativeLifetimeFrames = Missile.chargedBoltLifetimeFrames(row, skillLevel);
      bolt.range = Math.min(77f, Math.max(1f, bolt.range));
      initializeSkillDamage(missileId, skill, event.entityId, skillLevel);
      created++;
    }
    log.info("[SORCERESS_CHARGED_BOLT] phase=create source={} skill={} level={} "
            + "missile={} requested={} created={} calc1={} origin=({}, {})",
        event.entityId, skill.Id, skillLevel, row.Missile, count, created,
        skill.calc1, start.x, start.y);
  }

  /**
   * Native Poison Nova (SrvDo022): 64 fixed-offset poisonnova missiles.  The
   * poison packet is captured once at cast time as an 8.8 rate and resolved by
   * MissileCollisionSystem on the authoritative server; clients only render
   * the replicated missiles and never apply damage locally.
   */
  private void spawnNecromancerPoisonNova(
      SkillDoEvent event, Skills.Entry skill, int skillLevel, Vector2 start) {
    String missileName = firstNonEmpty(skill.srvmissilea,
        firstNonEmpty(skill.srvmissile, skill.cltmissilea));
    Missiles.Entry missile = missileName != null ? files().Missiles.get(missileName) : null;
    if (missile == null) {
      log.warn("[NECRO_POISON_NOVA] phase=reject source={} skill={} reason=missing_missile name={}",
          event.entityId, event.skillId, missileName);
      return;
    }
    int[] poison = NecromancerSkills.getPoisonNovaDamage(
        skill, skillLevel, name -> getBaseSkillLevel(event.entityId, name));
    Attributes sourceAttrs = mAttributesWrapper.has(event.entityId)
        ? mAttributesWrapper.get(event.entityId).attrs : null;
    int mastery = Math.max(0, statInt(sourceAttrs, Stat.passive_pois_mastery));
    poison[0] = saturatedScale(poison[0], 100 + mastery, 100);
    poison[1] = saturatedScale(poison[1], 100 + mastery, 100);
    int duration = NecromancerSkills.getPoisonNovaDurationFrames(skill, skillLevel);
    int pierce = Math.max(0, statInt(sourceAttrs, Stat.item_pierce_pois)
        + statInt(sourceAttrs, Stat.passive_pois_pierce));
    IntSet sharedHitTargets = new IntSet();
    Vector2 direction = new Vector2();
    int created = 0;
    for (int i = 0; i < NOVA_MISSILE_COUNT; i++) {
      radialDirection(i, NOVA_MISSILE_COUNT, direction);
      int missileId = createMissile(missile, direction, start, event.entityId,
          sharedHitTargets, skillLevel);
      if (missileId < 0 || !mMissile.has(missileId)) continue;
      Missile projectile = mMissile.get(missileId);
      projectile.skillId = skill.Id;
      projectile.damageLevel = skillLevel;
      projectile.fixedPoisonRate = true;
      projectile.poisonMinRateFixed = poison[0];
      projectile.poisonMaxRateFixed = poison[1];
      projectile.poisonDurationFrames = duration;
      projectile.poisonPiercePercent = pierce;
      projectile.poisonAttackerPlayer = mPlayer.has(event.entityId);
      // Poison Nova is a single-hit radial wave.  A target is claimed by the
      // first missile in this cast through sharedHitTargets; Pierce does not
      // cause the same target to be damaged repeatedly by the wave.
      projectile.pierceEnabled = false;
      created++;
    }
    log.info("[NECRO_POISON_NOVA] phase=create source={} skill={} level={} missile={} "
            + "created={} duration={} rawFixed={}..{} mastery={} pierce={} range={} velocity={}",
        event.entityId, skill.Id, skillLevel, missile.Missile, created, duration,
        poison[0], poison[1], mastery, pierce, missile.Range, missile.Vel);
  }

  /** D2MOO SrvDo024: two perpendicular makers plus the centre fire segment. */
  private void spawnFireWall(SkillDoEvent event, Skills.Entry skill, Vector2 caster) {
    String makerName = firstNonEmpty(skill.srvmissilea, skill.cltmissilea);
    String fireName = firstNonEmpty(skill.srvmissileb, skill.cltmissileb);
    Missiles.Entry makerRow = makerName != null ? files().Missiles.get(makerName) : null;
    Missiles.Entry fireRow = fireName != null ? files().Missiles.get(fireName) : null;
    if (makerRow == null || fireRow == null) {
      log.warn("[SORCERESS_FIRE_WALL] phase=reject source={} reason=missing_missile "
              + "maker={} fire={}", event.entityId, makerName, fireName);
      return;
    }
    Vector2 target = resolveTargetPoint(event, caster, new Vector2());
    if (isTownPoint(event.entityId, target)) {
      log.info("[SORCERESS_FIRE_WALL] phase=reject source={} reason=town target=({}, {})",
          event.entityId, target.x, target.y);
      return;
    }
    Vector2 direction = firewallDirection(caster, target, new Vector2());
    int level = getSkillLevel(event.entityId, event.skillId);
    int created = 0;
    for (int side : new int[] {-1, 1}) {
      Vector2 makerDirection = new Vector2(direction).scl(side);
      int makerId = createMissile(
          makerRow, makerDirection, target, event.entityId, null, level);
      if (makerId < 0 || !mMissile.has(makerId)) continue;
      Missile maker = mMissile.get(makerId);
      maker.fireWallMaker = true;
      maker.skillId = skill.Id;
      maker.damageLevel = level;
      maker.range = nativeMissileRange(makerRow, level);
      maker.nativeLifetimeFrames = Missile.nativeRangeFrames(makerRow, level);
      created++;
    }
    int centreId = createMissile(fireRow, Vector2.X, target,
        event.entityId, null, level);
    if (configureFireAreaMissile(centreId, skill, event.entityId, level)) created++;
    log.info("[SORCERESS_FIRE_WALL] phase=create source={} target={} skill={} level={} "
            + "maker={} fire={} created={} position=({}, {}) axis=({}, {})",
        event.entityId, event.targetId, skill.Id, level, makerName, fireName, created,
        target.x, target.y, direction.x, direction.y);
  }

  private boolean configureFireAreaMissile(
      int missileId, Skills.Entry skill, int ownerId, int level) {
    if (missileId < 0 || !mMissile.has(missileId)) return false;
    Missile projectile = mMissile.get(missileId);
    projectile.skillId = skill.Id;
    projectile.persistent = true;
    projectile.remainingFrames = nativeMissileRange(projectile.missile, level);
    projectile.tickInterval = 1;
    projectile.range = 0f;
    if (mVelocity.has(missileId)) mVelocity.get(missileId).velocity.setZero();
    Attributes owner = mAttributesWrapper.has(ownerId)
        ? mAttributesWrapper.get(ownerId).attrs : null;
    return MissileDamageResolver.initializeSorceressFireArea(files(),
        projectile, skill, owner, mPlayer.has(ownerId), level,
        name -> getBaseSkillLevel(ownerId, name), stateList(ownerId));
  }

  private boolean isTownPoint(int sourceId, Vector2 point) {
    Map currentMap = map;
    if (currentMap == null && mMapWrapper.has(sourceId)) {
      currentMap = mMapWrapper.get(sourceId).map;
    }
    if (currentMap == null) return false;
    Map.Zone zone = currentMap.getZone(point);
    return zone != null && zone.isTown();
  }

  /** D2MOO SKILLS_SrvDo028_Meteor: create the centre missile at the target. */
  private void spawnMeteor(SkillDoEvent event, Skills.Entry skill, Vector2 caster) {
    String missileName = firstNonEmpty(skill.srvmissilea, skill.cltmissilea);
    Missiles.Entry missile = missileName != null ? files().Missiles.get(missileName) : null;
    // SrvDo028 also launches HellMeteorDown directly at the selected point
    // (SkillSor.cpp 0x6FD174E0 -> Skills.cpp 0x6FD115E0, flags=1).
    // Its SrvHit13 projectile is not a delayed SrvHit14 Meteor center.
    if (missile != null && "hellmeteordown".equalsIgnoreCase(missile.Missile)) {
      Vector2 target = resolveTargetPoint(event, caster, new Vector2());
      if (isTownPoint(event.entityId, target) || caster.dst(target) > 100f) return;
      int level = Math.max(1, getSkillLevel(event.entityId, event.skillId));
      int missileId = createMissile(missile, Vector2.X, target, event.entityId, null, level);
      if (missileId >= 0 && mMissile.has(missileId)) {
        Missile projectile = mMissile.get(missileId);
        projectile.skillId = skill.Id;
        projectile.damageLevel = level;
      }
      return;
    }
    if (missile == null || missile.pSrvHitFunc != 14) {
      log.warn("[SORCERESS_METEOR] phase=reject source={} reason=missing_center missile={}",
          event.entityId, missileName);
      return;
    }
    Vector2 target = resolveTargetPoint(event, caster, new Vector2());
    if (isTownPoint(event.entityId, target)) {
      log.info("[SORCERESS_METEOR] phase=reject source={} reason=town target=({}, {})",
          event.entityId, target.x, target.y);
      return;
    }
    int level = Math.max(1, getSkillLevel(event.entityId, event.skillId));
    int missileId = createMissile(missile, Vector2.X, target, event.entityId, null, level);
    if (missileId < 0 || !mMissile.has(missileId)) return;
    Missile center = mMissile.get(missileId);
    center.meteorCenter = true;
    center.skillId = skill.Id;
    center.damageLevel = level;
    center.range = 0f;
    center.nativeLifetimeFrames = Missile.nativeRangeFrames(missile, level);
    if (mVelocity.has(missileId)) mVelocity.get(missileId).velocity.setZero();
    Attributes ownerAttrs = mAttributesWrapper.has(event.entityId)
        ? mAttributesWrapper.get(event.entityId).attrs : null;
    // SrvHit14 uses the skill-owned elemental packet for the immediate impact.
    // Its meteorfire children instead own a separate Missiles.txt rate curve.
    MissileDamageResolver.initializeSorceressFireArea(files(), center, skill, ownerAttrs,
        mPlayer.has(event.entityId), level,
        name -> getBaseSkillLevel(event.entityId, name), stateList(event.entityId));
    log.info("[SORCERESS_METEOR] phase=center source={} target={} skill={} level={} "
            + "missile={} missileId={} delay={} radius={} fireLifetime={}",
        event.entityId, event.targetId, skill.Id, level, missileName, missileId,
        center.nativeLifetimeFrames,
        SkillFormula.evaluate(skill.aurarangecalc, skill, level),
        meteorFireLifetime(skill, level));
  }

  static int meteorFireLifetime(Skills.Entry skill, int level) {
    if (skill == null || skill.Param == null || skill.Param.length < 4) return 1;
    return Math.max(1, skill.Param[2] + Math.max(0, level - 1) * skill.Param[3]);
  }

  /** D2MOO SKILLS_SrvDo028 + MISSMODE_SrvDo10: create one Blizzard center. */
  private void spawnBlizzard(SkillDoEvent event, Skills.Entry skill, Vector2 caster) {
    String missileName = firstNonEmpty(skill.srvmissilea, skill.cltmissilea);
    Missiles.Entry center = missileName != null ? files().Missiles.get(missileName) : null;
    if (center == null || center.pSrvDoFunc != 10) {
      log.warn("[SORCERESS_BLIZZARD] phase=reject source={} skill={} missile={} reason=missing_center",
          event.entityId, skill != null ? skill.Id : -1, missileName);
      return;
    }
    Vector2 target = resolveTargetPoint(event, caster, new Vector2());
    int level = Math.max(1, getSkillLevel(event.entityId, event.skillId));
    int missileId = createMissile(center, Vector2.X, target, event.entityId, null, level);
    if (missileId < 0 || !mMissile.has(missileId)) {
      log.warn("[SORCERESS_BLIZZARD] phase=reject source={} reason=create_failed", event.entityId);
      return;
    }
    Missile projectile = mMissile.get(missileId);
    projectile.blizzardCenter = true;
    projectile.skillId = skill.Id;
    projectile.damageLevel = level;
    projectile.persistent = false;
    projectile.range = 0f;
    projectile.remainingFrames = Math.max(1, nativeMissileRange(center, level));
    // The callback reseeds from center X + elapsed frames for every strike.
    projectile.blizzardSeed = (int) target.x;
    if (mVelocity.has(missileId)) mVelocity.get(missileId).velocity.setZero();
    log.info("[SORCERESS_BLIZZARD] phase=center source={} target={} skill={} level={} "
            + "missile={} missileId={} lifetime={} radius={} interval={} child={}",
        event.entityId, event.targetId, skill.Id, level, missileName, missileId,
        projectile.remainingFrames,
        SkillFormula.evaluate(skill.calc1, skill, level),
        SkillFormula.evaluate(skill.calc2, skill, level),
        center.SubMissile != null && center.SubMissile.length > 0
            ? center.SubMissile[0] : "");
  }

  private static boolean isBlizzard(Skills.Entry skill) {
    return skill != null && ("Blizzard".equalsIgnoreCase(skill.skill)
        || "blizzardcenter".equalsIgnoreCase(skill.srvmissilea));
  }

  private static boolean isFrozenOrb(Skills.Entry skill) {
    return skill != null && ("Frozen Orb".equalsIgnoreCase(skill.skill)
        || "frozenorb".equalsIgnoreCase(skill.srvmissile));
  }

  /** D2MOO SrvDo026: create one root missile and defer each jump to SrvHit12. */
  private void spawnChainLightning(SkillDoEvent event, Skills.Entry skill, Vector2 start) {
    String missileName = firstNonEmpty(skill.srvmissilea, skill.cltmissilea);
    Missiles.Entry missile = missileName != null ? files().Missiles.get(missileName) : null;
    if (missile == null) {
      log.warn("[CHAIN_LIGHTNING] phase=reject source={} reason=missing_missile name={}",
          event.entityId, missileName);
      return;
    }
    int level = getSkillLevel(event.entityId, event.skillId);
    int maxHits = Math.min(12, Math.max(1, 5 + level / 5));
    int initialTarget = event.targetId >= 0 && mPosition.has(event.targetId)
        && isHostile(event.entityId, event.targetId)
        ? event.targetId
        : findNearestHostile(event.entityId, start, new IntSet(), CHAIN_LIGHTNING_JUMP_RANGE2);
    Vector2 direction = new Vector2(1, 0);
    if (initialTarget >= 0 && mPosition.has(initialTarget)) {
      direction.set(mPosition.get(initialTarget).position).sub(start);
      if (direction.isZero(0.0001f)) direction.set(1, 0);
    }
    int missileId = createMissile(missile, direction.nor(), start, event.entityId,
        new IntSet(), level);
    if (missileId >= 0 && mMissile.has(missileId)) {
      Missile projectile = mMissile.get(missileId);
      projectile.chainHitsRemaining = maxHits;
      projectile.skillId = skill.Id;
      projectile.damageLevel = level;
      initializeSkillDamage(missileId, skill, event.entityId, level);
      log.info("[CHAIN_LIGHTNING] phase=spawn source={} initialTarget={} missile={} "
              + "missileId={} jumps={} status=PASS",
          event.entityId, initialTarget, missileName, missileId, maxHits);
    } else {
      log.info("[CHAIN_LIGHTNING] phase=spawn source={} initialTarget={} missile={} "
              + "jumps={} status=EMPTY",
          event.entityId, initialTarget, missileName, maxHits);
    }
  }

  /** Native Amazon SrvDo011: release Calc1 charged bolts from the hit target. */
  private void spawnChargedStrike(SkillDoEvent event, Skills.Entry skill, Vector2 caster) {
    if (event.targetId < 0 || !mPosition.has(event.targetId)) {
      log.debug("[AMAZON_CHARGED_STRIKE] phase=reject source={} target={} reason=no_target",
          event.entityId, event.targetId);
      return;
    }
    String missileName = firstNonEmpty(skill.srvmissilea, skill.srvmissileb);
    Missiles.Entry missile = missileName != null ? files().Missiles.get(missileName) : null;
    if (missile == null) {
      log.warn("[AMAZON_CHARGED_STRIKE] phase=reject source={} reason=missing_missile name={}",
          event.entityId, missileName);
      return;
    }
    int skillLevel = getSkillLevel(event.entityId, event.skillId);
    int count = chargedStrikeBoltCount(skill, skillLevel);
    Vector2 origin = mPosition.get(event.targetId).position;
    int originX = MathUtils.floor(origin.x);
    int originY = MathUtils.floor(origin.y);
    int casterX = MathUtils.floor(caster.x);
    int casterY = MathUtils.floor(caster.y);
    int targetX = 2 * originX - casterX;
    int targetY = 2 * originY - casterY;
    Vector2 base = new Vector2(targetX - originX, targetY - originY);
    if (base.isZero(0.0001f)) base.set(1f, 0f);
    base.nor();
    int mainDirection = AssassinTrapSystem.chargedBoltMainDirection(
        originX, originY, targetX, targetY);
    int created = 0;
    Vector2 direction = new Vector2();
    for (int i = 0; i < count; i++) {
      // D2MOO starts each bolt at the struck target and aims its charged-bolt
      // path at 2 * target - attacker.  The first two-tile segment consumes a
      // seeded roll and may use only the main octant or one neighbour.
      int seedLow = i + originX;
      long rolled = AssassinTrapSystem.chargedBoltRoll(seedLow, 666);
      seedLow = (int) rolled;
      int directionIndex = AssassinTrapSystem.chargedBoltDirection(mainDirection, seedLow);
      AssassinTrapSystem.chargedBoltVector(directionIndex, direction);
      // Each charged bolt resolves collisions independently; in particular,
      // several bolts may hit the melee target just as in the native skill.
      int missileId = createMissile(missile, direction, origin, event.entityId,
          null, skillLevel);
      if (missileId < 0 || !mMissile.has(missileId)) continue;
      Missile bolt = mMissile.get(missileId);
      bolt.skillId = skill.Id;
      bolt.damageLevel = skillLevel;
      bolt.chargedBoltPath = true;
      bolt.chargedBoltMainDirection = mainDirection;
      bolt.chargedBoltSeedLow = (int) rolled;
      bolt.chargedBoltSeedHigh = (int) (rolled >>> 32);
      bolt.chargedBoltNextTurnDistance = 2f;
      bolt.chargedBoltTargetX = targetX;
      bolt.chargedBoltTargetY = targetY;
      // SKILLS_MissileInit_ChargedBolt caps the native path at 77 frames.
      bolt.nativeLifetimeFrames = Missile.chargedBoltLifetimeFrames(missile, skillLevel);
      bolt.range = Math.min(77f, Math.max(1f, bolt.range));
      initializeSkillDamage(missileId, skill, event.entityId, skillLevel);
      created++;
    }
    log.info("[AMAZON_CHARGED_STRIKE] phase=spawn source={} target={} level={} "
            + "missile={} requested={} created={} mainDirection={} origin=({}, {})",
        event.entityId, event.targetId, skillLevel, missileName, count, created,
        mainDirection, origin.x, origin.y);
  }

  /** Native Amazon SrvDo014: chain from the melee victim to nearby enemies. */
  private void spawnLightningStrike(SkillDoEvent event, Skills.Entry skill) {
    // SrvDo014 does not build the whole chain.  SrvSt10 has already resolved
    // the melee hit against this unit; the do-function only finds the first
    // *other* unit around that victim and creates one progressive missile.
    if (event.targetId < 0 || !mPosition.has(event.targetId)
        || !isHostile(event.entityId, event.targetId)) return;
    String missileName = firstNonEmpty(skill.srvmissilea, skill.srvmissileb);
    Missiles.Entry missile = missileName != null ? files().Missiles.get(missileName) : null;
    if (missile == null) {
      log.warn("[AMAZON_LIGHTNING_STRIKE] phase=reject source={} reason=missing_missile name={}",
          event.entityId, missileName);
      return;
    }
    int skillLevel = getSkillLevel(event.entityId, event.skillId);
    int maxJumps = lightningStrikeJumpCount(skill, skillLevel);
    float range = lightningStrikeRange(skill, skillLevel);
    float range2 = range * range;
    IntSet sharedTargets = new IntSet();
    // The melee victim is the origin, not a second missile target.  Sharing
    // this set with SrvHit12 also prevents a child segment from looping back
    // into the victim or any earlier chain target.
    sharedTargets.add(event.targetId);
    Vector2 origin = new Vector2(mPosition.get(event.targetId).position);
    int next = findNearestHostile(event.entityId, origin, sharedTargets, range2);
    int created = 0;
    if (next >= 0 && mPosition.has(next)) {
      Vector2 direction = new Vector2(mPosition.get(next).position).sub(origin);
      if (!direction.isZero(0.0001f)) {
        int missileId = createMissile(missile, direction.nor(), origin, event.entityId,
            sharedTargets, skillLevel);
        if (missileId >= 0 && mMissile.has(missileId)) {
          Missile projectile = mMissile.get(missileId);
          projectile.chainHitsRemaining = maxJumps;
          projectile.skillId = skill.Id;
          projectile.damageLevel = skillLevel;
          initializeSkillDamage(missileId, skill, event.entityId, skillLevel);
          created++;
        }
      }
    }
    log.info("[AMAZON_LIGHTNING_STRIKE] phase=spawn source={} initialTarget={} "
        + "firstTarget={} level={} range={} maxJumps={} created={} missile={}",
        event.entityId, event.targetId, next, skillLevel, range, maxJumps, created, missileName);
  }

  /** SrvSt11: twenty-frame initial state, six-frame refresh and native first tick. */
  public boolean startArcticBlast(int source, Skills.Entry skill, int target, Vector2 targetVec) {
    return skill != null && skill.Id == SkillId.ARCTIC_BLAST
        && startInfernoChannel(source, skill, target, targetVec);
  }

  public boolean startInfernoChannel(int source, Skills.Entry skill, int target, Vector2 targetVec) {
    return startInfernoChannel(source, skill, target, targetVec, false);
  }

  /** A live native player SQ owns its callbacks; refreshing must not emit an extra missile. */
  public boolean refreshArcticBlastSequence(int source, Skills.Entry skill, int target, Vector2 targetVec) {
    com.riiablo.engine.server.component.Sequence sequence = world.getMapper(
        com.riiablo.engine.server.component.Sequence.class).get(source);
    return sequence != null && sequence.nativeArcticBlast && skill != null
        && skill.Id == SkillId.ARCTIC_BLAST && startInfernoChannel(source, skill, target, targetVec, true);
  }

  private boolean startInfernoChannel(int source, Skills.Entry skill, int target, Vector2 targetVec,
      boolean sequenceRefresh) {
    if (!isInfernoChannelSkill(skill) || !mPosition.has(source)
        || files().Missiles.get(skill.srvmissilea) == null) return false;
    UnitStates holder = mUnitStates.has(source) ? mUnitStates.get(source)
        : mUnitStates.create(source).init(world, source);
    if (holder.stateList == null) holder.init(world, source);
    UnitState channel = holder.stateList.getState(StateId.INFERNO);
    boolean refresh = channel != null && channel.skillId == skill.Id;
    int level = Math.max(1, getSkillLevel(source, skill.Id));
    Attributes attrs = mAttributesWrapper.has(source) ? mAttributesWrapper.get(source).attrs : null;
    StatRef mana = attrs != null ? attrs.get(Stat.mana, StatRef.obtain()) : null;
    float cost = mPlayer.has(source) ? NativeSkillResolver.manaCost(skill, level) : 0f;
    boolean bloodMana = com.riiablo.engine.server.skill.BloodMana.active(holder.stateList);
    if (mPlayer.has(source) && (mana == null
        || !refresh && !NativeSkillResolver.hasEnoughMana(mana.asFixed(), skill.startmana)
        || !bloodMana && !NativeSkillResolver.hasEnoughMana(mana.asFixed(), cost))) return false;
    if (!refresh) {
      if (channel != null) holder.stateList.removeState(StateId.INFERNO);
      channel = holder.stateList.addState(StateId.INFERNO, 20, level, source);
      if (channel == null) return false;
      channel.runtimeValue = 0;
    } else {
      channel.duration = 6;
      channel.initialDuration = 6;
    }
    channel.skillId = skill.Id;
    channel.needsSync = true;
    if (refresh && !sequenceRefresh) {
      rewindInfernoChannel(source);
      SkillDoEvent event = SkillDoEvent.obtain(source, skill.Id, target, targetVec,
          skill.srvdofunc, skill.cltdofunc);
      if (skill.Id == SkillId.ARCTIC_BLAST) {
        spawnArcticBlast(event, skill, level, mPosition.get(source).position);
      } else {
        spawnSorceressInferno(event, skill, level, mPosition.get(source).position);
      }
    }
    if (cost > 0f) {
      if (bloodMana) com.riiablo.engine.server.skill.BloodMana.consumeLife(attrs, holder.stateList, cost);
      else mana.sub(cost);
    }
    return true;
  }

  private void rewindInfernoChannel(int source) {
    com.riiablo.engine.server.component.Sequence sequence = world.getMapper(
        com.riiablo.engine.server.component.Sequence.class).get(source);
    if (sequence != null && sequence.nativeArcticBlast) return;
    com.riiablo.engine.server.component.AnimData anim = world.getMapper(
        com.riiablo.engine.server.component.AnimData.class).get(source);
    if (anim != null && mPlayer.has(source)) {
      anim.frame = Math.max(0, anim.frame - 256);
      anim.lastKeyframeIndex = (anim.frame >>> 8) - 1;
    }
  }

  /** SrvDo019 skips its first callback, then overrides the stream's TotalFrames. */
  private boolean beginInfernoChannelTick(SkillDoEvent event, Skills.Entry skill) {
    StateList states = stateList(event.entityId);
    UnitState channel = states != null ? states.getState(StateId.INFERNO) : null;
    if (channel == null || channel.skillId != skill.Id) return false;
    rewindInfernoChannel(event.entityId);
    if (channel.runtimeValue == 0) {
      channel.runtimeValue = 1;
      channel.needsSync = true;
      return false;
    }
    return true;
  }

  private void spawnArcticBlast(SkillDoEvent event, Skills.Entry skill, int level, Vector2 start) {
    if (!beginInfernoChannelTick(event, skill)) return;
    StateList states = stateList(event.entityId);
    Missiles.Entry row = files().Missiles.get(skill.srvmissilea);
    if (row == null) return;
    Vector2 direction = resolveTargetPoint(event, start, new Vector2()).sub(start);
    if (direction.isZero()) return;
    int id = createMissile(row, direction.nor(), start, event.entityId, null, level);
    if (id < 0 || !mMissile.has(id)) return;
    Missile stream = mMissile.get(id);
    stream.skillId = skill.Id;
    stream.damageLevel = level;
    stream.nativeLifetimeFrames = Math.max(1, SkillFormula.evaluate(skill.calc1, skill, level,
        name -> getBaseSkillLevel(event.entityId, name)));
    stream.range = 0f;
    Attributes owner = mAttributesWrapper.has(event.entityId)
        ? mAttributesWrapper.get(event.entityId).attrs : null;
    MissileDamageResolver.initializeArcticBlastRate(files(), stream, skill, owner,
        mPlayer.has(event.entityId), level,
        name -> getBaseSkillLevel(event.entityId, name), states);
  }

  /** SrvDo118 uses the same initializer as Charged Bolt for every child. */
  private void spawnDruidTwisterTornado(SkillDoEvent event, Skills.Entry skill, int level, Vector2 start) {
    Missiles.Entry row = files().Missiles.get(skill.srvmissilea);
    if (row == null) return;
    int count = SkillFormula.evaluate(skill.calc1, skill, level,
        name -> getBaseSkillLevel(event.entityId, name));
    if (count <= 0) return;
    Vector2 target = resolveTargetPoint(event, start, new Vector2());
    int x = MathUtils.floor(start.x+.5f), y = MathUtils.floor(start.y+.5f);
    int tx = MathUtils.floor(target.x+.5f), ty = MathUtils.floor(target.y+.5f);
    int main = AssassinTrapSystem.chargedBoltMainDirection(x, y, tx, ty);
    for (int i = 0; i < count; i++) {
      Vector2 direction = new Vector2(tx-x,ty-y);
      if (direction.isZero()) direction.set(Vector2.X);
      direction.nor();
      int id = createMissile(row, direction, new Vector2(x, y), event.entityId, null, level);
      if (id < 0 || !mMissile.has(id)) continue;
      Missile child = mMissile.get(id);
      child.skillId = skill.Id;
      child.damageLevel = level;
      child.chargedBoltPath = true;
      child.chargedBoltMainDirection = main;
      // Native PathGetFirstPointX is targetCoord.X (+0x10), not origin.X.
      // Retain the initializer seed for age-seeking and checkpoint restoration.
      child.chargedBoltSeedLow = tx+i;
      child.chargedBoltSeedHigh = 666;
      child.chargedBoltNextTurnDistance = 2f;
      child.chargedBoltTargetX = tx;
      child.chargedBoltTargetY = ty;
      child.nativeLifetimeFrames = Missile.chargedBoltLifetimeFrames(row, level);
      child.range = 0f;
      if (mPosition.has(id) && x>=0 && y>=0 && x<=65535 && y<=65535)
        mPosition.get(id).initializeNativeCell(x,y);
      com.riiablo.engine.server.missile.NativeFirestormMotion.initialVelocity(
          row,level,direction,mVelocity.get(id).velocity);
      initializeSkillDamage(id, skill, event.entityId, level);
    }
  }

  /** Native SrvDo130: root missiles originate at the target in four directions. */
  private void spawnDruidVineAttack(SkillDoEvent event, Skills.Entry skill, int level, Vector2 start) {
    Missiles.Entry row = files().Missiles.get(skill.srvmissilea);
    if (row == null) return;
    Vector2 target = resolveTargetPoint(event, start, new Vector2());
    int count = Math.max(1, Math.abs(SkillFormula.evaluate(skill.calc1, skill, level,
        name -> getBaseSkillLevel(event.entityId, name))));
    count = Math.min(16, count);
    final float[][] directions = {{0f, 1f}, {0f, -1f}, {1f, 0f}, {-1f, 0f}};
    for (int i = 0; i < count; i++) {
      float[] direction = directions[i & 3];
      int id = createMissile(row, new Vector2(direction[0], direction[1]), target,
          event.entityId, null, level);
      if (id < 0 || !mMissile.has(id)) continue;
      Missile vine = mMissile.get(id);
      vine.skillId = skill.Id;
      vine.damageLevel = level;
      initializeSkillDamage(id, skill, event.entityId, level);
    }
    log.info("[VINE_ATTACK] phase=create source={} skill={} level={} count={} origin=({}, {})",
        event.entityId, skill.skill, level, count, target.x, target.y);
  }

  /** Native SrvDo019: one stream per armed callback, sharing SrvSt11 with Arctic Blast. */
  private void spawnSorceressInferno(
      SkillDoEvent event, Skills.Entry skill, int skillLevel, Vector2 start) {
    if (!beginInfernoChannelTick(event, skill)) return;
    String missileName = hasText(skill.srvmissilea) ? skill.srvmissilea : skill.srvmissile;
    Missiles.Entry row = hasText(missileName) ? files().Missiles.get(missileName) : null;
    if (row == null) {
      log.warn("[SORCERESS_INFERNO] phase=reject source={} reason=missing_missile name={}",
          event.entityId, missileName);
      return;
    }

    Vector2 target = resolveTargetPoint(event, start, new Vector2());
    Vector2 direction = target.sub(start);
    if (direction.isZero(0.0001f)) direction.set(1f, 0f);
    int missileId = createMissile(
        row, direction.nor(), start, event.entityId, null, skillLevel);
    if (missileId < 0 || !mMissile.has(missileId)) return;

    Missile projectile = mMissile.get(missileId);
    projectile.skillId = skill.Id;
    projectile.damageLevel = Math.max(1, skillLevel);
    // D2MOO SKILLS_DoInferno passes 0x8020: calc1 overrides TotalFrames,
    // not path distance. The client normalizes its DCC rate to this clock.
    projectile.nativeLifetimeFrames = Math.max(1, SkillFormula.evaluate(
        skill.calc1, skill, skillLevel, name -> getBaseSkillLevel(event.entityId, name)));
    projectile.range = 0f;
    Attributes ownerAttrs = mAttributesWrapper.has(event.entityId)
        ? mAttributesWrapper.get(event.entityId).attrs : null;
    MissileDamageResolver.initializeSorceressFireArea(files(),
        projectile, skill, ownerAttrs, mPlayer.has(event.entityId), skillLevel,
        name -> getBaseSkillLevel(event.entityId, name), stateList(event.entityId));
    log.info("[SORCERESS_INFERNO] phase=stream source={} skill={} level={} missile={} "
            + "missileId={} range={} fixed={}..{} damageRate={}",
        event.entityId, skill.Id, skillLevel, row.Missile, missileId, projectile.range,
        projectile.elementalMinRateFixed, projectile.elementalMaxRateFixed,
        projectile.elementalDamageRate);
  }

  /** Native {@code SKILLS_SrvDo048_BladeFury}: one timed weapon blade. */
  private void spawnBladeFury(SkillDoEvent event, Skills.Entry skill,
      int skillLevel, Vector2 caster) {
    if (skill == null || !hasText(skill.srvmissilea)) return;
    int delay = bladeFuryIntervalFrames(skill, skillLevel);
    if (delay <= 1) return; // Native SrvDo048 rejects prgcalc1 - 1 <= 0.
    int remaining = bladeFuryDelayFrames.get(event.entityId, 0);
    if (remaining > 0) {
      log.debug("[ASSASSIN_BLADE_FURY] phase=skip source={} remaining={}",
          event.entityId, remaining);
      return;
    }
    if (!mAttributesWrapper.has(event.entityId)) return;
    Attributes attrs = mAttributesWrapper.get(event.entityId).attrs;
    StatRef mana = attrs != null ? attrs.get(Stat.mana, StatRef.obtain()) : null;
    float manaCost = NativeSkillResolver.manaCost(skill, skillLevel);
    StateList bladeStates = stateList(event.entityId);
    boolean bloodMana = mPlayer.has(event.entityId)
        && com.riiablo.engine.server.skill.BloodMana.active(bladeStates);
    if (!bloodMana && (mana == null || !NativeSkillResolver.hasEnoughMana(mana.asFixed(), manaCost))) {
      log.info("[ASSASSIN_BLADE_FURY] phase=reject source={} level={} mana={} cost={} reason=mana",
          event.entityId, skillLevel, mana != null ? mana.asFixed() : -1f, manaCost);
      return;
    }
    Missiles.Entry row = files().Missiles.get(skill.srvmissilea);
    if (row == null) {
      log.warn("[ASSASSIN_BLADE_FURY] phase=reject source={} missile={} reason=missing_row",
          event.entityId, skill.srvmissilea);
      return;
    }
    Vector2 target = resolveTargetPoint(event, caster, new Vector2());
    Vector2 direction = target.sub(caster);
    if (direction.isZero(0.0001f)) direction.set(1, 0);
    int missileId = createMissile(row, direction.nor(), caster, event.entityId,
        null, skillLevel);
    if (missileId < 0 || !mMissile.has(missileId)) return;
    initializeSkillDamage(missileId, skill, event.entityId, skillLevel);
    bladeFuryDelayFrames.put(event.entityId, delay);
    if (bloodMana) {
      // Native SrvSt26 consumes only after SrvDo048 emits a blade and ignores
      // the consume result. Insufficient life must not undo the missile.
      com.riiablo.engine.server.skill.BloodMana.consumeLife(attrs, bladeStates, manaCost);
    } else {
      mana.sub(manaCost);
    }
    Missile projectile = mMissile.get(missileId);
    projectile.skillId = skill.Id;
    projectile.damageLevel = skillLevel;
    log.info("[ASSASSIN_BLADE_FURY] phase=spawn source={} missileId={} level={} "
        + "delay={} manaCost={} manaLeft={} srcDam={} snapshot={}",
        event.entityId, missileId, skillLevel, delay, manaCost, mana != null ? mana.asFixed() : 0f,
        skill.SrcDam, projectile.damageSnapshot);
  }

  /** SrvDo048 stores frame + calc - 1 and admits only a strictly later frame. */
  static int bladeFuryIntervalFrames(Skills.Entry skill, int level) {
    if (skill == null || skill.prgcalc == null || skill.prgcalc.length == 0) return 0;
    return SkillFormula.evaluate(skill.prgcalc[0], skill, level);
  }

  /** Native {@code SKILLS_SrvDo043_ShockField} progressive scatter. */
  private void spawnAssassinShockField(SkillDoEvent event, Skills.Entry skill,
      int skillLevel, Vector2 caster) {
    if (skill == null) return;
    String missileName = firstNonEmpty(skill.srvmissilea,
        firstNonEmpty(skill.srvmissile, skill.cltmissilea));
    Missiles.Entry missile = missileName != null ? files().Missiles.get(missileName) : null;
    if (missile == null) {
      log.warn("[ASSASSIN_SHOCK_FIELD] phase=reject source={} skill={} reason=missing_missile name={}",
          event.entityId, skill.Id, missileName);
      return;
    }

    int count = skill.prgcalc != null && skill.prgcalc.length > 0
        ? SkillFormula.evaluate(skill.prgcalc[0], skill, skillLevel,
            name -> getBaseSkillLevel(event.entityId, name), this::resolveSkill)
        : 0;
    int range = SkillFormula.evaluate(skill.aurarangecalc, skill, skillLevel,
        name -> getBaseSkillLevel(event.entityId, name), this::resolveSkill);
    if (count <= 0) {
      log.info("[ASSASSIN_SHOCK_FIELD] phase=reject source={} skill={} level={} "
              + "reason=non_positive_progressive_count formula={}",
          event.entityId, skill.Id, skillLevel,
          skill.prgcalc != null && skill.prgcalc.length > 0 ? skill.prgcalc[0] : "");
      return;
    }

    Vector2 target = resolveTargetPoint(event, caster, new Vector2());
    int targetX = MathUtils.floor(target.x);
    int targetY = MathUtils.floor(target.y);
    int casterX = MathUtils.floor(caster.x);
    int casterY = MathUtils.floor(caster.y);
    NativeRng rng = new NativeRng(targetX);
    int created = 0;
    Vector2 direction = new Vector2();
    int boundedRange = Math.max(0, Math.min(64, range));
    for (int i = 0; i < count; i++) {
      int landingX = targetX;
      int landingY = targetY;
      if (count > 1 && boundedRange >= 2) {
        landingX += rng.nextInt(2 * boundedRange) - boundedRange;
        landingY += rng.nextInt(2 * boundedRange) - boundedRange;
      }
      int dx = landingX - casterX;
      int dy = landingY - casterY;
      if (dx * dx + dy * dy < 4) continue;
      direction.set(landingX - caster.x, landingY - caster.y);
      if (direction.isZero(0.0001f)) continue;
      int missileId = createMissile(missile, direction.nor(), caster, event.entityId,
          null, skillLevel);
      if (missileId < 0) continue;
      initializeSkillDamage(missileId, skill, event.entityId, skillLevel);
      created++;
    }
    log.info("[ASSASSIN_SHOCK_FIELD] phase=create source={} skill={} level={} missile={} "
            + "requested={} created={} range={} formula={} sharedHitGate=false",
        event.entityId, skill.Id, skillLevel, missileName, count, created, range,
        skill.prgcalc != null && skill.prgcalc.length > 0 ? skill.prgcalc[0] : "");
  }

  /** Native Amazon SrvDo015/SrvDo016: create an owned Decoy or Valkyrie. */
  private void spawnAmazonSummon(SkillDoEvent event, Skills.Entry skill,
      Vector2 caster, boolean valkyrie) {
    if (!mPlayer.has(event.entityId)) return;
    MonStats.Entry summon = skill.summon == null || skill.summon.isEmpty()
        ? null : files().monstats.get(skill.summon);
    if (summon == null) {
      log.warn("[AMAZON_{}] phase=reject owner={} skill={} reason=missing_summon row={}",
          valkyrie ? "VALKYRIE" : "DECOY", event.entityId, event.skillId, skill.summon);
      return;
    }
    int skillLevel = getSkillLevel(event.entityId, event.skillId);
    int petMax = SkillFormula.evaluate(skill.petmax, skill, skillLevel);
    if (petMax <= 0) petMax = 1;
    int duration = valkyrie ? 0 : Math.max(0,
        SkillFormula.evaluate(skill.calc2, skill, skillLevel));
    Vector2 target = resolveTargetPoint(event, caster, new Vector2());
    int petId = factory.createSummonedPet(
        event.entityId, summon, skill.pettype, event.skillId, skillLevel,
        petMax, !valkyrie, duration, target.x, target.y);
    if (petId == Engine.INVALID_ENTITY || !mAttributesWrapper.has(petId)) {
      log.warn("[AMAZON_{}] phase=reject owner={} skill={} reason=create_failed target=({}, {})",
          valkyrie ? "VALKYRIE" : "DECOY", event.entityId, event.skillId,
          target.x, target.y);
      return;
    }

    Attributes ownerAttrs = mAttributesWrapper.has(event.entityId)
        ? mAttributesWrapper.get(event.entityId).attrs : null;
    Attributes petAttrs = mAttributesWrapper.get(petId).attrs;
    int ownerLevel = Math.max(1, statInt(ownerAttrs, Stat.level));
    int petLevel = summonBaseLevel(ownerLevel, skillLevel);
    StatRef level = petAttrs != null ? petAttrs.get(Stat.level, StatRef.obtain()) : null;
    if (level != null) level.set(petLevel);

    if (!valkyrie && ownerAttrs != null && petAttrs != null) {
      int hpPercent = Math.max(1, SkillFormula.evaluate(skill.calc3, skill, skillLevel));
      float ownerMaxHp = statFixed(ownerAttrs, Stat.maxhp);
      float hitpoints = Math.max(1f, ownerMaxHp * hpPercent / 100f);
      petAttrs.base().put(Stat.hitpoints, hitpoints);
      petAttrs.base().put(Stat.maxhp, hitpoints);
      StatRef hp = petAttrs.get(Stat.hitpoints, StatRef.obtain());
      StatRef maxHp = petAttrs.get(Stat.maxhp, StatRef.obtain());
      if (hp != null) hp.set(hitpoints);
      if (maxHp != null) maxHp.set(hitpoints);
    } else if (valkyrie && mUnitStates.has(petId)) {
      UnitStates states = mUnitStates.get(petId);
      if (states.stateList == null) states.init(world, petId);
      states.stateList.addState(StateId.VALKYRIE, 0, skillLevel, event.entityId);
    }

    if (petAttrs != null) {
      applySummonBaseStats(event.entityId, petId, petLevel, skillLevel);
      applySummonSkillStats(event.entityId, petId, skill, skillLevel, false);
      petAttrs.reset();
      applySummonGrantedSkills(event.entityId, petId, skill, skillLevel);
      int itemLevel = valkyrie
          ? evaluateSummonFormula(event.entityId, skill.calc2, skill, skillLevel)
          : Math.max(1, Math.min(ownerLevel, 3 * skillLevel));
      equipSummon(event.entityId, petId, summon, skillLevel, itemLevel);
    }

    log.info("[AMAZON_{}] phase=spawn owner={} entity={} summon={} petType={} "
            + "skill={} level={} petLevel={} max={} duration={} target=({}, {})",
        valkyrie ? "VALKYRIE" : "DECOY", event.entityId, petId, summon.Id,
        skill.pettype, event.skillId, skillLevel, petLevel, petMax, duration,
        target.x, target.y);
    if (!valkyrie) {
      log.info("[AMAZON_DECOY] phase=duration skillLevel={} formula={} durationFrames={} "
              + "durationSeconds={}", skillLevel, skill.calc2, duration, duration / 25f);
    }
  }

  /** Native SKILLS_FillMinionSkillDamage for MonStats.SkillDamage. */
  private void applyDruidSkillDamage(int ownerId, int petId, MonStats.Entry summon) {
    if (summon == null || summon.SkillDamage == null || summon.SkillDamage.isEmpty()
        || !mAttributesWrapper.has(petId)) return;
    Skills.Entry damageSkill = files().skills.get(summon.SkillDamage);
    if (damageSkill == null) return;
    int level = Math.max(1, getSkillLevel(ownerId, damageSkill.Id));
    int min = MissileDamageResolver.skillPhysicalDamage(damageSkill, level, true,
        name -> getBaseSkillLevel(ownerId, name));
    int max = MissileDamageResolver.skillPhysicalDamage(damageSkill, level, false,
        name -> getBaseSkillLevel(ownerId, name));
    int toHit = SkillFormula.evaluate("toht", damageSkill, level);
    Attributes attrs = mAttributesWrapper.get(petId).attrs;
    addSummonStat(petId, attrs, Stat.mindamage, min);
    addSummonStat(petId, attrs, Stat.maxdamage, max);
    addSummonStat(petId, attrs, Stat.tohit, toHit);
    attrs.reset();
    log.info("[DRUID_SUMMON_DAMAGE] owner={} pet={} skill={} level={} damage={}..{} toHit={}",
        ownerId, petId, damageSkill.skill, level, min, max, toHit);
  }

  /** Native SKILLS_SrvDo114 Raven, SrvDo115 Vines and SrvDo119 DruidSummon. */
  private void spawnDruidSummon(SkillDoEvent event, Skills.Entry skill,
      int skillLevel, Vector2 caster) {
    if (!mPlayer.has(event.entityId) || skill == null
        || skill.summon == null || skill.summon.isEmpty()) {
      log.warn("[DRUID_SUMMON] phase=reject owner={} skill={} reason=missing_owner_or_summon",
          event.entityId, event.skillId);
      return;
    }
    MonStats.Entry summon = resolveSummonMonster(skill.summon);
    if (summon == null) {
      log.warn("[DRUID_SUMMON] phase=reject owner={} skill={} row={} reason=missing_monstats",
          event.entityId, event.skillId, skill.summon);
      return;
    }
    String petType = PetType.canonical(skill.pettype);
    if (petType.isEmpty()) {
      petType = PetType.canonical(skill.summon);
    }
    int petMax = Math.max(1, SkillFormula.evaluate(skill.petmax, skill, skillLevel,
        name -> getBaseSkillLevel(event.entityId, name)));
    Vector2 target = (event.srvdofunc == 119 || skill.srvdofunc == 119)
        ? resolveTargetPoint(event, caster, new Vector2()) : new Vector2(caster);
    int petId = factory.createSummonedPet(event.entityId, summon, petType, event.skillId,
        skillLevel, petMax, false, 0, target.x, target.y);
    if (petId == Engine.INVALID_ENTITY) {
      log.warn("[DRUID_SUMMON] phase=reject owner={} skill={} petType={} reason=create_failed",
          event.entityId, event.skillId, petType);
      return;
    }

    // SrvDo119 passes Skills.Summode to the native summon allocator.
    // createMonster only knows MonStats.spawnmode, so it cannot supply the
    // wolf/bear's skill-specific S1 birth animation on its own.
    if (skill.srvdofunc == 119 && hasText(skill.summode)) {
      int mode = files().MonMode.index(skill.summode);
      if (mode >= 0 && mode != Engine.Monster.MODE_NU)
        mSequence.create(petId).sequence((byte) mode, Engine.Monster.MODE_NU);
    }

    Attributes ownerAttrs = mAttributesWrapper.has(event.entityId)
        ? mAttributesWrapper.get(event.entityId).attrs : null;
    Attributes petAttrs = mAttributesWrapper.has(petId)
        ? mAttributesWrapper.get(petId).attrs : null;
    // D2MOO SrvDo114/115/119 evaluates Skills.txt Calc2 (dwCalc[1]) for
    // the summon base level.  `ulvl` is the owner's native unit level; other
    // formulas still retain their exact Skills.txt arithmetic.
    int ownerLevel = Math.max(1, statInt(ownerAttrs, Stat.level));
    int petLevel = Math.max(1, SkillFormula.evaluate(skill.calc2, skill, skillLevel,
        name -> getBaseSkillLevel(event.entityId, name),
        name -> files().skills.get(name), ownerLevel));
    if (petAttrs != null) {
      // Native Druid summons use the same passive/calc1/aurastat pipeline as
      // the other summon families.  Keep the level on base before the reset so
      // the aggregate and later combat snapshots see the same value.
      if (skill.srvdofunc != 115) {
        applySummonBaseStats(event.entityId, petId, petLevel, skillLevel);
      } else {
        // Native vines set their level directly; they do not add MonLvl AC/TH.
        petAttrs.base().put(Stat.level, petLevel);
      }
      applySummonSkillStats(event.entityId, petId, skill, skillLevel, false);
      petAttrs.base().put(Stat.level, petLevel);
      petAttrs.reset();
      applySummonGrantedSkills(event.entityId, petId, skill, skillLevel);
      applyDruidSkillDamage(event.entityId, petId, summon);
      if (skill.srvdofunc == 114 && "druidhawk".equals(summon.Id)) {
        // Stock 1.10 Raven monster properties supply this signed event stat.
        // The factory does not yet install generic MonProp item-event lists.
        // Keep -1: EventFunc09 tests nonzero, not a positive percent chance.
        petAttrs.base().put(Stat.item_stupidity, -1);
        petAttrs.reset();
      }
    }
    if (mUnitStates.has(petId)) {
      UnitStates states = mUnitStates.get(petId);
      if (states.stateList == null) states.init(world, petId);
      int auraState = DruidSkills.getSummonAuraControllerState(files(), skill);
      if (auraState != StateId.NONE) {
        UnitState state = states.stateList.addState(auraState,
            Math.max(0, SkillFormula.evaluate(skill.auralencalc, skill, skillLevel,
                name -> getBaseSkillLevel(event.entityId, name))),
            skillLevel, event.entityId);
        if (state != null) {
          state.skillId = event.skillId;
          // D2MOO stores a spirit's party stat-list in the linked SumSkill
          // row (Oak Sage Aura/Wolverine Aura/Barbs Aura), not on the summon
          // row itself. Resolve that native row before evaluating aurastat*;
          // falling back to the summon row keeps malformed/custom tables
          // fail-closed without inventing values.
          Skills.Entry auraSkill = DruidSkills.getSummonAuraSkill(files(), skill);
          DruidSkills.applySummonAuraModifiers(files(), state,
              auraSkill != null ? auraSkill : skill, skillLevel,
              name -> getBaseSkillLevel(event.entityId, name));
          state.needsSync = true;
        }
      }
    }
    log.info("[DRUID_SUMMON] phase=spawn owner={} entity={} summon={} petType={} skill={} "
            + "level={} petLevel={} max={} srvDo={} target=({}, {})",
        event.entityId, petId, summon.Id, petType, skill.skill, skillLevel, petLevel,
        petMax, skill.srvdofunc, target.x, target.y);
  }

  /**
   * Native {@code SKILLS_SrvDo144_Hydra}.
   *
   * <p>The original routine validates the target room (Hydra cannot be cast
   * derives a single lifetime from {@code Param[0]/Param[1]}, then
   * creates three owned Hydra monsters at the fixed offsets {@code (-1,-1)},
   * {@code (0,0)} and {@code (1,-1)}.  The summon factory owns the PetType
   * limit and authoritative network entity creation; the Hydra monster's
   * native AI subsequently emits its configured fire bolts.</p>
   */
  private void spawnSorceressHydra(SkillDoEvent event, Skills.Entry skill,
      int skillLevel, Vector2 caster) {
    if (!mPlayer.has(event.entityId) || skill == null) {
      log.warn("[HYDRA] phase=reject owner={} skill={} reason=missing_owner_or_summon",
          event.entityId, event.skillId);
      return;
    }
    // Some 1.10f table exports omit the Summon column even though SrvDo144
    // hardcodes the hydra monstats row. Preserve the native fallback instead
    // of treating a blank TXT field as a failed cast.
    String summonName = skill.summon == null || skill.summon.isEmpty()
        ? "hydra" : skill.summon;
    Vector2 target = resolveTargetPoint(event, caster, new Vector2());
    MonStats.Entry summon = files().monstats.get(summonName);
    if (summon == null) {
      log.warn("[HYDRA] phase=reject owner={} skill={} row={} reason=missing_monstats",
          event.entityId, event.skillId, summonName);
      return;
    }

    int duration = firstParam(skill, 0, 0) + Math.max(0, skillLevel - 1)
        * firstParam(skill, 1, 0);
    if (duration <= 0) {
      duration = Math.max(1, SkillFormula.evaluate(skill.auralencalc, skill, skillLevel));
    }
    int petMax = SkillFormula.evaluate(skill.petmax, skill, skillLevel,
        name -> getBaseSkillLevel(event.entityId, name));
    if (petMax <= 0) petMax = 6;
    String petType = PetType.canonical(skill.pettype);
    if (petType.isEmpty()) petType = "hydra";

    // Exact D2MOO offsets are intentionally integer subtiles.  The server
    // factory may nudge a point only when static collision makes it occupied.
    final int[] offsetX = {-1, 0, 1};
    final int[] offsetY = {-1, 0, -1};
    int created = 0;
    for (int i = 0; i < offsetX.length; i++) {
      // D2MOO SrvDo144 selects consecutive hydra1/2/3 monster rows.
      MonStats.Entry variant = files().monstats.get(summon.hcIdx + i);
      if (variant == null) variant = summon;
      int petId = factory.createSummonedPet(event.entityId, variant, petType,
          event.skillId, skillLevel, petMax, false, duration,
          target.x + offsetX[i], target.y + offsetY[i]);
      if (petId != Engine.INVALID_ENTITY) {
        applySummonSkillStats(event.entityId, petId, skill, skillLevel, false);
        applySummonGrantedSkills(event.entityId, petId, skill, skillLevel);
        created++;
      }
    }
    if (created == 0) {
      log.warn("[HYDRA] phase=reject owner={} skill={} petType={} reason=create_failed",
          event.entityId, event.skillId, petType);
      return;
    }
    log.info("[HYDRA] phase=spawn owner={} skill={} summon={} petType={} level={} "
            + "created={} max={} duration={} target=({}, {})",
        event.entityId, event.skillId, summon.Id, petType, skillLevel, created,
        petMax, duration, target.x, target.y);
  }

  /** Native {@code SKILLS_SrvDo117_Firestorm} multi-stream release. */
  private void spawnDruidFirestorm(SkillDoEvent event, Skills.Entry skill,
      int skillLevel, Vector2 start) {
    String missileName = firstNonEmpty(skill.srvmissilea,
        firstNonEmpty(skill.srvmissile, skill.cltmissilea));
    Missiles.Entry missile = missileName != null ? files().Missiles.get(missileName) : null;
    if (missile == null) {
      log.warn("[DRUID_FIRESTORM] phase=reject source={} skill={} reason=missing_missile name={}",
          event.entityId, skill.Id, missileName);
      return;
    }
    Vector2 target = resolveTargetPoint(event, start, new Vector2());
    Vector2 base = new Vector2(target).sub(start);
    if (base.isZero(0.0001f)) base.set(Vector2.X);
    base.nor();

    // SrvDo117 creates one ordinary missile, then count-1 charged-bolt paths.
    int count = Math.abs(SkillFormula.evaluate(skill.calc1, skill, skillLevel));
    if (count <= 0) count = Math.abs(firstParam(skill, 0, 5));
    count = Math.max(1, Math.min(16, count));
    int created = 0;
    IntSet sharedHitTargets = new IntSet();
    for (int i = 0; i < count; i++) {
      Vector2 direction = chargedBoltDirection(base, i, count, new Vector2());
      int missileId = createMissile(missile, direction, start, event.entityId,
          sharedHitTargets, skillLevel);
      if (missileId < 0) continue;
      Missile stream = mMissile.get(missileId);
      stream.start.set(NativeFirestormMotion.cell(start.x),
          NativeFirestormMotion.cell(start.y));
      stream.chargedBoltPath = i > 0;
      stream.chargedBoltTargetX = NativeFirestormMotion.cell(target.x);
      stream.chargedBoltTargetY = NativeFirestormMotion.cell(target.y);
      stream.chargedBoltMainDirection = AssassinTrapSystem.chargedBoltMainDirection(
          NativeFirestormMotion.cell(start.x),
          NativeFirestormMotion.cell(start.y),
          stream.chargedBoltTargetX, stream.chargedBoltTargetY);
      stream.chargedBoltSeedLow = stream.chargedBoltTargetX + i - 1;
      stream.chargedBoltSeedHigh = 666;
      // Firestorm is an elemental skill-owned stream.  Its native hit
      // callback can be marked as an explosion in Missiles.txt, but the
      // Skills.txt fire packet must still be snapshotted at cast time.
      if (mAttributesWrapper.has(event.entityId)) {
        MissileDamageResolver.initializeSorceressFireArea(files(), mMissile.get(missileId), skill,
            mAttributesWrapper.get(event.entityId).attrs, mPlayer.has(event.entityId),
            skillLevel, name -> getBaseSkillLevel(event.entityId, name),
            stateList(event.entityId));
      }
      created++;
    }
    log.info("[DRUID_FIRESTORM] phase=create source={} skill={} level={} missile={} "
            + "requested={} created={} calc1={}",
        event.entityId, skill.Id, skillLevel, missile.Missile, count, created, skill.calc1);
  }

  static int summonBaseLevel(int ownerLevel, int skillLevel) {
    int normalizedOwner = Math.max(1, ownerLevel);
    int level = Math.max(1, skillLevel) + 3 * normalizedOwner / 4;
    return Math.max(1, Math.min(normalizedOwner, level));
  }

  private static int statInt(Attributes attrs, short stat) {
    StatRef ref = attrs != null ? attrs.get(stat, StatRef.obtain()) : null;
    return ref != null ? ref.asInt() : 0;
  }

  private static float statFixed(Attributes attrs, short stat) {
    StatRef ref = attrs != null ? attrs.get(stat, StatRef.obtain()) : null;
    return ref != null ? ref.asFixed() : 0f;
  }

  private int findNearestHostile(int sourceId, Vector2 origin, IntSet visited, float range2) {
    IntBag entities = world.getAspectSubscriptionManager()
        .get(Aspect.all(Position.class)).getEntities();
    int nearest = Engine.INVALID_ENTITY;
    float nearestDistance = Float.MAX_VALUE;
    for (int i = 0; i < entities.size(); i++) {
      int candidate = entities.get(i);
      if (candidate == sourceId || visited.contains(candidate) || !isHostile(sourceId, candidate)
          || !mPosition.has(candidate)
          || (!mPlayer.has(candidate) && !mMonster.has(candidate)
              && !mMercenary.has(candidate) && !mSummonedPet.has(candidate))
          // D2MOO's aura-filtered jump search includes the missile-barrier
          // line-of-sight bit (0x0200); do not jump through a wall.
          || !hasStaticFieldLineOfSight(sourceId, origin, candidate)
          // D2MOO's target search excludes dead units even while their corpse
          // entity remains in the world.  Without this guard Lightning Strike
          // can lock onto a stale corpse and send the next segment away from
          // the live pack, which looks like a random-direction bolt. Synthetic
          // headless tests may omit Attributes, so those entities remain valid.
          || mAttributesWrapper.has(candidate) && !hasPositiveLife(candidate)) continue;
      float distance = origin.dst2(mPosition.get(candidate).position);
      if (distance <= range2 && distance < nearestDistance) {
        nearestDistance = distance;
        nearest = candidate;
      }
    }
    return nearest;
  }

  static int chargedStrikeBoltCount(Skills.Entry skill, int skillLevel) {
    int count = SkillFormula.evaluate(skill != null ? skill.calc1 : null, skill, skillLevel);
    return Math.max(1, Math.min(64, count));
  }

  /** Native Charged Bolt count (Skills.txt calc1, clamped like D2's loop). */
  static int chargedBoltCount(Skills.Entry skill, int skillLevel) {
    int count = SkillFormula.evaluate(skill != null ? skill.calc1 : null, skill, skillLevel);
    // A few custom 1.10f exports omit calc1 but retain Param1.  The native
    // table's effective level-one value is three, so preserve that fallback
    // without reintroducing the old random/hard-coded damage helper.
    if (count <= 0) count = firstParam(skill, 1, 3);
    return Math.max(1, Math.min(64, count));
  }

  static Vector2 chargedBoltDirection(Vector2 base, int index, int count, Vector2 out) {
    if (count <= 1) return out.set(base).nor();
    // The native callback does not fan bolts by a fixed angle; each missile's
    // path initialiser chooses one of the three neighbouring octants from its
    // per-missile seed.  Start each bolt in the target octant and let the
    // deterministic path turn logic provide the native spread.
    return out.set(base).nor();
  }

  static Vector2 chargedStrikeDirection(Vector2 base, int index, int count, Vector2 out) {
    // Charged Strike uses the same charged-bolt path as D2MOO.  Its initial
    // direction is the target-to-attacker reverse direction; per-missile
    // seeded octant selection is applied by spawnChargedStrike.
    return out.set(base).nor();
  }

  static int lightningStrikeJumpCount(Skills.Entry skill, int skillLevel) {
    int count = SkillFormula.evaluate(skill != null ? skill.calc2 : null, skill, skillLevel);
    return Math.max(1, Math.min(64, count));
  }

  static float lightningStrikeRange(Skills.Entry skill, int skillLevel) {
    int range = SkillFormula.evaluate(skill != null ? skill.calc1 : null, skill, skillLevel);
    return Math.max(1, Math.min(64, range));
  }

  private boolean isHostile(int sourceId, int candidate) {
    boolean sourcePlayer = isPlayerAligned(sourceId);
    boolean targetPlayer = isPlayerAligned(candidate);
    if (mMonster.has(sourceId) && mMonster.get(sourceId).converted
        || mMonster.has(candidate) && mMonster.get(candidate).converted) {
      if (sourcePlayer != targetPlayer) return true;
      return sourcePlayer && PvpCombatRules.canTarget(partyManager,
          playerAlignmentOwner(sourceId), playerAlignmentOwner(candidate), true, true);
    }
    return CombatOwnership.canDamage(world, partyManager, sourceId, candidate,
        sourcePlayer, targetPlayer);
  }

  private boolean isPlayerAligned(int entityId) {
    return mPlayer.has(entityId) || mMercenary.has(entityId) || mSummonedPet.has(entityId)
        || mMonster.has(entityId) && mMonster.get(entityId).converted;
  }

  private int playerAlignmentOwner(int entityId) {
    if (mMercenary.has(entityId)) return mMercenary.get(entityId).ownerId;
    if (mSummonedPet.has(entityId)) return mSummonedPet.get(entityId).ownerId;
    if (mMonster.has(entityId) && mMonster.get(entityId).converted) {
      return mMonster.get(entityId).conversionOwnerId;
    }
    return entityId;
  }

  /** D2MOO SrvDo093 limits the minor aim axis to four cells and offsets the muzzle. */
  private void spawnGargoyleTrap(SkillDoEvent event, Skills.Entry skill) {
    if (event.targetId < 0 || !world.getEntityManager().isActive(event.targetId)
        || !mPosition.has(event.targetId)) return;
    Missiles.Entry row = hasText(skill.srvmissilea) ? files().Missiles.get(skill.srvmissilea) : null;
    if (row == null) return;
    Vector2 source = mPosition.get(event.entityId).position;
    Vector2 target = mPosition.get(event.targetId).position;
    int sx = com.badlogic.gdx.math.MathUtils.floor(source.x);
    int sy = com.badlogic.gdx.math.MathUtils.floor(source.y);
    int dx = com.badlogic.gdx.math.MathUtils.floor(target.x) - sx;
    int dy = com.badlogic.gdx.math.MathUtils.floor(target.y) - sy;
    if (Math.abs(dx) < Math.abs(dy)) dx = Math.max(-4, Math.min(4, dx));
    else dy = Math.max(-4, Math.min(4, dy));
    Vector2 direction = new Vector2(dx, dy).nor();
    // Java integer division matches native truncation toward zero, including negative offsets.
    Vector2 start = new Vector2(sx + dx / 6 - 1, sy + dy / 6 - 1);
    int level = Math.max(1, getSkillLevel(event.entityId, skill.Id));
    int id = createMissile(row, direction, start, event.entityId, null, level);
    if (id < 0 || !mMissile.has(id)) return;
    initializeSkillDamage(id, skill, event.entityId, level);
    Missile missile = mMissile.get(id);
    missile.skillId = skill.Id;
    missile.damageLevel = level;
    log.info("[GARGOYLE_TRAP] source={} target={} missile={} row={} skill={} level={} start={} aim=({}, {})",
        event.entityId, event.targetId, id, row.Id, skill.Id, level, start, dx, dy);
  }

  /** SrvDo136 creates its stationary missile at the target, not at the caster. */
  private void spawnDeathMaul(SkillDoEvent event, Skills.Entry skill) {
    Vector2 target;
    if (event.targetId >= 0 && world.getEntityManager().isActive(event.targetId)
        && mPosition.has(event.targetId)) target = new Vector2(mPosition.get(event.targetId).position);
    else if (event.targetVec != null) target = new Vector2(event.targetVec);
    else return;
    target.set(com.badlogic.gdx.math.MathUtils.floor(target.x), com.badlogic.gdx.math.MathUtils.floor(target.y));
    int distance = NativeDeathMaul.distance(mPosition.get(event.entityId).position, target);
    if (target.isZero() || distance > 100) return;
    Missiles.Entry row = files().Missiles.get(skill.srvmissilea);
    if (row == null || row.Id <= 0) return;
    int level = Math.max(1, getSkillLevel(event.entityId, skill.Id));
    int id = createMissile(row, Vector2.X, target, event.entityId, null, level);
    if (id < 0 || !mMissile.has(id)) return;
    initializeSkillDamage(id, skill, event.entityId, level);
    Missile missile = mMissile.get(id);
    missile.skillId = skill.Id;
    missile.damageLevel = level;
    missile.deathMaul = true;
    missile.nativeLifetimeFrames = NativeDeathMaul.lifetime(Missile.nativeRangeFrames(row, level), distance);
    if (mVelocity.has(id)) mVelocity.get(id).velocity.setZero();
    int speed = SkillFormula.evaluate(skill.calc1, skill, level);
    com.riiablo.engine.server.component.AnimData anim = world.getMapper(
        com.riiablo.engine.server.component.AnimData.class).get(id);
    if (anim != null && speed > 0) anim.speed = anim.override = speed;
    log.info("[DEATH_MAUL] source={} missile={} row={} skill={} level={} distance={} lifetime={} speed={} target=({}, {})",
        event.entityId, id, row.Id, skill.Id, level, distance, missile.nativeLifetimeFrames,
        speed, target.x, target.y);
  }

  private Vector2 resolveTargetPoint(SkillDoEvent event, Vector2 fallback, Vector2 out) {
    if (event.targetId >= 0 && mPosition.has(event.targetId)) {
      return out.set(mPosition.get(event.targetId).position);
    }
    if (event.targetVec != null) return out.set(event.targetVec);
    return out.set(fallback).add(1f, 0f);
  }

  static Vector2 firewallDirection(Vector2 caster, Vector2 target, Vector2 out) {
    out.set(target).sub(caster);
    if (out.isZero(0.0001f)) out.set(1f, 0f);
    // Native SrvDo024 sets the maker target perpendicular to caster -> target.
    return out.rotate90(1).nor();
  }

  /**
   * D2MOO's SKILLS_SrvDo008_MultipleShot_Teeth_ShockWave.  The native
   * implementation evaluates calc1 as the total count and calc3 as the
   * centre group (calc2 is the missile activation frame), then emits
   * left/centre/right groups along a perpendicular
   * target offset.  The entity factory currently accepts a direction rather
   * than an explicit target point, so the same lane layout is represented by
   * a deterministic narrow fan of directions.
   */
  private void spawnMultipleShotTeethShockWave(SkillDoEvent event, Skills.Entry skill,
      Vector2 start) {
    Vector2 target = new Vector2();
    if (event.targetId >= 0 && mPosition.has(event.targetId)) {
      target.set(mPosition.get(event.targetId).position);
    } else if (event.targetVec != null) {
      target.set(event.targetVec);
    } else {
      target.set(start).add(1, 0);
    }
    // Keep the target as an absolute world position. D2MOO's SrvDo008 first
    // computes the integer caster-to-target delta, then derives the
    // perpendicular lane offset from that delta. Passing a normalized
    // direction here would make the lane calculation depend on the caster's
    // distance from the world origin instead of the actual target.
    if (target.dst2(start) < 0.0001f) target.set(start).add(1, 0);

    int skillLevel = getSkillLevel(event.entityId, event.skillId);
    int total = DruidSkills.isShockWave(skill)
        ? DruidSkills.getShockWaveMissileCount(skill, skillLevel)
        : SkillFormula.evaluate(skill.calc1, skill, skillLevel);
    if (DruidSkills.isShockWave(skill) && total <= 0) {
      log.warn("[DRUID_SHOCK_WAVE] phase=spawn_reject entity={} skill={} level={} "
              + "reason=invalid_calc1 formula={}",
          event.entityId, skill.skill, skillLevel, skill.calc1);
      return;
    }
    if (total <= 0) total = firstParam(skill, 1, 1);
    total = Math.max(1, Math.min(64, total));

    int centre = SkillFormula.evaluate(skill.calc3, skill, skillLevel);
    if (centre <= 0) centre = total;
    centre = Math.max(0, Math.min(total, centre));

    int left = (total - centre) / 2;
    int right = total - left - centre;
    String missileName = selectSrvDo008Missile(event.entityId, skill);
    if (missileName == null) {
      log.warn("SrvDo008 has no missile configured: entity={}, skill={}, total={}, centre={}",
          event.entityId, event.skillId, total, centre);
      return;
    }
    Missiles.Entry missile = files().Missiles.get(missileName);
    if (missile == null) {
      log.warn("SrvDo008 missile lookup failed: entity={}, skill={}, missile={}",
          event.entityId, event.skillId, missileName);
      return;
    }

    Vector2 direction = new Vector2();
    int created = 0;
    for (int i = 0; i < total; i++) {
      nativeMultipleShotDirection(start, target, i, total, direction);
      int missileId = createMissile(missile, direction, start, event.entityId,
          null, skillLevel);
      if (missileId >= 0) {
        initializeSkillDamage(missileId, skill, event.entityId, skillLevel);
        created++;
      }
    }
    if (created > 0) consumeRangedAmmoForSkill(event, skill);
    if (DruidSkills.isShockWave(skill)) {
      int[] damage = DruidSkills.getShockWaveDamageRange(skill, skillLevel);
      log.info("[DRUID_SHOCK_WAVE] phase=spawn entity={} skill={} missile={} level={} "
              + "total={} centre={} left={} right={} created={} damage={}..{} stunFrames={}",
          event.entityId, skill.skill, missileName, skillLevel, total, centre, left, right,
          created, damage[0], damage[1],
          DruidSkills.getShockWaveStunDuration(skill, skillLevel));
    }
    log.debug("Server SrvDo008 projectiles: entity={}, skill={}, missile={}, level={}, total={}, "
            + "left={}, centre={}, right={}, created={}",
        event.entityId, event.skillId, missileName, skillLevel, total, left, centre, right, created);
  }

  private String selectSrvDo008Missile(int entityId, Skills.Entry skill) {
    // D2MOO selects wSrvMissileB for every weapon class except HTH.  The
    // component is absent for old/remote entities, where HTH is the safe
    // native default.
    boolean nonHandToHand = mCofReference != null && mCofReference.has(entityId)
        && mCofReference.get(entityId).wclass != Engine.WEAPON_HTH;
    if (nonHandToHand) {
      String missile = firstNonEmpty(skill.srvmissileb, skill.srvmissilea);
      if (missile != null) return missile;
    }
    return firstNonEmpty(skill.srvmissilea, skill.cltmissilea);
  }

  /** Native SKILLS_SrvDo010_GuidedArrow_BoneSpirit. */
  private void spawnGuidedArrow(SkillDoEvent event, Skills.Entry skill,
      Vector2 start, int skillLevel) {
    // D2MOO selects SrvMissileB for bows/crossbows and SrvMissileA only for
    // hand-to-hand.  Strafe's two rows are strafearrow/strafebolt.
    String missileName = selectSrvDo008Missile(event.entityId, skill);
    if (missileName == null) missileName = firstNonEmpty(skill.srvmissile, skill.cltmissilea);
    Missiles.Entry missile = missileName != null ? files().Missiles.get(missileName) : null;
    if (missile == null) {
      log.warn("[GUIDED_ARROW] phase=reject entity={} skill={} reason=missing_missile name={}",
          event.entityId, event.skillId, missileName);
      return;
    }
    Vector2 direction = new Vector2();
    int targetId = event.targetId;
    if (targetId >= 0 && mPosition.has(targetId)) {
      direction.set(mPosition.get(targetId).position).sub(start);
    } else if (event.targetVec != null) {
      direction.set(event.targetVec).sub(start);
    } else {
      direction.set(1f, 0f);
    }
    if (direction.isZero(0.0001f)) direction.set(1f, 0f);
    if (targetId < 0 && NecromancerSkills.isBoneSpirit(skill)) {
      targetId = nearestHostileMonster(event.entityId, start, 128f);
      if (targetId >= 0 && mPosition.has(targetId)) {
        direction.set(mPosition.get(targetId).position).sub(start);
      }
    }
    if (direction.isZero(0.0001f)) direction.set(1f, 0f);
    int id = createMissile(missile, direction.nor(), start, event.entityId, null, skillLevel);
    if (id >= 0 && mMissile.has(id)) {
      initializeSkillDamage(id, skill, event.entityId, skillLevel);
      Missile projectile = mMissile.get(id);
      projectile.targetId = targetId;
      projectile.homing = targetId >= 0 && mPosition.has(targetId);
      int bonus = SkillFormula.evaluate(skill.calc1, skill, skillLevel);
      projectile.damageMultiplier = 1f + Math.max(0, bonus) / 100f;
      consumeRangedAmmoForSkill(event, skill);
      log.info("[GUIDED_ARROW] phase=create entity={} missileId={} target={} homing={} "
              + "level={} damageBonus={} pierceChance={}", event.entityId, id, targetId,
          projectile.homing, skillLevel, bonus, projectile.pierceChance);
    }
  }

  private int nearestHostileMonster(int sourceId, Vector2 origin, float maxRange) {
    if (origin == null) return Engine.INVALID_ENTITY;
    int nearest = Engine.INVALID_ENTITY;
    float nearestDistance = maxRange * maxRange;
    IntBag candidates = world.getAspectSubscriptionManager()
        .get(Aspect.all(Monster.class, Position.class)).getEntities();
    for (int i = 0; i < candidates.size(); i++) {
      int candidate = candidates.get(i);
      if (!isHostile(sourceId, candidate) || !mNativeUnitFlagsValid(candidate)) continue;
      float distance = origin.dst2(mPosition.get(candidate).position);
      if (distance < nearestDistance) {
        nearestDistance = distance;
        nearest = candidate;
      }
    }
    return nearest;
  }

  /** Native SKILLS_SrvDo012_Strafe: one arrow per selected hostile target. */
  private void spawnStrafe(SkillDoEvent event, Skills.Entry skill,
      Vector2 start, int skillLevel) {
    String missileName = firstNonEmpty(skill.srvmissilea, skill.srvmissileb);
    if (missileName == null) missileName = firstNonEmpty(skill.srvmissile, skill.cltmissilea);
    Missiles.Entry missile = missileName != null ? files().Missiles.get(missileName) : null;
    if (missile == null) {
      log.warn("[STRAFE] phase=reject entity={} reason=missing_missile name={}",
          event.entityId, missileName);
      return;
    }
    Casting casting = mCasting.has(event.entityId) ? mCasting.get(event.entityId) : null;
    // SrvDo012 is raised once for every attack-animation keyframe.  Native
    // D2 creates exactly one missile per callback, then decrements the skill
    // parameter and selects the next target.  Do not eagerly create the whole
    // volley here: doing so makes every arrow leave on the same frame.
    if (casting != null && casting.strafeInitialized) {
      int index = casting.strafeArrowIndex;
      if (index < 0 || index >= casting.strafeTargetIds.size) {
        log.info("[STRAFE] phase=animation_keyframe entity={} index={} remaining={} result=complete",
            event.entityId, index, casting.strafeRemainingArrows);
        return;
      }
      int targetId = casting.strafeTargetIds.get(index);
      createStrafeArrow(event, skill, missile, start, skillLevel, targetId, index);
      return;
    }
    int maxArrows = AmazonSkills.getStrafeMaxArrows(skillLevel);
    int minArrows = AmazonSkills.getStrafeMinArrows(skillLevel);
    int range = SkillFormula.evaluate(skill.aurarangecalc, skill, skillLevel);
    if (range <= 0) range = firstParam(skill, 5, 50);
    range = Math.max(1, Math.min(64, range));
    java.util.ArrayList<Integer> targets = new java.util.ArrayList<>();
    com.artemis.EntitySubscription subscription = world.getAspectSubscriptionManager()
        .get(Aspect.all(Monster.class, Position.class));
    IntBag bag = subscription.getEntities();
    for (int i = 0; i < bag.size(); i++) {
      int candidate = bag.get(i);
      if (isHostile(event.entityId, candidate) && mNativeUnitFlagsValid(candidate)
          && (!mAttributesWrapper.has(candidate) || hasPositiveLife(candidate))
          && hasStaticFieldLineOfSight(event.entityId, candidate)
          && mPosition.get(candidate).position.dst(start) <= range) targets.add(candidate);
    }
    if (event.targetId >= 0 && mPosition.has(event.targetId)
        && (!mAttributesWrapper.has(event.targetId) || hasPositiveLife(event.targetId))
        && hasStaticFieldLineOfSight(event.entityId, event.targetId)
        && !targets.contains(event.targetId)) {
      targets.add(0, event.targetId);
    }
    if (targets.isEmpty() && event.targetId >= 0 && mPosition.has(event.targetId)
        && (!mAttributesWrapper.has(event.targetId) || hasPositiveLife(event.targetId))) {
      // SrvSt08 has already accepted the clicked target.  Preserve that
      // native target pointer even when the headless map has no static ray
      // fixture; the selected target is still valid for the minimum Strafe
      // arrow stream and the collision system performs the final obstruction
      // check when each missile moves.
      targets.add(event.targetId);
    }
    final Vector2 origin = start;
    targets.sort((a, b) -> Float.compare(mPosition.get(a).position.dst2(origin),
        mPosition.get(b).position.dst2(origin)));
    // Native Strafe keeps a minimum number of arrows even when fewer hostile
    // units are available. Extra arrows are assigned to existing targets
    // again instead of silently shortening the rollback sequence.
    int totalArrows = targets.isEmpty() ? 1
        : Math.min(maxArrows, Math.max(minArrows, targets.size()));
    totalArrows = Math.max(1, Math.min(24, totalArrows));
    java.util.ArrayList<Integer> arrowTargets = new java.util.ArrayList<>(totalArrows);
    for (int i = 0; i < totalArrows && !targets.isEmpty(); i++) {
      arrowTargets.add(targets.get(i % targets.size()));
    }
    if (casting != null) {
      casting.strafeTargetIds.clear();
      for (int targetId : arrowTargets) casting.strafeTargetIds.add(targetId);
      casting.strafeInitialized = true;
      casting.strafeArrowIndex = 0;
      casting.strafeRemainingArrows = Math.max(0, casting.strafeTargetIds.size - 1);
    }

    int created = 0;
    // Direct SkillDoEvent consumers (for example data-driven server tests and
    // network presentation probes) do not carry Actioneer's Casting state.
    // There is no later animation keyframe available in that mode, so retain
    // the compatibility volley behavior; authoritative casts always take the
    // one-arrow-per-keyframe branch above.
    if (casting == null) {
      for (int i = 0; i < arrowTargets.size(); i++) {
        if (createStrafeArrow(event, skill, missile, start, skillLevel, arrowTargets.get(i), i)) {
          created++;
        }
      }
    } else if (casting.strafeTargetIds.size > 0) {
      int targetId = casting.strafeTargetIds.get(0);
      if (createStrafeArrow(event, skill, missile, start, skillLevel, targetId, 0)) {
        created = 1;
      }
    } else {
      Vector2 direction = resolveTargetPoint(event, start, new Vector2()).sub(start).nor();
      int id = createMissile(missile, direction, start, event.entityId, null, skillLevel);
      if (id >= 0 && mMissile.has(id)) {
        initializeSkillDamage(id, skill, event.entityId, skillLevel);
        created = 1;
        log.info("[STRAFE] phase=arrow_create entity={} index=0 target={} missileId={} fallback=true",
            event.entityId, event.targetId, id);
      }
    }
    if (created > 0) {
      consumeRangedAmmoForSkill(event, skill);
      if (casting != null) {
        if (casting.strafeTargetIds.size > 0) {
          int firstTarget = casting.strafeTargetIds.get(0);
          if (mPosition.has(firstTarget)) {
            casting.targetId = firstTarget;
            casting.targetVec.set(mPosition.get(firstTarget).position);
            if (mAngle.has(event.entityId)) {
              mAngle.get(event.entityId).target.set(casting.targetVec)
                  .sub(start).nor();
            }
          }
        }
      }
    }
    log.info("[STRAFE] phase=create entity={} level={} minArrows={} maxArrows={} "
            + "targets={} totalArrows={} created={} "
            + "missile={} animationRemaining={} emission=per_keyframe",
        event.entityId, skillLevel, minArrows, maxArrows, targets.size(), totalArrows,
        created, missileName,
        casting != null ? casting.strafeRemainingArrows : 0);
  }

  private boolean createStrafeArrow(SkillDoEvent event, Skills.Entry skill,
      Missiles.Entry missile, Vector2 start, int skillLevel, int targetId, int index) {
    if (targetId < 0 || !mPosition.has(targetId)) return false;
    Vector2 direction = new Vector2(mPosition.get(targetId).position).sub(start);
    if (direction.isZero(0.0001f)) return false;
    int id = createMissile(missile, direction.nor(), start, event.entityId, null, skillLevel);
    if (id < 0 || !mMissile.has(id)) return false;
    initializeSkillDamage(id, skill, event.entityId, skillLevel);
    Missile arrow = mMissile.get(id);
    arrow.targetId = targetId;
    log.info("[STRAFE] phase=arrow_create entity={} index={} target={} missileId={} direction=({}, {})",
        event.entityId, index, targetId, id, direction.x, direction.y);
    return true;
  }

  private boolean mNativeUnitFlagsValid(int entityId) {
    return !mNativeUnitFlags.has(entityId)
        || NativeTargeting.isValidCombatTarget(mNativeUnitFlags.get(entityId));
  }

  private void configurePierce(Missile projectile, int ownerId) {
    if (projectile == null) return;
    projectile.pierceEnabled = false;
    projectile.pierceChance = 0;
    projectile.pierceRemaining = 0;
    // Missiles.txt.Pierce only permits ITEM_PIERCE/SKILL_PIERCE to be read.
    // It does not grant an intrinsic 100% chance.
    if (projectile.missile == null || !projectile.missile.Pierce) return;
    int itemChance = 0;
    int skillChance = 0;
    if (mAttributesWrapper.has(ownerId)) {
      Attributes attrs = mAttributesWrapper.get(ownerId).attrs;
      itemChance = statInt(attrs, Stat.item_pierce);
      skillChance = statInt(attrs, Stat.skill_pierce);
    }
    if (mPlayer.has(ownerId)) {
      Player player = mPlayer.get(ownerId);
      if (player.data != null) {
        int pierceLevel = player.data.getSkill(SkillId.PIERCE);
        if (pierceLevel > 0) {
          skillChance = Math.max(skillChance, AmazonSkills.getPierceChance(pierceLevel));
        }
      }
    }
    projectile.pierceChance = Math.max(0, Math.min(100, itemChance + skillChance));
    projectile.pierceRemaining = MissileCollisionSystem.rollPierceCount(
        projectile, projectile.pierceChance);
    projectile.pierceEnabled = projectile.pierceRemaining > 0;
  }

  static int firstParam(Skills.Entry skill, int index, int fallback) {
    if (skill == null || skill.Param == null || index < 1 || index > skill.Param.length) return fallback;
    return skill.Param[index - 1];
  }

  private static int firstParam(int[] params, int index, int fallback) {
    return params != null && index >= 0 && index < params.length && params[index] != 0
        ? params[index] : fallback;
  }

  static int getSrvDo008Total(Skills.Entry skill, int skillLevel) {
    int total = SkillFormula.evaluate(skill != null ? skill.calc1 : null, skill, skillLevel);
    return total > 0 ? Math.min(64, total) : Math.max(1, firstParam(skill, 1, 1));
  }

  static int getSrvDo008Centre(Skills.Entry skill, int skillLevel, int total) {
    int centre = SkillFormula.evaluate(skill != null ? skill.calc3 : null, skill, skillLevel);
    return Math.max(0, Math.min(total, centre > 0 ? centre : total));
  }

  static Vector2 fanDirection(Vector2 base, int index, int count, Vector2 out) {
    if (count <= 1) return out.set(base).nor();
    float offset = (index - (count - 1) * 0.5f) * MULTI_MISSILE_SPREAD_RADIANS;
    return out.set(base).rotateRad(offset).nor();
  }

  /** Reproduces D2MOO's integer lane spacing from SrvDo008. */
  static Vector2 nativeMultipleShotDirection(Vector2 start, Vector2 target,
      int index, int count, Vector2 out) {
    if (out == null) out = new Vector2();
    if (start == null || target == null || count <= 0) return out.set(1, 0);
    int dx = Math.round(target.x - start.x);
    int dy = Math.round(target.y - start.y);
    int distance = dx * dx + dy * dy;
    if (distance < 4) {
      dx *= 4;
      dy *= 4;
      distance = dx * dx + dy * dy;
    }
    if (distance < 16) {
      dx *= 2;
      dy *= 2;
    }
    int px = dy;
    int py = -dx;
    while (px * px + py * py > 3) {
      px /= 2;
      py /= 2;
    }
    int lane = Math.max(0, Math.min(count - 1, index)) - count / 2;
    out.set(target.x + lane * px, target.y + lane * py).sub(start);
    return out.isZero(0.0001f) ? out.set(1, 0) : out.nor();
  }

  /** D2MOO SrvDo095_MonInferno / SrvDo152_DiabLight; controls MODECHANGE vs ENDANIM. */
  private int spawnMonInferno(SkillDoEvent event, Skills.Entry skill) {
    Missiles.Entry row = files().Missiles.get(skill.srvmissilea);
    if (row == null) return -1;
    Vector2 start = mPosition.get(event.entityId).position;
    // A valid unit target takes precedence over the original click position.
    // GetXAndYFromTargetUnit falls back to the native path's first point,
    // never to a removed unit's stale cast-time position.
    Vector2 target = event.targetVec;
    if (event.targetId >= 0) {
      if (world.getEntityManager().isActive(event.targetId) && mPosition.has(event.targetId)) {
        target = mPosition.get(event.targetId).position;
      } else {
        com.riiablo.engine.server.component.Pathfind path = mPathfind.get(event.entityId);
        target = path == null ? null : path.target;
      }
    }
    if (target == null || (int) target.x == 0 || (int) target.y == 0) return -1;
    int level = getSkillLevel(event.entityId, event.skillId);
    Vector2 direction = new Vector2(target).sub(start);
    if (direction.isZero()) direction.set(1, 0);
    int id = createMissile(row, direction.nor(), start, event.entityId, null, level);
    if (id < 0 || !mMissile.has(id)) return -1;
    Missile projectile = mMissile.get(id);
    projectile.skillId = skill.Id;
    int frames = NativeMonInferno.missileFrames(skill, row, level);
    projectile.nativeLifetimeFrames = frames;
    projectile.range = frames;
    // Factory uses native table velocity units throughout the server. Keep
    // that convention, but apply SrvDo095/152's integer VelLev term exactly.
    float speed = NativeMonInferno.velocity(row, level);
    int slowPercent = ServerEntityFactory.slowMissileVelocityPercent(row, stateList(event.entityId));
    if (slowPercent > 0) speed = speed * slowPercent / 100f;
    mVelocity.get(id).velocity.set(direction).setLength(speed);
    return id;
  }

  private int createMissile(Missiles.Entry missile, Vector2 direction, Vector2 start,
      int ownerId, IntSet sharedHitTargets, int damageLevel) {
    if (factory == null) return -1;
    // D2MOO stores the skill's nSkillLevel in the missile params before
    // MISSILE_CalculateDamageData runs.  Do not initialize a monster skill
    // projectile from the owner's monster level here (e.g. ShamanFire level
    // 1 must not become a level-11 shafire packet).
    int missileId = factory.createMissile(missile, direction, start, ownerId, damageLevel);
    if (missileId >= 0 && mMercenary.has(ownerId)) mercenaryMissileCount++;
    if (missileId >= 0 && mMissile.has(missileId)) {
      Missile projectile = mMissile.get(missileId);
      if (Missile.hasNativeFrameLifetime(missile)) {
        projectile.nativeLifetimeFrames = Missile.nativeRangeFrames(missile, damageLevel);
      }
      if (sharedHitTargets != null) projectile.shareHitTargets(sharedHitTargets);
      Attributes ownerAttrs = mAttributesWrapper.has(ownerId)
          ? mAttributesWrapper.get(ownerId).attrs : null;
      Monster ownerMonster = mMonster.has(ownerId) ? mMonster.get(ownerId) : null;
      int ownerMode = mCofReference.has(ownerId) ? mCofReference.get(ownerId).mode : -1;
      MissileDamageResolver.initialize(files(), projectile, ownerAttrs, ownerMonster,
          ownerMode, damageLevel, 0);
      configurePierce(projectile, ownerId);
    }
    return missileId;
  }

  /** Native {@code SKILLS_SrvDo080_FistOfTheHeavens}. */
  private void spawnPaladinFistOfTheHeavens(
      SkillDoEvent event, Skills.Entry skill, int skillLevel) {
    if (!PaladinSkills.isFistOfTheHeavens(skill) || !hasText(skill.srvmissilea)
        || event.targetId < 0 || !world.getEntityManager().isActive(event.targetId)
        || !mPosition.has(event.targetId) || !hasPositiveLife(event.targetId)
        || !isHostile(event.entityId, event.targetId)) {
      log.info("[FIST_OF_HEAVENS] phase=do_reject source={} target={} skill={} reason=unit_target",
          event.entityId, event.targetId, skill != null ? skill.Id : -1);
      return;
    }
    Missiles.Entry row = files().Missiles.get(skill.srvmissilea);
    if (row == null) {
      log.warn("[FIST_OF_HEAVENS] phase=do_reject source={} missile={} reason=missing_row",
          event.entityId, skill.srvmissilea);
      return;
    }

    Vector2 targetPosition = new Vector2(mPosition.get(event.targetId).position);
    int missileId = createMissile(
        row, Vector2.X, targetPosition, event.entityId, null, skillLevel);
    if (missileId < 0 || !mMissile.has(missileId)) return;

    Missile delay = mMissile.get(missileId);
    delay.fistOfHeavensDelay = true;
    delay.fistOfHeavensTriggered = false;
    delay.targetId = event.targetId;
    delay.range = 0f;
    delay.nativeLifetimeFrames = Math.max(1, row.Range);
    Attributes ownerAttrs = mAttributesWrapper.has(event.entityId)
        ? mAttributesWrapper.get(event.entityId).attrs : null;
    MissileDamageResolver.initializePaladinFistOfTheHeavens(files(),
        delay, skill, ownerAttrs, skillLevel,
        name -> getBaseSkillLevel(event.entityId, name));

    com.riiablo.codec.excel.NativeSkills.Entry nativeSkill =
        files().NativeSkills != null ? files().NativeSkills.get(skill.Id) : null;
    String overlay = nativeSkill != null ? nativeSkill.string("srvoverlay") : "";
    log.info("[FIST_OF_HEAVENS] phase=delay_create source={} target={} missileId={} "
            + "level={} position=({}, {}) lifetime={} overlay={}",
        event.entityId, event.targetId, missileId, skillLevel,
        targetPosition.x, targetPosition.y, delay.nativeLifetimeFrames, overlay);
  }

  /** Native SKILLS_SrvDo073_BlessedHammer. */
  private void spawnPaladinBlessedHammer(
      SkillDoEvent event, Skills.Entry skill, int skillLevel, Vector2 start) {
    if (!PaladinSkills.isBlessedHammer(skill) || !hasText(skill.srvmissilea)) return;
    Missiles.Entry row = files().Missiles.get(skill.srvmissilea);
    if (row == null) {
      log.warn("[BLESSED_HAMMER] phase=reject entity={} missile={} reason=missing_row",
          event.entityId, skill.srvmissilea);
      return;
    }

    int missileId = createMissile(
        row, Vector2.X, start, event.entityId, null, skillLevel);
    if (missileId < 0 || !mMissile.has(missileId)) return;

    Missile projectile = mMissile.get(missileId);
    projectile.blessedHammerPath = true;
    projectile.blessedHammerOrigin.set(start);
    projectile.blessedHammerPointIndex = 1;
    // Missiles.txt Range is a frame lifetime for this path, not a linear
    // distance. The 77 native path points consume almost exactly 120 frames
    // at the row's velocity.
    projectile.range = 0f;
    projectile.nativeLifetimeFrames = Math.max(1, row.Range);

    int concentration = blessedHammerConcentrationPercent(event.entityId, skill);
    Attributes ownerAttrs = mAttributesWrapper.has(event.entityId)
        ? mAttributesWrapper.get(event.entityId).attrs : null;
    MissileDamageResolver.initializePaladinBlessedHammer(files(),
        projectile, skill, ownerAttrs, skillLevel,
        name -> getBaseSkillLevel(event.entityId, name), concentration);
    log.info("[BLESSED_HAMMER] phase=create entity={} missileId={} level={} "
            + "pathPoints={} lifetime={} concentration={}",
        event.entityId, missileId, skillLevel,
        MissileCollisionSystem.BLESSED_HAMMER_PATH_POINTS,
        projectile.nativeLifetimeFrames, concentration);
  }

  private int blessedHammerConcentrationPercent(int entityId, Skills.Entry skill) {
    StateList states = mUnitStates.has(entityId)
        ? mUnitStates.get(entityId).stateList : null;
    UnitState concentration = states != null ? states.getState(StateId.CONCENTRATION) : null;
    int damagePercent = concentration != null
        ? concentration.getStatContributionValue(Stat.damagepercent) : 0;
    return PaladinSkills.getBlessedHammerConcentrationPercent(skill, damagePercent);
  }

  /** Applies the Skills.txt damage profile after generic missile initialization. */
  private void initializeSkillDamage(int missileId, Skills.Entry skill,
      int ownerId, int skillLevel) {
    if (missileId < 0 || skill == null || !mMissile.has(missileId)
        || !mAttributesWrapper.has(ownerId)) return;
    Missile projectile = mMissile.get(missileId);
    // The cast row (HydraMissile) selects the projectile; Missiles.Skill names
    // its damage row (Hydra). Use the pet's copied mastery and its owner's
    // hard-point synergies, rather than the empty HydraMissile damage fields.
    if (mSummonedPet.has(ownerId) && projectile.missile != null
        && hasText(projectile.missile.Skill)) {
      SummonedPet pet = mSummonedPet.get(ownerId);
      Skills.Entry linked = files().skills.get(projectile.missile.Skill);
      if (linked != null && linked.Id == SkillId.HYDRA
          && linked.Id == pet.skillId && linked.Id != skill.Id) {
        MissileDamageResolver.initializeHydra(files(), projectile, linked,
            mAttributesWrapper.get(ownerId).attrs, skillLevel,
            name -> getBaseSkillLevel(pet.ownerId, name));
        return;
      }
    }
    if ((skill.Id == SkillCodes.attack || skill.Id == SkillCodes.throw_
        || skill.Id == SkillCodes.left_hand_throw) && (mPlayer.has(ownerId) || mMercenary.has(ownerId))) {
      boolean throwing = skill.Id != SkillCodes.attack;
      com.riiablo.engine.server.combat.WeaponAttackSource source =
          com.riiablo.engine.server.combat.WeaponAttackSource.forUnit(world, ownerId, throwing,
              skill.Id == SkillCodes.left_hand_throw);
      if (MissileDamageResolver.initializeOrdinaryWeapon(files(), projectile,
          mAttributesWrapper.get(ownerId).attrs, source, stateList(ownerId), skillLevel, throwing,
          NativeUnitRandom.unit(world, gameSeed(), ownerId))) {
        projectile.skillId = skill.Id;
        projectile.damageLevel = Math.max(1, skillLevel);
        return;
      }
    }
    boolean nativePaladin = MissileDamageResolver.initializePaladinHolyBolt(files(),
        projectile, skill, mAttributesWrapper.get(ownerId).attrs, skillLevel,
        name -> getBaseSkillLevel(ownerId, name));
    boolean nativeBone = !nativePaladin && MissileDamageResolver.initializeNecromancerBoneMagic(files(),
        projectile, skill, mAttributesWrapper.get(ownerId).attrs, skillLevel,
        name -> getBaseSkillLevel(ownerId, name));
    if (!nativePaladin && !nativeBone) {
      MissileDamageResolver.initializeSkill(files(), projectile, skill,
          mAttributesWrapper.get(ownerId).attrs, skillLevel,
          name -> getBaseSkillLevel(ownerId, name), stateList(ownerId));
    }
    if (NecromancerSkills.isBoneSpear(skill)) {
      // Native bonespear has LastCollide and CollideKill=0: after a successful
      // hit it continues through additional hostile units, while the missile's
      // per-projectile hit set prevents re-hitting one unit.
      projectile.pierceEnabled = true;
      projectile.pierceChance = 100;
      projectile.pierceRemaining = -1;
    }
    captureThrowingMastery(mMissile.get(missileId), skill, ownerId);
  }

  /** D2Common D2Common_11024: throwing mastery is fixed at launch time. */
  private void captureThrowingMastery(Missile missile, Skills.Entry skill, int ownerId) {
    if (missile == null || skill == null || !mPlayer.has(ownerId)
        || mPlayer.get(ownerId).data == null || !mUnitStates.has(ownerId)) return;
    boolean throwingAttack = skill.Id == SkillCodes.throw_
        || skill.Id == SkillCodes.left_hand_throw
        || skill.srvdofunc == 3 || skill.srvdofunc == 5;
    if (!throwingAttack) return;
    Item weapon = mPlayer.get(ownerId).data.getItems().getEquippedThrowableWeapon();
    UnitStates unitStates = mUnitStates.get(ownerId);
    if (weapon == null || unitStates.stateList == null) return;
    StateList.WeaponMasteryBonus mastery = unitStates.stateList.getWeaponMastery(
        weapon, true, new StateList.WeaponMasteryBonus());
    missile.masteryAttackRatingPercent = mastery.attackRatingPercent;
    missile.masteryDamagePercent = mastery.damagePercent;
    missile.masteryCriticalChance = mastery.criticalChance;
    log.info("[BARBARIAN_MASTERY] phase=throw_snapshot entity={} skill={} weapon={} "
            + "attackRating={} damage={} critical={}",
        ownerId, skill.Id, weapon.code, mastery.attackRatingPercent,
        mastery.damagePercent, mastery.criticalChance);
  }

  public int mercenaryMissileCount() {
    return mercenaryMissileCount;
  }

  public int mercenarySkillDoCount() {
    return mercenarySkillDoCount;
  }

  public int mercenaryConfiguredMissiles() {
    return mercenaryConfiguredMissiles;
  }

  public int mercenaryLastSrvDoFunc() {
    return mercenaryLastSrvDoFunc;
  }

  static Vector2 radialDirection(int index, int count, Vector2 out) {
    if (count <= 0) return out.setZero();
    if (count == NOVA_MISSILE_COUNT) {
      int nativeIndex = Math.floorMod(index, NOVA_MISSILE_COUNT);
      return out.set(NATIVE_NOVA_X[nativeIndex], NATIVE_NOVA_Y[nativeIndex]).nor();
    }
    float radians = MathUtils.PI2 * index / count;
    return out.set(MathUtils.cos(radians), MathUtils.sin(radians)).nor();
  }

  private static String firstNonEmpty(String primary, String fallback) {
    if (primary != null && !primary.isEmpty()) return primary;
    if (fallback != null && !fallback.isEmpty()) return fallback;
    return null;
  }

  private static boolean hasText(String value) {
    return value != null && !value.isEmpty();
  }

  /**
   * Native SrvDo085 adds MonStats' derived chain id to srvMissileA.  The Java
   * table does not store that derived field, so reproduce it from the
   * BaseId/NextInClass chain generated by D2Common.
   */
  static String resolveMonsterChainMissile(Monster monster, String baseMissileName) {
    return resolveMonsterChainMissile(Riiablo.files, monster, baseMissileName);
  }

  static String resolveMonsterComponentMissile(com.riiablo.Files files, Monster monster,
      String baseMissileName, int slot) {
    if (!hasText(baseMissileName)) return null;
    Missiles.Entry base = files.Missiles.get(baseMissileName);
    if (base == null) return null;
    int variant = monster == null ? 0 : monster.componentVariants[slot];
    if (variant < 0) return null;
    Missiles.Entry resolved = files.Missiles.get(base.Id + variant);
    return resolved == null ? null : resolved.Missile;
  }

  static String resolveMonsterChainMissile(com.riiablo.Files files, Monster monster, String baseMissileName) {
    if (monster == null || monster.monstats == null || !hasText(baseMissileName)) {
      return null;
    }
    Missiles.Entry baseMissile = files.Missiles.get(baseMissileName);
    if (baseMissile == null) return null;
    int chainId = getMonsterChainId(files, monster.monstats);
    Missiles.Entry resolved = files.Missiles.get(baseMissile.Id + chainId);
    if (resolved == null) return null;
    log.info("[SHAMAN_FIREBALL] phase=missile_resolve monster={} baseMissile={} "
            + "chainId={} missile={} missileId={} celFile={}",
        monster.monstats.Id, baseMissileName, chainId, resolved.Missile,
        resolved.Id, resolved.CelFile);
    return resolved.Missile;
  }

  static int getMonsterChainId(MonStats.Entry monster) {
    return getMonsterChainId(Riiablo.files, monster);
  }

  static int getMonsterChainId(com.riiablo.Files files, MonStats.Entry monster) {
    if (monster == null || !hasText(monster.Id)) return 0;
    String baseId = hasText(monster.BaseId) ? monster.BaseId : monster.Id;
    MonStats.Entry cursor = files.monstats.get(baseId);
    for (int chainId = 0; cursor != null && chainId < 256; chainId++) {
      if (monster.Id.equalsIgnoreCase(cursor.Id)) return chainId;
      if (!hasText(cursor.NextInClass) || cursor.NextInClass.equalsIgnoreCase(cursor.Id)) break;
      cursor = files.monstats.get(cursor.NextInClass);
    }
    return 0;
  }

  /** D2MOO SrvDo021's item branch uses the ordinary validated pickup transaction. */
  private void pickupTelekinesisItem(SkillDoEvent event, Skills.Entry skill, int level) {
    int source = event.entityId, target = event.targetId;
    if (!mPlayer.has(source) || mPlayer.get(source).data == null
        || !mPosition.has(source) || !mPosition.has(target) || !sameZone(source, target)) return;
    com.riiablo.engine.server.component.Item ground = mItem.get(target);
    Item item = ground.item;
    if (ground.skillReserved || item == null || item.type == null
        || item.location != com.riiablo.item.Location.GROUND) return;
    int range = Math.max(0, SkillFormula.evaluate(skill.aurarangecalc, skill, level));
    if (mPosition.get(source).position.dst2(mPosition.get(target).position)
        > (float) range * range) return;
    // Native permits consumables/ammunition, not equipment, gems, runes or tomes.
    if (!item.type.is(Type.SCRO) && !item.type.is(Type.GOLD) && !item.type.is(Type.TPOT)
        && !item.type.is(Type.MISL) && !item.type.is(Type.POTI) && !item.type.is(Type.KEY)) return;
    int party = partyManager == null ? -1 : partyManager.getPartyId(source);
    com.riiablo.engine.server.item.ItemMoveIntent intent =
        new com.riiablo.engine.server.item.ItemMoveIntent(0, skillItemMoves.revision(source),
            com.riiablo.net.packet.d2gs.ItemMoveOperation.GROUND_TO_CURSOR,
            item.id, target, -1, -1, -1, -1, false);
    com.riiablo.engine.server.item.AuthoritativeItemMoveService.Outcome outcome =
        skillItemMoves.pickup(source, party, mPlayer.get(source).data, intent, item);
    if (!outcome.success) return;
    if (outcome.consumeGroundEntity) {
      // Reserve until Artemis flushes deletion; a second keyframe cannot pick it twice.
      ground.skillReserved = true;
      world.delete(target);
    }
    events.dispatch(com.riiablo.engine.server.event.QuestItemPickedUpEvent.obtain(
        source, target, item.code));
    events.dispatch(com.riiablo.engine.server.event.SoundEvent.obtain(source, "item_pickup", true));
    skillInventoryChanged.accept(source);
  }

  private int getSkillLevel(int entityId, int skillId) {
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
    if (mSummonedPet.has(entityId)) {
      com.riiablo.engine.server.component.SummonedPet pet = mSummonedPet.get(entityId);
      Skills.Entry summonSkill = pet != null && files() != null && files().skills != null
          ? files().skills.get(pet.skillId) : null;
      int granted = DruidSkills.getSummonGrantedSkillLevel(files(), summonSkill,
          pet != null ? pet.skillLevel : 1, skillId,
          name -> pet != null ? getBaseSkillLevel(pet.ownerId, name) : 0);
      if (granted > 0) return granted;
      if (pet != null && pet.skillId == skillId) return Math.max(1, pet.skillLevel);
    }
    if (mMonster.has(entityId)) {
      if (mMercenary.has(entityId)) {
        Mercenary merc = mMercenary.get(entityId);
        for (int i = 0; i < merc.skills.length; i++) {
          if (merc.skills[i] == skillId) return Math.max(1, merc.skillLevels[i]);
        }
      }
      Monster monster = mMonster.get(entityId);
      if (monster.monstats != null) {
        String skillName = files().skills.get(skillId) != null
            ? files().skills.get(skillId).skill : null;
        String[] names = {
            monster.monstats.Skill1, monster.monstats.Skill2,
            monster.monstats.Skill3, monster.monstats.Skill4,
            monster.monstats.Skill5, monster.monstats.Skill6,
            monster.monstats.Skill7, monster.monstats.Skill8
        };
        int[] levels = {
            monster.monstats.Sk1lvl, monster.monstats.Sk2lvl,
            monster.monstats.Sk3lvl, monster.monstats.Sk4lvl,
            monster.monstats.Sk5lvl, monster.monstats.Sk6lvl,
            monster.monstats.Sk7lvl, monster.monstats.Sk8lvl
        };
        for (int i = 0; i < names.length; i++) {
          if (skillName != null && skillName.equals(names[i])) return Math.max(1, levels[i]);
        }
      }
    }
    return 1;
  }

  private StateList stateList(int entityId) {
    return mUnitStates.has(entityId) ? mUnitStates.get(entityId).stateList : null;
  }

  /** Kept as a narrow compatibility wrapper for existing diagnostics/tests. */
  private float getManaCost(Skills.Entry skill, int level) {
    return NativeSkillResolver.manaCost(skill, level);
  }

  /** Native SrvDo069/SrvDo072/SrvDo075 corpse-tool dispatch. */
  private boolean handleBarbarianCorpseSkill(SkillDoEvent event, Skills.Entry skill, int level) {
    if (!mPlayer.has(event.entityId) || skill == null) return false;
    int function = event.srvdofunc != 0 ? event.srvdofunc : skill.srvdofunc;
    if (function != 69 && function != 72 && function != 75) return false;
    int target = event.targetId;
    if (target < 0 || !mCorpse.has(target) || !mPosition.has(target)) {
      log.info("[BARBARIAN_CORPSE] phase=reject source={} target={} skill={} reason=invalid_corpse",
          event.entityId, target, skill.skill);
      return true;
    }
    Corpse corpse = mCorpse.get(target);
    if (corpse == null || !corpse.usable || corpse.fading || hasCorpseNoSelect(target)) {
      log.info("[BARBARIAN_CORPSE] phase=reject source={} target={} skill={} reason=corpse_unusable",
          event.entityId, target, skill.skill);
      return true;
    }
    if (!markCorpseConsumed(
        target, function == 75, level, event.entityId, skill.Id)) {
      log.info("[BARBARIAN_CORPSE] phase=reject source={} target={} skill={} reason=reserve_failed",
          event.entityId, target, skill.skill);
      return true;
    }
    NativeRng rng = new NativeRng(gameSeed() ^ event.entityId * 0x45D9F3B ^ target * 31);
    int chance = function == 69
        ? BarbarianSkills.getFindPotionChance(skill, level)
        : function == 72 ? BarbarianSkills.getFindItemChance(skill, level) : 100;
    int roll = rng.nextInt(100);
    if (function == 75) {
      spawnGrimWard(event.entityId, target, skill, level);
      return true;
    }
    if (roll >= chance) {
      log.info("[BARBARIAN_CORPSE] phase=roll source={} target={} skill={} chance={} roll={} success=false",
          event.entityId, target, skill.skill, chance, roll);
      return true;
    }
    if (function == 69) spawnFindPotion(event.entityId, target, skill, level, rng);
    else spawnFindItem(event.entityId, target, skill, level, rng);
    return true;
  }

  private boolean hasCorpseNoSelect(int entityId) {
    return mUnitStates.has(entityId) && mUnitStates.get(entityId).stateList != null
        && mUnitStates.get(entityId).stateList.hasState(StateId.CORPSE_NOSELECT);
  }

  private boolean selectableCorpse(int entityId) {
    if (entityId < 0 || !mCorpse.has(entityId) || !mMonster.has(entityId)
        || !mAttributesWrapper.has(entityId)) return false;
    StateList states = mUnitStates.has(entityId)
        ? mUnitStates.get(entityId).stateList : null;
    return CorpseConsumption.selectable(
        mCorpse.get(entityId), mMonster.get(entityId),
        mAttributesWrapper.get(entityId).attrs, states);
  }

  private boolean reserveCorpse(
      int entityId, boolean hide, int level, int sourceEntityId, int skillId) {
    if (entityId < 0 || !mCorpse.has(entityId) || !mMonster.has(entityId)
        || !mAttributesWrapper.has(entityId)) return false;
    UnitStates unitStates = mUnitStates.has(entityId)
        ? mUnitStates.get(entityId) : mUnitStates.create(entityId).init(world, entityId);
    if (unitStates.stateList == null) unitStates.init(world, entityId);
    return CorpseConsumption.tryReserve(
        mCorpse.get(entityId), mMonster.get(entityId),
        mAttributesWrapper.get(entityId).attrs, unitStates.stateList,
        hide, level, sourceEntityId, skillId);
  }

  /** Native room gate used by Raise Skeleton/Mage (SrvSt15/SrvDo031). */
  private boolean isTownCorpse(int entityId) {
    if (!mMapWrapper.has(entityId)) return false;
    MapWrapper wrapper = mMapWrapper.get(entityId);
    return wrapper != null && wrapper.zone != null && wrapper.zone.isTown();
  }

  /** D2MOO SrvDo055: consume a corpse and apply its split physical/fire packet. */
  private void explodeNecromancerCorpse(
      SkillDoEvent event, Skills.Entry skill, int skillLevel) {
    int source = event.entityId;
    int corpseId = event.targetId;
    if (!NecromancerSkills.isCorpseExplosion(skill) || isTownCorpse(corpseId)
        || !mPosition.has(corpseId)
        || !reserveCorpse(corpseId, true, skillLevel, source, skill.Id)) {
      log.info("[NECRO_CORPSE_EXPLOSION] phase=reject source={} corpse={} reason=corpse_unusable",
          source, corpseId);
      return;
    }

    Attributes corpseAttrs = mAttributesWrapper.get(corpseId).attrs;
    int corpseMaxHp = nativeCorpseExplosionLife(corpseId, corpseAttrs);
    int[] percent = NecromancerSkills.getCorpseExplosionDamagePercent(skill, skillLevel);
    NativeRng rng = NativeRng.forUnit(
        gameSeed() ^ source * 31 ^ skill.Id * 131, corpseId);
    int rolledPercent = percent[0];
    if (percent[1] > percent[0]) rolledPercent += rng.nextInt(percent[1] - percent[0]);
    int total = Math.max(0, corpseMaxHp * rolledPercent / 100);
    int corpseLevel = Math.max(1, statInt(corpseAttrs, Stat.level));
    int sourceLevel = mAttributesWrapper.has(source)
        ? Math.max(1, statInt(mAttributesWrapper.get(source).attrs, Stat.level)) : 1;
    if (sourceLevel < corpseLevel) total = total * sourceLevel / corpseLevel;
    int elementalPercent = NecromancerSkills.getCorpseExplosionElementalPercent(
        skill, skillLevel);
    int fire = total * elementalPercent / 100;
    int physical = total - fire;
    int[] radii = NecromancerSkills.getCorpseExplosionRadii(skill, skillLevel);
    Vector2 origin = new Vector2(mPosition.get(corpseId).position);
    int hit = damageCorpseExplosion(
        source, origin, radii[0], radii[1], physical, fire);
    log.info("[NECRO_CORPSE_EXPLOSION] phase=explode source={} corpse={} skill={} level={} "
            + "corpseHp={} percent={}..{} roll={} total={} physical={} fire={} "
            + "innerRadius={} outerRadius={} hit={}",
        source, corpseId, skill.Id, skillLevel, corpseMaxHp,
        percent[0], percent[1], rolledPercent, total, physical, fire,
        radii[0], radii[1], hit);
  }

  private int nativeCorpseExplosionLife(int corpseId, Attributes fallback) {
    if (mMapWrapper.has(corpseId) && mMapWrapper.get(corpseId).map != null
        && mMonster.has(corpseId) && mMonster.get(corpseId).monstats != null) {
      int level = Math.max(1, statInt(fallback, Stat.level));
      int difficulty = combatDifficulty(corpseId, corpseId);
      MonsterStatsCalculator.MonsterStatsInit calculated =
          new MonsterStatsCalculator.MonsterStatsInit();
      if (MonsterStatsCalculator.calculateMonsterStatsByLevel(files(),
          mMonster.get(corpseId).monstats.hcIdx, 1, difficulty, level,
          (short) 1, calculated)
          && calculated.minHP > 0 && calculated.maxHP >= calculated.minHP) {
        return Math.max(1, (calculated.minHP + calculated.maxHP) / 2);
      }
    }
    return Math.max(1, Math.round(statFixed(fallback, Stat.maxhp)));
  }

  private int damageCorpseExplosion(
      int source, Vector2 origin, int physicalRadius, int outerRadius,
      int physicalDamage, int fireDamage) {
    IntBag candidates = world.getAspectSubscriptionManager()
        .get(Aspect.all(Position.class, AttributesWrapper.class)).getEntities();
    int hit = 0;
    for (int i = 0; i < candidates.size(); i++) {
      int target = candidates.get(i);
      if (target == source || mCorpse.has(target)
          || (!mPlayer.has(target) && !mMonster.has(target))
          || !isHostile(source, target) || !sameZone(source, target)
          || !mNativeUnitFlagsValid(target)) continue;
      float distance2 = origin.dst2(mPosition.get(target).position);
      if (distance2 > outerRadius * outerRadius) continue;
      Attributes targetAttrs = mAttributesWrapper.get(target).attrs;
      StatRef hp = targetAttrs != null
          ? targetAttrs.get(Stat.hitpoints, StatRef.obtain()) : null;
      if (hp == null || hp.asFixed() <= 0f) continue;
      StateList targetStates = mUnitStates.has(target)
          ? mUnitStates.get(target).stateList : null;
      int physical = distance2 <= physicalRadius * physicalRadius ? physicalDamage : 0;
      boolean sourcePlayer = mPlayer.has(source);
      boolean targetPlayer = mPlayer.has(target);
      CombatSystem.CombatResult physicalResult =
          combatSystemResolver.calculateFixedPhysicalDamage(
              targetAttrs, targetPlayer, sourcePlayer, physical, targetStates);
      CombatSystem.CombatResult fireResult =
          combatSystemResolver.calculateFixedElementalDamage(
              targetAttrs, targetPlayer, sourcePlayer, CombatSystem.DAMAGE_FIRE,
              fireDamage, 0, targetStates, nativeDifficultyContext(combatDifficulty(source, target)));
      int resolved = physicalResult.totalDamage + fireResult.totalDamage;
      if (resolved <= 0 && fireResult.absorbedLife <= 0) continue;
      DamageEvent damage = DamageEvent.obtain(source, target, resolved);
      damage.withElementalDamage(fireResult, 1f);
      damage.physicalDamage = physicalResult.physicalDamage;
      DamageSettlement.prepare(world, damage);
      float applied = Math.max(0f, damage.damage);
      DamageSettlement.commit(world, damage, true);
      if (hp.asFixed() <= 0f || (applied > 0f && hp.asFixed() < 1f)) {
        hp.set(0f);
        DamageSettlement.finishDeath(world, damage);
      }
      hit++;
    }
    return hit;
  }

  /** D2MOO SrvDo063: eight drifting, authoritative poison-cloud missiles. */
  private void spawnNecromancerPoisonExplosion(
      SkillDoEvent event, Skills.Entry skill, int skillLevel) {
    int source = event.entityId;
    int corpseId = event.targetId;
    Missiles.Entry cloudRow = skill != null && skill.srvmissilea != null
        ? files().Missiles.get(skill.srvmissilea) : null;
    if (!NecromancerSkills.isPoisonExplosion(skill) || cloudRow == null || factory == null
        || isTownCorpse(corpseId) || !mPosition.has(corpseId)
        || !reserveCorpse(corpseId, false, skillLevel, source, skill.Id)) {
      log.info("[NECRO_POISON_EXPLOSION] phase=reject source={} corpse={} reason={}",
          source, corpseId, cloudRow == null ? "missile_missing" : "corpse_unusable");
      return;
    }

    int[] poison = NecromancerSkills.getPoisonExplosionDamage(
        skill, skillLevel, name -> getBaseSkillLevel(source, name));
    Attributes sourceAttrs = mAttributesWrapper.has(source)
        ? mAttributesWrapper.get(source).attrs : null;
    int mastery = Math.max(0, statInt(sourceAttrs, Stat.passive_pois_mastery));
    poison[0] = saturatedScale(poison[0], 100 + mastery, 100);
    poison[1] = saturatedScale(poison[1], 100 + mastery, 100);
    int duration = NecromancerSkills.getPoisonExplosionDurationFrames(skill, skillLevel);
    int pierce = Math.max(0, statInt(sourceAttrs, Stat.item_pierce_pois)
        + statInt(sourceAttrs, Stat.passive_pois_pierce));
    Vector2 origin = new Vector2(mPosition.get(corpseId).position);
    int[] x = {0, 2, 2, 2, 0, -2, -2, -2};
    int[] y = {2, 2, 0, -2, -2, -2, 0, 2};
    int velocity = cloudRow.Param != null && cloudRow.Param.length > 0
        ? Math.max(0, cloudRow.Param[0]) : 0;
    int created = 0;
    for (int i = 0; i < x.length; i++) {
      Vector2 direction = new Vector2(x[i], y[i]).nor();
      int missileId = createMissile(
          cloudRow, direction, origin, source, null, skillLevel);
      if (missileId < 0 || !mMissile.has(missileId)) continue;
      Missile cloud = mMissile.get(missileId);
      cloud.skillId = skill.Id;
      cloud.damageLevel = skillLevel;
      cloud.fixedPoisonRate = true;
      cloud.poisonMinRateFixed = poison[0];
      cloud.poisonMaxRateFixed = poison[1];
      cloud.poisonDurationFrames = duration;
      cloud.poisonPiercePercent = pierce;
      cloud.poisonAttackerPlayer = mPlayer.has(source);
      cloud.persistent = true;
        // D2Game passes the eight even ring offsets as absolute target
        // coordinates with flags 0x17. The path uses that target only for
        // its initial direction; it does not clamp the cloud there.
        cloud.poisonCloudTarget.set(origin).add(x[i], y[i]);
        cloud.poisonCloudTraveling = true;
      cloud.remainingFrames = Math.max(1, cloudRow.Range);
      cloud.tickInterval = 1;
      cloud.pierceEnabled = true;
      cloud.pierceRemaining = -1;
      if (mVelocity.has(missileId)) {
          // MISSMODE_CreatePoisonCloudHitSubmissiles passes Param[0] << 7;
          // MISSILES_CreateMissileFromParams applies the native 75% factor
          // and fp16 direction quantization. Keep this identical to the
          // existing poison-cloud child path used by SrvHit02.
          int nativeVelocity = (Math.max(0, velocity) << 7) * 75 / 100;
          com.riiablo.engine.server.missile.NativePoisonMissileMotion.velocity(
              origin, cloud.poisonCloudTarget, nativeVelocity,
              mVelocity.get(missileId).velocity);
      }
      created++;
    }
    log.info("[NECRO_POISON_EXPLOSION] phase=cloud_create source={} corpse={} skill={} "
            + "level={} missile={} created={} velocity={} duration={} rawFixed={}..{} "
            + "mastery={} pierce={}",
        source, corpseId, skill.Id, skillLevel, cloudRow.Missile, created,
        velocity, duration, poison[0], poison[1], mastery, pierce);
  }

  private static int saturatedScale(int value, int numerator, int denominator) {
    if (value <= 0 || numerator <= 0 || denominator <= 0) return 0;
    long result = (long) value * numerator / denominator;
    return result >= Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) result;
  }

  private com.riiablo.engine.server.combat.NativeCombatContext nativeDifficultyContext(int difficulty) {
    return serverContext != null ? serverContext.combatContext(difficulty)
        : ServerGameplayContext.legacyCombatContext(difficulty);
  }

  private int combatDifficulty(int source, int target) {
    if (mMapWrapper.has(target) && mMapWrapper.get(target).map != null) {
      return mMapWrapper.get(target).map.getDifficulty();
    }
    if (mMapWrapper.has(source) && mMapWrapper.get(source).map != null) {
      return mMapWrapper.get(source).map.getDifficulty();
    }
    return map != null ? map.getDifficulty() : 0;
  }

  private boolean sameZone(int first, int second) {
    if (!mMapWrapper.has(first) || !mMapWrapper.has(second)) return true;
    MapWrapper a = mMapWrapper.get(first);
    MapWrapper b = mMapWrapper.get(second);
    return a == null || b == null || a.zone == null || b.zone == null || a.zone == b.zone;
  }

  /**
   * D2MOO SKILLS_SrvDo031_RaiseSkeleton_Mage.  The corpse is reserved before
   * spawning so two keyframes (or two necromancers) cannot consume it twice;
   * it is removed only after the pet was created successfully.  A failed
   * spawn rolls the reservation back, matching the native consumeable check.
   */
  private void raiseNecromancerSkeleton(SkillDoEvent event, Skills.Entry skill, int level) {
    final int source = event.entityId;
    final int corpseId = event.targetId;
    if (!mPlayer.has(source) || skill == null || corpseId < 0
        || !mMonster.has(corpseId) || !mCorpse.has(corpseId)
        || !mPosition.has(corpseId)) {
      log.info("[NECRO_SUMMON] phase=reject source={} corpse={} reason=invalid_target", source, corpseId);
      return;
    }
    Corpse corpse = mCorpse.get(corpseId);
    if (corpse == null || !corpse.usable || corpse.fading || hasCorpseNoSelect(corpseId)
        || isTownCorpse(corpseId)) {
      log.info("[NECRO_SUMMON] phase=reject source={} corpse={} reason=corpse_unusable", source, corpseId);
      return;
    }
    Monster dead = mMonster.get(corpseId);
    if (dead == null || dead.monstats == null || dead.monstats2 == null) {
      log.info("[NECRO_SUMMON] phase=reject source={} corpse={} reason=monster_data_missing", source, corpseId);
      return;
    }

    // Reserve atomically before invoking the factory.  The state is also
    // replicated, so a second client cannot race the same corpse.
    if (!markCorpseConsumed(corpseId, true, level, source, skill.Id)) {
      log.info("[NECRO_SUMMON] phase=reject source={} corpse={} reason=reserve_failed",
          source, corpseId);
      return;
    }
    String summonName = skill.summon;
    MonStats.Entry summon = resolveSummonMonster(summonName);
    if (summon == null) {
      corpse.usable = true;
      if (mUnitStates.has(corpseId) && mUnitStates.get(corpseId).stateList != null) {
        mUnitStates.get(corpseId).stateList.removeState(StateId.CORPSE_NOSELECT);
        mUnitStates.get(corpseId).stateList.removeState(StateId.CORPSE_NODRAW);
      }
      log.warn("[NECRO_SUMMON] phase=rollback source={} corpse={} reason=missing_summon row={}",
          source, corpseId, summonName);
      return;
    }
    String petType = PetType.canonical(skill.pettype);
    if (petType.isEmpty()) petType = inferSkeletonPetType(skill, summon);
    int petMax = Math.max(1, SkillFormula.evaluate(skill.petmax, skill, level,
        name -> getBaseSkillLevel(source, name)));
    Vector2 position = mPosition.get(corpseId).position;
    int petId = factory == null ? Engine.INVALID_ENTITY : factory.createSummonedPet(
        source, summon, petType, event.skillId, level, petMax, false, 0,
        position.x, position.y);
    if (petId == Engine.INVALID_ENTITY) {
      corpse.usable = true;
      if (mUnitStates.has(corpseId) && mUnitStates.get(corpseId).stateList != null) {
        mUnitStates.get(corpseId).stateList.removeState(StateId.CORPSE_NOSELECT);
        mUnitStates.get(corpseId).stateList.removeState(StateId.CORPSE_NODRAW);
      }
      log.warn("[NECRO_SUMMON] phase=rollback source={} corpse={} reason=create_failed", source, corpseId);
      return;
    }
    // SrvDo031 passes Skills.Summode to the native summon allocator.  The
    // factory establishes the pet's visual token, but the birth mode must be
    // owned by a sequence so NecroPet cannot start following/attacking while
    // the S1 emergence animation is still playing.
    int summonMode = hasText(skill.summode) ? files().MonMode.index(skill.summode)
        : Engine.Monster.MODE_NU;
    if (summonMode >= 0 && summonMode != Engine.Monster.MODE_NU && summonMode < 16)
      mSequence.create(petId).sequence((byte) summonMode, Engine.Monster.MODE_NU);
    applySummonSkillStats(source, petId, skill, level, true);
    applySummonResistance(source, petId);
    // Native SrvDo031 removes the consumed corpse unit from the room.
    mCorpse.remove(corpseId);
    world.delete(corpseId);
    log.info("[NECRO_SUMMON] phase=created source={} corpse={} pet={} summon={} petType={} level={} max={} position=({}, {})",
        source, corpseId, petId, summon.Id, petType, level, petMax, position.x, position.y);
  }

  private static String inferSkeletonPetType(Skills.Entry skill, MonStats.Entry summon) {
    String value = (skill.skill == null ? "" : skill.skill).toLowerCase(java.util.Locale.ROOT);
    String row = (summon.Id == null ? "" : summon.Id).toLowerCase(java.util.Locale.ROOT);
    return value.contains("mage") || row.contains("mage") ? "skeletonmage" : "skeleton";
  }

  /** Skills.txt summon names are symbolic and are not consistently cased in 1.10f. */
  private MonStats.Entry resolveSummonMonster(String summonName) {
    if (summonName == null || summonName.isEmpty()) return null;
    MonStats.Entry summon = files().monstats.get(summonName);
    if (summon == null) summon = files().monstats.get(
        summonName.toLowerCase(java.util.Locale.ROOT));
    if (summon != null) return summon;
    for (MonStats.Entry candidate : files().monstats) {
      if (candidate != null && candidate.Id != null
          && candidate.Id.equalsIgnoreCase(summonName)) return candidate;
    }
    return null;
  }

  /** Native txt compilation resolves symbolic skill references without preserving case. */
  private Skills.Entry resolveSkill(String skillName) {
    if (skillName == null || skillName.trim().isEmpty()
        || files() == null || files().skills == null) return null;
    String name = skillName.trim();
    Skills.Entry skill = files().skills.get(name);
    if (skill != null) return skill;
    for (Skills.Entry candidate : files().skills) {
      if (candidate != null && candidate.skill != null
          && candidate.skill.equalsIgnoreCase(name)) return candidate;
    }
    return null;
  }

  /** D2MOO SrvDo056 and SrvDo057. */
  private void spawnNecromancerGolem(SkillDoEvent event, Skills.Entry skill, int level,
      Vector2 caster, boolean iron) {
    if (!mPlayer.has(event.entityId) || skill == null || factory == null) return;
    com.riiablo.engine.server.component.Item ground = iron && mItem.has(event.targetId)
        ? mItem.get(event.targetId) : null;
    if (iron && !isValidIronGolemItem(event.targetId)) {
      log.info("[NECRO_IRON_GOLEM] phase=reject source={} item={} reason=item_eligibility",
          event.entityId, event.targetId);
      return;
    }
    if (ground != null) ground.skillReserved = true;
    MonStats.Entry summon = resolveSummonMonster(skill.summon);
    if (summon == null) {
      if (ground != null) ground.skillReserved = false;
      log.warn("[NECRO_GOLEM] phase=rollback source={} skill={} reason=missing_summon row={}",
          event.entityId, skill.skill, skill.summon);
      return;
    }
    String petType = PetType.canonical(skill.pettype);
    if (petType.isEmpty()) petType = "golem";
    int petMax = Math.max(1, SkillFormula.evaluate(skill.petmax, skill, level,
        name -> getBaseSkillLevel(event.entityId, name)));
    Vector2 target = iron
        ? new Vector2(mPosition.get(event.targetId).position)
        : resolveTargetPoint(event, caster, new Vector2());
    int petId = factory.createSummonedPet(event.entityId, summon, petType,
        event.skillId, level, petMax, false, 0, target.x, target.y);
    if (petId == Engine.INVALID_ENTITY) {
      if (ground != null) ground.skillReserved = false;
      log.warn("[NECRO_GOLEM] phase=rollback source={} skill={} reason=create_failed",
          event.entityId, skill.skill);
      return;
    }
    // SrvDo056/SrvDo057 pass the Golem row's Summode (S1). Hold the pet in
    // its emergence sequence before NecroPet receives ordinary AI control.
    int summonMode = hasText(skill.summode) ? files().MonMode.index(skill.summode)
        : Engine.Monster.MODE_NU;
    if (summonMode >= 0 && summonMode != Engine.Monster.MODE_NU && summonMode < 16)
      mSequence.create(petId).sequence((byte) summonMode, Engine.Monster.MODE_NU);
    applySummonSkillStats(event.entityId, petId, skill, level, true);
    applySummonResistance(event.entityId, petId);
    applySummonGrantedSkills(event.entityId, petId, skill, level);
    if (iron && ground != null) {
      if (mSummonedPet.has(petId)) mSummonedPet.get(petId).sourceItem = ground.item;
      applyIronGolemSourceItemStats(petId, ground.item);
      world.delete(event.targetId);
    }
    log.info("[NECRO_{}GOLEM] phase=created source={} pet={} summon={} petType={} level={} max={} item={} position=({}, {})",
        iron ? "IRON_" : "", event.entityId, petId, summon.Id, petType, level,
        petMax, iron ? event.targetId : Engine.INVALID_ENTITY, target.x, target.y);
  }

  /** D2GAME_SetSummonPassiveStats: install SumSkill/SumSkCalc entries. */
  private void applySummonGrantedSkills(int source, int petId, Skills.Entry summonSkill,
      int summonLevel) {
    if (summonSkill == null || summonSkill.sumskill == null || summonSkill.sumskcalc == null
        || !mUnitStates.has(petId)) return;
    int count = Math.min(summonSkill.sumskill.length, summonSkill.sumskcalc.length);
    for (int i = 0; i < count; i++) {
      String name = summonSkill.sumskill[i];
      if (name == null || name.isEmpty()) continue;
      Skills.Entry granted = resolveSkill(name);
      if (granted == null) continue;
      int grantedLevel = SkillFormula.evaluate(summonSkill.sumskcalc[i], summonSkill,
          summonLevel, skill -> getBaseSkillLevel(source, skill));
      if (grantedLevel <= 0) continue;
      if (granted.passive && AmazonSkills.getPassiveStateId(granted) != StateId.NONE) {
        UnitStates holder = mUnitStates.get(petId);
        if (holder.stateList == null) holder.init(world, petId);
        AmazonSkills.applyPassiveState(holder.stateList, granted, grantedLevel, petId);
        continue;
      }
      int stateId = stateId(granted.aurastate);
      if (stateId == StateId.NONE) continue;
      UnitStates states = mUnitStates.get(petId);
      if (states.stateList == null) states.init(world, petId);
      UnitState aura = states.stateList.addStateLayer(
          stateId, 0, grantedLevel, petId, granted.Id);
      if (aura != null) {
        aura.periodicDelayFrames = Math.max(1,
            SkillFormula.evaluate(granted.perdelay, granted, grantedLevel));
        aura.periodicCountdownFrames = 0;
        aura.needsSync = true;
      }
      log.info("[SUMMON_SKILL] owner={} pet={} sourceSkill={} granted={} level={} state={} delay={}",
          source, petId, summonSkill.skill, granted.skill, grantedLevel,
          StateId.getName(stateId), aura != null ? aura.periodicDelayFrames : 0);
    }
  }

  /** Native SrvDo057 equips the consumed metal item on the Iron Golem. */
  private void applyIronGolemSourceItemStats(int petId, Item item) {
    if (item == null || item.attrs == null || !mAttributesWrapper.has(petId)) return;
    Attributes pet = mAttributesWrapper.get(petId).attrs;
    if (pet == null || item.type == null) return;
    com.riiablo.attributes.AttributesUpdater updater =
        new com.riiablo.attributes.AttributesUpdater();
    item.aggFlags |= com.riiablo.attributes.StatListFlags.FLAG_MAGIC
        | com.riiablo.attributes.StatListFlags.FLAG_RUNE;
    item.update(updater, pet, null, new com.badlogic.gdx.utils.IntIntMap());
    updater.update(pet, null).add(item.attrs.remaining()).apply();
    copyIronGolemBaseStat(pet, item, Stat.armorclass);
    copyIronGolemBaseStat(pet, item, Stat.mindamage);
    copyIronGolemBaseStat(pet, item, Stat.maxdamage);
    log.info("[NECRO_IRON_GOLEM] phase=item_stats pet={} item={} code={} stats={}",
        petId, item.id, item.code, item.attrs.remaining().size());
  }

  private static void copyIronGolemBaseStat(Attributes pet, Item item, short stat) {
    StatRef value = item.attrs.get(stat, StatRef.obtain());
    if (value != null) pet.aggregate().add(value);
  }

  /** D2MOO SrvDo058: revive the original monster entity and move it to the owner's pet list. */
  private void reviveNecromancerMonster(SkillDoEvent event, Skills.Entry skill, int level) {
    int corpseId = event.targetId;
    if (!mPlayer.has(event.entityId) || !isReviveableMonster(corpseId)
        || !mCorpse.has(corpseId) || !selectableCorpse(corpseId)
        || hasCorpseNoSelect(corpseId) || isTownCorpse(corpseId)
        || factory == null) {
      log.info("[NECRO_REVIVE] phase=reject source={} corpse={} reason=corpse_eligibility",
          event.entityId, corpseId);
      return;
    }
    // ServerEntityFactory reserves Corpse.usable before restoring any state,
    // making the in-place conversion idempotent within this fixed tick.
    if (!factory.reviveMonster(corpseId, event.entityId)) {
      log.warn("[NECRO_REVIVE] phase=rollback source={} corpse={} reason=restore_failed",
          event.entityId, corpseId);
      return;
    }
    String petType = PetType.canonical(skill.pettype);
    if (petType.isEmpty()) petType = "revive";
    int petMax = Math.max(1, SkillFormula.evaluate(skill.petmax, skill, level,
        name -> getBaseSkillLevel(event.entityId, name)));
    int duration = Math.max(0, SkillFormula.evaluate(skill.calc2, skill, level,
        name -> getBaseSkillLevel(event.entityId, name)));
    SummonedPet pet = mSummonedPet.has(corpseId)
        ? mSummonedPet.get(corpseId) : mSummonedPet.create(corpseId);
    pet.bindNativeTargetNode(NativeTargetNodes.get(world, corpseId))
        .set(event.entityId, petType, event.skillId, level, false, duration);
    if (mNativeUnitFlags.has(corpseId)) {
      mNativeUnitFlags.get(corpseId).reset()
          .set(NativeUnitFlags.PLAYER_SUMMON | NativeUnitFlags.IS_REVIVE);
    }
    if (mUnitStates.has(corpseId)) {
      UnitStates states = mUnitStates.get(corpseId);
      if (states.stateList == null) states.init(world, corpseId);
      UnitState revive = states.stateList.addState(StateId.REVIVE, duration, level, event.entityId);
      if (revive != null) {
        revive.skillId = event.skillId;
        revive.needsSync = true;
      }
    }
    // CltDoFunc is empty for Revive, but the retail client still creates the
    // 25-frame Revive.dcc burst at the corpse.  Publish it as an authoritative
    // presentation-only missile so local and network clients share one clock
    // and never create a duplicate client-only effect.
    Missiles.Entry reviveVisual = files().Missiles.get("revivemedium");
    if (reviveVisual != null && mPosition.has(corpseId)) {
      int visual = factory.createMissile(reviveVisual, Vector2.X,
          new Vector2(mPosition.get(corpseId).position), event.entityId, level);
      if (visual >= 0 && mMissile.has(visual)) {
        mMissile.get(visual).presentationOnly = true;
      }
    }
    scaleReviveToOwnerLevel(event.entityId, corpseId);
    applySummonSkillStats(event.entityId, corpseId, skill, level, false);
    enforcePetMaximum(event.entityId, corpseId, petType, petMax);
    log.info("[NECRO_REVIVE] phase=created source={} pet={} monster={} petType={} level={} max={} duration={}",
        event.entityId, corpseId,
        mMonster.get(corpseId).monstats != null ? mMonster.get(corpseId).monstats.Id : "unknown",
        petType, level, petMax, duration);
  }

  private boolean isReviveableMonster(int entityId) {
    if (entityId < 0 || !mMonster.has(entityId)) return false;
    Monster monster = mMonster.get(entityId);
    return monster != null && monster.monstats2 != null && monster.monstats2.revive;
  }

  private boolean isValidIronGolemItem(int entityId) {
    if (entityId < 0 || !mItem.has(entityId) || !mPosition.has(entityId)) return false;
    com.riiablo.engine.server.component.Item ground = mItem.get(entityId);
    Item item = ground != null ? ground.item : null;
    return ground != null && !ground.skillReserved && item != null
        && item.location == com.riiablo.item.Location.GROUND && item.isIdentified()
        && item.base != null && (item.base.bitfield1 & 2) != 0;
  }

  private void scaleReviveToOwnerLevel(int ownerId, int petId) {
    if (!mAttributesWrapper.has(ownerId) || !mAttributesWrapper.has(petId)) return;
    Attributes owner = mAttributesWrapper.get(ownerId).attrs;
    Attributes pet = mAttributesWrapper.get(petId).attrs;
    int ownerLevel = Math.max(1, statInt(owner, Stat.level));
    int petLevel = Math.max(1, statInt(pet, Stat.level));
    if (ownerLevel >= petLevel) return;
    float maxHp = Math.max(1f, statFixed(pet, Stat.maxhp));
    float scaled = Math.max(1f, maxHp * ownerLevel / petLevel);
    pet.base().put(Stat.level, ownerLevel);
    pet.base().put(Stat.maxhp, scaled);
    pet.base().put(Stat.hitpoints, scaled);
    pet.reset();
  }

  private void enforcePetMaximum(int ownerId, int newestId, String petType, int maximum) {
    IntBag pets = world.getAspectSubscriptionManager().get(Aspect.all(SummonedPet.class)).getEntities();
    int excess = 0;
    for (int i = 0; i < pets.size(); i++) {
      int id = pets.get(i);
      SummonedPet pet = mSummonedPet.get(id);
      if (pet != null && !pet.unsummonPending && pet.ownerId == ownerId
          && PetType.sameNativeType(petType, pet.petType)) excess++;
    }
    excess -= Math.max(1, maximum);
    SummonedPetSystem petSystem = world.getSystem(SummonedPetSystem.class);
    while (excess > 0) {
      int oldest = Engine.INVALID_ENTITY;
      long oldestOrder = Long.MAX_VALUE;
      for (int i = 0; i < pets.size(); i++) {
        int id = pets.get(i);
        SummonedPet pet = mSummonedPet.get(id);
        if (id == newestId || pet == null || pet.unsummonPending || pet.ownerId != ownerId
            || !PetType.sameNativeType(petType, pet.petType)) continue;
        if (pet.spawnOrder < oldestOrder) {
          oldest = id;
          oldestOrder = pet.spawnOrder;
        }
      }
      if (oldest == Engine.INVALID_ENTITY) break;
      if (petSystem == null || !petSystem.beginUnsummon(oldest, "quota_replaced")) {
        world.delete(oldest);
      }
      excess--;
      log.info("[SUMMON_PET] phase=replace owner={} petType={} oldEntity={} newEntity={} "
              + "spawnOrder={}", ownerId, petType, oldest, newestId, oldestOrder);
    }
  }

  /** D2GAME_SKILLS_SetSummonBaseStats: add the level row, never scale it again. */
  private void applySummonBaseStats(int source, int petId, int petLevel, int skillLevel) {
    if (!mAttributesWrapper.has(petId)) return;
    Attributes attrs = mAttributesWrapper.get(petId).attrs;
    if (attrs == null) return;
    if (petLevel <= 0) {
      Attributes owner = mAttributesWrapper.has(source)
          ? mAttributesWrapper.get(source).attrs : null;
      petLevel = summonBaseLevel(statInt(owner, Stat.level), skillLevel);
    }
    attrs.base().put(Stat.level, petLevel);
    if (files().MonLvl == null || files().MonLvl.size() == 0) return;
    com.riiablo.codec.excel.MonLvl.Entry row = files().MonLvl.get(
        Math.min(petLevel, files().MonLvl.size() - 1));
    if (row == null) return;
    int difficulty = Math.max(0, Math.min(2, combatDifficulty(source, source)));
    boolean expansion = nativeDifficultyContext(difficulty).expansion();
    int[] armor = expansion ? row.LAC : row.AC;
    int[] toHit = expansion ? row.LTH : row.TH;
    if (armor != null && difficulty < armor.length) attrs.base().add(Stat.armorclass, armor[difficulty]);
    if (toHit != null && difficulty < toHit.length) addSummonStat(petId, attrs, Stat.tohit, toHit[difficulty]);
  }

  private int evaluateSummonFormula(int source, String expression, Skills.Entry skill, int level) {
    Attributes owner = mAttributesWrapper.has(source) ? mAttributesWrapper.get(source).attrs : null;
    StateList states = stateList(source);
    return SkillFormula.evaluate(expression, skill, level,
        name -> getBaseSkillLevel(source, name), name -> files().skills.get(name),
        statInt(owner, Stat.level), name -> {
          short stat = Stat.index(name);
          return stat < 0 ? 0 : statInt(owner, stat)
              + (states == null ? 0 : states.getTotalStatContribution(stat));
        }, name -> {
          Skills.Entry referenced = files().skills.get(name);
          if (referenced == null || !mPlayer.has(source) || mPlayer.get(source).data == null) return 0;
          int ownedLevel = mPlayer.get(source).data.getSkill(referenced.Id);
          return ownedLevel <= 0 ? 0 : Math.max(0, ownedLevel
              + (states == null ? 0 : states.getTotalSkillModifier()));
        });
  }

  private void equipSummon(int source, int petId, MonStats.Entry summon,
      int skillLevel, int itemLevel) {
    if (summon == null || !mAttributesWrapper.has(petId)) return;
    if (itemLevel <= 0) {
      Attributes owner = mAttributesWrapper.has(source) ? mAttributesWrapper.get(source).attrs : null;
      itemLevel = Math.max(1, Math.min(3 * skillLevel, statInt(owner, Stat.level)));
    }
    ItemGenerator generator = itemGenerator != null ? itemGenerator : new ItemGenerator(files());
    ItemData ownerItems = mPlayer.has(source) && mPlayer.get(source).data != null
        ? mPlayer.get(source).data.getItems() : null;
    java.util.List<Item> equipment = com.riiablo.engine.server.skill.SummonEquipment.generate(
        files(), generator, summon.Id, skillLevel, itemLevel,
        combatDifficulty(source, source), ownerItems,
        NativeUnitRandom.unit(world, gameSeed(), petId));
    AttributesWrapper wrapper = mAttributesWrapper.get(petId);
    Attributes previous = wrapper.attrs;
    Attributes equipped = com.riiablo.engine.server.skill.SummonEquipment.apply(previous, equipment);
    if (previous != null && equipped != null && mMonster.has(petId)) {
      Monster monster = mMonster.get(petId);
      monster.attack2MinDamage += statInt(equipped, Stat.mindamage) - statInt(previous, Stat.mindamage);
      monster.attack2MaxDamage += statInt(equipped, Stat.maxdamage) - statInt(previous, Stat.maxdamage);
      monster.attack2ToHit += statInt(equipped, Stat.tohit) - statInt(previous, Stat.tohit);
    }
    wrapper.attrs = equipped;
  }

  /** A2 is stored separately from the ordinary attribute snapshot. Native
   * summon stat lists contribute to both modes, including SkillDamage. */
  private void addSummonStat(int petId, Attributes attrs, short stat, int value) {
    attrs.base().add(stat, value);
    if (!mMonster.has(petId)) return;
    Monster monster = mMonster.get(petId);
    if (stat == Stat.mindamage) monster.attack2MinDamage += value;
    else if (stat == Stat.maxdamage) monster.attack2MaxDamage += value;
    else if (stat == Stat.tohit) monster.attack2ToHit += value;
  }

  /** Applies the native summon row's passive stat list to the new pet. */
  private void applySummonSkillStats(int source, int petId, Skills.Entry skill, int level,
      boolean setBaseLevel) {
    if (!mAttributesWrapper.has(petId) || skill == null) return;
    Attributes attrs = mAttributesWrapper.get(petId).attrs;
    if (attrs == null) return;
    if (setBaseLevel) {
      applySummonBaseStats(source, petId, 0, level);
    }
    if (skill.passivestat != null && skill.passivecalc != null) {
      for (int i = 0; i < skill.passivestat.length && i < skill.passivecalc.length; i++) {
        String name = skill.passivestat[i];
        if (name == null || name.isEmpty()) continue;
        short stat = Stat.index(name);
        if (stat < 0) continue;
        int value = evaluateSummonFormula(source, skill.passivecalc[i], skill, level);
        if (value != 0) addSummonStat(petId, attrs, stat, value);
      }
    }
    // D2MOO posts the summon aura stat-list after passive stats.  Keeping the
    // values on the pet's base aggregate makes the same snapshot visible to
    // combat, missile and remote clients instead of using hard-coded golem
    // bonuses in AI code.
    if (skill.aurastat != null && skill.aurastatcalc != null) {
      for (int i = 0; i < skill.aurastat.length && i < skill.aurastatcalc.length; i++) {
        String name = skill.aurastat[i];
        if (name == null || name.isEmpty()) continue;
        short stat = Stat.index(name);
        if (stat < 0) continue;
        int value = evaluateSummonFormula(source, skill.aurastatcalc[i], skill, level);
        if (value != 0) addSummonStat(petId, attrs, stat, value);
      }
    }
    if (skill.aurastate != null && !skill.aurastate.isEmpty() && mUnitStates.has(petId)) {
      int stateId = stateId(skill.aurastate);
      if (stateId != StateId.NONE) {
        UnitStates unitStates = mUnitStates.get(petId);
        if (unitStates.stateList == null) unitStates.init(world, petId);
        UnitState aura = unitStates.stateList.addStateLayer(stateId, 0, level, source, skill.Id);
        if (aura != null) aura.needsSync = true;
      }
    }
    float maxHp = Math.max(1f, statFixed(attrs, Stat.maxhp));
    int hpPercent = evaluateSummonFormula(source, skill.calc1, skill, level);
    float adjustedHp = Math.max(1f, maxHp * (100f + hpPercent) / 100f);
    attrs.base().put(Stat.maxhp, adjustedHp);
    attrs.base().put(Stat.hitpoints, adjustedHp);
    attrs.reset();
  }

  private static int stateId(String name) {
    if (name == null) return StateId.NONE;
    switch (name.trim().toLowerCase(java.util.Locale.ROOT)) {
      case "holyfire": return StateId.HOLYFIRE;
      case "thorns": return StateId.THORNS;
      case "cloak_of_shadows": return StateId.CLOAK_OF_SHADOWS;
      case "cloaked": return StateId.CLOAKED;
      default: return StateId.NONE;
    }
  }

  /** D2GAME_SetSummonResistance_6FD0C2E0, with absorb guards. */
  private void applySummonResistance(int source, int petId) {
    if (!mAttributesWrapper.has(source) || !mAttributesWrapper.has(petId)) return;
    Attributes owner = mAttributesWrapper.get(source).attrs;
    Attributes pet = mAttributesWrapper.get(petId).attrs;
    int resist = statInt(owner, Stat.passive_summon_resist);
    if (mUnitStates.has(source) && mUnitStates.get(source).stateList != null) {
      resist += mUnitStates.get(source).stateList.getTotalStatContribution(Stat.passive_summon_resist);
    }
    if (resist == 0 || pet == null) return;
    if (statInt(pet, Stat.item_absorbfire_percent) <= 0) pet.base().add(Stat.fireresist, resist);
    if (statInt(pet, Stat.item_absorblight_percent) <= 0) pet.base().add(Stat.lightresist, resist);
    if (statInt(pet, Stat.item_absorbcold_percent) <= 0) pet.base().add(Stat.coldresist, resist);
    pet.base().add(Stat.poisonresist, resist);
    pet.reset();
  }

  private boolean markCorpseConsumed(
      int entityId, boolean hide, int level, int sourceEntityId, int skillId) {
    boolean reserved = reserveCorpse(
        entityId, hide, level, sourceEntityId, skillId);
    if (reserved) {
      log.debug("[CORPSE_SKILL] phase=consume entity={} source={} skill={} hide={}",
          entityId, sourceEntityId, skillId, hide);
    }
    return reserved;
  }

  private void spawnFindPotion(int source, int corpseId, Skills.Entry skill, int level, NativeRng rng) {
    if (factory == null || itemGenerator == null) return;
    String[] health = {"hp2", "hp3", "hp3", "hp4", "hp4", "hp4", "hp5", "hp5", "hp5", "hp5", "hp5", "hp5", "hp5", "hp5", "hp5"};
    String[] mana = {"mp2", "mp3", "mp3", "mp4", "mp4", "mp4", "mp5", "mp5", "mp5", "mp5", "mp5", "mp5", "mp5", "mp5", "mp5"};
    String[] rejuv = {"rvs", "rvs", "rvs", "rvl", "rvl", "rvl", "rvl", "rvl", "rvl", "rvl", "rvl", "rvl", "rvl", "rvl", "rvl"};
    int index = potionTableIndex(source, corpseId);
    int bucket = rng.nextInt(100);
    int manaChance = skill.Param != null && skill.Param.length > 2 ? skill.Param[2] : 60;
    int rejuvChance = skill.Param != null && skill.Param.length > 3 ? skill.Param[3] : 30;
    String code = bucket < manaChance ? mana[index]
        : bucket < manaChance + rejuvChance ? rejuv[index] : health[index];
    createCorpseDrop(source, corpseId, code, Quality.NORMAL, level, rng);
    log.info("[BARBARIAN_FIND_POTION] source={} corpse={} code={} tableIndex={}", source, corpseId, code, index);
  }

  private int potionTableIndex(int source, int corpseId) {
    if (!mMapWrapper.has(corpseId) || mMapWrapper.get(corpseId).zone == null
        || mMapWrapper.get(corpseId).zone.level == null) return 0;
    int act = Math.max(0, Math.min(4, mMapWrapper.get(corpseId).zone.level.Act));
    int difficulty = mPlayer.has(source) && mPlayer.get(source).data != null
        ? Math.max(0, Math.min(2, mPlayer.get(source).data.diff)) : 0;
    return act + difficulty * 5;
  }

  private void spawnFindItem(int source, int corpseId, Skills.Entry skill, int level, NativeRng rng) {
    if (factory == null || itemGenerator == null || !mMonster.has(corpseId)) return;
    Monster monster = mMonster.get(corpseId);
    String tc = monster.monstats != null && monster.monstats.TreasureClass1 != null
        ? monster.monstats.TreasureClass1[Math.max(0, Math.min(2,
            mPlayer.get(source).data != null ? mPlayer.get(source).data.diff : 0))] : null;
    if (tc == null || tc.isEmpty()) return;
    LootManager.LootConfig config = new LootManager.LootConfig();
    config.treasureClass = tc;
    StatRef monsterLevel = mAttributesWrapper.has(corpseId)
        ? mAttributesWrapper.get(corpseId).attrs.get(Stat.level, StatRef.obtain()) : null;
    config.monsterLevel = monsterLevel != null ? Math.max(1, monsterLevel.asInt()) : 1;
    config.areaLevel = config.monsterLevel;
    config.difficulty = Math.max(0, Math.min(2,
        mPlayer.get(source).data != null ? mPlayer.get(source).data.diff : 0));
    config.playerCount = 1;
    config.rngSeed = rng.nextInt(Integer.MAX_VALUE);
    if (mAttributesWrapper.has(source)) {
      barbarianLoot.applyPlayerBonuses(mAttributesWrapper.get(source).attrs, config);
    }
    LootManager.LootResult result = barbarianLoot.calculateLoot(config);
    for (int i = 0; i < result.getItemCount(); i++) {
      Quality quality = Quality.valueOf(result.itemQualities.get(i));
      createCorpseDrop(source, corpseId, result.itemCodes.get(i),
          quality != null ? quality : Quality.NORMAL, result.itemLevels.get(i), rng);
    }
    if (result.goldAmount > 0) createCorpseGold(source, corpseId, result.goldAmount, rng);
    log.info("[BARBARIAN_FIND_ITEM] source={} corpse={} tc={} drops={} gold={}",
        source, corpseId, tc, result.getItemCount(), result.goldAmount);
  }

  private void spawnGrimWard(int source, int corpseId, Skills.Entry skill, int level) {
    if (factory == null || !mPosition.has(corpseId)) return;
    String missileName = skill.srvmissilea;
    if (mMonster.has(corpseId) && mMonster.get(corpseId).monstats2 != null) {
      if (mMonster.get(corpseId).monstats2.large && hasText(skill.srvmissilec)) {
        missileName = skill.srvmissilec;
      } else if (mMonster.get(corpseId).monstats2.small && hasText(skill.srvmissileb)) {
        missileName = skill.srvmissileb;
      }
    }
    Missiles.Entry missile = missileName == null ? null : files().Missiles.get(missileName);
    if (missile == null) return;
    int id = createMissile(missile, new Vector2(1, 0), mPosition.get(corpseId).position,
        source, null, level);
    if (id >= 0 && mMissile.has(id)) {
      Missile ward = mMissile.get(id);
      ward.skillId = skill.Id;
      ward.damageLevel = Math.max(1, level);
    }
    log.info("[BARBARIAN_GRIM_WARD] source={} corpse={} missile={} entity={}", source, corpseId, missileName, id);
  }

  private void createCorpseDrop(int source, int corpseId, String code, Quality quality,
      int level, NativeRng rng) {
    try {
      com.riiablo.item.Item item = itemGenerator.generateLootItem(code, Math.max(1, level), quality,
          rng.nextInt(Integer.MAX_VALUE), mPlayer.get(source).data != null ? mPlayer.get(source).data.diff : 0);
      Vector2 dropPosition = findFreeGroundDropPosition(corpseId,
          mPosition.get(corpseId).position);
      int id = factory.createItem(item, dropPosition.x, dropPosition.y);
      if (id >= 0) {
        item.id = id;
        GroundDropOwnership.register(id, source, (short) -1, 10_000L, 10_000L, false);
      }
    } catch (Throwable t) {
      log.error("[BARBARIAN_CORPSE] drop failed source={} corpse={} code={}", source, corpseId, code, t);
    }
  }

  private void createCorpseGold(int source, int corpseId, int amount, NativeRng rng) {
    try {
      com.riiablo.item.Item gold = itemGenerator.generate("gld");
      gold.quality = Quality.NORMAL;
      gold.flags |= com.riiablo.item.Item.ITEMFLAG_IDENTIFIED;
      gold.attrs.base().put(Stat.quantity, amount);
      Vector2 dropPosition = findFreeGroundDropPosition(corpseId,
          mPosition.get(corpseId).position);
      int id = factory.createItem(gold, dropPosition.x, dropPosition.y);
      if (id >= 0) {
        gold.id = id;
        GroundDropOwnership.register(id, source, -1, 10_000L, 10_000L, true);
      }
    } catch (Throwable t) {
      log.error("[BARBARIAN_FIND_ITEM] gold drop failed source={} corpse={} amount={}",
          source, corpseId, amount, t);
    }
  }

  private void spawnDoubleThrow(SkillDoEvent event, Skills.Entry skill) {
    com.riiablo.engine.server.component.Sequence sequence = mSequence.get(event.entityId);
    Player player = mPlayer.get(event.entityId);
    if (sequence == null || !sequence.doubleThrow || player == null || player.data == null) return;
    boolean left = (sequence.doubleSwingCursor >>> 8) >= AnimStepper.DOUBLE_THROW_SECOND_HIT;
    ItemData items = player.data.getItems();
    Item weapon = items.getEquippedThrowableWeapon(left ? BodyLoc.LARM : BodyLoc.RARM);
    if (!hasQuantity(weapon) || !(weapon.base instanceof com.riiablo.codec.excel.Weapons.Entry)) return;
    int type = ((com.riiablo.codec.excel.Weapons.Entry) weapon.base).missiletype;
    Missiles.Entry row = type > 0 ? files().Missiles.get(type) : null;
    if (row == null || !mAttributesWrapper.has(event.entityId)) return;
    int level = Math.max(1, getSkillLevel(event.entityId, skill.Id));
    Vector2 origin = mPosition.get(event.entityId).position;
    Vector2 direction = resolveTargetPoint(event, origin, new Vector2()).sub(origin);
    if (direction.isZero()) direction.set(Vector2.X);
    int id = createMissile(row, direction.nor(), origin, event.entityId, null, level);
    if (id < 0 || !mMissile.has(id)) return;
    Missile projectile = mMissile.get(id);
    Attributes owner = mAttributesWrapper.get(event.entityId).attrs;
    com.riiablo.engine.server.combat.WeaponAttackSource source =
        new com.riiablo.engine.server.combat.WeaponAttackSource(owner, items, weapon, false, true);
    MissileDamageResolver.initializeOrdinaryWeapon(files(), projectile, owner, source,
        stateList(event.entityId), level, true, NativeUnitRandom.unit(world, gameSeed(), event.entityId));
    int toHit = skill.ToHit + (level - 1) * skill.LevToHit;
    int damage = SkillFormula.evaluate(skill.calc1, skill, level,
        name -> getBaseSkillLevel(event.entityId, name));
    if (projectile.damage != null) {
      projectile.damage.base().add(Stat.tohit, toHit);
      projectile.damage.reset();
    }
    if (projectile.nativePhysical != null) {
      projectile.nativePhysical = projectile.nativePhysical.withAdditionalDamagePercent(damage);
    }
    projectile.skillId = skill.Id;
    projectile.damageLevel = level;
    int remaining = weapon.attrs.base().get(Stat.quantity).asInt() - 1;
    weapon.attrs.base().put(Stat.quantity, remaining);
    StatRef aggregate = weapon.attrs.aggregate().get(Stat.quantity);
    if (aggregate != null) aggregate.set(remaining);
  }

  private String resolveThrowableMissile(int entityId, int skillId, Skills.Entry skill) {
    if (skillId != SkillCodes.throw_ && skillId != SkillCodes.left_hand_throw
        && skill.srvdofunc != 3 && skill.srvdofunc != 5) {
      return null;
    }
    if (!mPlayer.has(entityId)) return null;
    Player player = mPlayer.get(entityId);
    if (player.data == null || player.data.getItems() == null) return null;
    Item weapon = player.data.getItems().getEquippedThrowableWeapon();
    if (weapon == null || !hasText(weapon.code)) return null;

    // Item codes (for example "jav") are not necessarily Missiles.txt row
    // names.  Use the same native-data candidates as the presentation path,
    // but only return a name that actually resolves on the authoritative
    // server.  Returning the raw item code made Throw consume quantity while
    // silently failing to create a missile.
    String[] candidates = {
        weapon.code,
        weapon.code + "s",
        "electric" + weapon.code,
        "electric " + weapon.code,
        "throwing" + weapon.code,
        weapon.code + "throw",
        "javelin",
        "javelins"
    };
    for (String candidate : candidates) {
      Missiles.Entry missile = files().Missiles.get(candidate);
      if (missile != null) return missile.Missile;
    }
    log.warn("[THROW_ATTACK] phase=missile_resolve_failed entity={} skill={} weaponCode={}",
        entityId, skillId, weapon.code);
    return null;
  }

  /** Native normal Attack uses the equipped bow's ammunition missile. */
  private String resolveNormalAttackMissile(int entityId, int skillId) {
    if (skillId != SkillCodes.attack || !mPlayer.has(entityId)) return null;
    Player player = mPlayer.get(entityId);
    if (player.data == null || player.data.getItems() == null) return null;
    Item weapon = player.data.getItems().getEquipped(BodyLoc.RARM);
    if (weapon == null) weapon = player.data.getItems().getEquipped(BodyLoc.LARM);
    if (weapon == null || weapon.type == null) return null;
    String name = weapon.type.is(Type.BOW) ? "arrow"
        : weapon.type.is(Type.XBOW) ? "bolt" : null;
    return name != null && files().Missiles.get(name) != null ? name : null;
  }

  private boolean isPlayerRangedNormalAttack(int entityId, int skillId) {
    if (skillId != SkillCodes.attack || !mPlayer.has(entityId)) return false;
    Player player = mPlayer.get(entityId);
    return player.data != null && player.data.getItems() != null
        && player.data.getItems().getEquippedRangedWeapon() != null;
  }

  static boolean isAmazonBowSkill(Skills.Entry skill) {
    return NativeSkillResolver.isAmazonBowSkill(skill);
  }

  static boolean requiresRangedAmmo(Skills.Entry skill, Item weapon) {
    return NativeSkillResolver.requiresRangedAmmo(skill, weapon);
  }

  static boolean hasQuantity(Item item) {
    if (item == null || item.attrs == null) return false;
    StatRef quantity = item.attrs.base().get(Stat.quantity, StatRef.obtain());
    return quantity != null && quantity.asInt() > 0;
  }

  static boolean consumeRangedAmmo(ItemData items, Item weapon) {
    if (items == null || weapon == null) return false;
    Item ammo = items.getEquippedAmmo(weapon);
    if (!hasQuantity(ammo)) return false;
    StatRef quantity = ammo.attrs.base().get(Stat.quantity);
    int before = quantity.asInt();
    quantity.sub(1);
    // Aggregate is normally rebuilt by ItemData, but quantity is not an
    // equipped combat modifier. Keep the item's display/save lists aligned
    // without rebuilding the character's derived attributes every shot.
    StatRef aggregate = ammo.attrs.aggregate().get(Stat.quantity);
    if (aggregate != null) aggregate.set(before - 1);
    boolean depleted = before == 1 && (ammo.type != null
        && (ammo.type.is(com.riiablo.item.Type.BOWQ)
            || ammo.type.is(com.riiablo.item.Type.XBOQ))
        || "aqv".equalsIgnoreCase(ammo.code) || "cqv".equalsIgnoreCase(ammo.code));
    // D2MOO's sub_6FD11340 leaves a zero-quantity stack in the inventory and
    // lets sub_6FC51310 schedule STAT_ITEM_REPLENISH_QUANTITY recovery.  Keep
    // that native behavior for replenishing quivers; ordinary quivers retain
    // riiablo's existing remove-on-depletion behavior.
    StatRef replenishRate = ammo.attrs.base().get(Stat.item_replenish_quantity);
    boolean replenishes = replenishRate != null && replenishRate.asInt() > 0;
    if (depleted && !replenishes) items.removeOwnedItem(ammo);
    log.info("[RANGED_AMMO] phase=consume weapon={} ammo={} itemId={} before={} after={}",
        weapon.code, ammo.code, ammo.id, before, before - 1);
    return true;
  }

  private Vector2 findFreeGroundDropPosition(int originEntityId, Vector2 origin) {
    Set<Long> occupied = new HashSet<>();
    MapWrapper originMap = mMapWrapper.has(originEntityId) ? mMapWrapper.get(originEntityId) : null;
    if (originMap != null && originMap.map != null) {
      com.artemis.utils.IntBag itemEntities = world.getAspectSubscriptionManager().get(
          Aspect.all(com.riiablo.engine.server.component.Item.class,
              Position.class, MapWrapper.class)).getEntities();
      for (int i = 0; i < itemEntities.size(); i++) {
        int entityId = itemEntities.get(i);
        MapWrapper itemMap = mMapWrapper.get(entityId);
        com.riiablo.engine.server.component.Item item = mItem.get(entityId);
        Position position = mPosition.get(entityId);
        if (itemMap == null || itemMap.map != originMap.map || item == null
            || item.item == null || position == null) continue;
        occupied.add(GroundDropPosition.key(Math.round(position.position.x),
            Math.round(position.position.y)));
      }
    }
    return GroundDropPosition.findFree(origin.x, origin.y, occupied, 8, new Vector2());
  }

  /** Native sub_6FD118C0/sub_6FD11340 for decquant Amazon javelin missiles. */
  private void consumeJavelinQuantityForSkill(SkillDoEvent event, Skills.Entry skill) {
    if (!mPlayer.has(event.entityId) || !NativeSkillResolver.consumesJavelinQuantity(skill)) {
      return;
    }
    Player player = mPlayer.get(event.entityId);
    if (player.data == null || player.data.getItems() == null) return;
    ItemData items = player.data.getItems();
    Item weapon = items.getEquippedThrowableWeapon();
    if (!hasQuantity(weapon)) return;
    StatRef quantity = weapon.attrs.base().get(Stat.quantity);
    int before = quantity.asInt();
    int after = Math.max(0, before - 1);
    weapon.attrs.base().put(Stat.quantity, after);
    StatRef aggregate = weapon.attrs.aggregate().get(Stat.quantity);
    if (aggregate != null) aggregate.set(after);
    log.info("[JAVELIN_AMMO] phase=consume entity={} skill={} weapon={} itemId={} before={} after={}",
        event.entityId, skill.skill, weapon.code, weapon.id, before, after);
  }

  private void consumeRangedAmmoForSkill(SkillDoEvent event, Skills.Entry skill) {
    if (!mPlayer.has(event.entityId) || !requiresRangedAmmo(skill,
        mPlayer.get(event.entityId).data != null
            ? mPlayer.get(event.entityId).data.getItems().getEquippedRangedWeapon() : null)) {
      return;
    }
    ItemData items = mPlayer.get(event.entityId).data.getItems();
    Item weapon = items.getEquippedRangedWeapon();
    consumeRangedAmmo(items, weapon);
  }

  static boolean isUnsummonSkill(Skills.Entry skill, int skillId) {
    return skillId == SkillId.UNSUMMON || skill != null && (skill.Id == SkillId.UNSUMMON
        || "Unsummon".equalsIgnoreCase(skill.skill)
        || skill.srvstfunc == 3 && skill.srvdofunc == 4);
  }

  private boolean isValidUnsummonTarget(int ownerId, int targetId) {
    if (!mPlayer.has(ownerId) || targetId < 0 || !mSummonedPet.has(targetId)) return false;
    SummonedPet pet = mSummonedPet.get(targetId);
    return pet != null && pet.ownerId == ownerId && !pet.unsummonPending
        && PetType.canBeUnsummoned(pet.petType);
  }

  private void reject(SkillCastEvent event, int resultCode, String reason) {
    event.accepted = false;
    event.resultCode = resultCode;
    log.debug("Server skill rejected: entity={}, skill={}, resultCode={}, reason={}",
        event.entityId, event.skillId, resultCode, reason);
  }
}
