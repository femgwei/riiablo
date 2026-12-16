package com.riiablo.engine.client;

import com.riiablo.item.Item;
import com.riiablo.item.Quality;
import com.riiablo.item.Type;

/** Shared by the interaction wheel, automatic targeting and ground names. */
public final class PickupFilter {
  public enum Gear { ALL, MAGIC_PLUS, RARE_PLUS, SPECIAL }
  public static final int RUNES = 1, GEMS = 2, POTIONS = 4, WEAPONS = 8, ARMOR = 16, JEWELRY = 32;
  public static final PickupFilter ALL = new PickupFilter(false, 0, Gear.ALL);

  final boolean skipGold;
  final int hidden;
  final Gear gear;

  public PickupFilter(boolean skipGold, int hidden, Gear gear) {
    this.skipGold = skipGold;
    this.hidden = hidden & 63;
    this.gear = gear;
  }

  boolean sameRules(PickupFilter other) {
    return skipGold == other.skipGold && hidden == other.hidden && gear == other.gear;
  }

  public boolean accepts(Item item) {
    if (item == null || (item.base != null && item.base.quest > 0)) return true;
    Type type = item.type;
    if (type != null && type.is(Type.QUES)) return true;
    if ("gld".equalsIgnoreCase(item.code)) return !skipGold;
    if (type == null || hidden == 0 && gear == Gear.ALL) return true;
    if (type.is(Type.RUNE)) return (hidden & RUNES) == 0;
    if (type.is(Type.GEM)) return (hidden & GEMS) == 0;
    if (type.is(Type.POTI)) return (hidden & POTIONS) == 0;
    int kind = type.is(Type.WEAP) ? WEAPONS : type.is(Type.ARMO) ? ARMOR
        : type.is(Type.RING) || type.is(Type.AMUL) || type.is(Type.JEWL) ? JEWELRY : 0;
    if (kind == 0) return true;
    if ((hidden & kind) != 0) return false;
    Quality q = item.quality;
    if (gear == Gear.ALL || q == null || q == Quality.NONE) return true;
    // Set is below Rare in serialized order. Never use ordinal comparisons here.
    return q == Quality.SET || q == Quality.UNIQUE || q == Quality.CRAFTED
        || q == Quality.RARE && gear != Gear.SPECIAL
        || q == Quality.MAGIC && gear == Gear.MAGIC_PLUS;
  }
}
