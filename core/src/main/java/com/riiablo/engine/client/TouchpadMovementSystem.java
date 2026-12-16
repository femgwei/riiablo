package com.riiablo.engine.client;

import com.artemis.BaseSystem;
import com.artemis.ComponentMapper;
import com.badlogic.gdx.math.Vector2;
import com.riiablo.engine.Engine;
import com.riiablo.engine.SimulationCommandEnvelope;
import com.riiablo.engine.SimulationTickCoordinator;
import com.riiablo.engine.server.Actioneer;
import com.riiablo.engine.server.component.Position;
import com.riiablo.map.RenderSystem;

/** Captured host direction becomes a movement intent at the next simulation tick. */
public class TouchpadMovementSystem extends BaseSystem {
  private static final float MOVE_DISTANCE = 4f;

  protected ComponentMapper<Position> mPosition;
  protected RenderSystem renderer;
  protected Actioneer actioneer;
  @com.artemis.annotations.Wire(name = "simulationTickCoordinator", failOnNull = false)
  protected SimulationTickCoordinator simulationTickCoordinator;

  private final Vector2 direction = new Vector2();
  private final Vector2 target = new Vector2();
  private boolean moving;
  private float strength;
  private long movementRevision;

  public void capture(float worldX, float worldY) {
    capture(worldX, worldY, 1f);
  }

  /** Captures a direction and preserves the raw touch-pad push for aiming. */
  public void capture(float worldX, float worldY, float push) {
    if (!Float.isFinite(worldX) || !Float.isFinite(worldY) || !Float.isFinite(push) || push <= 0f) {
      direction.setZero();
      strength = 0f;
      return;
    }
    float length = (float) Math.hypot(worldX, worldY);
    if (!Float.isFinite(length) || length <= 0f) {
      direction.setZero();
      strength = 0f;
      return;
    }
    if (strength == 0f) ++movementRevision;
    direction.set(worldX / length, worldY / length);
    strength = Math.min(1f, push);
  }

  /** Returns the normalized touch-pad push captured with the current intent. */
  public float strength() { return strength; }

  long movementRevision() { return movementRevision; }

  // A new follow order supersedes the single stop normally sent on release.
  void yieldToApproach() { moving = false; }

  Vector2 direction(Vector2 out) { return out.set(direction); }

  @Override
  protected void processSystem() {
    int player = renderer.getSrc();
    if (player < 0 || !mPosition.has(player) || !actioneer.canInterrupt(player)) return;
    if (!direction.isZero()) {
      target.set(mPosition.get(player).position).mulAdd(direction, MOVE_DISTANCE);
      Vector2 capturedTarget = new Vector2(target);
      enqueueMovement(() -> actioneer.moveTo(player, capturedTarget), "movement.touchpad");
      moving = true;
    } else if (moving) {
      enqueueMovement(() -> actioneer.moveTo(player, Engine.INVALID_ENTITY), "movement.touchpad.stop");
      moving = false;
    }
  }

  private void enqueueMovement(Runnable movement, String kind) {
    if (simulationTickCoordinator == null) {
      movement.run();
      return;
    }
    simulationTickCoordinator.commands().submit(
        SimulationCommandEnvelope.builder("client-input", kind, movement)
            .tick(simulationTickCoordinator.nextCommandTick()));
  }
}
