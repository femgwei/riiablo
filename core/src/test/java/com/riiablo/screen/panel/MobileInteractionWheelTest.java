package com.riiablo.screen.panel;

import static org.junit.jupiter.api.Assertions.*;
import com.riiablo.screen.panel.MobileInteractionWheel.Layout;
import org.junit.jupiter.api.Test;

class MobileInteractionWheelTest {
  @Test void pageCountsAndEverySlotAreReachableExactlyOnce() {
    for (int count : new int[] {2, 7, 8, 9, 12, 13, 61}) {
      Layout wheel = new Layout(count);
      assertEquals(count <= 8 ? 1 : (count + 5) / 6, wheel.pages);
      int expected = 0;
      for (int page = 0; page < wheel.pages; ++page) {
        for (int i = 0; i < wheel.sectors; ++i) {
          if (wheel.index(i) < 0) continue;
          wheel.update(0, 0);
          double a = Math.PI * 2 * i / wheel.sectors;
          wheel.update((float) Math.sin(a), (float) Math.cos(a));
          assertEquals(expected++, wheel.selected);
        }
        wheel.update(0, 0);
        if (page < wheel.pages - 1) wheel.update(1, 0);
      }
      assertEquals(count, expected);
    }
  }

  @Test void noSelectionOnEntryAndStationaryThumbNeverSkipsPages() {
    Layout wheel = new Layout(13);
    wheel.update(1, 0);
    assertEquals(0, wheel.page);
    wheel.update(0, 0);
    for (int i = 0; i < 100; ++i) wheel.update(1, 0);
    assertEquals(1, wheel.page);
    wheel.update(0, 1);
    assertEquals(Layout.EMPTY, wheel.selected);
    wheel.update(0, 0);
    wheel.update(1, 0);
    assertEquals(2, wheel.page);
    wheel.update(0, 0);
    wheel.update(0, 1);
    assertEquals(12, wheel.selected);
    wheel.update(0, 0);
    assertEquals(Layout.EMPTY, wheel.selected);
    wheel.update(-1, 0);
    assertEquals(1, wheel.page);
    assertEquals(Layout.EMPTY, wheel.selected);
  }

  @Test void centerOutsideAndInvalidCoordinatesCancel() {
    Layout wheel = new Layout(8);
    wheel.update(0, 0);
    wheel.update(0, 1);
    assertEquals(0, wheel.selected);
    wheel.update(0, 2);
    assertEquals(Layout.EMPTY, wheel.selected);
    wheel.update(1, 0);
    assertEquals(2, wheel.selected);
    wheel.update(Float.NaN, 0);
    assertEquals(Layout.EMPTY, wheel.selected);
    assertThrows(IllegalArgumentException.class, () -> new Layout(1));
  }
}
