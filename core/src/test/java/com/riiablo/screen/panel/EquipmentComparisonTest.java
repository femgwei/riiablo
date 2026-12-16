package com.riiablo.screen.panel;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.riiablo.RiiabloTest;
import com.riiablo.item.BodyLoc;
import com.riiablo.item.Item;
import com.riiablo.item.ItemGenerator;
import com.riiablo.save.ItemData;
import org.junit.jupiter.api.Test;

class EquipmentComparisonTest extends RiiabloTest {
  @Test void deltasRequireIdentificationAndCompareTheSameProperty() {
    Item candidate = new ItemGenerator().generate("cap");
    Item worn = new ItemGenerator().generate("cap");
    short stat = com.riiablo.attributes.Stat.armorclass;
    candidate.attrs.aggregate().put(stat, 23);
    worn.attrs.aggregate().put(stat, 16);
    candidate.flags |= Item.ITEMFLAG_IDENTIFIED;
    worn.flags |= Item.ITEMFLAG_IDENTIFIED;
    assertEquals(7, EquipmentComparison.delta(candidate, worn, stat));
    assertEquals(-7, EquipmentComparison.delta(worn, candidate, stat));
    candidate.flags &= ~Item.ITEMFLAG_IDENTIFIED;
    assertEquals(0, EquipmentComparison.delta(candidate, worn, stat));
  }

  @Test void matchesBothRingSlotsAndDoesNotSelectUnrelatedEquipment() {
    ItemData data = mock(ItemData.class);
    ItemGenerator generator = new ItemGenerator();
    Item first = generator.generate("rin"), second = generator.generate("rin");
    when(data.getEquipped(BodyLoc.RRIN)).thenReturn(first);
    when(data.getEquipped(BodyLoc.LRIN)).thenReturn(second);
    java.util.List<Item> rings = EquipmentComparison.equipped(data, generator.generate("rin"));
    assertEquals(2, rings.size());
    assertTrue(rings.contains(first) && rings.contains(second));
    assertTrue(EquipmentComparison.equipped(data, generator.generate("cap")).isEmpty());
    assertTrue(EquipmentComparison.equipped(data, generator.generate("hp1")).isEmpty());
  }

  @Test void optionalBonusesAreZeroWhenAbsentAndSkillsStaySeparate() {
    Item a = new ItemGenerator().generate("cap"), b = new ItemGenerator().generate("cap");
    a.flags |= Item.ITEMFLAG_IDENTIFIED;
    b.flags |= Item.ITEMFLAG_IDENTIFIED;
    short resist = com.riiablo.attributes.Stat.fireresist;
    short skill = com.riiablo.attributes.Stat.item_singleskill;
    b.attrs.aggregate().put(resist, 17);
    a.attrs.aggregate().putEncoded(skill, 10, 3);
    b.attrs.aggregate().putEncoded(skill, 11, 2);
    assertEquals(-17, EquipmentComparison.bonusDelta(a, b, resist, 0));
    assertEquals(3, EquipmentComparison.bonusDelta(a, b, skill, 10));
    assertEquals(-2, EquipmentComparison.bonusDelta(a, b, skill, 11));
    b.flags &= ~Item.ITEMFLAG_IDENTIFIED;
    assertEquals(0, EquipmentComparison.bonusDelta(a, b, skill, 10));
  }
}
