package com.riiablo.save;

import static org.junit.jupiter.api.Assertions.*;

import com.badlogic.gdx.files.FileHandle;
import com.riiablo.Riiablo;
import com.riiablo.RiiabloTest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class D2SWriterAtomicTest extends RiiabloTest {
  @TempDir Path directory;

  @Test void writesCompleteBytesAndLeavesNoTemporarySaves() throws Exception {
    Path target = directory.resolve("Hero.d2s");
    Files.write(target, new byte[] {1});
    byte[] replacement = {2, 3, 4};
    D2SWriter.writeAtomically(new FileHandle(target.toFile()), replacement);
    assertArrayEquals(replacement, Files.readAllBytes(target));
    try (java.util.stream.Stream<Path> files = Files.list(directory)) {
      assertEquals(1L, files.count());
    }
  }

  @Test void failedReplacementPreservesDestinationAndCleansUp() throws Exception {
    Path target = Files.createDirectory(directory.resolve("Hero.d2s"));
    Path existing = Files.write(target.resolve("existing"), new byte[] {1});
    assertThrows(IOException.class, () ->
        D2SWriter.writeAtomically(new FileHandle(target.toFile()), new byte[] {2}));
    assertArrayEquals(new byte[] {1}, Files.readAllBytes(existing));
    try (java.util.stream.Stream<Path> files = Files.list(directory)) {
      assertEquals(1L, files.count());
    }
  }

  @Test void sameNamePreviewsFollowTheirOwnFileAndRejectReplacedCharacters() {
    FileHandle a = new FileHandle(directory.resolve("a/Hero.d2s").toFile());
    FileHandle b = new FileHandle(directory.resolve("b/Hero.d2s").toFile());
    CharData hero = CharData.obtain().set(Riiablo.NORMAL, true, "Hero", Riiablo.AMAZON);
    hero.level = 14;
    assertTrue(D2SWriter.INSTANCE.writeD2S(D2SWriter96.createD2S(hero), a));
    D2S first = D2SReader.INSTANCE.readD2S(a);
    hero.level = 21;
    assertTrue(D2SWriter.INSTANCE.writeD2S(D2SWriter96.createD2S(hero), b));
    D2S second = D2SReader.INSTANCE.readD2S(b);
    assertEquals(14, D2SReader.INSTANCE.completePreview(first).level());
    hero.level = 35;
    assertTrue(D2SWriter.INSTANCE.writeD2S(D2SWriter96.createD2S(hero), a));
    assertEquals(35, D2SReader.INSTANCE.completePreview(first).level());
    assertEquals(21, D2SReader.INSTANCE.completePreview(second).level());
    hero.name = "Other";
    assertTrue(D2SWriter.INSTANCE.writeD2S(D2SWriter96.createD2S(hero), a));
    assertThrows(IllegalStateException.class, () -> D2SReader.INSTANCE.completePreview(first));
    assertFalse(first.bodyRead());
  }
}
