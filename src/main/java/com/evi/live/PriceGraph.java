package com.evi.live;

import lombok.*;
import com.evi.live.market.HourBucket;
import java.util.*;

/**
 * The price graph's numbers, with no Swing in them (the item view of the 8-10 Nov 2026 mock-up, board G; stage 1: the
 * Market side from the plugin's own hourly archive). Everything here STATES what the archive recorded: there is no
 * forecast line, no smoothing and no filled-in gap. An hour nobody traded in is an empty slot, drawn as a break.
 *
 * <p>Market-wide data only (the all-items hourly record every player's plugin stores); nothing about the player.
 */
final class PriceGraph {
  private PriceGraph() { }

  static final int HOUR = 3600;
  /** A five-minute period, and how many of them the plugin keeps (24 hours). */
  static final int FIVE = 300;
  static final int FIVE_SLOTS = 288;

  /**
   * The three range buttons (the approved board: 6h / 24h / 7d). The two short ones are drawn in five-minute bars when the
   * plugin holds five-minute prices for them, and in hourly bars otherwise (the setting off, or nothing stored yet); the week
   * is always hourly.
   */
  @RequiredArgsConstructor
  enum Range {
    SIX_HOURS("6h", 6, "6h ago", true), DAY("24h", 24, "24h ago", true), WEEK("7d", 168, "7 days ago", false);

    final String label;
    final int hours;
    final String start;
    final boolean fine;
  }

  /**
   * The bars a range is drawn from: the five-minute series when the range is a short one and at least one of its periods is
   * stored, else the hourly one. Null when there is no hourly series either.
   */
  static Series forRange(Range r, Series week, Series five) {
    if (r.fine && five != null) {
      Series t = five.tail(r.hours * (HOUR / FIVE));
      if (t.storedHours() > 0) return t;
    }
    return week == null ? null : week.tail(r.hours);
  }

  /**
   * One item's hours, oldest first, one slot per hour whether or not the archive holds it. {@code hi} is what buyers paid
   * (the hour's average instant-buy price), {@code lo} what sellers took; 0 = nothing recorded on that side that hour.
   * {@code vol} is units traded on both sides. {@code stored} says whether the archive had that hour at all.
   */
  @RequiredArgsConstructor
  static final class Series {
    final long endTs;          // the start (unix seconds) of the newest slot
    final int step;            // seconds per slot: HOUR or FIVE
    final long[] hi, lo, vol;
    final boolean[] stored;


    int size() { return hi.length; }

    long ts(int i) { return endTs - (long) (size() - 1 - i) * step; }

    /** The newest {@code slots} slots (the whole series when it is no longer than that). */
    Series tail(int slots) {
      int n = Math.min(slots, size()), from = size() - n;
      return new Series(endTs, step, Arrays.copyOfRange(hi, from, size()), Arrays.copyOfRange(lo, from, size()),
        Arrays.copyOfRange(vol, from, size()), Arrays.copyOfRange(stored, from, size()));
    }

    /** How many slots the plugin holds (the name says hours; for a five-minute series they are periods). */
    int storedHours() {
      int n = 0;
      for (boolean b : stored) if (b) n++;
      return n;
    }

    /**
     * Slots not stored, leaving out the newest two: the Wiki publishes a period some minutes after it closes, so the right
     * edge is always a little behind and is not a gap worth naming.
     */
    int missing() {
      int n = 0;
      for (int i = 0; i < size() - 2; i++) if (!stored[i]) n++;
      return n;
    }

    long unitsTraded() {
      long sum = 0;
      for (long v : vol) sum += v;
      return sum;
    }

    boolean hasPrices() {
      for (int i = 0; i < size(); i++) if (hi[i] > 0 || lo[i] > 0) return true;
      return false;
    }

    /** The newest slot with a print on that side among the last three, or -1: "the last hour" must not be days old. */
    int lastPriced(long[] side) {
      for (int i = size() - 1; i >= Math.max(0, size() - 3); i--) if (side[i] > 0) return i;
      return -1;
    }
  }

  /**
   * {@code hours} slots ending at the last COMPLETE hour before {@code nowSec}. Buckets outside the window, or with no row
   * for the item, leave their slot empty; a missing average ({@link HourBucket#NONE}) or a non-positive one is 0.
   */
  static Series series(List<HourBucket> buckets, int itemId, long nowSec, int hours) { return series(buckets, itemId, nowSec, hours, HOUR); }

  /** The same for any period length: {@code slots} slots of {@code step} seconds ending at the last complete one. */
  static Series series(List<HourBucket> buckets, int itemId, long nowSec, int slots, int step) {
    final int HOUR = step, hours = slots;   // the body below is written in hours; here an "hour" is one period
    long end = Math.floorDiv(nowSec, HOUR) * HOUR - HOUR;
    long[] hi = new long[hours], lo = new long[hours], vol = new long[hours];
    boolean[] stored = new boolean[hours];
    if (buckets != null) for (HourBucket b : buckets) {
      if (b == null) continue;
      long back = end - b.ts;
      if (back < 0 || back % HOUR != 0) continue;
      long slotsBack = back / HOUR;
      if (slotsBack >= hours) continue;
      int slot = hours - 1 - (int) slotsBack;
      stored[slot] = true;
      int row = b.indexOf(itemId);
      if (row < 0) continue;
      hi[slot] = positive(b.avgHigh(row));
      lo[slot] = positive(b.avgLow(row));
      vol[slot] = Math.max(0, b.highVolume(row)) + Math.max(0, b.lowVolume(row));
    }
    return new Series(end, step, hi, lo, vol, stored);
  }

  private static long positive(long v) { return v == HourBucket.NONE || v <= 0 ? 0 : v; }

  /** The vertical scale: every printed price and every line drawn across the graph, plus 6% of room either side. */
  @RequiredArgsConstructor
  static final class Frame {
    final double min, max;


    /** The pixel row of a price between {@code top} (the highest price) and {@code bottom}. */
    double y(long price, double top, double bottom) { return top + (1 - (price - min) / (max - min)) * (bottom - top); }
  }

  /** Null when there is nothing to scale to (no print in the range and no line). {@code lines}: non-positive = absent. */
  static Frame frame(Series s, long... lines) {
    long mn = Long.MAX_VALUE, mx = Long.MIN_VALUE;
    for (int i = 0; i < s.size(); i++) {
      for (long v : new long[] {s.hi[i], s.lo[i]}) if (v > 0) { mn = Math.min(mn, v); mx = Math.max(mx, v); }
    }
    if (lines != null) for (long v : lines) if (v > 0) { mn = Math.min(mn, v); mx = Math.max(mx, v); }
    if (mn == Long.MAX_VALUE) return null;
    double pad = (mx - mn) * 0.06;
    if (pad <= 0) pad = Math.max(1, mx * 0.01);   // one flat price: still give the line a band to sit in
    return new Frame(mn - pad, mx + pad);
  }

  /** Always en-US grouping, whatever the machine's locale (the card's total cost is pinned the same way). */
  static String gp(long v) { return String.format(Locale.US, "%,d", v); }

  /** "1h bars · 4,210 traded", or "5m bars · ..." for a five-minute series. */
  static String caption(Series s) { return (s.step == FIVE ? "5m" : "1h") + " bars · " + gp(s.unitsTraded()) + " traded"; }
}
