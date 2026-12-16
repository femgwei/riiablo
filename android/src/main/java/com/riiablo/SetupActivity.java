package com.riiablo;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.view.Gravity;
import android.widget.*;
import com.riiablo.mpq.ArchiveInstall;
import java.io.*;
import java.util.concurrent.*;

public final class SetupActivity extends Activity {
  private static final int TREE = 705;
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private TextView status;
  private Button choose;

  static File root(Activity activity) {
    File external = activity.getExternalFilesDir(null);
    return external == null ? activity.getFilesDir() : external;
  }

  static File home(Activity activity) {
    File installed = new File(activity.getNoBackupFilesDir(), "archives");
    return installed.isDirectory() ? installed : root(activity);
  }

  @Override protected void onCreate(Bundle state) {
    super.onCreate(state);
    LinearLayout page = new LinearLayout(this);
    page.setOrientation(LinearLayout.VERTICAL);
    page.setGravity(Gravity.CENTER);
    status = new TextView(this);
    status.setGravity(Gravity.CENTER);
    status.setText(R.string.setup);
    page.addView(status);
    choose = new Button(this);
    choose.setText(R.string.select_folder);
    choose.setOnClickListener(v -> {
      try { startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), TREE); }
      catch (RuntimeException failure) { error(failure); }
    });
    page.addView(choose);
    setContentView(page);
    if (ArchiveInstall.ready(home(this))) launch();
  }

  private void launch() {
    if (isFinishing() || isDestroyed()) return;
    try {
      File saves = new File(root(this), "Save");
      if (!saves.isDirectory() && !saves.mkdirs()) throw new IOException("Save");
      startActivity(new Intent(this, AndroidLauncher.class));
      finish();
    } catch (RuntimeException | IOException failure) { error(failure); }
  }

  private void error(Exception failure) {
    if (isFinishing() || isDestroyed()) return;
    choose.setEnabled(true);
    status.setText(getString(R.string.failed) + "\n" + failure.getMessage());
  }

  @Override protected void onActivityResult(int code, int result, Intent data) {
    super.onActivityResult(code, result, data);
    if (code != TREE || result != RESULT_OK || data == null || data.getData() == null) return;
    Uri tree = data.getData();
    status.setText(R.string.copying);
    choose.setEnabled(false);
    worker.execute(() -> {
      try {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree,
            DocumentsContract.getTreeDocumentId(tree));
        ArchiveInstall install = new ArchiveInstall();
        try (Cursor rows = getContentResolver().query(children,
            new String[] {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
          if (rows == null) throw new IOException("Cannot list folder");
          while (rows.moveToNext()) {
            Uri file = DocumentsContract.buildDocumentUriUsingTree(tree, rows.getString(0));
            install.add(rows.getString(1), () -> getContentResolver().openInputStream(file));
          }
        }
        try (BufferedReader list = new BufferedReader(new InputStreamReader(
            getAssets().open("(listfile).1"), "US-ASCII"))) {
          install.install(new File(getNoBackupFilesDir(), "archives"), Long.parseLong(list.readLine()));
        }
        runOnUiThread(this::launch);
      } catch (IOException | RuntimeException failure) {
        runOnUiThread(() -> error(failure));
      }
    });
  }

  @Override protected void onDestroy() {
    worker.shutdownNow();
    super.onDestroy();
  }
}
