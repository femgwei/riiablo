package com.riiablo.screen.panel;

import com.artemis.World;
import net.mostlyoriginal.api.event.common.EventSystem;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Preferences;
import com.badlogic.gdx.assets.AssetDescriptor;
import com.badlogic.gdx.assets.AssetManager;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.scenes.scene2d.Actor;
import com.badlogic.gdx.scenes.scene2d.InputEvent;
import com.badlogic.gdx.scenes.scene2d.Touchable;
import com.badlogic.gdx.scenes.scene2d.ui.WidgetGroup;
import com.badlogic.gdx.scenes.scene2d.utils.ClickListener;
import com.badlogic.gdx.scenes.scene2d.utils.TextureRegionDrawable;
import com.badlogic.gdx.utils.Align;
import com.badlogic.gdx.utils.Disposable;

import com.riiablo.Riiablo;
import com.riiablo.codec.DC6;
import com.riiablo.engine.client.AutoInteracter;
import com.riiablo.engine.client.CursorMovementSystem;
import com.riiablo.engine.client.event.InteractEvent;
import com.riiablo.widget.Button;
import com.riiablo.widget.HotkeyButton;
import com.riiablo.widget.Label;
import com.riiablo.util.Disposal;
import com.riiablo.util.AssetReferenceScope;

public class MobileControls extends WidgetGroup implements Disposable {
  private final AssetManager assets = java.util.Objects.requireNonNull(Riiablo.assets, "assets");
  private final AssetReferenceScope references = new AssetReferenceScope(assets);
  private boolean disposed;
  private final PanelSession session;
  private MobileSkillGesture gestureListener;
  private MobileInteractionWheel wheel;
  private MobileAimOverlay aim;
  private MobileOptions options = new MobileOptions();
  private final MobileOptions.Budget budget = new MobileOptions.Budget();
  private Preferences preferences;
  private MobileOptionsPanel editor;
  private float bottom;
  private Label settings, monitor;
  private float effectScale = 1, sampleTime, alertTime;
  private int sampleFrames;
  private com.riiablo.presentation.WeatherRenderSystem weather;
  private com.riiablo.presentation.LabelManager labels;
  private com.riiablo.presentation.GroundItemGleamSystem gleam;
  private com.riiablo.map.RenderSystem renderer;
  private Label holdStatus;
  private final NameInput names = new NameInput();

  public com.badlogic.gdx.InputProcessor groundInput() { return names; }

  private final class NameInput extends com.badlogic.gdx.InputAdapter {
    int finger = -1;
    AutoInteracter.Choice pressed;

    private boolean ready() {
      return acceptsSkillInput() && labels != null && options.groundNames && interacter() != null
          && (Riiablo.cursor == null || !Riiablo.cursor.blocksWorldInput() && Riiablo.cursor.getItem() == null);
    }

    @Override public boolean touchDown(int x, int y, int pointer, int button) {
      // InputMultiplexer can swallow an up event if a modal opened during the tap.
      if (finger == pointer) reset();
      if (finger >= 0 || button != com.badlogic.gdx.Input.Buttons.LEFT || !ready()) return false;
      int id = labels.mobileItemAt(x, y);
      if (id < 0) return false;
      for (AutoInteracter.Choice choice : interacter().choices()) {
        if (choice.id != id) continue;
        pressed = choice;
        finger = pointer;
        return true;
      }
      return false;
    }

    @Override public boolean touchUp(int x, int y, int pointer, int button) {
      if (pointer != finger || pressed == null) return false;
      AutoInteracter.Choice choice = pressed;
      reset();
      if (ready() && labels.mobileItemAt(x, y) == choice.id) interacter().useChoice(choice);
      return true;
    }

    void reset() {
      finger = -1;
      pressed = null;
    }
  }
  private boolean interactionActive;
  private boolean inputBlocked;
  private final Vector2 anchor = new Vector2();
  private SpellsQuickPanel observedPanel;
  final AssetDescriptor<DC6> SkilliconDescriptor = new AssetDescriptor<>("data\\global\\ui\\SPELLS\\Skillicon.DC6", DC6.class);
  DC6 Skillicon;

  final AssetDescriptor<DC6> SoSkilliconDescriptor = new AssetDescriptor<>("data\\global\\ui\\SPELLS\\SoSkillicon.DC6", DC6.class);
  DC6 SoSkillicon;

  protected EventSystem events;
  protected CursorMovementSystem cursor;

  Button interact;
  HotkeyButton skills[];

  final float SIZE = 64;

  public MobileControls() {
    this(Riiablo.game);
  }

  public MobileControls(com.riiablo.screen.GameScreen owner) {
    session = new PanelSession(owner);
    try {
      initialize();
      session.finish(this);
    } catch (RuntimeException | Error failure) {
      try { dispose(); }
      catch (RuntimeException | Error cleanup) { if (cleanup != failure) failure.addSuppressed(cleanup); }
      throw failure;
    }
  }

  public void bindWorld(World world) {
    session.bindWorld(world);
    labels = world.getSystem(com.riiablo.presentation.LabelManager.class);
    gleam = world.getSystem(com.riiablo.presentation.GroundItemGleamSystem.class);
    renderer = world.getSystem(com.riiablo.map.RenderSystem.class);
    weather = world.getSystem(com.riiablo.presentation.WeatherRenderSystem.class);
    applyPreferences();
  }

  public void layoutForStage(float bottom) {
    if (disposed || getStage() == null) return;
    this.bottom = bottom;
    if (settings == null) {
      try {
        String profile = MobileOptions.profile(Riiablo.charData == null ? -1 : Riiablo.charData.charClass);
        preferences = Gdx.app.getPreferences(profile);
        options = MobileOptions.load(preferences != null && preferences.contains("scale")
            ? preferences : Gdx.app.getPreferences(MobileOptions.STORE));
      } catch (RuntimeException failure) {
        Gdx.app.error("MobileControls", "Cannot load controls", failure);
      }
      if (session.world() != null) applyPreferences();
      settings = new Label(Riiablo.bundle.get("pad_settings"), Riiablo.fonts.font16, Align.center)
          .setAutoSize(false);
      settings.setTouchable(Touchable.enabled);
      settings.setBounds(48, 146, 118, 36);
      settings.getStyle().background = Label.MODAL;
      settings.setColor(Riiablo.colors.gold);
      settings.addListener(new ClickListener() {
        @Override public void clicked(InputEvent event, float x, float y) {
          if (!acceptsInput() || getStage() == null) return;
          cancelInput();
          settings.setText(Riiablo.bundle.get("pad_settings"));
          editor = new MobileOptionsPanel(MobileControls.this, getStage(), options);
          getStage().addActor(editor);
        }
      });
      addActor(session.own(settings));
      monitor = new Label("", Riiablo.fonts.font16, Align.center).setAutoSize(false);
      monitor.setBounds(0, 190, 256, 28);
      monitor.setTouchable(Touchable.disabled);
      monitor.getStyle().background = Label.MODAL;
      monitor.setVisible(false);
      addActor(session.own(monitor));
    } else if (editor != null && editor.transferring) {
      editor.fit(getStage());
      return;
    } else {
      cancelInput();
    }
    previewLayout(options);
  }

  public void showCheckpointError() {
    if (settings != null && !disposed) {
      alertTime = 0;
      settings.setText(Riiablo.bundle.get("pad_backup_failed"));
    }
  }

  void previewLayout(MobileOptions value) {
    if (getStage() == null) return;
    float w = getStage().getWidth(), h = getStage().getHeight();
    float scale = Math.min(value.scale / 100f, Math.min(w / getWidth(), (h - bottom) / 224f));
    if (!(scale > 0)) return;
    setTransform(true);
    setOrigin(0, 0);
    setScale(scale);
    getColor().a = value.opacity / 100f;
    setPosition(Math.max(0, w - getWidth() * scale - value.left),
        Math.min(h - 224f * scale, bottom + value.up));
    for (int i = 0; i < MobileOptions.BUTTONS; ++i) {
      Button key = button(i);
      float size = SIZE * value.zoom[i] / 100f;
      float x = MathUtils.clamp(defaultX(i) + value.dx[i], -getX()/scale, (w-getX())/scale-size);
      float y = MathUtils.clamp(defaultY(i) + value.dy[i], (bottom-getY())/scale, (h-getY())/scale-size);
      if (x < settings.getRight() && x + size > settings.getX()
          && y < settings.getTop() && y + size > settings.getY()) {
        y = settings.getY() - size;
      }
      key.setBounds(x, y, size, size);
      key.setVisible((value.hiddenButtons & (1 << i)) == 0);
    }
    settings.toFront();
  }

  Button button(int i) { return i == 0 ? interact : skills[i - 1]; }
  static int defaultX(int i) { return 192 - 72 * (i / 2); }
  static int defaultY(int i) { return (i & 1) * 72; }

  boolean editing(MobileOptionsPanel value) {
    return editor == value && isCurrentSession() && isVisible();
  }

  boolean closeOptions(MobileOptions value) {
    if (editor == null) return false;
    if (value != null) {
      if (!editing(editor) || preferences == null) return false;
      try {
        value.save(preferences);
      } catch (RuntimeException failure) {
        Gdx.app.error("MobileControls", "Cannot persist controls", failure);
        return false;
      }
      options = value;
      applyPreferences();
    }
    MobileOptionsPanel closing = editor;
    editor = null;
    closing.remove();
    previewLayout(options);
    return true;
  }

  private void applyPreferences() {
    AutoInteracter auto = interacter();
    com.riiablo.engine.client.PickupFilter filter = options.filter();
    if (auto != null) auto.configurePickup(options.itemsFirst, filter);
    if (labels != null) labels.configurePickup(filter, options.groundNames);
    if (session.world() != null) {
      com.riiablo.engine.client.ClientItemIntentSystem items =
          session.world().getSystem(com.riiablo.engine.client.ClientItemIntentSystem.class);
      if (items != null) {
        items.configureAssist(new com.riiablo.engine.client.MobileAssist(
            options.life, options.mana, options.interval, options.refill, options.loot,
            () -> acceptsSkillInput() && names.pressed == null && session.owner().mobilePlaying()
                && (Riiablo.cursor == null || !Riiablo.cursor.blocksWorldInput()))
            .recovery(options.emergency, options.priority, options.alerts ? this::shortage : null), options.merge);
      }
    }
    applyBudget(budget.sample(options.weather, 0));
  }

  private void shortage() {
    if (settings == null || !isCurrentSession()) return;
    alertTime = 3f;
    settings.setText(Riiablo.bundle.get("pad_shortage"));
  }

  private void monitor(float delta) {
    if (alertTime > 0 && (alertTime -= delta) <= 0 && settings != null)
      settings.setText(Riiablo.bundle.get("pad_settings"));
    if (monitor == null) return;
    monitor.setVisible(options.metrics && (holdStatus == null || !holdStatus.isVisible()));
    if (!options.metrics || !(delta > 0)) return;
    sampleFrames++;
    sampleTime += delta;
    if (sampleTime < .5f) return;
    Runtime runtime = Runtime.getRuntime();
    long heap = (runtime.totalMemory() - runtime.freeMemory()) >> 20;
    monitor.setText(Math.round(sampleFrames / sampleTime) + " FPS  "
        + Math.round(1000 * sampleTime / sampleFrames) + " ms  " + heap + " MiB  "
        + Math.round(effectScale * 100) + "%");
    sampleTime = 0;
    sampleFrames = 0;
  }

  private void applyBudget(float scale) {
    effectScale = scale;
    if (weather != null) weather.setParticleScale(scale);
    if (renderer != null) renderer.setShadowBudget(scale);
    if (gleam != null) gleam.setGleamBudget(scale);
  }

  private void initialize() {
    references.load(SkilliconDescriptor);
    assets.finishLoadingAsset(SkilliconDescriptor);
    Skillicon = assets.get(SkilliconDescriptor);

    references.load(SoSkilliconDescriptor);
    assets.finishLoadingAsset(SoSkilliconDescriptor);
    SoSkillicon = assets.get(SoSkilliconDescriptor);

    interact = new Button(new Button.ButtonStyle() {{
      up   = new TextureRegionDrawable(Skillicon.getTexture(8));
      down = new TextureRegionDrawable(Skillicon.getTexture(9));
    }});
    interact.setSize(SIZE, SIZE);
    interact.addListener(new ClickListener() {
      private long pressedAt;
      private long selectionRevision;
      private float startX, startY;
      private boolean dragged;

      @Override public boolean touchDown(InputEvent event, float x, float y, int pointer, int button) {
        if (interactionActive || !acceptsInput() || !super.touchDown(event, x, y, pointer, button)) return false;
        gestureListener.cancel();
        if (cursor != null) cursor.cancelTouchInput();
        AutoInteracter auto = interacter();
        selectionRevision = auto == null ? -1L : auto.selectionRevision();
        pressedAt = com.badlogic.gdx.utils.TimeUtils.nanoTime();
        startX = x;
        startY = y;
        dragged = false;
        interactionActive = true;
        return true;
      }

      @Override public void touchDragged(InputEvent event, float x, float y, int pointer) {
        if (pointer != getPressedPointer() || !interactionActive || !acceptsInput()) return;
        super.touchDragged(event, x, y, pointer);
        if (!dragged && (startX - x >= 32f || y - startY >= 32f)) {
          dragged = true;
          AutoInteracter auto = interacter();
          if (auto == null || getStage() == null) return;
          AutoInteracter.Choice[] choices = auto.choices();
          if (choices.length < 2) return;
          wheel = new MobileInteractionWheel(session.world(), choices);
          interact.localToStageCoordinates(anchor.set(startX, startY));
          wheel.show(getStage(), anchor.x - 176, anchor.y + 104);
        }
        if (wheel != null) wheel.drag(event.getStageX(), event.getStageY());
      }

      @Override public void touchUp(InputEvent event, float x, float y, int pointer, int button) {
        if (pointer != getPressedPointer()) return;
        boolean valid = interactionActive && acceptsInput() && !event.isTouchFocusCancel();
        if (dragged || !valid) cancel();
        AutoInteracter.Choice choice = null;
        try {
          if (valid && wheel != null) {
            // The platform can coalesce the final drag into the up event.
            wheel.drag(event.getStageX(), event.getStageY());
            choice = wheel.choice();
          }
          super.touchUp(event, x, y, pointer, button);
        } finally {
          closeWheel();
        }
        if (choice != null && acceptsInput() && interacter() != null) interacter().useChoice(choice);
      }

      @Override public void clicked(InputEvent event, float x, float y) {
        if (!interactionActive || dragged || !acceptsInput() || events == null) return;
        AutoInteracter auto = interacter();
        if (auto == null || auto.selectionRevision() != selectionRevision) return;
        boolean cycle = com.badlogic.gdx.utils.TimeUtils.nanoTime() - pressedAt >= 500_000_000L;
        events.dispatch(cycle ? InteractEvent.cycle() : InteractEvent.obtain());
      }
    });

    skills = new HotkeyButton[5];
    for (int i = 0; i < skills.length; i++) {
      skills[i] = new HotkeyButton(Skillicon, 0, -1);
      skills[i].setSize(SIZE, SIZE);
    }

    gestureListener = new MobileSkillGesture(this);
    for (Actor button : skills) button.addListener(gestureListener);

    addActor(interact);
    for (Actor button : skills) addActor(button);

    setSize(256, 256);
    setTouchable(Touchable.childrenOnly);

    interact.setPosition(getWidth(), 0, Align.bottomRight);
    skills[0].setPosition(getWidth(), 72, Align.bottomRight);
    skills[1].setPosition(getWidth() - 72, 72, Align.bottomRight);
    skills[2].setPosition(getWidth() - 72, 0, Align.bottomRight);
    skills[3].setPosition(getWidth() - 144, 72, Align.bottomRight);
    skills[4].setPosition(getWidth() - 144, 0, Align.bottomRight);
  }

  private AutoInteracter interacter() {
    return session.world() == null ? null : session.world().getSystem(AutoInteracter.class);
  }

  boolean acceptsInput() {
    return editor == null && isCurrentSession() && isVisible() && session.owner() != null
        && (session.owner().escapePanel == null || !session.owner().escapePanel.isVisible());
  }

  boolean acceptsSkillInput() { return !interactionActive && acceptsInput(); }

  void chooseSkill(HotkeyButton slot) {
    if (!acceptsSkillInput()) return;
    if (cursor != null) cursor.cancelTouchInput();
    SpellsQuickPanel chooser = session.owner().spellsQuickPanelR;
    if (!chooser.isVisible()) {
      chooser.setObserver(slot);
      observedPanel = chooser;
      slot.localToStageCoordinates(anchor.set(slot.getWidth(), slot.getHeight()));
      chooser.setPosition(anchor.x, anchor.y, Align.bottomRight);
    }
    chooser.setVisible(!chooser.isVisible());
  }

  void tapSkill(HotkeyButton slot) {
    if (!acceptsSkillInput()) return;
    if (session.owner().spellsQuickPanelR.isVisible()) {
      session.owner().spellsQuickPanelR.setVisible(false);
      return;
    }
    int player = session.owner().player;
    if (cursor == null || player < 0 || slot.refreshDisabled()) return;
    session.owner().captureTouchpadForCast();
    cursor.castFromTouch(player, slot.getSkill(),
        () -> acceptsInput() && session.owner().player == player);
  }

  boolean beginAim(HotkeyButton slot, float x, float y) {
    if (!acceptsSkillInput() || cursor == null || getStage() == null
        || session.owner().spellsQuickPanelR.isVisible() || slot.refreshDisabled()) return false;
    final int player = session.owner().player;
    final int skill = slot.getSkill();
    CursorMovementSystem.TouchAim intent = cursor.beginTouchAim(player, skill,
        () -> acceptsSkillInput() && session.owner().player == player && slot.getSkill() == skill
            && !slot.isDisabled() && !session.owner().spellsQuickPanelR.isVisible());
    if (intent == null) return false;
    aim = new MobileAimOverlay(intent, getStage(), x, y);
    return true;
  }

  void dragAim(float x, float y) {
    if (aim != null) aim.update(x, y);
  }

  void releaseAim(float x, float y) {
    if (aim == null) return;
    try { aim.release(x, y); }
    finally { cancelAim(); }
  }

  void cancelAim() {
    if (aim != null) aim.close();
    aim = null;
  }

  boolean beginHold(HotkeyButton slot) {
    if (!acceptsSkillInput() || cursor == null
        || session.owner().spellsQuickPanelR.isVisible() || slot.refreshDisabled()) return false;
    int player = session.owner().player;
    int skill = slot.getSkill();
    session.owner().captureTouchpadForCast();
    boolean started = cursor.beginTouchHold(player, skill, () -> acceptsSkillInput()
        && session.owner().player == player && slot.getSkill() == skill && !slot.isDisabled()
        && !session.owner().spellsQuickPanelR.isVisible());
    if (holdStatus == null) {
      holdStatus = new Label("", Riiablo.fonts.font16, Align.center).setAutoSize(false);
      holdStatus.setTouchable(Touchable.disabled);
      holdStatus.setBounds(48, 190, 204, 28);
      holdStatus.getStyle().background = Label.MODAL;
      addActor(holdStatus);
    }
    holdStatus.setColor(started ? Riiablo.colors.gold : Riiablo.colors.white);
    holdStatus.setText(Riiablo.bundle.get(started ? "touch_repeat" : "touch_single"));
    holdStatus.setVisible(true);
    return true;
  }

  void endHold() {
    if (cursor != null) cursor.endTouchHold();
    if (holdStatus != null) holdStatus.setVisible(false);
  }

  private void closeWheel() {
    interactionActive = false;
    if (wheel != null) wheel.remove();
    wheel = null;
  }

  public boolean choosingDocument() { return editor != null && editor.transferring; }

  public void cancelInput() {
    closeOptions(null);
    cancelGestures();
  }

  public void cancelGestures() {
    names.reset();
    closeWheel();
    cancelAim();
    if (gestureListener != null) gestureListener.cancel();
    if (cursor != null) cursor.cancelTouchInput();
    // Clear Scene2D's pressed pointers too, without interrupting the movement pad.
    if (getStage() != null) {
      if (settings != null) getStage().cancelTouchFocus(settings);
      if (interact != null) getStage().cancelTouchFocus(interact);
      if (skills != null) for (HotkeyButton slot : skills) {
        if (slot != null) getStage().cancelTouchFocus(slot);
      }
    }
  }

  @Override
  public void dispose() {
    if (disposed) return;
    disposed = true;
    try (Disposal cleanup = new Disposal()) {
      cleanup.run(() -> setVisible(false));
      cleanup.run(() -> setTouchable(Touchable.disabled));
      cleanup.run(this::cancelInput);
      // The quick chooser only borrows a skill slot; do not clear a newer observer.
      if (observedPanel != null && skills != null) {
        for (HotkeyButton skill : skills) {
          if (skill != null && observedPanel.observer == skill) {
            cleanup.run(() -> observedPanel.setObserver(null));
            cleanup.run(() -> observedPanel.setVisible(false));
            break;
          }
        }
      }
      cleanup.run(this::clearListeners);
      if (interact != null) {
        cleanup.run(interact::clearListeners);
        cleanup.run(interact::remove);
        cleanup.dispose(interact);
      }
      if (skills != null) for (HotkeyButton skill : skills) {
        if (skill == null) continue;
        cleanup.run(skill::clearListeners);
        cleanup.run(skill::remove);
        cleanup.dispose(skill);
      }
      cleanup.run(this::clearChildren);
      cleanup.run(this::remove);
      cleanup.run(() -> session.dispose(this));
      cleanup.dispose(references);
    } finally {
      Skillicon = null;
      SoSkillicon = null;
      interact = null;
      skills = null;
      events = null;
      cursor = null;
      weather = null;
      labels = null;
      gleam = null;
      renderer = null;
      settings = null;
      preferences = null;
      gestureListener = null;
      holdStatus = null;
      observedPanel = null;
    }
  }

  @Override
  public void draw(Batch batch, float parentAlpha) {
    if (!isCurrentSession()) return;
    super.draw(batch, parentAlpha);
  }

  @Override
  public void act(float delta) {
    if (editor != null && editing(editor) && session.owner() != null
        && (session.owner().escapePanel == null || !session.owner().escapePanel.isVisible())) return;
    if (!acceptsInput()) {
      if (!disposed && !inputBlocked) cancelInput();
      inputBlocked = true;
      return;
    }
    inputBlocked = false;
    if (options.weather == MobileOptions.Weather.AUTO) {
      applyBudget(budget.sample(options.weather, delta));
    }
    monitor(delta);
    gestureListener.update(com.badlogic.gdx.utils.TimeUtils.nanoTime());
    if (aim != null && !aim.refresh()) gestureListener.cancel();
    if (holdStatus != null && holdStatus.isVisible() && cursor != null && !cursor.holdingTouchSkill()) {
      holdStatus.setColor(Riiablo.colors.white);
      holdStatus.setText(Riiablo.bundle.get("touch_single"));
    }
    super.act(delta);
  }

  private boolean isCurrentSession() { return !disposed && session.isCurrent(); }

  @Override public Actor hit(float x, float y, boolean touchable) {
    return isCurrentSession() ? super.hit(x, y, touchable) : null;
  }
}
