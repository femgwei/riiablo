package com.riiablo.screen.panel;

import com.artemis.World;
import com.badlogic.gdx.scenes.scene2d.Stage;
import com.badlogic.gdx.scenes.scene2d.Touchable;
import com.badlogic.gdx.scenes.scene2d.ui.WidgetGroup;
import com.badlogic.gdx.utils.Align;
import com.riiablo.Riiablo;
import com.riiablo.engine.client.AutoInteracter;
import com.riiablo.engine.server.component.Item;
import com.riiablo.engine.server.component.Monster;
import com.riiablo.graphics.PaletteIndexedColorDrawable;
import com.riiablo.widget.Label;

/** A non-intercepting overlay. Touch focus stays on the original interaction button. */
final class MobileInteractionWheel extends WidgetGroup {
  static final float RX = 150, RY = 100;
  private static final float WIDTH = 418, HEIGHT = 256;
  private final Label[] slots = new Label[8];
  private final Label center;
  private final PaletteIndexedColorDrawable normal = new PaletteIndexedColorDrawable(Riiablo.colors.modal75);
  private final PaletteIndexedColorDrawable focus = new PaletteIndexedColorDrawable(new com.badlogic.gdx.graphics.Color(0x503915ef));
  private final Layout layout;
  private final AutoInteracter.Choice[] choices;
  private final String[] names;

  MobileInteractionWheel(World world, AutoInteracter.Choice[] choices) {
    this.choices = choices;
    layout = new Layout(choices.length);
    names = new String[choices.length];
    for (int i = 0; i < names.length; i++) names[i] = name(world, choices[i].id);
    setSize(WIDTH, HEIGHT);
    setTouchable(Touchable.disabled);
    center = label(174, 48);
    center.setPosition(WIDTH / 2, HEIGHT / 2, Align.center);
    for (int i = 0; i < layout.sectors; i++) {
      Label slot = slots[i] = label(108, 38);
      double angle = i * Math.PI * 2 / layout.sectors;
      slot.setPosition(WIDTH / 2 + RX * (float) Math.sin(angle),
          HEIGHT / 2 + RY * (float) Math.cos(angle), Align.center);
    }
    refresh();
  }

  private Label label(int width, int height) {
    Label label = new Label("", Riiablo.fonts.font16, Align.center).setAutoSize(false);
    label.getStyle().background = normal;
    label.setEllipsis(true);
    label.setSize(width, height);
    addActor(label);
    return label;
  }

  private static String name(World world, int id) {
    Item item = world.getMapper(Item.class).get(id);
    if (item != null && item.item != null) {
      String text = item.item.getNameString();
      if (text != null && !text.isEmpty()) return text.replace('\n', ' ').replace('\r', ' ');
    }
    com.riiablo.presentation.component.Label label =
        world.getMapper(com.riiablo.presentation.component.Label.class).get(id);
    if (label != null && label.actor instanceof com.badlogic.gdx.scenes.scene2d.ui.Label) {
      String text = ((com.badlogic.gdx.scenes.scene2d.ui.Label) label.actor).getText().toString();
      if (!text.isEmpty()) return text;
    }
    Monster monster = world.getMapper(Monster.class).get(id);
    com.riiablo.engine.server.component.Object object =
        world.getMapper(com.riiablo.engine.server.component.Object.class).get(id);
    String key = monster != null && monster.monstats != null ? monster.monstats.NameStr
        : object != null && object.base != null ? object.base.Name : null;
    if (key == null || key.isEmpty()) return "#" + id;
    String title = Riiablo.string.lookup(key);
    return title == null || title.startsWith("ERROR:") ? key : title;
  }

  void show(Stage stage, float x, float y) {
    setTransform(true);
    setOrigin(0, 0);
    float scale = Math.min(1f, Math.min(stage.getWidth() / WIDTH, stage.getHeight() / HEIGHT));
    setScale(scale);
    setPosition(Math.max(0, Math.min(stage.getWidth() - WIDTH * scale, x - WIDTH * scale / 2)),
        Math.max(0, Math.min(stage.getHeight() - HEIGHT * scale, y - HEIGHT * scale / 2)));
    stage.addActor(this);
  }

  void drag(float stageX, float stageY) {
    float x = (stageX - getX()) / getScaleX() - WIDTH / 2;
    float y = (stageY - getY()) / getScaleY() - HEIGHT / 2;
    if (layout.update(x / RX, y / RY)) refresh();
  }

  AutoInteracter.Choice choice() {
    return layout.selected < 0 ? null : choices[layout.selected];
  }

  private void refresh() {
    for (int i = 0; i < layout.sectors; i++) {
      int index = layout.index(i);
      Label label = slots[i];
      boolean selected = index >= 0 && index == layout.selected;
      label.setVisible(index != Layout.EMPTY);
      label.setColor(selected ? Riiablo.colors.yellow : index < 0 ? Riiablo.colors.gold : Riiablo.colors.white);
      label.getStyle().background = selected ? focus : normal;
      label.setText(index == Layout.NEXT ? ">" : index == Layout.PREVIOUS ? "<"
          : index < 0 ? "" : (index + 1) + "  " + names[index]);
    }
    center.setColor(Riiablo.colors.gold);
    String caption = layout.selected >= 0 ? names[layout.selected]
        : Riiablo.bundle.get(layout.armed ? "wheel_cancel" : "wheel_center");
    center.setText(caption + "\n" + (layout.page + 1) + " / " + layout.pages);
  }

  /** Coordinates are normalized by each radius. Revisit the center before selecting a new page. */
  static final class Layout {
    static final int EMPTY = -1, PREVIOUS = -2, NEXT = -3;
    final int count, sectors, pages;
    int page, selected = EMPTY;
    boolean armed;

    Layout(int count) {
      if (count < 2) throw new IllegalArgumentException("Wheel requires two choices");
      this.count = count;
      sectors = Math.min(count, 8);
      pages = count <= 8 ? 1 : (count + 5) / 6;
    }

    int index(int slot) {
      if (pages == 1) return slot;
      if (slot == 2) return page + 1 < pages ? NEXT : EMPTY;
      if (slot == 6) return page > 0 ? PREVIOUS : EMPTY;
      int index = page * 6 + slot - (slot > 2 ? 1 : 0) - (slot > 6 ? 1 : 0);
      return index < count ? index : EMPTY;
    }

    boolean update(float x, float y) {
      int old = selected;
      selected = EMPTY;
      float r2 = x * x + y * y;
      if (r2 <= .36f) {
        boolean changed = !armed || old != EMPTY;
        armed = true;
        return changed;
      }
      if (!armed || !(r2 <= 1.69f)) return old != EMPTY;
      int slot = (int) Math.round(Math.atan2(x, y) * sectors / (Math.PI * 2));
      int index = index((slot + sectors) % sectors);
      if (index == PREVIOUS || index == NEXT) {
        page += index == NEXT ? 1 : -1;
        armed = false;
        return true;
      }
      selected = index;
      return selected != old;
    }
  }
}
