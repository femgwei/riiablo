package com.riiablo.save;

import com.badlogic.gdx.files.FileHandle;
import com.riiablo.Riiablo;
import com.riiablo.logger.LogManager;
import com.riiablo.logger.Logger;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Client-only, per-save-directory history. The main save is never a rotation slot. */
public final class D2SBackups {
  private static final Logger log = LogManager.getLogger(D2SBackups.class);
  private static final String DIRECTORY = ".riiablo-backups";
  private static final int KEEP = 3;
  private static final String MANUAL = ".riiablo-manual";
  private static final String RESUME = ".riiablo-resume";
  public static final String IMPORTS = "Imports", EXPORTS = "Exports";
  public enum Source { HISTORY, LIVE, IMPORT }

  private static final int NAME_OFFSET = 0x14;
  private static final int CHECKSUM_OFFSET = 0x0c;

  private D2SBackups() {}

  /** Capture the last playable bytes before publishing the replacement. */
  static synchronized void commit(FileHandle file, byte[] data) throws IOException {
    if (file.type() == com.badlogic.gdx.Files.FileType.Internal
        || file.type() == com.badlogic.gdx.Files.FileType.Classpath) {
      throw new IOException("Read-only save handle: " + file);
    }
    D2SReader.INSTANCE.readComplete(data);
    if (!file.exists()) {
      D2SWriter.writeAtomically(file, data);
      return;
    }
    byte[] old = file.readBytes();
    if (Arrays.equals(old, data)) return;
    D2S previous = D2SReader.INSTANCE.readComplete(old);
    if (!D2S.isOriginalNameCompatible(previous.name())) {
      throw new IOException("Cannot safely archive character " + file);
    }
    FileHandle directory = file.parent().child(DIRECTORY);
    String prefix = previous.name() + ".";
    FileHandle[] history = directory.list((dir, name) ->
        name.startsWith(prefix) && isBackupName(name));
    sort(history);
    boolean duplicate = history.length > 0 && Arrays.equals(history[0].readBytes(), old);
    if (!duplicate) {
      long stamp = System.currentTimeMillis();
      if (history.length > 0) stamp = Math.max(stamp, timestamp(history[0]) + 1);
      if (stamp < 0 || stamp > 9_999_999_999_999L) throw new IOException("Invalid backup timestamp");
      FileHandle backup = directory.child(prefix + String.format(java.util.Locale.ROOT, "%013d", stamp) + ".bak");
      D2SWriter.writeAtomically(backup, old);
    }
    // Never prune on a failed commit. A retry recognizes the snapshot just made.
    if (!Arrays.equals(file.readBytes(), old)) throw new IOException("Save changed: " + file);
    D2SWriter.writeAtomically(file, data);
    for (int i = duplicate ? KEEP : KEEP - 1; i < history.length; ++i) {
      try {
        if (!history[i].isDirectory() && !history[i].delete()) {
          log.warn("Cannot retire old backup {}", history[i]);
        }
      } catch (RuntimeException e) {
        log.warn("Cannot retire old backup {}", history[i]);
      }
    }
  }

  private static boolean isBackupName(String name) {
    int dot = name.indexOf('.');
    if (dot < 2 || !D2S.isOriginalNameCompatible(name.substring(0, dot))
        || !name.endsWith(".bak") || name.length() != dot + 18) return false;
    for (int i = dot + 1; i < dot + 14; ++i) {
      if (name.charAt(i) < '0' || name.charAt(i) > '9') return false;
    }
    return true;
  }

  public static long timestamp(FileHandle backup) {
    if (!isBackupName(backup.name())) return backup.lastModified();
    String name = backup.name();
    return Long.parseLong(name.substring(name.indexOf('.') + 1, name.length() - 4));
  }

  private static void sort(FileHandle[] files) {
    Arrays.sort(files, (a, b) -> {
      int time = Long.compare(timestamp(b), timestamp(a));
      return time != 0 ? time : a.name().compareTo(b.name());
    });
  }

  public static synchronized FileHandle[] list(FileHandle saves) {
    return list(saves, Source.HISTORY);
  }

  public static synchronized FileHandle[] list(FileHandle saves, Source source) {
    java.util.List<FileHandle> entries = new java.util.ArrayList<>();
    if (source == Source.HISTORY) {
      for (String folder : new String[] {DIRECTORY, MANUAL, RESUME}) {
        for (FileHandle file : saves.child(folder).list()) {
          if (!file.isDirectory() && (isBackupName(file.name())
              || folder.equals(RESUME) && file.extension().equalsIgnoreCase("d2s"))) entries.add(file);
        }
      }
    } else {
      FileHandle root = source == Source.LIVE ? saves : saves.child(IMPORTS);
      for (FileHandle file : root.list()) {
        if (!file.isDirectory() && file.extension().equalsIgnoreCase("d2s")) entries.add(file);
      }
    }
    FileHandle[] files = entries.toArray(new FileHandle[0]);
    sort(files);
    return files;
  }

  public static String kind(FileHandle file) {
    if (MANUAL.equals(file.parent().name())) return "backup_manual";
    if (RESUME.equals(file.parent().name())) return "backup_resume";
    return "backup_auto";
  }

  public static final int MAX_BYTES = 4 * 1024 * 1024;

  public static synchronized byte[] exportBytes(FileHandle saves, Preview selected) throws IOException {
    if (selected.source != Source.LIVE) throw new IOException("Not a live save");
    verify(saves, selected);
    return selected.bytes.clone();
  }

  public static synchronized FileHandle importDocument(FileHandle saves, byte[] bytes) throws IOException {
    if (bytes == null || bytes.length == 0 || bytes.length > MAX_BYTES) throw new IOException("Invalid save size");
    String name = D2SReader.INSTANCE.readComplete(bytes).name();
    if (!D2S.isOriginalNameCompatible(name)) throw new IOException("Invalid character name");
    FileHandle inbox = saves.child(IMPORTS);
    inbox.mkdirs();
    FileHandle file = inbox.child(name + "-" + System.currentTimeMillis() + ".d2s");
    writeNew(file, bytes);
    return file;
  }

  private static FileHandle marker(FileHandle saves, String hero) {
    return saves.child(RESUME).child(hero + ".pending");
  }

  public static synchronized void acknowledge(FileHandle saves, String name) {
    if (saves == null || name == null || !D2S.isOriginalNameCompatible(name)) return;
    try {
      FileHandle pending = marker(saves, name);
      if (pending.exists() && !pending.delete()) log.warn("Cannot clear checkpoint marker {}", pending);
    } catch (RuntimeException e) { log.warn("Cannot clear checkpoint marker for {}", name); }
  }

  public static synchronized FileHandle interrupted(FileHandle saves) {
    FileHandle[] slots = saves.child(RESUME).list();
    sort(slots);
    for (FileHandle file : slots) {
      String name = file.nameWithoutExtension();
      if (!file.name().endsWith(".d2s") || !D2S.isOriginalNameCompatible(name)
          || !marker(saves, name).exists()) continue;
      try {
        preview(saves, file);
        return file;
      } catch (IOException | RuntimeException invalid) {
        log.warn("Unreadable checkpoint {}", file);
      }
    }
    return null;
  }

  /** One recoverable pause snapshot per local hero, independent of normal saves and rotation. */
  public static synchronized void checkpoint(FileHandle saves, CharData hero) throws IOException {
    if (!hero.isManaged() || !D2S.isOriginalNameCompatible(hero.name))
      throw new IOException("Not a local character");
    byte[] data = hero.serialize();
    if (!hero.name.equals(D2SReader.INSTANCE.readComplete(data).name()))
      throw new IOException("Checkpoint name mismatch");
    D2SWriter.writeAtomically(saves.child(RESUME).child(hero.name + ".d2s"), data);
    FileHandle pending = marker(saves, hero.name);
    if (!pending.exists()) D2SWriter.writeAtomically(pending, new byte[] {1});
  }

  public static synchronized FileHandle archive(FileHandle saves, Preview preview, boolean export)
      throws IOException {
    verify(saves, preview);
    if (preview.source != Source.LIVE) throw new IOException("Select a live character");
    FileHandle folder = saves.child(export ? EXPORTS : MANUAL);
    long stamp = System.currentTimeMillis();
    String stem = preview.originalName;
    FileHandle target;
    do {
      String suffix = String.format(java.util.Locale.ROOT, "%013d", stamp++);
      target = folder.child(stem + (export ? "-" + suffix + ".d2s" : "." + suffix + ".bak"));
    } while (target.exists());
    folder.mkdirs();
    writeNew(target, preview.bytes);
    return target;
  }

  /** A preview pins the exact bytes, even if the slot is retired while the dialog is open. */
  public static final class Preview {
    private final FileHandle file;
    private final Source source;
    private final String originalName;
    private final byte[] bytes;
    public final D2S character;
    public final String copyName;

    private Preview(Source source, FileHandle file, byte[] bytes, D2S character, String copyName) {
      this.originalName = character.name();
      this.source = source;
      this.file = file;
      this.bytes = bytes;
      this.character = character;
      this.copyName = copyName;
    }
  }

  public static synchronized Preview preview(FileHandle saves, FileHandle backup) throws IOException {
    return preview(saves, backup, Source.HISTORY);
  }

  private static boolean allowed(FileHandle saves, FileHandle file, Source source) {
    boolean d2s = file.extension().equalsIgnoreCase("d2s");
    FileHandle parent = file.parent();
    if (source == Source.LIVE) return d2s && parent.equals(saves);
    if (source == Source.IMPORT) return d2s && parent.equals(saves.child(IMPORTS));
    return parent.equals(saves.child(RESUME)) && d2s
        || isBackupName(file.name()) && (parent.equals(saves.child(DIRECTORY))
            || parent.equals(saves.child(MANUAL)));
  }

  public static synchronized Preview preview(FileHandle saves, FileHandle backup, Source source)
      throws IOException {
    if (!allowed(saves, backup, source) || backup.isDirectory() || backup.length() > MAX_BYTES)
      throw new IOException("Unrecognized save: " + backup);
    byte[] bytes = backup.readBytes();
    D2S character = D2SReader.INSTANCE.readComplete(bytes);
    String name = character.name();
    if (!D2S.isOriginalNameCompatible(name) || source != Source.IMPORT
        && !(isBackupName(backup.name()) ? backup.name().startsWith(name + ".")
            : backup.name().equalsIgnoreCase(name + ".d2s"))) {
      throw new IOException("Backup name mismatch: " + backup);
    }
    FileHandle[] existing = saves.list();
    for (int i = 1; i <= 9999; ++i) {
      String suffix = "R" + i;
      String candidate = name.substring(0, Math.min(name.length(),
          Riiablo.MAX_NAME_LENGTH - suffix.length())) + suffix;
      if (!occupied(existing, candidate)) return new Preview(source, backup, bytes, character, candidate);
    }
    throw new IOException("No available copy name for " + name);
  }

  private static boolean occupied(FileHandle[] files, String name) {
    String fileName = name + "." + D2S.EXT;
    for (FileHandle file : files) if (file.name().equalsIgnoreCase(fileName)) return true;
    return false;
  }

  private static void verify(FileHandle saves, Preview preview) throws IOException {
    if (!allowed(saves, preview.file, preview.source) || preview.file.length() != preview.bytes.length
        || !Arrays.equals(preview.bytes, preview.file.readBytes()))
      throw new IOException("Save changed since preview");
  }

  /** Copy the original sections byte for byte, changing only the fixed name and checksum. */
  public static synchronized FileHandle restoreCopy(FileHandle saves, Preview preview) throws IOException {
    verify(saves, preview);
    byte[] data = preview.bytes.clone();
    Arrays.fill(data, NAME_OFFSET, NAME_OFFSET + Riiablo.MAX_NAME_LENGTH + 1, (byte) 0);
    byte[] name = preview.copyName.getBytes(StandardCharsets.US_ASCII);
    System.arraycopy(name, 0, data, NAME_OFFSET, name.length);
    ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).putInt(CHECKSUM_OFFSET,
        D2SWriter96.computeChecksum(data, CHECKSUM_OFFSET));
    D2S restored = D2SReader.INSTANCE.readComplete(data);
    if (!preview.copyName.equals(restored.name())) throw new IOException("Invalid restored name");

    FileHandle copy = saves.child(preview.copyName + "." + D2S.EXT);
    if (occupied(saves.list(), preview.copyName)) throw new IOException("Copy already exists: " + copy);
    writeNew(copy, data);
    return copy;
  }

  private static void writeNew(FileHandle copy, byte[] data) throws IOException {
    File destination = copy.file();
    if (!destination.createNewFile()) {
      throw new IOException("Copy already exists: " + copy);
    }
    boolean committed = false;
    try {
      D2SWriter.writeAtomically(copy, data);
      committed = true;
    } finally {
      if (!committed && destination.length() == 0) destination.delete();
    }
  }
}
