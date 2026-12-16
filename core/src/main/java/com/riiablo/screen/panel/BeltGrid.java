package com.riiablo.screen.panel;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.scenes.scene2d.Actor;
import com.badlogic.gdx.scenes.scene2d.Touchable;
import com.badlogic.gdx.utils.Array;
import com.badlogic.gdx.utils.SnapshotArray;
import com.riiablo.Keys;
import com.riiablo.Riiablo;
import com.riiablo.item.Item;
import com.riiablo.item.Type;
import com.riiablo.key.MappedKey;
import com.riiablo.widget.Label;
import com.riiablo.util.Disposal;
import com.riiablo.util.ActorTree;

/**
 * FIXME: creating BeltGrid without setHidden(true) in constructor causes items to appear starting
 *        on the top row. This requirement should not need to exist.
 */
public class BeltGrid extends ItemGrid {
  private static final String TAG = "BeltGrid";

  final Rectangle visibleArea = new Rectangle();
  final Label[] hotkeys;
  private final MappedKey.AssignmentListener[] assignments;

  TextureRegion background;
  boolean hidden;
  int rows;

  public BeltGrid(int width, int height, int boxWidth, int boxHeight, GridListener gridListener) {
    super(width, height, boxWidth, boxHeight, gridListener);
    visibleArea.set(0, 0, width * boxWidth, boxHeight - 1);
    setRows(1);
    setHidden(true);

    hotkeys = new Label[width];
    assignments = new MappedKey.AssignmentListener[width];
    try {
    for (int i = 0; i < width; i++) {
      final Label hotkey = hotkeys[i] = new Label("", Riiablo.fonts.font16, Riiablo.colors.gold);
      MappedKey.AssignmentListener listener = assignments[i] = new MappedKey.AssignmentListener() {
        @Override
        public void onAssigned(MappedKey key, int assignment, int keycode) {
          if (!isActive()) return;
          hotkey.setText(Input.Keys.toString(key.getPrimaryAssignment()));
        }

        @Override
        public void onUnassigned(MappedKey key, int assignment, int keycode) {
          if (!isActive()) return;
          hotkey.setText("");
        }

        @Override
        public void onFirstAssignment(MappedKey key, int assignment, int keycode) {
          onAssigned(key, assignment, keycode);
        }
      };
      Keys.Belt[i].addAssignmentListener(listener);
    }
    } catch (RuntimeException | Error failure) {
      try { dispose(); }
      catch (RuntimeException | Error cleanup) { if (cleanup != failure) failure.addSuppressed(cleanup); }
      throw failure;
    }
  }

  @Override public void dispose() {
    if (isDisposed()) return;
    try (Disposal cleanup = new Disposal()) {
      cleanup.run(super::dispose);
      for (int i = 0; i < assignments.length; i++) {
        final int slot = i;
        cleanup.run(() -> Keys.Belt[slot].removeAssignmentListener(assignments[slot]));
        cleanup.run(() -> ActorTree.clear(hotkeys[slot]));
        assignments[i] = null;
        hotkeys[i] = null;
      }
      background = null; // borrowed from ControlPanel
    }
  }

  public void setBackground(TextureRegion background) {
    this.background = background;
  }

  @Override
  protected boolean accept(Item item) {
    return item != null && item.type.is(Type.POTI);
  }

  @Override
  protected boolean onUse(Item item) {
    return gridListener != null && gridListener.onUse(item);
  }

  public void setRows(int rows) {
    if (this.rows != rows) {
      this.rows = rows;
      if (!hidden) setHeight(rows * boxHeight);
    }
  }

  /** Belt row zero is the bottom quick-slot row; inventory rows are top-origin. */
  @Override
  protected float itemY(Item item, float itemHeight) {
    return item.gridY * boxHeight;
  }

  @Override
  protected int gridY(float y, float itemHeight) {
    return (int) y / boxHeight;
  }

  public void setHidden(boolean b) {
    if (hidden != b) {
      hidden = b;
      setCullingArea(hidden ? visibleArea : null);
      setHeight(hidden ? boxHeight : rows * boxHeight);
      updateItems(hidden);
    }
  }

  private void updateItems(boolean hidden) {
    Touchable touchable = hidden ? Touchable.disabled : Touchable.enabled;
    SnapshotArray<Actor> snapshot = getChildren();
    Actor[] children = snapshot.begin();
    for (Actor child : children) {
      StoredItem item = (StoredItem) child;
      if (item == null) continue;
      item.setTouchable(item.getY() >= boxHeight ? touchable : Touchable.enabled);
    }
    snapshot.end();
  }

  @Override public void syncItems(Array<Item> items) {
    if (!isActive()) return;
    super.syncItems(items);
    // A previously hidden upper potion may have moved into the bottom row.
    updateItems(hidden);
  }

  @Override
  public void populate(Array<Item> items) {
    super.populate(items);
    updateItems(hidden);
  }

  @Override
  public void draw(Batch batch, float parentAlpha) {
    if (!isActive()) return;
    // The belt expands above row zero. ClickListener.isOver() only tracks the
    // compact row that opened it, so moving into an upper row used to collapse
    // the belt before the pointer could click or drop an item there.
    // Only the currently visible rows may open or keep the belt expanded.
    setHidden(!isPointerOver());
    if (!hidden) {
      float x = getX() - 1;
      float y = getY() + boxHeight;
      for (int i = 1; i < rows; i++) {
        batch.draw(background, x, y);
        y += boxHeight;
      }
    }
    super.draw(batch, parentAlpha);

    final float PADDING = 2;
    float x = getX() + PADDING;
    float y = getY() + PADDING;
    for (int i = 0; i < width; i++, x += boxWidth) {
      Label hotkey = hotkeys[i];
      hotkey.setPosition(x, y);
      hotkey.draw(batch, 1);
    }
  }

  private boolean isPointerOver() {
    if (clickListener.isOver()) return true;
    if (Gdx.input == null || getStage() == null) return false;
    Vector2 point = new Vector2(Gdx.input.getX(), Gdx.input.getY());
    getStage().screenToStageCoordinates(point);
    stageToLocalCoordinates(point);
    return point.x >= 0 && point.x < getWidth()
        && point.y >= 0 && point.y < getHeight();
  }
}
