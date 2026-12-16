package com.riiablo.engine.client;

import static org.junit.jupiter.api.Assertions.*;
import com.riiablo.RiiabloTest;
import com.riiablo.item.Item;
import com.riiablo.item.ItemGenerator;
import com.riiablo.item.Quality;
import com.riiablo.engine.client.PickupFilter.Gear;
import org.junit.jupiter.api.Test;

class MobilePickupTest extends RiiabloTest {
  @Test void gearThresholdDoesNotSuppressCurrencyConsumablesOrSocketables() {
    PickupFilter filter = new PickupFilter(false, 0, Gear.RARE_PLUS);
    for (String code : new String[] {"hp1", "r01", "gcv", "gld"}) {
      Item item = new ItemGenerator().generate(code);
      assertTrue(filter.accepts(item), code);
      assertFalse(new PickupFilter(true, 7, Gear.ALL).accepts(item), code);
    }
  }

  @Test void setQualityIsPreservedAndTypesCanBeHiddenIndependently() {
    Item hat = new ItemGenerator().generate("cap");
    PickupFilter filter = new PickupFilter(false, PickupFilter.WEAPONS, Gear.RARE_PLUS);
    hat.quality = Quality.MAGIC;
    assertFalse(filter.accepts(hat));
    hat.quality = Quality.SET;
    assertTrue(filter.accepts(hat));
    assertFalse(new PickupFilter(false, PickupFilter.ARMOR, Gear.ALL).accepts(hat));
    assertTrue(new PickupFilter(true, 63, Gear.SPECIAL).accepts(new ItemGenerator().generate("leg")));
  }
}
