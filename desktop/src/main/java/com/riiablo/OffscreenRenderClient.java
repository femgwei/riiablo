package com.riiablo;

import com.badlogic.gdx.backends.lwjgl.LwjglApplication;
import com.badlogic.gdx.backends.lwjgl.LwjglApplicationConfiguration;
import com.badlogic.gdx.files.FileHandle;
import java.util.Locale;
import org.apache.commons.cli.CommandLine;
import org.apache.commons.cli.DefaultParser;
import org.apache.commons.cli.Option;
import org.apache.commons.cli.Options;

/** Starts the production Client with a 1x1 hidden context. */
public final class OffscreenRenderClient {
  private OffscreenRenderClient() {}

  public static void main(String[] args) throws Exception {
    Options options = new Options()
        .addOption(Option.builder("d").longOpt("d2").hasArg().required().build())
        .addOption(Option.builder("s").longOpt("saves").hasArg().required().build())
        .addOption(Option.builder("o").longOpt("output").hasArg().build())
        .addOption(Option.builder("m").longOpt("mode").hasArg().build())
        .addOption(Option.builder("l").longOpt("level").hasArg().build())
        .addOption(Option.builder().longOpt("width").hasArg().build())
        .addOption(Option.builder().longOpt("height").hasArg().build())
        .addOption(Option.builder().longOpt("warp-graph").hasArg(false).build())
        .addOption(Option.builder().longOpt("continuity").hasArg(false).build())
        .addOption(Option.builder().longOpt("warp-collision").hasArg(false).build())
        .addOption(Option.builder().longOpt("automap-native").hasArg(false).build())
        .addOption(Option.builder().longOpt("shrine-audit").hasArg(false).build())
        .addOption(Option.builder().longOpt("dialog-resources").hasArg(false).build())
        .addOption(Option.builder().longOpt("shrine-first-seed").hasArg().build())
        .addOption(Option.builder().longOpt("shrine-seed-count").hasArg().build())
        .addOption(Option.builder().longOpt("shrine-difficulty").hasArg().build())
        .addOption(Option.builder().longOpt("hackmap").hasArg(false).build())
        .addOption(Option.builder().longOpt("character").hasArg().build())
        .addOption(Option.builder().longOpt("schedule").hasArg().build())
        .addOption(Option.builder().longOpt("whirlwind-rewind").hasArg(false).build())
        .addOption(Option.builder().longOpt("automap-mode").hasArg().build())
        .addOption(Option.builder().longOpt("d2-version").hasArg().build());
    CommandLine command = new DefaultParser().parse(options, args);
    String output = command.getOptionValue("output", "build/visual-tests");
    String mode = command.getOptionValue("mode", "visual").toLowerCase(Locale.ROOT);
    if (!"visual".equals(mode) && !"camp".equals(mode)
        && !"object-audit".equals(mode) && !"shrine-audit".equals(mode)
        && !"dialog-resources".equals(mode) && !"font-baseline".equals(mode)
        && !"hire-mercenaries".equals(mode) && !"menus".equals(mode)
        && !"whirlwind-animation".equals(mode) && !"leap-animation".equals(mode)
        && !"barbarian-buffs".equals(mode) && !"barbarian-taunt".equals(mode)
        && !"barbarian-battle-cry".equals(mode) && !"barbarian-war-cry".equals(mode)
        && !"barbarian-howl".equals(mode) && !"barbarian-grim-ward".equals(mode)
        && !"barbarian-find-potion".equals(mode) && !"barbarian-find-item".equals(mode)
        && !"barbarian-bash".equals(mode) && !"barbarian-stun".equals(mode)
        && !"barbarian-concentrate".equals(mode) && !"barbarian-berserk".equals(mode)
        && !"barbarian-double-swing".equals(mode) && !"barbarian-double-throw".equals(mode)
        && !"barbarian-frenzy".equals(mode) && !"barbarian-whirlwind".equals(mode)
        && !"paladin-charge".equals(mode) && !"paladin-smite".equals(mode)
        && !"paladin-zeal".equals(mode) && !"paladin-sacrifice".equals(mode)
        && !"paladin-vengeance".equals(mode) && !"paladin-conversion".equals(mode)
        && !"paladin-holy-shield".equals(mode) && !"paladin-holy-bolt".equals(mode)
        && !"paladin-blessed-hammer".equals(mode) && !"paladin-fist-of-heavens".equals(mode)) {
      throw new IllegalArgumentException("Unsupported offscreen mode: " + mode);
    }
    FileHandle saves = new FileHandle(command.getOptionValue("saves"));
    saves.mkdirs();
    System.setProperty("riiablo.offscreen-render", Boolean.toString("visual".equals(mode)));
    System.setProperty("riiablo.offscreen-whirlwind-animation",
        Boolean.toString("whirlwind-animation".equals(mode)));
    System.setProperty("riiablo.offscreen-leap-animation", Boolean.toString("leap-animation".equals(mode)));
    System.setProperty("riiablo.offscreen-barbarian-buffs", Boolean.toString("barbarian-buffs".equals(mode)));
    System.setProperty("riiablo.offscreen-barbarian-taunt", Boolean.toString("barbarian-taunt".equals(mode)));
    System.setProperty("riiablo.offscreen-barbarian-battle-cry", Boolean.toString("barbarian-battle-cry".equals(mode)));
    System.setProperty("riiablo.offscreen-barbarian-war-cry", Boolean.toString("barbarian-war-cry".equals(mode)));
    System.setProperty("riiablo.offscreen-barbarian-howl", Boolean.toString("barbarian-howl".equals(mode)));
    System.setProperty("riiablo.offscreen-barbarian-grim-ward", Boolean.toString("barbarian-grim-ward".equals(mode)));
    System.setProperty("riiablo.offscreen-barbarian-find-potion", Boolean.toString("barbarian-find-potion".equals(mode)));
    System.setProperty("riiablo.offscreen-barbarian-find-item", Boolean.toString("barbarian-find-item".equals(mode)));
    System.setProperty("riiablo.offscreen-barbarian-bash", Boolean.toString("barbarian-bash".equals(mode)));
    System.setProperty("riiablo.offscreen-barbarian-stun", Boolean.toString("barbarian-stun".equals(mode)));
    System.setProperty("riiablo.offscreen-barbarian-concentrate", Boolean.toString("barbarian-concentrate".equals(mode)));
    System.setProperty("riiablo.offscreen-barbarian-berserk", Boolean.toString("barbarian-berserk".equals(mode)));
    System.setProperty("riiablo.offscreen-barbarian-double-swing",
        Boolean.toString("barbarian-double-swing".equals(mode)));
    System.setProperty("riiablo.offscreen-barbarian-double-throw",
        Boolean.toString("barbarian-double-throw".equals(mode)));
    System.setProperty("riiablo.offscreen-barbarian-frenzy", Boolean.toString("barbarian-frenzy".equals(mode)));
    System.setProperty("riiablo.offscreen-paladin-charge", Boolean.toString("paladin-charge".equals(mode)));
    System.setProperty("riiablo.offscreen-paladin-smite", Boolean.toString("paladin-smite".equals(mode)));
    System.setProperty("riiablo.offscreen-paladin-zeal", Boolean.toString("paladin-zeal".equals(mode)));
    System.setProperty("riiablo.offscreen-paladin-sacrifice", Boolean.toString("paladin-sacrifice".equals(mode)));
    System.setProperty("riiablo.offscreen-paladin-vengeance", Boolean.toString("paladin-vengeance".equals(mode)));
    System.setProperty("riiablo.offscreen-paladin-conversion", Boolean.toString("paladin-conversion".equals(mode)));
    System.setProperty("riiablo.offscreen-paladin-holy-shield", Boolean.toString("paladin-holy-shield".equals(mode)));
    System.setProperty("riiablo.offscreen-paladin-holy-bolt", Boolean.toString("paladin-holy-bolt".equals(mode)));
    System.setProperty("riiablo.offscreen-paladin-blessed-hammer", Boolean.toString("paladin-blessed-hammer".equals(mode)));
    System.setProperty("riiablo.offscreen-paladin-fist-of-heavens", Boolean.toString("paladin-fist-of-heavens".equals(mode)));
    System.setProperty("riiablo.offscreen-barbarian-whirlwind", Boolean.toString("barbarian-whirlwind".equals(mode)));
    System.setProperty("riiablo.offscreen-menu-lifecycle", Boolean.toString("menus".equals(mode)));
    System.setProperty("riiablo.offscreen-hire-mercenaries", Boolean.toString("hire-mercenaries".equals(mode)));
    System.setProperty("riiablo.offscreen-font-baseline",
        Boolean.toString("font-baseline".equals(mode)));
    System.setProperty("riiablo.font-baseline-raw",
        Boolean.toString("font-baseline".equals(mode)));
    System.setProperty("riiablo.offscreen-camp", Boolean.toString("camp".equals(mode)
        || "object-audit".equals(mode)
        || "shrine-audit".equals(mode)
        || "dialog-resources".equals(mode)));
    System.setProperty("riiablo.offscreen-dialog-resources",
        Boolean.toString(command.hasOption("dialog-resources") || "dialog-resources".equals(mode)));
    System.setProperty("riiablo.offscreen-output", output);
    if (command.hasOption("schedule")) {
      System.setProperty("riiablo.offscreen-schedule", command.getOptionValue("schedule"));
    }
    System.setProperty("riiablo.offscreen-whirlwind-rewind",
        Boolean.toString(command.hasOption("whirlwind-rewind")));
    System.setProperty("riiablo.offscreen-level",
        command.getOptionValue("level", "-1"));
    System.setProperty("riiablo.offscreen-warp-graph",
        Boolean.toString(command.hasOption("warp-graph")));
    System.setProperty("riiablo.offscreen-continuity",
        Boolean.toString(command.hasOption("continuity")));
    System.setProperty("riiablo.offscreen-warp-collision",
        Boolean.toString(command.hasOption("warp-collision")));
    System.setProperty("riiablo.offscreen-automap-native",
        Boolean.toString(command.hasOption("automap-native")));
    System.setProperty("riiablo.offscreen-shrine-audit",
        Boolean.toString(command.hasOption("shrine-audit") || "shrine-audit".equals(mode)));
    System.setProperty("riiablo.offscreen-object-audit",
        Boolean.toString("object-audit".equals(mode)));
    if (command.hasOption("shrine-first-seed")) {
      System.setProperty("riiablo.offscreen-shrine-first-seed",
          command.getOptionValue("shrine-first-seed"));
    }
    if (command.hasOption("shrine-seed-count")) {
      System.setProperty("riiablo.offscreen-shrine-seed-count",
          command.getOptionValue("shrine-seed-count"));
    }
    if (command.hasOption("shrine-difficulty")) {
      System.setProperty("riiablo.offscreen-shrine-difficulty",
          command.getOptionValue("shrine-difficulty"));
    }
    System.setProperty("riiablo.offscreen-hackmap",
        Boolean.toString(command.hasOption("hackmap")));
    System.setProperty("riiablo.offscreen-automap-mode",
        command.getOptionValue("automap-mode", "3"));
    System.setProperty("riiablo.offscreen-character",
        command.getOptionValue("character", ""));
    System.setProperty("riiablo.d2-version",
        command.getOptionValue("d2-version", "unspecified"));

    // LWJGL 2 executes the game on its own thread. Without this handler an
    // exception in Client.create()/render() terminates only that thread and
    // Gradle incorrectly reports BUILD SUCCESSFUL.
    Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
      System.err.println("[OFFSCREEN_FATAL] thread=" + thread.getName());
      throwable.printStackTrace(System.err);
      System.err.flush();
      Runtime.getRuntime().halt(1);
    });

    if ("camp".equals(mode) || "menus".equals(mode)) {
      // The lifecycle task loads/renders/retires three complete sessions in
      // one process. Keep the single-camp budget per session, not per process.
      final boolean sessionLifecycle = Boolean.getBoolean("riiablo.offscreen-session-lifecycle");
      final long timeoutMillis = 120_000L * (sessionLifecycle ? 3 : 1);
      Thread timeout = new Thread(() -> {
        try {
          Thread.sleep(timeoutMillis);
          System.err.println("[OFFSCREEN_FATAL] "
              + ("menus".equals(mode) ? "Three-menu lifecycle"
                  : sessionLifecycle ? "Three-session lifecycle" : "Rogue Encampment smoke test")
              + " timed out after " + timeoutMillis + "ms");
          System.err.flush();
          Runtime.getRuntime().halt(2);
        } catch (InterruptedException ignored) {
          Thread.currentThread().interrupt();
        }
      }, "offscreen-camp-timeout");
      timeout.setDaemon(true);
      timeout.start();
    }

    LwjglApplicationConfiguration config = new LwjglApplicationConfiguration();
    config.title = "riiablo-offscreen";
    config.width = Integer.parseInt(command.getOptionValue("width", "1"));
    config.height = Integer.parseInt(command.getOptionValue("height", "1"));
    if (config.width < 1 || config.width > 4096 || config.height < 1 || config.height > 4096)
      throw new IllegalArgumentException("Offscreen dimensions must be between 1 and 4096");
    config.fullscreen = false;
    config.resizable = false;
    // An off-desktop 1x1 window can be reported as minimized on Windows.
    // Verification must keep rendering without relying on desktop focus/visibility.
    config.pauseWhenMinimized = false;
    config.pauseWhenBackground = false;
    // Gdx.app.exit() shuts down the render loop; leaving forceExit disabled
    // lets Gradle receive a normal zero exit status on Windows.
    config.forceExit = false;
    Client client = ("camp".equals(mode) || "menus".equals(mode))
        ? new ShutdownCheckedClient(new FileHandle(command.getOptionValue("d")), saves)
        : new Client(new FileHandle(command.getOptionValue("d")), saves, 480);
    new LwjglApplication(client, config);
    // Keep the tiny context outside the desktop work area while the FBO test
    // is running. The rendered output never depends on the default window.
    try {
      org.lwjgl.opengl.Display.setLocation(-32768, -32768);
    } catch (Throwable ignored) {
      // Some CI OpenGL drivers do not expose a movable native window.
    }
  }

  /** Verify the production terminal cleanup before LWJGL destroys the GL context. */
  private static final class ShutdownCheckedClient extends Client {
    private boolean checked;

    ShutdownCheckedClient(FileHandle home, FileHandle saves) {
      super(home, saves, 480);
    }

    @Override public void dispose() {
      if (checked) { super.dispose(); return; }
      checked = true;
      com.badlogic.gdx.assets.AssetManager ownedAssets = Riiablo.assets;
      Client.InputProcessor ownedInput = Riiablo.input;
      java.io.PrintStream consoleOutput = Riiablo.console.out;
      int paletteProgram = Riiablo.shader.getHandle();
      int shapeProgram = ((com.badlogic.gdx.graphics.glutils.ImmediateModeRenderer20)
          Riiablo.shapes.getRenderer()).getShader().getHandle();
      int whiteTexture = Riiablo.textures.white.getTextureObjectHandle();
      int modalTexture = Riiablo.textures.modal.getTextureObjectHandle();
      com.badlogic.gdx.graphics.GL20 gl = com.badlogic.gdx.Gdx.gl;
      require(gl.glIsProgram(paletteProgram) && gl.glIsProgram(shapeProgram), "live shared programs");
      require(gl.glIsTexture(whiteTexture) && gl.glIsTexture(modalTexture), "live shared textures");
      super.dispose();
      super.dispose(); // backend/exit re-entry must not double-release resources
      // A deleted but still bound GL program is retained until it is unbound.
      gl.glUseProgram(0);
      require(!gl.glIsProgram(paletteProgram) && !gl.glIsProgram(shapeProgram), "shared programs deleted");
      require(!gl.glIsTexture(whiteTexture) && !gl.glIsTexture(modalTexture), "shared textures deleted");
      require(ownedAssets.getLoadedAssets() == 0, "host AssetManager empty");
      require(ownedInput.getProcessors().size == 0, "host input cleared");
      require(com.badlogic.gdx.Gdx.input.getInputProcessor() != ownedInput, "platform input detached");
      require(getScreen() == null && Riiablo.client == null && Riiablo.assets == null
          && Riiablo.batch == null && Riiablo.shapes == null, "old host aliases cleared");
      require(System.out != consoleOutput && System.err != consoleOutput, "console streams restored");
      if (Boolean.getBoolean("riiablo.offscreen-menu-lifecycle")) {
        try {
          java.lang.reflect.Field registry = com.badlogic.gdx.controllers.Controllers.class.getDeclaredField("managers");
          registry.setAccessible(true);
          com.badlogic.gdx.utils.ObjectMap<?, ?> managers = (com.badlogic.gdx.utils.ObjectMap<?, ?>) registry.get(null);
          require(!((com.badlogic.gdx.utils.ObjectMap) managers).containsKey(com.badlogic.gdx.Gdx.app),
              "screen shutdown must not resurrect the retired controller manager");
        } catch (ReflectiveOperationException failure) {
          throw new IllegalStateException("controller shutdown fixture", failure);
        }
        com.badlogic.gdx.Gdx.app.log("MenuShutdown", "[MENU_SHUTDOWN] result=PASS activeMenuRetired=true controllerManagerResurrected=false");
      }
      com.badlogic.gdx.Gdx.app.log("ClientShutdown", "[CLIENT_SHUTDOWN] result=PASS "
          + "sharedProgramsDeleted=2 sharedTexturesDeleted=2 assets=0 inputCleared=true aliasesCleared=true");
    }

    private static void require(boolean condition, String message) {
      if (!condition) throw new IllegalStateException("Client shutdown: " + message);
    }
  }
}
