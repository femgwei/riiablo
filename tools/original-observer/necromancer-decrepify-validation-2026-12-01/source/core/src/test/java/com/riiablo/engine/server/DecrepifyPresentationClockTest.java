package com.riiablo.engine.server;

import static org.junit.jupiter.api.Assertions.*;
import com.artemis.World;
import com.artemis.WorldConfigurationBuilder;
import com.riiablo.Riiablo;
import com.riiablo.RiiabloTest;
import com.riiablo.codec.Animation;
import com.riiablo.codec.COF;
import com.riiablo.codec.D2;
import com.riiablo.engine.Engine;
import com.riiablo.engine.server.component.AnimData;
import com.riiablo.engine.server.component.CofReference;
import com.riiablo.engine.server.component.UnitStates;
import com.riiablo.engine.server.skill.NecromancerSkills;
import com.riiablo.engine.server.state.StateId;
import com.riiablo.presentation.AnimationStepper;
import com.riiablo.presentation.component.AnimationWrapper;
import net.mostlyoriginal.api.event.common.EventSystem;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DecrepifyPresentationClockTest extends RiiabloTest {
  @ParameterizedTest @ValueSource(ints={Engine.Monster.MODE_A1, Engine.Monster.MODE_WL})
  void actualCurseSlowsResidentMonsterAnimationAndRemovalRestoresRate(int mode) {
    D2 oldAnim = Riiablo.anim;
    com.riiablo.Colors oldColors = Riiablo.colors;
    Riiablo.colors = new com.riiablo.Colors();
    Riiablo.anim = D2.loadFromFile(Riiablo.mpqs.resolve("data/global/eanimdata.d2"));
    World world = new World(new WorldConfigurationBuilder().with(new EventSystem(),
        new CofManager(), new AnimDataResolver(), new AnimStepper(), new AnimationStepper()).build());
    try {
      int id = world.create();
      com.riiablo.engine.server.component.Class.Type type =
          com.riiablo.engine.server.component.Class.Type.MON;
      world.getMapper(com.riiablo.engine.server.component.Class.class).create(id).type = type;
      world.getMapper(CofReference.class).create(id).set("SK", (byte) mode);
      Animation animation = world.getMapper(AnimationWrapper.class).create(id).animation;
      animation.setCOF(COF.loadFromFile(Riiablo.mpqs.resolve(
          "data/global/monsters/SK/cof/SK" + type.getMode((byte) mode) + "HTH.cof")));
      world.getSystem(CofManager.class).setMode(id, (byte) mode, true);
      UnitStates states = world.getMapper(UnitStates.class).create(id).init(id);
      assertNotNull(NecromancerSkills.applyCurse(states.stateList, Riiablo.files.States,
          Riiablo.files.skills.get(87), 1, id, Riiablo.files.DifficultyLevels.get(0), null, false));
      assertEquals(-50, states.stateList.getTotalAnimationRateModifier());
      assertEquals(-50, states.stateList.getTotalVelocityModifier());
      world.setDelta(1f / 25f);
      for (int tick = 0; tick < 6; tick++) {
        world.process();
        AnimData data = world.getMapper(AnimData.class).get(id);
        assertEquals(data.frame >>> 8, animation.getFrame(), "cursed tick=" + tick + " mode=" + mode);
      }
      AnimData data = world.getMapper(AnimData.class).get(id);
      data.override = 0;
      int held = data.frame;
      world.process();
      assertEquals(held, data.frame);
      assertEquals(held >>> 8, animation.getFrame(), "zero override holds while cursed");
      data.override = -1;
      states.stateList.removeState(StateId.DECREPIFY);
      int before = data.frame;
      world.process();
      assertEquals(before + data.speed, data.frame);
      assertEquals(data.frame >>> 8, animation.getFrame(), "removal resumes normal animation");
    } finally {
      world.dispose(); Riiablo.anim = oldAnim; Riiablo.colors = oldColors;
    }
  }
}
