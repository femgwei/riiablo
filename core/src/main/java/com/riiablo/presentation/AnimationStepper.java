package com.riiablo.presentation;

import com.artemis.ComponentMapper;
import com.artemis.annotations.All;
import com.artemis.systems.IntervalIteratingSystem;
import com.riiablo.engine.SimulationClock;
import com.riiablo.presentation.component.AnimationWrapper;
import com.riiablo.codec.AnimationTraceProbe;
import com.riiablo.engine.server.component.AnimData;
import com.riiablo.engine.server.component.Item;
import com.riiablo.engine.server.component.Missile;
import com.riiablo.engine.server.component.Sequence;
import com.riiablo.engine.server.component.UnitStates;
import com.riiablo.engine.server.state.StateId;

@All(AnimationWrapper.class)
public class AnimationStepper extends IntervalIteratingSystem {
  protected ComponentMapper<AnimationWrapper> mAnimationWrapper;
  protected ComponentMapper<Item> mItem;
  protected ComponentMapper<Missile> mMissile;
  protected ComponentMapper<com.riiablo.presentation.component.ReferenceElementalEffect> mReferenceElementalEffect;
  protected ComponentMapper<com.riiablo.presentation.component.CorpseFragment> mCorpseFragment;
  protected ComponentMapper<AnimData> mAnimData;
  protected ComponentMapper<Sequence> mSequence;
  protected ComponentMapper<com.riiablo.engine.server.component.CofReference> mCofReference;
  protected ComponentMapper<com.riiablo.engine.server.component.Casting> mCasting;
  protected ComponentMapper<UnitStates> mUnitStates;
  protected ComponentMapper<com.riiablo.engine.server.component.SummonedPet> mSummonedPet;
  protected ComponentMapper<com.riiablo.engine.server.component.Object> mObject;
  protected ComponentMapper<com.riiablo.presentation.component.CofWrapper> mCofWrapper;
  protected ComponentMapper<com.riiablo.engine.shared.component.CofDirtyComponents> mCofDirty;
  protected ComponentMapper<com.riiablo.presentation.component.CofLoadingComponents> mCofLoading;

  public AnimationStepper() {
    super(null, SimulationClock.STEP_SECONDS);
  }

  @Override
  protected void process(int entityId) {
    AnimationWrapper wrapper = mAnimationWrapper.get(entityId);
    if (wrapper == null || wrapper.animation == null) return;
    // The reference sprite clock applies its own FPS, intro/loop and fade.
    if (mReferenceElementalEffect.has(entityId)) return;
    int before = wrapper.animation.getFrame();
    String phase = "update";
    try {

    // Ground items use a standalone DC6 flippy animation.  COF/DCC loading
    // markers belong to composite units only; allowing them to gate a flippy
    // can leave a dropped coin permanently on an intermediate bounce frame.
    if (mItem.has(entityId) || mMissile.has(entityId)) {
      phase = "standalone";
      if (mMissile.has(entityId)) {
        Missile missile = mMissile.get(entityId);
        if (mCorpseFragment.has(entityId)) {
          NativeCorpseFragmentPresentation.initialize(missile, wrapper.animation);
          return;
        }
        if (NativeDruidWindPresentation.handles(missile)) {
          NativeDruidWindPresentation.initialize(missile, wrapper.animation);
          return;
        }
        if (NativeInfernoPresentation.handles(missile)) {
          NativeInfernoPresentation.initialize(missile, wrapper.animation);
          return;
        }
        if (NativeMoltenBoulderPresentation.handles(missile)) {
          if (!missile.authoritative
              && com.riiablo.engine.server.missile.NativeMoltenBoulder.isEmerge(missile.missile))
            missile.clientFrame = Math.max(missile.nativeFrame, missile.clientFrame + 1);
          NativeMoltenBoulderPresentation.initialize(missile, wrapper.animation);
          return;
        }
        if (NativeFirestormPresentation.handles(missile)) {
          NativeFirestormPresentation.initialize(missile, wrapper.animation);
          return;
        }
        if (NativePoisonJavelinPresentation.ownsClock(missile)
            || MissileLoader.isBoneSpearTrail(missile.missile)
            || missile.authoritative
                && com.riiablo.engine.server.missile.NativeBoneSpearMotion.handles(missile.missile)) {
          // Movement / client lifetime already advanced this tick. Seeking
          // that age avoids an extra frame after first or delayed DCC load.
          MissileLoader.initializePlayback(missile, missile.missile,
              wrapper.animation, missile.missile.RandStart);
          return;
        }
        if (com.riiablo.engine.server.missile.NativeFrozenOrbMotion.handles(missile.missile)) {
          wrapper.animation.updateNativeFrames(1);
          return;
        }
        if (NativeGroundFirePresentation.handles(missile)) {
          int remaining = missile.authoritative && !missile.presentationOnly
              && missile.persistent
              ? missile.remainingFrames
              : NativeGroundFirePresentation.remainingFrames(missile);
          NativeGroundFirePresentation.update(missile, wrapper.animation,
              remaining,
              SimulationClock.STEP_SECONDS);
          return;
        }
      }
      if (mItem.has(entityId)) wrapper.animation.updateNativeFrames(1);
      else wrapper.animation.update(SimulationClock.STEP_SECONDS);
      return;
    }

    // Mode resolution and DCC publication are asynchronous. Keep every action
    // on its resident frame until the selected composite is ready; otherwise
    // an attack's rate advances the previous walk/idle layers while loading.
    com.riiablo.presentation.component.CofWrapper cof = mCofWrapper.get(entityId);
    if (mCofDirty.has(entityId) || mCofLoading.has(entityId)
        || cof != null && cof.cof != wrapper.animation.getCOF()) {
      phase = "waiting_for_cof";
      return;
    }

    UnitStates states = mUnitStates.get(entityId);
    if (states != null && states.stateList != null
        && states.stateList.hasState(StateId.FREEZE)) {
      // The authoritative server freezes AnimData as well. Keep the client
      // presentation on the current frame instead of continuing to animate
      // a monster whose world position is already stationary.
      phase = "frozen";
      return;
    }

    Sequence sequence = mSequence.get(entityId);
    com.riiablo.engine.server.component.CofReference reference = mCofReference.get(entityId);
    if (reference != null && reference.sequenceFrame >= 0) {
      phase = "sequence_cursor";
      int count = wrapper.animation.getNumFramesPerDir();
      if (count > 0) wrapper.animation.setFrame(Math.min(count - 1, reference.sequenceFrame));
      return;
    }
    AnimData animData = mAnimData.get(entityId);
    if (animData != null && states != null && states.stateList != null
        && states.stateList.hasState(StateId.DECREPIFY)) {
      // AnimStepper already applies the state's rate to the authoritative
      // cursor. Independent base-rate playback made cursed walk/attack
      // sprites advance faster than their movement and hit clock. Retain
      // fractional progress so removing the curse resumes without a jump.
      int count = wrapper.animation.getNumFramesPerDir();
      if (count > 0) {
        int rate = animData.override >= 0 ? animData.override : animData.speed;
        wrapper.animation.setFrameDelta(Math.max(1, rate));
        float cursor = Math.max(0f, Math.min(count - 1f / 256f, animData.frame / 256f));
        wrapper.animation.seek(cursor * wrapper.animation.getFrameDuration());
      }
      phase = "decrepify_cursor";
      return;
    }
    com.riiablo.engine.server.component.Casting cast = mCasting.get(entityId);
    boolean inferno = cast != null && cast.monInferno != null
        && (cast.monInferno.started || cast.monInferno.horrorSequence);
    com.riiablo.engine.server.component.SummonedPet trap = mSummonedPet.get(entityId);
    // Bone Wall's captured S1 includes every frame 0..23. Its authoritative
    // integer cursor avoids float playback repeating 14 and skipping 15.
    boolean boneWallBirth = trap != null
        && trap.skillId == com.riiablo.engine.server.skill.SkillId.BONE_WALL
        && reference != null && reference.mode == com.riiablo.engine.Engine.Monster.MODE_S1;
    // The captured dagger A1 includes frame 15, which float tick accumulation
    // skips at the base rate. Follow the same integer clock as its hit event.
    boolean poisonDaggerAttack = cast != null
        && cast.skillId == com.riiablo.engine.server.skill.SkillId.POISON_DAGGER
        && sequence != null && sequence.mode1 == com.riiablo.engine.Engine.Player.MODE_A1
        && reference != null && reference.mode == com.riiablo.engine.Engine.Player.MODE_A1;
    if (animData != null && ((trap != null && trap.infernoChanneling)
        || boneWallBirth || poisonDaggerAttack || inferno || sequence != null && (sequence.nativeMonster != null || sequence.nativeJab || sequence.nativeSubmerge || sequence.nativeFrogHidden || sequence.nativeDiabRun || sequence.nativeDeathMaul || sequence.nativeMummy))) {
      // SQ presentation follows the authoritative source-frame mapping.
      // In particular Submerge reverses S1 and holds at zero; looping the
      // resident emergence COF forward would show the opposite action.
      int frameCount = wrapper.animation.getNumFramesPerDir();
      if (frameCount > 0) {
        int frame = Math.max(0, Math.min(frameCount - 1, animData.frame >>> 8));
        wrapper.animation.setFrame(frame);
      }
      phase = "native_sequence";
      return;
    }

    // CofLayerCacher only runs while assets are loading. Resident COFs must
    // follow live authoritative rates too, including recovery from zero and
    // clearing an attack/movement override. Do not restart fractional playback.
    // Objects retain Objects.txt's per-unit visual rates set by the cacher.
    if (animData != null && !mObject.has(entityId)) {
      int rate = Math.max(0, animData.override >= 0 ? animData.override : animData.speed);
      if (wrapper.animation.getFrameDelta() != rate) wrapper.animation.setFrameDelta(rate);
    }
    wrapper.animation.update(SimulationClock.STEP_SECONDS);
    } finally {
      com.riiablo.engine.server.component.CofReference reference = mCofReference.get(entityId);
      AnimationTraceProbe.record("ANIMATION_STEP", AnimationTraceProbe.values(
          "phase", phase,
          "frame_before", before,
          "frame_after", wrapper.animation.getFrame(),
          "frame_delta", wrapper.animation.getFrameDelta(),
          "mode_id", reference == null ? null : reference.mode,
          "token", reference == null ? null : reference.effectiveToken()));
    }
  }
}
