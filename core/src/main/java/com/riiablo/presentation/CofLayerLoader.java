package com.riiablo.presentation;

import com.artemis.ComponentMapper;
import com.artemis.annotations.All;
import com.artemis.systems.IteratingSystem;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.assets.AssetDescriptor;
import com.riiablo.Riiablo;
import com.riiablo.codec.COF;
import com.riiablo.codec.DC;
import com.riiablo.codec.DC6;
import com.riiablo.codec.DCC;
import com.riiablo.codec.excel.Objects;
import com.riiablo.engine.Dirty;
import com.riiablo.engine.Engine;
import com.riiablo.presentation.component.CofComponentDescriptors;
import com.riiablo.engine.shared.component.CofDirtyComponents;
import com.riiablo.presentation.component.CofLoadingComponents;
import com.riiablo.presentation.component.CofWrapper;
import com.riiablo.presentation.component.AnimationWrapper;
import com.riiablo.engine.server.component.Class;
import com.riiablo.engine.server.component.AnimData;
import com.riiablo.engine.server.component.Casting;
import com.riiablo.engine.server.component.CofComponents;
import com.riiablo.engine.server.component.CofReference;
import com.riiablo.engine.server.event.CofChangeEvent;
import com.riiablo.engine.server.event.ModeChangeEvent;
import com.riiablo.codec.Animation;

import net.mostlyoriginal.api.event.common.Subscribe;

@All({
    CofWrapper.class, CofReference.class, Class.class,
    CofComponents.class, CofComponentDescriptors.class
})
public class CofLayerLoader extends IteratingSystem {
  private static final String TAG = "CofLayerLoader";
  private static final boolean DEBUG        = !true;
  private static final boolean DEBUG_EVENTS = DEBUG && true;

  private final StringBuilder builder = new StringBuilder(64);

  protected ComponentMapper<Class> mClass;
  protected ComponentMapper<CofWrapper> mCofWrapper;
  protected ComponentMapper<CofReference> mCofReference;
  protected ComponentMapper<CofComponents> mCofComponents;
  protected ComponentMapper<CofDirtyComponents> mCofDirtyComponents;
  protected ComponentMapper<CofLoadingComponents> mCofLoadingComponents;
  protected ComponentMapper<CofComponentDescriptors> mCofComponentDescriptors;
  protected ComponentMapper<AnimationWrapper> mAnimationWrapper;
  protected ComponentMapper<AnimData> mAnimData;
  protected ComponentMapper<Casting> mCasting;
  protected ComponentMapper<com.riiablo.engine.server.component.UnitStates> mUnitStates;
  protected ComponentMapper<com.riiablo.engine.server.component.AttributesWrapper> mAttributes;
  protected ComponentMapper<com.riiablo.engine.server.component.Object> mObject;
  @com.artemis.annotations.Wire(name = "clientContext")
  protected ClientGameplayContext clientContext ;

  @Override
  protected void process(int entityId) {
    reconcileHolyShield(entityId);
    // Dirty requests may be coalesced while a COF is removed/recreated in
    // one ECS pass. Drain them here as well as on subscription insertion.
    // Waiting only for inserted() can leave the previous mode resident.
    if (!mCofDirtyComponents.has(entityId)) return;
    loadDirtyLayers(entityId);
  }

  @Override
  protected void inserted(int entityId) {
    if (DEBUG_EVENTS) Gdx.app.debug(TAG, "inserted");
    reconcileHolyShield(entityId);
    loadDirtyLayers(entityId);
  }

  private void reconcileHolyShield(int entityId) {
    CofReference reference = mCofReference.get(entityId);
    com.riiablo.engine.server.component.UnitStates states = mUnitStates.get(entityId);
    boolean active = usesHolyShield(mClass.get(entityId).type, reference,
        mCofComponents.get(entityId).component[COF.Component.SH], states);
    // Local equipment authority also excludes broken/no-equip shields, as
    // INVENTORY_GetEquippedShield does. Remote replicas retain the SH snapshot
    // as their equipment evidence when that runtime context is unavailable.
    com.riiablo.engine.server.component.AttributesWrapper attributes = mAttributes.get(entityId);
    if (attributes != null && attributes.attrs != null
        && attributes.attrs.hasCombatShieldContext() && !attributes.attrs.combatHasShield()) {
      active = false;
    }
    CofComponentDescriptors descriptors = mCofComponentDescriptors.get(entityId);
    if (descriptors.holyShield == active) return;
    descriptors.holyShield = active;
    mCofDirtyComponents.create(entityId).flags |= 1 << COF.Component.SH;
  }

  static boolean usesHolyShield(Class.Type logicalType, CofReference reference,
      int shieldComponent, com.riiablo.engine.server.component.UnitStates states) {
    return reference.effectiveType(logicalType) == Class.Type.PLR
        && shieldComponent > CofComponents.COMPONENT_NIL
        && states != null && states.stateList != null
        && states.stateList.hasState(com.riiablo.engine.server.state.StateId.HOLYSHIELD);
  }

  private void loadDirtyLayers(int entityId) {
    if (!mCofDirtyComponents.has(entityId)) return;
    int flags = mCofDirtyComponents.get(entityId).flags;
    int requiresReload = loadDcs(entityId, flags);
    mCofDirtyComponents.remove(entityId);
    if (requiresReload != Dirty.NONE) mCofLoadingComponents.create(entityId).flags |= requiresReload;
  }

  @Subscribe
  public void onCofChanged(CofChangeEvent event) {
    if (DEBUG_EVENTS) Gdx.app.debug(TAG, "onCofChanged");
    if (event instanceof ModeChangeEvent && ((ModeChangeEvent) event).restart) {
      // Repeated attacks use a forced same-mode update only to restart the
      // action. Keep the already resident layers and reset the frame instead
      // of tearing down DCC assets and showing a blank frame while reloading.
      AnimationWrapper wrapper = mAnimationWrapper.has(event.entityId)
          ? mAnimationWrapper.get(event.entityId) : null;
      Animation animation = wrapper == null ? null : wrapper.animation;
      if (animation != null && animation.getNumFramesPerDir() > 0) {
        int frame = 0;
        Casting casting = mCasting.has(event.entityId) ? mCasting.get(event.entityId) : null;
        if (casting != null && casting.strafeInitialized) {
          int currentFrame = animation.getFrame();
          AnimData anim = mAnimData.get(event.entityId);
          int rollbackPercent = 50;
          com.riiablo.codec.excel.Skills.Entry skill = clientContext.files().skills.get(casting.skillId);
          if (skill != null && skill.Param != null && skill.Param.length > 5
              && skill.Param[5] > 0) rollbackPercent = skill.Param[5];
          int rollbackFrame = Math.max(0, currentFrame * rollbackPercent / 100);
          int attackFrame = -1;
          if (anim != null && anim.keyframes != null) {
            for (int i = 0; i < anim.keyframes.length; i++) {
              if (anim.keyframes[i] == com.riiablo.engine.Engine.KEYFRAME_ATK) {
                attackFrame = i;
                break;
              }
            }
          }
          frame = attackFrame >= 0
              ? Math.min(rollbackFrame, Math.max(0, attackFrame - 1)) : rollbackFrame;
          frame = Math.min(frame, animation.getNumFramesPerDir() - 1);
          Gdx.app.log(TAG, String.format(
              "[STRAFE_ANIM] phase=client_rollback entity=%d currentFrame=%d frame=%d "
                  + "attackFrame=%d rollbackPercent=%d frameDelta=%d",
              event.entityId, currentFrame, frame, attackFrame, rollbackPercent,
              animation.getFrameDelta()));
        }
        // Animation.setFrame is intentionally idempotent and does not reset
        // elapsed time when the requested frame already equals the current
        // frame.  A repeated Jab/Fend strike can arrive while the previous
        // presentation is still on frame zero, so use restart() for ordinary
        // attack repeats to guarantee a fresh playback window.  Strafe has a
        // native rollback frame and must retain the explicit seek.
        if (casting == null || !casting.strafeInitialized) {
          animation.restart();
          // Native Amazon Jab's repeated 1HS segments begin at A2 frame 4
          // (SequenceTbls.cpp), not at the attack marker. Keep the client
          // presentation aligned with SequenceHandler's authoritative seek.
          if (casting != null
              && casting.skillId == com.riiablo.engine.server.skill.SkillId.JAB
              && mCofReference.get(event.entityId).mode == Engine.Player.MODE_A2) {
            animation.setFrame(4);
          } else if (casting != null
              && casting.fendInitialized
              && clientContext.files() != null && clientContext.files().skills != null) {
            com.riiablo.codec.excel.Skills.Entry skill =
                clientContext.files().skills.get(casting.skillId);
            int rollbackPercent = 60;
            if (skill != null && skill.Param != null && skill.Param.length > 2
                && skill.Param[2] > 0) {
              rollbackPercent = Math.min(100, skill.Param[2]);
            }
            int maxFrame = Math.max(0, animation.getNumFramesPerDir() - 1);
            int restartFrame = maxFrame * rollbackPercent / 100;
            animation.setFrame(Math.min(restartFrame, maxFrame));
          }
          if (mObject.has(event.entityId)) {
            com.riiablo.engine.server.component.Object object = mObject.get(event.entityId);
            animation.setFrame(objectAnimationStartFrame(object == null ? null : object.base,
                mCofReference.get(event.entityId).mode, animation.getNumFramesPerDir()));
          }
        } else {
          animation.setFrame(frame);
        }
        animation.updateBox();
      }
      if (DEBUG_EVENTS) Gdx.app.debug(TAG, "restart animation without COF reload");
      return;
    }
    mCofDirtyComponents.create(event.entityId).flags |= Dirty.ALL;
  }

  private int loadDcs(int entityId, int flags) {
    int requiresReload = Dirty.NONE;

    Class.Type logicalType = mClass.get(entityId).type;
    CofReference reference = mCofReference.get(entityId);
    Class.Type type = reference.effectiveType(logicalType);
    String token = reference.effectiveToken();
    byte mode = reference.effectiveMode(logicalType);
    // REGRESSION GUARD: Town portals have no neutral visual in the shipped
    // MPQ. Their
    // authoritative ObjectP mode can transiently lag the ON CofReference
    // while a portal endpoint is restored, so keep both resolution and layer
    // loading on the real open portal asset. Keep this in sync with
    // CofResolver; removing either guard makes the portal interactable but
    // invisible when a transient NU ObjectP snapshot arrives.
    boolean townPortal = false;
    if (logicalType == Class.Type.OBJ && mObject.has(entityId)) {
      com.riiablo.engine.server.component.Object object = mObject.get(entityId);
      townPortal = object != null && object.base != null
          && (object.base.Id == com.riiablo.engine.server.object.NativeQuestObjectResolver.TOWN_PORTAL
              || object.base.Id == 60);
      if (townPortal) mode = Engine.Object.MODE_ON;
    }
    // Object.mode is the live authoritative state mirrored in ObjectP.
    // CofReference can briefly retain OP/ON from a previous transition while
    // a room snapshot restores NU; use the object snapshot for idle visuals,
    // but never replace an active OP transition.
    if (!townPortal && logicalType == Class.Type.OBJ && mode != Engine.Object.MODE_OP
        && mObject.has(entityId)) {
      com.riiablo.engine.server.component.Object object = mObject.get(entityId);
      if (object != null && object.mode >= Engine.Object.MODE_NU
          && object.mode <= Engine.Object.MODE_S5
          && object.mode != mode) {
        mode = object.mode;
      }
    }
    COF cof = mCofWrapper.get(entityId).cof;
    int[] component = mCofComponents.get(entityId).component;
    AssetDescriptor<? extends DC>[] descriptors = mCofComponentDescriptors.get(entityId).descriptors;

    // Object OP is an operation transition (for example the ten-frame shrine
    // activation animation), not a persistent idle animation.  Animation's
    // default mode is LOOP, which made a stale/missed OP snapshot visibly loop
    // forever even after the authoritative object state had settled.  Clamp
    // object operation animations to their final frame; the following ON/NU
    // mode change still replaces the COF normally.  Unit animations retain
    // their normal looping behavior.
    if (mAnimationWrapper.has(entityId)) {
      Animation animation = mAnimationWrapper.get(entityId).animation;
      if (logicalType == Class.Type.OBJ) animation.setMode(objectAnimationMode(entityId, mode));
    }

    // data\global\monsters\FK\rh\FKRHFBLA11HS.dcc
    final int start = type.PATH.length() + 4; // start after token
    builder.setLength(0);
    builder
        .append(type.PATH).append('\\')
        .append(token).append('\\')
        .append("AA").append('\\')
        .append(token).append("AABBB").append(type.getMode(mode)).append("CCC").append('.');
    for (int l = 0, size = cof.getNumLayers(); l < size; l++) {
      COF.Layer layer = cof.getLayer(l);
      int c = layer.component;
      if (!Dirty.isDirty(flags, c)) continue;
      if (!isLocalPlayer(entityId) && descriptors[c] != null) {
        // The current Animation still draws this DC until the replacement
        // composite is ready. Keep its textures alive across asynchronous loads.
        mCofComponentDescriptors.get(entityId).retired.add(descriptors[c]);
        descriptors[c] = null;
      }
      if (component[c] == CofComponents.COMPONENT_NIL) {
        requiresReload |= (1 << c);
        unload(c, descriptors);
        continue;
      } else if (component[c] == CofComponents.COMPONENT_NULL) {
        component[c] = CofComponents.COMPONENT_LIT;
      }

      String composite = Engine.getComposite(c);
      builder
          .replace(start     , start +  2, composite)
          .replace(start +  5, start +  7, composite)
          .replace(start +  7, start + 10,
              c == COF.Component.SH && mCofComponentDescriptors.get(entityId).holyShield
                  ? "HSH" : type.COMP[component[c]])
          .replace(start + 12, start + 15, layer.weaponClass);

      AssetDescriptor<? extends DC> descriptor = descriptors[c];
      String path = builder.replace(start + 16, start + 19, DCC.EXT).toString();
      // Standalone summon rows such as Valkyrie ship one-frame COFs but only
      // a NU body DCC.  Their WL/GH/etc. COFs intentionally reuse that static
      // sprite; requiring a mode-specific DCC clears the only layer as soon
      // as the pet starts moving.  Try the native NU body only for one-frame
      // COFs, preserving strict mode lookup for animated monsters.
      if (!clientContext.mpqs().contains(path) && cof.getNumFramesPerDir() <= 1
          && mode != Engine.Monster.MODE_NU) {
        String fallback = new StringBuilder(builder)
            .replace(start + 10, start + 12, type.getMode(Engine.Monster.MODE_NU))
            .replace(start + 16, start + 19, DCC.EXT)
            .toString();
        if (clientContext.mpqs().contains(fallback)) {
          Gdx.app.debug(TAG, "Reusing static NU COF layer for " + path);
          path = fallback;
        }
      }
      if (clientContext.mpqs().contains(path)) {
        descriptor = descriptors[c] = new AssetDescriptor<>(path, DCC.class);
      } else {
        path = builder.replace(start + 16, start + 19, DC6.EXT).toString();
        if (!clientContext.mpqs().contains(path) && cof.getNumFramesPerDir() <= 1
            && mode != Engine.Monster.MODE_NU) {
          String fallback = new StringBuilder(builder)
              .replace(start + 10, start + 12, type.getMode(Engine.Monster.MODE_NU))
              .replace(start + 16, start + 19, DC6.EXT)
              .toString();
          if (clientContext.mpqs().contains(fallback)) {
            Gdx.app.debug(TAG, "Reusing static NU COF layer for " + path);
            path = fallback;
          }
        }
        if (clientContext.mpqs().contains(path)) {
          descriptor = descriptors[c] = new AssetDescriptor<>(path, DC6.class);
        } else {
          // Some MonStats/COF rows advertise a component for which the
          // installed MPQ has no DCC or DC6 (for example a vine's TR layer in
          // older 1.10 data).  Do not enqueue a descriptor for a nonexistent
          // file: DC6.loadFromFile would receive a null FileHandle and crash
          // the LWJGL thread.  The remaining COF layers can still render.
          unload(c, descriptors);
          Gdx.app.error(TAG, "Missing COF component; skipping layer "
              + Engine.getComposite(c) + " for " + path);
          continue;
        }
      }

      if (DEBUG) Gdx.app.log(TAG, "Loading[" + Engine.getComposite(c) + "] " + path);
      // AssetManager keeps a reference count per load call.  Every entity
      // needs its own reference, even when another entity (for example the
      // cached local player) already loaded the same DCC.  Skipping load when
      // isLoaded() is true lets a monster release the shared asset out from
      // under the player and leaves revived monsters with missing layers.
      clientContext.assets().load(descriptor);
      if (CofLoader.requiresImmediateSequenceLayers(mCasting.get(entityId), reference)) {
        clientContext.assets().finishLoadingAsset(descriptor.fileName);
      }
      requiresReload |= (1 << c);
    }

    return requiresReload;
  }

  /**
   * Objects.txt owns the animation-loop decision for each object mode. Doors
   * use non-cycling NU/ON frames; treating every object mode as LOOP makes a
   * closed door render as an endless open/close animation even though its
   * collision mode remains NU. OP is always a one-shot transition and is
   * clamped independently of the table flag.
   */
  static Animation.Mode objectAnimationMode(Objects.Entry base, byte mode) {
    if (mode == Engine.Object.MODE_OP) return Animation.Mode.CLAMP;
    if (base != null && base.CycleAnim != null
        && mode >= 0 && mode < base.CycleAnim.length) {
      return base.CycleAnim[mode] ? Animation.Mode.LOOP : Animation.Mode.CLAMP;
    }
    // Preserve the legacy behavior for stripped/custom tables that do not
    // provide CycleAnim columns.
    return Animation.Mode.LOOP;
  }

  static int objectAnimationStartFrame(Objects.Entry base, byte mode, int frameCount) {
    if (frameCount <= 0 || base == null || base.Start == null
        || mode < 0 || mode >= base.Start.length) return 0;
    return Math.max(0, Math.min(frameCount - 1, base.Start[mode]));
  }

  static int objectAnimationFrameCount(Objects.Entry base, byte mode, int cofFrameCount) {
    if (cofFrameCount <= 0 || base == null || base.FrameCnt == null
        || mode < 0 || mode >= base.FrameCnt.length || base.FrameCnt[mode] <= 0) {
      return cofFrameCount;
    }
    return Math.min(cofFrameCount, base.FrameCnt[mode]);
  }

  /**
   * Mirrors D2Common's object animation-rate initialization. Objects.txt is
   * authoritative for FrameDelta; non-synchronized objects receive a small
   * per-unit rate variation so adjacent flames do not pulse in lockstep.
   */
  static int objectAnimationRate(Objects.Entry base, byte mode, int fallback, int unitSeed) {
    if (base == null || base.FrameDelta == null
        || mode < 0 || mode >= base.FrameDelta.length || base.FrameDelta[mode] <= 0) {
      return fallback;
    }
    int frameDelta = base.FrameDelta[mode];
    if (base.Sync) return frameDelta;
    int spread = frameDelta / 8;
    if (spread <= 0) return frameDelta;
    int random = Math.floorMod(mixObjectAnimationSeed(unitSeed), spread);
    return Math.max(0, Math.min(0x7FFF,
        random + frameDelta - frameDelta / 16));
  }

  private static int mixObjectAnimationSeed(int value) {
    value ^= value >>> 16;
    value *= 0x7feb352d;
    value ^= value >>> 15;
    value *= 0x846ca68b;
    return value ^ value >>> 16;
  }

  private Animation.Mode objectAnimationMode(int entityId, byte mode) {
    com.riiablo.engine.server.component.Object object = mObject.get(entityId);
    return objectAnimationMode(object == null ? null : object.base, mode);
  }

  void unload(int c, AssetDescriptor[] descriptors) {
    AssetDescriptor descriptor = descriptors[c];
    if (descriptor == null) return;
    descriptors[c] = null;
    releaseAsset(clientContext.assets(), descriptor);
    if (DEBUG) Gdx.app.debug(TAG, "Unloading[" + Engine.getComposite(c) + "] " + descriptor.fileName);
  }

  /** Idempotently releases a descriptor, including an asynchronously queued asset. */
  static void releaseAsset(com.badlogic.gdx.assets.AssetManager assets,
      AssetDescriptor descriptor) {
    if (descriptor == null) return;
    // A descriptor can outlive its AssetManager entry when another entity
    // releases the same shared DCC while this entity is still being refreshed.
    // AssetManager.unload throws for that stale state (and used to crash the
    // LWJGL application thread).  Treat release as idempotent: queued assets
    // are still present in contains() and are cancelled; already-removed
    // assets simply have no reference left to release.
    if (assets != null && assets.contains(descriptor.fileName)) {
      try {
        assets.unload(descriptor.fileName);
      } catch (RuntimeException ex) {
        // Asset loading is asynchronous; a completion/failure callback may
        // remove the entry between contains() and unload().  Do not let a
        // presentation resource race terminate the game loop.
        if (DEBUG_EVENTS && Gdx.app != null) {
          Gdx.app.debug(TAG, "Ignoring stale COF asset release " + descriptor.fileName, ex);
        }
      }
    }
  }

  private boolean isLocalPlayer(int entityId) {
    return clientContext.playerId() == entityId;
  }
}

