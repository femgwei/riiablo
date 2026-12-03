package com.riiablo.item;

import static org.junit.jupiter.api.Assertions.*;

import com.riiablo.RiiabloTest;
import com.riiablo.attributes.Stat;
import com.riiablo.engine.server.skill.NecromancerSkills;
import com.riiablo.io.ByteInput;
import com.riiablo.io.ByteOutput;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.junit.jupiter.api.Test;

/** Reproducible native-save equipment record for the private-desktop probe. */
class NecromancerPoisonDaggerEquipmentTest extends RiiabloTest {
  @Test void fixedNormalDaggerRoundTripsAsEquippedRightHandMeleeWeapon() throws Exception {
    Item dagger = new ItemGenerator().generateLootItem("dgr", 1, Quality.NORMAL, 0xD4663, 0);
    dagger.location = Location.EQUIPPED;
    dagger.bodyLoc = BodyLoc.RARM;
    dagger.version = Item.VERSION_110e;
    dagger.flags |= Item.ITEMFLAG_IDENTIFIED;
    dagger.attrs.base().put(Stat.maxdurability, 16);
    dagger.attrs.base().put(Stat.durability, 16);
    dagger.attrs.reset();
    ByteBuf buffer = Unpooled.buffer();
    try {
      new ItemWriter().writeItem(dagger, ByteOutput.wrap(buffer));
      byte[] bytes = new byte[buffer.writerIndex()];
      buffer.getBytes(0, bytes);
      ByteInput input = ByteInput.wrap(bytes);
      Item decoded = new ItemReader().readItemStrict(input);
      assertEquals(0, input.bytesRemaining());
      assertEquals("dgr", decoded.code);
      assertEquals(Quality.NORMAL, decoded.quality);
      assertEquals(Location.EQUIPPED, decoded.location);
      assertEquals(BodyLoc.RARM, decoded.bodyLoc);
      assertTrue(NecromancerSkills.isPoisonDaggerWeapon(decoded));
      assertEquals(16, decoded.attrs.base().get(Stat.durability).asInt());
      Path directory = Paths.get("build/original-observer/poison-dagger-fixture");
      Files.createDirectories(directory);
      Files.write(directory.resolve("equipped-dgr.d2i"), bytes);
      System.out.println("DAGGER_FIXTURE bytes=" + bytes.length + " code=dgr hand=RARM durability=16");
    } finally {
      buffer.release();
    }
  }
}
