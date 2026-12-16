package com.riiablo.mpq;

import com.riiablo.Documents;
import java.io.*;
import java.nio.*;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ArchiveInstallTest {
  @TempDir Path root;

  private ArchiveInstall files(int length) throws Exception {
    ArchiveInstall files = new ArchiveInstall();
    for (String name : ("patch_d2 d2exp d2xmusic d2xtalk d2xvideo D2DATA d2char d2sfx d2music "
        + "d2speech d2video").split(" ")) {
      byte[] data = ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN)
          .putInt(0x1a51504d).putInt(32).putInt(64).putInt(0).putInt(32).putInt(48)
          .putInt(1).putInt(1).array();
      files.add(name + ".MPQ", () -> new ByteArrayInputStream(data));
    }
    files.add("Save", () -> { throw new AssertionError(); });
    return files;
  }

  @Test void privateInstallPublishesOnlyCompleteSetAndRefusesReplacement() throws Exception {
    File target = root.resolve("archives").toFile();
    assertFalse(ArchiveInstall.ready(target));
    files(64).install(target);
    assertTrue(ArchiveInstall.ready(target));
    assertEquals(11, target.list().length);
    assertThrows(IOException.class, () -> files(64).install(target));
    assertThrows(IOException.class, () -> files(64).add("d2data.mpq", () -> null));
  }

  @Test void incompleteAndOverlongCopiesLeaveNoPartialInstall() {
    File target = root.resolve("archives").toFile();
    assertThrows(IOException.class, () -> new ArchiveInstall().install(target));
    assertThrows(IOException.class, () -> files(63).install(target));
    assertThrows(IOException.class, () -> files(65).install(target));
    assertEquals(0, root.toFile().list().length);
  }

  @Test void documentStreamsAreBoundedEvenWithoutProviderMetadata() throws Exception {
    byte[] bytes = new byte[8193];
    assertArrayEquals(bytes, Documents.read(new ByteArrayInputStream(bytes), bytes.length));
    assertThrows(IOException.class, () -> Documents.read(new ByteArrayInputStream(bytes), 8192));
  }

  @Test void reservesAudioSpaceAndReclaimsInterruptedCopiesOnRetry() throws Exception {
    File target = root.resolve("archives").toFile();
    assertThrows(IOException.class, () -> files(64).install(target, Long.MAX_VALUE));
    assertFalse(target.exists());
    File staging = root.resolve("archives.loading").toFile();
    assertTrue(staging.mkdir());
    assertTrue(new File(staging, "d2char.mpq").createNewFile());
    files(64).install(target);
    assertTrue(ArchiveInstall.ready(target));
    assertFalse(staging.exists());
  }
}
