package com.deepseekharness.app.core;

import static org.junit.Assert.assertEquals;
import org.junit.Test;

public class JoystickTelemetryTest {
  @Test
  public void axesAreClampedToNormalizedRange() {
    assertEquals(1f, JoystickTelemetry.axis(3.5f), 0f);
    assertEquals(-1f, JoystickTelemetry.axis(-8f), 0f);
    assertEquals(0.25f, JoystickTelemetry.axis(0.25f), 0f);
  }

  @Test
  public void nonFiniteAxesCannotLeakIntoTelemetry() {
    assertEquals(0f, JoystickTelemetry.axis(Float.NaN), 0f);
    assertEquals(1f, JoystickTelemetry.axis(Float.POSITIVE_INFINITY), 0f);
    assertEquals(-1f, JoystickTelemetry.axis(Float.NEGATIVE_INFINITY), 0f);
  }
}
