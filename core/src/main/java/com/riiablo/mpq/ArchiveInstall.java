package com.riiablo.mpq;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;

/** Make seekable private copies of just the files the MPQ resolver opens. */
public final class ArchiveInstall {
  private static final List<String> REQUIRED = Arrays.asList("patch_d2.mpq", "d2exp.mpq",
      "d2xmusic.mpq", "d2xtalk.mpq", "d2xvideo.mpq", "d2data.mpq", "d2char.mpq",
      "d2sfx.mpq", "d2music.mpq", "d2speech.mpq", "d2video.mpq");
  private static final long RESERVE = 64L << 20;

  public interface Source {
    InputStream open() throws IOException;
  }

  private final Map<String, Source> files = new HashMap<>();
  public void add(String name, Source source) throws IOException {
    if (name == null) return;
    String key = name.toLowerCase(Locale.ROOT);
    if (REQUIRED.contains(key) && files.put(key, source) != null)
      throw new IOException("Duplicate " + key);
  }

  public static boolean ready(File directory) {
    if (directory == null) return false;
    try {
      for (String name : REQUIRED) {
        File file = new File(directory, name);
        try (InputStream input = new FileInputStream(file)) {
          byte[] header = new byte[32];
          new DataInputStream(input).readFully(header);
          if (size(header) != file.length()) return false;
        }
      }
      return true;
    } catch (IOException invalid) { return false; }
  }

  private static int size(byte[] bytes) throws IOException {
    ByteBuffer b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    int length = b.getInt(8), hash = b.getInt(16), block = b.getInt(20);
    int hashes = b.getInt(24), blocks = b.getInt(28);
    if (b.getInt(0) != 0x1a51504d || b.getInt(4) != 32 || b.getShort(12) != 0
        || hashes <= 0 || Integer.bitCount(hashes) != 1 || blocks <= 0
        || hash < 32 || block < 32 || hash + 16L * hashes > length || block + 16L * blocks > length)
      throw new IOException("Invalid MPQ header");
    return length;
  }

  public void install(File destination) throws IOException {
    install(destination, 0L);
  }

  public void install(File destination, long audioBytes) throws IOException {
    if (audioBytes < 0) throw new IOException("Invalid audio size");
    synchronized (ArchiveInstall.class) {
      copyTo(destination, audioBytes);
    }
  }

  private void copyTo(File destination, long audioBytes) throws IOException {
    for (String name : REQUIRED) if (!files.containsKey(name)) throw new IOException("Missing " + name);
    File root = destination.getParentFile();
    if (root == null || destination.exists()) throw new IOException("Destination unavailable");
    // Reuse the private staging name so an OS kill cannot strand gigabytes on each retry.
    File stage = new File(root, destination.getName() + ".loading");
    if (!stage.mkdir()) {
      if (!stage.isDirectory()) throw new IOException("Cannot create staging folder");
      for (String name : REQUIRED) {
        File stale = new File(stage, name);
        if (stale.exists() && !stale.delete()) throw new IOException("Cannot reclaim staging file");
      }
      String[] extra = stage.list();
      if (extra == null || extra.length != 0) throw new IOException("Unexpected staging files");
    }
    byte[] buffer = new byte[256 * 1024];
    try {
      for (String name : REQUIRED) {
        try (InputStream raw = files.get(name).open()) {
          if (raw == null) throw new IOException("Cannot open " + name);
          DataInputStream input = new DataInputStream(raw);
          input.readFully(buffer, 0, 32);
          int remaining = size(buffer) - 32;
          if (stage.getUsableSpace() - remaining - RESERVE - 32 < audioBytes) throw new IOException("Insufficient storage");
          try (FileOutputStream output = new FileOutputStream(new File(stage, name))) {
            output.write(buffer, 0, 32);
            while (remaining > 0) {
              if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
              int count = input.read(buffer, 0, Math.min(remaining, buffer.length));
              if (count <= 0) throw new EOFException(name);
              output.write(buffer, 0, count);
              remaining -= count;
            }
            if (input.read() != -1) throw new IOException("Unexpected trailing bytes in " + name);
            output.getFD().sync();
          }
        }
      }
      if (destination.exists() || !stage.renameTo(destination)) throw new IOException("Cannot publish data");
    } finally {
      if (stage.exists()) {
        for (String name : REQUIRED) new File(stage, name).delete();
        stage.delete();
      }
    }
  }
}
