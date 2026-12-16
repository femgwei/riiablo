package com.riiablo.engine.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.badlogic.gdx.math.Vector2;
import com.riiablo.camera.IsometricCamera;
import org.junit.jupiter.api.Test;

class MobileAimTest {
  @Test void pushRemovesDeadZoneAndClamps() {
    assertEquals(0f, MobileAim.push(0.1f, 0.2f, 1f));
    assertEquals(0.5f, MobileAim.push(0.6f, 0.2f, 1f), 0.0001f);
    assertEquals(1f, MobileAim.push(2f, 0.2f, 1f));
  }

  @Test void projectionHonorsCameraOffsetZoomDeadZoneAndSafeEdges() {
    IsometricCamera camera = new IsometricCamera();
    camera.viewportWidth = 640;
    camera.viewportHeight = 480;
    camera.offset(9, -8);
    camera.zoom = 1.5f;
    Vector2 origin = new Vector2(101, 201);
    camera.set(origin);
    TouchpadMovementSystem pad = new TouchpadMovementSystem();
    Vector2 out = new Vector2();
    pad.capture(1, -1, 0.1f);
    assertEquals(new Vector2(113, 201), MobileAim.ground(camera, origin, Vector2.X, pad, out));
    pad.capture(1, -1, 1f);
    MobileAim.ground(camera, origin, Vector2.X, pad, out);
    Vector2 start = camera.toScreen(new Vector2(origin));
    assertEquals(456f, camera.toScreen(out).sub(start).x, .001f);
    pad.capture(1, 1, 1f);
    MobileAim.ground(camera, origin, Vector2.X, pad, out);
    assertEquals(-304f, camera.toScreen(out).sub(start).y, .001f);
    assertEquals(0f, MobileAim.push(Float.POSITIVE_INFINITY, .1f, 1f));
    assertEquals(0f, MobileAim.push(1, 1, 1));
  }

  @Test void independentStickRoundTripsBetweenHudAndZoomedIsometricWorld() {
    IsometricCamera camera = new IsometricCamera();
    camera.viewportWidth = 1280;
    camera.viewportHeight = 720;
    camera.zoom = 1.25f;
    camera.offset(-12, 38);
    camera.set(105, 123);
    Vector2 player = new Vector2(106, 121);
    MobileAim.Drag drag = new MobileAim.Drag();
    for (int i = 0; i < 16; i++) {
      float dx = 90 * (float) Math.cos(i * Math.PI / 8);
      float dy = 90 * (float) Math.sin(i * Math.PI / 8);
      assertTrue(drag.project(camera, player, 800, 600, dx, dy));
      Vector2 result = new Vector2();
      drag.hud(camera, drag.world, result);
      assertTrue(drag.point.epsilonEquals(result, .001f));
      assertTrue(drag.point.epsilonEquals(drag.edge, .001f));
      assertTrue(result.x >= 23.99f && result.x <= 776.01f);
      assertTrue(result.y >= 55.99f && result.y <= 576.01f);
      assertTrue(drag.project(camera, player, 800, 600, dx / 2, dy / 2));
      assertTrue(drag.source.dst(drag.point) < drag.source.dst(drag.edge));
    }
    assertFalse(drag.project(camera, player, 800, 600, 0, 20));
    assertFalse(drag.project(camera, player, 800, 600, Float.NaN, 1));
    assertFalse(drag.project(camera, player, 800, 0, 44, 1));
    camera.zoom = 0;
    assertFalse(drag.project(camera, player, 800, 600, 80, 0));
  }

  @Test void reachIsMonotonicAndNonLinear() {
    float near = MobileAim.reach(0f, 500f, 0.06f);
    float middle = MobileAim.reach(0.5f, 500f, 0.06f);
    float far = MobileAim.reach(1f, 500f, 0.06f);
    assertEquals(30f, near, 0.0001f);
    assertTrue(near < middle && middle < far);
    assertEquals(500f, far, 0.0001f);
  }

  @Test void targetUsesDirectionAndPreservesOriginForZeroDirection() {
    Vector2 out = new Vector2();
    assertEquals(new Vector2(4f, 2f), MobileAim.target(
        new Vector2(1f, 2f), new Vector2(1f, 0f), 3f, out));
    assertEquals(new Vector2(1f, 2f), MobileAim.target(
        new Vector2(1f, 2f), Vector2.Zero, 3f, out));
  }

  @Test void targetRetentionUsesTenDegreeHysteresis() {
    assertTrue(MobileAim.keepsTarget(1f, 0.55f, 1f, 0f, 30f));
    assertFalse(MobileAim.keepsTarget(1f, 1f, 1f, 0f, 30f));
  }
}
