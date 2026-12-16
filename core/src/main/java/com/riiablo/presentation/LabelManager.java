package com.riiablo.presentation;

import com.riiablo.presentation.ClientGameplayContext;

import com.artemis.ComponentMapper;
import com.artemis.annotations.All;
import com.artemis.annotations.Wire;
import com.artemis.systems.IteratingSystem;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.scenes.scene2d.Actor;
import com.badlogic.gdx.scenes.scene2d.ui.Table;
import com.badlogic.gdx.scenes.scene2d.utils.Drawable;
import com.badlogic.gdx.utils.Align;
import com.badlogic.gdx.utils.Array;

import com.riiablo.engine.client.PickupFilter;
import com.riiablo.camera.IsometricCamera;
import com.riiablo.engine.client.component.Hovered;
import com.riiablo.presentation.component.Label;
import com.riiablo.engine.server.component.Interactable;
import com.riiablo.engine.server.component.Item;
import com.riiablo.engine.server.component.Object;
import com.riiablo.engine.server.component.Position;
import com.riiablo.graphics.PaletteIndexedColorDrawable;
import com.riiablo.map.RenderSystem;
import com.riiablo.profiler.GpuSystem;

@GpuSystem
@All({Label.class, Position.class})
public class LabelManager extends IteratingSystem {
  protected ComponentMapper<Hovered> mHovered;
  protected ComponentMapper<Interactable> mInteractable;
  protected ComponentMapper<Label> mLabel;
  protected ComponentMapper<Item> mItem;
  protected ComponentMapper<Object> mObject;
  protected ComponentMapper<Position> mPosition;

  protected RenderSystem renderer;
  protected MenuManager menuManager;

  @Wire(name = "iso")
  protected IsometricCamera iso;
  @Wire(name = "clientContext")
  protected ClientGameplayContext clientContext ;

  private final Vector2 tmpVec2 = new Vector2();
  private final Array<Actor> labels = new Array<>();
  private final Array<GroundLabel> groundLabels = new Array<>();
  private final Array<Rectangle> occupiedLabels = new Array<>();
  private final Vector2 labelPointer = new Vector2();
  private boolean showGroundItems, mobileNames;
  private PickupFilter filter = PickupFilter.ALL;

  public void configurePickup(PickupFilter filter, boolean mobileNames) {
    this.filter = filter;
    this.mobileNames = mobileNames;
    groundLabels.clear();
  }

  boolean groundNamesEnabled() { return mobileNames; }

  /** Screen coordinates from the mobile input processor after both UI stages declined the tap. */
  public int mobileItemAt(float x, float y) {
    if (!mobileNames || menuManager.getMenu() != null) return -1;
    iso.unproject(labelPointer.set(x, y));
    for (int i = 0; i < groundLabels.size; i++) {
      GroundLabel entry = groundLabels.get(i);
      if (ClientHoverPresentationAdapter.containsLabelPoint(entry.actor, labelPointer.x, labelPointer.y)
          && containsVisibleLabel(entry.id, labelPointer.x, labelPointer.y)) return entry.id;
    }
    return -1;
  }

  boolean containsVisibleLabel(int entityId, float x, float y) {
    if (!showGroundItems || !mItem.has(entityId) || !mLabel.has(entityId)) return false;
    for (int i = 0; i < groundLabels.size; i++) {
      GroundLabel entry = groundLabels.get(i);
      if (entry.id == entityId && entry.item == mItem.get(entityId).item
          && entry.actor == mLabel.get(entityId).actor) {
        return ClientHoverPresentationAdapter.containsLabelPoint(entry.actor, x, y);
      }
    }
    return false;
  }

  private static final float LABEL_GAP = 2f;
  /** Ground labels can share their vertical edge; the native stack is compact. */
  private static final float VERTICAL_LABEL_GAP = 0f;
  /** Native item labels keep the modal black panel and tint it blue on hover. */
  private Drawable hoveredGroundLabelBackground;
  /** Native Alt overlay only exposes the first 32 ground-item names. */
  private static final int MAX_GROUND_LABELS = 32;
  /** D2 does a small local nudge, not an unbounded collision-free layout. */
  private static final int MAX_LABEL_RING = 2;

  private static final class GroundLabel {
    final Actor actor;
    final float desiredX;
    final float desiredY;

    final int id;
    final com.riiablo.item.Item item;

    GroundLabel(int id, com.riiablo.item.Item item, Actor actor) {
      this.id = id;
      this.item = item;
      this.actor = actor;
      desiredX = actor.getX();
      desiredY = actor.getY();
    }
  }

  @Override
  protected void initialize() {
    hoveredGroundLabelBackground = new PaletteIndexedColorDrawable(clientContext.colors().invBlue) {{
      final float PADDING = 6;
      setLeftWidth(PADDING);
      setTopHeight(PADDING - 2);
      setRightWidth(PADDING);
      setBottomHeight(PADDING);
    }};
  }

  @Override
  protected boolean checkProcessing() {
    if (menuManager.getMenu() == null) return true;
    groundLabels.clear();
    return false;
  }

  @Override
  protected void begin() {
    labels.clear();
    groundLabels.clear();
    occupiedLabels.clear();
    showGroundItems = mobileNames || Gdx.input.isKeyPressed(Input.Keys.ALT_LEFT)
        || Gdx.input.isKeyPressed(Input.Keys.ALT_RIGHT);
  }

  @Override
  protected void end() {
    limitGroundLabels();
    layoutGroundLabels();
    for (Actor label : labels) {
      tmpVec2.x = label.getX();
      tmpVec2.y = label.getY();
      tmpVec2.x = MathUtils.clamp(tmpVec2.x, renderer.getMinX(), renderer.getMaxX() - label.getWidth());
      tmpVec2.y = MathUtils.clamp(tmpVec2.y, renderer.getMinY(), renderer.getMaxY() - label.getHeight());
      label.setPosition(tmpVec2.x, tmpVec2.y);
    }
    updateHoveredGroundLabelBackgrounds();

    clientContext.batch().begin();
    for (Actor label : labels) {
      label.draw(clientContext.batch(), 1);
    }
    clientContext.batch().end();
  }

  @Override
  protected void process(int entityId) {
    if (!shouldDisplayLabel(mHovered.has(entityId), mItem.has(entityId), showGroundItems,
        mObject.has(entityId), mInteractable.has(entityId))) {
      return;
    }

    if (mItem.has(entityId) && !filter.accepts(mItem.get(entityId).item)) return;
    renderer.copyPosition(entityId, tmpVec2);
    iso.toScreen(tmpVec2);

    // Do not pin out-of-view drops to the viewport edge or spend the visible name cap on them.
    if (mobileNames && mItem.has(entityId) && (tmpVec2.x < renderer.getMinX()
        || tmpVec2.x >= renderer.getMaxX() || tmpVec2.y < renderer.getMinY()
        || tmpVec2.y >= renderer.getMaxY())) return;
    Label label = mLabel.get(entityId);
    // Ground gold can be partially picked up without replacing its entity.
    // Refresh the cached header so the displayed amount follows quantity.
    if (mItem.has(entityId)) {
      label.actor = mItem.get(entityId).item.header();
      // The same cached header Table is also used by the inventory loader.
      // Keep its normal modal-black panel. The Alt-only label hit test below
      // applies the blue variant after collision layout has finalized bounds.
      if (label.actor instanceof Table) {
        ((Table) label.actor).setBackground(PaletteIndexedColorDrawable.MODAL_FONT16);
      }
    }
    tmpVec2.add(label.offset);

    Actor actor = label.actor;
    actor.setPosition(tmpVec2.x, tmpVec2.y, Align.center | Align.bottom);
    // Tables calculate their preferred size lazily. Resolve it before the Alt
    // overlay measures labels, otherwise new labels can look zero-sized.
    if (actor instanceof Table) ((Table) actor).validate();
    labels.add(actor);
    if (mItem.has(entityId)) groundLabels.add(new GroundLabel(entityId, mItem.get(entityId).item, actor));
  }

  private void updateHoveredGroundLabelBackgrounds() {
    labelPointer.set(Gdx.input.getX(), Gdx.input.getY());
    iso.unproject(labelPointer);
    for (GroundLabel groundLabel : groundLabels) {
      if (!(groundLabel.actor instanceof Table)) continue;
      Table table = (Table) groundLabel.actor;
      boolean hovered = showGroundItems
          && ClientHoverPresentationAdapter.containsLabelPoint(table, labelPointer.x, labelPointer.y);
      table.setBackground(hovered
          ? hoveredGroundLabelBackground
          : PaletteIndexedColorDrawable.MODAL_FONT16);
    }
  }

  /**
   * Arranges visible ground-item labels like the native client: keep the
   * preferred position when possible, then stack conflicting labels vertically
   * and expand the cluster horizontally only when necessary. Non-item labels
   * remain fixed and act as obstacles for item labels.
   */
  private void layoutGroundLabels() {
    // A hovered item is intentionally left at its native position.  Native
    // Diablo II only resolves collisions for the Alt overlay, where several
    // ground labels are shown at once; moving a single hovered label makes the
    // tooltip appear to drift away from the item under the cursor.
    if (!mobileNames && !shouldLayoutGroundLabels(showGroundItems, groundLabels.size)) return;

    for (Actor label : labels) {
      if (containsGroundLabel(label)) continue;
      clampLabel(label);
      occupiedLabels.add(new Rectangle(label.getX(), label.getY(),
          label.getWidth(), label.getHeight()));
    }

    groundLabels.sort((a, b) -> {
      int y = Float.compare(a.desiredY, b.desiredY);
      return y != 0 ? y : Float.compare(a.desiredX, b.desiredX);
    });

    for (int i = 0; i < groundLabels.size; ++i) {
      GroundLabel entry = groundLabels.get(i);
      Actor actor = entry.actor;
      Rectangle placed = mobileNames
          ? fitLabel(entry.desiredX, entry.desiredY, actor.getWidth(), actor.getHeight(),
              occupiedLabels, renderer.getMinX(), renderer.getMinY(), renderer.getMaxX(), renderer.getMaxY())
          : findGroundLabelPosition(entry.desiredX, entry.desiredY, actor.getWidth(), actor.getHeight(),
              occupiedLabels, renderer.getMinX(), renderer.getMinY(), renderer.getMaxX(), renderer.getMaxY());
      if (placed == null) {
        labels.removeValue(actor, true);
        groundLabels.removeIndex(i--);
        continue;
      }
      actor.setPosition(placed.x, placed.y);
      occupiedLabels.add(placed);
    }
  }

  /** Sweep obstacle edges in screen space. A full screen has no invisible hit targets. */
  static Rectangle fitLabel(float x, float y, float w, float h, Array<Rectangle> occupied,
      float left, float bottom, float right, float top) {
    if (w <= 0 || h <= 0 || w > right - left || h > top - bottom) return null;
    float preferredX = MathUtils.clamp(x, left, right - w);
    float preferredY = MathUtils.clamp(y, bottom, top - h);
    Rectangle best = null;
    float distance = Float.POSITIVE_INFINITY;
    for (int i = -1; i < occupied.size * 2; ++i) {
      Rectangle edge = i < 0 ? null : occupied.get(i / 2);
      float row = edge == null ? preferredY : i % 2 == 0 ? edge.y - h : edge.y + edge.height;
      float dy = Math.abs(row - preferredY);
      if (row < bottom || row + h > top || dy >= distance) continue;
      for (int direction = -1; direction <= 1; direction += 2) {
        float col = preferredX;
        while (col >= left && col + w <= right && dy + Math.abs(col - preferredX) < distance) {
          float next = col;
          for (int j = 0; j < occupied.size; ++j) {
            Rectangle r = occupied.get(j);
            if (row >= r.y + r.height || row + h <= r.y
                || col >= r.x + r.width + LABEL_GAP || col <= r.x - LABEL_GAP - w) continue;
            next = direction < 0 ? Math.min(next, r.x - LABEL_GAP - w)
                : Math.max(next, r.x + r.width + LABEL_GAP);
          }
          if (next == col) {
            if (best == null) best = new Rectangle();
            best.set(col, row, w, h);
            distance = dy + Math.abs(col - preferredX);
            break;
          }
          col = next;
        }
      }
    }
    return best;
  }

  private void limitGroundLabels() {
    if (!showGroundItems || groundLabels.size <= MAX_GROUND_LABELS) return;
    groundLabels.sort((a, b) -> {
      int y = Float.compare(a.desiredY, b.desiredY);
      return y != 0 ? y : Float.compare(a.desiredX, b.desiredX);
    });
    for (int i = groundLabels.size - 1; i >= MAX_GROUND_LABELS; i--) {
      labels.removeValue(groundLabels.get(i).actor, true);
    }
    groundLabels.truncate(MAX_GROUND_LABELS);
  }

  private boolean containsGroundLabel(Actor actor) {
    for (GroundLabel groundLabel : groundLabels) {
      if (groundLabel.actor == actor) return true;
    }
    return false;
  }

  private void clampLabel(Actor label) {
    tmpVec2.x = MathUtils.clamp(label.getX(), renderer.getMinX(),
        renderer.getMaxX() - label.getWidth());
    tmpVec2.y = MathUtils.clamp(label.getY(), renderer.getMinY(),
        renderer.getMaxY() - label.getHeight());
    label.setPosition(tmpVec2.x, tmpVec2.y);
  }

  /** Package-private for deterministic layout tests without an ECS world. */
  static Rectangle findGroundLabelPosition(
      float desiredX, float desiredY, float width, float height,
      Array<Rectangle> occupied, float minX, float minY, float maxX, float maxY) {
    Rectangle best = null;
    float bestDistance = Float.POSITIVE_INFINITY;
    float verticalStep = Math.max(1f, height + VERTICAL_LABEL_GAP);
    float horizontalStep = Math.max(1f, width + LABEL_GAP);

    for (int ring = 0; ring <= MAX_LABEL_RING && best == null; ring++) {
      for (int row = -ring; row <= ring; row++) {
        for (int column = -ring; column <= ring; column++) {
          if (ring != 0 && Math.abs(row) != ring && Math.abs(column) != ring) continue;
          // Prefer the native-looking vertical stack before moving sideways.
          if (ring > 0 && column != 0 && Math.abs(row) != ring) continue;

          float x = MathUtils.clamp(desiredX + column * horizontalStep,
              minX, Math.max(minX, maxX - width));
          float y = MathUtils.clamp(desiredY + row * verticalStep,
              minY, Math.max(minY, maxY - height));
          Rectangle candidate = new Rectangle(x, y, width, height);
          if (overlapsAny(candidate, occupied)) continue;

          float distance = Math.abs(x - desiredX) + Math.abs(y - desiredY);
          if (distance < bestDistance) {
            best = candidate;
            bestDistance = distance;
          }
        }
      }
    }

    // Native D2 keeps mixed-width labels close together. A long label should
    // be able to sit immediately beside a short one instead of jumping by
    // its own full width. Try the four edges of each occupied label, while
    // keeping the same small local search radius used above.
    for (int i = 0; i < occupied.size; i++) {
      Rectangle rectangle = occupied.get(i);
      float maxCompactX = MAX_LABEL_RING
          * Math.max(horizontalStep, rectangle.width + LABEL_GAP);
      float maxCompactY = MAX_LABEL_RING
          * Math.max(verticalStep, rectangle.height + VERTICAL_LABEL_GAP);
      float[] candidateX = {
          rectangle.x - width - LABEL_GAP,
          rectangle.x + rectangle.width + LABEL_GAP
      };
      float[] candidateY = {
          rectangle.y - height - VERTICAL_LABEL_GAP,
          rectangle.y + rectangle.height + VERTICAL_LABEL_GAP
      };
      for (float x : candidateX) {
        if (Math.abs(x - desiredX) > maxCompactX) continue;
        float clampedX = MathUtils.clamp(x, minX, Math.max(minX, maxX - width));
        Rectangle candidate = new Rectangle(clampedX,
            MathUtils.clamp(desiredY, minY, Math.max(minY, maxY - height)), width, height);
        if (!overlapsAny(candidate, occupied)) {
          float distance = Math.abs(candidate.x - desiredX)
              + Math.abs(candidate.y - desiredY);
          if (distance < bestDistance) {
            best = candidate;
            bestDistance = distance;
          }
        }
      }
      for (float y : candidateY) {
        if (Math.abs(y - desiredY) > maxCompactY) continue;
        float clampedY = MathUtils.clamp(y, minY, Math.max(minY, maxY - height));
        Rectangle candidate = new Rectangle(
            MathUtils.clamp(desiredX, minX, Math.max(minX, maxX - width)), clampedY,
            width, height);
        if (!overlapsAny(candidate, occupied)) {
          float distance = Math.abs(candidate.x - desiredX)
              + Math.abs(candidate.y - desiredY);
          if (distance < bestDistance) {
            best = candidate;
            bestDistance = distance;
          }
        }
      }
    }

    if (best != null) return best;

    // Extremely dense drops can exhaust the search radius. Pick the nearest
    // bounded location rather than hiding a label or allowing an unbounded UI.
    return new Rectangle(
        MathUtils.clamp(desiredX, minX, Math.max(minX, maxX - width)),
        MathUtils.clamp(desiredY, minY, Math.max(minY, maxY - height)),
        width, height);
  }

  private static boolean overlapsAny(Rectangle candidate, Array<Rectangle> occupied) {
    for (Rectangle rectangle : occupied) {
      if (candidate.x < rectangle.x + rectangle.width + LABEL_GAP
          && candidate.x + candidate.width + LABEL_GAP > rectangle.x
          && candidate.y < rectangle.y + rectangle.height + VERTICAL_LABEL_GAP
          && candidate.y + candidate.height + VERTICAL_LABEL_GAP > rectangle.y) {
        return true;
      }
    }
    return false;
  }

  static boolean shouldDisplayLabel(boolean hovered, boolean groundItem,
      boolean showGroundItems, boolean object, boolean interactable) {
    if (groundItem) return hovered || showGroundItems;
    return hovered && (!object || interactable);
  }

  static boolean shouldLayoutGroundLabels(boolean showGroundItems, int groundLabelCount) {
    return showGroundItems && groundLabelCount > 1;
  }
}

