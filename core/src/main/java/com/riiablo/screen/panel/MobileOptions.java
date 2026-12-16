package com.riiablo.screen.panel;

import com.badlogic.gdx.Preferences;
import com.riiablo.engine.client.PickupFilter;
import com.riiablo.engine.client.MobileAssist;
import com.badlogic.gdx.math.MathUtils;

/** Device-local HUD preferences, never part of character or network data. */
final class MobileOptions {
  static final String STORE = "riiablo.mobile.controls.v1";
  int scale = 100, opacity = 100, left, up;
  boolean itemsFirst, skipGold, groundNames;
  int hiddenTypes, hiddenButtons;
  int life, mana, interval = 3;
  boolean refill, merge, alerts, metrics;
  int emergency, slot;
  MobileAssist.Priority priority = MobileAssist.Priority.BELT;
  private final String[] presets = new String[3];

  String rules() {
    return "RIIABLO1," + (skipGold ? 1 : 0) + "," + hiddenTypes + "," + gear.name();
  }

  void importRules(String text) {
    String[] fields = text.trim().split(",", -1);
    if (fields.length != 4 || !"RIIABLO1".equals(fields[0])
        || !fields[1].matches("[01]") || !fields[2].matches("[0-9]{1,2}"))
      throw new IllegalArgumentException("Unknown filter format");
    int mask = Integer.parseInt(fields[2]);
    if (mask > 63) throw new IllegalArgumentException("Unknown item type");
    PickupFilter.Gear quality = PickupFilter.Gear.valueOf(fields[3]);
    skipGold = "1".equals(fields[1]);
    hiddenTypes = mask;
    gear = quality;
  }

  void nextPreset() {
    presets[slot] = rules();
    slot = (slot + 1) % presets.length;
    importRules(presets[slot] == null ? "RIIABLO1,0,0,ALL" : presets[slot]);
  }
  MobileAssist.Loot loot = MobileAssist.Loot.OFF;
  PickupFilter.Gear gear = PickupFilter.Gear.ALL;
  static final int BUTTONS = 6;
  final int[] dx = new int[BUTTONS], dy = new int[BUTTONS], zoom = new int[BUTTONS];

  static String profile(int id) {
    return id >= 0 && id < 7 ? STORE + ".class." + id : STORE;
  }

  PickupFilter filter() { return new PickupFilter(skipGold, hiddenTypes, gear); }
  enum Weather { FULL, AUTO, LOW }
  Weather weather = Weather.FULL;

  MobileOptions() { java.util.Arrays.fill(zoom, 100); }

  MobileOptions(MobileOptions other) {
    scale = other.scale;
    opacity = other.opacity;
    left = other.left;
    up = other.up;
    itemsFirst = other.itemsFirst;
    skipGold = other.skipGold;
    weather = other.weather;
    gear = other.gear;
    life = other.life;
    mana = other.mana;
    interval = other.interval;
    emergency = other.emergency;
    priority = other.priority;
    alerts = other.alerts;
    metrics = other.metrics;
    slot = other.slot;
    System.arraycopy(other.presets, 0, presets, 0, presets.length);
    refill = other.refill;
    merge = other.merge;
    loot = other.loot;
    hiddenTypes = other.hiddenTypes;
    hiddenButtons = other.hiddenButtons;
    groundNames = other.groundNames;
    System.arraycopy(other.dx, 0, dx, 0, BUTTONS);
    System.arraycopy(other.dy, 0, dy, 0, BUTTONS);
    System.arraycopy(other.zoom, 0, zoom, 0, BUTTONS);
  }

  static MobileOptions load(Preferences store) {
    MobileOptions values = new MobileOptions();
    if (store == null) return values;
    try {
      values.scale = MathUtils.clamp(store.getInteger("scale", 100), 80, 120);
      values.opacity = MathUtils.clamp(store.getInteger("opacity", 100), 40, 100);
      values.left = MathUtils.clamp(store.getInteger("left", 0), 0, 160);
      values.up = MathUtils.clamp(store.getInteger("up", 0), 0, 160);
      values.itemsFirst = store.getBoolean("itemsFirst", false);
      values.skipGold = store.getBoolean("skipGold", false);
      values.hiddenTypes = store.getInteger("hiddenTypes", 0) & 63;
      values.hiddenButtons = store.getInteger("hiddenButtons", 0) & 63;
      int hp = store.getInteger("drinkLife", 0), mp = store.getInteger("drinkMana", 0);
      values.life = hp >= 0 && hp <= 90 ? hp : 0;
      values.mana = mp >= 0 && mp <= 90 ? mp : 0;
      int interval = store.getInteger("drinkInterval", 3);
      values.interval = interval >= 1 && interval <= 10 ? interval : 3;
      int threshold = store.getInteger("emergency", 0);
      values.emergency = threshold >= 0 && threshold <= 50 ? threshold : 0;
      String order = store.getString("priority", "BELT");
      if (order != null) values.priority = MobileAssist.Priority.valueOf(order);
      values.alerts = store.getBoolean("alerts", false);
      values.metrics = store.getBoolean("metrics", false);
      values.slot = MathUtils.clamp(store.getInteger("preset", 0), 0, 2);
      for (int i = 0; i < values.presets.length; i++) {
        String rule = store.getString("preset" + i, null);
        if (rule != null) {
          try {
            new MobileOptions().importRules(rule);
            values.presets[i] = rule;
          } catch (IllegalArgumentException invalid) { /* reset just this slot */ }
        }
      }
      values.refill = store.getBoolean("refill", false);
      values.merge = store.getBoolean("merge", false);
      String mode = store.getString("loot", "OFF");
      if (mode != null) values.loot = MobileAssist.Loot.valueOf(mode);
      values.groundNames = store.getBoolean("groundNames", false);
      String level = store.getString("gear", "ALL");
      if (level != null) values.gear = PickupFilter.Gear.valueOf(level);
      for (int i = 0; i < BUTTONS; i++) {
        values.dx[i] = MathUtils.clamp(store.getInteger("dx" + i, 0), -4096, 4096);
        values.dy[i] = MathUtils.clamp(store.getInteger("dy" + i, 0), -4096, 4096);
        int zoom = store.getInteger("zoom" + i, 100);
        values.zoom[i] = zoom == 0 ? 100 : MathUtils.clamp(zoom, 60, 150);
      }
      values.weather = Weather.valueOf(store.getString("weather", "FULL"));
    } catch (RuntimeException invalid) {
      return new MobileOptions();
    }
    return values;
  }

  void save(Preferences store) {
    store.putInteger("scale", scale);
    store.putInteger("opacity", opacity);
    store.putInteger("left", left);
    store.putInteger("up", up);
    store.putBoolean("itemsFirst", itemsFirst);
    store.putBoolean("skipGold", skipGold);
    store.putString("weather", weather.name());
    store.putInteger("hiddenTypes", hiddenTypes);
    store.putInteger("hiddenButtons", hiddenButtons);
    store.putBoolean("groundNames", groundNames);
    store.putInteger("drinkLife", life);
    store.putInteger("drinkMana", mana);
    store.putInteger("drinkInterval", interval);
    store.putInteger("emergency", emergency);
    store.putString("priority", priority.name());
    store.putBoolean("alerts", alerts);
    store.putBoolean("metrics", metrics);
    store.putInteger("preset", slot);
    presets[slot] = rules();
    for (int i = 0; i < presets.length; i++)
      store.putString("preset" + i, presets[i] == null ? "RIIABLO1,0,0,ALL" : presets[i]);
    store.putBoolean("refill", refill);
    store.putBoolean("merge", merge);
    store.putString("loot", loot.name());
    store.putString("gear", gear.name());
    for (int i = 0; i < BUTTONS; i++) {
      store.putInteger("dx" + i, dx[i]);
      store.putInteger("dy" + i, dy[i]);
      store.putInteger("zoom" + i, zoom[i]);
    }
    store.flush();
  }

  /** Use sustained frame times, not a device model list or a single slow loading frame. */
  static final class Budget {
    private int frames, low, high, tier;
    private float elapsed;

    float sample(Weather mode, float delta) {
      if (mode != Weather.AUTO) {
        frames = low = high = tier = 0;
        elapsed = 0;
        return mode == Weather.LOW ? .25f : 1f;
      }
      if (delta > 0 && delta <= .25f) {
        elapsed += delta;
        ++frames;
        if (elapsed >= 1f) {
          float fps = frames / elapsed;
          low = fps < 27 ? low + 1 : 0;
          high = fps > 45 ? high + 1 : 0;
          if (low >= 3 || high >= 6) {
            tier = MathUtils.clamp(tier + (low >= 3 ? 1 : -1), 0, 2);
            low = high = 0;
          }
          frames = 0;
          elapsed = 0;
        }
      }
      return tier == 0 ? 1f : tier == 1 ? .5f : .25f;
    }
  }
}
