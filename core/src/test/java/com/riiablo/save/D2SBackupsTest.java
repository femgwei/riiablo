package com.riiablo.save;

import static org.junit.jupiter.api.Assertions.*;

import com.badlogic.gdx.files.FileHandle;
import com.riiablo.Riiablo;
import com.riiablo.RiiabloTest;
import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class D2SBackupsTest extends RiiabloTest {
  @TempDir Path root;
  private final CharData hero = CharData.obtain().set(Riiablo.NORMAL, true, "Hero", Riiablo.AMAZON);

  private FileHandle saves() { return new FileHandle(root.toFile()); }
  private FileHandle live() { return saves().child(hero.name + ".d2s"); }
  private void save(int level) {
    hero.level = (byte) level;
    assertTrue(D2SWriter.INSTANCE.writeD2S(D2SWriter96.createD2S(hero), live()));
  }

  @Test void manualHistoryAndPauseCopySurviveRotationAndImportCannotOverwrite() throws Exception {
    save(1);
    byte[] original = live().readBytes();
    D2SBackups.Preview selected = D2SBackups.preview(saves(), live(), D2SBackups.Source.LIVE);
    FileHandle manual = D2SBackups.archive(saves(), selected, false);
    FileHandle exported = D2SBackups.archive(saves(), selected, true);
    assertArrayEquals(original, exported.readBytes());
    assertArrayEquals(original, manual.readBytes());
    assertNotEquals(exported, D2SBackups.archive(saves(), selected, true));
    hero.level = 2;
    D2SBackups.checkpoint(saves(), hero);
    hero.level = 3;
    D2SBackups.checkpoint(saves(), hero);
    assertArrayEquals(original, live().readBytes());
    for (int i = 4; i <= 9; ++i) save(i);
    assertEquals(5, D2SBackups.list(saves()).length);
    assertEquals(1, D2SBackups.preview(saves(), manual).character.level());
    assertEquals(3, D2SBackups.preview(saves(),
        saves().child(".riiablo-resume/Hero.d2s")).character.level());
    assertThrows(IOException.class, () -> D2SBackups.archive(saves(), selected, true));
    assertThrows(IOException.class, () -> D2SBackups.preview(saves(), exported, D2SBackups.Source.IMPORT));
    FileHandle inbox = saves().child("Imports/renamed.d2s");
    inbox.writeBytes(original, false);
    assertEquals(1, D2SBackups.list(saves(), D2SBackups.Source.IMPORT).length);
    D2SBackups.Preview preview = D2SBackups.preview(saves(), inbox, D2SBackups.Source.IMPORT);
    inbox.writeBytes(new byte[] {1}, false);
    assertThrows(IOException.class, () -> D2SBackups.restoreCopy(saves(), preview));
    inbox.writeBytes(original, false);
    assertEquals("HeroR1.d2s", D2SBackups.restoreCopy(saves(), preview).name());
    assertEquals(9, D2SReader.INSTANCE.readComplete(live().readBytes()).level());
    assertEquals(2, D2SBackups.list(saves(), D2SBackups.Source.LIVE).length);
  }

  @Test void keepsThreePreviousVersionsAndIgnoresUnchangedWrites() throws Exception {
    for (int i = 1; i <= 6; i++) save(i);
    D2SBackups.commit(live(), live().readBytes());
    FileHandle[] history = D2SBackups.list(saves());
    assertEquals(3, history.length);
    for (int i = 0; i < 3; i++) {
      assertEquals(5 - i, D2SBackups.preview(saves(), history[i]).character.level());
    }
    assertEquals(1, saves().list(D2S.EXT).length);
    assertEquals(6, D2SReader.INSTANCE.readComplete(live().readBytes()).level());
  }

  @Test void backupFailureOrInvalidInputLeavesLiveFileUnchanged() {
    save(1);
    byte[] original = live().readBytes();
    saves().child(".riiablo-backups").writeBytes(new byte[] {1}, false);
    hero.level = 2;
    assertFalse(D2SWriter.INSTANCE.writeD2S(D2SWriter96.createD2S(hero), live()));
    assertArrayEquals(original, live().readBytes());
    assertThrows(RuntimeException.class, () -> D2SBackups.commit(live(), new byte[] {1}));
    assertArrayEquals(original, live().readBytes());
  }

  @Test void changedLiveFileAbortsCommitWithoutPruningAndRetryDoesNotDuplicate() throws Exception {
    for (int i = 1; i <= 4; ++i) save(i);
    byte[] original = live().readBytes();
    FileHandle concurrent = new FileHandle(live().file()) {
      int reads;
      @Override public byte[] readBytes() {
        if (++reads == 2) live().writeBytes(new byte[] {9}, false);
        return super.readBytes();
      }
    };
    hero.level = 5;
    byte[] incoming = D2SWriter.INSTANCE.writeD2S(D2SWriter96.createD2S(hero));
    assertThrows(IOException.class, () -> D2SBackups.commit(concurrent, incoming));
    assertArrayEquals(new byte[] {9}, live().readBytes());
    FileHandle[] unpruned = D2SBackups.list(saves());
    assertEquals(4, unpruned.length);
    assertArrayEquals(original, unpruned[0].readBytes());
    live().writeBytes(original, false);
    D2SBackups.commit(live(), incoming);
    FileHandle[] history = D2SBackups.list(saves());
    assertEquals(3, history.length);
    assertEquals(unpruned[0], history[0]);
    assertEquals(unpruned[1], history[1]);
    assertArrayEquals(incoming, live().readBytes());
  }

  @Test void restorePreservesHardcoreDeathAndAllSectionsAndNeverOverwrites() throws Exception {
    hero.name = "FifteenCharName";
    hero.flags |= D2S.FLAG_HARDCORE | D2S.FLAG_DIED;
    save(10);
    byte[] original = live().readBytes();
    save(11);
    FileHandle backup = D2SBackups.list(saves())[0];
    byte[] broken = {1, 2};
    live().writeBytes(broken, false);
    assertFalse(D2SWriter.INSTANCE.writeD2S(D2SWriter96.createD2S(hero), live()));
    D2SBackups.Preview preview = D2SBackups.preview(saves(), backup);
    FileHandle copy = D2SBackups.restoreCopy(saves(), preview);
    byte[] data = copy.readBytes();
    D2S restored = D2SReader.INSTANCE.readComplete(data);
    assertTrue(restored.isHardcore());
    assertTrue(restored.hasFlag(D2S.FLAG_DIED));
    assertEquals(15, restored.name().length());
    assertEquals(restored.name() + ".d2s", copy.name());
    assertEquals(10, restored.level());
    assertEquals(original.length, data.length);
    for (int i = 0; i < data.length; ++i) {
      if ((i >= 12 && i < 16) || (i >= 20 && i < 36)) continue;
      assertEquals(original[i], data[i], "byte " + i);
    }
    assertThrows(IOException.class, () -> D2SBackups.restoreCopy(saves(), preview));
    assertNotEquals(preview.copyName, D2SBackups.preview(saves(), backup).copyName);
    assertArrayEquals(data, copy.readBytes());
    assertArrayEquals(original, backup.readBytes());
    assertArrayEquals(broken, live().readBytes());
  }

  @Test void rejectsChangedBackupsDirectorySwitchAndCaseInsensitiveNameCollision() throws Exception {
    save(5);
    save(6);
    FileHandle backup = D2SBackups.list(saves())[0];
    D2SBackups.Preview preview = D2SBackups.preview(saves(), backup);
    assertThrows(IOException.class, () -> D2SBackups.restoreCopy(saves().child("another"), preview));
    saves().child("heror1.D2S").writeBytes(new byte[] {3}, false);
    assertThrows(IOException.class, () -> D2SBackups.restoreCopy(saves(), preview));
    assertEquals("HeroR2", D2SBackups.preview(saves(), backup).copyName);
    backup.writeBytes(live().readBytes(), false);
    assertThrows(IOException.class, () -> D2SBackups.restoreCopy(saves(), preview));
    backup.writeBytes(new byte[] {1}, false);
    assertThrows(RuntimeException.class, () -> D2SBackups.preview(saves(), backup));
  }

  @Test void realCharacterCopyPreservesAllEightItems() throws Exception {
    byte[] bytes;
    try (java.io.InputStream stream = getClass().getResourceAsStream("/native/portal-input-fixture.d2s")) {
      bytes = stream.readAllBytes();
    }
    FileHandle original = saves().child("CXPortal.d2s");
    original.writeBytes(bytes, false);
    D2S character = D2SReader.INSTANCE.readComplete(bytes);
    character.level = 98;
    assertTrue(D2SWriter.INSTANCE.writeD2S(character, original));
    D2SBackups.Preview preview = D2SBackups.preview(saves(), D2SBackups.list(saves())[0]);
    D2S copy = D2SReader.INSTANCE.readComplete(D2SBackups.restoreCopy(saves(), preview).readBytes());
    assertEquals(8, copy.items.items.size);
    assertEquals(99, copy.level());
    assertEquals("CXPortalR1", copy.name());
  }

  @Test void providerDataIsValidatedBeforeStagingAndExportPinsLiveSave() throws Exception {
    save(8);
    byte[] data = live().readBytes();
    D2SBackups.Preview view = D2SBackups.preview(saves(), live(), D2SBackups.Source.LIVE);
    assertArrayEquals(data, D2SBackups.exportBytes(saves(), view));
    FileHandle staged = D2SBackups.importDocument(saves(), data);
    assertEquals("HeroR1", D2SBackups.preview(saves(), staged, D2SBackups.Source.IMPORT).copyName);
    assertThrows(IOException.class, () -> D2SBackups.importDocument(saves(), new byte[0]));
    assertThrows(IOException.class, () -> D2SBackups.importDocument(saves(), new byte[D2SBackups.MAX_BYTES + 1]));
    save(9);
    assertThrows(IOException.class, () -> D2SBackups.exportBytes(saves(), view));
    assertEquals(1, D2SBackups.list(saves(), D2SBackups.Source.IMPORT).length);
  }

  @Test void interruptedOnlyOffersValidUnacknowledgedSnapshot() throws Exception {
    save(1);
    assertNull(D2SBackups.interrupted(saves()));
    hero.level = 2;
    D2SBackups.checkpoint(saves(), hero);
    FileHandle snapshot = D2SBackups.interrupted(saves());
    assertEquals(2, D2SBackups.preview(saves(), snapshot).character.level());
    D2SBackups.acknowledge(saves(), "Hero");
    assertNull(D2SBackups.interrupted(saves()));
    assertTrue(snapshot.exists());
    D2SBackups.checkpoint(saves(), hero);
    snapshot.writeBytes(new byte[] {3}, false);
    assertNull(D2SBackups.interrupted(saves()));
    assertEquals(1, D2SReader.INSTANCE.readComplete(live().readBytes()).level());
  }
}
