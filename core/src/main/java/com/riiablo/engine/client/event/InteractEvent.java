package com.riiablo.engine.client.event;

import net.mostlyoriginal.api.event.common.Event;

public class InteractEvent implements Event {
  public final boolean cycle;

  public InteractEvent() { this(false); }
  private InteractEvent(boolean cycle) { this.cycle = cycle; }

  public static InteractEvent obtain() { return new InteractEvent(); }
  public static InteractEvent cycle() { return new InteractEvent(true); }
}
