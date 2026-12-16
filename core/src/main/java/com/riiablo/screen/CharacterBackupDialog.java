package com.riiablo.screen;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.scenes.scene2d.InputEvent;
import com.badlogic.gdx.scenes.scene2d.Touchable;
import com.badlogic.gdx.scenes.scene2d.ui.Table;
import com.badlogic.gdx.scenes.scene2d.utils.ClickListener;
import com.badlogic.gdx.utils.Align;
import com.riiablo.CharacterClass;
import com.riiablo.Riiablo;
import com.riiablo.save.D2S;
import com.riiablo.save.D2SBackups;
import com.riiablo.save.D2SBackups.Source;
import com.riiablo.widget.Label;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.function.Consumer;

/** Browses independently of live previews, including when no live file is readable. */
final class CharacterBackupDialog extends Table {
  private final MenuScreenResources resources;
  private final FileHandle directory;
  private final Consumer<String> restored;
  private final Label title, detail, warning, previous, next, restore;
  private final Label export, picker;
  private final Label[] tabs = new Label[Source.values().length];
  private Source source;
  private FileHandle[] history;
  private int index;
  private D2SBackups.Preview preview;
  private boolean confirming;
  private int request;
  private String recovery;
  private final com.riiablo.Documents documents =
      Gdx.app.getType() == com.badlogic.gdx.Application.ApplicationType.Android && Riiablo.client != null
          ? Riiablo.client.documents() : null;

  CharacterBackupDialog(MenuScreenResources resources, FileHandle directory, Consumer<String> restored) {
    this.resources = resources;
    this.directory = directory;
    this.restored = restored;
    setFillParent(true);
    setTouchable(Touchable.enabled);
    setVisible(false);
    Table box = new Table();
    box.setBackground(Label.MODAL);
    box.pad(14);
    title = text("");
    detail = text("");
    warning = text("");
    previous = action("<", () -> showEntry(index - 1));
    next = action(">", () -> showEntry(index + 1));
    restore = action("", this::restoreCopy);
    Table navigation = new Table();
    for (Source tab : Source.values()) {
      Label label = action(Riiablo.bundle.get("backup_" + tab.name()), () -> browse(tab));
      tabs[tab.ordinal()] = label;
      navigation.add(label).size(120, 42);
    }
    box.add(navigation).colspan(3).row();
    box.add(previous).size(50, 44);
    box.add(title).width(260);
    box.add(next).size(50, 44).row();
    box.add(detail).colspan(3).size(360, 64).row();
    box.add(warning).colspan(3).size(360, 56).row();
    Table actions = new Table();
    actions.add(action(Riiablo.bundle.get("backup_close"), this::dismiss)).size(82, 46);
    export = action(Riiablo.bundle.get("backup_export"), () -> archive(true));
    actions.add(export).size(96, 46);
    actions.add(restore).size(182, 46);
    box.add(actions).colspan(3);
    picker = documents == null ? null : action(Riiablo.bundle.get("backup_pick"), this::pick);
    if (picker != null) {
      box.row();
      box.add(picker).colspan(3).size(360, 40);
    }
    add(box);
  }

  private static Label text(String value) {
    return new Label(value, Riiablo.fonts.font16, Align.center).setAutoSize(false);
  }

  private Label action(String caption, Runnable run) {
    Label label = text(caption);
    label.setColor(Riiablo.colors.gold);
    label.setTouchable(Touchable.enabled);
    label.addListener(new ClickListener() {
      @Override public void clicked(InputEvent event, float x, float y) {
        if (resources.isVisible() && isVisible() && label.isVisible()) run.run();
      }
    });
    return label;
  }

  void open() {
    if (!resources.isVisible() || isVisible()) return;
    setVisible(true);
    toFront();
    browse(Source.HISTORY);
  }

  void browse(Source tab) {
    if (!resources.isVisible() || !isVisible()) return;
    source = tab;
    for (int i = 0; i < tabs.length; ++i)
      tabs[i].setColor(i == source.ordinal() ? Riiablo.colors.green : Riiablo.colors.gold);
    try {
      if (source == Source.IMPORT) directory.child(D2SBackups.IMPORTS).mkdirs();
      history = D2SBackups.list(directory, source);
    } catch (RuntimeException failure) {
      history = new FileHandle[0];
      showEntry(0);
      detail.setText(Riiablo.bundle.get("backup_error"));
      Gdx.app.error("CharacterBackupDialog", "Cannot list character backups", failure);
      return;
    }
    showEntry(0);
  }

  void offerRecovery() {
    if (!resources.isVisible() || isVisible()) return;
    try {
      FileHandle pending = D2SBackups.interrupted(directory);
      if (pending == null) return;
      open();
      locate(pending);
      if (preview != null && history[index].equals(pending)) {
        recovery = preview.character.name();
        warning.setText(Riiablo.bundle.get("backup_interrupted") + "\n" + warning.getText());
      }
    } catch (RuntimeException failure) {
      Gdx.app.error("CharacterBackupDialog", "Cannot check recovery", failure);
    }
  }

  private void locate(FileHandle file) {
    for (int i = 0; i < history.length; ++i) if (file.equals(history[i])) { showEntry(i); return; }
  }

  private boolean active(int id) {
    return id == request && resources.isVisible() && isVisible();
  }

  private void pick() {
    int id = ++request;
    documents.open(D2SBackups.MAX_BYTES, bytes -> {
      if (!active(id) || bytes == null) return;
      try {
        FileHandle file = D2SBackups.importDocument(directory, bytes);
        browse(Source.IMPORT);
        locate(file);
      } catch (IOException | RuntimeException invalid) {
        warning.setText(Riiablo.bundle.get("backup_error"));
      }
    });
  }

  private void dismiss() {
    if (recovery != null) D2SBackups.acknowledge(directory, recovery);
    close();
  }

  void close() {
    ++request;
    recovery = null;
    setVisible(false);
    history = null;
    preview = null;
    confirming = false;
  }

  private void showEntry(int position) {
    if (position < 0 || position >= history.length && position != 0) return;
    ++request;
    index = position;
    confirming = false;
    preview = null;
    previous.setVisible(index > 0);
    next.setVisible(index + 1 < history.length);
    restore.setVisible(false);
    export.setVisible(false);
    warning.setText("");
    title.setText(Riiablo.bundle.get("backup_" + source.name()));
    if (history.length == 0) {
      detail.setText(Riiablo.bundle.get("backup_empty_" + source.name()));
      return;
    }
    FileHandle file = history[index];
    String date = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
        .format(new Date(D2SBackups.timestamp(file)));
    title.setText((index + 1) + " / " + history.length + "   " + date);
    try {
      preview = D2SBackups.preview(directory, file, source);
      D2S character = preview.character;
      String type = Riiablo.string.lookup(CharacterClass.get(character.charClass()).name);
      String origin = source == Source.HISTORY ? Riiablo.bundle.get(D2SBackups.kind(file)) : file.name();
      detail.setText(character.name() + "   " + Riiablo.string.format(5017, character.level())
          + " " + type + "\n" + origin);
      if (source == Source.LIVE) {
        export.setVisible(true);
        restore.setText(Riiablo.bundle.get("backup_manual"));
        restore.setVisible(true);
        warning.setText(Riiablo.bundle.get(documents == null ? "backup_export_hint" : "backup_picker_hint"));
        return;
      }
      detail.setText(detail.getText().toString() + "\n"
          + Riiablo.bundle.get("backup_copy") + " " + preview.copyName);
      warning.setText(Riiablo.bundle.get(character.isHardcore() ? "backup_hardcore" : "backup_original"));
      restore.setText(Riiablo.bundle.get(source == Source.IMPORT ? "backup_import" : "backup_restore"));
      restore.setVisible(true);
    } catch (IOException | RuntimeException failure) {
      preview = null;
      detail.setText(file.name());
      warning.setText(Riiablo.bundle.get("backup_error"));
      Gdx.app.error("CharacterBackupDialog", "Cannot preview " + file, failure);
    }
  }

  private void archive(boolean exporting) {
    if (preview == null || source != Source.LIVE) return;
    try {
      if (exporting && documents != null) {
        int id = ++request;
        documents.create(preview.character.name() + ".d2s", D2SBackups.exportBytes(directory, preview),
            bytes -> {
              if (active(id) && bytes != null)
                warning.setText(Riiablo.bundle.get(bytes.length == 0 ? "backup_error" : "backup_done"));
            });
        return;
      }
      FileHandle file = D2SBackups.archive(directory, preview, exporting);
      warning.setText(Riiablo.bundle.get("backup_done") + "\n" + file.name());
    } catch (IOException | RuntimeException failure) {
      warning.setText(Riiablo.bundle.get("backup_error"));
      Gdx.app.error("CharacterBackupDialog", "Cannot archive save", failure);
    }
  }

  private void restoreCopy() {
    if (preview == null) return;
    if (source == Source.LIVE) {
      archive(false);
      return;
    }
    if (!confirming) {
      confirming = true;
      restore.setText(Riiablo.bundle.get("backup_confirm"));
      return;
    }
    String name = preview.copyName;
    try {
      D2SBackups.restoreCopy(directory, preview);
    } catch (IOException | RuntimeException failure) {
      preview = null;
      restore.setVisible(false);
      warning.setText(Riiablo.bundle.get("backup_error"));
      Gdx.app.error("CharacterBackupDialog", "Cannot restore " + name, failure);
      return;
    }
    dismiss();
    restored.accept(name);
  }
}
