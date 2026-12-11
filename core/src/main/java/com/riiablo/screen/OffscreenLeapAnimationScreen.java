package com.riiablo.screen;

import com.artemis.World;
import com.artemis.WorldConfigurationBuilder;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.ScreenAdapter;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.PixmapIO;
import com.badlogic.gdx.graphics.glutils.FrameBuffer;
import com.badlogic.gdx.math.Matrix4;
import com.badlogic.gdx.math.Vector2;
import com.riiablo.Riiablo;
import com.riiablo.codec.Animation;
import com.riiablo.codec.AnimationTraceProbe;
import com.riiablo.codec.COF;
import com.riiablo.codec.excel.Missiles;
import com.riiablo.attributes.Attributes;
import com.riiablo.attributes.Stat;
import com.riiablo.engine.Engine;
import com.riiablo.engine.EntityFactory;
import com.riiablo.engine.SimulationClock;
import com.riiablo.engine.server.Actioneer;
import com.riiablo.engine.server.AnimDataResolver;
import com.riiablo.engine.server.AnimStepper;
import com.riiablo.engine.server.CofManager;
import com.riiablo.engine.server.DynamicUnitCollisionSystem;
import com.riiablo.engine.server.LeapSystem;
import com.riiablo.engine.server.ItemInteractor;
import com.riiablo.engine.server.MissileCollisionSystem;
import com.riiablo.engine.server.ObjectInteractor;
import com.riiablo.engine.server.Pathfinder;
import com.riiablo.engine.server.PlayerItemHandler;
import com.riiablo.engine.server.SequenceHandler;
import com.riiablo.engine.server.ServerSkillSystem;
import com.riiablo.engine.server.ServerEntityFactory;
import com.riiablo.engine.server.StateUpdater;
import com.riiablo.engine.server.VelocityAdder;
import com.riiablo.engine.server.WarpInteractor;
import com.riiablo.engine.server.WhirlwindSystem;
import com.riiablo.engine.server.component.WhirlwindRuntime;
import com.riiablo.engine.server.portal.TownPortalRegistry;
import com.riiablo.engine.server.animation.AnimationTraceWriter;
import com.riiablo.engine.server.component.Angle;
import com.riiablo.engine.server.component.AnimData;
import com.riiablo.engine.server.component.AttributesWrapper;
import com.riiablo.engine.server.component.Class;
import com.riiablo.engine.server.component.CofComponents;
import com.riiablo.engine.server.component.CofReference;
import com.riiablo.engine.server.component.Corpse;
import com.riiablo.engine.server.component.Item;
import com.riiablo.engine.server.component.Leap;
import com.riiablo.engine.server.component.Missile;
import com.riiablo.engine.server.component.MapWrapper;
import com.riiablo.engine.server.component.Monster;
import com.riiablo.engine.server.component.MovementModes;
import com.riiablo.engine.server.component.NativePathIdentity;
import com.riiablo.engine.server.component.Pathfind;
import com.riiablo.engine.server.component.Player;
import com.riiablo.engine.server.component.Position;
import com.riiablo.engine.server.component.Sequence;
import com.riiablo.engine.server.component.UnitStates;
import com.riiablo.engine.server.component.Velocity;
import com.riiablo.engine.server.skill.SkillId;
import com.riiablo.engine.server.state.StateId;
import com.riiablo.item.ItemGenerator;
import com.riiablo.item.BodyLoc;
import com.riiablo.item.Quality;
import com.riiablo.save.ItemData;
import com.riiablo.presentation.AnimationStepper;
import com.riiablo.presentation.AuraRenderPolicy;
import com.riiablo.presentation.ClientGameplayContext;
import com.riiablo.presentation.CofLayerCacher;
import com.riiablo.presentation.CofLayerLoader;
import com.riiablo.presentation.CofLoader;
import com.riiablo.presentation.CofResolver;
import com.riiablo.presentation.CofUnloader;
import com.riiablo.presentation.DirectionResolver;
import com.riiablo.presentation.MissileLoader;
import com.riiablo.presentation.ItemLoader;
import com.riiablo.presentation.MissileImpactPresentationSystem;
import com.riiablo.presentation.OverlayManager;
import com.riiablo.presentation.OverlayStepper;
import com.riiablo.presentation.SkillCastHandler;
import com.riiablo.presentation.StateOverlaySystem;
import com.riiablo.presentation.component.AnimationWrapper;
import com.riiablo.presentation.component.CofComponentDescriptors;
import com.riiablo.presentation.component.Overlay;
import java.io.IOException;
import java.io.BufferedReader;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import net.mostlyoriginal.api.event.common.EventSystem;

/** Drives real player cast and COF/DCC drawing on a bounded flat ground fixture. */
public final class OffscreenLeapAnimationScreen extends ScreenAdapter {
  private static final int WIDTH = 720;
  private static final int HEIGHT = 400;
  private static final int ORIGIN = 60;
  private final FileHandle output;
  private final boolean buffs;
  private final int targetSkill;
  private boolean captured;

  public OffscreenLeapAnimationScreen(String directory) {
    this(directory, false);
  }

  public OffscreenLeapAnimationScreen(String directory, boolean buffs) {
    this(directory, buffs, -1);
  }

  public OffscreenLeapAnimationScreen(String directory, boolean buffs, int targetSkill) {
    output = Gdx.files.absolute(new FileHandle(directory).file().getAbsolutePath());
    this.buffs = buffs;
    this.targetSkill = targetSkill;
  }

  @Override public void render(float ignored) {
    if (captured) return;
    captured = true;
    output.mkdirs();
    FrameBuffer buffer = new FrameBuffer(Pixmap.Format.RGBA8888, WIDTH, HEIGHT, false);
    try {
      if (targetSkill == SkillId.FIST_OF_THE_HEAVENS) {
        capture(buffer, SkillId.FIST_OF_THE_HEAVENS, "fist-of-heavens");
      } else if (targetSkill == SkillId.BLESSED_HAMMER) {
        capture(buffer, SkillId.BLESSED_HAMMER, "blessed-hammer");
        capture(buffer, SkillId.BLESSED_HAMMER, "blessed-hammer-target");
      } else if (targetSkill == SkillId.HOLY_BOLT) {
        capture(buffer, SkillId.HOLY_BOLT, "holy-bolt");
      } else if (targetSkill == SkillId.HOLY_SHIELD) {
        capture(buffer, SkillId.HOLY_SHIELD, "holy-shield");
      } else if (targetSkill == SkillId.CONVERSION) {
        capture(buffer, SkillId.CONVERSION, "conversion");
      } else if (targetSkill == SkillId.VENGEANCE) {
        capture(buffer, SkillId.VENGEANCE, "vengeance");
      } else if (targetSkill == SkillId.SACRIFICE) {
        capture(buffer, SkillId.SACRIFICE, "sacrifice");
      } else if (targetSkill == SkillId.ZEAL) {
        capture(buffer, SkillId.ZEAL, "zeal");
      } else if (targetSkill == SkillId.SMITE) {
        capture(buffer, SkillId.SMITE, "smite");
      } else if (targetSkill == SkillId.CHARGE) {
        capture(buffer, SkillId.CHARGE, "charge");
      } else if (targetSkill == SkillId.WHIRLWIND) {
        capture(buffer, SkillId.WHIRLWIND, "whirlwind");
      } else if (targetSkill == SkillId.FRENZY) {
        capture(buffer, SkillId.FRENZY, "frenzy");
      } else if (targetSkill == SkillId.DOUBLE_THROW) {
        capture(buffer, SkillId.DOUBLE_THROW, "double-throw");
      } else if (targetSkill == SkillId.DOUBLE_SWING) {
        capture(buffer, SkillId.DOUBLE_SWING, "double-swing");
      } else if (targetSkill == SkillId.BERSERK) {
        capture(buffer, SkillId.BERSERK, "berserk");
      } else if (targetSkill == SkillId.CONCENTRATE) {
        capture(buffer, SkillId.CONCENTRATE, "concentrate");
      } else if (targetSkill == SkillId.STUN) {
        capture(buffer, SkillId.STUN, "stun");
      } else if (targetSkill == SkillId.BASH) {
        capture(buffer, SkillId.BASH, "bash");
      } else if (targetSkill == SkillId.FIND_ITEM) {
        capture(buffer, SkillId.FIND_ITEM, "find-item");
      } else if (targetSkill == SkillId.FIND_POTION) {
        capture(buffer, SkillId.FIND_POTION, "find-potion");
      } else if (targetSkill == SkillId.GRIM_WARD) {
        capture(buffer, SkillId.GRIM_WARD, "grim-ward");
      } else if (targetSkill == SkillId.HOWL) {
        capture(buffer, SkillId.HOWL, "howl");
      } else if (targetSkill == SkillId.WAR_CRY) {
        capture(buffer, SkillId.WAR_CRY, "war-cry");
      } else if (targetSkill == SkillId.BATTLE_CRY) {
        capture(buffer, SkillId.BATTLE_CRY, "battle-cry");
      } else if (targetSkill == SkillId.TAUNT) {
        capture(buffer, SkillId.TAUNT, "taunt");
      } else if (buffs) {
        capture(buffer, SkillId.SHOUT, "shout");
        capture(buffer, SkillId.BATTLE_ORDERS, "battle-orders");
        capture(buffer, SkillId.BATTLE_COMMAND, "battle-command");
      } else {
        capture(buffer, SkillId.LEAP, "leap");
        capture(buffer, SkillId.LEAP_ATTACK, "leap-attack");
      }
    } catch (IOException failure) {
      throw new UncheckedIOException(failure);
    } finally {
      buffer.dispose();
    }
    Gdx.app.exit();
  }

  private void capture(FrameBuffer buffer, int skill, String name) throws IOException {
    boolean holyShield = skill == SkillId.HOLY_SHIELD;
    boolean holyBolt = skill == SkillId.HOLY_BOLT;
    boolean hammer = skill == SkillId.BLESSED_HAMMER;
    boolean fist = skill == SkillId.FIST_OF_THE_HEAVENS;
    boolean targeted = targetSkill >= 0 && !holyShield && (!hammer || name.equals("blessed-hammer-target"));
    boolean charge = skill == SkillId.CHARGE;
    boolean smite = skill == SkillId.SMITE;
    boolean zeal = skill == SkillId.ZEAL;
    boolean sacrifice = skill == SkillId.SACRIFICE;
    boolean vengeance = skill == SkillId.VENGEANCE;
    boolean conversion = skill == SkillId.CONVERSION;
    boolean paladin = charge || smite || zeal || sacrifice || vengeance || conversion || holyShield || holyBolt || hammer || fist;
    boolean bash = skill == SkillId.BASH;
    boolean stun = skill == SkillId.STUN;
    boolean concentrate = skill == SkillId.CONCENTRATE;
    boolean berserk = skill == SkillId.BERSERK;
    boolean doubleSwing = skill == SkillId.DOUBLE_SWING;
    boolean doubleThrow = skill == SkillId.DOUBLE_THROW;
    boolean frenzy = skill == SkillId.FRENZY;
    boolean whirlwind = skill == SkillId.WHIRLWIND;
    boolean dualWeapon = doubleSwing || doubleThrow || frenzy;
    boolean melee = bash || stun || concentrate || berserk || doubleSwing || frenzy;
    boolean battleCry = skill == SkillId.BATTLE_CRY;
    boolean warCry = skill == SkillId.WAR_CRY;
    boolean howl = skill == SkillId.HOWL;
    boolean grimWard = skill == SkillId.GRIM_WARD;
    boolean findLoot = skill == SkillId.FIND_POTION || skill == SkillId.FIND_ITEM;
    boolean corpseSkill = grimWard || findLoot;
    boolean waitForExpiry = battleCry || warCry || howl;
    boolean shout = buffs || targeted || holyShield || hammer;
    int dx = holyShield ? 1 : charge || holyBolt || hammer || fist ? 9 : doubleThrow ? 12 : targeted ? 2 : buffs ? 0 : Integer.getInteger("riiablo.leap-dx", 8);
    int dy = holyShield || charge || smite || holyBolt || hammer || fist ? 0 : targeted ? 2 : buffs ? 0 : Integer.getInteger("riiablo.leap-dy", 0);
    Vector2 origin = new Vector2(ORIGIN, ORIGIN);
    String chargeCollisionFile = charge ? System.getProperty("riiablo.charge-collision") : null;
    Map<Long, Integer> chargeCollision = chargeCollisionFile == null ? null
        : readChargeCollision(Paths.get(chargeCollisionFile));
    com.riiablo.map.Map ground = new com.riiablo.map.Map(0, 0) {
      @Override public int flags(int x, int y) { return 0; }

      @Override public int pathCollisionFlags(Zone zone, int x, int y) {
        if (chargeCollision == null) return super.pathCollisionFlags(zone, x, y);
        return chargeCollision.getOrDefault(collisionCell(x, y), 0x27);
      }
    };
    com.riiablo.map.Map.Zone bashArena = bash ? createBashArena(ground) : null;
    com.riiablo.map.Map.Zone chargeArena = charge ? ground.createSyntheticArena(2, 1, 1) : null;
    WaveFactory waves = shout ? new WaveFactory() : null;
    EntityFactory factory = shout ? waves : new FlatGroundFactory();
    WorldConfigurationBuilder systems = new WorldConfigurationBuilder().with(new EventSystem());
    if (waitForExpiry || stun || concentrate || berserk || frenzy) systems.with(new StateUpdater());
    if (bash) systems.with(new DynamicUnitCollisionSystem());
    if (whirlwind || charge || holyBolt) systems.with(new DynamicUnitCollisionSystem(false));
    systems.with(new Actioneer(), new Pathfinder(), new LeapSystem());
    if (shout) systems.with(new ServerSkillSystem(), new ObjectInteractor(), new WarpInteractor(),
        new ItemInteractor(), new OverlayManager(), new OverlayStepper(), new MissileLoader(),
        new MissileCollisionSystem());
    systems.with(
        new CofManager(), new AnimDataResolver(), new SequenceHandler(), new AnimStepper(),
        new CofUnloader(), new CofResolver(), new CofLoader(), new CofLayerLoader(),
        new CofLayerCacher(), new DirectionResolver(), new AnimationStepper(), factory);
    if (warCry || corpseSkill || doubleThrow || holyBolt || hammer || fist)
      systems.with(new SkillCastHandler(), new MissileImpactPresentationSystem());
    if (findLoot) systems.with(new ItemGenerator(), new ItemLoader());
    if (shout) systems.with(new StateOverlaySystem());
    if (bash) systems.with(new VelocityAdder(true));
    if (whirlwind) systems.with(new WhirlwindSystem(), new VelocityAdder());
    if (charge || holyBolt) systems.with(new VelocityAdder());
    World world = new World(systems.build()
        .register("clientContext", ClientGameplayContext.fromGlobals())
        .register("factory", factory).register("map", ground)
        .register("townPortalRegistry", new TownPortalRegistry()));
    World previousEngine = Riiablo.engine;
    int previousSeed = Riiablo.gameSeed;
    if (targeted) Riiablo.engine = world;
    if (skill == SkillId.FIND_ITEM) Riiablo.gameSeed = Integer.getInteger("riiablo.find-item-seed", previousSeed);
    FileHandle sample = output.child(name);
    try (AnimationTraceWriter trace = new AnimationTraceWriter(sample.child("draw.jsonl").file().toPath(),
        Map.of("source", targeted || holyShield || hammer ? "riiablo-offscreen-" + name
                : buffs ? "riiablo-offscreen-barbarian-buff" : "riiablo-offscreen-leap",
            "skill", skill, "weapon", whirlwind || paladin ? "1HS" :
                doubleThrow ? "tkf/RARM,tax/LARM" : dualWeapon ? "1JT" : "HTH",
            "target", holyBolt ? "zombie1" : targeted ? "monster_19" : "flat_ground", "dx", dx, "dy", dy, "step_ms", 40,
            "terrain", chargeCollision == null ? "flat_ground" : "original_charge_collision"))) {
      int id = world.create();
      world.getMapper(Class.class).create(id).type = Class.Type.PLR;
      if (shout) prepareCaster(world, id, targetSkill);
      Vector2 position = world.getMapper(Position.class).create(id).position.set(origin);
      if (charge) {
        world.getMapper(com.riiablo.engine.server.component.Size.class).create(id).size =
            com.riiablo.engine.server.component.Size.MEDIUM;
        // With captured terrain, let VelocityAdder sweep against the map.
        if (chargeCollision == null) world.getMapper(MapWrapper.class).create(id).set(ground, chargeArena);
      }
      if (bash) {
        world.getMapper(Position.class).get(id).initializeNativeCell(ORIGIN, ORIGIN);
        world.getMapper(MapWrapper.class).create(id).set(ground, bashArena);
        world.getMapper(NativePathIdentity.class).create(id).allocated(world, id);
      }
      Angle angle = world.getMapper(Angle.class).create(id);
      angle.angle.set(buffs ? 1 : dx, dy).nor();
      angle.target.set(angle.angle);
      com.riiablo.codec.excel.CharStats.Entry stats = (paladin ? com.riiablo.CharacterClass.PALADIN
          : com.riiablo.CharacterClass.BARBARIAN).entry();
      world.getMapper(Velocity.class).create(id).setPlayer(stats.WalkVelocity, stats.RunVelocity);
      world.getMapper(MovementModes.class).create(id)
          .set(Engine.Player.MODE_NU, Engine.Player.MODE_WL, Engine.Player.MODE_RN);
      CofReference ref = world.getMapper(CofReference.class).create(id).set(paladin ? "PA" : "BA", Engine.Player.MODE_NU);
      CofComponents components = world.getMapper(CofComponents.class).create(id);
      Arrays.fill(components.component, CofComponents.COMPONENT_LIT);
      if (whirlwind || paladin) {
        ItemData inventory = world.getMapper(Player.class).get(id).data.getItems();
        ItemGenerator generator = new ItemGenerator();
        com.riiablo.item.Item axe = generator.generateLootItem("hax", 1, Quality.NORMAL, 151, 0);
        inventory.equipItem(BodyLoc.RARM, inventory.add(axe));
        if (whirlwind || smite || zeal || holyShield) {
          com.riiablo.item.Item shield = generator.generateLootItem("buc", 1, Quality.NORMAL, 152, 0);
          inventory.equipItem(BodyLoc.LARM, inventory.add(shield));
          components.component[COF.Component.SH] = Class.Type.PLR.getComponent(shield.base.alternateGfx);
        } else {
          components.component[COF.Component.SH] = CofComponents.COMPONENT_NIL;
        }
        inventory.updateStats();
        ref.wclass = PlayerItemHandler.resolveWeaponClass(inventory);
        components.component[COF.Component.RH] = Class.Type.PLR.getComponent(axe.base.alternateGfx);
        components.component[COF.Component.LH] = CofComponents.COMPONENT_NIL;
      }
      if (dualWeapon) {
        ItemData inventory = world.getMapper(Player.class).get(id).data.getItems();
        ItemGenerator generator = new ItemGenerator();
        com.riiablo.item.Item right = generator.generateLootItem(doubleThrow ? "tkf" : "dgr", 1, Quality.NORMAL, 133, 0);
        com.riiablo.item.Item left = generator.generateLootItem(doubleThrow ? "tax" : "dgr", 1, Quality.NORMAL, 134, 0);
        inventory.equipItem(BodyLoc.RARM, inventory.add(right));
        inventory.equipItem(BodyLoc.LARM, inventory.add(left));
        inventory.updateStats();
        ref.wclass = PlayerItemHandler.resolveWeaponClass(inventory);
        components.component[COF.Component.RH] = Class.Type.PLR.getComponent(right.base.alternateGfx);
        components.component[COF.Component.LH] = Class.Type.PLR.getComponent(left.base.alternateGfx);
        components.component[COF.Component.SH] = CofComponents.COMPONENT_NIL;
      }
      world.getMapper(AnimData.class).create(id);
      Animation animation = world.getMapper(AnimationWrapper.class).create(id).animation;
      AnimData animData = world.getMapper(AnimData.class).get(id);
      world.getMapper(CofComponentDescriptors.class).create(id);
      world.getSystem(CofManager.class).setMode(id, Engine.Player.MODE_NU, true);
      Vector2 targetPosition = origin.cpy().add(dx, dy);
      int target = targeted ? factory.createMonster(holyBolt ? 5 : 19, targetPosition.x, targetPosition.y) : -1;
      if (targeted && target < 0) throw new IllegalStateException("Unable to spawn " + name + " target");
      if (fist && factory.createMonster(5, targetPosition.x + 5, targetPosition.y) < 0) {
        throw new IllegalStateException("Unable to spawn Fist of the Heavens secondary target");
      }
      Attributes targetStats = targeted ? world.getMapper(AttributesWrapper.class).get(target).attrs : null;
      if (warCry || melee || doubleThrow || whirlwind || paladin && targeted) {
        targetStats.base().put(Stat.maxhp, 1000f);
        targetStats.base().put(Stat.hitpoints, 1000f);
        targetStats.reset();
      }
      if (corpseSkill) {
        targetStats.base().put(Stat.hitpoints, 0f);
        targetStats.reset();
        world.getMapper(Corpse.class).create(target).reset(Corpse.DEFAULT_DURATION, true);
      }
      if (targeted) {
        world.getMapper(AnimationWrapper.class).create(target);
        world.getMapper(CofComponentDescriptors.class).create(target);
        CofReference targetRef = world.getMapper(CofReference.class).get(target);
        world.getSystem(CofManager.class).setMode(target,
            corpseSkill ? Engine.Monster.MODE_DD : targetRef.mode, true);
      }
      Position trackedTarget = melee ? world.getMapper(Position.class).get(target) : null;
      if (bash) trackedTarget.initializeNativeCell(ORIGIN + dx, ORIGIN + dy);
      for (int i = 0; i < 6; i++) {
        world.setDelta(0);
        world.process();
        Riiablo.assets.finishLoading();
      }
      AnimationTraceProbe.install((tick, frame, entity, kind, values) -> {
        try {
          if ("LAYER_DRAW".equals(kind)) trace.event(tick, frame, entity, kind, values);
        } catch (IOException failure) {
          throw new UncheckedIOException(failure);
        }
      });
      world.setDelta(SimulationClock.STEP_SECONDS);
      boolean started = false;
      boolean spellRecovered = false;
      int lastHolyShieldCastFrame = 0;
      int strikes = 0;
      boolean targetAffected = false;
      boolean targetKnockedBack = false;
      boolean targetRecovered = false;
      boolean bashOverlayDrawn = false;
      boolean stunOverlayDrawn = false;
      float previousTargetHp = 1000f;
      float previousCasterHp = 1000f;
      int sacrificeHitFrame = -1;
      int vengeanceHitFrame = -1;
      int conversionFrame = -1;
      int damageTicks = 0;
      int targetState = howl ? StateId.TERROR
          : warCry || stun ? StateId.STUNNED : battleCry ? StateId.BATTLECRY : StateId.TAUNT;
      if (stun) {
        com.riiablo.codec.excel.NativeSkills.Entry row = Riiablo.files.NativeSkills.get(skill);
        trace.event(0, 0, id, "SKILL_DATA", AnimationTraceProbe.values(
            "element", row.string("EType"), "length", row.string("ELen"),
            "length_level1", row.string("ELevLen1"), "length_level2", row.string("ELevLen2"),
            "length_level3", row.string("ELevLen3"), "length_synergy", row.string("ELenSymPerCalc"),
            "hit_class", row.string("HitClass"), "result_flags", row.string("ResultFlags")));
      }
      if (concentrate) {
        com.riiablo.codec.excel.NativeSkills.Entry row = Riiablo.files.NativeSkills.get(skill);
        trace.event(0, 0, id, "SKILL_DATA", AnimationTraceProbe.values(
            "server_overlay", row.string("srvoverlay"), "aura_state", row.string("aurastate"),
            "aura_stat", row.string("aurastat1"), "aura_stat_calc", row.string("aurastatcalc1"),
            "interrupt", row.string("interrupt"), "client_start", row.string("cltstfunc"),
            "client_do", row.string("cltdofunc")));
      }
      int ticks = bash || concentrate ? 45 : battleCry ? 1500 : grimWard ? 1050 : howl ? 650 : targeted || hammer ? 250 : 65;
      for (int tick = 0; tick < ticks; tick++) {
        AnimationTraceProbe.beginFrame(tick, tick);
        if (tick == 1) {
          boolean accepted = world.getSystem(Actioneer.class).castAndReport(id, skill,
              whirlwind ? Engine.INVALID_ENTITY : target, whirlwind ? origin.cpy().add(12, 6) : targetPosition);
          if ((corpseSkill || melee || doubleThrow || whirlwind || paladin) && !accepted)
            throw new IllegalStateException(name + " cast rejected");
        }
        world.process();
        Riiablo.assets.finishLoading();
        Sequence sequence = world.getMapper(Sequence.class).get(id);
        boolean shieldActive = holyShield && world.getMapper(UnitStates.class).get(id)
            .stateList.hasState(StateId.HOLYSHIELD);
        String shieldAsset = null;
        if (holyShield) {
          Animation.Layer shieldLayer = animation.getLayer(COF.Component.SH);
          if (shieldLayer != null && shieldLayer.getDC() != null) {
            shieldAsset = Riiablo.assets.getAssetFileName(shieldLayer.getDC());
          }
        }
        boolean converted = conversion && world.getMapper(Monster.class).get(target).converted;
        if (converted && conversionFrame < 0) conversionFrame = animation.getFrame();
        if (zeal && world.getMapper(com.riiablo.engine.server.component.Casting.class).has(id)) {
          strikes = world.getMapper(com.riiablo.engine.server.component.Casting.class)
              .get(id).zealStrikeIndex;
        }
        WhirlwindRuntime spin = whirlwind ? world.getMapper(WhirlwindRuntime.class).get(id) : null;
        started |= sequence != null;
        boolean targetDamaged = false;
        if (doubleSwing || frenzy || sacrifice || vengeance) {
          float hp = targetStats.get(Stat.hitpoints).asFixed();
          targetDamaged = hp < previousTargetHp;
          if (targetDamaged) {
            damageTicks++;
            if (sacrifice) sacrificeHitFrame = animation.getFrame();
            if (vengeance) vengeanceHitFrame = animation.getFrame();
          }
          previousTargetHp = hp;
        }
        float casterHp = sacrifice ? world.getMapper(AttributesWrapper.class).get(id)
            .attrs.get(Stat.hitpoints).asFixed() : 0f;
        if (sacrifice && (casterHp < previousCasterHp) != targetDamaged) {
          throw new IllegalStateException("Sacrifice damage and self-damage should occur together");
        }
        previousCasterHp = casterHp;
        boolean targetActive = targeted && (!melee || stun) && world.getMapper(UnitStates.class).get(target)
            .stateList.hasState(grimWard ? StateId.CORPSE_NODRAW
                : findLoot ? StateId.CORPSE_NOSELECT : targetState);
        targetAffected |= targetActive;
        CofReference targetRef = melee ? world.getMapper(CofReference.class).get(target) : null;
        targetKnockedBack |= bash && targetRef.mode == Engine.Monster.MODE_KNOCKBACK
            && com.riiablo.map.Map.round(trackedTarget.position.x) == ORIGIN + dx + 3
            && com.riiablo.map.Map.round(trackedTarget.position.y) == ORIGIN + dy + 3;
        targetRecovered |= bash && targetKnockedBack && targetRef.mode == Engine.Monster.MODE_GH;
        Overlay targetOverlay = bash || stun ? world.getMapper(Overlay.class).get(target) : null;
        bashOverlayDrawn |= targetOverlay != null && targetOverlay.isLoaded && targetOverlay.entry != null
            && Riiablo.files.Overlay.index(targetOverlay.entry.overlay) == 147;
        stunOverlayDrawn |= stun && targetOverlay != null && targetOverlay.isLoaded && targetOverlay.entry != null
            && Riiablo.files.Overlay.index(targetOverlay.entry.overlay) == 148;
        Pathfind targetPath = bash ? world.getMapper(Pathfind.class).get(target) : null;
        UnitStates casterStates = (concentrate || berserk || frenzy)
            ? world.getMapper(UnitStates.class).get(id) : null;
        if (animation.getNumFramesPerDir() > 0) {
          if (smite && ref.mode == Engine.Player.MODE_S1 && animation.getFrame() != animData.frame >>> 8) {
            throw new IllegalStateException("Smite drew a different frame than its action cursor");
          }
          if (spin != null && animation.getFrame() != animData.frame >>> 8) {
            throw new IllegalStateException("Whirlwind drew a different frame than its sequence");
          }
          draw(world, buffer, sample, id, tick, animation, position.x - ORIGIN, position.y - ORIGIN,
              shout ? world.getMapper(Overlay.class).get(id) : null, target, trace);
          trace.frame(tick, AnimationTraceProbe.values(
              "mode", Class.Type.PLR.getMode(ref.mode), "mode_id", (int) ref.mode,
              "frame", animation.getFrame(), "direction", animation.getDirection(),
              "animation_cursor", targeted || holyShield || hammer ? animData.frame : null,
              "whirlwind_active", whirlwind ? spin != null : null,
              "whirlwind_strikes", spin == null ? null : spin.strikeIndex,
              "sequence_point", sequence == null ? null
                  : dualWeapon ? sequence.doubleSwingCursor >>> 8 : sequence.nativeLeapPoint,
              "sequence_cursor", dualWeapon && sequence != null ? sequence.doubleSwingCursor : null,
              "sequence_speed", dualWeapon && sequence != null ? sequence.doubleSwingSpeed : null,
              "frenzy_rate_modifier", frenzy
                  ? casterStates.stateList.getTotalAnimationRateModifier() : null,
              "leap_active", world.getMapper(Leap.class).has(id),
              "target_taunted", skill == SkillId.TAUNT ? targetActive : null,
              "target_battle_cry", battleCry ? targetActive : null,
              "target_stunned", warCry || stun ? targetActive : null,
              "target_feared", howl ? targetActive : null,
              "corpse_hidden", grimWard ? targetActive : null,
              "corpse_reserved", findLoot ? targetActive : null,
              "target_hp", warCry || howl || melee || doubleThrow || whirlwind || paladin && targeted
                  ? targetStats.get(Stat.hitpoints).asFixed() : null,
              "holy_shield_active", holyShield ? shieldActive : null,
              "shield_asset", shieldAsset,
              "zeal_strikes", zeal ? strikes : null,
              "target_converted", conversion ? converted : null,
              "caster_hp", sacrifice ? casterHp : null,
              "caster_concentrating", concentrate ? world.getMapper(UnitStates.class).has(id)
                  && world.getMapper(UnitStates.class).get(id).stateList.hasState(StateId.CONCENTRATE) : null,
              "caster_berserk", berserk ? casterStates != null
                  && casterStates.stateList.hasState(StateId.BERSERK) : null,
              "caster_defense_percent", casterStates == null ? null : casterStates.stateList.getTotalDefenseModifier(),
              "target_x", trackedTarget == null ? null : trackedTarget.position.x - ORIGIN,
              "target_y", trackedTarget == null ? null : trackedTarget.position.y - ORIGIN,
              "target_mode_id", targetRef == null ? null : (int) targetRef.mode,
              "target_mode", targetRef == null ? null : Monster.modeName(targetRef.mode),
              "target_path_type", targetPath == null ? null : targetPath.nativePathType,
              "wave_births", waves == null ? 0 : waves.missileBirths,
              "x", position.x - ORIGIN, "y", position.y - ORIGIN));
        }
        if (stun && targetAffected && stunOverlayDrawn && !targetActive && targetOverlay == null
            && targetStats.get(Stat.hitpoints).asFixed() < 1000f) return;
        if (waitForExpiry && started && targetAffected && !targetActive && waves.missileBirths == 64) return;
        if (!shout && started && sequence == null) return;
        if (fist && started && sequence == null && tick >= 55) {
          if (!waves.missileRows.contains("fistoftheheavensdelay")
              || !waves.missileRows.contains("fistoftheheavensbolt")
              || targetStats.get(Stat.hitpoints).asFixed() >= 1000f) {
            throw new IllegalStateException("Fist of the Heavens did not hit and scatter: " + waves.missileRows);
          }
          return;
        }
        if (hammer && started && sequence == null && waves.missileRows.equals(Arrays.asList("blessedhammer"))
            && world.getAspectSubscriptionManager().get(com.artemis.Aspect.all(Missile.class))
                .getEntities().isEmpty()) return;
        if (holyShield && ref.mode == Engine.Player.MODE_SC) {
          int castFrame = animation.getFrame();
          if (castFrame != animData.frame >>> 8 || castFrame != lastHolyShieldCastFrame + 1
              || shieldActive || shieldAsset == null || !shieldAsset.contains("BUCSC")) {
            throw new IllegalStateException("Holy Shield did not draw the next unbuffed cast frame: " + castFrame);
          }
          lastHolyShieldCastFrame = castFrame;
        }
        if (holyShield && started && sequence == null && ref.mode == Engine.Player.MODE_NU) {
          if (lastHolyShieldCastFrame != 8 || !shieldActive || shieldAsset == null || !shieldAsset.contains("HSHNU")
              || animation.getFrame() != 0) {
            throw new IllegalStateException("Holy Shield did not switch from cast frame 8 to buffed idle frame 0");
          }
          return;
        }
        if (holyBolt && started && sequence == null && tick >= 30) {
          if (!waves.missileRows.equals(Arrays.asList("holybolt", "teethexplode"))
              || targetStats.get(Stat.hitpoints).asFixed() >= 1000f) {
            throw new IllegalStateException("Holy Bolt did not hit the undead target and create its impact: "
                + waves.missileRows);
          }
          return;
        }
        if ((holyBolt || hammer || fist) && ref.mode == Engine.Player.MODE_SC
            && animation.getFrame() != animData.frame >>> 8) {
          throw new IllegalStateException(name + " drew a different frame than its action cursor");
        }
        if ((holyBolt || hammer || fist) && started && sequence == null && !spellRecovered) {
          if (ref.mode != Engine.Player.MODE_NU || animation.getFrame() != 0) {
            throw new IllegalStateException(name + " recovery did not draw the first idle frame");
          }
          spellRecovered = true;
        }
        if ((sacrifice || vengeance || conversion) && started && sequence == null
            && ref.mode == Engine.Player.MODE_NU) {
          if (conversion && conversionFrame != 7) {
            throw new IllegalStateException("Conversion should change target allegiance on frame 7");
          }
          if (sacrifice && (damageTicks != 1 || sacrificeHitFrame != 7 || casterHp >= 1000f)) {
            throw new IllegalStateException("Sacrifice should deal damage and self-damage once on frame 7");
          }
          if (vengeance && (damageTicks != 1 || vengeanceHitFrame != 7)) {
            throw new IllegalStateException("Vengeance should damage its target once on frame 7");
          }
          Animation.Layer weaponLayer = animation.getLayer(COF.Component.RH);
          String idleWeapon = "data/global/CHARS/PA/RH/PARHHAXNU1hs.dcc";
          if (animation.getFrame() != 0 || weaponLayer == null || !Riiablo.assets.isLoaded(idleWeapon)
              || weaponLayer.getDC() != Riiablo.assets.get(idleWeapon)) {
            throw new IllegalStateException(name + " recovery did not draw the first idle frame");
          }
          return;
        }
        if (zeal && started && sequence == null && ref.mode == Engine.Player.MODE_NU) {
          if (strikes != 5 || animation.getFrame() != 0) {
            throw new IllegalStateException("Expected five Zeal strikes and idle frame zero, got "
                + strikes + " strikes and frame " + animation.getFrame());
          }
          return;
        }
        if (smite && started && sequence == null && ref.mode == Engine.Player.MODE_NU) {
          if (targetStats.get(Stat.hitpoints).asFixed() >= 1000f) {
            throw new IllegalStateException("Smite did not damage its target");
          }
          Animation.Layer shieldLayer = animation.getLayer(COF.Component.SH);
          String idleShield = "data/global/CHARS/PA/SH/PASHBUCNU1hs.dcc";
          if (animation.getFrame() != 0 || shieldLayer == null || !Riiablo.assets.isLoaded(idleShield)
              || shieldLayer.getDC() != Riiablo.assets.get(idleShield)) {
            throw new IllegalStateException("Smite recovery did not draw the first idle frame");
          }
          return;
        }
        if (charge && started && sequence == null && ref.mode == Engine.Player.MODE_NU) {
          Animation.Layer weaponLayer = animation.getLayer(COF.Component.RH);
          String idleWeapon = "data/global/CHARS/PA/RH/PARHHAXNU1hs.dcc";
          if (animation.getFrame() != 0 || weaponLayer == null || !Riiablo.assets.isLoaded(idleWeapon)
              || weaponLayer.getDC() != Riiablo.assets.get(idleWeapon)) {
            throw new IllegalStateException("Charge recovery did not draw the first idle frame");
          }
          return;
        }
        if (whirlwind && started && spin == null && tick >= 85) {
          if (ref.mode != Engine.Player.MODE_NU || !position.epsilonEquals(origin.cpy().add(12, 6), .1f)
              || targetStats.get(Stat.hitpoints).asFixed() >= 1000f) {
            throw new IllegalStateException("Whirlwind did not reach its destination, hit, and return to idle");
          }
          return;
        }
        if ((doubleSwing || frenzy) && started && sequence == null && ref.mode == Engine.Player.MODE_NU) {
          if (damageTicks != 2) throw new IllegalStateException(name + " damage ticks: " + damageTicks);
          return;
        }
        if (doubleThrow && started && sequence == null && tick >= 30) {
          if (!waves.missileRows.equals(Arrays.asList("throwknife", "throwaxe"))) {
            throw new IllegalStateException("Unexpected Double Throw missiles: " + waves.missileRows);
          }
          return;
        }
      }
      if ((concentrate || berserk) && started && targetStats.get(Stat.hitpoints).asFixed() < 1000f
          && ref.mode == Engine.Player.MODE_NU) return;
      if (bash && started && targetRecovered && bashOverlayDrawn
          && targetStats.get(Stat.hitpoints).asFixed() < 1000f && ref.mode == Engine.Player.MODE_NU) return;
      if (skill == SkillId.TAUNT && started && targetAffected && waves.missileBirths == 0) return;
      if (grimWard && started && targetAffected && ref.mode == Engine.Player.MODE_NU
          && waves.missileBirths == 4) return;
      if (findLoot && started && targetAffected && ref.mode == Engine.Player.MODE_NU
          && waves.missileBirths == 5) return;
      if (buffs && started && waves.missileBirths > 0) return;
      throw new IllegalStateException(name + " did not complete its cast");
    } finally {
      AnimationTraceProbe.clear();
      if (targeted) Riiablo.engine = previousEngine;
      if (skill == SkillId.FIND_ITEM) Riiablo.gameSeed = previousSeed;
      world.dispose();
    }
  }

  private static Map<Long, Integer> readChargeCollision(Path path) throws IOException {
    int playerX = Integer.getInteger("riiablo.charge-source-x", 4522);
    int playerY = Integer.getInteger("riiablo.charge-source-y", 5642);
    Map<Long, Integer> cells = new HashMap<>();
    try (BufferedReader reader = Files.newBufferedReader(path)) {
      if (!"x,y,flags".equals(reader.readLine())) throw new IOException("Invalid collision CSV header");
      for (String line; (line = reader.readLine()) != null; ) {
        String[] row = line.split(",", -1);
        if (row.length != 3) throw new IOException("Invalid collision CSV row: " + line);
        int x = Integer.parseInt(row[0]) - playerX + ORIGIN;
        int y = Integer.parseInt(row[1]) - playerY + ORIGIN;
        // Leave unit footprints to DynamicUnitCollisionSystem.
        cells.put(collisionCell(x, y), Integer.parseInt(row[2]) & ~0x1180);
      }
    }
    if (!cells.containsKey(collisionCell(ORIGIN, ORIGIN))) {
      throw new IOException("Collision CSV does not cover the charge start");
    }
    return cells;
  }

  private static long collisionCell(int x, int y) {
    return ((long) x << 32) | Integer.toUnsignedLong(y);
  }

  private static com.riiablo.map.Map.Zone createBashArena(com.riiablo.map.Map map) {
    com.riiablo.map.Map.Zone zone = map.createSyntheticArena(2, 1, 1);
    zone.setNativeTileGrid(new com.riiablo.drlg.TileGrid(16, 16), 0);
    com.d2moo.common.drlg.D2DrlgLevel level = new com.d2moo.common.drlg.D2DrlgLevel();
    level.setLevelId(2);
    com.d2moo.common.drlg.D2DrlgRoom source = new com.d2moo.common.drlg.D2DrlgRoom();
    source.setLevel(level);
    level.setFirstRoomEx(source);
    com.riiablo.map.Map.RoomEx room = zone.addRoomEx(0, 0, 80, 80);
    room.setNativePopulationMetadata(source);
    room.setAdjacentRoomIds(new int[0]);
    return zone;
  }

  private static void prepareCaster(World world, int id, int targetSkill) {
    boolean charge = targetSkill == SkillId.CHARGE;
    boolean smite = targetSkill == SkillId.SMITE;
    boolean zeal = targetSkill == SkillId.ZEAL;
    boolean sacrifice = targetSkill == SkillId.SACRIFICE;
    boolean vengeance = targetSkill == SkillId.VENGEANCE;
    boolean conversion = targetSkill == SkillId.CONVERSION;
    boolean holyShield = targetSkill == SkillId.HOLY_SHIELD;
    boolean holyBolt = targetSkill == SkillId.HOLY_BOLT;
    boolean hammer = targetSkill == SkillId.BLESSED_HAMMER;
    boolean fist = targetSkill == SkillId.FIST_OF_THE_HEAVENS;
    boolean paladin = charge || smite || zeal || sacrifice || vengeance || conversion || holyShield || holyBolt || hammer || fist;
    boolean bash = targetSkill == SkillId.BASH;
    boolean stun = targetSkill == SkillId.STUN;
    boolean concentrate = targetSkill == SkillId.CONCENTRATE;
    boolean berserk = targetSkill == SkillId.BERSERK;
    boolean doubleSwing = targetSkill == SkillId.DOUBLE_SWING;
    boolean doubleThrow = targetSkill == SkillId.DOUBLE_THROW;
    boolean frenzy = targetSkill == SkillId.FRENZY;
    boolean whirlwind = targetSkill == SkillId.WHIRLWIND;
    boolean melee = bash || stun || concentrate || berserk || doubleSwing || frenzy;
    boolean battleCry = targetSkill == SkillId.BATTLE_CRY;
    boolean warCry = targetSkill == SkillId.WAR_CRY;
    boolean howl = targetSkill == SkillId.HOWL;
    boolean grimWard = targetSkill == SkillId.GRIM_WARD;
    boolean findPotion = targetSkill == SkillId.FIND_POTION;
    boolean findItem = targetSkill == SkillId.FIND_ITEM;
    com.riiablo.save.CharData data = com.riiablo.save.CharData.createRemote(
        fist ? "CXPalFist" : hammer ? "CXPalHammer" : holyBolt ? "CXPalBolt" : holyShield ? "CXPalShield" : conversion ? "CXPalConv" : vengeance ? "CXPalVeng"
            : sacrifice ? "CXPalSac" : zeal ? "CXPalZeal"
            : charge ? "CXPalCharge" : smite ? "CXPalSmite"
            : frenzy ? "CXBarbFrenzy" : doubleThrow ? "CXBarbThrow"
            : doubleSwing ? "CXBarbSwing" : berserk ? "CXBarbBerserk"
            : concentrate ? "CXBarbConc" : stun ? "CXBarbStun" : bash ? "CXBarbBash"
            : findItem ? "CXBarbItem" : findPotion ? "CXBarbPotion" : grimWard ? "CXBarbWard"
            : howl ? "CXBarbHowl" : warCry ? "CXBarbWarCry" : battleCry ? "CXBarbCry"
            : targetSkill == SkillId.TAUNT ? "CXBarbTaunt" : "CXBarbBuff",
        (byte) (paladin ? Riiablo.PALADIN : Riiablo.BARBARIAN));
    int[] skills = paladin ? new int[] {targetSkill}
        : melee || doubleThrow || whirlwind ? new int[] {targetSkill}
        : findPotion || findItem ? new int[] {SkillId.FIND_POTION}
        : grimWard ? new int[] {SkillId.FIND_POTION, SkillId.FIND_ITEM}
        : warCry ? new int[] {SkillId.HOWL, SkillId.TAUNT, SkillId.SHOUT, SkillId.BATTLE_CRY, SkillId.BATTLE_ORDERS}
        : howl ? new int[] {SkillId.HOWL} : targetSkill >= 0 ? new int[] {SkillId.HOWL, SkillId.TAUNT}
        : new int[] {SkillId.HOWL, SkillId.SHOUT, SkillId.BATTLE_ORDERS, SkillId.BATTLE_COMMAND};
    for (int skill : skills) data.setSkillLevel(skill, battleCry || warCry || grimWard || findItem ? 1 : 20);
    if (battleCry || warCry || grimWard || findItem) data.setSkillLevel(targetSkill, 20);
    if (paladin) {
      if (charge || holyShield) data.setSkillLevel(SkillId.SMITE, 1);
      if (hammer) data.setSkillLevel(SkillId.HOLY_BOLT, 1);
      if (fist) {
        for (int prerequisite : new int[] {SkillId.SACRIFICE, SkillId.HOLY_BOLT, SkillId.ZEAL,
            SkillId.VENGEANCE, SkillId.BLESSED_HAMMER, SkillId.CONVERSION}) {
          data.setSkillLevel(prerequisite, 1);
        }
      }
      if (holyShield) {
        data.setSkillLevel(SkillId.HOLY_BOLT, 1);
        data.setSkillLevel(SkillId.CHARGE, 1);
        data.setSkillLevel(SkillId.BLESSED_HAMMER, 1);
      }
      if (zeal || vengeance || conversion) data.setSkillLevel(SkillId.SACRIFICE, 1);
      if (vengeance || conversion) data.setSkillLevel(SkillId.ZEAL, 1);
      if (conversion) data.setSkillLevel(SkillId.VENGEANCE, 1);
      world.getMapper(UnitStates.class).create(id).init(world, id);
    }
    if (whirlwind) {
      data.setSkillLevel(SkillId.WHIRLWIND, 1);
      data.setSkillLevel(SkillId.LEAP_ATTACK, 1);
      data.setSkillLevel(SkillId.CONCENTRATE, 1);
      world.getMapper(UnitStates.class).create(id).init(world, id);
    }
    world.getMapper(Player.class).create(id).data = data;
    Attributes attributes = data.getStats();
    attributes.base().put(Stat.level, 40);
    attributes.base().put(Stat.hitpoints, 1000f);
    attributes.base().put(Stat.mana, 1000f);
    if (whirlwind || paladin) {
      attributes.base().put(Stat.strength, 60);
      attributes.base().put(Stat.tohit, 10000);
    }
    if (melee || doubleThrow) {
      if (!bash) data.setSkillLevel(SkillId.BASH, 1);
      if (doubleThrow || frenzy) data.setSkillLevel(SkillId.DOUBLE_SWING, 1);
      if (frenzy) data.setSkillLevel(SkillId.DOUBLE_THROW, 1);
      if (concentrate || berserk) data.setSkillLevel(SkillId.STUN, 1);
      if (berserk) data.setSkillLevel(SkillId.CONCENTRATE, 1);
      if (berserk || frenzy) {
        world.getMapper(UnitStates.class).create(id).init(world, id);
      }
      attributes.base().put(Stat.strength, doubleThrow ? 50 : 25);
      attributes.base().put(Stat.dexterity, doubleThrow ? 50 : 35);
      attributes.base().put(Stat.tohit, doubleSwing || frenzy ? 10000 : 175);
    }
    attributes.reset();
    world.getMapper(AttributesWrapper.class).create(id).attrs = attributes;
  }

  private void draw(World world, FrameBuffer buffer, FileHandle sample, int entity, int tick,
      Animation animation, float x, float y, Overlay overlay, int target,
      AnimationTraceWriter trace) throws IOException {
    buffer.begin();
    try {
      Gdx.gl.glClearColor(0, 0, 0, 0);
      Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT);
      Riiablo.batch.setProjectionMatrix(new Matrix4().setToOrtho2D(0, 0, WIDTH, HEIGHT));
      Riiablo.batch.setPalette(Riiablo.palettes.units);
      Riiablo.batch.begin();
      AnimationTraceProbe.beginEntity(entity);
      float sx = WIDTH / 2f + 16 * (x - y);
      float sy = HEIGHT / 2f - 8 * (x + y);
      drawOverlays(trace, overlay, entity, tick, sx, sy, 1, true);
      animation.draw(Riiablo.batch, sx, sy);
      drawOverlays(trace, overlay, entity, tick, sx, sy, 1, false);
      AnimationTraceProbe.endEntity();
      if (target >= 0) drawTarget(world, target, tick, trace);
      if (targetSkill == SkillId.FIND_POTION || targetSkill == SkillId.FIND_ITEM)
        drawItems(world, tick, trace);
      if (buffs || targetSkill >= 0 && targetSkill != SkillId.TAUNT)
        drawWaves(world, entity, tick, trace);
      Riiablo.batch.end();
      if ((buffs || target >= 0) && targetSkill != SkillId.BASH && targetSkill != SkillId.CONCENTRATE
          && targetSkill != SkillId.DOUBLE_THROW
          && targetSkill != SkillId.FRENZY
          && targetSkill != SkillId.SMITE
          && targetSkill != SkillId.SACRIFICE && targetSkill != SkillId.VENGEANCE
          && targetSkill != SkillId.CONVERSION
          && (targetSkill != SkillId.STUN && targetSkill != SkillId.BERSERK || tick > 24)
          && tick % 4 != 0) return;
      if (targetSkill == SkillId.GRIM_WARD && tick > 64 && tick < 1000 && tick % 100 != 0) return;
      if ((targetSkill == SkillId.BATTLE_CRY || targetSkill == SkillId.HOWL)
          && tick > 64 && tick % 100 != 0) return;
      Pixmap image = Pixmap.createFromFrameBuffer(0, 0, WIDTH, HEIGHT);
      try {
        PixmapIO.writePNG(sample.child(String.format("frame-%03d.png", tick)), image);
      } finally {
        image.dispose();
      }
    } finally {
      buffer.end();
    }
  }

  private static void drawTarget(World world, int target, int tick, AnimationTraceWriter trace)
      throws IOException {
    if (world.getMapper(UnitStates.class).get(target).stateList.hasState(StateId.CORPSE_NODRAW)) return;
    Vector2 position = world.getMapper(Position.class).get(target).position;
    float x = WIDTH / 2f + 16 * (position.x - position.y);
    float y = HEIGHT / 2f - 8 * (position.x + position.y - 2 * ORIGIN);
    int height = world.getMapper(Monster.class).get(target).monstats2.OverlayHeight - 1;
    Overlay overlay = world.getMapper(Overlay.class).get(target);
    drawOverlays(trace, overlay, target, tick, x, y, height, true);
    AnimationTraceProbe.beginEntity(target);
    world.getMapper(AnimationWrapper.class).get(target).animation.draw(Riiablo.batch, x, y);
    AnimationTraceProbe.endEntity();
    drawOverlays(trace, overlay, target, tick, x, y, height, false);
  }

  private static void drawItems(World world, int tick, AnimationTraceWriter trace) throws IOException {
    com.artemis.utils.IntBag entities = world.getAspectSubscriptionManager()
        .get(com.artemis.Aspect.all(Item.class, Position.class, AnimationWrapper.class)).getEntities();
    for (int i = 0; i < entities.size(); i++) {
      int id = entities.get(i);
      Vector2 position = world.getMapper(Position.class).get(id).position;
      Animation animation = world.getMapper(AnimationWrapper.class).get(id).animation;
      float x = position.x - ORIGIN;
      float y = position.y - ORIGIN;
      AnimationTraceProbe.beginEntity(id);
      animation.draw(Riiablo.batch, WIDTH / 2f + 16 * (x - y), HEIGHT / 2f - 8 * (x + y));
      AnimationTraceProbe.endEntity();
      trace.event(tick, tick, id, "ITEM_DRAW", AnimationTraceProbe.values(
          "code", world.getMapper(Item.class).get(id).item.code, "frame", animation.getFrame(),
          "x", x, "y", y));
    }
  }

  private void drawWaves(World world, int caster, int tick, AnimationTraceWriter trace)
      throws IOException {
    com.artemis.utils.IntBag entities = world.getAspectSubscriptionManager()
        .get(com.artemis.Aspect.all(Missile.class, Position.class, AnimationWrapper.class))
        .getEntities();
    for (int i = 0; i < entities.size(); i++) {
      int id = entities.get(i);
      Missile missile = world.getMapper(Missile.class).get(id);
      if (missile == null || (missile.ownerId != caster
          && !(missile.presentationOnly && (missile.skillId == SkillId.GRIM_WARD
              || missile.skillId == SkillId.FIND_POTION
              || missile.skillId == SkillId.FIND_ITEM
              || missile.missile.Missile.startsWith("grimward")
              || (missile.missile.Missile.equals("teethexplode")
                  && targetSkill == SkillId.HOLY_BOLT))))) continue;
      Vector2 position = world.getMapper(Position.class).get(id).position;
      Animation animation = world.getMapper(AnimationWrapper.class).get(id).animation;
      float x = position.x - ORIGIN;
      float y = position.y - ORIGIN;
      animation.draw(Riiablo.batch, WIDTH / 2f + 16 * (x - y), HEIGHT / 2f - 8 * (x + y));
      if (animation.getDrawableLayerCount() > 0) trace.event(tick, tick, id, "WAVE_DRAW",
          AnimationTraceProbe.values("missile", missile.missile.Missile,
              "frame", animation.getFrame(), "direction", animation.getDirection(), "x", x, "y", y));
    }
  }

  private static void drawOverlays(AnimationTraceWriter trace, Overlay root, int entity,
      int tick, float x, float y, int height, boolean preDraw) throws IOException {
    if (root == null) return;
    drawOverlay(trace, root, entity, tick, x, y, height, preDraw);
    for (Overlay layer : root.layers) drawOverlay(trace, layer, entity, tick, x, y, height, preDraw);
  }

  private static void drawOverlay(AnimationTraceWriter trace, Overlay overlay, int entity,
      int tick, float x, float y, int height, boolean preDraw) throws IOException {
    if (overlay.entry == null || !overlay.isLoaded || overlay.entry.PreDraw != preDraw) return;
    if (overlay.usesNativeRendering()) {
      x += overlay.entry.Xoffset;
      y += AuraRenderPolicy.offsetY(overlay.entry, height);
    }
    overlay.animation.draw(Riiablo.batch, x, y);
    trace.event(tick, tick, entity, "OVERLAY_DRAW", AnimationTraceProbe.values(
        "overlay", overlay.entry.overlay, "asset", overlay.entry.Filename,
        "overlay_index", Riiablo.files.Overlay.index(overlay.entry.overlay),
        "frame", overlay.animation.getFrame(), "predraw", preDraw,
        "persistent", overlay.persistent, "x", x, "y", y));
  }

  private static final class FlatGroundFactory extends EntityFactory {
    @Override public int createPlayer(com.riiablo.save.CharData data, Vector2 position) { return -1; }
    @Override public int createDynamicObject(int act, int preset, float x, float y) { return -1; }
    @Override public int createStaticObject(int act, int object, float x, float y) { return -1; }
    @Override public int createStaticObjectByClassId(int object, float x, float y) { return -1; }
    @Override public int createMonster(int monster, float x, float y) { return -1; }
    @Override public int createWarp(int index, float x, float y) { return -1; }
    @Override public int createItem(com.riiablo.item.Item item, float x, float y) { return -1; }
    @Override public int createMissile(int missile, Vector2 direction, Vector2 position) { return -1; }
  }

  private static final class WaveFactory extends ServerEntityFactory {
    final java.util.List<String> missileRows = new java.util.ArrayList<>();
    int missileBirths;

    @Override public int createItem(com.riiablo.item.Item item, float x, float y) {
      int entity = super.createItem(item, x, y);
      if (entity >= 0) Riiablo.assets.load(world.getMapper(Item.class).get(entity).flippyDescriptor);
      return entity;
    }

    @Override public int createMissile(int missile, Vector2 direction, Vector2 position, int owner) {
      return loadMissileAsset(super.createMissile(missile, direction, position, owner));
    }

    @Override public int createMissile(Missiles.Entry row, Vector2 direction, Vector2 position,
        int owner, int level) {
      return loadMissileAsset(super.createMissile(row, direction, position, owner, level));
    }

    private int loadMissileAsset(int entity) {
      if (entity >= 0) {
        missileBirths++;
        missileRows.add(world.getMapper(Missile.class).get(entity).missile.Missile);
        com.badlogic.gdx.assets.AssetDescriptor<?> asset =
            world.getMapper(Missile.class).get(entity).missileDescriptor;
        if (asset != null && !Riiablo.assets.contains(asset.fileName)) Riiablo.assets.load(asset);
      }
      return entity;
    }
  }
}
