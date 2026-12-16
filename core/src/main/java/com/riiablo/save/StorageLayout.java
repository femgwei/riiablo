package com.riiablo.save;

import com.riiablo.item.Item;
import com.riiablo.item.Location;
import com.riiablo.item.StoreLoc;
import java.util.ArrayList;
import java.util.Comparator;

/** Plan against a separate grid. No cursor, ownership or quantity changes while searching. */
final class StorageLayout {
  final int width, height;
  private final boolean[] used;

  private StorageLayout(int width, int height) {
    this.width = width;
    this.height = height;
    used = new boolean[width * height];
  }

  static StorageLayout read(ItemData data, StoreLoc store, int width, int height) {
    if (width < 1 || height < 1 || width > 16 || height > 16) return null;
    StorageLayout grid = new StorageLayout(width, height);
    for (Item item : data.getItems()) {
      if (item != null && item.location == Location.STORED && item.storeLoc == store
          && !grid.reserve(item, item.gridX, item.gridY)) return null;
    }
    return grid;
  }

  private boolean reserve(Item item, int x, int y) {
    if (item.base == null || x < 0 || y < 0) return false;
    int w = item.base.invwidth, h = item.base.invheight;
    if (w < 1 || h < 1 || w > width - x || h > height - y) return false;
    for (int r = y; r < y + h; ++r)
      for (int col = x; col < x + w; ++col)
        if (used[r * width + col]) return false;
    for (int r = y; r < y + h; ++r)
      java.util.Arrays.fill(used, r * width + x, r * width + x + w, true);
    return true;
  }

  int firstFit(Item item) {
    for (int i = 0; i < used.length; i++) {
      if (!used[i] && reserve(item, i % width, i / width)) return i;
    }
    return -1;
  }

  static boolean organize(ItemData data, java.util.Map<Item, Integer> quantities) {
    if (data.getCursor() != null || read(data, StoreLoc.INVENTORY, 10, 4) == null) return false;
    ArrayList<Item> items = new ArrayList<>();
    for (Item item : data.getItems()) {
      if (item != null && item.location == Location.STORED && item.storeLoc == StoreLoc.INVENTORY
          && quantities.getOrDefault(item, 1) > 0) items.add(item);
    }
    items.sort(Comparator.comparingInt((Item i) -> i.base.invheight)
        .thenComparingInt(i -> i.base.invwidth).reversed());
    StorageLayout grid = new StorageLayout(10, 4);
    int[] slots = new int[items.size()];
    for (int i = 0; i < slots.length; ++i) {
      slots[i] = grid.firstFit(items.get(i));
      if (slots[i] < 0) return false;
    }
    for (int i = 0; i < slots.length; ++i) {
      Item item = items.get(i);
      item.gridX = (byte) (slots[i] % grid.width);
      item.gridY = (byte) (slots[i] / grid.width);
    }
    return true;
  }
}
