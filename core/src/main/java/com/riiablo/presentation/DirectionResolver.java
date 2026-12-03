package com.riiablo.presentation;

import com.artemis.ComponentMapper;
import com.artemis.annotations.All;
import com.artemis.annotations.Exclude;
import com.artemis.systems.IteratingSystem;
import com.riiablo.presentation.component.AnimationWrapper;
import com.riiablo.presentation.component.ReferenceElementalEffect;
import com.riiablo.engine.server.component.Angle;
import com.riiablo.engine.server.component.Missile;
import com.riiablo.codec.Animation;
import com.riiablo.engine.Direction;
import com.badlogic.gdx.utils.IntIntMap;
import com.riiablo.logger.LogManager;
import com.riiablo.logger.Logger;

@All({Angle.class, AnimationWrapper.class})
// These sprites derive their direction from their visual trajectory. Their
// factory Angle is only a birth facing; resolving it here fights the tangent
// every two ticks and makes Hurricane wind bands flicker between directions.
@Exclude(ReferenceElementalEffect.class)
public class DirectionResolver extends IteratingSystem {
  private static final Logger log = LogManager.getLogger(DirectionResolver.class);
  private static final int STABLE_FRAMES_REQUIRED = 2;

  protected ComponentMapper<Angle> mAngle;
  protected ComponentMapper<AnimationWrapper> mAnimationWrapper;
  protected ComponentMapper<Missile> mMissile;
  protected ComponentMapper<com.riiablo.presentation.component.DruidWindFlight> mDruidWindFlight;
  protected ComponentMapper<com.riiablo.engine.server.component.SummonedPet> mSummonedPet;
  protected ComponentMapper<com.riiablo.engine.server.component.CofReference> mCofReference;

  private final IntIntMap pendingDirection = new IntIntMap();
  private final IntIntMap pendingFrames = new IntIntMap();

  @Override
  protected void process(int entityId) {
    float radians = mAngle.get(entityId).angle.angleRad();
    Animation animation = mAnimationWrapper.get(entityId).animation;
    if (mDruidWindFlight.has(entityId)) {
      animation.setDirection(NativeDruidWindPresentation.direction(
          mDruidWindFlight.get(entityId).pathDirection, animation.getNumDirections()));
      pendingDirection.remove(entityId,-1); pendingFrames.remove(entityId,0);
      return;
    }
    if (mMissile.has(entityId) && NativeMoltenBoulderPresentation.handles(mMissile.get(entityId))) {
      animation.setDirection(NativeMoltenBoulderPresentation.direction(
          mAngle.get(entityId).angle, animation.getNumDirections()));
      pendingDirection.remove(entityId, -1);
      pendingFrames.remove(entityId, 0);
      return;
    }
    int poisonDirection = mMissile.has(entityId) ? NativePoisonJavelinPresentation.direction(
        mMissile.get(entityId), mAngle.get(entityId).angle, animation.getNumDirections()) : -1;
    if (poisonDirection >= 0) {
      animation.setDirection(poisonDirection);
      pendingDirection.remove(entityId, -1);
      pendingFrames.remove(entityId, 0);
      return;
    }
    int d = Direction.radiansToDirection(radians, animation.getNumDirections());
    com.riiablo.engine.server.component.SummonedPet pet = mSummonedPet.get(entityId);
    com.riiablo.engine.server.component.CofReference reference = mCofReference.get(entityId);
    if (pet != null
        && reference != null && "BW".equals(reference.effectiveToken())
        && ((pet.skillId == com.riiablo.engine.server.skill.SkillId.BONE_PRISON
            && (reference.mode == com.riiablo.engine.Engine.Monster.MODE_NU
                || reference.mode == com.riiablo.engine.Engine.Monster.MODE_DT))
            || (pet.skillId == com.riiablo.engine.server.skill.SkillId.BONE_WALL
                && (reference.mode == com.riiablo.engine.Engine.Monster.MODE_S1
                    || reference.mode == com.riiablo.engine.Engine.Monster.MODE_NU)))) {
      // 1.10f's captured BW TR submissions select DCC direction zero in
      // prison NU/DT and wall S1/NU, independently of server path facing.
      // Keep gameplay facing without rotating these stationary client bones.
      animation.setDirection(0);
      pendingDirection.remove(entityId, -1);
      pendingFrames.remove(entityId, 0);
      return;
    }
    int current = animation.getDirection();
    // Frozen Orb's final nova ring changes direction at native callback
    // boundaries. Waiting for two stable frames makes the ice bolt render
    // with its previous tangent immediately after each radial turn.
    if (mMissile.has(entityId) && mMissile.get(entityId).frozenOrbNova) {
      animation.setDirection(d);
      pendingDirection.remove(entityId, -1);
      pendingFrames.remove(entityId, 0);
      return;
    }
    if (d == current) {
      pendingDirection.remove(entityId, -1);
      pendingFrames.remove(entityId, 0);
      return;
    }

    int pending = pendingDirection.get(entityId, -1);
    int frames = pending == d ? pendingFrames.get(entityId, 0) + 1 : 1;
    pendingDirection.put(entityId, d);
    pendingFrames.put(entityId, frames);
    if (frames < STABLE_FRAMES_REQUIRED) return;

    animation.setDirection(d);
    pendingDirection.remove(entityId, -1);
    pendingFrames.remove(entityId, 0);
    log.debug("[DIRECTION] entity={} direction={}->{} radians={} frame={}",
        entityId, current, d, radians, animation.getFrame());
  }
}
