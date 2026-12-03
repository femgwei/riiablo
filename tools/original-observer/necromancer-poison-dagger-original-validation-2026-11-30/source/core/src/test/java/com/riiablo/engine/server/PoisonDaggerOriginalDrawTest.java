package com.riiablo.engine.server;

import static org.junit.jupiter.api.Assertions.*;

import com.artemis.World;
import com.artemis.WorldConfigurationBuilder;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import com.riiablo.Riiablo;
import com.riiablo.RiiabloTest;
import com.riiablo.codec.Animation;
import com.riiablo.codec.COF;
import com.riiablo.codec.D2;
import com.riiablo.codec.DCC;
import com.riiablo.codec.DC;
import com.riiablo.codec.DC6;
import com.riiablo.engine.Engine;
import com.riiablo.engine.server.component.AnimData;
import com.riiablo.engine.server.component.Casting;
import com.riiablo.engine.server.component.Player;
import com.riiablo.engine.server.component.CofReference;
import com.riiablo.engine.server.component.Sequence;
import com.riiablo.presentation.AnimationStepper;
import com.riiablo.presentation.component.AnimationWrapper;
import java.util.HashSet;
import java.util.Set;
import net.mostlyoriginal.api.event.common.EventSystem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PoisonDaggerOriginalDrawTest extends RiiabloTest {
  private JsonValue original() {
    return new JsonReader().parse(getClass().getResourceAsStream(
        "/original/necromancer-poison-dagger-draw-1.10f.json"));
  }

  @Test void originalEquippedAttackMetadataHasEightResolvedCandidatesAndTwoUnresolved() {
    JsonValue original = original();
    assertEquals(73, original.getInt("skill_id"));
    assertEquals(220, original.getInt("attack_draw_count"));
    assertEquals(original.get("spawn_identity").getInt("target_id"),
        original.get("skill_input").get("target_monster").getInt("unit_id"));
    assertEquals(Engine.Player.MODE_A1, new Actioneer().getMode(
        Riiablo.files.skills.get(73), com.riiablo.engine.server.component.Class.Type.PLR));
    COF cof = COF.loadFromFile(Riiablo.mpqs.resolve("data/global/chars/NE/cof/NEA11HT.cof"));
    int layers = 0;
    Set<Integer> unresolved = new HashSet<>();
    for (JsonValue component : original.get("components")) {
      int id = component.getInt("component");
      assertNotNull(cof.getComponent(id));
      assertEquals(component.getString("weapon_class"), cof.getComponent(id).weaponClass);
      String resource = component.getString("resource_candidate");
      com.badlogic.gdx.files.FileHandle handle = Riiablo.mpqs.resolve(resource);
      boolean compressed = handle != null;
      if (handle == null) handle = Riiablo.mpqs.resolve(resource.replace(".dcc", ".dc6"));
      if (handle == null) {
        // SH and S3 export metadata do not identify existing resources. They
        // are not proof of loaded sprites or missing production assets.
        unresolved.add(id);
        System.out.println("POISON_DAGGER_UNRESOLVED_CANDIDATE path=" + resource);
        continue;
      }
      DC dcc = compressed ? DCC.loadFromFile(handle) : DC6.loadFromFile(handle);
      System.out.println("POISON_DAGGER_RESOURCE path=" + resource + " compressed=" + compressed
          + " frames=" + dcc.getNumFramesPerDir());
      try {
        assertEquals(cof.getNumFramesPerDir(), dcc.getNumFramesPerDir());
        for (int frame : component.get("frames").asIntArray())
          assertNotNull(dcc.getFrame(0, frame));
      } finally {
        dcc.dispose();
      }
      if (id == COF.Layer.RH) {
        assertEquals("dgr", component.getString("armor"));
        assertEquals("1ht", component.getString("weapon_class"));
      }
      layers++;
    }
    assertEquals(8, layers);
    assertEquals(new HashSet<>(java.util.Arrays.asList(COF.Layer.SH, COF.Layer.S3)), unresolved);
  }

  @ParameterizedTest @CsvSource({"dgr,307", "dir,256"})
  void productionEquippedAttackClockPresentsCapturedFramesAndReturnsToNeutral(
      String weaponCode, int expectedSpeed) {
    D2 previous = Riiablo.anim;
    com.riiablo.Colors previousColors = Riiablo.colors;
    Riiablo.colors = new com.riiablo.Colors();
    Riiablo.anim = D2.loadFromFile(Riiablo.mpqs.resolve("data/global/eanimdata.d2"));
    World world = new World(new WorldConfigurationBuilder().with(new EventSystem(),
        new CofManager(), new AnimDataResolver(), new SequenceHandler(), new AnimStepper(),
        new AnimationStepper()).build());
    try {
      int id = world.create();
      world.getMapper(com.riiablo.engine.server.component.Class.class).create(id).type =
          com.riiablo.engine.server.component.Class.Type.PLR;
      com.riiablo.save.CharData data = com.riiablo.save.CharData.createRemote(
          "dagger-clock", (byte) Riiablo.NECROMANCER);
      world.getMapper(Player.class).create(id).data = data;
      com.riiablo.item.Item weapon = new com.riiablo.item.Item();
      weapon.reset();
      weapon.setBase(Riiablo.files.weapons.get(weaponCode));
      weapon.attrs.base().put(com.riiablo.attributes.Stat.durability, 16);
      weapon.attrs.base().put(com.riiablo.attributes.Stat.maxdurability, 16);
      weapon.attrs.reset();
      assertTrue(com.riiablo.engine.server.skill.NecromancerSkills.isPoisonDaggerWeapon(weapon));
      data.getItems().equipItem(com.riiablo.item.BodyLoc.RARM, data.getItems().add(weapon));
      CofReference reference = world.getMapper(CofReference.class).create(id)
          .set("NE", Engine.Player.MODE_NU);
      reference.wclass = Engine.WEAPON_1HT;
      world.getMapper(Sequence.class).create(id).sequence(Engine.Player.MODE_A1, Engine.Player.MODE_NU);
      world.getMapper(Casting.class).create(id).skillId = 73;
      Animation animation = world.getMapper(AnimationWrapper.class).create(id).animation;
      animation.setCOF(COF.loadFromFile(Riiablo.mpqs.resolve("data/global/chars/NE/cof/NEA11HT.cof")));
      world.getSystem(CofManager.class).setMode(id, Engine.Player.MODE_A1, true);
      Set<Integer> frames = new HashSet<>();
      frames.add(0);
      world.setDelta(1f / 25f);
      int ticks = 0;
      while (world.getMapper(Sequence.class).has(id) && ticks++ < 100) {
        world.process();
        if (reference.mode == Engine.Player.MODE_A1) {
          AnimData clock = world.getMapper(AnimData.class).get(id);
          assertEquals(expectedSpeed, clock.override);
          assertEquals(clock.frame >>> 8, animation.getFrame(), "weapon=" + weaponCode);
          frames.add(animation.getFrame());
        }
      }
      assertTrue(ticks < 100);
      assertEquals(Engine.Player.MODE_NU, reference.mode);
      for (int frame : original().get("attack_frames").asIntArray())
        assertTrue(frames.contains(frame), "original A1 frame " + frame + "; actual=" + frames);
      assertNotNull(world.getMapper(AnimData.class).get(id));
      System.out.println("POISON_DAGGER_CLOCK weapon=" + weaponCode + " rate=" + expectedSpeed
          + " presented=" + frames + " finish_tick=" + ticks);
    } finally {
      world.dispose();
      Riiablo.anim = previous;
      Riiablo.colors = previousColors;
    }
  }

  @Test void daggerPresentationFollowsRateChangesHoldAndRestartThenReleasesToIdle() {
    com.riiablo.Colors previousColors = Riiablo.colors;
    Riiablo.colors = new com.riiablo.Colors();
    World world = new World(new WorldConfigurationBuilder().with(new AnimStepper(),
        new EventSystem(), new CofManager(), new AnimationStepper()).build());
    try {
      int id = world.create();
      CofReference reference = world.getMapper(CofReference.class).create(id)
          .set("NE", Engine.Player.MODE_A1);
      world.getMapper(Casting.class).create(id).skillId = 73;
      world.getMapper(Sequence.class).create(id).sequence(Engine.Player.MODE_A1, Engine.Player.MODE_NU);
      AnimData data = world.getMapper(AnimData.class).create(id);
      data.numFrames = 19 << 8;
      data.speed = 256;
      Animation animation = world.getMapper(AnimationWrapper.class).create(id).animation;
      animation.setCOF(COF.loadFromFile(Riiablo.mpqs.resolve("data/global/chars/NE/cof/NEA11HT.cof")));
      world.setDelta(1f / 25f);
      for (int rate : new int[] {128, 128, 384, 512, 0, 0, 256}) {
        data.override = rate;
        int expected = data.frame + rate;
        world.process();
        assertEquals(expected, data.frame);
        assertEquals(expected >>> 8, animation.getFrame(), "rate=" + rate);
      }
      // A repeated attack rewinds the authoritative clock with resident assets.
      data.frame = 0;
      data.override = 256;
      world.process();
      assertEquals(1, animation.getFrame());
      world.getMapper(Sequence.class).remove(id);
      world.getMapper(Casting.class).remove(id);
      reference.mode = Engine.Player.MODE_NU;
      animation.setCOF(COF.loadFromFile(Riiablo.mpqs.resolve("data/global/chars/NE/cof/NENU1HT.cof")));
      world.process();
      assertEquals(1, animation.getFrame(), "idle must resume its own playback");
    } finally {
      world.dispose();
      Riiablo.colors = previousColors;
    }
  }
}
