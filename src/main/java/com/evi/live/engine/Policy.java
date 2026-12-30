package com.evi.live.engine;

import static com.evi.live.engine.JsValues.*;

/**
 * Two small server.mjs rules every tier's answer passes through, kept out of the orchestration so they can be proven on
 * their own (bridge/server.mjs {@code autoMinProfit}, {@code headlineProfit}). Pure.
 */
public final class Policy {
  private Policy() {}

  /** AUTO_MIN_PROFIT: the floor against absurdity when the player chose no minimum. */
  static final double AUTO_MIN_PROFIT = 500;
  /** AUTO_STACK_SHARE: Auto's floor is also 0.1% of the cash stack (28 Sept: 89m offered 500 gp trades). */
  static final double AUTO_STACK_SHARE = 0.001;
  /**
   * BIGGER_POSITIONS (server.mjs), "Position sizing = Bigger positions" ({@code sizing=bigger}): the market tier's hourly
   * floor becomes a per-WINDOW floor of 24 units, and every tier's per-hour volume cap becomes 10% of what trades over the
   * whole window. The SIZING half only: the constant carries no ranking since 4 Oct ({@link LevelSettings#marketRankBy}).
   */
  static final double BIGGER_POSITIONS_MIN_VOLUME_IN_WINDOW = 24;
  static final double BIGGER_POSITIONS_WINDOW_SHARE = 0.10;
  /**
   * BIGGER_POSITIONS_WIDE_SHARE (server.mjs): the window share Bigger positions uses instead of 0.10 when the preferences
   * carry {@code "biggerShare40": true} (11 Dec 2026, opt-in, off when absent). The floor half does not move, and without
   * Bigger positions the switch does nothing. It exists for one trial on real fills; never a default.
   */
  static final double BIGGER_POSITIONS_WIDE_SHARE = 0.40;

  /** widerSizing (server.mjs) for the one field it changes: the window share Bigger positions sizes with. */
  static double biggerWindowShare(boolean wide) { return wide ? BIGGER_POSITIONS_WIDE_SHARE : BIGGER_POSITIONS_WINDOW_SHARE; }

  /**
   * autoMinProfit: {@code max(500, Math.round(cash x 0.1%))}, or 500 for an unknown or empty stack. Under Auto this is a
   * PREFERENCE, not a gate (the step-down answers below it); an explicit minimum is never raised.
   */
  static double autoMinProfit(double cash) {
    if (!isFinite(cash) || cash <= 0) return AUTO_MIN_PROFIT;
    return Math.max(AUTO_MIN_PROFIT, jsRound(cash * AUTO_STACK_SHARE));
  }

  /**
   * headlineProfit: the more cautious of the quoted spread and what buyers have actually been paying, or the quoted
   * spread alone when nothing was measured (no measurement must never invent a constraint). Null without a quote.
   */
  static Long headlineProfit(Long quoted, Long supported) {
    if (quoted == null) return null;
    if (supported == null) return quoted;
    return Math.min(quoted, supported);
  }

  /** The same over arbitrary JS numbers (NaN for none), as the bridge function takes them. */
  static Double headlineProfitOf(double quoted, double supported) {
    if (!isFinite(quoted)) return null;
    if (!isFinite(supported)) return quoted;
    return Math.min(quoted, supported);
  }
}
