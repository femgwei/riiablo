package com.riiablo;

import java.io.PrintStream;
import java.text.DateFormat;
import java.util.Calendar;
import java.util.Collection;
import java.util.Locale;
import java.util.IdentityHashMap;
import org.apache.commons.io.output.CloseShieldOutputStream;

import com.badlogic.gdx.Application;
import com.badlogic.gdx.Game;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.InputMultiplexer;
import com.badlogic.gdx.Screen;
import com.badlogic.gdx.assets.AssetManager;
import com.badlogic.gdx.assets.loaders.FileHandleResolver;
import com.badlogic.gdx.audio.Music;
import com.badlogic.gdx.audio.Sound;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.Camera;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.badlogic.gdx.graphics.g2d.GlyphLayout;
import com.badlogic.gdx.graphics.glutils.ShaderProgram;
import com.badlogic.gdx.graphics.glutils.ShapeRenderer;
import com.badlogic.gdx.math.Matrix4;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.utils.Array;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.GdxRuntimeException;
import com.badlogic.gdx.utils.I18NBundle;
import com.badlogic.gdx.utils.Scaling;
import com.badlogic.gdx.utils.SnapshotArray;
import com.badlogic.gdx.utils.viewport.ExtendViewport;
import com.badlogic.gdx.utils.viewport.ScalingViewport;
import com.badlogic.gdx.utils.viewport.Viewport;

import com.riiablo.audio.Audio;
import com.riiablo.audio.MusicController;
import com.riiablo.audio.MusicVolumeController;
import com.riiablo.audio.SoundVolumeController;
import com.riiablo.audio.VolumeControlledMusicLoader;
import com.riiablo.audio.VolumeControlledSoundLoader;
import com.riiablo.codec.COF;
import com.riiablo.codec.D2;
import com.riiablo.codec.DC6;
import com.riiablo.codec.DCC;
import com.riiablo.codec.FontTBL;
import com.riiablo.codec.Index;
import com.riiablo.codec.Palette;
import com.riiablo.codec.StringTBLs;
import com.riiablo.console.RenderedConsole;
import com.riiablo.cvar.Cvar;
import com.riiablo.cvar.CvarStateAdapter;
import com.riiablo.graphics.PaletteIndexedBatch;
import com.riiablo.loader.BitmapFontLoader;
import com.riiablo.loader.COFLoader;
import com.riiablo.loader.DC6Loader;
import com.riiablo.loader.DCCLoader;
import com.riiablo.loader.IndexLoader;
import com.riiablo.loader.PaletteLoader;
import com.riiablo.logger.AsyncOutputStreamAppender;
import com.riiablo.logger.Level;
import com.riiablo.logger.LogManager;
import com.riiablo.logger.LoggerRegistry;
import com.riiablo.map.DS1;
import com.riiablo.map.DS1Loader;
import com.riiablo.map.DT1;
import com.riiablo.map.DT1Loader;
import com.riiablo.mpq.MPQFileHandleResolver;
import com.riiablo.save.CharData;
import com.riiablo.save.D2SReader;
import com.riiablo.screen.AudioUnpackerScreen;
import com.riiablo.screen.CreateCharacterScreen;
import com.riiablo.screen.OffscreenCampScreen;
import com.riiablo.screen.SplashScreen;
import com.riiablo.util.Disposal;

public class Client extends Game {
  private static final String TAG = "Client";

  private static final boolean DEBUG_AUDIO_UNPACKER = !true;
  private static final boolean DEBUG_VIEWPORTS = !true;

  private final Matrix4 BATCH_RESET = new Matrix4();

  private int viewportHeight;
  private float width, height;

  private final Array<Screen> screens = new Array<>(16);
  private final SnapshotArray<ScreenBoundsListener> screenBoundsListeners = new SnapshotArray<>(ScreenBoundsListener.class);
  private final Array<Runnable> cvarUnbinders = new Array<>();
  private boolean disposed;
  private boolean shutdownRequested;
  private boolean retiringScreens;
  private int screenChangeDepth;
  private long screenChangeVersion;
  private PrintStream originalOut;
  private PrintStream originalErr;

  private FileHandle            home;
  private FileHandle            saves;
  private Viewport              viewport;
  private Viewport              defaultViewport;
  private ScalingViewport       scalingViewport;
  private ExtendViewport        extendViewport;
  private PaletteIndexedBatch   batch;
  private ShaderProgram         shader;
  private ShapeRenderer         shapes;
  private MPQFileHandleResolver mpqs;
  private AssetManager          assets;
  private InputProcessor        input;
  private RenderedConsole       console;
  private GdxCommandManager     commands;
  private GdxCvarManager        cvars;
  private GdxKeyMapper          keys;
  private I18NBundle            bundle;
  private StringTBLs            string;
  private Colors                colors;
  private Palettes              palettes;
  private Colormaps             colormaps;
  private Fonts                 fonts;
  private Files                 files;
  private COFs                  cofs;
  private Textures              textures;
  private Audio                 audio;
  private MusicController       music;
  private Cursor                cursor;
  private CharData              charData;
  private D2                    anim;
  private Metrics               metrics;
  private GdxLoggerManager      logs;
  private AsyncOutputStreamAppender asyncAppender;

  private boolean forceWindowed;
  private boolean forceDrawFps;
  private byte    drawFpsMethod;
  public static final byte FPS_NONE        = 0;
  public static final byte FPS_TOPLEFT     = 1;
  public static final byte FPS_TOPRIGHT    = 2;
  public static final byte FPS_BOTTOMLEFT  = 3;
  public static final byte FPS_BOTTOMRIGHT = 4;
  public static final byte FPS_MAX         = FPS_BOTTOMRIGHT;

  private final GlyphLayout fps = new GlyphLayout();

  private String realm;

  private static final Color glClearColor;
  static {
    // TODO: This needs to be updated if some shader settings change to match the "new" black
    final float color = 10 / 255f;//0.025f;
    glClearColor = new Color(color, color, color, 1f);
  }

  private Documents documents;
  public void setDocuments(Documents documents) { this.documents = documents; }
  public Documents documents() { return documents; }

  public Client(FileHandle home) {
    this(home, Riiablo.DESKTOP_VIEWPORT_HEIGHT);
  }

  public Client(FileHandle home, int viewportHeight) {
    this(home, home.child("Save"), viewportHeight);
  }

  public Client(FileHandle home, FileHandle saves, int viewportHeight) {
    this.home = home;
    this.saves = saves;
    this.viewportHeight = viewportHeight;
  }

  public float width() {
    return width;
  }

  public float height() {
    return height;
  }

  public boolean isWindowedForced() {
    return forceWindowed;
  }

  public void setWindowedForced(boolean b) {
    forceWindowed = b;
  }

  public boolean isDrawFPSForced() {
    return forceDrawFps;
  }

  public void setDrawFPSForced(boolean b) {
    forceDrawFps = b;
  }

  public String getRealm() {
    return realm;
  }

  public void setRealm(String realm) {
    if (!this.realm.equalsIgnoreCase(realm)) {
      Cvars.Client.Realm.setString(realm);
    }
  }

  private String screenToString(Screen screen) {
    return screen != null ? screen.getClass().getSimpleName() : null;
  }

  @Override
  public void setScreen(Screen screen) {
    requireNavigation();
    requireUnstacked(screen);
    changeScreen(screen, false, false);
  }

  public void pushScreen(Screen screen) {
    requireNavigation();
    requireUnstacked(screen);
    changeScreen(screen, true, false);
  }

  public void popScreen() {
    requireNavigation();
    if (screens.isEmpty()) throw new IllegalStateException("Screen stack is empty");
    changeScreen(screens.pop(), false, false);
  }

  public void clearAndSet(Screen screen) {
    requireNavigation();
    changeScreen(screen, false, true);
  }

  private void requireNavigation() {
    requireOpen();
    if (retiringScreens) throw new IllegalStateException("Cannot navigate from screen hide/dispose");
  }

  private void requireUnstacked(Screen next) {
    if (next != null && screens.contains(next, true)) {
      throw new IllegalArgumentException("Screen is already stacked; use popScreen or clearAndSet");
    }
  }

  private void changeScreen(Screen next, boolean preservePrevious, boolean clearStack) {
    final Screen previous = screen;
    final boolean changed = previous != next;
    if (!changed && !clearStack) return;
    final long version = changed ? ++screenChangeVersion : screenChangeVersion;
    final Array<Screen> closing = new Array<>();
    final IdentityHashMap<Screen, Boolean> seen = new IdentityHashMap<>();
    if (changed && previous != null && !preservePrevious) {
      closing.add(previous);
      seen.put(previous, true);
    }
    if (clearStack) {
      for (int i = screens.size - 1; i >= 0; i--) {
        Screen stacked = screens.get(i);
        if (stacked != null && stacked != next && seen.put(stacked, true) == null) closing.add(stacked);
      }
      screens.clear();
    } else if (changed && preservePrevious && previous != null) {
      screens.add(previous);
    }

    screenChangeDepth++;
    try (Disposal cleanup = new Disposal()) {
      try {
        // Remove ownership before callbacks. Only show/resize may navigate again.
        if (changed) screen = null;
        retiringScreens = true;
        try {
          if (changed && input != null && previous instanceof com.badlogic.gdx.InputProcessor) {
            cleanup.run(() -> input.removeProcessor((com.badlogic.gdx.InputProcessor) previous));
          }
          if (changed && previous != null) cleanup.run(previous::hide);
          for (Screen retiring : closing) cleanup.run(retiring::dispose);
          if (shutdownRequested && changed && next != null) {
            // This target has never been shown: release its constructor ownership only.
            cleanup.run(next::dispose);
          }
        } finally {
          retiringScreens = false;
        }
        if (changed && !shutdownRequested) {
          screen = next;
          cleanup.run(() -> {
            Gdx.app.debug(TAG, "Scene change: " + screenToString(previous) + " -> " + screenToString(next));
            if (next == null) return;
            next.show();
            // show/resize may synchronously push a loader or replace this screen.
            if (screenChangeVersion != version || shutdownRequested) return;
            next.resize(Gdx.graphics.getWidth(), Gdx.graphics.getHeight());
            if (screenChangeVersion == version && !shutdownRequested && input != null
                && next instanceof com.badlogic.gdx.InputProcessor) {
              input.addProcessor((com.badlogic.gdx.InputProcessor) next);
            }
          });
        }
      } finally {
        screenChangeDepth--;
        if (screenChangeDepth == 0 && shutdownRequested) cleanup.run(this::dispose);
      }
    }
  }

  @Override
  public void create() {
    requireOpen();
    Riiablo.client = this;
    Gdx.app.setLogLevel(Application.LOG_DEBUG);

    final LoggerRegistry registry = LogManager.getRegistry();
    // 设置根日志级别为 OFF，屏蔽所有日志
    registry.setLevel(LoggerRegistry.ROOT, Level.OFF, true);
    
    // 只保留地图拼接相关的日志
    registry.setLevel("com.riiablo.map", Level.DEBUG, true);

    Riiablo.logs = logs = new GdxLoggerManager(registry);
    logs.loadAll();

    // This is needed so that home is in a platform-dependent handle
    Riiablo.home = home = Gdx.files.absolute(home.path());
    Riiablo.saves = saves = Gdx.files.absolute(saves.path());

    createConsoleOutput();
    try {
      System.setOut(console.out);
      System.setErr(console.out);
      asyncAppender = new AsyncOutputStreamAppender(System.out);
      registry.setRootAppender(asyncAppender);
    } catch (SecurityException e) {
      console.out.println("stdout could not be redirected to console: " + e.getMessage());
      throw new GdxRuntimeException("Unable to bind console out.", e);
    } finally {
      console.setVisible(false);
      console.addProcessor(CommandProcessor.INSTANCE);
      console.addSuggestionProvider(CommandProcessor.INSTANCE);
      Calendar calendar = Calendar.getInstance();
      DateFormat format = DateFormat.getDateTimeInstance();
      console.out.println(format.format(calendar.getTime()));
      console.out.println(RiiabloVersion.VERSION + " - " + RiiabloVersion.BUILD_DATE);
      console.out.println(home.path());
      console.out.println(saves.path());
      console.out.println("[D2_RESOURCE_PROFILE] declared="
          + System.getProperty("riiablo.d2-version", "unspecified"));
    }

    if (!home.exists() || !home.child("d2data.mpq").exists()) {
      throw new GdxRuntimeException("home does not refer to a valid D2 installation. Copy MPQs to " + home);
    }

    if (!saves.exists()) {
      throw new GdxRuntimeException("saves folder does not exist. Copy saves to " + saves);
    }

    // Cvars must be loaded before language resources and fonts. Client.UI_Language
    // intentionally defaults to empty so the system locale remains the fallback.
    Riiablo.cvars = cvars = new GdxCvarManager();
    Collection<Throwable> throwables = Cvars.addTo(cvars);
    for (Throwable t : throwables) {
      Gdx.app.error(TAG, t.getMessage(), t);
    }

    Riiablo.mpqs = mpqs = new MPQFileHandleResolver();
    String commandLineLanguage = System.getProperty("riiablo.language");
    String configuredLanguage = Cvars.Client.UILanguage.get();
    D2Language language = D2Language.resolve(
        commandLineLanguage, configuredLanguage, Locale.getDefault());
    String languageSource = commandLineLanguage != null && !commandLineLanguage.trim().isEmpty()
        ? "command line"
        : configuredLanguage != null && !configuredLanguage.trim().isEmpty()
            ? "Client.UI_Language"
            : "system locale";
    Gdx.app.log(TAG, "Language source: " + languageSource);
    if (language == D2Language.CHINESE
        && (!mpqs.contains("data\\local\\lng\\chi\\string.tbl")
            || !mpqs.contains("data\\local\\font\\chi\\font16.tbl"))) {
      Gdx.app.error(TAG, "Chinese resources are incomplete; falling back to English");
      language = D2Language.ENGLISH;
    }
    Riiablo.language = language;
    Gdx.app.log(TAG, "Language: " + language + " (" + language.resourceCode + ")");
    Riiablo.string = string = new StringTBLs(mpqs, language);

    Riiablo.assets = assets = new AssetManager();
    Texture.setAssetManager(assets);
    console.create();

    FileHandleResolver soundResolver = Gdx.app.getType() == Application.ApplicationType.Android
        ? new HomeFileHandleResolver(home)
        : mpqs;
    assets.setLoader(Sound.class, new VolumeControlledSoundLoader(soundResolver, new SoundVolumeController()));
    assets.setLoader(Music.class, new VolumeControlledMusicLoader(soundResolver, new MusicVolumeController()));
    assets.setLoader(DC6.class, new DC6Loader(mpqs));
    assets.setLoader(DCC.class, new DCCLoader(mpqs));
    assets.setLoader(Palette.class, new PaletteLoader(mpqs));
    assets.setLoader(Index.class, new IndexLoader(mpqs));
    assets.setLoader(FontTBL.BitmapFont.class, new BitmapFontLoader(mpqs));
    assets.setLoader(DT1.class, new DT1Loader(mpqs));
    assets.setLoader(DS1.class, new DS1Loader(mpqs));
    assets.setLoader(COF.class, new COFLoader(mpqs));

    Riiablo.palettes = palettes = new Palettes(assets);
    Riiablo.colormaps = colormaps = new Colormaps(assets);
    Riiablo.fonts = fonts = new Fonts(assets, language);
    Riiablo.files = files = new Files(assets);
    Riiablo.cofs = cofs = new COFs(assets);
    Riiablo.audio = audio = new Audio(assets);
    Riiablo.music = music = new MusicController(assets);

    Riiablo.colors = colors = new Colors();
    Riiablo.bundle = bundle = I18NBundle.createBundle(
        Gdx.files.internal("lang/Client"), language.locale);
    Riiablo.textures = textures = new Textures();
    Riiablo.cursor = cursor = new Cursor(assets);
    Riiablo.charData = charData = CharData.obtain();
    Riiablo.anim = anim = D2.loadFromFile(mpqs.resolve("data\\global\\eanimdata.d2"));
    Riiablo.metrics = metrics = new Metrics();

    Riiablo.commands = commands = new GdxCommandManager();
    throwables = Commands.addTo(commands);
    for (Throwable t : throwables) {
      Gdx.app.error(TAG, t.getMessage(), t);
    }

    String offscreenHackMap = System.getProperty("riiablo.offscreen-hackmap");
    if (offscreenHackMap != null) {
      Cvars.Client.Automap.HackMap.set(Boolean.valueOf(offscreenHackMap));
    }

    Riiablo.keys = keys = new GdxKeyMapper();
    throwables = Keys.addTo(keys);
    for (Throwable t : throwables) {
      Gdx.app.error(TAG, t.getMessage(), t);
    }

    colors.load();

    Riiablo.input = input = new InputProcessor() {{
      addProcessor(console);
      addProcessor(keys.newInputProcessor());
    }};
    Gdx.input.setInputProcessor(input);
    Gdx.input.setCatchKey(Input.Keys.BACK, true);
    Gdx.input.setCatchKey(Input.Keys.MENU, true);

    Riiablo.scalingViewport = scalingViewport = new ScalingViewport(Scaling.fillY, (float) Gdx.graphics.getWidth() / (float) Gdx.graphics.getHeight() * viewportHeight, viewportHeight);
    Riiablo.extendViewport = extendViewport = new ExtendViewport(Riiablo.DESKTOP_VIEWPORT_MIN_WIDTH, Riiablo.DESKTOP_VIEWPORT_HEIGHT, 0, Riiablo.DESKTOP_VIEWPORT_HEIGHT);
    Riiablo.defaultViewport = defaultViewport = viewportHeight < Riiablo.DESKTOP_VIEWPORT_HEIGHT ? scalingViewport : extendViewport;
    Riiablo.viewport = viewport = defaultViewport;
    ShaderProgram.pedantic = false;
    Riiablo.shader = shader = new ShaderProgram(
        Gdx.files.internal("shaders/indexpalette3.vert"),
        Gdx.files.internal("shaders/indexpalette3.frag"));
    Riiablo.batch = batch = new PaletteIndexedBatch(1024, shader); // TODO: adjust this as needed
    Riiablo.shapes = shapes = new ShapeRenderer();

    bindCvars();

    if (Boolean.getBoolean("riiablo.offscreen-barbarian-whirlwind")) {
      setScreen(new com.riiablo.screen.OffscreenLeapAnimationScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests/barbarian-whirlwind"), false,
          com.riiablo.engine.server.skill.SkillId.WHIRLWIND));
    } else if (Boolean.getBoolean("riiablo.offscreen-paladin-fist-of-heavens")) {
      setScreen(new com.riiablo.screen.OffscreenLeapAnimationScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests/paladin-fist-of-heavens"), false,
          com.riiablo.engine.server.skill.SkillId.FIST_OF_THE_HEAVENS));
    } else if (Boolean.getBoolean("riiablo.offscreen-paladin-blessed-hammer")) {
      setScreen(new com.riiablo.screen.OffscreenLeapAnimationScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests/paladin-blessed-hammer"), false,
          com.riiablo.engine.server.skill.SkillId.BLESSED_HAMMER));
    } else if (Boolean.getBoolean("riiablo.offscreen-paladin-holy-bolt")) {
      setScreen(new com.riiablo.screen.OffscreenLeapAnimationScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests/paladin-holy-bolt"), false,
          com.riiablo.engine.server.skill.SkillId.HOLY_BOLT));
    } else if (Boolean.getBoolean("riiablo.offscreen-paladin-holy-shield")) {
      setScreen(new com.riiablo.screen.OffscreenLeapAnimationScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests/paladin-holy-shield"), false,
          com.riiablo.engine.server.skill.SkillId.HOLY_SHIELD));
    } else if (Boolean.getBoolean("riiablo.offscreen-paladin-conversion")) {
      setScreen(new com.riiablo.screen.OffscreenLeapAnimationScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests/paladin-conversion"), false,
          com.riiablo.engine.server.skill.SkillId.CONVERSION));
    } else if (Boolean.getBoolean("riiablo.offscreen-paladin-vengeance")) {
      setScreen(new com.riiablo.screen.OffscreenLeapAnimationScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests/paladin-vengeance"), false,
          com.riiablo.engine.server.skill.SkillId.VENGEANCE));
    } else if (Boolean.getBoolean("riiablo.offscreen-paladin-sacrifice")) {
      setScreen(new com.riiablo.screen.OffscreenLeapAnimationScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests/paladin-sacrifice"), false,
          com.riiablo.engine.server.skill.SkillId.SACRIFICE));
    } else if (Boolean.getBoolean("riiablo.offscreen-paladin-zeal")) {
      setScreen(new com.riiablo.screen.OffscreenLeapAnimationScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests/paladin-zeal"), false,
          com.riiablo.engine.server.skill.SkillId.ZEAL));
    } else if (Boolean.getBoolean("riiablo.offscreen-paladin-smite")) {
      setScreen(new com.riiablo.screen.OffscreenLeapAnimationScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests/paladin-smite"), false,
          com.riiablo.engine.server.skill.SkillId.SMITE));
    } else if (Boolean.getBoolean("riiablo.offscreen-paladin-charge")) {
      setScreen(new com.riiablo.screen.OffscreenLeapAnimationScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests/paladin-charge"), false,
          com.riiablo.engine.server.skill.SkillId.CHARGE));
    } else if (Boolean.getBoolean("riiablo.offscreen-barbarian-frenzy")) {
      setScreen(new com.riiablo.screen.OffscreenLeapAnimationScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests/barbarian-frenzy"), false,
          com.riiablo.engine.server.skill.SkillId.FRENZY));
    } else if (Boolean.getBoolean("riiablo.offscreen-barbarian-double-throw")) {
      setScreen(new com.riiablo.screen.OffscreenLeapAnimationScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests/barbarian-double-throw"), false,
          com.riiablo.engine.server.skill.SkillId.DOUBLE_THROW));
    } else if (Boolean.getBoolean("riiablo.offscreen-barbarian-double-swing")) {
      setScreen(new com.riiablo.screen.OffscreenLeapAnimationScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests/barbarian-double-swing"), false,
          com.riiablo.engine.server.skill.SkillId.DOUBLE_SWING));
    } else if (Boolean.getBoolean("riiablo.offscreen-barbarian-berserk")) {
      setScreen(new com.riiablo.screen.OffscreenLeapAnimationScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests/barbarian-berserk"), false,
          com.riiablo.engine.server.skill.SkillId.BERSERK));
    } else if (Boolean.getBoolean("riiablo.offscreen-barbarian-concentrate")) {
      setScreen(new com.riiablo.screen.OffscreenLeapAnimationScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests/barbarian-concentrate"), false,
          com.riiablo.engine.server.skill.SkillId.CONCENTRATE));
    } else if (Boolean.getBoolean("riiablo.offscreen-barbarian-stun")) {
      setScreen(new com.riiablo.screen.OffscreenLeapAnimationScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests/barbarian-stun"), false,
          com.riiablo.engine.server.skill.SkillId.STUN));
    } else if (Boolean.getBoolean("riiablo.offscreen-barbarian-bash")) {
      setScreen(new com.riiablo.screen.OffscreenLeapAnimationScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests/barbarian-bash"), false,
          com.riiablo.engine.server.skill.SkillId.BASH));
    } else if (Boolean.getBoolean("riiablo.offscreen-barbarian-find-item")) {
      setScreen(new com.riiablo.screen.OffscreenLeapAnimationScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests/barbarian-find-item"), false,
          com.riiablo.engine.server.skill.SkillId.FIND_ITEM));
    } else if (Boolean.getBoolean("riiablo.offscreen-barbarian-find-potion")) {
      setScreen(new com.riiablo.screen.OffscreenLeapAnimationScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests/barbarian-find-potion"), false,
          com.riiablo.engine.server.skill.SkillId.FIND_POTION));
    } else if (Boolean.getBoolean("riiablo.offscreen-barbarian-grim-ward")) {
      setScreen(new com.riiablo.screen.OffscreenLeapAnimationScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests/barbarian-grim-ward"), false,
          com.riiablo.engine.server.skill.SkillId.GRIM_WARD));
    } else if (Boolean.getBoolean("riiablo.offscreen-barbarian-howl")) {
      setScreen(new com.riiablo.screen.OffscreenLeapAnimationScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests/barbarian-howl"), false,
          com.riiablo.engine.server.skill.SkillId.HOWL));
    } else if (Boolean.getBoolean("riiablo.offscreen-barbarian-war-cry")) {
      setScreen(new com.riiablo.screen.OffscreenLeapAnimationScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests/barbarian-war-cry"), false,
          com.riiablo.engine.server.skill.SkillId.WAR_CRY));
    } else if (Boolean.getBoolean("riiablo.offscreen-barbarian-battle-cry")) {
      setScreen(new com.riiablo.screen.OffscreenLeapAnimationScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests/barbarian-battle-cry"), false,
          com.riiablo.engine.server.skill.SkillId.BATTLE_CRY));
    } else if (Boolean.getBoolean("riiablo.offscreen-barbarian-taunt")) {
      setScreen(new com.riiablo.screen.OffscreenLeapAnimationScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests/barbarian-taunt"), false,
          com.riiablo.engine.server.skill.SkillId.TAUNT));
    } else if (Boolean.getBoolean("riiablo.offscreen-barbarian-buffs")) {
      setScreen(new com.riiablo.screen.OffscreenLeapAnimationScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests/barbarian-buffs"), true));
    } else if (Boolean.getBoolean("riiablo.offscreen-leap-animation")) {
      setScreen(new com.riiablo.screen.OffscreenLeapAnimationScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests/leap-animation")));
    } else if (Boolean.getBoolean("riiablo.offscreen-whirlwind-animation")) {
      setScreen(new com.riiablo.screen.OffscreenWhirlwindAnimationScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests/whirlwind-animation")));
    } else if (Boolean.getBoolean("riiablo.offscreen-block-render")) {
      setScreen(new com.riiablo.screen.OffscreenBlockRenderScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests/block")));
    } else if (Boolean.getBoolean("riiablo.offscreen-menu-lifecycle")) {
      setScreen(new com.riiablo.screen.OffscreenMenuLifecycleScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests/menu-lifecycle")));
    } else if (Boolean.getBoolean("riiablo.offscreen-hire-mercenaries")) {
      setScreen(new com.riiablo.screen.OffscreenHireMercenaryScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests/hire-mercenaries")));
    } else if (Boolean.getBoolean("riiablo.offscreen-font-baseline")) {
      setScreen(new com.riiablo.screen.OffscreenFontBaselineScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests/font-baseline")));
    } else if (Boolean.getBoolean("riiablo.offscreen-render")) {
      setScreen(new com.riiablo.screen.OffscreenRenderScreen(
          System.getProperty("riiablo.offscreen-output", "build/visual-tests")));
    } else if (Boolean.getBoolean("riiablo.offscreen-camp")) {
      if (Boolean.getBoolean("riiablo.offscreen-dialog-resources")) {
        setScreen(new com.riiablo.screen.OffscreenDialogResourceScreen(
            System.getProperty("riiablo.offscreen-output", "build/visual-tests")));
        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST);
        return;
      }
      if (Boolean.getBoolean("riiablo.offscreen-shrine-audit")) {
        setScreen(new com.riiablo.screen.OffscreenShrineAuditScreen(
            System.getProperty("riiablo.offscreen-output", "build/visual-tests")));
        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST);
        return;
      }
      String requestedCharacter = System.getProperty("riiablo.offscreen-character", "").trim();
      CharData smokeCharacter;
      if (!requestedCharacter.isEmpty()) {
        FileHandle d2s = saves.child(requestedCharacter + ".d2s");
        if (!d2s.exists()) {
          throw new IllegalStateException("Offscreen character save not found: " + d2s.path());
        }
        // The current full-body reader still expects the expansion mercenary
        // trailer, which classic 1.10f saves omit.  The Automap fixture only
        // needs header identity and map seed; initialize normal runtime stats
        // and inventory, then apply the original header values.
        com.riiablo.save.D2S header = D2SReader.INSTANCE.readD2S(d2s);
        smokeCharacter = charData.clear().set(Riiablo.NORMAL, false,
            header.name(), header.charClass());
        CreateCharacterScreen.initializeNewCharacter(smokeCharacter,
            CharacterClass.get(header.charClass()));
        smokeCharacter.flags = header.flags();
        smokeCharacter.level = header.level();
        smokeCharacter.mapSeed = header.mapSeed();
        Gdx.app.log(TAG, "[OFFSCREEN_CHARACTER] loaded=" + requestedCharacter
            + " expansion=" + smokeCharacter.isExpansion()
            + " mapSeed=" + smokeCharacter.mapSeed);
      } else {
        smokeCharacter = charData.clear().set(
            Riiablo.NORMAL, false, "CampSmoke", (byte) CharacterClass.AMAZON.id);
        CreateCharacterScreen.initializeNewCharacter(smokeCharacter, CharacterClass.AMAZON);
        // Keep the map deterministic for the synthetic smoke fixture.
        smokeCharacter.mapSeed = 0x110FCA4D;
      }
      Riiablo.charData = charData = smokeCharacter;
      int offscreenLevel = Integer.getInteger("riiablo.offscreen-level", -1);
      boolean offscreenWarpGraph = Boolean.getBoolean("riiablo.offscreen-warp-graph");
      boolean offscreenContinuity = Boolean.getBoolean("riiablo.offscreen-continuity");
      boolean offscreenWarpCollision = Boolean.getBoolean("riiablo.offscreen-warp-collision");
      Gdx.app.log(TAG, "[OFFSCREEN_FLAGS] warpGraph=" + offscreenWarpGraph
          + " continuity=" + offscreenContinuity + " warpCollision=" + offscreenWarpCollision);
      if (Boolean.getBoolean("riiablo.offscreen-session-lifecycle")) {
        setScreen(new com.riiablo.screen.OffscreenSessionLifecycleScreen(smokeCharacter,
            System.getProperty("riiablo.offscreen-output", "build/visual-tests")));
      } else setScreen(new OffscreenCampScreen(smokeCharacter,
          System.getProperty("riiablo.offscreen-output", "build/visual-tests"),
          offscreenLevel, offscreenWarpGraph, offscreenContinuity, offscreenWarpCollision));
    } else if ((Gdx.app.getType() == Application.ApplicationType.Android && !home.child("data").exists()) || DEBUG_AUDIO_UNPACKER) {
      setScreen(new AudioUnpackerScreen());
    } else {
      setScreen(new SplashScreen());
    }

    Gdx.gl.glDisable(GL20.GL_DEPTH_TEST);
  }

  private void createConsoleOutput() {
    originalOut = System.out;
    originalErr = System.err;
    // Console owns its wrapper, not the application's original stdout.
    Riiablo.console = console = RenderedConsole.wrap(new CloseShieldOutputStream(originalOut));
  }

  private <T> void bindCvar(Cvar<T> cvar, Cvar.StateListener<T> listener) {
    // Register removal before add's synchronous initialization callback.
    cvarUnbinders.add(() -> cvar.removeStateListener(listener));
    cvar.addStateListener(listener);
  }

  private void bindCvars() {
    bindCvar(Cvars.Client.Display.ShowFPS, new CvarStateAdapter<Byte>() {
      @Override
      public void onChanged(Cvar<Byte> cvar, Byte from, Byte to) {
        drawFpsMethod = to;
      }
    });

    bindCvar(Cvars.Client.Display.Gamma, new CvarStateAdapter<Float>() {
      @Override
      public void onChanged(Cvar<Float> cvar, Float from, Float to) {
        batch.setGamma(to);
      }
    });

    bindCvar(Cvars.Client.Display.VSync, new CvarStateAdapter<Boolean>() {
      @Override
      public void onChanged(Cvar<Boolean> cvar, Boolean from, Boolean to) {
        Gdx.graphics.setVSync(to);
      }
    });

    bindCvar(Cvars.Client.Realm, new CvarStateAdapter<String>() {
      @Override
      public void onChanged(Cvar<String> cvar, String from, String to) {
        realm = to;
      }
    });
  }

  @Override
  public void resize(int width, int height) {
    if (disposed || shutdownRequested) return;
    this.width  = width;
    this.height = height;
    BATCH_RESET.setToOrtho2D(0, 0, width, height);
    console.resize(width, height);
    //viewport.update(width, height, true);
    if (Gdx.app.getType() == Application.ApplicationType.Android && width > 0 && height > 0)
      scalingViewport.setWorldSize((float) width / height * viewportHeight, viewportHeight);
    scalingViewport.update(width, height, true);
    extendViewport.update(width, height, true);
    super.resize(width, height);
    Gdx.app.debug(TAG, viewport + "; " + width + "x" + height + "; " + viewport.getWorldWidth() + "x" + viewport.getWorldHeight());
  }

  @Override
  public void render() {
    if (disposed || shutdownRequested) return;
    Gdx.gl.glClearColor(glClearColor.r, glClearColor.g, glClearColor.b, glClearColor.a);
    Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT);

    audio.update(Gdx.graphics.getDeltaTime());

    Camera camera = viewport.getCamera();
    camera.update();
    batch.setProjectionMatrix(camera.combined);
    shapes.setProjectionMatrix(camera.combined);

    if (DEBUG_VIEWPORTS) {
      shapes.begin(ShapeRenderer.ShapeType.Filled);
      shapes.setColor(Color.DARK_GRAY);
      shapes.rect(0, 0, 854, 480);
      shapes.setColor(Color.GRAY);
      shapes.rect(0, 0, 640, 480);
      shapes.setColor(Color.BLUE);
      shapes.rect(0, 0, 840, 360);
      shapes.setColor(Color.RED);
      shapes.rect(0, 0, 720, 360);
      shapes.setColor(Color.LIGHT_GRAY);
      shapes.rect(0, 0, 640, 360);
      shapes.setColor(Color.WHITE);
      shapes.rect(0, 0, 100, 100);
      shapes.setColor(Color.GREEN);
      shapes.rect(0, 0, 2, viewport.getWorldHeight());
      shapes.rect(0, viewport.getWorldHeight() - 2, viewport.getWorldWidth(), viewport.getWorldHeight());
      shapes.rect(viewport.getWorldWidth() - 2, 0, 2, viewport.getWorldHeight());
      shapes.rect(0, 0, viewport.getWorldWidth(), 2);
      shapes.end();
    }

    super.render();
    if (disposed || shutdownRequested) return;
    cursor.act(Gdx.graphics.getDeltaTime());
    cursor.render(batch);

    Batch b = batch;
    b.setProjectionMatrix(BATCH_RESET);
    b.begin(); {
      batch.setShader(null);
      if (!Riiablo.assets.update(8)) { // TODO: (1 / 60f) - delta  --  remainder of frame time
        drawLoading(b);
      }

      if (drawFpsMethod > 0 || forceDrawFps) {
        drawFps(b);
      }

      console.render(b);
    } b.end();
  }

  private void drawLoading(Batch b) {
    BitmapFont font = console.getFont();
    if (font == null) return;
    GlyphLayout ellipsis = new GlyphLayout(font, "Loading... " + (int) (Riiablo.assets.getProgress() * 100) + "%");
    font.draw(b, ellipsis, 0, ellipsis.height);
  }

  private void drawFps(Batch b) {
    BitmapFont font = console.getFont();
    if (font == null) return;

    StringBuilder builder = new StringBuilder(64);
    builder
                     .append(String.format("%d FPS", Gdx.graphics.getFramesPerSecond()))
        .append('\n').append(String.format("MEM:  %d / %d MB", Gdx.app.getJavaHeap() / (1 << 20), Runtime.getRuntime().totalMemory() / (1 << 20)))
        .append('\n').append(String.format("Ping: %3d ms", Riiablo.metrics.ping))
        .append('\n').append(String.format("RTT:  %3d ms", Riiablo.metrics.rtt))
        .append('\n').append(String.format("CPU:  %2.1f ms", Riiablo.metrics.cpu))
        .append('\n').append(String.format("GPU:  %2.1f ms", Riiablo.metrics.gpu))
        ;
    fps.setText(font, builder.toString());
    int drawFpsMethod = this.drawFpsMethod;
    if (forceDrawFps && drawFpsMethod == FPS_NONE) {
      drawFpsMethod = FPS_TOPLEFT;
    }

    float x, y;
    switch (drawFpsMethod) {
      case FPS_TOPLEFT:
        x = 2;
        y = Riiablo.viewport.getScreenHeight() - 2;
        break;
      case FPS_TOPRIGHT:
        x = Riiablo.viewport.getScreenWidth() - fps.width;
        y = viewportHeight - 2;
        break;
      case FPS_BOTTOMLEFT:
        x = 2;
        y = fps.height;
        break;
      case FPS_BOTTOMRIGHT:
        x = Riiablo.viewport.getScreenWidth() - fps.width;
        y = fps.height;
        break;
      default:
        Gdx.app.error(TAG, "Invalid draw fps method: " + drawFpsMethod);
        return;
    }

    font.draw(b, fps, x, y);
  }

  @Override
  public void pause() {
    if (disposed || shutdownRequested) return;
    audio.pauseForBackground();
    music.pauseForBackground();
    super.pause();
  }

  @Override
  public void resume() {
    if (disposed || shutdownRequested) return;
    Riiablo.client = this;
    Riiablo.logs = logs;
    Riiablo.home = home;
    Riiablo.saves = saves;
    Riiablo.viewport = viewport;
    Riiablo.defaultViewport = defaultViewport;
    Riiablo.scalingViewport = scalingViewport;
    Riiablo.extendViewport = extendViewport;
    Riiablo.batch = batch;
    Riiablo.shader = shader;
    Riiablo.shapes = shapes;
    Riiablo.mpqs = mpqs;
    Riiablo.assets = assets;
    Riiablo.input = input;
    Riiablo.console = console;
    Riiablo.commands = commands;
    Riiablo.cvars = cvars;
    Riiablo.keys = keys;
    Riiablo.bundle = bundle;
    Riiablo.string = string;
    Riiablo.colors = colors;
    Riiablo.palettes = palettes;
    Riiablo.colormaps = colormaps;
    Riiablo.fonts = fonts;
    Riiablo.files = files;
    Riiablo.cofs = cofs;
    Riiablo.textures = textures;
    Riiablo.audio = audio;
    Riiablo.music = music;
    Riiablo.cursor = cursor;
    Riiablo.charData = charData;
    Riiablo.anim = anim;
    Riiablo.metrics = metrics;
    audio.resumeFromBackground();
    music.resumeFromBackground();
    super.resume();
  }

  @Override
  public void dispose() {
    if (disposed) return;
    if (screenChangeDepth > 0) {
      // Finish all detached screen cleanup before destroying borrowed host resources.
      shutdownRequested = true;
      return;
    }
    disposed = true;
    Screen activeScreen = screen;
    Array<Screen> closing = new Array<>();
    IdentityHashMap<Screen, Boolean> seen = new IdentityHashMap<>();
    if (activeScreen != null) { closing.add(activeScreen); seen.put(activeScreen, true); }
    for (int i = screens.size - 1; i >= 0; i--) {
      Screen stacked = screens.get(i);
      if (stacked != null && seen.put(stacked, true) == null) closing.add(stacked);
    }
    // Detach ownership before callbacks. Shutdown cannot install another screen.
    screen = null;
    screens.clear();
    try (Disposal cleanup = new Disposal()) {
      if (activeScreen != null) cleanup.run(activeScreen::hide);
      for (Screen retiring : closing) {
        if (input != null && retiring instanceof com.badlogic.gdx.InputProcessor) {
          cleanup.run(() -> input.removeProcessor((com.badlogic.gdx.InputProcessor) retiring));
        }
        cleanup.run(retiring::dispose);
      }
      screenBoundsListeners.clear();
      for (Runnable unbind : cvarUnbinders.toArray(Runnable.class)) cleanup.run(unbind);
      cvarUnbinders.clear();
      cleanup.run(() -> {
        if (Gdx.input != null && Gdx.input.getInputProcessor() == input) Gdx.input.setInputProcessor(null);
      });
      cleanup.dispose(input);
      cleanup.run(() -> { if (music != null) music.stop(); });
      cleanup.run(() -> { if (logs != null) logs.saveAll(); });
      cleanup.run(() -> { if (cvars != null) reportSaveFailures(cvars.saveAll()); });
      cleanup.run(() -> { if (cvars != null) cvars.dispose(); });
      cleanup.run(() -> { if (keys != null) reportSaveFailures(keys.saveAll()); });
      cleanup.run(() -> { if (asyncAppender != null) asyncAppender.dispose(); });
      // All screens save/retire while their borrowed host resources are valid.
      cleanup.dispose(console);
      cleanup.dispose(shapes);
      cleanup.dispose(batch);
      cleanup.dispose(shader);
      cleanup.dispose(palettes);
      cleanup.dispose(colormaps);
      cleanup.dispose(textures);
      cleanup.dispose(assets);
      cleanup.run(() -> { if (console != null && System.out == console.out && originalOut != null) System.setOut(originalOut); });
      cleanup.run(() -> { if (console != null && System.err == console.out && originalErr != null) System.setErr(originalErr); });
      cleanup.run(() -> { if (console != null) console.out.flush(); });
      cleanup.run(() -> { if (console != null) console.out.close(); });
    } finally {
      clearAliases();
    }
  }

  private void requireOpen() {
    if (disposed || shutdownRequested) throw new IllegalStateException("Client is disposed or shutting down");
  }

  private void reportSaveFailures(Collection<Throwable> failures) {
    for (Throwable failure : failures) Gdx.app.error(TAG, failure.getMessage(), failure);
  }

  private void clearAliases() {
    if (Riiablo.client == this) Riiablo.client = null;
    if (Riiablo.home == home) Riiablo.home = null;
    if (Riiablo.saves == saves) Riiablo.saves = null;
    if (Riiablo.viewport == viewport) Riiablo.viewport = null;
    if (Riiablo.defaultViewport == defaultViewport) Riiablo.defaultViewport = null;
    if (Riiablo.scalingViewport == scalingViewport) Riiablo.scalingViewport = null;
    if (Riiablo.extendViewport == extendViewport) Riiablo.extendViewport = null;
    if (Riiablo.batch == batch) Riiablo.batch = null;
    if (Riiablo.shader == shader) Riiablo.shader = null;
    if (Riiablo.shapes == shapes) Riiablo.shapes = null;
    if (Riiablo.mpqs == mpqs) Riiablo.mpqs = null;
    if (Riiablo.assets == assets) Riiablo.assets = null;
    if (Riiablo.input == input) Riiablo.input = null;
    if (Riiablo.console == console) Riiablo.console = null;
    if (Riiablo.commands == commands) Riiablo.commands = null;
    if (Riiablo.cvars == cvars) Riiablo.cvars = null;
    if (Riiablo.keys == keys) Riiablo.keys = null;
    if (Riiablo.bundle == bundle) Riiablo.bundle = null;
    if (Riiablo.string == string) Riiablo.string = null;
    if (Riiablo.colors == colors) Riiablo.colors = null;
    if (Riiablo.palettes == palettes) Riiablo.palettes = null;
    if (Riiablo.colormaps == colormaps) Riiablo.colormaps = null;
    if (Riiablo.fonts == fonts) Riiablo.fonts = null;
    if (Riiablo.files == files) Riiablo.files = null;
    if (Riiablo.cofs == cofs) Riiablo.cofs = null;
    if (Riiablo.textures == textures) Riiablo.textures = null;
    if (Riiablo.audio == audio) Riiablo.audio = null;
    if (Riiablo.music == music) Riiablo.music = null;
    if (Riiablo.cursor == cursor) Riiablo.cursor = null;
    if (Riiablo.charData == charData) Riiablo.charData = null;
    if (Riiablo.anim == anim) Riiablo.anim = null;
    if (Riiablo.metrics == metrics) Riiablo.metrics = null;
    if (Riiablo.logs == logs) Riiablo.logs = null;
  }

  public static class InputProcessor extends InputMultiplexer implements Disposable {
    boolean vibration = false;
    private boolean disposed;
    private final Cvar.StateListener<Boolean> vibrationListener = new CvarStateAdapter<Boolean>() {
      @Override
      public void onChanged(Cvar<Boolean> cvar, Boolean from, Boolean to) {
        vibration = to;
      }
    };

    public InputProcessor() {
      Cvars.Client.Input.Vibration.addStateListener(vibrationListener);
    }

    @Override public void dispose() {
      if (disposed) return;
      disposed = true;
      Cvars.Client.Input.Vibration.removeStateListener(vibrationListener);
      clear();
    }

    public void vibrate(int millis) {
      if (vibration) Gdx.input.vibrate(millis);
    }

    public void vibrate(long[] pattern, int repeat) {
      if (vibration) Gdx.input.vibrate(pattern, repeat);
    }
  }

  // TODO: designed for camera bounds on android for soft keyboard updates, but will change to be
  //       camera world bounds later (i.e., to layout UI components on a TV without clipping edges)
  public void updateScreenBounds(int x, int y, int width, int height) {
    if (viewport == null) return;
    Vector2 coords = new Vector2(x, y);
    viewport.unproject(coords);
    /**
     * FIXME: Find out why inverse height is the correct one. Android passes in the height of the
     *        keyboard in screen space, which when unprojected should result in equivalent location
     *        in world space? Below works for my device, need to double check
     */
    coords.y = viewportHeight - coords.y;
    ScreenBoundsListener[] listeners = screenBoundsListeners.begin();
    for (ScreenBoundsListener l : listeners) {
      if (l != null) l.updateScreenBounds(coords.x, coords.y, width, height);
    }
    screenBoundsListeners.end();
  }

  public void addScreenBoundsListener(ScreenBoundsListener l) {
    screenBoundsListeners.add(l);
  }

  public void removeScreenBoundsListener(ScreenBoundsListener l) {
    screenBoundsListeners.removeValue(l, true);
  }

  public interface ScreenBoundsListener {
    void updateScreenBounds(float x, float y, float width, float height);
  }
}
