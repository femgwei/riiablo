package com.riiablo.screen;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.ScreenAdapter;
import com.badlogic.gdx.assets.AssetDescriptor;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.net.Socket;
import com.badlogic.gdx.scenes.scene2d.Actor;
import com.badlogic.gdx.scenes.scene2d.InputEvent;
import com.badlogic.gdx.scenes.scene2d.Stage;
import com.badlogic.gdx.scenes.scene2d.Touchable;
import com.badlogic.gdx.scenes.scene2d.ui.Button;
import com.badlogic.gdx.scenes.scene2d.ui.Table;
import com.badlogic.gdx.scenes.scene2d.utils.ChangeListener;
import com.badlogic.gdx.scenes.scene2d.utils.ClickListener;
import com.badlogic.gdx.scenes.scene2d.utils.TextureRegionDrawable;
import com.badlogic.gdx.utils.Align;
import com.badlogic.gdx.utils.Array;

import com.riiablo.Riiablo;
import com.riiablo.codec.DC6;
import com.riiablo.codec.StringTBL;
import com.riiablo.graphics.PaletteIndexedBatch;
import com.riiablo.loader.DC6Loader;
import com.riiablo.save.D2S;
import com.riiablo.widget.CharacterSelectButton;
import com.riiablo.widget.Label;
import com.riiablo.widget.TextButton;

public class SelectCharacterScreen3 extends ScreenAdapter {
  private final MenuScreenResources resources = new MenuScreenResources(Riiablo.assets, Riiablo.input);
  private final FileHandle savesLocation = Riiablo.saves;
  private static final String TAG = "SelectCharacterScreen2";

  final AssetDescriptor<DC6> characterselectscreenEXPDescriptor = new AssetDescriptor<>("data\\global\\ui\\CharSelect\\charselectbckg.dc6", DC6.class, DC6Loader.DC6Parameters.COMBINE);
  TextureRegion characterselectscreenEXP;

  final AssetDescriptor<DC6> MediumButtonBlankDescriptor = new AssetDescriptor<>("data\\global\\ui\\FrontEnd\\MediumButtonBlank.dc6", DC6.class);
  final AssetDescriptor<DC6> TallButtonBlankDescriptor = new AssetDescriptor<>("data\\global\\ui\\CharSelect\\TallButtonBlank.dc6", DC6.class);

  private Stage stage;
  private Button btnExit;
  private Button btnOK;
  private Button btnCreateNewCharacter;
  private Button btnDeleteCharacter;
  private Table actionPanel;

  private CharacterSelectButton        selected;
  private final Array<CharacterSelectButton> characters = new Array<>();

  private CharacterSavePages pages;
  private Table deleteConfirm;
  private Button btnDeleteYes;
  private Button btnDeleteNo;
  private final boolean localHost;

  public SelectCharacterScreen3(final Socket socket) {
    this(socket, false);
  }

  public SelectCharacterScreen3(final Socket socket, boolean localHost) {
    this.localHost = localHost;
    try {
      create(socket);
      resources.useStageInput();
    } catch (RuntimeException | Error failure) {
      resources.fail(failure);
    }
  }

  private void create(final Socket socket) {
    load();

    stage = resources.own(new Stage(Riiablo.viewport, Riiablo.batch));

    resources.assets.finishLoadingAsset(characterselectscreenEXPDescriptor);
    characterselectscreenEXP = resources.assets.get(characterselectscreenEXPDescriptor).getTexture();

    ChangeListener clickListener = new ChangeListener() {
      @Override
      public void changed(ChangeEvent event, Actor actor) {
        if (!resources.isVisible() || pages.backupsVisible()) return;
        if (actor == btnExit) {
          socket.dispose();
          if (localHost) HostedD2GS.stop();
          Riiablo.client.popScreen();
        } else if (actor == btnOK) {
          if (selected == null || deleteConfirm.isVisible()) return;
          D2S character = pages.readSelected(selected);
          if (character == null) return;
          Riiablo.client.pushScreen(new GameEntryLoadingScreen(
              Riiablo.charData.clear().load(character), socket, localHost));
        } else if (actor == btnCreateNewCharacter) {
          Riiablo.client.pushScreen(new CreateCharacterScreen(() ->
              Riiablo.client.clearAndSet(new SelectCharacterScreen3(socket, localHost))));
        } else if (actor == btnDeleteCharacter) {
          toggleDeleteCharacterDialog(true);
        } else if (actor == btnDeleteYes) {
          deleteSelectedCharacter();
          toggleDeleteCharacterDialog(false);
        } else if (actor == btnDeleteNo) {
          toggleDeleteCharacterDialog(false);
        }
      }
    };
    TextButton.TextButtonStyle tallButtonStyle = new TextButton.TextButtonStyle() {{
      resources.assets.finishLoadingAsset(TallButtonBlankDescriptor);
      DC6 pages = resources.assets.get(TallButtonBlankDescriptor);
      up   = disabled = new TextureRegionDrawable(pages.getTexture(0));
      down = new TextureRegionDrawable(pages.getTexture(1));
      disabled = up;
      font = Riiablo.fonts.fontexocet10;
    }};
    btnDeleteCharacter = resources.own(new TextButton(StringTBL.EXPANSION_OFFSET + 2744, tallButtonStyle));
    btnDeleteCharacter.addListener(clickListener);
    btnDeleteCharacter.setDisabled(true);
    btnCreateNewCharacter = resources.own(new TextButton(StringTBL.EXPANSION_OFFSET + 2743, tallButtonStyle));
    btnCreateNewCharacter.addListener(clickListener);
    actionPanel = new Table() {{
      final float SPACING = 4;
      add(btnDeleteCharacter).space(SPACING);
      add(btnCreateNewCharacter).space(SPACING);
      pack();
    }};
    actionPanel.setPosition(stage.getWidth() / 2, 20, Align.bottom | Align.center);
    stage.addActor(actionPanel);

    TextButton.TextButtonStyle mediumButtonStyle = new TextButton.TextButtonStyle() {{
      resources.assets.finishLoadingAsset(MediumButtonBlankDescriptor);
      DC6 pages = resources.assets.get(MediumButtonBlankDescriptor);
      up   = disabled = new TextureRegionDrawable(pages.getTexture(0));
      down = new TextureRegionDrawable(pages.getTexture(1));
      font = Riiablo.fonts.fontexocet10;
    }};

    btnExit = resources.own(new TextButton(5101, mediumButtonStyle));
    btnExit.addListener(clickListener);
    btnExit.setPosition(20, 20, Align.bottomLeft);
    stage.addActor(btnExit);

    btnOK = resources.own(new TextButton(5102, mediumButtonStyle));
    btnOK.addListener(clickListener);
    btnOK.setPosition(stage.getWidth() - 20, 20, Align.bottomRight);
    btnOK.setDisabled(true);
    stage.addActor(btnOK);

    createDeleteConfirm(mediumButtonStyle, clickListener);
    pages = new CharacterSavePages(savesLocation, resources, characters, stage,
        () -> !deleteConfirm.isVisible(), this::showPage);
    refreshCharacters();
  }

  private void createDeleteConfirm(TextButton.TextButtonStyle mediumButtonStyle, ChangeListener clickListener) {
    deleteConfirm = new Table();
    deleteConfirm.setFillParent(true);
    deleteConfirm.setVisible(false);
    deleteConfirm.setTouchable(Touchable.enabled);

    Table box = new Table();
    box.setBackground(Label.MODAL);

    Label label = new Label(Riiablo.bundle.get("delete_character_confirm"), Riiablo.fonts.font16);
    label.setWrap(true);
    label.setAlignment(Align.center);

    btnDeleteYes = resources.own(new TextButton(Riiablo.bundle.get("yes"), mediumButtonStyle));
    btnDeleteYes.addListener(clickListener);
    btnDeleteNo = resources.own(new TextButton(Riiablo.bundle.get("no"), mediumButtonStyle));
    btnDeleteNo.addListener(clickListener);

    box.add(label).width(320).pad(8).row();
    box.add(btnDeleteYes).width(120).pad(6);
    box.add(btnDeleteNo).width(120).pad(6);
    box.pack();

    deleteConfirm.add(box);
    stage.addActor(deleteConfirm);
  }

  private void toggleDeleteCharacterDialog(boolean show) {
    deleteConfirm.setVisible(show);
    if (show) deleteConfirm.toFront();
    btnOK.setDisabled(show || selected == null);
    btnDeleteCharacter.setDisabled(show || selected == null);
    btnCreateNewCharacter.setDisabled(show);
    btnExit.setDisabled(show);
  }

  private void deleteSelectedCharacter() {
    if (selected == null) return;
    FileHandle file = selected.getFile();
    if (file != null) {
      boolean deleted = file.delete();
      if (!deleted) {
        Gdx.app.error(TAG, "Failed to delete character file: " + file);
      }
    }
    refreshCharacters();
  }

  private void refreshCharacters() {
    pages.refresh();
    showPage();
  }

  private void showPage() {
    selected = null;
    btnOK.setDisabled(true);
    btnDeleteCharacter.setDisabled(true);
    CharacterSelectButton preferred = pages.loadPage();
    for (CharacterSelectButton button : characters) {
      button.addListener(new ClickListener() {
        @Override
        public void clicked(InputEvent event, float x, float y) {
          if (!resources.isVisible() || pages.backupsVisible()
              || deleteConfirm.isVisible() || !characters.contains(button, true)) return;
          if (getTapCount() >= 2) {
            assert selected == event.getListenerActor();
            btnOK.toggle();
            return;
          }

          if (selected != null) selected.deselect();
          selected = (CharacterSelectButton) event.getListenerActor();
          selected.select();
          btnOK.setDisabled(false);
          btnDeleteCharacter.setDisabled(false);
        }
      });
      stage.addActor(button);
      if (button == preferred) {
        selected = button;
        selected.select();
      }
    }

    final int offsetX = 32;
    final int offsetY = 32;
    for (int i = 0, x, y = (int) stage.getHeight() - offsetY - CharacterSelectButton.HEIGHT; i < characters.size; i++) {
      x = (i & 1) == 0 ? offsetX : offsetX + CharacterSelectButton.WIDTH;
      CharacterSelectButton character = characters.get(i);
      character.setPosition(x, y);
      if ((i & 1) == 1) y -= CharacterSelectButton.HEIGHT;
    }

    boolean hasChars = selected != null;
    actionPanel.toFront();
    btnExit.toFront();
    btnOK.toFront();
    btnOK.setDisabled(!hasChars);
    btnDeleteCharacter.setDisabled(!hasChars);
  }

  @Override
  public void show() {
    resources.show();
  }

  @Override
  public void hide() {
    pages.closeBackups();
    resources.hide();
  }

  private void load() {
    resources.load(characterselectscreenEXPDescriptor);
    resources.load(MediumButtonBlankDescriptor);
    resources.load(TallButtonBlankDescriptor);
  }

  @Override
  public void dispose() {
    selected = null;
    characters.clear();
    resources.dispose();
  }

  @Override
  public void render(float delta) {
    if (!resources.isVisible()) return;
    PaletteIndexedBatch b = Riiablo.batch;
    b.begin(Riiablo.palettes.units);
    b.draw(characterselectscreenEXP, (stage.getWidth() / 2) - (characterselectscreenEXP.getRegionWidth() / 2), stage.getHeight() - characterselectscreenEXP.getRegionHeight());
    b.end();

    stage.act(delta);
    stage.draw();
  }
}
