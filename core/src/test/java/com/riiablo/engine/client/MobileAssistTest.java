package com.riiablo.engine.client;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.riiablo.Riiablo;
import com.riiablo.RiiabloTest;
import com.riiablo.attributes.Stat;
import com.riiablo.engine.SimulationClock;
import com.riiablo.item.Item;
import com.riiablo.item.ItemGenerator;
import com.riiablo.item.Location;
import com.riiablo.save.CharData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MobileAssistTest extends RiiabloTest {
  private CharData hero;
  private ClientItemManager owner;
  private ClientItemContextPort context;
  private boolean active = true;

  @BeforeEach void setupHero() {
    hero = CharData.obtain().clear().set(0, false, "Assist", Riiablo.AMAZON);
    context = mock(ClientItemContextPort.class);
    when(context.charData()).thenReturn(hero);
    when(context.playerId()).thenReturn(2);
    owner = new ClientItemManager(context);
    hero.getStats().base().put(Stat.hitpoints, 30f);
    hero.getStats().base().put(Stat.maxhp, 100f);
    hero.getStats().base().put(Stat.mana, 0f);
    hero.getStats().base().put(Stat.maxmana, 100f);
    hero.getStats().reset();
    owner.intents().configureAssist(settings(), false);
  }

  private MobileAssist settings() {
    return new MobileAssist(30, 20, 2, true, MobileAssist.Loot.OFF, () -> active);
  }

  private Item belt(String code) {
    Item item = new ItemGenerator().generate(code);
    assertTrue(hero.getItems().addPotionToBelt(item));
    return item;
  }

  private void ticks(int n) {
    for (int i = 0; i < n; i++) owner.intents().processSystem();
  }

  @Test void prioritizesLifeAndRespectsDelayAndExistingEffects() {
    Item mana = belt("mp1"), life = belt("hp1"), second = belt("hp2");
    ticks(1);
    assertFalse(hero.getItems().contains(life));
    assertTrue(hero.getItems().contains(mana));
    ticks(2 * SimulationClock.TICKS_PER_SECOND - 1);
    assertTrue(hero.getItems().contains(mana));
    ticks(1);
    assertFalse(hero.getItems().contains(mana));
    ticks(300);
    assertTrue(hero.getItems().contains(second));
    assertTrue(hero.capturePotionCheckpoint().healthFrames > 0);
  }

  @Test void refillPrefersExactDoseAndWorksAfterManualUse() {
    Item used = belt("hp1");
    Item other = new ItemGenerator().generate("hp2"), exact = new ItemGenerator().generate("hp1");
    assertTrue(hero.getItems().addToInventory(other));
    assertTrue(hero.getItems().addToInventory(exact));
    owner.intents().useBeltSlot(0);
    assertTrue(hero.getItems().contains(used));
    ticks(1);
    assertSame(exact, hero.getItems().getBeltPotion(0));
    assertEquals(Location.STORED, other.location);
    assertFalse(hero.getItems().contains(used));
  }

  @Test void rejectsDeadBlockedOrRemoteCharactersAndNeverSpendsRejuvenation() {
    Item purple = belt("rvs"), life = belt("hp1");
    active = false;
    ticks(1);
    active = true;
    when(context.inventoryVisible()).thenReturn(true);
    ticks(1);
    when(context.inventoryVisible()).thenReturn(false);
    ClientItemIntentSystem remote = new NetworkedClientItemManager(context).intents();
    remote.configureAssist(settings(), true);
    remote.processSystem();
    hero.getStats().aggregate().put(Stat.hitpoints, 0f);
    ticks(1);
    assertTrue(hero.getItems().contains(life));
    hero.getStats().aggregate().put(Stat.hitpoints, 30.5f);
    ticks(1);
    assertTrue(hero.getItems().contains(life));
    hero.getStats().aggregate().put(Stat.hitpoints, 5f);
    ticks(100);
    assertTrue(hero.getItems().contains(purple));
    assertFalse(hero.getItems().contains(life));
  }

  @Test void refillNeverSubstitutesRejuvenationForRedPotions() {
    belt("hp1");
    Item purple = new ItemGenerator().generate("rvs");
    assertTrue(hero.getItems().addToInventory(purple));
    owner.intents().useBeltSlot(0);
    ticks(1);
    assertNull(hero.getItems().getBeltPotion(0));
    assertEquals(Location.STORED, purple.location);
  }

  @Test void fixedStepLootUsesTheLocalPickupPathAndBacksOffOnFailure() {
    com.artemis.World world = new com.artemis.World();
    try {
      ClientItemManager manager = spy(new ClientItemManager(context));
      manager.mItem = world.getMapper(com.riiablo.engine.server.component.Item.class);
      int id = world.create();
      manager.mItem.create(id).item = new ItemGenerator().generate("hp1");
      AutoInteracter auto = mock(AutoInteracter.class);
      when(auto.nextPickup(MobileAssist.Loot.SUPPLIES)).thenReturn(id);
      doNothing().when(manager).groundToCursor(id);
      ClientItemIntentSystem intents = manager.intents();
      intents.autoInteracter = auto;
      intents.configureAssist(new MobileAssist(0, 0, 3, false, MobileAssist.Loot.SUPPLIES,
          () -> active), false);
      active = false;
      intents.processSystem();
      verify(manager, never()).groundToCursor(anyInt());
      active = true;
      for (int i = 0; i < SimulationClock.TICKS_PER_SECOND; i++) intents.processSystem();
      verify(manager).groundToCursor(id);
      for (int i = 0; i < SimulationClock.TICKS_PER_SECOND + 2; i++) intents.processSystem();
      verify(manager, times(2)).groundToCursor(id);
    } finally { world.dispose(); }
  }

  @Test void suppliesRespectItemFamiliesAndKeepQuestDropsManual() {
    ItemGenerator generator = new ItemGenerator();
    assertTrue(MobileAssist.Loot.SUPPLIES.allows(generator.generate("hp1")));
    assertTrue(MobileAssist.Loot.SUPPLIES.allows(generator.generate("r01")));
    assertFalse(MobileAssist.Loot.GOLD.allows(generator.generate("r01")));
    assertFalse(MobileAssist.Loot.SUPPLIES.allows(generator.generate("cap")));
    assertFalse(MobileAssist.Loot.FILTERED.allows(generator.generate("leg")));
    assertTrue(MobileAssist.Loot.FILTERED.allows(generator.generate("cap")));
  }

  @Test void emergencyIsExplicitAndCanPrioritizeFullRejuvenation() {
    Item small = belt("rvs"), large = belt("rvl"), red = belt("hp1");
    owner.intents().configureAssist(settings().recovery(30, MobileAssist.Priority.LARGE, null), false);
    ticks(1);
    assertFalse(hero.getItems().contains(large));
    assertTrue(hero.getItems().contains(small));
    assertTrue(hero.getItems().contains(red));
  }

  @Test void missingPurpleWarnsOnceAndFallsBackToSmallestHealthDose() {
    Runnable warning = mock(Runnable.class);
    Item large = belt("hp4"), small = belt("hp1");
    owner.intents().configureAssist(settings().recovery(30, MobileAssist.Priority.SMALL, warning), false);
    ticks(3 * SimulationClock.TICKS_PER_SECOND);
    verify(warning).run();
    assertTrue(hero.getItems().contains(large));
    assertFalse(hero.getItems().contains(small));
  }
}
