package com.evi.live.engine;

import static com.evi.live.engine.Sizing.*;

import com.evi.live.engine.PickChain.*;
import com.evi.live.journal.Js;
import com.evi.live.market.HourBucket;
import java.util.*;

/** Parts of the reference engine the recorded cases cover and the plugin never calls (the pushed tier's sizing and small readings). */
final class PortedOnly {
  private PortedOnly() {}

  private static final double MINUTES_PER_HOUR = 60;

  /**
   * The scanner-pushed tier's order (computePushedSuggestion): the item's buy limit across the pace's windows when the
   * catalogue knows it (else the scanner's own quantity, rounded half-up), then the volume share, then the buy-limit
   * clip, then cash -- the clip BEFORE cash, which is this tier's order. Null when a cap drops it.
   *
   * @param limitOf the catalogue limit, NaN when unknown
   * @param scannerQty the quantity the scanner pushed, NaN when absent
   */
  public static Sized pushedQuantity(int itemId, double limitOf, double scannerQty, long buyPrice, Double maxSpend, VolumeRow latest,
                                     double typical, Double targetDurationMinutes, SizingOptions options, ItemGate gate) {
    double target = targetDurationMinutes == null ? Double.NaN : targetDurationMinutes;
    long scanner = Math.max(1, Js.round(JsValues.isFinite(scannerQty) && scannerQty > 0 ? scannerQty : 1));
    long quantity = JsValues.isFinite(limitOf) && limitOf > 0
      ? JsValues.exactLong(Math.max(1, limitAllowance(limitOf, 0, Double.NaN, target, 0)))
      : scanner;
    boolean share = false, cash = false;
    Double liquidity = Sizing.sizingLiquidityFor(VolumeRow.reading(latest), typical);
    if (liquidity != null) {
      Long withinVolume = orderSizeCap(liquidity, target, options);
      if (withinVolume != null && withinVolume < quantity) {
        quantity = withinVolume;
        share = true;
      }
    }
    Clip clip = gate(itemId, quantity, gate);
    if (clip == null) return null;
    quantity = clip.quantity;
    if (maxSpend != null) {
      double affordable = units(maxSpend, buyPrice);
      if (affordable < 1) return null;
      if (affordable < quantity) {
        quantity = JsValues.exactLong(affordable);
        cash = true;
      }
    }
    return new Sized(quantity, cash, false, share, false, clip.limited);
  }

  /** The same, read from the price layer: the latest hour's row and the 168-hour typical volumes. */
  public static Double sizingLiquidityFor(HourBucket latestHour, Map<Integer, Long> typicalVolumes, int itemId) {
    Long typical = typicalVolumes == null ? null : typicalVolumes.get(itemId);
    return Sizing.sizingLiquidityFor(VolumeRow.reading(VolumeRow.of(latestHour, itemId)), typical == null ? Double.NaN : typical);
  }

  /** predictedFillMinutes: the even-volume prediction on the thinner side; null with no usable volume. */
  public static Double predictedFillMinutes(double quantity, VolumeRow entry) {
    if (!(quantity > 0) || entry == null) return null;
    double liquidity = VolumeRow.liquidity(entry);
    if (!(liquidity > 0)) return null;
    return quantity / (liquidity / MINUTES_PER_HOUR);
  }

  /** {@code s[Math.floor(s.length / 2)]} of the sorted values; null for none. */
  public static Long upper(long[] values) {
    if (values.length == 0) return null;
    long[] s = values.clone();
    Arrays.sort(s);
    return s[s.length / 2];
  }

  /**
   * The bridge's sell-support hook FAILS OPEN: server.mjs's supportForSuggestion wraps the reading and the judgement in
   * {@code try { ... } catch { return null; }}, so one bad series means "no reading" and the candidate goes on, never a failed
   * poll. {@link #pick} itself propagates a hook's exception, exactly as pickWithForecast does, so the catch belongs to
   * whoever wires the hook: wrap the reading-and-judge part ({@link SellSupport#reading} then {@link SellSupport#judge}) in
   * this. The crash check runs OUTSIDE that try in the bridge and must stay outside it here.
   *
   * <p>WHAT IT ABSORBS, pinned by TierIntentTest.aBrokenSupportReadingFailsOpen: every {@link Exception} -- whatever
   * the reading can throw (an ArithmeticException from a GP figure past a long, a NullPointerException from a missing
   * field, a parse error), and a checked exception that reached it undeclared, since the JS {@code catch} has no notion
   * of a type and absorbs anything a reading throws. What it PROPAGATES: an {@link Error} (an AssertionError, a stack
   * overflow, running out of memory) is a fault in the JVM or a test, never "no reading", and swallowing it would turn a
   * broken build green. The hook's answer otherwise passes through untouched: the same Result, or null.
   */
  public static SupportHook failOpen(SupportHook hook) {
    if (hook == null) return null;
    return candidate -> {
      try {
        return hook.supportFor(candidate);
      } catch (Exception e) {
        return null;
      }
    };
  }
}
