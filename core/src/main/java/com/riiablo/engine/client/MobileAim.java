package com.riiablo.engine.client;

import com.badlogic.gdx.math.Vector2;
import com.riiablo.camera.IsometricCamera;

/** Small, deterministic helpers for touch aiming.  Rendering code supplies the screen-safe reach. */
public final class MobileAim {
  private MobileAim() {}

  public static float push(float distance, float deadZone, float radius) {
    if (!Float.isFinite(distance) || !Float.isFinite(deadZone) || !Float.isFinite(radius)
        || radius <= 0f) return 0f;
    deadZone = Math.max(0f, deadZone);
    return radius <= deadZone ? 0f : clamp((distance - deadZone) / (radius - deadZone));
  }

  public static float reach(float push, float maxDistance, float minimumFraction) {
    if (!Float.isFinite(maxDistance) || maxDistance <= 0f) return 0f;
    float minimum = maxDistance * clamp(minimumFraction);
    float amount = clamp(push);
    return minimum + (maxDistance - minimum) * (float) Math.pow(amount, 1.4d);
  }

  public static Vector2 target(Vector2 origin, Vector2 direction, float distance, Vector2 out) {
    if (origin == null || direction == null || out == null || !Float.isFinite(distance)) {
      throw new IllegalArgumentException("invalid mobile aim");
    }
    if (direction.isZero(0.000001f)) return out.set(origin);
    return out.set(origin).mulAdd(new Vector2(direction).nor(), distance);
  }

  /** Work in the camera's projected plane, including its offset and zoom. */
  static Vector2 ground(IsometricCamera camera, Vector2 origin, Vector2 facing,
      TouchpadMovementSystem pad, Vector2 out) {
    float push = pad == null ? 0f : push(pad.strength(), .15f, 1f);
    if (push == 0f) return target(origin, facing, 12f, out);
    Vector2 direction = pad.direction(new Vector2());
    float w = camera.viewportWidth * camera.zoom;
    float h = camera.viewportHeight * camera.zoom;
    if (w <= 48f || h <= 80f) return target(origin, direction, 12f, out);
    Vector2 center = camera.toScreen(new Vector2(camera.position));
    Vector2 start = camera.toScreen(new Vector2(origin));
    Vector2 ray = camera.toScreen(out.set(origin).add(direction)).sub(start).nor();
    float x = start.x - center.x;
    float y = start.y - center.y;
    float horizontal = ray.x == 0f ? Float.POSITIVE_INFINITY
        : (Math.copySign(w * .5f - 24f, ray.x) - x) / ray.x;
    float vertical = ray.y == 0f ? Float.POSITIVE_INFINITY
        : ((ray.y > 0f ? h * .5f - 24f : 56f - h * .5f) - y) / ray.y;
    float edge = Math.min(horizontal, vertical);
    if (!(edge > 0f) || !Float.isFinite(edge)) return out.set(origin);
    float distance = reach(push, edge, h * .06f / edge);
    return camera.toWorld(out.scl(distance).add(start));
  }

  /** HUD units are independent of the map camera's zoom and world coordinates. */
  public static final class Drag {
    public static final float DEAD = 20f, RADIUS = 80f;
    public final Vector2 source = new Vector2(), point = new Vector2(), edge = new Vector2();
    public final Vector2 area = new Vector2();
    final Vector2 world = new Vector2();
    private final Vector2 center = new Vector2();
    private float scaleX, scaleY, width, height;

    public boolean project(IsometricCamera camera, Vector2 origin, float w, float h, float dx, float dy) {
      float length = (float) Math.hypot(dx, dy);
      if (!Float.isFinite(length) || length <= DEAD || !Float.isFinite(w) || !Float.isFinite(h)
          || w <= 48 || h <= 80 || !(camera.zoom > 0)) return false;
      width = w;
      height = h;
      scaleX = w / (camera.viewportWidth * camera.zoom);
      scaleY = h / (camera.viewportHeight * camera.zoom);
      if (!(scaleX > 0 && scaleY > 0) || !Float.isFinite(scaleX) || !Float.isFinite(scaleY)) return false;
      camera.toScreen(center.set(camera.position));
      hud(camera, origin, source);
      if (!(source.x > 24 && source.x < w - 24 && source.y > 56 && source.y < h - 24)) return false;
      dx /= length;
      dy /= length;
      float horizontal = dx == 0 ? Float.POSITIVE_INFINITY : ((dx > 0 ? w - 24 : 24) - source.x) / dx;
      float vertical = dy == 0 ? Float.POSITIVE_INFINITY : ((dy > 0 ? h - 24 : 56) - source.y) / dy;
      float limit = Math.min(horizontal, vertical);
      if (!(limit > 0) || !Float.isFinite(limit)) return false;
      float minimum = Math.min(.06f * h, 14f * Math.min(scaleX, scaleY));
      float distance = reach(push(length, DEAD, RADIUS), limit, minimum / limit);
      edge.set(source.x + dx * limit, source.y + dy * limit);
      point.set(source.x + dx * distance, source.y + dy * distance);
      camera.toWorld(world.set(point).sub(w / 2, h / 2).scl(1 / scaleX, 1 / scaleY).add(center));
      return Float.isFinite(world.x) && Float.isFinite(world.y);
    }

    /** Project a world-space circle through both isometric axes, including HUD stretch. */
    void area(float radius) {
      float diagonal = (float) Math.sqrt(2) * radius;
      area.set(diagonal * com.riiablo.map.DT1.Tile.SUBTILE_WIDTH50 * scaleX,
          diagonal * com.riiablo.map.DT1.Tile.SUBTILE_HEIGHT50 * scaleY);
    }

    void hud(IsometricCamera camera, Vector2 pos, Vector2 out) {
      camera.toScreen(out.set(pos)).sub(center).scl(scaleX, scaleY).add(width / 2, height / 2);
    }
  }

  /** Returns whether an existing target remains within the widened aim cone. */
  public static boolean keepsTarget(float targetX, float targetY, float directionX,
      float directionY, float coneDegrees) {
    return inCone(targetX, targetY, directionX, directionY, coneDegrees + 10f);
  }

  static boolean inCone(float targetX, float targetY, float directionX,
      float directionY, float coneDegrees) {
    float targetLength = (float) Math.hypot(targetX, targetY);
    float directionLength = (float) Math.hypot(directionX, directionY);
    if (directionLength <= 0f) return false;
    if (targetLength <= 0f) return true;
    double cosine = (targetX * directionX + targetY * directionY)
        / (targetLength * directionLength);
    double limit = Math.cos(Math.toRadians(Math.min(180f, Math.max(0f, coneDegrees))));
    return cosine >= limit;
  }

  private static float clamp(float value) {
    return Float.isFinite(value) ? Math.max(0f, Math.min(1f, value)) : 0f;
  }
}
