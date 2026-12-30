package com.evi.live;

import static com.evi.live.Texts.text;
import com.evi.live.market.HourBucket;
import java.util.*;
import java.util.function.IntFunction;

/**
 * The larger window's Top movers tab (board H of the 10 Nov 2026 mock-up): which items' prices moved most over the last
 * 24 hours, both ways. Pure numbers, from the hourly all-items record the plugin already stores -- no request, and nothing
 * about the player. It STATES what was recorded: it is not a forecast and not advice.
 *
 * <p>How a move is measured, so that one stray print cannot make a mover:
 * <ul>
 *   <li>an hour's price is the middle of what buyers paid and sellers took, and only counts when BOTH sides traded;</li>
 *   <li>"now" is the median of those over the newest three stored hours, "before" the same three hours a day earlier;
 *       each needs at least two priced hours, or the item is left out (never estimated);</li>
 *   <li>each side's own move is measured over the same hours and shown beside it, because a few buyers overpaying lifts
 *       the middle while what sellers took never moved;</li>
 *   <li>only items at {@link #MIN_PRICE} gp or more now, with at least {@link #MIN_UNITS_DAY} units traded in the 24 hours.</li>
 * </ul>
 */
final class TopMovers {
  static final long MIN_PRICE = 100_000;
  /** Five an hour on average over the day. */
  static final long MIN_UNITS_DAY = 120;
  static final int WINDOW_HOURS = 3, MIN_PRICED_HOURS = 2, DAY_HOURS = 24, LIST = 7;
  /** How far back the hours must be read: the day, plus the earlier window. */
  static final int HOURS_BACK = DAY_HOURS + WINDOW_HOURS;
  /** The newest stored hour may be this many hours behind the last complete one (the Wiki publishes an hour late). */
  static final int MAX_BEHIND_HOURS = 3;
  /** With fewer of the day's 24 hours stored than this, units traded cannot be judged and nothing is listed. */
  static final int MIN_DAY_HOURS_STORED = 12;
  private static final int HOUR = PriceGraph.HOUR;

  static final String NOT_UP_TO_DATE = text("not-up-to-date");
  static final String NOT_ENOUGH = text("not-enough");

  static final class Mover {
    final int itemId;
    final String name;
    /** The price now and a day earlier (whole gp), and the move between them in percent. */
    final long price, before;
    final double changePct;
    /** How far each side moved on its own over the same hours, in percent: what buyers paid, and what sellers took. */
    final double buyersPct, sellersPct;

    Mover(int itemId, String name, long price, long before, double changePct, double buyersPct, double sellersPct) {
      this.buyersPct = buyersPct;
      this.sellersPct = sellersPct;
      this.itemId = itemId;
      this.name = name == null || name.isEmpty() ? "item " + itemId : name;
      this.price = price;
      this.before = before;
      this.changePct = changePct;
    }

    /** "+12.3%" / "-4.0%", always en-US. */
    String change() { return signed(changePct); }

    String buyers() { return "buyers " + signed(buyersPct); }

    String sellers() { return "sellers " + signed(sellersPct); }

    private static String signed(double pct) { return String.format(Locale.US, "%+.1f%%", pct == 0 ? 0.0 : pct); }
  }

  /** Largest rise first / largest fall first; at most {@link #LIST} each. */
  final List<Mover> rising, falling;
  /** The end (unix seconds) of the newest hour the lists were measured to; 0 with a problem. */
  final long asOf;
  /** How many of the day's 24 hours were stored. */
  final int dayHoursStored;
  /** Why there is nothing to list, or null. */
  final String problem;

  private TopMovers(List<Mover> rising, List<Mover> falling, long asOf, int dayHoursStored, String problem) {
    this.rising = Collections.unmodifiableList(rising);
    this.falling = Collections.unmodifiableList(falling);
    this.asOf = asOf;
    this.dayHoursStored = dayHoursStored;
    this.problem = problem;
  }

  static TopMovers unavailable(String why) { return new TopMovers(new ArrayList<>(), new ArrayList<>(), 0, 0, why); }

  /** What a level is taken of: the middle of the two sides, or one side alone. */
  private enum Of { MIDDLE, BUYERS, SELLERS }

  /** One hour's price, or NaN when either side did not trade (for one side alone too, so all three cover the same hours). */
  private static double price(HourBucket b, int itemId, Of of) {
    if (b == null) return Double.NaN;
    int row = b.indexOf(itemId);
    if (row < 0) return Double.NaN;
    long hi = b.avgHigh(row), lo = b.avgLow(row);
    if (hi == HourBucket.NONE || lo == HourBucket.NONE || hi <= 0 || lo <= 0) return Double.NaN;
    return of == Of.BUYERS ? hi : of == Of.SELLERS ? lo : (hi + lo) / 2.0;
  }

  /** The median of the priced hours of a window, or NaN with fewer than {@link #MIN_PRICED_HOURS}. */
  private static double level(Map<Long, HourBucket> byTs, long newest, int itemId, Of of) {
    double[] v = new double[WINDOW_HOURS];
    int n = 0;
    for (int i = 0; i < WINDOW_HOURS; i++) {
      double m = price(byTs.get(newest - (long) i * HOUR), itemId, of);
      if (!Double.isNaN(m)) v[n++] = m;
    }
    if (n < MIN_PRICED_HOURS) return Double.NaN;
    Arrays.sort(v, 0, n);
    return n % 2 == 1 ? v[n / 2] : (v[n / 2 - 1] + v[n / 2]) / 2.0;
  }

  /**
   * The movers as of the newest stored hour at or before the last complete one. {@code names} gives an item's name, or
   * null when it is not known (the list then says "item N").
   */
  static TopMovers of(List<HourBucket> buckets, long nowSec, IntFunction<String> names) {
    long end = Math.floorDiv(nowSec, HOUR) * HOUR - HOUR;
    Map<Long, HourBucket> byTs = new HashMap<>();
    long newest = Long.MIN_VALUE;
    if (buckets != null) for (HourBucket b : buckets) {
      if (b == null || b.ts > end || Math.floorMod(b.ts, HOUR) != 0) continue;
      byTs.put(b.ts, b);
      newest = Math.max(newest, b.ts);
    }
    if (newest < end - (long) MAX_BEHIND_HOURS * HOUR) return unavailable(NOT_UP_TO_DATE);
    int nowStored = 0, beforeStored = 0, dayStored = 0;
    for (int i = 0; i < WINDOW_HOURS; i++) {
      if (byTs.containsKey(newest - (long) i * HOUR)) nowStored++;
      if (byTs.containsKey(newest - (long) (DAY_HOURS + i) * HOUR)) beforeStored++;
    }
    for (int i = 0; i < DAY_HOURS; i++) if (byTs.containsKey(newest - (long) i * HOUR)) dayStored++;
    if (nowStored < MIN_PRICED_HOURS || beforeStored < MIN_PRICED_HOURS || dayStored < MIN_DAY_HOURS_STORED) return unavailable(NOT_ENOUGH);

    TreeSet<Integer> ids = new TreeSet<>();
    for (int i = 0; i < WINDOW_HOURS; i++) {
      HourBucket b = byTs.get(newest - (long) i * HOUR);
      if (b != null) for (int r = 0; r < b.size(); r++) ids.add(b.id(r));
    }
    List<Mover> up = new ArrayList<>(), down = new ArrayList<>();
    for (int id : ids) {
      double now = level(byTs, newest, id, Of.MIDDLE);
      if (Double.isNaN(now) || now < MIN_PRICE) continue;
      long dayEarlier = newest - (long) DAY_HOURS * HOUR;
      double before = level(byTs, dayEarlier, id, Of.MIDDLE);
      if (Double.isNaN(before) || before <= 0) continue;
      long units = 0;
      for (int i = 0; i < DAY_HOURS; i++) {
        HourBucket b = byTs.get(newest - (long) i * HOUR);
        int row = b == null ? -1 : b.indexOf(id);
        if (row >= 0) units += Math.max(0, b.highVolume(row)) + Math.max(0, b.lowVolume(row));
      }
      if (units < MIN_UNITS_DAY) continue;
      double pct = (now / before - 1) * 100;
      if (pct == 0) continue;
      String name = names == null ? null : names.apply(id);
      (pct > 0 ? up : down).add(new Mover(id, name, Math.round(now), Math.round(before), pct,
        (level(byTs, newest, id, Of.BUYERS) / level(byTs, dayEarlier, id, Of.BUYERS) - 1) * 100,
        (level(byTs, newest, id, Of.SELLERS) / level(byTs, dayEarlier, id, Of.SELLERS) - 1) * 100));
    }
    Comparator<Mover> byId = Comparator.comparingInt(m -> m.itemId);
    up.sort(Comparator.<Mover>comparingDouble(m -> -m.changePct).thenComparing(byId));
    down.sort(Comparator.<Mover>comparingDouble(m -> m.changePct).thenComparing(byId));
    return new TopMovers(new ArrayList<>(up.subList(0, Math.min(LIST, up.size()))), new ArrayList<>(down.subList(0, Math.min(LIST, down.size()))),
      newest + HOUR, dayStored, null);
  }
}
