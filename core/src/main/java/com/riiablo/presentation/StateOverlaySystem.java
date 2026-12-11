package com.riiablo.presentation;

import com.artemis.ComponentMapper;
import com.artemis.annotations.All;
import com.artemis.annotations.Wire;
import com.artemis.systems.IteratingSystem;
import com.badlogic.gdx.utils.IntMap;
import com.badlogic.gdx.utils.IntSet;
import com.badlogic.gdx.math.Vector2;
import com.d2moo.common.drlg.D2Seed;
import com.d2moo.common.seed.Seed;
import com.riiablo.codec.COF;
import com.riiablo.codec.Index;
import com.riiablo.codec.Animation;
import com.riiablo.engine.Dirty;
import com.riiablo.engine.EntityFactory;
import com.riiablo.engine.server.CofManager;
import com.riiablo.engine.server.component.CofTransforms;
import com.riiablo.engine.server.component.Missile;
import com.riiablo.engine.server.component.Position;
import com.riiablo.engine.server.component.UnitStates;
import com.riiablo.engine.server.component.Velocity;
import com.riiablo.engine.server.skill.SkillId;
import com.riiablo.engine.server.state.StateId;
import com.riiablo.engine.server.state.UnitState;
import com.riiablo.presentation.component.AnimationWrapper;
import com.riiablo.presentation.component.CorpseFragment;
import com.riiablo.codec.excel.Missiles;
import com.riiablo.codec.excel.States;
import com.riiablo.logger.LogManager;
import com.riiablo.logger.Logger;

/**
 * Reconciles synchronized server states with client-side overlays.
 *
 * <p>The server remains authoritative: this system never creates a state and
 * only renders the state ids received in {@code StateP}. Native States.txt
 * overlay rows are reconciled here so reconnects and late entity snapshots
 * automatically restore presentation independently of damage events.</p>
 */
@All(UnitStates.class)
public class StateOverlaySystem extends IteratingSystem {
  private static final Logger log = LogManager.getLogger(StateOverlaySystem.class);

  protected ComponentMapper<UnitStates> mUnitStates;
  protected ComponentMapper<Position> mPosition;
  protected ComponentMapper<Missile> mMissile;
  protected ComponentMapper<Velocity> mVelocity;
  protected ComponentMapper<CorpseFragment> mCorpseFragment;
  protected ComponentMapper<CofTransforms> mCofTransforms;
  protected ComponentMapper<AnimationWrapper> mAnimationWrapper;
  protected ComponentMapper<com.riiablo.engine.server.component.Monster> mMonster;
  protected ComponentMapper<com.riiablo.engine.server.component.Player> mPlayer;
  protected ComponentMapper<com.riiablo.engine.server.component.SummonedPet> mSummonedPet;
  @Wire protected OverlayManager overlays;
  @Wire protected CofManager cofs;
  @Wire(name = "clientContext")
  protected ClientGameplayContext clientContext ;

  private final IntSet missingOverlayLogged = new IntSet();
  private final IntMap<byte[]> weaponBaseTransforms = new IntMap<>();
  private final IntMap<byte[]> weaponAppliedTransforms = new IntMap<>();
  private final IntSet coldTransformActive = new IntSet();
  private final IntMap<IntSet> overlayStates = new IntMap<>();
  private final com.badlogic.gdx.utils.IntIntMap enchantRevisions = new com.badlogic.gdx.utils.IntIntMap();
  private final IntSet summonSpawnOverlays = new IntSet();
  private final com.badlogic.gdx.utils.IntIntMap cycloneCounts = new com.badlogic.gdx.utils.IntIntMap();
  private final com.badlogic.gdx.utils.IntIntMap cycloneRevisions = new com.badlogic.gdx.utils.IntIntMap();
  private final NativeBoneArmorPresentation boneArmor = new NativeBoneArmorPresentation();
  private final D2Seed corpseSearchBloodSeed = new D2Seed(0xF131, 666);

  /** Native States.txt owns curse/buff visuals; damage is not required to display a state. */
  private void reconcileStateOverlays(int entity, UnitStates states) {
    IntSet previous = overlayStates.get(entity);
    if (previous == null) { previous = new IntSet(); overlayStates.put(entity, previous); }
    IntSet active = new IntSet();
    for (UnitState state : states.stateList.getStates()) {
      if (state.expired) continue;
      int id = state.stateId;
      // Progressive Assassin charges are rendered as one layer per charge by
      // ProgressiveChargePresentationSystem. Do not install the aggregate
      // States.txt overlay here (it would add an extra fourth visual).
      if (id >= StateId.PROGRESSIVE_DAMAGE && id <= StateId.PROGRESSIVE_LIGHTNING)
        continue;
      active.add(id);
      if (id == StateId.CORPSE_NOSELECT
          && (state.skillId == SkillId.FIND_POTION || state.skillId == SkillId.FIND_ITEM)
          && !previous.contains(id)) {
        playCorpseSearchBlood(entity, state.skillId);
      }
      States.Entry definition = clientContext.files() == null || clientContext.files().States == null
          ? null : clientContext.files().States.get(id);
      if (id == StateId.BONEARMOR) {
        boneArmor.reconcile(entity, state, clientContext.files(), overlays);
        continue;
      }
      if (id == StateId.CYCLONEARMOR) {
        int count = NativeCycloneArmorPresentation.count(state);
        // Retail rebuilds every pair on a count increase; loss only removes
        // the higher groups and keeps the surviving animation clocks.
        if (count > cycloneCounts.get(entity, 0)
            || state.presentationRevision != cycloneRevisions.get(entity, -1))
          overlays.clearPersistent(entity, id);
        overlays.reconcilePersistent(entity, id,
            NativeCycloneArmorPresentation.overlays(clientContext.files(), definition, count));
        cycloneCounts.put(entity, count);
        cycloneRevisions.put(entity, state.presentationRevision);
        continue;
      }
      if (NativeFeralMaulPresentation.handles(id)) {
        // setfunc16 overlay1..4 are FRONT/BACK range endpoints, not four
        // simultaneous layers. Reconcile the selected pair without restarting
        // a layer when only the state duration/charge count has refreshed.
        overlays.reconcilePersistent(entity, id,
            NativeFeralMaulPresentation.overlays(clientContext.files(), definition, state));
        continue;
      }
      boolean mapped = false;
      boolean deferPersistent = false;
      if (definition != null) {
        if (definition.aura && !previous.contains(id)) {
          SpatialAudio.play(world, clientContext, entity, definition.onSound, true);
        }
        boolean activation = !previous.contains(id);
        if (id == StateId.ENCHANT) {
          activation |= enchantRevisions.get(entity, -1) != state.presentationRevision;
          enchantRevisions.put(entity, state.presentationRevision);
        }
        // These captured effects play the hit overlay before the persistent marker.
        boolean howl = id == StateId.TERROR && state.skillId == SkillId.HOWL;
        deferPersistent = (id == StateId.DIMVISION || id == StateId.AMPLIFYDAMAGE
            || id == StateId.WEAKEN || howl)
            && definition.castOverlay != null
            && !definition.castOverlay.isEmpty()
            && (activation || overlays.isOneShotActive(entity, definition.castOverlay));
        for (String overlay : definition.overlays) {
          if (overlay == null || overlay.isEmpty()) continue;
          if (!deferPersistent) overlays.setPersistent(entity, id, overlay);
          mapped = true;
        }
        if (activation && definition.castOverlay != null && !definition.castOverlay.isEmpty())
          overlays.set(entity, definition.castOverlay);
      }
      if (!mapped) {
        String fallback = resolveOverlayId(id);
        if (fallback != null && !deferPersistent) overlays.setPersistent(entity, id, fallback);
      }
    }
    for (IntSet.IntSetIterator it = previous.iterator(); it.hasNext;) {
      int id = it.next();
      if (active.contains(id)) continue;
      overlays.clearPersistent(entity, id);
      States.Entry definition = clientContext.files() == null || clientContext.files().States == null
          ? null : clientContext.files().States.get(id);
      if (definition != null && definition.removeOverlay != null && !definition.removeOverlay.isEmpty())
        overlays.set(entity, definition.removeOverlay);
    }
    overlayStates.put(entity, active);
    if (!active.contains(StateId.BONEARMOR)) boneArmor.removed(entity);
    if (!active.contains(StateId.ENCHANT)) enchantRevisions.remove(entity, -1);
    if (!active.contains(StateId.CYCLONEARMOR)) {
      cycloneCounts.remove(entity, 0);
      cycloneRevisions.remove(entity, -1);
    }
  }

  private void playCorpseSearchBlood(int entity, int skillId) {
    EntityFactory factory = world.getRegistered("factory");
    Position corpse = mPosition.get(entity);
    if (factory == null || corpse == null || clientContext.files() == null) return;
    Missiles.Entry small = clientContext.files().Missiles.get("blood1");
    Missiles.Entry large = clientContext.files().Missiles.get("blood2");
    if (small == null || large == null) return;

    // Both corpse searches emitted five fragments at the corpse, with varying assets
    // and headings. Keep the cosmetic rolls independent of combat RNG.
    for (int i = 0; i < 5; i++) {
      Missiles.Entry row = Seed.rollLimitedRandomNumber(corpseSearchBloodSeed, 2) == 0 ? small : large;
      Vector2 facing = new Vector2(1, 0).rotateDeg(45 * Seed.rollLimitedRandomNumber(corpseSearchBloodSeed, 8));
      Vector2 at = corpse.position.cpy();
      int child = factory instanceof ClientEntityFactory
          ? ((ClientEntityFactory) factory).createMissilePresentation(row, facing, at)
          : factory.createMissile(row, facing, at, -1);
      if (child < 0 || !mMissile.has(child)) continue;
      Missile visual = mMissile.get(child);
      visual.authoritative = false;
      visual.presentationOnly = true;
      visual.skillId = skillId;
      mCorpseFragment.create(child).lifetimeFrames = row.Range;
      NativeCorpseFragmentPresentation.velocity(row, facing, mVelocity.get(child).velocity);
    }
  }

  @Override
  protected void process(int entityId) {
    UnitStates states = mUnitStates.get(entityId);
    if (states == null || states.stateList == null) return;

    if (mSummonedPet.has(entityId) && !summonSpawnOverlays.contains(entityId)) {
      com.riiablo.codec.excel.NativeSkills.Entry skill = clientContext.files().NativeSkills.get(
          mSummonedPet.get(entityId).skillId);
      if (skill != null) {
        String overlay = skill.string("sumoverlay");
        if (overlay != null && !overlay.isEmpty()) overlays.set(entityId, overlay);
      }
      summonSpawnOverlays.add(entityId);
    }

    reconcileStateOverlays(entityId, states);
    reconcileWeaponTransforms(entityId, states);
    reconcileColdTransform(entityId, stateColorShift(states));
  }

  /** Native elemental presentation: COLD/FREEZE blue or POISON green. */
  private void reconcileColdTransform(int entityId, int colorShift) {
    boolean active = colorShift >= 0;
    if (!active) {
      if (!coldTransformActive.remove(entityId)) return;
      byte[] baseTransforms = mCofTransforms.has(entityId)
          ? mCofTransforms.get(entityId).transform : null;
      restoreAnimationTransforms(entityId, baseTransforms);
      return;
    }

    // State colors are PL2 hue variations, not packed item transforms.
    // Writing cblu into CofTransforms dispatches a TransformChangeEvent that
    // can run after this system and replace the PL2 state tint with the
    // unit's ordinary component colors.  Leave the authoritative component
    // transforms untouched and apply the state palette only to rendered
    // animation layers.
    coldTransformActive.add(entityId);
    applyAnimationTransform(entityId, colorShift);
  }

  private int elementalColorShift(UnitStates states) {
    boolean cold = states.stateList.hasState(StateId.COLD);
    boolean freezeActive = states.stateList.hasState(StateId.FREEZE);
    boolean poison = states.stateList.hasState(StateId.POISON);
    if (!cold && !freezeActive && !poison) return -1;
    // The stock COLD/FREEZE rows carry blue=1 and colorshift=108.  The
    // renderer's HueVariations table is stored in the palette's BGR order;
    // row 100 therefore produces the orange-brown tint seen in-game, while
    // row 108 is purple.  Native unit blue state presentation uses the dark
    // blue HueVariations row 107.  Poison remains the native green row 104.
    int fallback = cold || freezeActive ? 107 : 104;
    if (cold || freezeActive || clientContext.files() == null || clientContext.files().States == null) {
      return fallback;
    }
    States.Entry best = null;
    if (poison) {
      States.Entry poisonEntry = clientContext.files().States.get("poison");
      if (poisonEntry != null && (best == null || poisonEntry.colorPriority > best.colorPriority)) {
        best = poisonEntry;
      }
    }
    return best == null ? fallback : best.colorShift;
  }

  /** Native States.txt colorshift, including Revive's black/gray palette. */
  int stateColorShift(UnitStates states) {
    int elemental = elementalColorShift(states);
    if (!states.stateList.hasState(StateId.REVIVE)) return elemental;
    States table = clientContext.files() == null ? null : clientContext.files().States;
    States.Entry revive = table == null ? null : table.get(StateId.REVIVE);
    if (revive == null) return elemental;
    // Keep the established cold/poison hue policy; Revive is the resident
    // base state and yields to elemental states with a higher color priority.
    if (elemental >= 0) {
      for (int id : new int[] {StateId.COLD, StateId.FREEZE, StateId.POISON}) {
        States.Entry row = table.get(id);
        if (states.stateList.hasState(id) && row != null
            && row.colorPriority > revive.colorPriority) return elemental;
      }
    }
    return revive.colorShift;
  }

  /** Applies the native PL2 hue row directly to loaded animation layers. */
  private void applyAnimationTransform(int entityId, int colorShift) {
    if (mAnimationWrapper == null || !mAnimationWrapper.has(entityId)
        || clientContext.colormaps() == null) return;
    Index transform = clientContext.colormaps().getStateTransform(colorShift);
    if (transform == null) return;
    Animation animation = mAnimationWrapper.get(entityId).animation;
    COF cof = animation.getCOF();
    if (cof == null) return;
    for (int i = 0; i < cof.getNumLayers(); i++) {
      int component = cof.getLayer(i).component;
      Animation.Layer layer = animation.getLayer(component);
      if (layer != null) layer.setTransform(transform, 1);
    }
  }

  private void restoreAnimationTransforms(int entityId, byte[] original) {
    if (mAnimationWrapper == null || !mAnimationWrapper.has(entityId)) return;
    Animation animation = mAnimationWrapper.get(entityId).animation;
    COF cof = animation.getCOF();
    if (cof == null) return;
    for (int i = 0; i < cof.getNumLayers(); i++) {
      int component = cof.getLayer(i).component;
      Animation.Layer layer = animation.getLayer(component);
      if (layer != null) {
        byte transform = original != null && component < original.length
            ? original[component] : CofTransforms.TRANSFORM_NULL;
        MonsterTransform.apply(layer,
            mMonster.has(entityId) ? mMonster.get(entityId) : null, transform);
      }
    }
  }

  /** States.txt venomclaws itemtrans=cgrn, applied to both weapon layers. */
  private void reconcileWeaponTransforms(int entityId, UnitStates states) {
    if (!mCofTransforms.has(entityId)) return;
    boolean venom = states.stateList.getState(StateId.VENOMCLAWS) != null;
    boolean enchant = states.stateList.getState(StateId.ENCHANT) != null;
    byte[] current = mCofTransforms.get(entityId).transform;
    byte[] original = weaponBaseTransforms.get(entityId);
    byte[] applied = weaponAppliedTransforms.get(entityId);
    int[] hands = {COF.Component.RH, COF.Component.LH};
    if (original == null) {
      if (!venom && !enchant) return;
      original = new byte[] {current[hands[0]], current[hands[1]]};
      applied = original.clone();
      weaponBaseTransforms.put(entityId, original);
      weaponAppliedTransforms.put(entityId, applied);
    }
    int flags = Dirty.NONE;
    for (int i = 0; i < hands.length; i++) {
      int hand = hands[i];
      if (current[hand] != applied[i]) original[i] = current[hand];
      byte desired = original[i];
      if (venom) desired = venomPackedTransform(clientContext);
      if (enchant) {
        boolean weapon = true;
        if (mPlayer.has(entityId) && mPlayer.get(entityId).data != null) {
          com.riiablo.item.Item item = mPlayer.get(entityId).data.getItems().getEquipped(
              i == 0 ? com.riiablo.item.BodyLoc.RARM : com.riiablo.item.BodyLoc.LARM);
          // A late network snapshot can expose the player before its item
          // container is populated.  States.txt's itemtype=weap is rendered
          // on the weapon layers; do not silently suppress Enchant while the
          // equipment snapshot is still empty.
          weapon = item == null || item.isBase(com.riiablo.codec.excel.Weapons.Entry.class);
        }
        if (weapon) desired = packedTransform(clientContext, "cred");
      }
      applied[i] = desired;
      flags |= cofs.setTransform(entityId, hand, desired);
      // COF transform changes are asynchronous.  Apply the same packed
      // transform to the resident weapon layer immediately; otherwise the
      // current frame remains uncoloured until a later COF rebuild (and may
      // be overwritten by the next equipment snapshot).
      if (enchant && desired != CofTransforms.TRANSFORM_NULL
          && mAnimationWrapper.has(entityId)) {
        Animation.Layer layer = mAnimationWrapper.get(entityId).animation.getLayer(hand);
        if (layer != null) layer.setTransform(desired);
      }
    }
    cofs.updateTransform(entityId, flags);
    if (!venom && !enchant) {
      weaponBaseTransforms.remove(entityId);
      weaponAppliedTransforms.remove(entityId);
    }
  }


  static byte venomPackedTransform(ClientGameplayContext context) {
    if (context == null || context.files() == null || context.files().colors == null) {
      return CofTransforms.TRANSFORM_NULL;
    }
    int color = context.files().colors.index("cgrn") + 1;
    return color > 0 && color < 32
        ? (byte) color : CofTransforms.TRANSFORM_NULL;
  }


  private static byte packedTransform(ClientGameplayContext context, String name) {
    if (context == null || context.files() == null || context.files().colors == null)
      return CofTransforms.TRANSFORM_NULL;
    int color = context.files().colors.index(name) + 1;
    return color > 0 && color < 32 ? (byte) color : CofTransforms.TRANSFORM_NULL;
  }

  @Override
  protected void removed(int entityId) {
    boneArmor.removed(entityId);
    cycloneCounts.remove(entityId, 0);
    cycloneRevisions.remove(entityId, -1);
    enchantRevisions.remove(entityId, -1);
    summonSpawnOverlays.remove(entityId);
    IntSet previous = overlayStates.remove(entityId);
    if (previous != null && overlays != null) {
      for (IntSet.IntSetIterator it = previous.iterator(); it.hasNext;)
        overlays.clearPersistent(entityId, it.next());
    }
    weaponBaseTransforms.remove(entityId);
    weaponAppliedTransforms.remove(entityId);
    coldTransformActive.remove(entityId);
  }

  /** Resolve only overlays present in the loaded native table. */
  private String resolveOverlayId(int stateId) {
    String[] candidates;
    switch (stateId) {
      case StateId.DIMVISION:
        // Overlay.txt's native key is "cursedimvision"; its Filename is
        // CurseDimVisionEffect. Keep filename/mod aliases after the native
        // key because Excel lookups are case-sensitive.
        candidates = new String[] {
            "cursedimvision", "CurseDimVisionEffect", "CurseDimVision",
            "dimvision", "dimvisionoverlay", "curse"
        };
        break;
      case StateId.SLOWMISSILES:
        candidates = new String[] {"innersight"};
        break;
      case StateId.BLADESHIELD:
        candidates = new String[] {"bladeshield"};
        break;
      case StateId.FRENZY:
        candidates = new String[] {"frenzy"};
        break;
      case StateId.BERSERK:
        candidates = new String[] {"berserkfront", "berserkback"};
        break;
      case StateId.BATTLEORDERS:
        candidates = new String[] {"battleorders"};
        break;
      case StateId.BATTLECOMMAND:
        candidates = new String[] {"battlecommand"};
        break;
      case StateId.SHOUT:
        candidates = new String[] {"shout"};
        break;
      case StateId.BATTLECRY:
        candidates = new String[] {"battlecry"};
        break;
      case StateId.CONVERSION:
        // The native row is "conversionaura" and points at Conversion.dcc.
        // Keep filename/lower-case aliases as compatibility fallbacks.
        candidates = new String[] {"conversionaura", "Conversion", "conversion"};
        break;
      case StateId.FROZENARMOR:
        candidates = new String[] {"frozenarmor"};
        break;
      case StateId.SHIVERARMOR:
        candidates = new String[] {"shiverarmor"};
        break;
      case StateId.CHILLINGARMOR:
        candidates = new String[] {"chillarmor", "chillingarmor"};
        break;
      case StateId.VALKYRIE:
        // The retail filename is misspelled "ValkarieGlow".  Keep the
        // correctly-spelled aliases for data packs that fixed the typo.
        candidates = new String[] {"ValkarieGlow", "ValkyrieGlow", "valkyrieglow"};
        break;
      case StateId.SHRINE_ARMOR:
        candidates = new String[] {"shrine_armor"};
        break;
      case StateId.SHRINE_COMBAT:
        candidates = new String[] {"shrine_combat"};
        break;
      case StateId.SHRINE_RESIST_LIGHTNING:
        candidates = new String[] {"shrine_resist_lightning"};
        break;
      case StateId.SHRINE_RESIST_FIRE:
        candidates = new String[] {"shrine_resist_fire"};
        break;
      case StateId.SHRINE_RESIST_COLD:
        candidates = new String[] {"shrine_resist_cold"};
        break;
      case StateId.SHRINE_RESIST_POISON:
        candidates = new String[] {"shrine_resist_poison"};
        break;
      case StateId.SHRINE_SKILL:
        candidates = new String[] {"shrine_skill"};
        break;
      case StateId.SHRINE_MANA_REGEN:
        candidates = new String[] {"shrine_mana_regen"};
        break;
      case StateId.SHRINE_STAMINA:
        candidates = new String[] {"shrine_stamina"};
        break;
      case StateId.SHRINE_EXPERIENCE:
        candidates = new String[] {"shrine_experience"};
        break;
      default:
        return null;
    }
    for (String candidate : candidates) {
      if (clientContext.files() == null || clientContext.files().Overlay == null) return null;
      if (clientContext.files().Overlay.get(candidate) != null) return candidate;
      // Overlay.txt keys are case-sensitive in the Java index, while MPQ
      // filenames and some 1.10 table variants are not.  Resolve aliases by
      // key or filename before giving up on a valid native overlay.
      for (com.riiablo.codec.excel.Overlay.Entry row : clientContext.files().Overlay) {
        if (row == null) continue;
        if ((row.overlay != null && row.overlay.equalsIgnoreCase(candidate))
            || (row.Filename != null && row.Filename.equalsIgnoreCase(candidate))) {
          return row.overlay;
        }
      }
      // The stock shrine DCCs are present in the MPQ even in a few trimmed
      // Overlay.txt packs. OverlayManager supplies the canonical row in that
      // case, so do not suppress the request here.
      if (candidate.regionMatches(true, 0, "shrine_", 0, 7)) return candidate;
    }
    if (!missingOverlayLogged.contains(stateId)) {
      missingOverlayLogged.add(stateId);
      log.warn("[STATE_PRESENTATION] state={} result=no_overlay_mapping candidates={}",
          StateId.getName(stateId), java.util.Arrays.toString(candidates));
    }
    return null;
  }
}

