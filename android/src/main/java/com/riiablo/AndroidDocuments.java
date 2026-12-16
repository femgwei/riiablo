package com.riiablo;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import java.io.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** One pending request per launcher. Never turn a provider URI into a filesystem path. */
final class AndroidDocuments implements Documents {
  private static final int PICK = 706;
  private final AndroidLauncher owner;
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private Consumer<byte[]> pending;
  private int limit;
  private byte[] output;

  AndroidDocuments(AndroidLauncher owner) { this.owner = owner; }

  @Override public void open(int limit, Consumer<byte[]> reply) {
    request(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"), limit, null, reply);
  }

  @Override public void create(String name, byte[] data, Consumer<byte[]> reply) {
    request(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/octet-stream")
        .putExtra(Intent.EXTRA_TITLE, name), 0, data, reply);
  }

  private void request(Intent intent, int max, byte[] bytes, Consumer<byte[]> reply) {
    owner.runOnUiThread(() -> {
      if (owner.isFinishing() || owner.isDestroyed()) return;
      if (pending != null) {
        owner.postRunnable(() -> reply.accept(new byte[0]));
        return;
      }
      pending = reply;
      limit = max;
      output = bytes;
      try { owner.startActivityForResult(intent.addCategory(Intent.CATEGORY_OPENABLE), PICK); }
      catch (RuntimeException error) { finish(new byte[0]); }
    });
  }

  private void finish(byte[] bytes) {
    Consumer<byte[]> callback = pending;
    pending = null;
    output = null;
    if (callback != null && !owner.isDestroyed() && !owner.isFinishing())
      owner.postRunnable(() -> callback.accept(bytes));
  }

  void result(int code, int result, Intent intent) {
    if (code != PICK || pending == null) return;
    if (result != Activity.RESULT_OK) { finish(null); return; }
    Uri uri = intent == null ? null : intent.getData();
    if (uri == null || !"content".equals(uri.getScheme())) { finish(new byte[0]); return; }
    final byte[] data = output;
    final int max = limit;
    worker.execute(() -> {
      try {
        byte[] response;
        if (data != null) {
          try (OutputStream stream = owner.getContentResolver().openOutputStream(uri, "wt")) {
            if (stream == null) throw new IOException();
            stream.write(data);
          }
          response = data;
        } else {
          try (InputStream stream = owner.getContentResolver().openInputStream(uri)) {
            if (stream == null) throw new IOException();
            response = Documents.read(stream, max);
          }
        }
        owner.runOnUiThread(() -> finish(response));
      } catch (IOException | RuntimeException failure) {
        owner.runOnUiThread(() -> finish(new byte[0]));
      }
    });
  }

  void dispose() {
    pending = null;
    worker.shutdownNow();
  }
}
