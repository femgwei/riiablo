package com.riiablo.presentation;

import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.utils.Array;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LabelManagerTest {
  @Test
  void hoveredLabelsRemainVisibleWithoutAlt() {
    assertTrue(LabelManager.shouldDisplayLabel(true, false, false, false, false));
    assertTrue(LabelManager.shouldDisplayLabel(true, true, false, false, false));
  }

  @Test
  void altShowsOnlyOtherwiseHiddenGroundItemLabels() {
    assertTrue(LabelManager.shouldDisplayLabel(false, true, true, false, false));
    assertFalse(LabelManager.shouldDisplayLabel(false, false, true, false, false));
    assertFalse(LabelManager.shouldDisplayLabel(false, true, false, false, false));
  }

  @Test
  void groundLabelLayoutOnlyRunsForAltOverlayWithMultipleItems() {
    assertFalse(LabelManager.shouldLayoutGroundLabels(false, 2));
    assertFalse(LabelManager.shouldLayoutGroundLabels(true, 1));
    assertTrue(LabelManager.shouldLayoutGroundLabels(true, 2));
  }

  @Test
  void hoveredDecorativeObjectsDoNotShowNames() {
    assertFalse(LabelManager.shouldDisplayLabel(true, false, false, true, false));
    assertTrue(LabelManager.shouldDisplayLabel(true, false, false, true, true));
  }

  @Test
  void groundLabelKeepsPreferredPositionWhenThereIsNoCollision() {
    Rectangle placed = LabelManager.findGroundLabelPosition(
        100, 80, 40, 12, new Array<>(), 0, 0, 320, 200);

    assertEquals(100, placed.x);
    assertEquals(80, placed.y);
  }

  @Test
  void groundLabelStacksAwayFromExistingLabel() {
    Array<Rectangle> occupied = new Array<>();
    occupied.add(new Rectangle(100, 80, 40, 12));

    Rectangle placed = LabelManager.findGroundLabelPosition(
        100, 80, 40, 12, occupied, 0, 0, 320, 200);

    assertFalse(placed.overlaps(occupied.first()));
    assertEquals(12, Math.abs(placed.y - occupied.first().y));
  }

  @Test
  void longGroundLabelUsesItsFullWidthWhenAvoidingAnotherLabel() {
    Array<Rectangle> occupied = new Array<>();
    occupied.add(new Rectangle(100, 80, 180, 12));

    Rectangle placed = LabelManager.findGroundLabelPosition(
        100, 80, 180, 12, occupied, 0, 0, 640, 360);

    assertFalse(overlapsWithGap(placed, occupied.first()));
  }

  @Test
  void denseGroundLabelsKeepSeparatingBeyondTheInitialSearchRings() {
    Array<Rectangle> occupied = new Array<>();
    boolean overlapObserved = false;
    for (int i = 0; i < 80; i++) {
      Rectangle placed = LabelManager.findGroundLabelPosition(
          160, 100, 40, 12, occupied, 0, 0, 320, 200);
      for (Rectangle previous : occupied) {
        if (overlapsWithGap(placed, previous)) overlapObserved = true;
      }
      if (i < 8) assertFalse(overlapObserved,
          "the initial local nudge should separate nearby labels");
      occupied.add(placed);
    }
    assertTrue(overlapObserved,
        "a dense drop must eventually allow native-style visual overlap");
  }

  @Test void mobileNamesFitDenseDropsAndSuppressOverflow() {
    Array<Rectangle> occupied = new Array<>();
    for (int i = 0; i < 32; i++) {
      Rectangle placed = LabelManager.fitLabel(310, -10, 40 + (i % 3) * 12, 14,
          occupied, 20, 5, 320, 200);
      assertTrue(placed.x >= 20 && placed.x + placed.width <= 320);
      assertTrue(placed.y >= 5 && placed.y + placed.height <= 200);
      for (Rectangle previous : occupied) assertFalse(overlapsWithGap(placed, previous));
      occupied.add(placed);
    }
    occupied.clear();
    occupied.add(new Rectangle(0, 0, 80, 16));
    org.junit.jupiter.api.Assertions.assertNull(
        LabelManager.fitLabel(0, 0, 10, 16, occupied, 0, 0, 80, 16));
  }

  @Test void verticalBoundaryHasExactlyOneOwner() {
    com.badlogic.gdx.scenes.scene2d.Actor label = new com.badlogic.gdx.scenes.scene2d.Actor();
    label.setBounds(0, 0, 50, 10);
    assertFalse(ClientHoverPresentationAdapter.containsLabelPoint(label, 5, 10));
    label.setY(10);
    assertTrue(ClientHoverPresentationAdapter.containsLabelPoint(label, 5, 10));
  }

  private static boolean overlapsWithGap(Rectangle a, Rectangle b) {
    return a.x < b.x + b.width + 2
        && a.x + a.width + 2 > b.x
        // The compact native stack shares vertical edges, with a 2px horizontal gap.
        && a.y < b.y + b.height
        && a.y + a.height > b.y;
  }
}
