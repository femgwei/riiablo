package com.riiablo.engine.client;

import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

import com.artemis.World;
import com.artemis.WorldConfigurationBuilder;
import com.riiablo.engine.client.event.InteractEvent;
import com.riiablo.engine.server.component.Interactable;
import com.riiablo.engine.server.component.Position;
import com.riiablo.engine.shared.component.Selectable;
import org.junit.jupiter.api.Test;

class AutoInteracterTest {
  @Test void wheelKeepsOrderAndRejectsRecycledOrOutOfRangeChoices() {
    World world = new World(new WorldConfigurationBuilder().build());
    try {
      AutoInteracter auto = new AutoInteracter();
      auto.mPosition = world.getMapper(Position.class);
      auto.mInteractable = world.getMapper(Interactable.class);
      auto.mSelectable = world.getMapper(Selectable.class);
      auto.mIdentity = world.getMapper(com.riiablo.engine.server.component.NativePathIdentity.class);
      auto.hoveredManager = mock(HoveredManager.class);
      int player = world.create(), a = world.create(), b = world.create();
      auto.clientPlayer = () -> player;
      auto.mPosition.create(player).position.setZero();
      Interactable.Interactor use = mock(Interactable.Interactor.class);
      for (int id : new int[] {a, b}) {
        auto.mPosition.create(id).position.set(1, 0);
        auto.mSelectable.create(id);
        auto.mInteractable.create(id).set(1, use);
        auto.mIdentity.create(id).allocated(world, id);
      }
      world.process();
      auto.begin(); auto.process(b); auto.process(a); auto.end();
      AutoInteracter.Choice[] choices = auto.choices();
      assertEquals(a, choices[0].id);
      auto.mPosition.get(b).position.set(.1f, 0);
      assertEquals(b, auto.choices()[0].id);
      assertEquals(a, choices[0].id);
      auto.mIdentity.get(a).allocated(world, a);
      assertFalse(auto.useChoice(choices[0]));
      auto.mPosition.get(b).position.set(4, 0);
      assertFalse(auto.useChoice(choices[1]));
      verifyNoInteractions(use);
      auto.mPosition.get(b).position.set(.1f, 0);
      assertTrue(auto.useChoice(choices[1]));
      verify(use).interact(player, b);
      auto.clientPlayer = () -> -1;
      assertFalse(auto.useChoice(choices[1]));
      verifyNoMoreInteractions(use);
    } finally { world.dispose(); }
  }

  @Test void removalInvalidatesTokenlessSlotsAndDeadPlayersCannotInteract() {
    HoveredManager hover = new HoveredManager();
    AutoInteracter auto = new AutoInteracter();
    ClientUnitLifecycleSystem.LocalAuthority authority = mock(ClientUnitLifecycleSystem.LocalAuthority.class);
    World world = new World(new WorldConfigurationBuilder()
        .with(hover, new ClientUnitLifecycleSystem(authority, null), auto).build()
        .register("iso", new com.riiablo.camera.IsometricCamera()));
    try {
      hover.setEnabled(false);
      int player = world.create(), id = world.create();
      auto.clientPlayer = () -> player;
      auto.mPosition.create(player).position.setZero();
      auto.mPosition.create(id).position.set(1, 0);
      auto.mSelectable.create(id);
      Interactable.Interactor use = mock(Interactable.Interactor.class);
      auto.mInteractable.create(id).set(1, use);
      world.process();
      long revision = auto.selectionRevision();
      AutoInteracter.Choice choice = auto.choices()[0];
      auto.mSelectable.remove(id);
      world.process();
      auto.mSelectable.create(id);
      world.process();
      assertNotEquals(revision, auto.selectionRevision());
      assertFalse(auto.useChoice(choice));
      AutoInteracter.Choice fresh = auto.choices()[0];
      when(authority.isPlayerDead(player)).thenReturn(true);
      assertFalse(auto.useChoice(fresh));
      assertEquals(0, auto.choices().length);
      auto.onInteract(InteractEvent.obtain());
      verifyNoInteractions(use);
      when(authority.isPlayerDead(player)).thenReturn(false);
      assertTrue(auto.useChoice(fresh));
      verify(use).interact(player, id);
    } finally { world.dispose(); }
  }

  @Test void optionalItemPriorityAndGoldFilterAffectHighlightAndWheelOnly() {
    HoveredManager hover = new HoveredManager();
    AutoInteracter auto = new AutoInteracter();
    World world = new World(new WorldConfigurationBuilder()
        .with(hover, new ClientUnitLifecycleSystem(null, null), auto).build()
        .register("iso", new com.riiablo.camera.IsometricCamera()));
    try {
      hover.setEnabled(false);
      int player = world.create(), npc = world.create(), gold = world.create(), item = world.create();
      auto.clientPlayer = () -> player;
      auto.mPosition.create(player).position.setZero();
      Interactable.Interactor use = mock(Interactable.Interactor.class);
      for (int id : new int[] {npc, gold, item}) {
        auto.mPosition.create(id).position.set(id, 0);
        auto.mSelectable.create(id);
        auto.mInteractable.create(id).set(3, use);
      }
      auto.mItem.create(gold).item = mock(com.riiablo.item.Item.class);
      auto.mItem.get(gold).item.code = "gld";
      auto.mItem.create(item);
      world.process();
      assertEquals(npc, auto.choices()[0].id);
      auto.configurePickup(true, false);
      world.process();
      assertEquals(gold, auto.nextPickup(MobileAssist.Loot.GOLD));
      auto.mItem.get(gold).manualPickupOnly = true;
      assertEquals(-1, auto.nextPickup(MobileAssist.Loot.GOLD));
      auto.mItem.get(gold).manualPickupOnly = false;
      auto.mItem.get(gold).skillReserved = true;
      assertEquals(-1, auto.nextPickup(MobileAssist.Loot.GOLD));
      auto.mItem.get(gold).skillReserved = false;
      auto.mPosition.get(gold).position.set(4, 0);
      assertEquals(-1, auto.nextPickup(MobileAssist.Loot.GOLD));
      auto.mPosition.get(gold).position.set(gold, 0);
      AutoInteracter.Choice coin = auto.choices()[0];
      assertEquals(gold, coin.id);
      auto.onInteract(InteractEvent.obtain());
      verify(use).interact(player, gold);
      auto.configurePickup(true, true);
      assertFalse(auto.useChoice(coin));
      assertEquals(-1, auto.nextPickup(MobileAssist.Loot.GOLD));
      world.process();
      assertEquals(2, auto.choices().length);
      assertEquals(item, auto.choices()[0].id);
      auto.onInteract(InteractEvent.obtain());
      verify(use).interact(player, item);
      AutoInteracter.Choice prior = auto.choices()[0];
      com.riiablo.item.Item potion = mock(com.riiablo.item.Item.class);
      potion.type = mock(com.riiablo.item.Type.class);
      when(potion.type.is(com.riiablo.item.Type.POTI)).thenReturn(true);
      auto.mItem.get(item).item = potion;
      auto.configurePickup(true, new PickupFilter(true, PickupFilter.POTIONS, PickupFilter.Gear.ALL));
      assertFalse(auto.useChoice(prior));
      auto.onInteract(InteractEvent.obtain());
      world.process();
      assertEquals(1, auto.choices().length);
      assertEquals(npc, auto.choices()[0].id);
      assertTrue(auto.mItem.has(gold));
      assertTrue(auto.mSelectable.has(gold));
      verifyNoMoreInteractions(use);
    } finally { world.dispose(); }
  }

  @Test void highlightCycleAndUseShareOneLiveSelection() {
    World world = new World(new WorldConfigurationBuilder().build());
    try {
      AutoInteracter auto = new AutoInteracter();
      auto.mPosition = world.getMapper(Position.class);
      auto.mInteractable = world.getMapper(Interactable.class);
      auto.mSelectable = world.getMapper(Selectable.class);
      auto.mIdentity = world.getMapper(com.riiablo.engine.server.component.NativePathIdentity.class);
      auto.hoveredManager = mock(HoveredManager.class);
      int player = world.create(), a = world.create(), b = world.create();
      auto.clientPlayer = () -> player;
      auto.mPosition.create(player).position.setZero();
      Interactable.Interactor use = mock(Interactable.Interactor.class);
      for (int id : new int[] {a, b}) {
        auto.mPosition.create(id).position.set(1, 0);
        auto.mSelectable.create(id);
        auto.mInteractable.create(id).set(1, use);
      }
      world.process();
      auto.begin(); auto.process(b); auto.process(a); auto.end();
      verify(auto.hoveredManager).setHovered(a, true);
      verify(auto.hoveredManager, never()).setHovered(b, true);
      long initial = auto.selectionRevision();
      auto.onInteract(InteractEvent.cycle());
      long manual = auto.selectionRevision();
      org.junit.jupiter.api.Assertions.assertNotEquals(initial, manual);
      verifyNoInteractions(use);
      verify(auto.hoveredManager).setHovered(b, true);
      auto.begin(); auto.process(a); auto.process(b); auto.end();
      org.junit.jupiter.api.Assertions.assertEquals(manual, auto.selectionRevision());
      auto.onInteract(InteractEvent.obtain());
      verify(use).interact(player, b);
      auto.mPosition.get(b).position.set(5, 0);
      auto.onInteract(InteractEvent.obtain());
      auto.clientPlayer = () -> -1;
      auto.begin(); auto.process(a); auto.process(b); auto.end();
      auto.onInteract(InteractEvent.obtain());
      verifyNoMoreInteractions(use);
    } finally {
      world.dispose();
    }
  }
}
