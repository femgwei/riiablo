package com.riiablo.save;

import com.badlogic.gdx.Files.FileType;
import com.badlogic.gdx.files.FileHandle;

import com.riiablo.Riiablo;
import com.riiablo.logger.LogManager;
import com.riiablo.logger.Logger;
import com.riiablo.logger.MDC;

import java.io.File;
import java.io.IOException;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;

public enum D2SWriter {
  INSTANCE;

  private static final Logger log = LogManager.getLogger(D2SWriter.class);

  private final D2SWriter96 writer96 = new D2SWriter96();

  /**
   * Writes a D2S to byte array.
   */
  public byte[] writeD2S(D2S d2s) {
    log.trace("Writing d2s...");
    try {
      MDC.put("d2s.name", d2s.name);
      MDC.put("d2s.version", d2s.version);

      switch (d2s.version) {
        case D2S.VERSION_110:
          return writer96.writeD2S(d2s);
        case D2S.VERSION_100:
        case D2S.VERSION_107:
        case D2S.VERSION_108:
        case D2S.VERSION_109:
        default:
          log.error("Unsupported d2s version: " + D2S.getVersionString(d2s.version));
          return null;
      }
    } finally {
      MDC.remove("d2s.version");
      MDC.remove("d2s.name");
    }
  }

  /**
   * Writes a D2S to a file.
   */
  public boolean writeD2S(D2S d2s, FileHandle file) {
    byte[] data = writeD2S(d2s);
    if (data == null) {
      return false;
    }

    try {
      D2SBackups.commit(file, data);
      log.info("Saved character '{}' to {}", d2s.name, file.path());
      return true;
    } catch (Exception e) {
      log.error("Failed to write D2S file: " + file.path(), e);
      return false;
    }
  }

  /** Stage on the same filesystem. Never delete the destination to retry a failed move. */
  static void writeAtomically(FileHandle file, byte[] data) throws IOException {
    if (file.type() == FileType.Internal || file.type() == FileType.Classpath) {
      throw new IOException("Read-only save handle: " + file);
    }
    File target = file.file().getAbsoluteFile();
    File parent = target.getParentFile();
    if (parent == null || (!parent.isDirectory() && !parent.mkdirs() && !parent.isDirectory())) {
      throw new IOException("Cannot create save directory: " + parent);
    }
    File temporary = File.createTempFile("d2s-", ".tmp", parent);
    boolean committed = false;
    try {
      try (FileOutputStream stream = new FileOutputStream(temporary)) {
        stream.write(data);
        stream.getFD().sync();
      }
      if (!Arrays.equals(data, new FileHandle(temporary).readBytes())) {
        throw new IOException("Save readback failed: " + temporary);
      }
      if (File.separatorChar == '\\') {
        Windows.replace(temporary, target);
      } else if (!temporary.renameTo(target)) {
        throw new IOException("Cannot rename save to " + target);
      }
      committed = true;
    } finally {
      if (!committed && !temporary.delete()) log.warn("Could not remove {}", temporary);
    }
  }

  // Android before API 26 lacks java.nio.file. Its same-directory rename uses POSIX rename.
  private static final class Windows {
    static void replace(File source, File target) throws IOException {
      Files.move(source.toPath(), target.toPath(),
          StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }
  }

  /**
   * Saves a CharData to a D2S file.
   */
  public boolean save(CharData charData) {
    try {
      D2S d2s = D2SWriter96.createD2S(charData);
      String fileName = charData.name + "." + D2S.EXT;
      FileHandle file = Riiablo.saves.child(fileName);
      return writeD2S(d2s, file);
    } catch (IllegalArgumentException e) {
      log.error("Refusing to write an incompatible D2S character name: " + charData.name, e);
      return false;
    } catch (RuntimeException e) {
      // A malformed legacy item must not terminate the LWJGL application
      // thread when saving. Item writers repair known missing inline stats;
      // keep this final boundary defensive for other stale save-state data
      // and report a failed save to the caller.
      log.error("Failed to serialize character '" + charData.name + "'", e);
      return false;
    }
  }
}
