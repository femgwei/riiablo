package com.riiablo.screen.panel;

import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.scenes.scene2d.Group;
import com.badlogic.gdx.scenes.scene2d.InputListener;
import com.badlogic.gdx.scenes.scene2d.Actor;
import com.riiablo.engine.client.PickupFilter;
import com.badlogic.gdx.scenes.scene2d.InputEvent;
import com.badlogic.gdx.scenes.scene2d.Stage;
import com.badlogic.gdx.scenes.scene2d.Touchable;
import com.badlogic.gdx.scenes.scene2d.utils.ClickListener;
import com.badlogic.gdx.utils.Align;
import com.riiablo.Riiablo;
import com.riiablo.widget.Label;

/** Stage-owned while editing. Preview layout only and apply gameplay preferences on save. */
final class MobileOptionsPanel extends Group {
  private final MobileControls controls;
  private final Label[] rows = new Label[7];
  private final Label title;
  private final Group card = new Group();
  private MobileOptions draft;
  private final Group general = new Group(), filters = new Group(), layout = new Group();
  private final Label[] kinds = new Label[6];
  private final Label quality, selected, size, visibility, names;
  private final Group assistance = new Group();
  private final Label[] aids = new Label[6];
  private final Group advanced = new Group();
  private final Label emergency, priority, alerts, preset, metrics;
  private int page, index;
  boolean transferring;
  private static final String[] TYPES = {"runes", "gems", "potions", "weapons", "armor", "jewelry"};

  MobileOptionsPanel(MobileControls controls, Stage stage, MobileOptions options) {
    this.controls = controls;
    draft = new MobileOptions(options);
    setSize(stage.getWidth(), stage.getHeight());
    setTouchable(Touchable.enabled);
    addListener(new InputListener() {
      @Override public boolean touchDown(InputEvent event, float x, float y, int pointer, int button) {
        // Prevent empty space on this panel from starting movement on the underlying stage.
        return true;
      }
    });
    addActor(card);
    card.setSize(320, 388);
    fit(stage);
    label(0, 348, 54, () -> turn(4)).setText("<");
    title = label(57, 348, 206, () -> turn(1));
    label(266, 348, 54, () -> turn(1)).setText(">");
    for (Group group : new Group[] {general, filters, layout, assistance, advanced}) {
      group.setTouchable(Touchable.childrenOnly);
      group.setSize(320, 348);
      card.addActor(group);
    }
    for (int i = 0; i < rows.length; ++i) {
      final int row = i;
      float y = 305 - i * 43;
      if (row < 4) {
        label(general, 0, y, 54, () -> edit(row, -1)).setText("-");
        rows[i] = label(general, 57, y, 206, null);
        label(general, 266, y, 54, () -> edit(row, 1)).setText("+");
      } else {
        rows[i] = label(general, 0, y, 320, () -> edit(row, 1));
      }
    }
    for (int i = 0; i < aids.length; ++i) {
      final int row = i;
      float y = 305 - i * 43;
      if (row < 3) {
        label(assistance, 0, y, 54, () -> adjustAid(row, -1)).setText("-");
        aids[i] = label(assistance, 57, y, 206, null);
        label(assistance, 266, y, 54, () -> adjustAid(row, 1)).setText("+");
      } else {
        aids[i] = label(assistance, 0, y, 320, () -> adjustAid(row, 1));
      }
    }
    label(assistance, 0, 47, 320, null).setText(text("pad_local_only"));
    label(advanced, 0, 305, 54, () -> emergency(-5)).setText("-");
    emergency = label(advanced, 57, 305, 206, null);
    label(advanced, 266, 305, 54, () -> emergency(5)).setText("+");
    priority = label(advanced, 0, 262, 320, () -> {
      com.riiablo.engine.client.MobileAssist.Priority[] orders =
          com.riiablo.engine.client.MobileAssist.Priority.values();
      draft.priority = orders[(draft.priority.ordinal() + 1) % orders.length];
      refresh();
    });
    alerts = label(advanced, 0, 219, 320, () -> { draft.alerts = !draft.alerts; refresh(); });
    preset = label(advanced, 0, 176, 320, () -> { draft.nextPreset(); refresh(); });
    label(advanced, 0, 133, 320, () -> transfer(false)).setText(text("pad_import_rules"));
    label(advanced, 0, 90, 320, () -> transfer(true)).setText(text("pad_export_rules"));
    metrics = label(advanced, 0, 47, 320, () -> { draft.metrics = !draft.metrics; refresh(); });
    quality = label(filters, 0, 305, 320, () -> {
      PickupFilter.Gear[] gears = PickupFilter.Gear.values();
      draft.gear = gears[(draft.gear.ordinal() + 1) % gears.length];
      refresh();
    });
    for (int i = 0; i < kinds.length; ++i) {
      final int mask = 1 << i;
      kinds[i] = label(filters, 0, 262 - i * 43, 320, () -> {
        draft.hiddenTypes ^= mask;
        refresh();
      });
    }
    names = label(layout, 0, 305, 320, () -> { draft.groundNames = !draft.groundNames; refresh(); });
    selected = label(layout, 0, 262, 320, () -> { index = (index + 1) % MobileOptions.BUTTONS; refresh(); });
    label(layout, 0, 219, 54, () -> zoom(-10)).setText("-");
    size = label(layout, 57, 219, 206, null);
    label(layout, 266, 219, 54, () -> zoom(10)).setText("+");
    visibility = label(layout, 0, 176, 320, () -> { draft.hiddenButtons ^= 1 << index; refresh(); });
    label(layout, 0, 133, 320, () -> {
      draft.dx[index] = draft.dy[index] = 0;
      draft.zoom[index] = 100;
      draft.hiddenButtons &= ~(1 << index);
      refresh();
    }).setText(text("pad_restore_key"));
    label(layout, 0, 90, 320, () -> {
      card.setX(getWidth() - card.getX() - card.getWidth() * card.getScaleX());
    }).setText(text("pad_switch_side"));
    label(layout, 0, 47, 320, null).setText(text("pad_drag_hint"));
    addListener(new InputListener() {
      int active = -1, key;
      float grabX, grabY;
      @Override public boolean touchDown(InputEvent event, float x, float y, int pointer, int button) {
        if (event.getTarget() != MobileOptionsPanel.this || page != 2 || active != -1) return false;
        for (int i = MobileOptions.BUTTONS - 1; i >= 0; --i) {
          Actor actor = controls.button(i);
          float px = (x - controls.getX()) / controls.getScaleX() - actor.getX();
          float py = (y - controls.getY()) / controls.getScaleY() - actor.getY();
          if (!actor.isVisible() || px < 0 || py < 0 || px >= actor.getWidth() || py >= actor.getHeight())
            continue;
          active = pointer;
          index = key = i;
          grabX = px;
          grabY = py;
          refresh();
          return true;
        }
        return false;
      }

      @Override public void touchDragged(InputEvent event, float x, float y, int pointer) {
        if (pointer != active || page != 2 || !controls.editing(MobileOptionsPanel.this)) return;
        draft.dx[key] = Math.round((x - controls.getX()) / controls.getScaleX() - grabX
            - MobileControls.defaultX(key));
        draft.dy[key] = Math.round((y - controls.getY()) / controls.getScaleY() - grabY
            - MobileControls.defaultY(key));
        controls.previewLayout(draft);
      }

      @Override public void touchUp(InputEvent event, float x, float y, int pointer, int button) {
        if (active == pointer) active = -1;
      }
    });
    label(0, 0, 104, () -> {
      draft = new MobileOptions();
      refresh();
    }).setText(text("pad_reset"));
    label(108, 0, 104, () -> controls.closeOptions(null)).setText(text("pad_cancel"));
    label(216, 0, 104, () -> {
      if (!controls.closeOptions(draft)) title.setText(text("pad_error"));
    }).setText(text("pad_save"));
    refresh();
  }

  void fit(Stage stage) {
    setSize(stage.getWidth(), stage.getHeight());
    card.setScale(Math.min(1f, Math.min(getWidth()/320, getHeight()/388)));
    card.setPosition(Math.min(24, (getWidth()-320*card.getScaleX())/2),
        (getHeight()-388*card.getScaleY())/2);
    controls.previewLayout(draft);
  }

  private static String text(String key) { return Riiablo.bundle.get(key); }

  private Label label(float x, float y, float width, Runnable click) {
    return label(card, x, y, width, click);
  }

  private Label label(Group parent, float x, float y, float width, Runnable click) {
    Label label = new Label("", Riiablo.fonts.font16, Align.center).setAutoSize(false);
    label.getStyle().background = Label.MODAL;
    label.setBounds(x, y, width, 38);
    label.setColor(click == null ? Riiablo.colors.white : Riiablo.colors.gold);
    label.setTouchable(click == null ? Touchable.disabled : Touchable.enabled);
    if (click != null) label.addListener(new ClickListener() {
      @Override public void clicked(InputEvent event, float x, float y) {
        if (!transferring && getStage() != null && controls.editing(MobileOptionsPanel.this)) click.run();
      }
    });
    parent.addActor(label);
    return label;
  }

  private void emergency(int step) {
    draft.emergency = MathUtils.clamp(draft.emergency + step, 0, 50);
    refresh();
  }

  private void transfer(boolean export) {
    com.riiablo.Documents documents = Riiablo.client == null ? null : Riiablo.client.documents();
    if (documents == null) {
      title.setText(text("pad_android_only"));
      return;
    }
    transferring = true;
    java.util.function.Consumer<byte[]> reply = bytes -> {
      transferring = false;
      if (getStage() == null || !controls.editing(this) || bytes == null) return;
      try {
        if (bytes.length == 0) throw new IllegalArgumentException();
        if (!export) draft.importRules(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
        refresh();
        title.setText(text(export ? "backup_done" : "pad_imported"));
      } catch (IllegalArgumentException invalid) { title.setText(text("pad_bad_rule")); }
    };
    if (export) documents.create("filter-" + (draft.slot + 1) + ".txt",
        draft.rules().getBytes(java.nio.charset.StandardCharsets.UTF_8), reply);
    else documents.open(512, reply);
  }

  private void edit(int row, int direction) {
    switch (row) {
      case 0: draft.scale = MathUtils.clamp(draft.scale + 10*direction, 80, 120); break;
      case 1: draft.opacity = MathUtils.clamp(draft.opacity + 10*direction, 40, 100); break;
      case 2: draft.left = MathUtils.clamp(draft.left + 16*direction, 0, 160); break;
      case 3: draft.up = MathUtils.clamp(draft.up + 16*direction, 0, 160); break;
      case 4: draft.itemsFirst = !draft.itemsFirst; break;
      case 5: draft.skipGold = !draft.skipGold; break;
      case 6:
        MobileOptions.Weather[] modes = MobileOptions.Weather.values();
        draft.weather = modes[(draft.weather.ordinal()+1) % modes.length];
        break;
      default: throw new IllegalArgumentException();
    }
    refresh();
  }

  private void adjustAid(int row, int step) {
    switch (row) {
      case 0: draft.life = MathUtils.clamp(draft.life + 10 * step, 0, 90); break;
      case 1: draft.mana = MathUtils.clamp(draft.mana + 10 * step, 0, 90); break;
      case 2: draft.interval = MathUtils.clamp(draft.interval + step, 1, 10); break;
      case 3: draft.refill = !draft.refill; break;
      case 4:
        com.riiablo.engine.client.MobileAssist.Loot[] modes = com.riiablo.engine.client.MobileAssist.Loot.values();
        draft.loot = modes[(draft.loot.ordinal() + 1) % modes.length];
        break;
      case 5: draft.merge = !draft.merge; break;
      default: throw new IllegalArgumentException();
    }
    refresh();
  }

  private String threshold(int value) { return value == 0 ? text("pad_off") : value + "%"; }

  private String shown(boolean visible) { return text(visible ? "pad_shown" : "pad_hidden"); }

  private void turn(int step) {
    page = (page + step) % 5;
    refresh();
  }

  private void zoom(int step) {
    draft.zoom[index] = MathUtils.clamp(draft.zoom[index] + step, 60, 150);
    refresh();
  }

  private void refresh() {
    general.setVisible(page == 0);
    filters.setVisible(page == 1);
    layout.setVisible(page == 2);
    assistance.setVisible(page == 3);
    advanced.setVisible(page == 4);
    emergency.setText(text("pad_emergency") + "  " + threshold(draft.emergency));
    priority.setText(text("pad_order_" + draft.priority.name()));
    alerts.setText(text("pad_alerts") + "  " + text(draft.alerts ? "pad_on" : "pad_off"));
    preset.setText(text("pad_preset") + "  " + (draft.slot + 1) + " / 3");
    metrics.setText(text("pad_metrics") + "  " + text(draft.metrics ? "pad_on" : "pad_off"));
    title.setText(text(page == 0 ? "pad_settings" : page == 1 ? "pad_filter"
        : page == 2 ? "pad_layout" : page == 3 ? "pad_assist" : "pad_advanced") + "  " + (page + 1) + "/5");
    aids[0].setText(text("pad_life") + "  " + threshold(draft.life));
    aids[1].setText(text("pad_mana") + "  " + threshold(draft.mana));
    aids[2].setText(text("pad_interval") + "  " + draft.interval + "s");
    aids[3].setText(text("pad_refill") + "  " + text(draft.refill ? "pad_on" : "pad_off"));
    aids[4].setText(text("pad_loot_" + draft.loot.name()));
    aids[5].setText(text("pad_merge") + "  " + text(draft.merge ? "pad_on" : "pad_off"));
    quality.setText(text("pad_gear_" + draft.gear.name()));
    for (int i = 0; i < kinds.length; i++) {
      kinds[i].setText(text("pad_" + TYPES[i]) + "  " + shown((draft.hiddenTypes & (1 << i)) == 0));
    }
    names.setText(text("pad_names") + "  " + shown(draft.groundNames));
    selected.setText((index == 0 ? text("pad_interact") : text("pad_skill") + " " + index) + "  >");
    size.setText(text("pad_size") + "  " + draft.zoom[index] + "%");
    visibility.setText(shown((draft.hiddenButtons & (1 << index)) == 0));
    rows[0].setText(text("pad_size") + "  " + draft.scale + "%");
    rows[1].setText(text("pad_opacity") + "  " + draft.opacity + "%");
    rows[2].setText(text("pad_left") + "  " + draft.left);
    rows[3].setText(text("pad_up") + "  " + draft.up);
    rows[4].setText(text(draft.itemsFirst ? "pad_items_first" : "pad_nearest"));
    rows[5].setText(text(draft.skipGold ? "pad_skip_gold" : "pad_allow_gold"));
    rows[6].setText(text("pad_weather_" + draft.weather.name()));
    controls.previewLayout(draft);
  }
}
