package com.riiablo.screen;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.scenes.scene2d.InputEvent;
import com.badlogic.gdx.scenes.scene2d.Stage;
import com.badlogic.gdx.scenes.scene2d.Touchable;
import com.badlogic.gdx.scenes.scene2d.utils.ClickListener;
import com.badlogic.gdx.utils.Align;
import com.badlogic.gdx.utils.Array;

import com.riiablo.Riiablo;
import com.riiablo.save.D2S;
import com.riiablo.save.D2SReader;
import com.riiablo.util.Disposal;
import com.riiablo.widget.CharacterSelectButton;
import com.riiablo.widget.Label;
import java.util.function.BooleanSupplier;

/** At most four rows of previews. Scene2D objects stay on the render thread. */
final class CharacterSavePages {
  private static final String TAG = "CharacterSavePages";
  static final int PAGE_SIZE = 8;
  private final FileHandle directory;
  private final MenuScreenResources resources;
  private final Array<CharacterSelectButton> characters;
  private final Label previous, next, status;
  private final CharacterBackupDialog backups;
  private FileHandle[] files;
  private int page;
  private String restoredName;

  CharacterSavePages(FileHandle directory, MenuScreenResources resources,
      Array<CharacterSelectButton> characters, Stage stage, BooleanSupplier enabled, Runnable redraw) {
    this.directory = directory;
    this.resources = resources;
    this.characters = characters;
    status = new Label("", Riiablo.fonts.font16, Align.center).setAutoSize(false);
    status.setBounds(stage.getWidth() / 2 - 80, stage.getHeight() - 32, 160, 32);
    status.setTouchable(Touchable.disabled);
    stage.addActor(status);
    backups = new CharacterBackupDialog(resources, directory, name -> {
      refresh();
      for (int i = 0; i < files.length; ++i) {
        if (files[i].name().equals(name + "." + D2S.EXT)) {
          page = i / PAGE_SIZE;
          break;
        }
      }
      restoredName = name;
      try {
        redraw.run();
      } finally {
        restoredName = null;
      }
    });
    stage.addActor(backups);
    // Menu visibility becomes true after activation, so offer recovery on the next frame.
    resources.subscribe(() -> backups.addAction(com.badlogic.gdx.scenes.scene2d.actions.Actions.run(
        () -> { if (enabled.getAsBoolean()) backups.offerRecovery(); })), backups::clearActions);
    Label history = new Label(Riiablo.bundle.get("backup_history"), Riiablo.fonts.font16, Align.center)
        .setAutoSize(false);
    history.setBounds(stage.getWidth() - 144, stage.getHeight() - 32, 132, 32);
    history.setColor(Riiablo.colors.gold);
    history.setTouchable(Touchable.enabled);
    history.addListener(new ClickListener() {
      @Override public void clicked(InputEvent event, float x, float y) {
        if (resources.isVisible() && enabled.getAsBoolean()) backups.open();
      }
    });
    stage.addActor(history);
    previous = control(stage, "<", -1, enabled, redraw);
    next = control(stage, ">", 1, enabled, redraw);
  }

  private Label control(Stage stage, String text, int step, BooleanSupplier enabled, Runnable redraw) {
    Label label = new Label(text, Riiablo.fonts.font16, Align.center).setAutoSize(false);
    label.setBounds(stage.getWidth() / 2 + 112 * step - 32, stage.getHeight() - 32, 64, 32);
    label.setTouchable(Touchable.enabled);
    label.addListener(new ClickListener() {
      @Override public void clicked(InputEvent event, float x, float y) {
        if (!resources.isVisible() || backups.isVisible() || !enabled.getAsBoolean() || !label.isVisible()) return;
        page += step;
        redraw.run();
      }
    });
    stage.addActor(label);
    return label;
  }

  void refresh() {
    backups.close();
    files = directory.list(D2S.EXT);
    CharacterSaveSorter.sort(files);
    page = Math.min(page, Math.max(0, (files.length - 1) / PAGE_SIZE));
  }

  boolean backupsVisible() { return backups.isVisible(); }

  void closeBackups() { backups.close(); }

  CharacterSelectButton loadPage() {
    CharacterSelectButton[] closing = characters.toArray(CharacterSelectButton.class);
    characters.clear();
    try (Disposal cleanup = new Disposal()) {
      for (CharacterSelectButton button : closing) {
        cleanup.run(button::remove);
        cleanup.run(() -> resources.releaseResource(button));
      }
    }
    int start = page * PAGE_SIZE;
    int end = Math.min(start + PAGE_SIZE, files.length);
    int skipped = 0;
    for (int i = start; i < end; i++) {
      FileHandle file = files[i];
      try {
        D2S preview = D2SReader.INSTANCE.readD2S(file);
        characters.add(resources.ownResource(new CharacterSelectButton(preview, file, resources.assets)));
      } catch (RuntimeException failure) {
        ++skipped;
        Gdx.app.error(TAG, "Skipping unreadable character save: " + file, failure);
      }
    }
    previous.setVisible(page > 0);
    next.setVisible(end < files.length);
    int count = (files.length + PAGE_SIZE - 1) / PAGE_SIZE;
    String pages = count > 1 ? (page + 1) + " / " + count : "";
    status.setText(skipped > 0 ? pages + "  (!) " + skipped : pages);
    if (restoredName != null) {
      for (CharacterSelectButton button : characters) {
        if (button.getFile().name().equals(restoredName + "." + D2S.EXT)) return button;
      }
      status.setText("(!) " + restoredName);
      return null;
    }
    return characters.isEmpty() ? null : characters.first();
  }

  D2S readSelected(CharacterSelectButton selected) {
    if (backups.isVisible()) return null;
    try {
      return D2SReader.INSTANCE.completePreview(selected.getD2S());
    } catch (RuntimeException failure) {
      status.setText("(!) " + selected.getD2S().name());
      Gdx.app.error(TAG, "Cannot load character: " + selected.getFile(), failure);
      return null;
    }
  }
}
