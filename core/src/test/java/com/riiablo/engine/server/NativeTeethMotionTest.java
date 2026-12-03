package com.riiablo.engine.server;

import static org.junit.jupiter.api.Assertions.*;

import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import com.riiablo.Riiablo;
import com.riiablo.RiiabloTest;
import com.riiablo.codec.excel.Missiles;
import com.riiablo.engine.server.missile.NativeTeethMotion;
import com.riiablo.engine.server.missile.NativePoisonMissileMotion;
import org.junit.jupiter.api.Test;

class NativeTeethMotionTest extends RiiabloTest {
  @Test void everyFanLaneMatchesOriginalRelativeTrajectoryBeforeClamp() {
    JsonValue trace = new JsonReader().parse(getClass().getResourceAsStream(
        "/original/necromancer-teeth-draw-1.10f.json"));
    JsonValue baseline = trace.get("render_batches").child.get("draws");
    // Even the first batch is depth sorted: lanes +4/+5 are drawn last.
    int[] baselineIndices = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13,
        20, 19, 14, 15, 16, 17, 18};
    Missiles.Entry row = Riiablo.files.Missiles.get("teeth");
    int comparisons = 0;
    for (JsonValue batch : trace.get("render_batches")) {
      JsonValue draws = batch.get("draws");
      boolean[] matched = new boolean[21];
      for (JsonValue draw : draws) {
        if (draw.getInt("frame") >= 29) continue;
        int match = -1;
        float bestError = Float.POSITIVE_INFINITY;
        for (int lane = 0; lane < 21; lane++) {
          JsonValue first = baseline.get(baselineIndices[lane]);
          if (matched[lane] || first.getInt("direction") != draw.getInt("direction")) continue;
          Vector2 direction = ServerSkillSystem.nativeMultipleShotDirection(
              Vector2.Zero, new Vector2(3, 0), 20 - lane, 21, new Vector2());
          Vector2 velocity = NativeTeethMotion.initialVelocity(row, 20, 0, direction, new Vector2());
          int age = draw.getInt("frame") - first.getInt("frame");
          float x = NativePoisonMissileMotion.advanceLegacy(0, velocity.x, age);
          float y = NativePoisonMissileMotion.advanceLegacy(0, velocity.y, age);
          float errorX = first.getInt("screen_x") + 16 * (x - y) - draw.getInt("screen_x");
          float errorY = first.getInt("screen_y") + 8 * (x + y) - draw.getInt("screen_y");
          // Relative positions subtract two integer draw samples. Allow their
          // combined projection quantization; this is not pixel equivalence.
          if (Math.abs(errorX) <= 2.01f && Math.abs(errorY) <= 2.01f
              && errorX * errorX + errorY * errorY < bestError) {
            match = lane;
            bestError = errorX * errorX + errorY * errorY;
          }
        }
        assertTrue(match >= 0, "one-to-one trajectory match: " + draw);
        matched[match] = true;
        comparisons++;
      }
    }
    assertEquals(399, comparisons, "19 complete pre-clamp batches of 21");
  }

  @Test void nativeSpeedMatchesRelativeOriginalDrawPositionsBeforeFrameClamp() {
    JsonValue trace = new JsonReader().parse(getClass().getResourceAsStream(
        "/original/necromancer-teeth-draw-1.10f.json"));
    Missiles.Entry row = Riiablo.files.Missiles.get("teeth");
    assertTrue(NativeTeethMotion.handles(row));
    Vector2 velocity = NativeTeethMotion.initialVelocity(row, 20, 0,
        new Vector2(3, 0), new Vector2());
    assertEquals(18.75f, velocity.x, .00001f);
    assertEquals(0f, velocity.y, .00001f);
    assertEquals(49152, NativePoisonMissileMotion.frameStep(velocity.x));
    JsonValue first = null;
    int comparisons = 0;
    for (JsonValue batch : trace.get("render_batches")) {
      assertEquals(21, batch.get("draws").size);
      for (JsonValue draw : batch.get("draws")) {
        // Direction 56 occurs once per batch. Other lanes share path directions.
        if (draw.getInt("direction") != 56 || draw.getInt("frame") >= 29) continue;
        if (first == null) first = draw;
        int age = draw.getInt("frame") - first.getInt("frame");
        float distance = NativePoisonMissileMotion.advanceLegacy(0, velocity.x, age);
        assertEquals(distance * 16, draw.getInt("screen_x") - first.getInt("screen_x"), .01f);
        assertEquals(distance * 8, draw.getInt("screen_y") - first.getInt("screen_y"), .01f);
        comparisons++;
      }
    }
    assertTrue(comparisons >= 15);
  }

  @Test void onlyTeethUsesThisAdapterAndSlowingRetainsNativeScale() {
    Missiles.Entry row = Riiablo.files.Missiles.get("teeth");
    assertFalse(NativeTeethMotion.handles(null));
    assertFalse(NativeTeethMotion.handles(Riiablo.files.Missiles.get("teethexplode")));
    Vector2 slow = NativeTeethMotion.initialVelocity(row, 20, 50,
        new Vector2(1, 0), new Vector2());
    assertEquals(9.375f, slow.x, .00001f);
  }
}
