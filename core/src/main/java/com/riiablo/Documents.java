package com.riiablo;

import java.util.function.Consumer;

/** Optional system picker. Replies on the render thread, null on cancel, empty on failure. */
public interface Documents {
  static byte[] read(java.io.InputStream input, int limit) throws java.io.IOException {
    java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
    byte[] buffer = new byte[8192];
    for (int count; (count = input.read(buffer)) != -1; ) {
      if (count == 0 || count > limit - bytes.size()) throw new java.io.IOException("Invalid size");
      bytes.write(buffer, 0, count);
    }
    return bytes.toByteArray();
  }

  void open(int limit, Consumer<byte[]> reply);
  void create(String name, byte[] data, Consumer<byte[]> reply);
}
