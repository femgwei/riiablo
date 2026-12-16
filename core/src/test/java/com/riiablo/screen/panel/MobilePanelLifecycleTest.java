package com.riiablo.screen.panel;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.artemis.World;
import com.artemis.WorldConfigurationBuilder;
import com.badlogic.gdx.Application;
import com.badlogic.gdx.Graphics;
import com.badlogic.gdx.scenes.scene2d.Stage;
import com.badlogic.gdx.utils.viewport.Viewport;
import com.riiablo.camera.IsometricCamera;
import com.riiablo.engine.client.AutoInteracter;
import com.riiablo.engine.client.ClientPlayerPort;
import com.riiablo.engine.client.ClientUnitLifecycleSystem;
import com.riiablo.engine.client.HoveredManager;
import com.riiablo.engine.server.component.Interactable;
import com.riiablo.engine.server.component.Position;
import com.riiablo.engine.shared.component.Selectable;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.assets.AssetDescriptor;
import com.badlogic.gdx.assets.AssetLoaderParameters;
import com.badlogic.gdx.assets.AssetManager;
import com.badlogic.gdx.assets.loaders.SynchronousAssetLoader;
import com.badlogic.gdx.audio.Sound;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.badlogic.gdx.graphics.g2d.BitmapFontCache;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.scenes.scene2d.InputEvent;
import com.badlogic.gdx.scenes.scene2d.Actor;
import com.badlogic.gdx.scenes.scene2d.Group;
import com.badlogic.gdx.scenes.scene2d.Touchable;
import com.badlogic.gdx.scenes.scene2d.utils.ClickListener;
import com.badlogic.gdx.utils.Array;
import com.badlogic.gdx.utils.Disposable;
import com.riiablo.Colors;
import com.riiablo.Fonts;
import com.riiablo.Riiablo;
import com.riiablo.Textures;
import com.riiablo.codec.DC6;
import com.riiablo.codec.FontTBL;
import com.riiablo.widget.Button;
import com.riiablo.widget.HotkeyButton;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Real mobile widgets and reference counts; no Android, GL or MPQ required. */
class MobilePanelLifecycleTest {
  private static final String SOUND = "data/global/sfx/cursor/button.wav";
  private static final String MENU = "data/global/ui/PANEL/minipanelbtn.DC6";
  private static final String ICON = "data/global/ui/SPELLS/Skillicon.DC6";
  private static final String SORCERESS = "data/global/ui/SPELLS/SoSkillicon.DC6";
  private final Map<Field, Object> aliases = new HashMap<>();
  private final Array<Disposable> resources = new Array<>();
  private Application previousApp;
  private com.badlogic.gdx.Files previousFiles;
  private AssetManager assets;

  @BeforeEach void setup() throws Exception {
    previousApp = Gdx.app; previousFiles = Gdx.files;
    Gdx.app = mock(Application.class); Gdx.files = mock(com.badlogic.gdx.Files.class);
    for (Field field : Riiablo.class.getFields()) {
      if (Modifier.isStatic(field.getModifiers()) && !Modifier.isFinal(field.getModifiers())) {
        aliases.put(field, field.get(null));
      }
    }
    Riiablo.colors = new Colors(); Riiablo.charData = null; Riiablo.game = null;
    Texture texture = mock(Texture.class);
    when(texture.getWidth()).thenReturn(32); when(texture.getHeight()).thenReturn(32);
    TextureRegion region = new TextureRegion(texture);
    Riiablo.textures = mock(Textures.class);
    set(Textures.class, Riiablo.textures, "white", texture);
    Riiablo.fonts = mock(Fonts.class);
    FontTBL.BitmapFont font = mock(FontTBL.BitmapFont.class);
    BitmapFont.BitmapFontData data = new BitmapFont.BitmapFontData(); data.lineHeight = 16;
    set(BitmapFont.class, font, "data", data); set(BitmapFont.class, font, "regions", Array.with(region));
    when(font.getData()).thenReturn(data); when(font.getColor()).thenReturn(Color.WHITE);
    when(font.getRegions()).thenReturn(Array.with(region)); when(font.getLineHeight()).thenReturn(16f);
    when(font.newFontCache()).thenAnswer(call -> new BitmapFontCache(font));
    Riiablo.fonts.font16 = font;
    assets = spy(new AssetManager(FileHandle::new, false)); Riiablo.assets = assets;
    assets.setLoader(DC6.class, new SynchronousAssetLoader<DC6, AssetLoaderParameters<DC6>>(FileHandle::new) {
      @Override public DC6 load(AssetManager manager, String name, FileHandle file, AssetLoaderParameters<DC6> params) {
        DC6 sheet = mock(DC6.class);
        when(sheet.getTexture(anyInt())).thenReturn(region); return sheet;
      }
      @Override public Array<AssetDescriptor> getDependencies(String name, FileHandle file, AssetLoaderParameters<DC6> params) { return null; }
    });
    assets.setLoader(Sound.class, new SynchronousAssetLoader<Sound, AssetLoaderParameters<Sound>>(FileHandle::new) {
      @Override public Sound load(AssetManager manager, String name, FileHandle file, AssetLoaderParameters<Sound> params) { return mock(Sound.class); }
      @Override public Array<AssetDescriptor> getDependencies(String name, FileHandle file, AssetLoaderParameters<Sound> params) { return null; }
    });
  }

  @AfterEach void restore() throws Exception {
    try {
      for (Disposable resource : resources) resource.dispose();
      assets.dispose();
    } finally {
      for (Map.Entry<Field, Object> alias : aliases.entrySet()) alias.getKey().set(null, alias.getValue());
      Gdx.app = previousApp; Gdx.files = previousFiles;
    }
  }

  @ParameterizedTest @ValueSource(booleans = {false, true})
  void sameCharacterMenuAndGesturesCannotReachReplacementGameOrWorld(boolean controls) {
    Riiablo.engine = null;
    com.riiablo.screen.GameScreen game = mock(com.riiablo.screen.GameScreen.class); Riiablo.game = game;
    Actor panel = controls ? (Actor) own(new MobileControls(game)) : own(new MobilePanel(game));
    Array<Actor> actors = PanelSessionAssertions.snapshot(panel);
    Riiablo.game = mock(com.riiablo.screen.GameScreen.class);
    PanelSessionAssertions.assertInactive(panel, actors); verifyNoInteractions(Riiablo.game);
    Riiablo.game = game; Riiablo.engine = mock(com.artemis.World.class);
    PanelSessionAssertions.assertInactive(panel, actors); verifyNoInteractions(Riiablo.engine);
    ((Disposable) panel).dispose(); PanelSessionAssertions.assertInactive(panel, actors);
  }

  @Test void wheelUsesReleasePositionAndPauseClearsFocusWithoutPickingUp() throws Exception {
    HoveredManager hover = new HoveredManager();
    AutoInteracter auto = new AutoInteracter();
    int[] player = {-1};
    World world = new World(new WorldConfigurationBuilder()
        .with(hover, new ClientUnitLifecycleSystem(null, null), auto).build()
        .register("iso", new IsometricCamera())
        .register("clientPlayer", (ClientPlayerPort) () -> player[0]));
    Graphics graphics = Gdx.graphics;
    try {
      hover.setEnabled(false);
      Riiablo.engine = world;
      Riiablo.game = mock(com.riiablo.screen.GameScreen.class);
      Riiablo.bundle = mock(com.badlogic.gdx.utils.I18NBundle.class);
      when(Riiablo.bundle.get(anyString())).thenReturn("wheel");
      player[0] = Riiablo.game.player = world.create();
      world.getMapper(Position.class).create(player[0]).position.setZero();
      Interactable.Interactor use = mock(Interactable.Interactor.class);
      int a = world.create(), b = world.create();
      for (int id : new int[] {a, b}) {
        world.getMapper(Position.class).create(id).position.set(1, 0);
        world.getMapper(Selectable.class).create(id);
        world.getMapper(Interactable.class).create(id).set(1, use);
      }
      world.process();
      Gdx.graphics = mock(Graphics.class);
      Viewport viewport = mock(Viewport.class);
      when(viewport.getWorldWidth()).thenReturn(800f);
      when(viewport.getWorldHeight()).thenReturn(600f);
      Stage stage = own(new Stage(viewport, mock(Batch.class)));
      MobileControls controls = own(new MobileControls());
      controls.setPosition(500, 0);
      stage.addActor(controls);
      com.riiablo.presentation.LabelManager labels = mock(com.riiablo.presentation.LabelManager.class);
      set(MobileControls.class, controls, "labels", labels);
      ((MobileOptions) get(controls, "options")).groundNames = true;
      Riiablo.cursor = null;
      when(labels.mobileItemAt(11, 12)).thenReturn(a);
      when(labels.mobileItemAt(21, 22)).thenReturn(b);
      com.badlogic.gdx.InputProcessor names = controls.groundInput();
      assertTrue(names.touchDown(11, 12, 3, 0));
      assertFalse(names.touchUp(11, 12, 2, 0));
      assertTrue(names.touchUp(21, 22, 3, 0));
      assertTrue(names.touchDown(11, 12, 3, 0));
      controls.cancelInput();
      assertFalse(names.touchUp(11, 12, 3, 0));
      verifyNoInteractions(use);
      assertTrue(names.touchDown(11, 12, 3, 0));
      assertTrue(names.touchUp(11, 12, 3, 0));
      verify(use).interact(player[0], a);
      clearInvocations(use);
      ClickListener listener = lastClick(controls.interact);
      InputEvent event = new InputEvent();
      event.setListenerActor(controls.interact);
      for (int attempt = 0; attempt < 4; ++attempt) {
        assertTrue(listener.touchDown(event, 32, 32, 2, 0));
        assertFalse(controls.acceptsSkillInput());
        event.setStageX(548);
        event.setStageY(136);
        listener.touchDragged(event, -144, 136, 2);
        MobileInteractionWheel wheel = (MobileInteractionWheel) get(controls, "wheel");
        assertSame(stage, wheel.getStage());
        assertNull(wheel.choice());
        event.setStageY(236);
        listener.touchDragged(event, -144, 236, 2);
        assertEquals(a, wheel.choice().id);
        if (attempt == 0) {
          event.setStageY(136); // Final motion is present only on touchUp.
          listener.touchUp(event, -144, 136, 2, 0);
        } else if (attempt == 1) {
          stage.addTouchFocus(listener, controls.interact, controls.interact, 2, 0);
          controls.cancelInput();
          assertEquals(-1, listener.getPressedPointer());
          listener.touchUp(event, -144, 236, 2, 0);
        } else if (attempt == 2) {
          verifyNoInteractions(use);
          event.setStageY(36);
          listener.touchUp(event, -144, 36, 2, 0);
          verify(use).interact(player[0], b);
        } else {
          controls.dispose();
        }
        assertNull(wheel.getParent());
        assertNull(get(controls, "wheel"));
        assertEquals(attempt != 3, controls.acceptsSkillInput());
      }
      verifyNoMoreInteractions(use);
    } finally {
      Gdx.graphics = graphics;
      world.dispose();
    }
  }

  @Test void aimOverlayCancelsAtCenterAndNeverSubstitutesTargetOnFinalMotion() throws Exception {
    Graphics old = Gdx.graphics;
    try {
      Gdx.graphics = mock(Graphics.class);
      Riiablo.bundle = mock(com.badlogic.gdx.utils.I18NBundle.class);
      when(Riiablo.bundle.get(anyString())).thenReturn("aim");
      Viewport viewport = mock(Viewport.class);
      when(viewport.getWorldWidth()).thenReturn(800f);
      when(viewport.getWorldHeight()).thenReturn(600f);
      Stage stage = own(new Stage(viewport, mock(Batch.class)));
      com.riiablo.engine.client.CursorMovementSystem.TouchAim aim =
          mock(com.riiablo.engine.client.CursorMovementSystem.TouchAim.class);
      when(aim.active()).thenReturn(true);
      when(aim.sameTarget()).thenReturn(true);
      when(aim.ready()).thenReturn(true);
      when(aim.preview(anyFloat(), anyFloat(), anyFloat(), anyFloat())).thenReturn(true);
      when(aim.target()).thenReturn(10, 11);
      when(aim.requiresUnit()).thenReturn(true);
      MobileAimOverlay overlay = new MobileAimOverlay(aim, stage, 500, 150);
      assertNull(overlay.hit(500, 150, true));
      overlay.update(550, 150);
      overlay.release(500, 150);
      overlay.release(545, 154);
      verify(aim, never()).release();
      when(aim.requiresUnit()).thenReturn(false);
      overlay.release(542, 150);
      verify(aim).release();
      when(viewport.getWorldWidth()).thenReturn(480f);
      assertFalse(overlay.refresh());
      overlay.release(430, 150);
      verify(aim).release();
      overlay.close();
      assertNull(overlay.getStage());
      verify(aim).cancel();
    } finally { Gdx.graphics = old; }
  }

  @Test void optionsPreviewCanBeCancelledAndSavePersistsOnlyOnConfirmation() throws Exception {
    Graphics old = Gdx.graphics;
    try {
      Gdx.graphics = mock(Graphics.class);
      Riiablo.game = mock(com.riiablo.screen.GameScreen.class);
      Riiablo.engine = null;
      Riiablo.bundle = mock(com.badlogic.gdx.utils.I18NBundle.class);
      when(Riiablo.bundle.get(anyString())).thenAnswer(call -> call.getArgument(0));
      com.badlogic.gdx.Preferences prefs = mock(com.badlogic.gdx.Preferences.class);
      when(Gdx.app.getPreferences(MobileOptions.STORE)).thenReturn(prefs);
      when(prefs.getString("weather", "FULL")).thenReturn("FULL");
      when(prefs.getInteger("scale", 100)).thenReturn(100);
      when(prefs.getInteger("opacity", 100)).thenReturn(100);
      Viewport viewport = mock(Viewport.class);
      when(viewport.getWorldWidth()).thenReturn(800f);
      when(viewport.getWorldHeight()).thenReturn(600f);
      Stage stage = own(new Stage(viewport, mock(Batch.class)));
      MobileControls controls = own(new MobileControls());
      stage.addActor(controls);
      controls.layoutForStage(50);
      Actor settings = (Actor) get(controls, "settings");
      assertSame(settings, stage.hit(controls.getX()+60, 210, true));
      for (int i = 0; i < 3; i++) {
        lastClick(settings).clicked(null, 0, 0);
        MobileOptionsPanel editor = (MobileOptionsPanel) get(controls, "editor");
        assertNotNull(editor);
        assertFalse(controls.acceptsSkillInput());
        Group card = (Group) get(editor, "card");
        lastClick(card.hit(280, 320, true)).clicked(null, 0, 0);
        assertEquals(i < 2 ? 1.1f : 1.2f, controls.getScaleX(), .001f);
        if (i == 0) {
          lastClick(card.hit(158, 20, true)).clicked(null, 0, 0);
          verify(prefs, never()).flush();
          assertEquals(1f, controls.getScaleX());
        } else if (i == 1) {
          lastClick(card.hit(275, 20, true)).clicked(null, 0, 0);
          verify(prefs).putInteger("scale", 110);
          verify(prefs).flush();
        } else {
          controls.cancelInput();
          assertEquals(1.1f, controls.getScaleX(), .001f);
          verify(prefs).flush();
        }
        assertNull(editor.getParent());
        assertTrue(controls.acceptsSkillInput());
      }
      lastClick(settings).clicked(null, 0, 0);
      MobileOptionsPanel editor = (MobileOptionsPanel) get(controls, "editor");
      Group card = (Group) get(editor, "card");
      lastClick(card.hit(280, 362, true)).clicked(null, 0, 0);
      lastClick(card.hit(150, 276, true)).clicked(null, 0, 0);
      lastClick(card.hit(280, 362, true)).clicked(null, 0, 0);
      lastClick(card.hit(280, 230, true)).clicked(null, 0, 0);
      assertEquals(70.4f, controls.interact.getWidth(), .01f);
      lastClick(card.hit(150, 188, true)).clicked(null, 0, 0);
      assertFalse(controls.interact.isVisible());
      assertTrue(controls.skills[0].isVisible());
      lastClick(card.hit(150, 188, true)).clicked(null, 0, 0);
      com.badlogic.gdx.scenes.scene2d.InputListener drag =
          (com.badlogic.gdx.scenes.scene2d.InputListener) editor.getListeners().peek();
      InputEvent event = new InputEvent();
      event.setTarget(editor);
      float x = controls.getX() + (controls.interact.getX() + 10) * controls.getScaleX();
      float y = controls.getY() + 10 * controls.getScaleY();
      assertTrue(drag.touchDown(event, x, y, 1, 0));
      drag.touchDragged(event, x - 220, y + 220, 1);
      drag.touchUp(event, x - 220, y + 220, 1, 0);
      assertEquals(200, controls.interact.getY(), .01f);
      lastClick(card.hit(275, 20, true)).clicked(null, 0, 0);
      verify(prefs).putInteger("hiddenTypes", 1);
      verify(prefs).putInteger("dy0", 200);
      lastClick(settings).clicked(null, 0, 0);
      editor = (MobileOptionsPanel) get(controls, "editor");
      card = (Group) get(editor, "card");
      lastClick(card.hit(20, 362, true)).clicked(null, 0, 0);
      lastClick(card.hit(280, 320, true)).clicked(null, 0, 0);
      lastClick(card.hit(150, 276, true)).clicked(null, 0, 0);
      lastClick(card.hit(150, 60, true)).clicked(null, 0, 0);
      lastClick(card.hit(20, 362, true)).clicked(null, 0, 0);
      lastClick(card.hit(280, 320, true)).clicked(null, 0, 0);
      lastClick(card.hit(150, 186, true)).clicked(null, 0, 0);
      lastClick(card.hit(150, 146, true)).clicked(null, 0, 0);
      lastClick(card.hit(275, 20, true)).clicked(null, 0, 0);
      verify(prefs).putInteger("emergency", 5);
      verify(prefs).putString("priority", "SMALL");
      verify(prefs).putBoolean("metrics", true);
      verify(prefs).putInteger("drinkLife", 10);
      verify(prefs).putBoolean("refill", true);
      verify(prefs).putString("loot", "GOLD");
      assertSame(controls.interact, stage.hit(x - 220, y + 220, true));
      controls.dispose();
    } finally { Gdx.graphics = old; }
  }

  @Test void leftDragTracksOnePointerAndFocusLossNeverReleasesACast() {
    MobileControls controls = mock(MobileControls.class);
    when(controls.acceptsSkillInput()).thenReturn(true);
    HotkeyButton slot = mock(HotkeyButton.class);
    when(controls.beginAim(slot, 420, 140)).thenReturn(true);
    InputEvent event = new InputEvent();
    event.setListenerActor(slot);
    MobileSkillGesture gesture = new MobileSkillGesture(controls);
    for (int i = 0; i < 2; i++) {
      event.setStageX(420); event.setStageY(140);
      assertTrue(gesture.touchDown(event, 36, 24, 3, 0));
      gesture.touchDragged(event, 8, 24, 3);
      gesture.touchDragged(event, 0, 24, 3);
      event.setStageX(350);
      gesture.touchDragged(event, -70, 24, 3);
      gesture.touchUp(event, -70, 24, 1, 0);
      if (i == 0) event.setStageX(Integer.MIN_VALUE);
      gesture.touchUp(event, -70, 24, 3, 0);
    }
    verify(controls, times(2)).beginAim(slot, 420, 140);
    verify(controls, times(2)).dragAim(350, 140);
    verify(controls).releaseAim(350, 140);
    verify(controls).cancelAim();
    verify(controls, never()).tapSkill(any());
    verify(controls, never()).chooseSkill(any());
    verify(controls, never()).beginHold(any());
  }

  @Test void upwardDragUsesOneFingerAndNeverAlsoTapsOrOpensChooser() {
    MobileControls controls = mock(MobileControls.class);
    when(controls.acceptsSkillInput()).thenReturn(true);
    HotkeyButton slot = mock(HotkeyButton.class);
    when(controls.beginHold(slot)).thenReturn(true);
    InputEvent event = new InputEvent();
    event.setListenerActor(slot);
    MobileSkillGesture listener = new MobileSkillGesture(controls);
    assertTrue(listener.touchDown(event, 30, 30, 2, 0));
    assertFalse(listener.touchDown(event, 30, 30, 3, 0));
    listener.touchDragged(event, 30, 80, 3);
    verify(controls, never()).beginHold(any());
    listener.touchDragged(event, 30, 80, 2);
    listener.update(com.badlogic.gdx.utils.TimeUtils.nanoTime() + 600_000_000L);
    listener.touchUp(event, 30, 20, 3, 0);
    verify(controls, never()).endHold();
    listener.touchUp(event, 30, 20, 2, 0);
    verify(controls).beginHold(slot);
    verify(controls).endHold();
    verify(controls, never()).tapSkill(any());
    verify(controls, never()).chooseSkill(any());
  }

  @Test void tapLongPressAndCancelAreMutuallyExclusive() {
    MobileControls controls = mock(MobileControls.class);
    when(controls.acceptsSkillInput()).thenReturn(true);
    HotkeyButton slot = mock(HotkeyButton.class);
    InputEvent event = new InputEvent();
    event.setListenerActor(slot);
    MobileSkillGesture gesture = new MobileSkillGesture(controls);
    gesture.touchDown(event, 10, 10, 0, 0);
    gesture.touchUp(event, 12, 12, 0, 0);
    gesture.touchDown(event, 10, 10, 0, 0);
    gesture.update(com.badlogic.gdx.utils.TimeUtils.nanoTime() + 600_000_000L);
    gesture.touchDragged(event, 10, 60, 0);
    gesture.touchUp(event, 10, 10, 0, 0);
    gesture.touchDown(event, 10, 10, 0, 0);
    gesture.cancel();
    gesture.touchUp(event, 10, 10, 0, 0);
    verify(controls).tapSkill(slot);
    verify(controls).chooseSkill(slot);
    verify(controls, never()).beginHold(any());
  }

  @Test void menuOwnsAllNineButtonsIncludingUnattachedMapAndReparentedEscape() {
    MobilePanel panel = own(new MobilePanel());
    Button[] buttons = menuButtons(panel);
    Group root = new Group(); root.addActor(panel); root.addActor(panel.btnEscapeMenu);
    assertNull(panel.btnMap.getParent());
    assets.finishLoading(); assertEquals(9, assets.getReferenceCount(SOUND));
    panel.dispose(); panel.dispose();
    assertEquals(0, assets.getLoadedAssets()); assertEquals(0, root.getChildren().size);
    for (Button button : buttons) {
      assertNull(button.getParent()); assertEquals(0, button.getListeners().size);
    }
    assertNull(panel.getEscapeButton()); assertEquals(Touchable.disabled, panel.getTouchable());
  }

  @Test void controlsOwnSixButtonsAndRemoveSharedGestureFromEverySkillSlot() throws Exception {
    MobileControls controls = own(new MobileControls());
    HotkeyButton[] slots = controls.skills.clone(); Button interact = controls.interact;
    MobileSkillGesture gesture = (MobileSkillGesture) get(controls, "gestureListener");
    for (HotkeyButton slot : slots) assertTrue(slot.getListeners().contains(gesture, true));
    Group root = new Group(); root.addActor(controls);
    assets.finishLoading(); assertEquals(6, assets.getReferenceCount(SOUND));
    controls.dispose(); controls.dispose();
    assertFalse(gesture.touchDown(null, 0, 0, 0, 0));
    assertEquals(0, assets.getLoadedAssets()); assertEquals(0, root.getChildren().size);
    assertEquals(0, interact.getListeners().size);
    for (HotkeyButton slot : slots) assertEquals(0, slot.getListeners().size);
    assertNull(controls.skills); assertNull(controls.Skillicon); assertNull(controls.SoSkillicon);
  }

  @ParameterizedTest @ValueSource(booleans = {false, true})
  void pendingSoundLoadsAndSharedSheetsReturnOnlyOwnedReferencesToOriginalHost(boolean controls) {
    String[] sheets = controls ? new String[] {ICON, SORCERESS} : new String[] {MENU};
    for (String path : sheets) assets.load(path, DC6.class);
    assets.load(SOUND, Sound.class); assets.finishLoading();
    Disposable widget = own(controls ? new MobileControls() : new MobilePanel());
    // Button loads remain queued. Teardown must neither cancel an external
    // reference nor follow a replacement global AssetManager.
    AssetManager replacement = mock(AssetManager.class); Riiablo.assets = replacement;
    widget.dispose(); widget.dispose(); assets.finishLoading();
    for (String path : sheets) assertEquals(1, assets.getReferenceCount(path));
    assertEquals(1, assets.getReferenceCount(SOUND)); verifyNoInteractions(replacement);
  }

  @Test void lateMenuClickAndControlGestureCannotReachNewSessionOrDrawReleasedAssets() throws Exception {
    MobilePanel panel = own(new MobilePanel()); MobileControls controls = own(new MobileControls());
    ClickListener menuClick = lastClick(panel.btnCharacter);
    ClickListener interactClick = lastClick(controls.interact);
    MobileSkillGesture gesture = (MobileSkillGesture) get(controls, "gestureListener");
    panel.dispose(); controls.dispose();
    // A null game is deliberate: an unguarded old callback would dereference it.
    menuClick.clicked(null, 0, 0); interactClick.clicked(null, 0, 0);
    assertFalse(gesture.touchDown(null, 0, 0, 0, 0)); gesture.touchUp(null, 0, 0, 0, 0);
    Batch batch = mock(Batch.class);
    panel.act(1); controls.act(1); panel.draw(batch, 1); controls.draw(batch, 1);
    verifyNoInteractions(batch);
  }

  @ParameterizedTest @ValueSource(booleans = {false, true})
  void borrowedQuickChooserIsUnboundOnlyWhenItStillTargetsThisControlsSlot(boolean newerObserver) throws Exception {
    MobileControls controls = own(new MobileControls());
    SpellsQuickPanel chooser = mock(SpellsQuickPanel.class);
    chooser.observer = newerObserver ? mock(HotkeyButton.class) : controls.skills[0];
    set(MobileControls.class, controls, "observedPanel", chooser);
    controls.dispose();
    if (newerObserver) verifyNoInteractions(chooser);
    else { verify(chooser).setObserver(null); verify(chooser).setVisible(false); }
  }

  @ParameterizedTest @ValueSource(booleans = {false, true})
  void buttonFailureDoesNotSkipOtherButtonsSheetsOrDetachAndIsNotRetried(boolean controlsWidget) {
    Actor widget = controlsWidget ? own(new MobileControls()) : own(new MobilePanel());
    Button button;
    if (controlsWidget) {
      MobileControls controls = (MobileControls) widget;
      button = spy(controls.interact); controls.interact.remove(); controls.interact = button; controls.addActor(button);
    } else {
      MobilePanel panel = (MobilePanel) widget;
      button = spy(panel.btnCharacter); panel.btnCharacter.remove(); panel.btnCharacter = button; panel.addActor(button);
    }
    Error failure = new AssertionError("button cleanup");
    doAnswer(call -> { call.callRealMethod(); throw failure; }).when(button).dispose();
    Group root = new Group(); root.addActor(widget);
    assertSame(failure, assertThrows(AssertionError.class, () -> ((Disposable) widget).dispose()));
    assertEquals(0, assets.getLoadedAssets()); assertEquals(0, root.getChildren().size);
    ((Disposable) widget).dispose(); verify(button).dispose();
  }

  @ParameterizedTest @ValueSource(booleans = {false, true})
  void constructorFailureRollsBackAlreadyAcquiredSheetsAndButtons(boolean controls) {
    Error failure = new AssertionError("button texture");
    if (controls) {
      assets.load(ICON, DC6.class); assets.finishLoading();
      DC6 icons = assets.get(ICON, DC6.class);
      when(icons.getTexture(0)).thenThrow(failure);
      assertSame(failure, assertThrows(AssertionError.class, MobileControls::new));
      assertEquals(1, assets.getReferenceCount(ICON)); assertFalse(assets.contains(SORCERESS));
      assertFalse(assets.contains(SOUND)); assets.unload(ICON);
    } else {
      assets.load(MENU, DC6.class); assets.finishLoading();
      DC6 menu = assets.get(MENU, DC6.class);
      when(menu.getTexture(2)).thenThrow(failure);
      assertSame(failure, assertThrows(AssertionError.class, MobilePanel::new));
      assertEquals(1, assets.getReferenceCount(MENU)); assertFalse(assets.contains(SOUND)); assets.unload(MENU);
    }
    assertEquals(0, assets.getLoadedAssets());
  }

  private Button[] menuButtons(MobilePanel panel) {
    return new Button[] {panel.btnCharacter, panel.btnInventory, panel.btnSkillTree, panel.btnParty,
        panel.btnMap, panel.btnMessages, panel.btnQuests, panel.btnEscapeMenu, panel.btnSwapWeapons};
  }
  private static ClickListener lastClick(Actor actor) {
    ClickListener result = null;
    for (com.badlogic.gdx.scenes.scene2d.EventListener listener : actor.getListeners()) {
      if (listener instanceof ClickListener) result = (ClickListener) listener;
    }
    return result;
  }
  private <T extends Disposable> T own(T resource) { resources.add(resource); return resource; }
  private static Object get(Object object, String name) throws Exception {
    Field field = object.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(object);
  }
  private static void set(Class<?> type, Object object, String name, Object value) throws Exception {
    Field field = type.getDeclaredField(name); field.setAccessible(true); field.set(object, value);
  }
}
