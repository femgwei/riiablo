package com.riiablo.screen.panel;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.badlogic.gdx.Preferences;
import com.riiablo.screen.panel.MobileOptions.Weather;
import org.junit.jupiter.api.Test;

class MobileOptionsTest {
  @Test void defaultsAndInvalidValuesRemainUsable() {
    MobileOptions defaults = MobileOptions.load(null);
    assertEquals(100, defaults.scale);
    assertEquals(100, defaults.opacity);
    assertEquals(Weather.FULL, defaults.weather);
    assertFalse(defaults.itemsFirst);
    assertFalse(defaults.skipGold);
    Preferences prefs = mock(Preferences.class);
    when(prefs.getInteger("scale", 100)).thenReturn(999);
    when(prefs.getInteger("opacity", 100)).thenReturn(-10);
    when(prefs.getInteger("left", 0)).thenReturn(500);
    when(prefs.getString("weather", "FULL")).thenReturn("AUTO");
    MobileOptions values = MobileOptions.load(prefs);
    assertEquals(120, values.scale);
    assertEquals(40, values.opacity);
    assertEquals(160, values.left);
    assertEquals(Weather.AUTO, values.weather);
    when(prefs.getString("weather", "FULL")).thenReturn("corrupt");
    assertEquals(Weather.FULL, MobileOptions.load(prefs).weather);
  }

  @Test void saveFlushesAllOptionsWithoutChangingOriginalDraft() {
    MobileOptions before = new MobileOptions();
    MobileOptions values = new MobileOptions(before);
    values.scale = 90;
    values.opacity = 60;
    values.left = 48;
    values.up = 96;
    values.itemsFirst = values.skipGold = true;
    values.weather = Weather.LOW;
    Preferences prefs = mock(Preferences.class);
    values.save(prefs);
    verify(prefs).putInteger("scale", 90);
    verify(prefs).putInteger("opacity", 60);
    verify(prefs).putInteger("left", 48);
    verify(prefs).putInteger("up", 96);
    verify(prefs).putBoolean("itemsFirst", true);
    verify(prefs).putBoolean("skipGold", true);
    verify(prefs).putString("weather", "LOW");
    verify(prefs).flush();
    assertEquals(100, before.scale);
    assertFalse(before.itemsFirst);
  }

  @Test void classKeysAndEditableArraysStayIndependent() {
    java.util.Set<String> keys = new java.util.HashSet<>();
    for (int id = 0; id < 7; ++id) assertTrue(keys.add(MobileOptions.profile(id)));
    assertEquals(MobileOptions.STORE, MobileOptions.profile(-1));
    assertEquals(MobileOptions.STORE, MobileOptions.profile(7));
    MobileOptions original = new MobileOptions();
    MobileOptions copy = new MobileOptions(original);
    copy.dx[1] = -100;
    copy.zoom[3] = 140;
    copy.hiddenButtons = 4;
    assertEquals(0, original.dx[1]);
    assertEquals(100, original.zoom[3]);
    Preferences prefs = mock(Preferences.class);
    copy.save(prefs);
    verify(prefs).putInteger("dx1", -100);
    verify(prefs).putInteger("zoom3", 140);
    verify(prefs).putInteger("hiddenButtons", 4);
  }

  @Test void assistanceDefaultsAreOffAndDraftCanRoundTrip() {
    MobileOptions defaults = new MobileOptions();
    assertEquals(0, defaults.life + defaults.mana);
    assertFalse(defaults.refill || defaults.merge);
    assertEquals(com.riiablo.engine.client.MobileAssist.Loot.OFF, defaults.loot);
    Preferences prefs = mock(Preferences.class);
    when(prefs.getString("weather", "FULL")).thenReturn("FULL");
    when(prefs.getString("loot", "OFF")).thenReturn("SUPPLIES");
    when(prefs.getInteger("drinkLife", 0)).thenReturn(40);
    when(prefs.getInteger("drinkMana", 0)).thenReturn(200);
    when(prefs.getInteger("drinkInterval", 3)).thenReturn(6);
    when(prefs.getBoolean("refill", false)).thenReturn(true);
    when(prefs.getBoolean("merge", false)).thenReturn(true);
    MobileOptions draft = new MobileOptions(MobileOptions.load(prefs));
    draft.save(prefs);
    verify(prefs).putString("loot", "SUPPLIES");
    verify(prefs).putInteger("drinkLife", 40);
    verify(prefs).putInteger("drinkMana", 0);
    verify(prefs).putInteger("drinkInterval", 6);
    verify(prefs).putBoolean("refill", true);
    verify(prefs).putBoolean("merge", true);
  }

  @Test void adaptiveBudgetNeedsSustainedSlowFramesAndLongerRecovery() {
    MobileOptions.Budget b = new MobileOptions.Budget();
    assertEquals(1f, b.sample(Weather.AUTO, 8));
    for (int i = 0; i < 59; i++) assertEquals(1f, b.sample(Weather.AUTO, .05f));
    assertEquals(.5f, b.sample(Weather.AUTO, .05f));
    for (int i = 0; i < 60; i++) b.sample(Weather.AUTO, .05f);
    assertEquals(.25f, b.sample(Weather.AUTO, Float.NaN));
    for (int i = 0; i < 330; i++) assertEquals(.25f, b.sample(Weather.AUTO, 1f/60));
    for (int i = 0; i < 40; i++) b.sample(Weather.AUTO, 1f/60);
    assertEquals(.5f, b.sample(Weather.AUTO, 0));
    assertEquals(1f, b.sample(Weather.FULL, .05f));
    assertEquals(.25f, b.sample(Weather.LOW, .05f));
    assertEquals(1f, b.sample(Weather.AUTO, .05f));
  }

  @Test void filterSlotsAreIndependentAndBadImportsCannotPartiallyApply() {
    MobileOptions draft = new MobileOptions();
    draft.importRules("RIIABLO1,1,63,RARE_PLUS");
    draft.nextPreset();
    assertEquals("RIIABLO1,0,0,ALL", draft.rules());
    draft.importRules("RIIABLO1,0,12,SPECIAL");
    for (String bad : new String[] {"RIIABLO1,1,64,ALL", "RIIABLO1,1,1,NONE", "RIIABLO2,0,1,ALL", ""})
      assertThrows(IllegalArgumentException.class, () -> draft.importRules(bad));
    assertEquals("RIIABLO1,0,12,SPECIAL", draft.rules());
    MobileOptions copy = new MobileOptions(draft);
    copy.nextPreset();
    copy.nextPreset();
    assertEquals("RIIABLO1,1,63,RARE_PLUS", copy.rules());
    assertEquals(1, draft.slot);
    Preferences prefs = mock(Preferences.class);
    draft.save(prefs);
    verify(prefs).putString("preset0", "RIIABLO1,1,63,RARE_PLUS");
    verify(prefs).putString("preset1", "RIIABLO1,0,12,SPECIAL");
  }
}
