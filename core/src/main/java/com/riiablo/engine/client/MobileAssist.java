package com.riiablo.engine.client;

import com.riiablo.attributes.Stat;
import com.riiablo.attributes.StatRef;
import com.riiablo.engine.SimulationClock;
import com.riiablo.item.Item;
import com.riiablo.item.Type;
import com.riiablo.save.CharData;
import java.util.function.BooleanSupplier;

/** One local character, advanced only from the fixed-step inventory system. */
public final class MobileAssist {
  public enum Loot {
    OFF, GOLD, SUPPLIES, FILTERED;

    boolean allows(Item item) {
      if (item == null || this == OFF || item.base != null && item.base.quest > 0
          || item.type != null && item.type.is(Type.QUES)) return false;
      if ("gld".equalsIgnoreCase(item.code)) return true;
      if (this == FILTERED) return true;
      return this == SUPPLIES && item.type != null
          && (item.type.is(Type.RUNE) || item.type.is(Type.GEM) || item.type.is(Type.POTI));
    }
  }

  public enum Priority { BELT, SMALL, LARGE }
  private Priority priority = Priority.BELT;
  private int emergency, warningWait;
  private Runnable warning;

  public MobileAssist recovery(int percent, Priority priority, Runnable warning) {
    this.emergency = Math.max(0, Math.min(50, percent));
    this.priority = priority;
    this.warning = warning;
    return this;
  }

  private void shortage() {
    if (warning == null || warningWait > 0) return;
    warningWait = SimulationClock.TICKS_PER_SECOND * 10;
    warning.run();
  }

  private final int life, mana, delay;
  private final boolean refill;
  private final Loot loot;
  private final BooleanSupplier playing;
  private int wait, lootWait;
  private int lastDrop = -1;
  private Item attempted;

  public MobileAssist(int life, int mana, int seconds, boolean refill, Loot loot,
      BooleanSupplier playing) {
    this.life = Math.max(0, Math.min(90, life));
    this.mana = Math.max(0, Math.min(90, mana));
    delay = Math.max(1, Math.min(10, seconds)) * SimulationClock.TICKS_PER_SECOND;
    this.refill = refill;
    this.loot = loot;
    this.playing = playing;
  }

  private static int value(CharData hero, short stat) {
    StatRef ref = hero.getStats().aggregate().get(stat);
    return ref == null ? -1 : ref.encodedValues();
  }

  private static boolean low(int current, int max, int percent) {
    return percent > 0 && current >= 0 && max > 0 && 100L * current <= (long) percent * max;
  }

  private int column(CharData hero, String family) {
    int selected = -1, best = 0;
    for (int col = 0; col < 4; ++col) {
      Item potion = hero.getItems().getBeltPotion(col);
      // Rejuvenation inherits both recovery types in the type closure.
      if (potion == null || potion.type == null || potion.typeEntry == null
          || !family.equalsIgnoreCase(potion.typeEntry.Code)
          || family.equals(Type.RPOT) != potion.type.is(Type.RPOT)) continue;
      if (priority == Priority.BELT) return col;
      String code = potion.code;
      int dose = "rvl".equalsIgnoreCase(code) ? 2 : "rvs".equalsIgnoreCase(code) ? 1
          : code == null || code.length() != 3 ? 0 : Character.digit(code.charAt(2), 10);
      if (selected == -1 || (priority == Priority.LARGE ? dose > best : dose < best)) {
        selected = col;
        best = dose;
      }
    }
    return selected;
  }

  private int choose(CharData hero, int hp) {
    int max = value(hero, Stat.maxhp);
    boolean urgent = low(hp, max, emergency);
    if (urgent) {
      int purple = column(hero, Type.RPOT);
      if (purple >= 0) return purple;
      shortage();
    }
    boolean heal = urgent || low(hp, max, life);
    boolean drink = low(value(hero, Stat.mana), value(hero, Stat.maxmana), mana);
    if (!heal && !drink) return -1;
    CharData.PotionCheckpoint active = hero.capturePotionCheckpoint();
    if (heal && active.healthFrames == 0) {
      int col = column(hero, Type.HPOT);
      if (col >= 0) return col;
      shortage();
    }
    if (!drink || active.manaFrames != 0) return -1;
    int col = column(hero, Type.MPOT);
    if (col < 0) shortage();
    return col;
  }

  void tick(ClientItemManager owner, AutoInteracter auto) {
    if (warningWait > 0) warningWait--;
    if (wait > 0) wait--;
    if (lootWait > 0) lootWait--;
    // Artemis publishes entity removals at the end of the step. Check the next tick.
    if (attempted != null) {
      if (owner.mItem.has(lastDrop) && owner.mItem.get(lastDrop).item == attempted)
        lootWait = SimulationClock.TICKS_PER_SECOND * 2;
      attempted = null;
    }
    if ((life == 0 && mana == 0 && emergency == 0 && loot == Loot.OFF) || !playing.getAsBoolean()) return;
    CharData hero = owner.clientContext.charData();
    if (hero == null || hero.getItems().getCursor() != null || owner.clientContext.inventoryVisible()) return;
    int hp = value(hero, Stat.hitpoints);
    if (hp <= 0) return;
    if (wait == 0 && (life > 0 || mana > 0 || emergency > 0)) {
      int col = choose(hero, hp);
      if (col >= 0) {
        consume(owner, hero.getItems().getBeltPotion(col), col);
        return;
      }
    }
    if (loot != Loot.OFF && auto != null && lootWait == 0) {
      lootWait = Math.max(1, SimulationClock.TICKS_PER_SECOND / 3);
      int id = auto.nextPickup(loot);
      if (id >= 0 && owner.mItem.has(id)) {
        lastDrop = id;
        attempted = owner.mItem.get(id).item;
        owner.groundToCursor(id);
      }
    }
  }

  void consume(ClientItemManager owner, Item potion, int column) {
    CharData hero = owner.clientContext.charData();
    owner.useBeltSlot(column);
    if (hero.getItems().contains(potion)) return;
    wait = delay;
    if (refill) hero.getItems().refillBeltColumn(column, potion);
  }
}
