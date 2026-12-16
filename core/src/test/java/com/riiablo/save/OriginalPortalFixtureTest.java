package com.riiablo.save;

import static org.junit.jupiter.api.Assertions.*;
import com.riiablo.RiiabloTest;
import com.riiablo.attributes.StatListReader;
import com.riiablo.item.*;
import org.junit.jupiter.api.Test;

class OriginalPortalFixtureTest extends RiiabloTest {
  @Test void unsignedExperienceSurvivesFullCharacterRewrite() throws Exception {
    try (java.io.InputStream stream = getClass().getResourceAsStream("/native/portal-input-fixture.d2s")) {
      assertNotNull(stream);
      D2S character = D2SReader.INSTANCE.readComplete(stream.readAllBytes());
      int xp = character.stats.attrs.base().get(com.riiablo.attributes.Stat.experience).encodedValues();
      assertTrue(Integer.toUnsignedLong(xp) > Integer.MAX_VALUE);
      byte[] bytes = D2SWriter.INSTANCE.writeD2S(character);
      D2S restored = D2SReader.INSTANCE.readComplete(bytes);
      assertEquals(xp, restored.stats.attrs.base().get(com.riiablo.attributes.Stat.experience).encodedValues());
    }
  }

  @Test void completeFixtureContainsEightDistinctInventoryPortalScrolls() throws Exception {
    byte[] bytes;
    try (java.io.InputStream stream = getClass().getResourceAsStream("/native/portal-input-fixture.d2s")) {
      assertNotNull(stream);
      bytes = stream.readAllBytes();
    }
    D2S save = D2SReader.INSTANCE.readComplete(bytes, new StatListReader(), new ItemReader());
    assertEquals("CXPortal", save.name());
    assertEquals(8, save.items.items.size);
    java.util.Set<Integer> cells = new java.util.HashSet<>();
    for (Item item : save.items.items) {
      assertEquals("tsc", item.code);
      assertEquals(Location.STORED, item.location);
      assertEquals(StoreLoc.INVENTORY, item.storeLoc);
      assertEquals(0, item.gridY);
      assertTrue(cells.add((int) item.gridX));
    }
  }
}
