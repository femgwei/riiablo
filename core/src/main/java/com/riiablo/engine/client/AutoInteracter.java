package com.riiablo.engine.client;

import com.artemis.ComponentMapper;
import com.artemis.annotations.All;
import com.artemis.systems.IteratingSystem;
import com.badlogic.gdx.utils.IntArray;
import com.badlogic.gdx.utils.IntMap;
import java.util.Arrays;
import java.util.Comparator;
import com.riiablo.engine.server.component.NativePathIdentity;
import com.riiablo.engine.Engine;
import com.riiablo.engine.shared.component.Selectable;
import com.riiablo.engine.client.event.InteractEvent;
import com.riiablo.engine.server.component.Interactable;
import com.riiablo.engine.server.component.Position;

import net.mostlyoriginal.api.event.common.Subscribe;

@All({Position.class, Selectable.class, Interactable.class})
public class AutoInteracter extends IteratingSystem {
  private static final float SCALAR = 2f;

  protected ComponentMapper<com.riiablo.engine.server.component.Item> mItem;
  protected ComponentMapper<Position> mPosition;
  protected ComponentMapper<Interactable> mInteractable;

  protected HoveredManager hoveredManager;
  protected ClientUnitLifecycleSystem lifecycle;
  @com.artemis.annotations.Wire(name = "clientPlayer", failOnNull = false)
  protected ClientPlayerPort clientPlayer;

  protected ComponentMapper<Selectable> mSelectable;
  protected ComponentMapper<NativePathIdentity> mIdentity;

  private final IntArray candidates = new IntArray();
  // Not every item or scenery object has a path identity. A pooled Interactable
  // may even be the same Java instance after the entity ID has been reused.
  private final IntMap<Object> memberships = new IntMap<>();
  private int player = Engine.INVALID_ENTITY;
  private NativePathIdentity.Token playerIdentity;
  private int selected = Engine.INVALID_ENTITY;
  private NativePathIdentity.Token selectedIdentity;
  private long selectionRevision;

  /** A tap cannot act on a different object that became nearest while the finger was down. */
  public long selectionRevision() { return selectionRevision; }
  private boolean manual;
  private float shortestDistance;
  private int closest;
  private int lastPickup = -1;

  /** Rotate attempts so a full pack or a capped gold wallet cannot starve the other drops. */
  int nextPickup(MobileAssist.Loot mode) {
    if (!currentPlayer() || manual) return -1;
    int start = candidates.indexOf(lastPickup) + 1;
    for (int n = 0; n < candidates.size; ++n) {
      int id = candidates.get((start + n) % candidates.size);
      if (!isItem(id)) continue;
      com.riiablo.engine.server.component.Item ground = mItem.get(id);
      if (ground.skillReserved || ground.manualPickupOnly || !mode.allows(ground.item)
          || !com.riiablo.engine.server.item.GroundDropOwnership.canPickup(id, player)) continue;
      float d = distance(id);
      if (Float.isFinite(d) && d <= mInteractable.get(id).range) {
        lastPickup = id;
        return id;
      }
    }
    return -1;
  }
  private boolean itemsFirst;
  private PickupFilter filter = PickupFilter.ALL;

  public void configurePickup(boolean itemsFirst, boolean skipGold) {
    configurePickup(itemsFirst, new PickupFilter(skipGold, 0, PickupFilter.Gear.ALL));
  }

  public void configurePickup(boolean itemsFirst, PickupFilter filter) {
    if (this.itemsFirst == itemsFirst && this.filter.sameRules(filter)) return;
    this.itemsFirst = itemsFirst;
    this.filter = filter;
    manual = false;
    memberships.clear();
    ++selectionRevision;
  }

  private boolean isItem(int id) { return mItem != null && mItem.has(id); }

  private int priority(int id) { return itemsFirst && isItem(id) ? 0 : 1; }

  private NativePathIdentity.Token identity(int id) {
    NativePathIdentity value = id < 0 ? null : mIdentity.get(id);
    return value == null ? null : value.token();
  }

  private float distance(int id) {
    if (player < 0 || id == player || !mPosition.has(player) || !mPosition.has(id)
        || !mSelectable.has(id) || !mInteractable.has(id)) return Float.POSITIVE_INFINITY;
    if (isItem(id) && !filter.accepts(mItem.get(id).item)) return Float.POSITIVE_INFINITY;
    Interactable object = mInteractable.get(id);
    float d = mPosition.get(player).position.dst(mPosition.get(id).position);
    return object.interactor != null && d <= object.range * SCALAR ? d : Float.POSITIVE_INFINITY;
  }

  private boolean currentPlayer() {
    return player >= 0 && clientPlayer != null && player == clientPlayer.playerId()
        && playerIdentity == identity(player) && (lifecycle == null || !lifecycle.isPlayerDead(player));
  }

  private Object membership(int id) {
    Object value = memberships.get(id);
    if (value == null) memberships.put(id, value = new Object());
    return value;
  }

  @Override protected void removed(int id) {
    memberships.remove(id);
    candidates.removeValue(id);
    if (id == selected) {
      manual = false;
      select(Engine.INVALID_ENTITY);
    }
  }

  @Subscribe
  public void onInteract(InteractEvent event) {
    if (selected < 0 || !currentPlayer()
        || selectedIdentity != identity(selected) || !Float.isFinite(distance(selected))) return;
    if (event.cycle) {
      // Long press changes the highlight only. Releasing it must not also pick up an item.
      int index = candidates.indexOf(selected);
      for (int i = 1; i < candidates.size; ++i) {
        int id = candidates.get((index + i) % candidates.size);
        if (!Float.isFinite(distance(id))) continue;
        hoveredManager.setHovered(selected, false);
        select(id);
        manual = true;
        break;
      }
      return;
    }
    mInteractable.get(selected).interactor.interact(player, selected);
  }

  /** Immutable wheel snapshot. Moving objects cannot reorder slots under a finger. */
  public static final class Choice {
    public final int id;
    public final float distance;
    private final int player;
    private final NativePathIdentity.Token owner, target;
    private final Interactable object;
    private final Object membership;

    private Choice(AutoInteracter source, int id) {
      this.id = id;
      player = source.player;
      owner = source.identity(player);
      target = source.identity(id);
      object = source.mInteractable.get(id);
      membership = source.membership(id);
      distance = source.distance(id);
    }
  }

  public Choice[] choices() {
    if (!currentPlayer()) return new Choice[0];
    Choice[] result = new Choice[candidates.size];
    int size = 0;
    for (int i = 0; i < candidates.size; ++i) {
      Choice choice = new Choice(this, candidates.get(i));
      if (Float.isFinite(choice.distance)) result[size++] = choice;
    }
    Arrays.sort(result, 0, size, Comparator.comparingInt((Choice c) -> priority(c.id))
        .thenComparingDouble(c -> c.distance)
        .thenComparingInt(c -> c.id));
    return size == result.length ? result : Arrays.copyOf(result, size);
  }

  /** Never fall back to the nearest object if this particular slot has gone stale. */
  public boolean useChoice(Choice choice) {
    if (choice == null || !currentPlayer() || player != choice.player
        || memberships.get(choice.id) != choice.membership || playerIdentity != choice.owner
        || identity(choice.id) != choice.target || mInteractable.get(choice.id) != choice.object
        || !candidates.contains(choice.id) || !Float.isFinite(distance(choice.id))) return false;
    if (selected >= 0 && selected != choice.id && mSelectable.has(selected)
        && selectedIdentity == identity(selected)) hoveredManager.setHovered(selected, false);
    select(choice.id);
    manual = true;
    choice.object.interactor.interact(player, choice.id);
    return true;
  }

  private void select(int id) {
    NativePathIdentity.Token token = identity(id);
    if (id != selected || token != selectedIdentity) ++selectionRevision;
    selected = id;
    selectedIdentity = token;
    if (id >= 0) hoveredManager.setHovered(id, true);
  }

  @Override
  protected void begin() {
    closest = Engine.INVALID_ENTITY;
    shortestDistance = Float.POSITIVE_INFINITY;
    candidates.clear();
    int current = clientPlayer == null ? Engine.INVALID_ENTITY : clientPlayer.playerId();
    NativePathIdentity.Token token = identity(current);
    if (current != player || token != playerIdentity) {
      playerIdentity = token;
      memberships.clear();
      ++selectionRevision;
      manual = false;
    }
    player = current;
  }

  @Override
  protected void process(int entityId) {
    hoveredManager.setHovered(entityId, false);
    float d = distance(entityId);
    if (!Float.isFinite(d)) return;
    candidates.add(entityId);
    if (closest < 0 || priority(entityId) < priority(closest)
        || (priority(entityId) == priority(closest)
            && (d < shortestDistance || (d == shortestDistance && entityId < closest)))) {
      shortestDistance = d;
      closest = entityId;
    }
  }

  @Override
  protected void end() {
    if (manual && candidates.contains(selected) && selectedIdentity == identity(selected)) {
      select(selected);
    } else {
      manual = false;
      select(closest);
    }
  }
}
