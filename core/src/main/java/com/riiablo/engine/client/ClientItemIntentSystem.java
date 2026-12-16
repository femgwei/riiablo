package com.riiablo.engine.client;

import com.badlogic.gdx.Gdx;
import com.artemis.BaseSystem;
import com.artemis.ComponentMapper;
import com.artemis.annotations.Wire;
import com.riiablo.item.BodyLoc;
import com.riiablo.item.Item;
import com.riiablo.item.StoreLoc;
import com.riiablo.save.CharData;
import com.riiablo.save.ItemController;
import java.util.ArrayDeque;
import java.util.function.IntConsumer;

/** UI captures item identities; only a simulation tick invokes the local or remote owner. */
@Wire(failOnNull = false)
public final class ClientItemIntentSystem extends BaseSystem implements ItemController {
  private final ClientItemManager owner;
  private MobileAssist assist;
  protected AutoInteracter autoInteracter;
  private boolean manualPickup;

  private boolean mergeStacks;
  public void configureAssist(MobileAssist assist, boolean mergeStacks) {
    this.assist = supportsStorageShortcuts() ? assist : null;
    this.mergeStacks = this.assist != null && mergeStacks;
  }
  private final ArrayDeque<Runnable> pending = new ArrayDeque<>();
  @Wire(name = "simulationTickCoordinator", failOnNull = false)
  protected com.riiablo.engine.SimulationTickCoordinator simulationTickCoordinator;
  protected ClientUnitLifecycleSystem lifecycle;
  protected ComponentMapper<com.riiablo.engine.server.component.Item> mGround;
  protected ComponentMapper<com.riiablo.engine.server.component.NativePathIdentity> mIdentity;

  ClientItemIntentSystem(ClientItemManager owner) { this.owner = owner; }
  private CharData character() { return owner.clientContext.charData(); }
  private Item item(int index) {
    CharData data = character();
    return data == null || index < 0 || index >= data.getItems().getItems().size
        ? null : data.getItems().getItems().get(index);
  }
  private Item find(int id) { return character() == null ? null : character().getItems().findItemById(id); }

  /**
   * Resolves an item captured by the UI without allowing a duplicate native
   * id to redirect the command to another item.  Authoritative snapshots may
   * replace Item instances, so a unique id remains a valid fallback; when an
   * id is duplicated we reject the stale command instead of guessing.
   */
  private Item resolve(Item captured, int id) {
    CharData data = character();
    if (data == null) return null;
    if (captured != null && data.getItems().contains(captured)) return captured;

    Item match = null;
    for (Item candidate : data.getItems().getItems()) {
      if (candidate == null || candidate.id != id) continue;
      if (match != null) return null;
      match = candidate;
    }
    return match;
  }

  private boolean enqueue(Runnable intent, boolean cursorSensitive) {
    CharData captured = character();
    if (captured == null) return false;
    Item cursor = captured.getItems().getCursor();
    boolean hadCursor = cursor != null;
    int cursorId = cursor == null ? 0 : cursor.id;
    Runnable guarded = () -> {
      if (character() != captured) return;
      int player = owner.clientContext.playerId();
      if (lifecycle != null && lifecycle.isPlayerDead(player)) return;
      Item current = captured.getItems().getCursor();
      if (cursorSensitive && (hadCursor != (current != null)
          || current != null && current.id != cursorId)) return;
      intent.run();
    };
    if (simulationTickCoordinator != null) {
      long targetTick = simulationTickCoordinator.nextCommandTick();
      com.riiablo.engine.SimulationCommandEnvelope command =
          simulationTickCoordinator.commands().submit(
          com.riiablo.engine.SimulationCommandEnvelope.builder(
              "client-ui", "item.intent", guarded)
              .tick(targetTick));
      if (command == null && Gdx.app != null) {
        Gdx.app.log("ClientItemIntentSystem", "[ITEM_INTENT] phase=reject"
            + " targetTick=" + targetTick
            + " coordinatorTick=" + simulationTickCoordinator.tick()
            + " phase=" + simulationTickCoordinator.phase()
            + " lastDrainedTick=" + simulationTickCoordinator.commands().lastDrainedTick()
            + " reason=" + simulationTickCoordinator.commands().lastRejection());
      }
      return command != null;
    }
    pending.add(guarded);
    return true;
  }

  private void indexed(int index, IntConsumer intent, boolean cursorSensitive) {
    Item selected = item(index);
    if (selected == null) return;
    int id = selected.id;
    enqueue(() -> {
      Item current = resolve(selected, id);
      if (current != null) intent.accept(character().getItems().indexOf(current));
    }, cursorSensitive);
  }

  @Override protected void processSystem() {
    if (simulationTickCoordinator == null) {
      for (int count = pending.size(); count > 0; count--) pending.removeFirst().run();
    }
    boolean picked = manualPickup;
    manualPickup = false;
    if (assist == null || picked) return;
    int player = owner.clientContext.playerId();
    if (player >= 0 && (lifecycle == null || !lifecycle.isPlayerDead(player)))
      assist.tick(owner, autoInteracter);
  }
  @Override protected void dispose() {
    assist = null;
    pending.clear();
  }

  @Override public void groundToCursor(int entity) {
    if (entity < 0 || mGround == null || !mGround.has(entity) || mGround.get(entity).item == null) return;
    Item captured = mGround.get(entity).item;
    int id = captured.id;
    com.riiablo.engine.server.component.NativePathIdentity.Token token =
        mIdentity != null && mIdentity.has(entity) ? mIdentity.get(entity).token() : null;
    enqueue(() -> {
      if (mGround.has(entity) && mGround.get(entity).item == captured && captured.id == id
          && (token == null || token.isCurrent(world, entity))) {
        manualPickup = true;
        owner.groundToCursor(entity);
      }
    }, true);
  }
  /** The legacy protocol has no weapon-set operation; remote replicas cannot settle it. */
  public boolean swapWeapons() {
    return !(owner instanceof NetworkedClientItemManager)
        && enqueue(() -> character().getItems().alternate(), false);
  }
  @Override public boolean supportsStorageShortcuts() {
    return !(owner instanceof NetworkedClientItemManager);
  }

  @Override public boolean quickMove(Item selected, java.util.function.BooleanSupplier stashOpen) {
    if (!supportsStorageShortcuts() || character() == null || selected == null
        || !character().getItems().contains(selected) || character().getItems().getCursor() != null)
      return false;
    boolean stash = stashOpen.getAsBoolean();
    com.riiablo.item.Location location = selected.location;
    StoreLoc store = selected.storeLoc;
    int x = selected.gridX, y = selected.gridY;
    return enqueue(() -> {
      if (stash == stashOpen.getAsBoolean() && selected.location == location
          && selected.storeLoc == store && selected.gridX == x && selected.gridY == y)
        character().getItems().quickMove(selected, stash);
    }, true);
  }

  @Override public boolean organizeInventory() {
    return supportsStorageShortcuts() && character() != null && character().getItems().getCursor() == null
        && enqueue(() -> character().getItems().organizeInventory(mergeStacks), true);
  }

  @Override public void cursorToGround() { enqueue(owner::cursorToGround, true); }
  @Override public void storeToCursor(int i) { indexed(i, owner::storeToCursor, true); }
  @Override public boolean inventoryToBelt(int i) {
    Item item = item(i);
    if (item == null || character().getItems().findFreeBeltSlot(item) < 0) return false;
    indexed(i, owner::inventoryToBelt, false);
    return true; // admission only; the owner revalidates at the tick
  }
  @Override public void cursorToStore(StoreLoc loc, int x, int y) {
    enqueue(() -> owner.cursorToStore(loc, x, y), true);
  }
  @Override public void swapStoreItem(int i, StoreLoc loc, int x, int y) {
    indexed(i, index -> owner.swapStoreItem(index, loc, x, y), true);
  }
  @Override public void bodyToCursor(BodyLoc loc, boolean merc) {
    equipped(loc, merc, () -> owner.bodyToCursor(loc, merc));
  }
  @Override public void cursorToBody(BodyLoc loc, boolean merc) {
    enqueue(() -> owner.cursorToBody(loc, merc), true);
  }
  @Override public void swapBodyItem(BodyLoc loc, boolean merc) {
    equipped(loc, merc, () -> owner.swapBodyItem(loc, merc));
  }
  private void equipped(BodyLoc loc, boolean merc, Runnable intent) {
    if (character() == null || loc == null) return;
    com.riiablo.save.ItemData data = merc ? character().getMerc().getItems() : character().getItems();
    Item selected = data.getEquipped(loc);
    if (selected == null) return;
    int id = selected.id;
    enqueue(() -> {
      Item current = data.getEquipped(loc);
      if (current != null && current.id == id) intent.run();
    }, true);
  }
  @Override public void beltToCursor(int i) { indexed(i, owner::beltToCursor, true); }
  @Override public void cursorToBelt(int x, int y) { enqueue(() -> owner.cursorToBelt(x, y), true); }
  @Override public void swapBeltItem(int i) { indexed(i, owner::swapBeltItem, true); }
  @Override public void useBeltSlot(int column) {
    Item item = character() == null ? null : character().getItems().getBeltPotion(column);
    if (item == null) return;
    int id = item.id;
    enqueue(() -> {
      Item current = character().getItems().getBeltPotion(column);
      if (current == null || current.id != id || assist != null && current != item) return;
      if (assist == null) owner.useBeltSlot(column);
      else assist.consume(owner, current, column);
    }, false);
  }
  @Override public boolean useCursorPotionOnMercenary() {
    Item cursor = character() == null ? null : character().getItems().getCursor();
    return cursor != null && com.riiablo.engine.server.MercenaryPotionSystem.isHealingPotion(cursor)
        && enqueue(owner::useCursorPotionOnMercenary, true);
  }
  @Override public void useInventoryItem(Item item) {
    if (item == null) return;
    int id = item.id;
    enqueue(() -> {
      Item current = resolve(item, id);
      if (current != null) owner.useInventoryItem(current);
    }, false);
  }
  @Override public boolean identifyItem(Item source, Item target) {
    if (character() == null || !character().getItems().canIdentifyItem(source, target)) return false;
    int sourceId = source.id, targetId = target.id;
    return enqueue(() -> owner.identifyItem(
        resolve(source, sourceId), resolve(target, targetId)), false);
  }
  @Override public void dropGold(int amount) { if (amount > 0) enqueue(() -> owner.dropGold(amount), false); }
  @Override public void depositGold(int amount) { if (amount > 0) enqueue(() -> owner.depositGold(amount), false); }
  @Override public void withdrawGold(int amount) { if (amount > 0) enqueue(() -> owner.withdrawGold(amount), false); }
}
