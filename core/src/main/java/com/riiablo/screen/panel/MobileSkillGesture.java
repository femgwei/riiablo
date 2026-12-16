package com.riiablo.screen.panel;

import com.badlogic.gdx.scenes.scene2d.InputEvent;
import com.badlogic.gdx.scenes.scene2d.InputListener;
import com.badlogic.gdx.utils.TimeUtils;
import com.riiablo.widget.HotkeyButton;

/** One skill finger, independent of the joystick's pointer number. No deferred timer callbacks. */
final class MobileSkillGesture extends InputListener {
  private static final long LONG_PRESS = 500_000_000L;
  private final MobileControls controls;
  private HotkeyButton slot;
  private int pointer = -1;
  private float startX, startY;
  private long downAt;
  private boolean consumed;
  private boolean holding, aiming;

  MobileSkillGesture(MobileControls controls) { this.controls = controls; }

  @Override public boolean touchDown(InputEvent event, float x, float y, int id, int button) {
    if (slot != null || !controls.acceptsSkillInput()) return false;
    slot = (HotkeyButton) event.getListenerActor();
    pointer = id;
    startX = x;
    startY = y;
    downAt = TimeUtils.nanoTime();
    consumed = holding = aiming = false;
    return true;
  }

  void update(long now) {
    if (slot == null) return;
    if (!controls.acceptsSkillInput()) {
      cancel();
    } else if (!consumed && now - downAt >= LONG_PRESS) {
      consumed = true;
      controls.chooseSkill(slot);
    }
  }

  @Override public void touchDragged(InputEvent event, float x, float y, int id) {
    if (slot == null || pointer != id) return;
    update(TimeUtils.nanoTime());
    if (slot == null) return;
    if (aiming) {
      controls.dragAim(event.getStageX(), event.getStageY());
      return;
    }
    if (consumed) return;
    float dx = x - startX, dy = y - startY;
    if (dy >= 32f && Math.abs(dx) <= dy) {
      consumed = true;
      holding = controls.beginHold(slot);
    } else if (dx <= -32f && -dx > Math.abs(dy)) {
      consumed = true;
      aiming = controls.beginAim(slot, event.getStageX(), event.getStageY());
    } else if (dx > 24f || (dy < -24f && -dy > Math.abs(dx))) {
      consumed = true;
    }
  }

  @Override public void touchUp(InputEvent event, float x, float y, int id, int button) {
    if (slot == null || pointer != id) return;
    if (event.isTouchFocusCancel()) {
      cancel();
      return;
    }
    update(TimeUtils.nanoTime());
    HotkeyButton released = slot;
    boolean tap = released != null && !consumed && Math.abs(x - startX) <= 24f
        && Math.abs(y - startY) <= 24f;
    if (aiming) {
      aiming = false;
      controls.releaseAim(event.getStageX(), event.getStageY());
    }
    cancel();
    if (tap) controls.tapSkill(released);
  }

  void cancel() {
    if (aiming) controls.cancelAim();
    if (holding) controls.endHold();
    slot = null;
    pointer = -1;
    consumed = holding = aiming = false;
  }
}
