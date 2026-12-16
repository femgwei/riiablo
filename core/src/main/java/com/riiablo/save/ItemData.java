package com.riiablo.save;

import java.util.function.Function;

import com.badlogic.gdx.utils.Array;
import com.badlogic.gdx.utils.IntArray;
import com.badlogic.gdx.utils.IntIntMap;

import com.riiablo.Riiablo;
import com.riiablo.attributes.Attributes;
import com.riiablo.attributes.AttributesUpdater;
import com.riiablo.attributes.ItemStatProjection;
import com.riiablo.attributes.Stat;
import com.riiablo.attributes.StatRef;
import com.riiablo.attributes.UpdateSequence;
import com.riiablo.codec.excel.CharStats;
import com.riiablo.codec.excel.SetItems;
import com.riiablo.item.BodyLoc;
import com.riiablo.item.Item;
import com.riiablo.item.ItemRequirements;
import com.riiablo.item.Location;
import com.riiablo.item.Quality;
import com.riiablo.item.StoreLoc;
import com.riiablo.item.Type;
import com.riiablo.util.EnumIntMap;

public class ItemData implements com.riiablo.engine.server.quest.QuestInventory {
  public static final int INVALID_ITEM = -1;

  final Attributes stats;
  CharStats.Entry charStats;

  final Array<Item> itemData = new Array<>(Item.class);

  int cursor = INVALID_ITEM;

  int alternate = D2S.PRIMARY;
  final Array<AlternateListener> alternateListeners = new Array<>(false, 16);

  final Array<StoreListener> storeListeners = new Array<>(false, 16);
  final Array<LocationListener> locationListeners = new Array<>(false, 16);

  final EnumIntMap<BodyLoc>  equipped = new EnumIntMap<>(BodyLoc.class, INVALID_ITEM);
  final Array<EquipListener> equipListeners = new Array<>(false, 16);

  final IntIntMap equippedSets = new IntIntMap(); // Indexed using set id
  final IntIntMap setItemsOwned = new IntIntMap(); // Indexed using set item id

  /** Monotonic revision of the committed equipment aggregate. */
  private long equipmentRevision;

  final Array<UpdateListener> updateListeners = new Array<>(false, 16);

  private static final AttributesUpdater updater = new AttributesUpdater(); // TODO: inject

  ItemData(Attributes stats, CharStats.Entry charStats) {
    this.stats = stats;
    this.charStats = charStats;
  }

  public void clear() {
    cursor = INVALID_ITEM;
    charStats = null;
    alternate = D2S.PRIMARY;
    alternateListeners.clear();
    itemData.clear();
    equipped.clear();
    equipListeners.clear();
    equippedSets.clear();
    setItemsOwned.clear();
    equipmentRevision = 0L;
    updateListeners.clear();
  }

  public void load() {
    Item[] items = itemData.items;
    for (int i = 0, s = itemData.size; i < s; i++) {
      items[i].load();
    }
  }

  void preprocessItems() {
    cursor = INVALID_ITEM;
    Item[] items = itemData.items;
    for (int i = 0, s = itemData.size; i < s; i++) {
      Item item = items[i];
      if (item.quality == Quality.SET) {
        setItemsOwned.getAndIncrement(item.qualityId, 0, 1);
        if (item.location == Location.EQUIPPED && isActive(item)) {
          updateSet(item, 1);
        }
      }
      switch (item.location) {
        case EQUIPPED:
          equipped.put(item.bodyLoc, i);
          break;
        case CURSOR:
          assert cursor == INVALID_ITEM : "Only one item should be marked as cursor";
          cursor = i;
          break;
        case BELT: // ItemReader already converted native slots to runtime (column, row).
        case STORED:
        case GROUND:
        case UNK5:
        case SOCKET:
        default:
      }
    }

    updateStats();
  }

  public Array<Item> getItems() {
    return itemData;
  }

  /** Replaces this ownership set from a server-authoritative snapshot. */
  public void replaceFromAuthoritativeSnapshot(Array<Item> snapshot) {
    replaceFromAuthoritativeSnapshot(snapshot, true);
  }

  /**
   * Replaces ownership without rebuilding aggregates. Checkpoint restore uses
   * this mode because the Item and owner Attributes images were already
   * validated and must retain their exact revisions/dirty state.
   */
  public void replaceFromAuthoritativeSnapshot(Array<Item> snapshot, boolean rebuildStats) {
    for (Item item : itemData) {
      if (item != null) item.unload();
    }
    itemData.clear();
    equipped.clear();
    equippedSets.clear();
    setItemsOwned.clear();
    cursor = INVALID_ITEM;
    if (snapshot != null) {
      for (Item item : snapshot) {
        if (item == null) continue;
        int index = itemData.size;
        itemData.add(item);
        if (item.location == null) item.location = Location.STORED;
        switch (item.location) {
          case EQUIPPED:
            if (item.bodyLoc != null && item.bodyLoc != BodyLoc.NONE) {
              equipped.put(item.bodyLoc, index);
              if (item.quality == Quality.SET && isActive(item)) updateSet(item, 1);
            }
            break;
          case CURSOR:
            if (cursor == INVALID_ITEM) cursor = index;
            else item.location = Location.STORED;
            break;
          default:
            break;
        }
        if (item.quality == Quality.SET) setItemsOwned.getAndIncrement(item.qualityId, 0, 1);
      }
    }
    if (rebuildStats) updateStats();
    for (BodyLoc bodyLoc : BodyLoc.values()) {
      int index = equipped.get(bodyLoc);
      if (index != INVALID_ITEM) notifyEquip(bodyLoc, itemData.get(index));
    }
    if (rebuildStats) notifyUpdated();
  }

  public int indexOf(Item item) {
    return itemData.indexOf(item, true);
  }

  public boolean contains(Item item) {
    return itemData.contains(item, true);
  }

  /** Returns whether a non-ground item with the supplied native code exists. */
  public boolean containsItemCode(String code) {
    if (code == null) return false;
    for (int i = 0; i < itemData.size; i++) {
      Item item = itemData.get(i);
      if (item != null && code.equalsIgnoreCase(item.code)
          && item.location != Location.GROUND) return true;
    }
    return false;
  }

  /** Removes one non-ground quest item and keeps cursor/store bookkeeping valid. */
  public boolean removeItemCode(String code) {
    if (code == null) return false;
    for (int i = itemData.size - 1; i >= 0; i--) {
      Item item = itemData.get(i);
      if (item == null || !code.equalsIgnoreCase(item.code)
          || item.location == Location.GROUND) continue;
      if (item.location == Location.STORED) notifyStoreRemoved(item);
      if (cursor == i) cursor = INVALID_ITEM;
      else if (cursor > i) cursor--;
      setLocation(item, null);
      remove(i);
      return true;
    }
    return false;
  }

  /**
   * Atomically replaces one owned item while preserving its inventory/cursor
   * placement. The source remains untouched when no match or replacement is
   * supplied, which prevents a failed quest-item generation from losing the
   * original item.
   */
  public boolean replaceItemCode(String code, Item replacement) {
    if (code == null || replacement == null) return false;
    for (int i = 0; i < itemData.size; i++) {
      Item source = itemData.get(i);
      if (source == null || !code.equalsIgnoreCase(source.code)
          || source.location == Location.GROUND) continue;

      Location location = source.location;
      replacement.location = location;
      replacement.bodyLoc = source.bodyLoc;
      replacement.storeLoc = source.storeLoc;
      replacement.gridX = source.gridX;
      replacement.gridY = source.gridY;
      if (location == Location.STORED) notifyStoreRemoved(source);
      itemData.set(i, replacement);
      if (location == Location.STORED) notifyStoreAdded(replacement);
      return true;
    }
    return false;
  }

  /** Atomically replaces an exact owned item while preserving its placement. */
  public boolean replaceItem(Item source, Item replacement) {
    if (source == null || replacement == null) return false;
    int index = itemData.indexOf(source, true);
    if (index < 0 || source.location == Location.GROUND) return false;
    Location location = source.location;
    replacement.location = location;
    replacement.bodyLoc = source.bodyLoc;
    replacement.storeLoc = source.storeLoc;
    replacement.gridX = source.gridX;
    replacement.gridY = source.gridY;
    if (location == Location.STORED) notifyStoreRemoved(source);
    itemData.set(index, replacement);
    if (location == Location.STORED) notifyStoreAdded(replacement);
    return true;
  }

  public Item getItem(int i) {
    return itemData.get(i);
  }

  public Item getCursor() {
    return cursor == INVALID_ITEM ? null : getItem(cursor);
  }

  /** Detaches the mouse item without deleting ownership so a corpse can hold it. */
  public Item detachCursorItem() {
    if (cursor == INVALID_ITEM) return null;
    Item item = getItem(cursor);
    cursor = INVALID_ITEM;
    setLocation(item, null);
    return item;
  }

  /** Restores a corpse-owned item to the mouse when the cursor is free. */
  public boolean restoreCursorItem(Item item) {
    int index = indexOf(item);
    if (item == null || index == INVALID_ITEM || cursor != INVALID_ITEM) return false;
    cursor = index;
    setLocation(item, Location.CURSOR);
    return true;
  }

  public Item getSlot(BodyLoc bodyLoc) {
    int i = equipped.get(bodyLoc);
    return i == INVALID_ITEM ? null : getItem(i);
  }

  public Item getEquipped(BodyLoc bodyLoc) {
    return getEquipped(bodyLoc, alternate);
  }

  public Item getEquipped(BodyLoc bodyLoc, int alternate) {
    return getSlot(BodyLoc.getAlternate(bodyLoc, alternate));
  }

  /** Returns whether an item can be used by the explicit Throw skills. */
  public static boolean isThrowableWeapon(Item item) {
    return item != null && item.type != null
        && (item.type.is(Type.JAVE) || item.type.is(Type.TKNI) || item.type.is(Type.TAXE));
  }

  /**
   * Finds the active throwable weapon in either hand. The right hand is not
   * preferred blindly: a melee weapon may occupy RARM while the throwable
   * weapon is in LARM (especially after weapon-set switching).
   */
  public Item getEquippedThrowableWeapon() {
    Item right = getEquippedThrowableWeapon(BodyLoc.RARM);
    return right != null ? right : getEquippedThrowableWeapon(BodyLoc.LARM);
  }

  public Item getEquippedThrowableWeapon(BodyLoc hand) {
    Item item = getEquipped(hand);
    return isActive(item) && isThrowableWeapon(item) ? item : null;
  }

  /** Returns the active Amazon javelin/spear weapon, from the current set only. */
  public Item getEquippedJavelinWeapon() {
    Item right = getEquipped(BodyLoc.RARM);
    if (isActive(right) && isJavelinWeapon(right)) return right;
    Item left = getEquipped(BodyLoc.LARM);
    return isActive(left) && isJavelinWeapon(left) ? left : null;
  }

  /** Javelin and spear are the weapon classes used by Amazon's Javelin tree. */
  public static boolean isJavelinWeapon(Item item) {
    return item != null && item.type != null
        && (item.type.is(Type.JAVE) || item.type.is(Type.SPEA));
  }

  /** Returns the active bow/crossbow, independent of which hand owns it. */
  public Item getEquippedRangedWeapon() {
    Item right = getEquipped(BodyLoc.RARM);
    if (isActive(right) && isRangedWeapon(right)) return right;
    Item left = getEquipped(BodyLoc.LARM);
    return isActive(left) && isRangedWeapon(left) ? left : null;
  }

  /** Returns whether the item is a bow or crossbow using ItemTypes ancestry. */
  public static boolean isRangedWeapon(Item item) {
    return item != null && item.type != null
        && (item.type.is(Type.BOW) || item.type.is(Type.XBOW));
  }

  /**
   * Finds the active quiver paired with {@code weapon}. D2MOO resolves the
   * weapon ItemTypes.Shoots code and requires the opposite hand to contain
   * that ammunition type; a bow therefore cannot consume crossbow bolts.
   */
  public Item getEquippedAmmo(Item weapon) {
    if (!isRangedWeapon(weapon)) return null;
    Item right = getEquipped(BodyLoc.RARM);
    Item left = getEquipped(BodyLoc.LARM);
    Item candidate = weapon == right ? left : weapon == left ? right : null;
    if (candidate == null || candidate.type == null) return null;

    String shoots = weapon.typeEntry != null ? weapon.typeEntry.Shoots : null;
    if (shoots != null && !shoots.isEmpty()) {
      int ammoType = Riiablo.files.ItemTypes.index(shoots);
      return ammoType >= 0 && candidate.type.is(ammoType) ? candidate : null;
    }
    if (weapon.type.is(Type.BOW)) return candidate.type.is(Type.BOWQ) ? candidate : null;
    if (weapon.type.is(Type.XBOW)) return candidate.type.is(Type.XBOQ) ? candidate : null;
    return null;
  }

  public Item getEquippedRangedAmmo() {
    return getEquippedAmmo(getEquippedRangedWeapon());
  }

  /** Finds an owned item by its stable D2 item id. */
  public Item findItemById(int id) {
    for (int i = 0; i < itemData.size; i++) {
      Item item = itemData.get(i);
      if (item != null && item.id == id) return item;
    }
    return null;
  }

  public boolean isActive(Item item) {
    if (item == null) return false;
    // D2MOO's ITEMS_HasDurability requires a real max-durability value before
    // an item can be broken.  Javelins and other no-durability weapons may
    // still carry a stale BROKEN flag from an older runtime/save, but that
    // flag must not hide the equipped weapon from weapon-skill resolution.
    boolean noDurability = item.base != null && item.base.nodurability;
    if (!noDurability && item.attrs != null) {
      StatRef maxDurability = item.attrs.get(Stat.maxdurability);
      if (maxDurability == null) maxDurability = item.attrs.base().get(Stat.maxdurability);
      noDurability = maxDurability != null && maxDurability.asInt() <= 0;
    }
    return (noDurability || !item.hasFlag(Item.ITEMFLAG_BROKEN))
        && item.bodyLoc == BodyLoc.getAlternate(item.bodyLoc, alternate);
  }

  /** Native armor Speed contributes negative velocitypercent, not equipment FRW. */
  public int getEquipmentMovementModifier() {
    int modifier = 0;
    com.badlogic.gdx.utils.IntSet visited = new com.badlogic.gdx.utils.IntSet();
    for (int index : equipped.values()) {
      if (index == INVALID_ITEM || !visited.add(index)) continue;
      Item item = itemData.get(index);
      if (isActive(item) && item.base instanceof com.riiablo.codec.excel.Armor.Entry) {
        modifier -= item.base.speed;
      }
    }
    return modifier;
  }

  public int getAlternate() {
    return alternate;
  }

  public void setAlternate(int alternate) {
    if (this.alternate != alternate) {
      this.alternate = alternate;
      updateStats();
      Item LH = getEquipped(BodyLoc.LARM);
      Item RH = getEquipped(BodyLoc.RARM);
      
      // Log weapon quantity when switching weapons
      com.riiablo.logger.Logger log = com.riiablo.logger.LogManager.getLogger(ItemData.class);
      log.info("[WEAPON_SWITCH] Switching to alternate: {}", alternate);
      if (RH != null && RH.base != null) {
        boolean isRanged = RH.type.is(com.riiablo.item.Type.BOW) || RH.type.is(com.riiablo.item.Type.XBOW);
        boolean isThrowable = RH.type.is(com.riiablo.item.Type.JAVE) || 
                             RH.type.is(com.riiablo.item.Type.TKNI) || 
                             RH.type.is(com.riiablo.item.Type.TAXE);
        if (isRanged || isThrowable) {
          com.riiablo.attributes.StatRef quantity = RH.attrs.base().get(com.riiablo.attributes.Stat.quantity);
          int qty = quantity != null ? quantity.asInt() : 0;
          log.info("[WEAPON_SWITCH] Right hand {} weapon: {} (code: {}), quantity: {}", 
              isThrowable ? "throwable" : "ranged", RH.base.name, RH.code, qty);
        }
      }
      if (LH != null && LH.base != null) {
        boolean isRanged = LH.type.is(com.riiablo.item.Type.BOW) || LH.type.is(com.riiablo.item.Type.XBOW);
        boolean isThrowable = LH.type.is(com.riiablo.item.Type.JAVE) || 
                             LH.type.is(com.riiablo.item.Type.TKNI) || 
                             LH.type.is(com.riiablo.item.Type.TAXE);
        if (isRanged || isThrowable) {
          com.riiablo.attributes.StatRef quantity = LH.attrs.base().get(com.riiablo.attributes.Stat.quantity);
          int qty = quantity != null ? quantity.asInt() : 0;
          log.info("[WEAPON_SWITCH] Left hand {} weapon: {} (code: {}), quantity: {}", 
              isThrowable ? "throwable" : "ranged", LH.base.name, LH.code, qty);
        }
      }
      
      notifyAlternated(alternate, LH, RH);
    }
  }

  public int alternate() {
    int alt = alternate > D2S.PRIMARY ? D2S.PRIMARY : D2S.SECONDARY;
    setAlternate(alt);
    return alt;
  }

  public int add(Item item) {
    int i = itemData.size;
    itemData.add(item);
    if (item.quality == Quality.SET) setItemsOwned.getAndIncrement(item.qualityId, 0, 1);
    return i;
  }

  public Item remove(int i) {
    Item item = getItem(i);
    itemData.removeIndex(i);
    int[] vals = equipped.values();
    for (int j = 0, s = vals.length; j < s; j++) if (vals[j] > i) vals[j]--;
    if (item.quality == Quality.SET) setItemsOwned.getAndIncrement(item.qualityId, 0, -1);
    return item;
  }

  /** Removes an owned inventory item and emits the normal store lifecycle events. */
  public boolean removeOwnedItem(int i) {
    if (i < 0 || i >= itemData.size) return false;
    Item item = itemData.get(i);
    if (item == null || item.location != Location.STORED) return false;
    if (item.storeLoc != StoreLoc.INVENTORY) return false;
    notifyStoreRemoved(item);
    if (cursor == i) cursor = INVALID_ITEM;
    else if (cursor > i) cursor--;
    setLocation(item, null);
    remove(i);
    // Keep derived equipment/character stats and network listeners in sync
    // with authoritative inventory mutations (including gem shrines).
    // Headless/unit contexts may remove an item before the Excel tables are
    // loaded (Type's static table depends on Riiablo.files). The authoritative
    // server has files loaded, while tests still need bookkeeping to succeed.
    if (Riiablo.files != null) {
      updateStats();
      notifyUpdated();
    }
    return true;
  }

  /** Removes an exact inventory item without relying on a stale array index. */
  public boolean removeInventoryItem(Item item) {
    if (item == null) return false;
    int index = indexOf(item);
    return index != INVALID_ITEM && itemData.get(index) == item
        && removeOwnedItem(index);
  }

  /**
   * Atomically packs an item into the 10x4 character inventory.  The item is
   * not added or mutated when no rectangle is available.  This is the server
   * side equivalent of the native inventory placement used by quest rewards.
   */
  public boolean addToInventory(Item item) {
    if (item == null || contains(item) || item.base == null
        || item.base.invwidth <= 0 || item.base.invheight <= 0
        || item.base.invwidth > 10 || item.base.invheight > 4) return false;

    boolean[][] occupied = new boolean[4][10];
    IntArray inventory = getStore(StoreLoc.INVENTORY);
    for (int n = 0; n < inventory.size; n++) {
      Item stored = getItem(inventory.get(n));
      if (stored == null || stored.base == null) continue;
      int x = stored.gridX;
      int y = stored.gridY;
      int width = stored.base.invwidth;
      int height = stored.base.invheight;
      // Treat malformed existing coordinates as occupied/unsafe instead of
      // risking that a quest reward overwrites a persisted item.
      if (x < 0 || y < 0 || width <= 0 || height <= 0
          || x + width > 10 || y + height > 4) return false;
      for (int dy = 0; dy < height; dy++) {
        for (int dx = 0; dx < width; dx++) occupied[y + dy][x + dx] = true;
      }
    }

    int x = -1, y = -1;
    outer:
    for (int candidateY = 0; candidateY <= 4 - item.base.invheight; candidateY++) {
      for (int candidateX = 0; candidateX <= 10 - item.base.invwidth; candidateX++) {
        boolean free = true;
        for (int dy = 0; dy < item.base.invheight && free; dy++) {
          for (int dx = 0; dx < item.base.invwidth; dx++) {
            if (occupied[candidateY + dy][candidateX + dx]) {
              free = false;
              break;
            }
          }
        }
        if (free) {
          x = candidateX;
          y = candidateY;
          break outer;
        }
      }
    }
    if (x < 0) return false;

    int index = add(item);
    store(StoreLoc.INVENTORY, index, x, y);
    return true;
  }

  /** Adds a purchased item to the native mouse cursor. */
  public boolean addToCursor(Item item) {
    if (item == null || contains(item) || cursor != INVALID_ITEM) return false;
    int index = add(item);
    cursor = index;
    item.storeLoc = StoreLoc.NONE;
    item.gridX = 0;
    item.gridY = 0;
    setLocation(item, Location.CURSOR);
    return true;
  }

  /**
   * Applies native ground-pickup placement without using the mouse cursor.
   * Belt-compatible potions take the first native belt slot, scrolls fill a
   * matching tome, and usable equipment fills an empty body slot. Every item
   * falls back to the character inventory when its preferred destination is
   * unavailable.
   * The item is left untouched when neither destination has room.
   */
  public boolean addGroundPickup(Item item) {
    return addAutoPickup(item, null);
  }

  /**
   * Fills an equipped arrow/bolt stack from the cursor, preserving any
   * remainder on the cursor when the equipped stack reaches maxstack.
   *
   * <p>Native D2 treats dragging a compatible quiver onto the equipped
   * quiver as a quantity merge, rather than a weapon-slot swap.  The method
   * returns {@code true} only when the cursor item is a compatible quiver and
   * at least one unit can be moved; callers can then skip the ordinary swap
   * transaction.</p>
   */
  public boolean mergeCursorIntoEquippedAmmo(BodyLoc bodyLoc) {
    if (bodyLoc == null || cursor == INVALID_ITEM) return false;
    return mergeCursorIntoAmmo(getSlot(bodyLoc));
  }

  /** Fills a compatible arrow/bolt stack in the character inventory. */
  public boolean mergeCursorIntoStoredAmmo(int targetIndex) {
    if (cursor == INVALID_ITEM || targetIndex < 0 || targetIndex >= itemData.size
        || targetIndex == cursor) return false;
    Item target = getItem(targetIndex);
    if (target == null || target.location != Location.STORED
        || target.storeLoc != StoreLoc.INVENTORY) return false;
    return mergeCursorIntoAmmo(target);
  }

  private boolean mergeCursorIntoAmmo(Item target) {
    if (cursor == INVALID_ITEM) return false;
    Item source = getItem(cursor);
    if (!isCompatibleAmmoStack(source, target)) return false;

    int sourceQuantity = quantity(source);
    int targetQuantity = quantity(target);
    int maximum = target.base == null ? 0 : target.base.maxstack;
    if (sourceQuantity <= 0 || maximum <= targetQuantity) return false;

    int moved = Math.min(sourceQuantity, maximum - targetQuantity);
    setQuantity(target, targetQuantity + moved);
    sourceQuantity -= moved;
    if (sourceQuantity > 0) {
      setQuantity(source, sourceQuantity);
    } else {
      // Remove the fully consumed cursor stack without routing it through
      // removeOwnedItem(), which intentionally accepts stored inventory only.
      int sourceIndex = cursor;
      cursor = INVALID_ITEM;
      setLocation(source, null);
      remove(sourceIndex);
    }
    notifyUpdated();
    return true;
  }

  private static boolean isCompatibleAmmoStack(Item source, Item target) {
    if (source == null || target == null || source == target
        || source.type == null || target.type == null
        || source.base == null || target.base == null
        || source.base.maxstack <= 0 || target.base.maxstack <= 0
        || source.code == null || !source.code.equalsIgnoreCase(target.code)) {
      return false;
    }
    boolean sourceArrows = source.type.is(Type.BOWQ);
    boolean targetArrows = target.type.is(Type.BOWQ);
    boolean sourceBolts = source.type.is(Type.XBOQ);
    boolean targetBolts = target.type.is(Type.XBOQ);
    return (sourceArrows && targetArrows) || (sourceBolts && targetBolts);
  }

  /** Applies native pickup placement with the character requirement context. */
  public boolean addGroundPickup(Item item, CharData character) {
    return addAutoPickup(item, character);
  }

  /**
   * Places a newly acquired item using the same automatic destination rules as
   * D2's pickup/buy path.  Cursor purchases deliberately do not call this
   * method: an explicit cursor destination must remain on the cursor.
   */
  public boolean addAutoPickup(Item item, CharData character) {
    if (item == null || contains(item)) return false;
    if (addScrollToTome(item)) return true;
    if (addAutoStackable(item)) return true;
    if (addPotionToBelt(item)) return true;

    BodyLoc bodyLoc = character == null ? null : findAutoEquipLocation(item, character);
    if (bodyLoc != null) {
      equip(bodyLoc, item);
      return true;
    }
    return addToInventory(item);
  }

  /**
   * Applies the native Items.txt/ItemTypes.txt automatic stack rule to an
   * acquired item.  The source item is not inserted into the item list until
   * every unit has either been merged or placed in a new inventory stack.
   */
  private boolean addAutoStackable(Item item) {
    if (!isAutoStackable(item)) return false;
    return mergeIncomingIntoInventory(item, null);
  }

  private BodyLoc findAutoEquipLocation(Item item, CharData character) {
    if (item.typeEntry == null || item.typeEntry.BodyLoc == null
        || !ItemRequirements.check(item, character).usable()) return null;

    // Keep the native primary-set ordering: armor/accessories first, then the
    // right hand before the left hand. Alternate weapon slots are never an
    // automatic pickup destination.
    BodyLoc[] candidates = {
        BodyLoc.HEAD, BodyLoc.TORS, BodyLoc.RARM, BodyLoc.LARM,
        BodyLoc.RRIN, BodyLoc.LRIN, BodyLoc.FEET, BodyLoc.GLOV, BodyLoc.BELT
    };
    for (BodyLoc candidate : candidates) {
      if (getSlot(candidate) != null || !supportsBodyLoc(item, candidate)) continue;
      if ((candidate == BodyLoc.RARM || candidate == BodyLoc.LARM)
          && item.base instanceof com.riiablo.codec.excel.Weapons.Entry
          && ((com.riiablo.codec.excel.Weapons.Entry) item.base)._2handed) {
        BodyLoc opposite = candidate == BodyLoc.RARM ? BodyLoc.LARM : BodyLoc.RARM;
        if (getSlot(opposite) != null) continue;
      }
      return candidate;
    }
    return null;
  }

  private static boolean supportsBodyLoc(Item item, BodyLoc bodyLoc) {
    String expected = bodyLoc.name().toLowerCase(java.util.Locale.ROOT);
    for (String value : item.typeEntry.BodyLoc) {
      if (value != null && expected.equalsIgnoreCase(value.trim())) return true;
    }
    return false;
  }

  /** Merges a scroll into its matching tome when the tome has capacity. */
  private boolean addScrollToTome(Item scroll) {
    String tomeCode;
    if ("isc".equalsIgnoreCase(scroll.code)) tomeCode = "ibk";
    else if ("tsc".equalsIgnoreCase(scroll.code)) tomeCode = "tbk";
    else return false;

    return mergeIncomingIntoInventory(scroll, tomeCode);
  }

  /**
   * Merges an acquired item into matching inventory stacks.  When
   * {@code requiredCode} is non-null, only the matching tome code is used;
   * this is the native scroll-book priority path.  Any remainder is placed as
   * a normal inventory stack, and all mutations are rolled back if that final
   * placement cannot be made.
   */
  private boolean mergeIncomingIntoInventory(Item incoming, String requiredCode) {
    if (incoming == null || incoming.attrs == null || incoming.base == null) return false;

    int sourceQuantity = quantity(incoming);
    if (sourceQuantity <= 0) return false;
    int originalQuantity = sourceQuantity;
    Array<Item> changed = new Array<>(false, 4, Item.class);
    IntArray previous = new IntArray(false, 4);
    for (Item tome : itemData) {
      if (tome == null || tome.location == Location.GROUND
          || tome.location != Location.STORED || tome.storeLoc != StoreLoc.INVENTORY
          || tome.attrs == null) continue;
      if (requiredCode != null) {
        if (!requiredCode.equalsIgnoreCase(tome.code)) continue;
      } else if (!areStackablesEqual(incoming, tome)) {
        continue;
      }
      int current = quantity(tome);
      int maximum = maxStack(tome);
      if (current >= maximum || sourceQuantity <= 0) continue;
      int moved = Math.min(sourceQuantity, maximum - current);
      changed.add(tome);
      previous.add(current);
      setQuantity(tome, current + moved);
      sourceQuantity -= moved;
    }

    if (changed.size == 0) return false;
    if (sourceQuantity > 0) {
      setQuantity(incoming, sourceQuantity);
      if (!addToInventory(incoming)) {
        for (int i = 0; i < changed.size; i++) setQuantity(changed.get(i), previous.get(i));
        setQuantity(incoming, originalQuantity);
        return false;
      }
    }
    notifyUpdated();
    return true;
  }

  private static boolean isAutoStackable(Item item) {
    return item != null && item.base != null && item.base.stackable
        && item.base.maxstack > 0 && item.typeEntry != null && item.typeEntry.AutoStack;
  }

  private static int maxStack(Item item) {
    if (item == null || item.base == null) return 0;
    int extra = item.attrs == null ? 0 : stat(item.attrs, Stat.item_extra_stack);
    return Math.min(511, Math.max(0, item.base.maxstack + extra));
  }

  private static int stat(Attributes attrs, short stat) {
    StatRef value = attrs == null ? null : attrs.base().get(stat);
    return value == null ? 0 : Math.max(0, value.asInt());
  }

  /** D2MOO ITEMS_AreStackablesEqual, reduced to the fields represented by Item. */
  private static boolean areStackablesEqual(Item first, Item second) {
    if (first == null || second == null || first == second
        || first.base == null || second.base == null
        || !first.base.stackable || !second.base.stackable
        || first.base.maxstack <= 0 || second.base.maxstack <= 0
        || first.code == null || !first.code.equalsIgnoreCase(second.code)
        || first.quality != second.quality || first.qualityId != second.qualityId
        || first.hasFlag(Item.ITEMFLAG_ETHEREAL) != second.hasFlag(Item.ITEMFLAG_ETHEREAL)
        || first.socketsFilled != 0 || second.socketsFilled != 0) return false;
    return stat(first.attrs, Stat.mindamage) == stat(second.attrs, Stat.mindamage)
        && stat(first.attrs, Stat.maxdamage) == stat(second.attrs, Stat.maxdamage)
        && stat(first.attrs, Stat.secondary_mindamage) == stat(second.attrs, Stat.secondary_mindamage)
        && stat(first.attrs, Stat.secondary_maxdamage) == stat(second.attrs, Stat.secondary_maxdamage)
        && stat(first.attrs, Stat.item_throw_mindamage) == stat(second.attrs, Stat.item_throw_mindamage)
        && stat(first.attrs, Stat.item_throw_maxdamage) == stat(second.attrs, Stat.item_throw_maxdamage);
  }

  /** Returns whether the cursor item can merge into the selected inventory item. */
  public boolean canMergeCursorIntoStack(int targetIndex) {
    if (cursor == INVALID_ITEM || targetIndex < 0 || targetIndex >= itemData.size
        || targetIndex == cursor) return false;
    Item source = getItem(cursor);
    Item target = getItem(targetIndex);
    if (source == null || target == null || target.location != Location.STORED
        || target.storeLoc != StoreLoc.INVENTORY || target.attrs == null) return false;
    return (isScrollTomePair(source, target) || areStackablesEqual(source, target))
        && quantity(target) < maxStack(target);
  }

  /** Merges as many cursor units as fit, leaving any remainder on the cursor. */
  public boolean mergeCursorIntoStack(int targetIndex) {
    if (!canMergeCursorIntoStack(targetIndex)) return false;
    Item source = getItem(cursor);
    Item target = getItem(targetIndex);
    int sourceQuantity = quantity(source);
    int targetQuantity = quantity(target);
    int moved = Math.min(sourceQuantity, maxStack(target) - targetQuantity);
    if (moved <= 0) return false;
    setQuantity(target, targetQuantity + moved);
    sourceQuantity -= moved;
    if (sourceQuantity > 0) {
      setQuantity(source, sourceQuantity);
    } else {
      int sourceIndex = cursor;
      cursor = INVALID_ITEM;
      setLocation(source, null);
      remove(sourceIndex);
    }
    notifyUpdated();
    return true;
  }

  /** Finds and merges onto a stack at an inventory grid coordinate. */
  public boolean canMergeCursorIntoStackAt(StoreLoc storeLoc, int x, int y) {
    if (storeLoc != StoreLoc.INVENTORY) return false;
    for (int i = 0; i < itemData.size; i++) {
      Item target = itemData.get(i);
      if (target == null || target.location != Location.STORED || target.storeLoc != storeLoc
          || target.base == null || x < target.gridX || y < target.gridY
          || x >= target.gridX + target.base.invwidth || y >= target.gridY + target.base.invheight)
        continue;
      return canMergeCursorIntoStack(i);
    }
    return false;
  }

  /** Finds and merges onto a stack at an inventory grid coordinate. */
  public boolean mergeCursorIntoStackAt(StoreLoc storeLoc, int x, int y) {
    if (!canMergeCursorIntoStackAt(storeLoc, x, y)) return false;
    for (int i = 0; i < itemData.size; i++) {
      Item target = itemData.get(i);
      if (target != null && target.location == Location.STORED && target.storeLoc == storeLoc
          && target.base != null && x >= target.gridX && y >= target.gridY
          && x < target.gridX + target.base.invwidth
          && y < target.gridY + target.base.invheight)
        return mergeCursorIntoStack(i);
    }
    return false;
  }

  private static boolean isScrollTomePair(Item source, Item target) {
    if (source == null || target == null || source.code == null || target.code == null) return false;
    return ("isc".equalsIgnoreCase(source.code) && "ibk".equalsIgnoreCase(target.code))
        || ("tsc".equalsIgnoreCase(source.code) && "tbk".equalsIgnoreCase(target.code));
  }

  private static int quantity(Item item) {
    if (item == null || item.attrs == null) return 1;
    StatRef value = item.attrs.base().get(Stat.quantity);
    return value == null ? 1 : Math.max(1, value.asInt());
  }

  private static void setQuantity(Item item, int value) {
    if (item == null || item.attrs == null) return;
    item.attrs.base().put(Stat.quantity, Math.max(0, value));
    item.attrs.aggregate().put(Stat.quantity, Math.max(0, value));
  }

  /**
   * Returns whether an item can be placed in the native 3x4 Horadric Cube
   * store.  This is deliberately a read-only preflight so quest transmutations
   * can validate capacity before consuming their inputs.
   */
  public boolean canAddToCube(Item item) {
    return findFreeCubeSlot(item) != null;
  }

  /**
   * Adds an item to the first free native cube slot.  The item is not mutated
   * when no slot is available.  A missing base entry is treated as a 1x1 item
   * for legacy/headless fixtures; normal generated items always carry a base
   * entry and use its authoritative dimensions.
   */
  public boolean addToCube(Item item) {
    if (item == null || contains(item)) return false;
    int[] slot = findFreeCubeSlot(item);
    if (slot == null) return false;
    int index = add(item);
    store(StoreLoc.CUBE, index, slot[0], slot[1]);
    return true;
  }

  private int[] findFreeCubeSlot(Item item) {
    if (item == null || contains(item)) return null;
    int width = item.base == null ? 1 : item.base.invwidth;
    int height = item.base == null ? 1 : item.base.invheight;
    if (width <= 0 || height <= 0 || width > 3 || height > 4) return null;

    boolean[][] occupied = new boolean[4][3];
    IntArray cubeItems = getStore(StoreLoc.CUBE);
    for (int n = 0; n < cubeItems.size; n++) {
      Item stored = getItem(cubeItems.get(n));
      if (stored == null) continue;
      int x = stored.gridX;
      int y = stored.gridY;
      int storedWidth = stored.base == null ? 1 : stored.base.invwidth;
      int storedHeight = stored.base == null ? 1 : stored.base.invheight;
      if (x < 0 || y < 0 || storedWidth <= 0 || storedHeight <= 0
          || x + storedWidth > 3 || y + storedHeight > 4) return null;
      for (int dy = 0; dy < storedHeight; dy++) {
        for (int dx = 0; dx < storedWidth; dx++) occupied[y + dy][x + dx] = true;
      }
    }
    for (int y = 0; y <= 4 - height; y++) {
      for (int x = 0; x <= 3 - width; x++) {
        boolean free = true;
        for (int dy = 0; dy < height && free; dy++) {
          for (int dx = 0; dx < width; dx++) {
            if (occupied[y + dy][x + dx]) {
              free = false;
              break;
            }
          }
        }
        if (free) return new int[] {x, y};
      }
    }
    return null;
  }

  /** Removes an exact owned item from any non-ground store atomically. */
  public boolean removeOwnedItem(Item item) {
    if (item == null) return false;
    int index = indexOf(item);
    if (index == INVALID_ITEM || item.location == Location.GROUND) return false;
    if (item.location == Location.STORED) notifyStoreRemoved(item);
    if (item.location == Location.EQUIPPED) {
      BodyLoc bodyLoc = item.bodyLoc;
      if (bodyLoc == null || equipped.get(bodyLoc) != index) return false;
      equipped.remove(bodyLoc);
      updateSet(item, -1);
      notifyUnequip(bodyLoc, item);
    }
    if (cursor == index) cursor = INVALID_ITEM;
    else if (cursor > index) cursor--;
    setLocation(item, null);
    remove(index);
    if (Riiablo.files != null) {
      updateStats();
      notifyUpdated();
    }
    return true;
  }

  /**
   * Atomically applies D2Common's {@code INVENTORY_GetFreeBeltSlot} ordering.
   * A potion matching one of the four quick-slot (bottom-row) potion families
   * fills the first hole above that slot. If the matching column is full, an
   * empty bottom-row slot starts a new column. The item is left untouched when
   * it is not a belt-compatible potion or no native slot is available.
   */
  public boolean addPotionToBelt(Item item) {
    if (item == null || contains(item) || item.typeEntry == null
        || !item.typeEntry.Beltable || item.type == null
        || !item.type.is(Type.POTI)) return false;

    int slot = findFreeBeltSlot(item);
    if (slot < 0) return false;
    return addToBeltSlot(item, slot & 3, slot >>> 2);
  }

  /** Returns the native auto-belt slot (x + 4*y), or -1 when none is free. */
  public int findFreeBeltSlot(Item item) {
    if (item == null || item.typeEntry == null || !item.typeEntry.Beltable
        || item.type == null || !item.type.is(Type.POTI)) return -1;
    int rows = getBeltRows();
    Item[][] occupied = new Item[rows][4];
    for (int i = 0; i < itemData.size; i++) {
      Item beltItem = itemData.get(i);
      if (beltItem == null || beltItem.location != Location.BELT) continue;
      int x = beltItem.gridX;
      int y = beltItem.gridY;
      if (x < 0 || x >= 4 || y < 0 || y >= rows) return -1;
      occupied[y][x] = beltItem;
    }

    // Native belt slots are encoded x + 4*y. It first searches quick slots
    // 0..3 for a comparable potion, then walks that column by increments of 4.
    for (int x = 0; x < 4; x++) {
      if (!sameNativePotionType(item, occupied[0][x])) continue;
      for (int y = 0; y < rows; y++) {
        if (occupied[y][x] == null) return x + 4 * y;
      }
    }

    // If every matching column is full (or none exists), native AutoBelt
    // starts a new family only in the first empty quick slot.
    for (int x = 0; x < 4; x++) {
      if (occupied[0][x] == null) return x;
    }
    return -1;
  }

  public boolean organizeInventory() { return organizeInventory(false); }

  public boolean organizeInventory(boolean merge) {
    if (getCursor() != null) return false;
    java.util.IdentityHashMap<Item, Integer> planned = new java.util.IdentityHashMap<>();
    if (merge) {
      // Fill earlier quivers first. Only loose scrolls feed books, never other books.
      for (int i = itemData.size - 1; i >= 0; --i) {
        Item source = itemData.get(i);
        if (!stackCandidate(source)) continue;
        boolean scroll = "isc".equalsIgnoreCase(source.code) || "tsc".equalsIgnoreCase(source.code);
        if (!scroll && (source.type == null || !source.type.is(Type.BOWQ) && !source.type.is(Type.XBOQ)))
          continue;
        int count = planned.getOrDefault(source, scroll ? quantity(source) : stat(source.attrs, Stat.quantity));
        if (count <= 0 || !scroll && count > maxStack(source)) continue;
        for (int j = 0; j < itemData.size && count > 0; ++j) {
          Item target = itemData.get(j);
          if (!stackCandidate(target)) continue;
          if (scroll ? !isScrollTomePair(source, target)
              : j >= i || !isCompatibleAmmoStack(source, target) || !areStackablesEqual(source, target))
            continue;
          int current = planned.getOrDefault(target, stat(target.attrs, Stat.quantity));
          int moved = Math.min(count, maxStack(target) - current);
          if (moved <= 0) continue;
          planned.put(target, current + moved);
          count -= moved;
          planned.put(source, count);
        }
      }
    }
    if (!StorageLayout.organize(this, planned)) return false;
    for (int i = itemData.size - 1; i >= 0; --i) {
      Item item = itemData.get(i);
      Integer count = planned.get(item);
      if (count == null || count == 0) continue;
      setQuantity(item, count);
    }
    for (int i = itemData.size - 1; i >= 0; --i) {
      Item item = itemData.get(i);
      if (planned.getOrDefault(item, 1) != 0) continue;
      notifyStoreRemoved(item);
      setLocation(item, null);
      remove(i);
    }
    if (planned.isEmpty()) notifyUpdated();
    else updateStats();
    return true;
  }

  private static boolean stackCandidate(Item item) {
    return item != null && item.location == Location.STORED && item.storeLoc == StoreLoc.INVENTORY
        && item.base != null && item.base.quest == 0 && item.attrs != null && item.socketsFilled == 0
        && (item.quality == Quality.NORMAL || item.quality == Quality.NONE);
  }

  /** Move one whole item. Stash access must be checked by the caller on the execution tick. */
  public boolean quickMove(Item item, boolean stashOpen) {
    if (item == null || !contains(item) || getCursor() != null || item.base == null) return false;
    boolean belt = item.location == Location.BELT;
    boolean fromStash = item.location == Location.STORED && item.storeLoc == StoreLoc.STASH;
    boolean inventory = item.location == Location.STORED && item.storeLoc == StoreLoc.INVENTORY;
    if (!belt && !inventory && !fromStash || fromStash && !stashOpen) return false;
    StorageLayout pack = StorageLayout.read(this, StoreLoc.INVENTORY, 10, 4);
    if (pack == null) return false;
    if (belt || inventory && !stashOpen) {
      int occupied = 0;
      for (Item other : itemData) {
        if (other == null || other.location != Location.BELT) continue;
        if (other.gridX < 0 || other.gridX >= 4 || other.gridY < 0 || other.gridY >= getBeltRows())
          return false;
        int cell = 1 << (other.gridY * 4 + other.gridX);
        if ((occupied & cell) != 0) return false;
        occupied |= cell;
      }
    }
    if (inventory && !stashOpen) {
      int slot = findFreeBeltSlot(item);
      return slot >= 0 && movePotionToBelt(item, slot & 3, slot >>> 2);
    }
    StorageLayout target = pack;
    if (inventory || fromStash) {
      com.riiablo.codec.excel.Inventory.Entry bank = Riiablo.files.inventory.get("Big Bank Page 1");
      if (bank == null) return false;
      StorageLayout stash = StorageLayout.read(this, StoreLoc.STASH, bank.gridX, bank.gridY);
      if (stash == null) return false;
      if (inventory) target = stash;
    }
    int slot = target.firstFit(item);
    if (slot < 0) return false;
    if (belt) {
      compactBeltColumn(item);
    } else {
      notifyStoreRemoved(item);
    }
    item.bodyLoc = BodyLoc.NONE;
    item.storeLoc = inventory ? StoreLoc.STASH : StoreLoc.INVENTORY;
    item.gridX = (byte) (slot % target.width);
    item.gridY = (byte) (slot / target.width);
    setLocation(item, Location.STORED);
    notifyStoreAdded(item);
    updateStats();
    return true;
  }

  /** Moves an already-owned inventory potion into an explicit belt slot. */
  public boolean movePotionToBelt(Item item, int x, int y) {
    if (item == null || indexOf(item) == INVALID_ITEM
        || item.location != Location.STORED || item.storeLoc != StoreLoc.INVENTORY
        || !canStoreInBelt(item, x, y)) return false;
    notifyStoreRemoved(item);
    item.storeLoc = StoreLoc.NONE;
    item.bodyLoc = BodyLoc.NONE;
    item.gridX = (byte) x;
    item.gridY = (byte) y;
    setLocation(item, Location.BELT);
    if (Riiablo.files != null) {
      updateStats();
      notifyUpdated();
    }
    return true;
  }

  /** Native belt height: four quick slots without a belt, up to four rows. */
  public int getBeltRows() {
    return beltRows(getSlot(BodyLoc.BELT));
  }

  static int beltRows(Item belt) {
    if (belt == null || belt.code == null) return 1;
    String code = belt.code.toLowerCase(java.util.Locale.ROOT);
    if ("hbl".equals(code) || "zhb".equals(code) || "uhc".equals(code)) return 4;
    if ("mbl".equals(code) || "tbl".equals(code)
        || "zmb".equals(code) || "ztb".equals(code)
        || "umc".equals(code) || "utc".equals(code)) return 3;
    return 2;
  }

  /**
   * D2Game sub_6FC45930: pack excess rows into inventory in belt-slot order,
   * then drop what does not fit without using or replacing the cursor.
   * Run before removing/replacing the belt. If a drop fails, the original belt
   * stays equipped and the undelivered item stays owned in its original slot.
   * Earlier successful transfers remain committed.
   */
  boolean prepareBeltRows(int rows, Function<Item, Boolean> createGround) {
    for (int row = rows; row < 4; row++) {
      for (int column = 0; column < 4; column++) {
        Item overflow = null;
        for (Item item : itemData) {
          if (item != null && item.location == Location.BELT
              && item.gridX == column && item.gridY == row) {
            overflow = item;
            break;
          }
        }
        if (overflow == null) continue;
        if (!moveOwnedToInventory(overflow)) {
          if (createGround == null) return false;
          int id = overflow.id;
          if (!removeOwnedItem(overflow)) return false;
          boolean created = false;
          try {
            created = Boolean.TRUE.equals(createGround.apply(overflow));
          } finally {
            if (!created) {
              overflow.id = id;
              overflow.gridX = (byte) column;
              overflow.gridY = (byte) row;
              overflow.storeLoc = StoreLoc.NONE;
              overflow.bodyLoc = BodyLoc.NONE;
              add(overflow);
              setLocation(overflow, Location.BELT);
            }
          }
          if (!created) return false;
        }
      }
    }
    return true;
  }

  /** Returns whether an item can occupy one of the currently equipped belt's slots. */
  public boolean canStoreInBelt(Item item, int x, int y) {
    if (item == null || item.typeEntry == null || !item.typeEntry.Beltable
        || item.type == null || !item.type.is(Type.POTI)
        || x < 0 || x >= 4 || y < 0 || y >= getBeltRows()) return false;
    for (Item other : itemData) {
      if (other == null || other == item || other.location != Location.BELT) continue;
      if (other.gridX == x && other.gridY == y) return false;
    }
    return true;
  }

  /** Returns the potion consumed by a number-key column, nearest row first. */
  public Item getBeltPotion(int column) {
    if (column < 0 || column >= 4) return null;
    Item best = null;
    for (Item item : itemData) {
      if (item == null || item.location != Location.BELT || item.gridX != column) continue;
      if (best == null || item.gridY < best.gridY) best = item;
    }
    return best;
  }

  private static boolean sameRefillFamily(Item used, Item other) {
    return used.typeEntry != null && other.typeEntry != null && used.typeEntry.Code != null
        && used.typeEntry.Code.equalsIgnoreCase(other.typeEntry.Code) && sameNativePotionType(used, other);
  }

  /** Replace only the dose just used. Never change a mixed column or reach into the stash. */
  public boolean refillBeltColumn(int column, Item consumed) {
    if (consumed == null || contains(consumed) || getCursor() != null
        || column < 0 || column >= 4) return false;
    int row = 0;
    for (Item other : itemData) {
      if (other.location != Location.BELT || other.gridX != column) continue;
      if (!sameRefillFamily(consumed, other)) return false;
      row = Math.max(row, other.gridY + 1);
    }
    if (row >= getBeltRows()) return false;
    Item match = null;
    for (int i = 0; i < itemData.size; i++) {
      Item other = itemData.get(i);
      if (other.location != Location.STORED || other.storeLoc != StoreLoc.INVENTORY
          || !sameRefillFamily(consumed, other) || !canStoreInBelt(other, column, row)) continue;
      if (match == null) match = other;
      if (consumed.code != null && consumed.code.equalsIgnoreCase(other.code)) {
        match = other;
        break;
      }
    }
    return match != null && movePotionToBelt(match, column, row);
  }

  /** Removes one belt potion and shifts the remaining column toward row zero. */
  public boolean consumeBeltPotion(Item potion) {
    if (potion == null || potion.location != Location.BELT) return false;
    int column = potion.gridX;
    int row = potion.gridY;
    if (!removeOwnedItem(potion)) return false;
    for (Item item : itemData) {
      if (item != null && item.location == Location.BELT
          && item.gridX == column && item.gridY > row) item.gridY--;
    }
    return true;
  }

  private boolean addToBeltSlot(Item item, int x, int y) {
    add(item);
    item.storeLoc = StoreLoc.NONE;
    item.bodyLoc = BodyLoc.NONE;
    item.gridX = (byte) x;
    item.gridY = (byte) y;
    setLocation(item, Location.BELT);
    return true;
  }

  /** D2Common ITEMS_ComparePotionTypes: exact item, health, mana or rejuv family. */
  static boolean sameNativePotionType(Item first, Item second) {
    if (first == null || second == null) return false;
    if (first.code != null && first.code.equalsIgnoreCase(second.code)) return true;
    if (first.type == null || second.type == null) return false;
    return first.type.is(Type.HPOT) && second.type.is(Type.HPOT)
        || first.type.is(Type.MPOT) && second.type.is(Type.MPOT)
        || first.type.is(Type.RPOT) && second.type.is(Type.RPOT);
  }

  /** Packs an already-owned corpse item into the first free inventory rectangle. */
  public boolean moveOwnedToInventory(Item item) {
    int itemIndex = indexOf(item);
    if (item == null || itemIndex == INVALID_ITEM || item.base == null
        || item.base.invwidth <= 0 || item.base.invheight <= 0
        || item.base.invwidth > 10 || item.base.invheight > 4) return false;

    boolean[][] occupied = new boolean[4][10];
    IntArray inventory = getStore(StoreLoc.INVENTORY);
    for (int n = 0; n < inventory.size; n++) {
      int storedIndex = inventory.get(n);
      if (storedIndex == itemIndex) continue;
      Item stored = getItem(storedIndex);
      if (stored == null || stored.base == null) continue;
      int x = stored.gridX;
      int y = stored.gridY;
      int width = stored.base.invwidth;
      int height = stored.base.invheight;
      if (x < 0 || y < 0 || width <= 0 || height <= 0
          || x + width > 10 || y + height > 4) return false;
      for (int dy = 0; dy < height; dy++) {
        for (int dx = 0; dx < width; dx++) occupied[y + dy][x + dx] = true;
      }
    }

    for (int y = 0; y <= 4 - item.base.invheight; y++) {
      for (int x = 0; x <= 10 - item.base.invwidth; x++) {
        boolean free = true;
        for (int dy = 0; dy < item.base.invheight && free; dy++) {
          for (int dx = 0; dx < item.base.invwidth; dx++) {
            if (occupied[y + dy][x + dx]) {
              free = false;
              break;
            }
          }
        }
        if (!free) continue;
        store(StoreLoc.INVENTORY, itemIndex, x, y);
        return true;
      }
    }
    return false;
  }

  /**
   * Consumes one unit from the first matching stack on a stored inventory page.
   * The final unit removes the item and emits the normal store-removal event.
   */
  public boolean consumeStoredItemQuantity(StoreLoc storeLoc, String itemType) {
    IntArray stored = getStore(storeLoc);
    for (int n = 0; n < stored.size; n++) {
      int index = stored.get(n);
      Item item = getItem(index);
      if (item == null || item.type == null || !item.type.is(itemType)) continue;

      StatRef quantity = item.attrs == null ? null : item.attrs.base().get(Stat.quantity);
      int current = quantity == null ? 0 : quantity.asInt();
      if (current <= 1) {
        notifyStoreRemoved(item);
        remove(index);
      } else {
        item.attrs.base().put(Stat.quantity, current - 1);
        item.attrs.reset();
      }
      return true;
    }
    return false;
  }

  /** Native pSpell01 starts targeting without consuming the scroll/book. */
  public boolean canUseIdentifyItem(Item source) {
    if (source == null || !contains(source) || getCursor() != null
        || source.location != Location.STORED || source.storeLoc != StoreLoc.INVENTORY
        || source.hasFlag2(Item.ITEMFLAG2_INSTORE)) return false;
    if ("isc".equalsIgnoreCase(source.code)) return true;
    StatRef quantity = source.attrs == null ? null : source.attrs.base().get(Stat.quantity);
    return "ibk".equalsIgnoreCase(source.code) && quantity != null && quantity.asInt() > 0;
  }

  /** D2Game sub_6FC47470 / SKILLITEM_pSpell01_IdentifyItem ownership/mode gates. */
  public boolean canIdentifyItem(Item source, Item target) {
    return canUseIdentifyItem(source) && target != null && target != source
        && contains(target) && !target.isIdentified()
        && !target.hasFlag2(Item.ITEMFLAG2_INSTORE)
        && (target.location == Location.EQUIPPED
            || (target.location == Location.STORED
                && (target.storeLoc == StoreLoc.INVENTORY
                    || target.storeLoc == StoreLoc.CUBE || target.storeLoc == StoreLoc.STASH)));
  }

  /** Identifies once; the last charge leaves an empty tome rather than deleting it. */
  public boolean identifyItem(Item source, Item target) {
    if (!canIdentifyItem(source, target)) return false;
    target.identify();
    if ("ibk".equalsIgnoreCase(source.code)) {
      int quantity = source.attrs.base().get(Stat.quantity).asInt();
      source.attrs.base().put(Stat.quantity, quantity - 1);
      source.attrs.reset();
    } else {
      removeOwnedItem(source);
    }
    updateStats();
    notifyUpdated();
    return true;
  }

  /** Consumes one unit from this exact inventory item, preserving its stack. */
  public boolean consumeStoredItem(Item item) {
    if (item == null || item.location != Location.STORED || item.storeLoc != StoreLoc.INVENTORY) return false;
    StatRef quantity = item.attrs == null ? null : item.attrs.base().get(Stat.quantity);
    int current = quantity == null ? 0 : quantity.asInt();
    if (current <= 1) return removeOwnedItem(item);
    item.attrs.base().put(Stat.quantity, current - 1);
    item.attrs.reset();
    notifyUpdated();
    return true;
  }

  /** Consumes one unit of the exact item currently held by the cursor. */
  public boolean consumeCursorItem(Item item) {
    if (item == null || cursor == INVALID_ITEM || getItem(cursor) != item
        || item.location != Location.CURSOR) return false;
    StatRef quantity = item.attrs == null ? null : item.attrs.base().get(Stat.quantity);
    int current = quantity == null ? 0 : quantity.asInt();
    if (current > 1) {
      item.attrs.base().put(Stat.quantity, current - 1);
      item.attrs.reset();
      notifyUpdated();
      return true;
    }
    drop();
    if (Riiablo.files != null) {
      updateStats();
      notifyUpdated();
    }
    return true;
  }

  public void addAll(Array<? extends Item> items) {
    itemData.addAll(items);
  }

  public IntArray getLocation(Location location) {
    return getLocation(location, StoreLoc.NONE);
  }

  public IntArray getLocation(Location location, StoreLoc storeLoc) {
    Item[] items = itemData.items;
    IntArray copy = new IntArray(items.length);
    for (int i = 0, s = itemData.size; i < s; i++) {
      Item item = items[i];
      if (item.location != location) continue;
      if (location == Location.STORED && item.storeLoc != storeLoc) continue;
      copy.add(i);
    }

    return copy;
  }

  public IntArray getStore(StoreLoc storeLoc) {
    return getLocation(Location.STORED, storeLoc);
  }

  public Array<Item> toItemArray(IntArray items) {
    Array<Item> copy = new Array<>(false, items.size, Item.class);
    int[] cache = items.items;
    for (int i = 0, s = items.size, j; i < s; i++) {
      j = cache[i];
      copy.add(itemData.get(j));
    }
    return copy;
  }

  void pickup(Item item) {
    assert cursor == INVALID_ITEM;
    cursor = add(item);
    setLocation(item, Location.CURSOR);
  }

  // TODO: should item location change if the item is dropped? is this what UNK3 and UNK5 represent?
  void drop() {
    assert cursor != INVALID_ITEM;
    Item item = remove(cursor);
    cursor = INVALID_ITEM;
    setLocation(item, null);
  }

  void pickup(int i) {
    assert cursor == INVALID_ITEM;
    Item item = itemData.get(i);
    if (item.location == Location.STORED) notifyStoreRemoved(item);
    cursor = i;
    setLocation(item, Location.CURSOR);
  }

  /** Native belt-to-cursor removal compacts only the removed item's column. */
  void pickupBelt(int i) {
    assert cursor == INVALID_ITEM;
    Item item = itemData.get(i);
    if (item.location == Location.BELT) compactBeltColumn(item);
    pickup(i);
  }

  private void compactBeltColumn(Item item) {
    for (Item other : itemData) {
      if (other != null && other != item && other.location == Location.BELT
          && other.gridX == item.gridX && other.gridY > item.gridY) other.gridY--;
    }
  }

  void storeCursor(StoreLoc storeLoc, int x, int y) {
    assert cursor != INVALID_ITEM;
    store(storeLoc, cursor, x, y);
    cursor = INVALID_ITEM;
  }

  void store(StoreLoc storeLoc, int i, int x, int y) {
    Item item = itemData.get(i);
    setLocation(item, Location.STORED);
    item.storeLoc = storeLoc;
    item.gridX = (byte) x;
    item.gridY = (byte) y;
    notifyStoreAdded(item);
  }

  void equip(BodyLoc bodyLoc, Item item) {
    assert !itemData.contains(item, true);
    equip(bodyLoc, add(item));
  }

  void equip(BodyLoc bodyLoc, int i) {
    Item item = itemData.get(i);
    setLocation(item, Location.EQUIPPED);
    item.bodyLoc = bodyLoc;
    int j = equipped.put(bodyLoc, i);
    assert j == INVALID_ITEM : "Item " + j + " should have been unequipped by this point.";
    updateSet(item, 1);
    // The set count is an input to Item.update(); update it before rebuilding
    // aggregates so partial/full set bonuses apply immediately on equip.
    updateStats(); // TODO: add support for appending to existing stats if this is an additional item
    
    // Log weapon quantity when equipping ranged/throwing weapons
    if (item != null && item.base != null && (bodyLoc == BodyLoc.RARM || bodyLoc == BodyLoc.LARM)) {
      boolean isRanged = item.type.is(com.riiablo.item.Type.BOW) || item.type.is(com.riiablo.item.Type.XBOW);
      boolean isThrowable = item.type.is(com.riiablo.item.Type.JAVE) || 
                           item.type.is(com.riiablo.item.Type.TKNI) || 
                           item.type.is(com.riiablo.item.Type.TAXE);
      if (isRanged || isThrowable) {
        com.riiablo.attributes.StatRef quantity = item.attrs.base().get(com.riiablo.attributes.Stat.quantity);
        int qty = quantity != null ? quantity.asInt() : 0;
        com.riiablo.logger.Logger log = com.riiablo.logger.LogManager.getLogger(ItemData.class);
        log.info("[WEAPON_EQUIP] Equipped {} weapon: {} (code: {}), quantity: {}", 
            isThrowable ? "throwable" : "ranged", item.base.name, item.code, qty);
      }
    }
    
    notifyEquip(bodyLoc, item);
  }

  int unequip(BodyLoc bodyLoc) {
    int i = equipped.remove(bodyLoc);
    if (i == INVALID_ITEM) {
      // No item equipped at this location, nothing to unequip
      return INVALID_ITEM;
    }
    Item item = itemData.get(i);
    updateSet(item, -1);
    // Remove the set contribution before rebuilding aggregates; otherwise the
    // unequipped item's partial/full set bonus survives until the next refresh.
    updateStats();
    notifyUnequip(bodyLoc, item);
    return i;
  }

  /**
   * Public method to unequip an item from a body location.
   * Used by systems that need to remove equipment (e.g., player death).
   * 
   * @param bodyLoc The body location to unequip from
   * @return The item index that was unequipped, or INVALID_ITEM if nothing was equipped
   */
  public int unequipItem(BodyLoc bodyLoc) {
    int i = equipped.get(bodyLoc);
    if (i == INVALID_ITEM) {
      return INVALID_ITEM;
    }
    return unequip(bodyLoc);
  }

  /**
   * Public method to equip an item to a body location.
   * Used by systems that need to equip items (e.g., corpse retrieval).
   * 
   * @param bodyLoc The body location to equip to
   * @param itemIndex The index of the item in the itemData array
   */
  public void equipItem(BodyLoc bodyLoc, int itemIndex) {
    if (itemIndex < 0 || itemIndex >= itemData.size) {
      throw new IllegalArgumentException("Item index out of bounds: " + itemIndex);
    }
    // Check if slot is already occupied
    int existing = equipped.get(bodyLoc);
    if (existing != INVALID_ITEM) {
      throw new IllegalStateException("Body location " + bodyLoc + " is already occupied by item " + existing);
    }
    equip(bodyLoc, itemIndex);
  }

  /** Equips an existing item by identity so stored corpse data survives index shifts. */
  public void equipItem(BodyLoc bodyLoc, Item item) {
    int itemIndex = indexOf(item);
    if (itemIndex == INVALID_ITEM) {
      throw new IllegalArgumentException("Item is no longer owned by this character");
    }
    equipItem(bodyLoc, itemIndex);
  }

  /** Rebuilds aggregate attributes from base stats and currently equipped items. */
  public void updateStats() {
    // Runtime combat changes current resources on the aggregate list.  A
    // rebuild starts by copying the persistent base list, whose current value
    // may be stale (for example 69 base HP while combat has reduced aggregate
    // HP to 60). Preserve the authoritative runtime values across the reset.
    float hitpoints = currentResource(Stat.hitpoints);
    float mana = currentResource(Stat.mana);
    StatRef stat;
    int equippedArmorClass = 0;
    int equippedFireMin = 0;
    int equippedFireMax = 0;
    int equippedLightMin = 0;
    int equippedLightMax = 0;
    int equippedColdMin = 0;
    int equippedColdMax = 0;
    int equippedColdLength = 0;
    int equippedPoisonMin = 0;
    int equippedPoisonMax = 0;
    int equippedPoisonLength = 0;
    int equippedBlockChance = 0;
    final UpdateSequence update = updater.update(stats, charStats);
    int[] cache = equipped.values();
    for (int i = 0, s = cache.length, j; i < s; i++) {
      j = cache[i];
      if (j == INVALID_ITEM) continue;
      Item item = itemData.get(j);
      // Native item records always carry a type.  Keep malformed/partially
      // constructed records out of the aggregate pass so a failed item
      // transaction cannot crash the authoritative server while rebuilding
      // stats (test fixtures and legacy saves may omit the type).
      if (isActive(item) && item.type != null) {
        item.update(updater, stats, charStats, equippedSets);
        // Item.update() has already folded the selected item property lists into
        // remaining(). Adding base() or aggregate() here duplicates native item
        // stats such as armorclass. D2MOO adds equipped armor defense once, then
        // UNITS_GetDefense adds dexterity / 4.
        update.add(item.attrs.remaining());

        // Elemental weapon/item damage is an op=0 stat, but it is not part of
        // the character's persistent base list.  AttributesUpdater therefore
        // leaves it in the item's remaining list instead of folding it into
        // the character aggregate.  Native D2 includes these values in the
        // attacker's unit stats (and ranged missiles snapshot those stats at
        // spawn time), so collect both the item's aggregate and unapplied
        // remainder and add them after the character reset/apply below.
        equippedFireMin += itemStatValue(item, Stat.firemindam);
        equippedFireMax += itemStatValue(item, Stat.firemaxdam);
        equippedLightMin += itemStatValue(item, Stat.lightmindam);
        equippedLightMax += itemStatValue(item, Stat.lightmaxdam);
        equippedColdMin += itemStatValue(item, Stat.coldmindam);
        equippedColdMax += itemStatValue(item, Stat.coldmaxdam);
        equippedColdLength += itemStatValue(item, Stat.coldlength);
        equippedPoisonMin += itemStatValue(item, Stat.poisonmindam);
        equippedPoisonMax += itemStatValue(item, Stat.poisonmaxdam);
        equippedPoisonLength += itemStatValue(item, Stat.poisonlength);
        
        // Directly add weapon damage from item base() to character aggregate()
        // This ensures weapon damage is properly aggregated even if not in character base()
        // Reference D2MOD: STAT_SECONDARY_MINDAMAGE/MAXDAMAGE is for two-handed weapons (WieldType == 2)
        // For one-handed weapons (including dual wielding), use mindamage/maxdamage
        // For two-handed weapons, use secondary_mindamage/maxdamage (from weapon._2handmindam/_2handmaxdam)
        // StatListRef.get(stat) returns a reusable tuple.  Keep independent
        // refs here; otherwise reading max damage overwrites the min-damage
        // ref and the aggregate receives max twice while min is lost.
        StatRef itemMinDmg = item.attrs.base().get(Stat.mindamage, StatRef.obtain());
        StatRef itemMaxDmg = item.attrs.base().get(Stat.maxdamage, StatRef.obtain());
        StatRef itemSecondaryMinDmg = item.attrs.base().get(Stat.secondary_mindamage, StatRef.obtain());
        StatRef itemSecondaryMaxDmg = item.attrs.base().get(Stat.secondary_maxdamage, StatRef.obtain());
        
        if (item.type.is(Type.WEAP)) {
          // Check if this is a two-handed weapon (has secondary damage values)
          if (itemSecondaryMinDmg != null && itemSecondaryMaxDmg != null && 
              itemSecondaryMinDmg.asInt() > 0 && itemSecondaryMaxDmg.asInt() > 0) {
            // Two-handed weapon: use secondary_mindamage/maxdamage
            stats.aggregate().put(Stat.secondary_mindamage, itemSecondaryMinDmg.asInt());
            stats.aggregate().put(Stat.secondary_maxdamage, itemSecondaryMaxDmg.asInt());
          } else if (itemMinDmg != null && itemMaxDmg != null) {
            // One-handed weapon (including dual wielding): use mindamage/maxdamage
            // For dual wielding, both hands use mindamage/maxdamage, attack sequence determines which weapon is used
            stats.aggregate().add(itemMinDmg);
            stats.aggregate().add(itemMaxDmg);
          }
        } else if (itemMinDmg != null && itemMaxDmg != null) {
          // Other items (shields, etc.): add to mindamage/maxdamage
          stats.aggregate().add(itemMinDmg);
          stats.aggregate().add(itemMaxDmg);
        }
        
        if ((stat = item.attrs.get(Stat.armorclass)) != null) {
          // Base armor defense is not part of remaining(), so carry the
          // item's fully-updated defense into the character once.
          equippedArmorClass += stat.asInt();
        }

        // Shield ToBlock is a base item stat, so it lives in the item's
        // aggregate rather than remaining().  Character base stats do not
        // declare ToBlock, which means the normal remaining-stat merge would
        // otherwise drop the equipped shield's native block value entirely.
        if (item.type.is(Type.SHLD) || item.type.is(Type.SHIE)) {
          equippedBlockChance += itemStatValue(item, Stat.toblock);
        }
      }
    }

    IntArray inventoryItems = getStore(StoreLoc.INVENTORY);
    cache = inventoryItems.items;
    for (int i = 0, s = inventoryItems.size, j; i < s; i++) {
      j = cache[i];
      if (j == INVALID_ITEM) continue;
      Item item = itemData.get(j);
      if (item == null || item.type == null) continue;
      if (item.type.is(Type.CHAR)) {
        item.update(updater, stats, charStats, equippedSets);
        update.add(item.attrs.remaining());
      } else if (item.type.is(Type.BOOK)) { // TODO: may not be needed since not stat -- calculate elsewhere?
        item.update(updater, stats, charStats, equippedSets);
      }
    }
    update.apply();

    // Apply the collected equipment elemental channels after UpdateSequence
    // resets/rebuilds the character aggregate.  Keep min/max ranges ordered,
    // matching the native stat-list representation.
    addEquipmentStat(stats, Stat.firemindam, Math.max(0, equippedFireMin));
    addEquipmentStat(stats, Stat.firemaxdam,
        Math.max(equippedFireMin, equippedFireMax));
    addEquipmentStat(stats, Stat.lightmindam, Math.max(0, equippedLightMin));
    addEquipmentStat(stats, Stat.lightmaxdam,
        Math.max(equippedLightMin, equippedLightMax));
    addEquipmentStat(stats, Stat.coldmindam, Math.max(0, equippedColdMin));
    addEquipmentStat(stats, Stat.coldmaxdam,
        Math.max(equippedColdMin, equippedColdMax));
    addEquipmentStat(stats, Stat.coldlength, Math.max(0, equippedColdLength));
    addEquipmentStat(stats, Stat.poisonmindam, Math.max(0, equippedPoisonMin));
    addEquipmentStat(stats, Stat.poisonmaxdam,
        Math.max(equippedPoisonMin, equippedPoisonMax));
    addEquipmentStat(stats, Stat.poisonlength, Math.max(0, equippedPoisonLength));

    if (equippedArmorClass != 0) {
      stats.aggregate().add(Stat.armorclass, equippedArmorClass);
    }
    if (equippedBlockChance != 0) {
      stats.aggregate().add(Stat.toblock, equippedBlockChance);
    }
    
    // After update.apply(), add throwable weapon damage to aggregate
    // This must be done AFTER apply() because apply() resets and recalculates aggregate
    // Re-get equipped items cache since it may have been modified
    int[] equippedCache = equipped.values();
    for (int i = 0, s = equippedCache.length, j; i < s; i++) {
      j = equippedCache[i];
      if (j == INVALID_ITEM) continue;
      Item item = itemData.get(j);
      if (isActive(item) && item.type != null && item.type.is(Type.WEAP)) {
        // Check if this is a throwable weapon (javelin, throwing knife, throwing axe)
        boolean isThrowable = item.type.is(com.riiablo.item.Type.JAVE) || 
                             item.type.is(com.riiablo.item.Type.TKNI) || 
                             item.type.is(com.riiablo.item.Type.TAXE);
        
        if (isThrowable) {
          // Throwable weapon: sync item_throw_mindamage/maxdamage to player stats
          // Use add() to accumulate with other stats
          // Use independent refs for min/max; StatListRef.get(stat) reuses a
          // mutable tuple and would otherwise turn both variables into max.
          StatRef itemThrowMinDmg = item.attrs.base().get(Stat.item_throw_mindamage, StatRef.obtain());
          StatRef itemThrowMaxDmg = item.attrs.base().get(Stat.item_throw_maxdamage, StatRef.obtain());
          if (itemThrowMinDmg != null && itemThrowMaxDmg != null) {
            stats.aggregate().add(itemThrowMinDmg);
            stats.aggregate().add(itemThrowMaxDmg);
            com.riiablo.logger.Logger log = com.riiablo.logger.LogManager.getLogger(ItemData.class);
            log.info("[THROW_WEAPON_SYNC] Synced throw damage: item={}, minDamage={}, maxDamage={}, itemCode={}", 
                item, itemThrowMinDmg.asInt(), itemThrowMaxDmg.asInt(), item.code);
          } else {
            com.riiablo.logger.Logger log = com.riiablo.logger.LogManager.getLogger(ItemData.class);
            log.warn("[THROW_WEAPON_SYNC] Throwable weapon but no throw damage stats: item={}, itemCode={}, minDmgRef={}, maxDmgRef={}", 
                item, item.code, itemThrowMinDmg, itemThrowMaxDmg);
          }
        }
      }
    }

    restoreCurrentResource(Stat.hitpoints, Stat.maxhp, hitpoints);
    restoreCurrentResource(Stat.mana, Stat.maxmana, mana);
    // AttributesUpdater already ran the native max-stamina ratio callback.
    // Persist its resolved current value; restoring the pre-rebuild value
    // would undo the callback on equipment changes.
    restoreCurrentResource(Stat.stamina, Stat.maxstamina, currentResource(Stat.stamina));
    
    equipmentRevision++;
    notifyUpdated();
  }

  /** Revision of the last completed equipment aggregate rebuild. */
  public long equipmentRevision() { return equipmentRevision; }

  /** Restores an authoritative equipment revision from an ECS checkpoint. */
  public ItemData restoreEquipmentRevision(long revision) {
    if (revision < 0L) throw new IllegalArgumentException("revision");
    equipmentRevision = revision;
    return this;
  }

  /** Read-only aggregate equipment stats at the last committed revision. */
  public ItemStatProjection equipmentStatProjection() {
    return ItemStatProjection.from(stats);
  }

  private float currentResource(short statId) {
    StatRef current = stats.aggregate().get(statId, StatRef.obtain());
    if (current == null) current = stats.base().get(statId, StatRef.obtain());
    return current != null ? current.asFixed() : 0f;
  }

  /** Returns an item stat from both its applied and unapplied lists. */
  private static int itemStatValue(Item item, short stat) {
    if (item == null || item.attrs == null) return 0;
    StatRef aggregate = item.attrs.get(stat, StatRef.obtain());
    StatRef remaining = item.attrs.remaining().get(stat, StatRef.obtain());
    int value = aggregate != null ? aggregate.asInt() : 0;
    if (remaining != null) value += remaining.asInt();
    return value;
  }

  private static void addEquipmentStat(Attributes stats, short stat, int value) {
    if (value != 0) stats.aggregate().add(stat, value);
  }

  private void restoreCurrentResource(short statId, short maximumStatId, float value) {
    StatRef maximum = stats.aggregate().get(maximumStatId, StatRef.obtain());
    if (maximum == null) return;
    float current = Math.max(0f, Math.min(value, maximum.asFixed()));
    stats.aggregate().put(statId, current);
    // D2S writes the base list, so keep it aligned with the authoritative
    // runtime value whenever an aggregate rebuild gives us a synchronization
    // point.
    stats.base().put(statId, current);
  }

  private void updateSet(Item item, int add) {
    if (item != null && item.quality == Quality.SET) {
      SetItems.Entry setItem = (SetItems.Entry) item.qualityData;
      int id = Riiablo.files.Sets.index(setItem.set);
      equippedSets.getAndIncrement(id, 0, add);
    }
  }

  public IntIntMap getEquippedSets() {
    return equippedSets;
  }

  public int getOwnedSetCount(int setId) {
    return setItemsOwned.get(setId, 0);
  }

  public boolean addEquipListener(EquipListener l) {
    equipListeners.add(l);
    return true;
  }

  private void notifyEquip(BodyLoc bodyLoc, Item item) {
    for (EquipListener l : equipListeners) l.onEquip(this, bodyLoc, item);
  }

  private void notifyUnequip(BodyLoc bodyLoc, Item item) {
    for (EquipListener l : equipListeners) l.onUnequip(this, bodyLoc, item);
  }

  public interface EquipListener {
    void onEquip(ItemData items, BodyLoc bodyLoc, Item item);
    void onUnequip(ItemData items, BodyLoc bodyLoc, Item item);
  }

  public boolean addAlternateListener(AlternateListener l) {
    alternateListeners.add(l);
    return true;
  }

  public boolean removeAlternateListener(AlternateListener l) {
    return alternateListeners.removeValue(l, true);
  }

  private void notifyAlternated(int alternate, Item LH, Item RH) {
    for (AlternateListener l : alternateListeners) l.onAlternated(this, alternate, LH, RH);
  }

  public interface AlternateListener {
    void onAlternated(ItemData items, int alternate, Item LH, Item RH);
  }

  public boolean addUpdateListener(UpdateListener l) {
    if (updateListeners.contains(l, true)) return false;
    updateListeners.add(l);
    return true;
  }

  private void notifyUpdated() {
    for (UpdateListener l : updateListeners) l.onUpdated(this);
  }

  public interface UpdateListener {
    void onUpdated(ItemData itemData);
  }

  public boolean addStoreListener(StoreListener l) {
    storeListeners.add(l);
    return true;
  }

  private void notifyStoreAdded(Item item) {
    for (StoreListener l : storeListeners) l.onAdded(this, item.storeLoc, item);
  }

  private void notifyStoreRemoved(Item item) {
    for (StoreListener l : storeListeners) l.onRemoved(this, item.storeLoc, item);
  }

  public interface StoreListener {
    void onAdded(ItemData items, StoreLoc storeLoc, Item item);
    void onRemoved(ItemData items, StoreLoc storeLoc, Item item);
  }

  void setLocation(Item item, Location location) {
    if (item.location != location) {
      Location oldLocation = item.location;
      item.location = location;
      notifyLocationChanged(item, oldLocation);
    }
  }

  public boolean addLocationListener(LocationListener l) {
    locationListeners.add(l);
    return true;
  }

  public boolean removeLocationListener(LocationListener l) {
    return locationListeners.removeValue(l, true);
  }

  private void notifyLocationChanged(Item item, Location oldLocation) {
    for (LocationListener l : locationListeners) l.onChanged(this, oldLocation, item.location, item);
  }

  public interface LocationListener {
    void onChanged(ItemData items, Location oldLocation, Location location, Item item);
  }
}
