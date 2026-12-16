package com.riiablo.save;

import static org.junit.jupiter.api.Assertions.*;

import com.riiablo.Riiablo;
import com.riiablo.RiiabloTest;
import com.riiablo.item.*;
import org.junit.jupiter.api.Test;

class MobileStorageTest extends RiiabloTest {
  private static CharData character() {
    return CharData.obtain().clear().set(0, false, "Storage", Riiablo.AMAZON);
  }

  private static Item add(ItemData data, String code) {
    Item item = new ItemGenerator().generate(code);
    item.quality = Quality.NORMAL;
    item.version = Item.VERSION_110;
    item.ilvl = 1;
    item.id = data.getItems().size + 1;
    assertTrue(data.addToInventory(item));
    return item;
  }

  @Test void fullInventoryOrCursorLeavesBeltUntouched() {
    ItemData data = character().getItems();
    Item potion = add(data, "hp1");
    assertTrue(data.quickMove(potion, false));
    assertEquals(Location.BELT, potion.location);
    for (int i = 0; i < 10; i++) add(data, "cap");
    assertFalse(data.quickMove(potion, false));
    assertEquals(Location.BELT, potion.location);
    data.pickup(1);
    assertFalse(data.quickMove(potion, false));
    assertFalse(data.organizeInventory());
    assertEquals(11, data.getItems().size);
  }

  @Test void fullBeltDoesNotDisplaceAnyExistingPotion() {
    ItemData data = character().getItems();
    for (int i = 0; i < 4; i++) assertTrue(data.quickMove(add(data, "hp1"), false));
    Item extra = add(data, "hp1");
    assertFalse(data.quickMove(extra, false));
    assertEquals(StoreLoc.INVENTORY, extra.storeLoc);
    assertEquals(4, data.getLocation(Location.BELT).size);
    assertEquals(5, data.getItems().size);
  }

  @Test void fullStashAndClosedStashPreserveItems() {
    ItemData data = character().getItems();
    com.riiablo.codec.excel.Inventory.Entry bank = Riiablo.files.inventory.get("Big Bank Page 1");
    for (int i = 0; i < bank.gridX * bank.gridY; i++) {
      Item potion = add(data, "hp1");
      assertTrue(data.quickMove(potion, true));
      assertFalse(data.quickMove(potion, false));
    }
    Item last = add(data, "hp1");
    assertFalse(data.quickMove(last, true));
    assertEquals(StoreLoc.INVENTORY, last.storeLoc);
    assertNull(data.getCursor());
    assertEquals(bank.gridX * bank.gridY + 1, data.getItems().size);
  }

  @Test void invalidOrOverlappingCoordinatesRejectTheWholePlan() {
    ItemData data = character().getItems();
    Item a = add(data, "cap"), b = add(data, "cap");
    a.gridX = 9;
    assertFalse(data.organizeInventory());
    assertEquals(9, a.gridX);
    a.gridX = b.gridX;
    assertFalse(data.organizeInventory());
    assertFalse(data.quickMove(b, true));
    assertEquals(StoreLoc.INVENTORY, b.storeLoc);
  }

  private static void quantity(Item item, int count) {
    item.attrs.base().put(com.riiablo.attributes.Stat.quantity, count);
    item.attrs.aggregate().put(com.riiablo.attributes.Stat.quantity, count);
  }

  private static int quantity(Item item) {
    return item.attrs.base().get(com.riiablo.attributes.Stat.quantity).asInt();
  }

  @Test void mergeIsOptionalAndHonorsTomeAndQuiverCapacity() {
    CharData hero = character();
    ItemData data = hero.getItems();
    Item scroll = add(data, "tsc"), tome = add(data, "tbk"), identify = add(data, "isc");
    Item first = add(data, "aqv"), second = add(data, "aqv"), bolts = add(data, "cqv");
    quantity(first, first.base.maxstack - 2);
    quantity(second, 9);
    quantity(bolts, 5);
    quantity(tome, 0);
    assertTrue(data.organizeInventory());
    assertEquals(6, data.getItems().size);
    assertTrue(data.organizeInventory(true));
    assertEquals(1, quantity(tome));
    assertFalse(data.contains(scroll));
    assertTrue(data.contains(identify));
    assertEquals(first.base.maxstack, quantity(first));
    assertEquals(7, quantity(second));
    assertEquals(5, quantity(bolts));
    assertEquals(5, data.getItems().size);
    assertTrue(data.organizeInventory(true));
    assertEquals(7, quantity(second));
    assertNull(data.getCursor());
  }

  @Test void mergedArrowsKeepTheirTotalAfterNativeSaveReload() {
    CharData hero = character();
    ItemData data = hero.getItems();
    Item first = add(data, "aqv"), second = add(data, "aqv");
    quantity(first, 5);
    quantity(second, 10);
    assertTrue(data.organizeInventory(true));
    assertEquals(1, data.getItems().size);
    assertEquals(15, quantity(first));
    byte[] bytes = new D2SWriter96().writeD2S(D2SWriter96.createD2S(hero));
    ItemData restored = CharData.obtain().load(D2SReader.INSTANCE.readComplete(bytes)).getItems();
    assertEquals(1, restored.getItems().size);
    assertEquals(15, quantity(restored.getItem(0)));
  }

  @Test void malformedPlacementCannotPartiallyMerge() {
    ItemData data = character().getItems();
    Item first = add(data, "aqv"), second = add(data, "aqv");
    quantity(first, 5);
    quantity(second, 10);
    second.gridX = first.gridX;
    second.gridY = first.gridY;
    assertFalse(data.organizeInventory(true));
    assertEquals(5, quantity(first));
    assertEquals(10, quantity(second));
    assertTrue(data.contains(second));
  }

  @Test void mixedLayoutSurvivesSaveAndReload() {
    CharData hero = character();
    ItemData data = hero.getItems();
    Item potion = add(data, "hp1"), spare = add(data, "mp1"), hat = add(data, "cap");
    assertTrue(data.quickMove(spare, true));
    assertFalse(data.quickMove(spare, false));
    assertTrue(data.quickMove(spare, true));
    assertTrue(data.quickMove(potion, false));
    assertTrue(data.quickMove(potion, false));
    assertTrue(data.quickMove(potion, false));
    assertTrue(data.quickMove(spare, true));
    assertTrue(data.organizeInventory());
    assertEquals(0, hat.gridX);
    assertSame(hat, data.getItems().get(2));
    byte[] bytes = new D2SWriter96().writeD2S(D2SWriter96.createD2S(hero));
    ItemData restored = CharData.obtain().load(D2SReader.INSTANCE.readComplete(bytes)).getItems();
    assertEquals(3, restored.getItems().size);
    assertEquals(1, restored.getLocation(Location.BELT).size);
    assertEquals(1, restored.getStore(StoreLoc.STASH).size);
    assertEquals(1, restored.getStore(StoreLoc.INVENTORY).size);
  }
}
