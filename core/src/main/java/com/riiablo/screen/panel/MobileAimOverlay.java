package com.riiablo.screen.panel;

import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.scenes.scene2d.Group;
import com.badlogic.gdx.scenes.scene2d.Stage;
import com.badlogic.gdx.scenes.scene2d.Touchable;
import com.badlogic.gdx.utils.Align;
import com.riiablo.Riiablo;
import com.riiablo.engine.client.CursorMovementSystem.TouchAim;
import com.riiablo.engine.client.MobileAim.Drag;
import com.badlogic.gdx.graphics.Color;
import com.riiablo.graphics.BlendMode;
import com.riiablo.graphics.PaletteIndexedBatch;
import com.riiablo.widget.Label;

/** Non-intercepting second stick. All geometry is in HUD units. */
final class MobileAimOverlay extends Group {
  private final TouchAim aim;
  private final Label hint;
  private final Color gold = Riiablo.colors.gold;
  private final Color red = Riiablo.colors.red;
  private final Color dark = Riiablo.colors.modal75;
  private final Vector2 center = new Vector2(), finger = new Vector2(), knob = new Vector2();
  private boolean projected, armed;
  private String message;

  MobileAimOverlay(TouchAim aim, Stage stage, float x, float y) {
    this.aim = aim;
    setTouchable(Touchable.disabled);
    setTransform(false);
    setSize(stage.getWidth(), stage.getHeight());
    float margin = Drag.RADIUS + 6;
    center.set(MathUtils.clamp(x, margin, getWidth() - margin),
        MathUtils.clamp(y, margin, getHeight() - margin));
    hint = new Label("", Riiablo.fonts.font16, Align.center).setAutoSize(false);
    hint.getStyle().background = Label.MODAL;
    hint.setSize(Math.min(248, getWidth()), 26);
    hint.setPosition(MathUtils.clamp(center.x, hint.getWidth()/2, getWidth()-hint.getWidth()/2),
        center.y > getHeight()/2 ? center.y - 103 : center.y + 103, Align.center);
    addActor(hint);
    stage.addActor(this);
    // The first sample cannot cast just because the edge moved the stick inward.
    update(center.x, center.y);
    finger.set(x, y);
    armed = center.dst2(x, y) <= Drag.DEAD * Drag.DEAD;
  }

  void update(float x, float y) {
    finger.set(x, y);
    if (!Float.isFinite(x) || !Float.isFinite(y) || !refresh()) close();
  }

  private boolean inside(float x, float y) {
    return x >= 0 && x <= getWidth() && y >= 0 && y <= getHeight();
  }

  boolean refresh() {
    if (getStage() == null || !aim.active() || getWidth() != getStage().getWidth()
        || getHeight() != getStage().getHeight()) return false;
    if (!aim.sameTarget()) return false;
    knob.set(finger).sub(center);
    if (knob.len2() <= Drag.DEAD * Drag.DEAD) armed = true;
    projected = armed && inside(finger.x, finger.y)
        && aim.preview(getWidth(), getHeight(), knob.x, knob.y);
    knob.limit(Drag.RADIUS).add(center);
    String key = !armed ? "wheel_center" : !projected ? "aim_cancel" : aim.ready() ? "aim_release"
        : aim.requiresUnit() && aim.target() < 0 ? "aim_target" : "aim_busy";
    if (!key.equals(message)) {
      message = key;
      hint.setText(Riiablo.bundle.get(key));
      hint.setColor(aim.ready() && projected ? Riiablo.colors.gold : Riiablo.colors.red);
    }
    return true;
  }

  void release(float x, float y) {
    if (!inside(x, y) || center.dst2(x, y) <= Drag.DEAD * Drag.DEAD || !aim.active()
        || getStage() == null || getWidth() != getStage().getWidth() || getHeight() != getStage().getHeight()) return;
    // A coalesced up event may change the ground point, but never substitute a different unit.
    if (!aim.sameTarget()) return;
    int shown = aim.target();
    if (finger.x != x || finger.y != y) update(x, y);
    if (projected && aim.ready() && (!aim.requiresUnit() || shown == aim.target())) aim.release();
  }

  void close() {
    aim.cancel();
    remove();
  }

  @Override public void draw(Batch batch, float alpha) {
    if (!aim.active()) return;
    Color color = projected && aim.ready() ? gold : red;
    PaletteIndexedBatch palette = batch instanceof PaletteIndexedBatch ? (PaletteIndexedBatch) batch : null;
    float original = batch.getPackedColor();
    if (palette != null) palette.setBlendMode(BlendMode.SOLID);
    try {
      drawMarkers(batch, color);
    } finally {
      if (palette != null) palette.resetBlendMode();
      batch.setPackedColor(original);
    }
    super.draw(batch, alpha);
  }

  private void drawMarkers(Batch batch, Color color) {
    if (projected) {
      Drag d = aim.drag;
      float length = aim.centered() ? 0 : d.source.dst(d.edge);
      float reach = d.source.dst(d.point);
      for (float offset = 8; offset < length; offset += 11) {
        float fraction = offset / length;
        float x = MathUtils.lerp(d.source.x, d.edge.x, fraction);
        float y = MathUtils.lerp(d.source.y, d.edge.y, fraction);
        rect(batch, offset < reach ? color : dark, x-1, y-1, 3, 3);
      }
      ring(batch, color, d.point, 18, 9, 24);
      rect(batch, color, d.point.x-6, d.point.y-1, 12, 2);
      rect(batch, color, d.point.x-1, d.point.y-5, 2, 10);
      if (d.area.x > 0 && d.area.y > 0) ring(batch, color, d.point, d.area.x, d.area.y, 96);
      if (!aim.centered()) ring(batch, gold, d.edge, 5, 5, 8);
    }
    ring(batch, gold, center, Drag.RADIUS, Drag.RADIUS, 40);
    ring(batch, red, center, Drag.DEAD, Drag.DEAD, 20);
    for (int i = -6; i <= 6; i += 2) {
      rect(batch, red, center.x+i-1, center.y+i-1, 3, 3);
      rect(batch, red, center.x+i-1, center.y-i-1, 3, 3);
    }
    ring(batch, color, knob, 10, 10, 16);
  }

  private static void rect(Batch batch, Color color, float x, float y, float w, float h) {
    batch.setColor(color);
    batch.draw(Riiablo.textures.white, x, y, w, h);
  }

  private static void ring(Batch batch, Color color, Vector2 pos,
      float rx, float ry, int count) {
    for (int i = 0; i < count; i++) {
      float angle = i * MathUtils.PI2 / count;
      rect(batch, color, pos.x + rx * MathUtils.cos(angle) - 1.5f,
          pos.y + ry * MathUtils.sin(angle) - 1.5f, 3, 3);
    }
  }
}
