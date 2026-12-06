package com.deepseekharness.app.core;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.Locale;

/**
 * Local-first joystick telemetry. This recorder deliberately has no network client:
 * callers may observe local input diagnostics without coupling input dispatch to transport.
 */
public final class JoystickTelemetry {
  private static final String PREFS = "joystick_telemetry";
  private static final String KEY_REMOTE_ENABLED = "remote_enabled";
  private static final long MOVE_INTERVAL_MS = 100L;

  public enum Event {
    DOWN,
    MOVE,
    UP,
    CANCEL
  }

  public enum Dispatch {
    ACCEPTED,
    REJECTED,
    UNKNOWN
  }

  private long lastMoveAtMs = Long.MIN_VALUE;

  /** Remote telemetry is opt-in. A missing preference always means disabled. */
  public static boolean remoteEnabled(Context context) {
    return preferences(context).getBoolean(KEY_REMOTE_ENABLED, false);
  }

  /**
   * Persist the remote switch only after the UI has shown the destination/data disclosure
   * and the user has explicitly confirmed. Disabling never deletes local diagnostic history.
   */
  public static boolean setRemoteEnabledAfterConsent(
      Context context, boolean enabled, boolean userConfirmed) {
    if (enabled && !userConfirmed) return false;
    return preferences(context).edit().putBoolean(KEY_REMOTE_ENABLED, enabled).commit();
  }

  private static SharedPreferences preferences(Context context) {
    return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
  }

  /**
   * Record normalized joystick axes locally. No screen coordinates, frames, prompts, or device
   * identifiers are accepted by this API. MOVE events are throttled to avoid log flooding.
   */
  public synchronized void record(
      Context context,
      Event event,
      float axisX,
      float axisY,
      Dispatch dispatch,
      String backend,
      long elapsedRealtimeMs) {
    if (context == null || event == null || dispatch == null) return;
    if (event == Event.MOVE) {
      if (elapsedRealtimeMs < 0
          || (lastMoveAtMs != Long.MIN_VALUE
              && elapsedRealtimeMs >= lastMoveAtMs
              && elapsedRealtimeMs - lastMoveAtMs < MOVE_INTERVAL_MS)) return;
      lastMoveAtMs = elapsedRealtimeMs;
    }
    String safeBackend =
        com.deepseekharness.app.util.DiagnosticOperationSummary.safeStage(backend);
    String message =
        String.format(
            Locale.ROOT,
            "event=%s axis_x=%.3f axis_y=%.3f dispatch=%s backend=%s elapsed_ms=%d",
            event.name(),
            axis(axisX),
            axis(axisY),
            dispatch.name(),
            safeBackend,
            Math.max(0, elapsedRealtimeMs));
    DiagnosticLog.record(context, "JOYSTICK_" + event.name(), message);
  }

  static float axis(float value) {
    if (Float.isNaN(value)) return 0f;
    if (value == Float.POSITIVE_INFINITY) return 1f;
    if (value == Float.NEGATIVE_INFINITY) return -1f;
    return Math.max(-1f, Math.min(1f, value));
  }
}
