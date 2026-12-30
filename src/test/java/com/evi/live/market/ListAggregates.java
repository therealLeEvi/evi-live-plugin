package com.evi.live.market;

import static com.evi.live.market.MarketAggregates.*;

import java.util.*;

/**
 * The list-based ports of the bridge's readings. The plugin streams its archive instead ({@link MarketAggregates#build});
 * the tests hold the two against each other and against the recorded answers.
 */
public final class ListAggregates {
  private ListAggregates() {}

  /**
   * suggestions.mjs {@code robustPrices(hourlyBuckets, hours)}: null for no buckets or no qualifying item. The newest
   * ts is {@code max(0, every ts)}, and only buckets with {@code ts > newest - hours*3600} count.
   */
  public static Map<Integer, RobustPrice> robustPrices(List<HourBucket> buckets, int hours) {
    if (buckets == null || buckets.isEmpty()) return null;
    long newest = 0;
    for (HourBucket b : buckets) if (b != null) newest = Math.max(newest, b.ts);
    RobustAcc acc = new RobustAcc(newest - hours * HOUR, buckets.size());
    for (HourBucket b : buckets) acc.add(b);
    return acc.result();
  }

  /** priceArchive.mjs {@code readArchive} over buckets already in memory: ts in [from, to], the LAST per ts wins, oldest first. */
  public static List<HourBucket> readArchive(List<HourBucket> buckets, long fromTs, long toTs) {
    Map<Long, HourBucket> byTs = new LinkedHashMap<>();
    for (HourBucket b : buckets) if (b.ts >= fromTs && b.ts <= toTs) byTs.put(b.ts, b);
    List<HourBucket> out = new ArrayList<>(byTs.values());
    out.sort((x, y) -> Long.compare(x.ts, y.ts));
    return out;
  }

  /** server.mjs {@code robustPricesCached}'s build, at {@code nowMs}: never null (nothing is an empty map). */
  public static Map<Integer, RobustPrice> robustPricesAt(List<HourBucket> archive, long nowMs) {
    Map<Integer, RobustPrice> p = robustPrices(readArchive(archive, Math.floorDiv(nowMs, 1000) - ROBUST_PRICE_HOURS * HOUR, Long.MAX_VALUE),
      ROBUST_PRICE_HOURS);
    return p == null ? new TreeMap<>() : p;
  }

  /**
   * stretch.mjs {@code stretchBasis(hourlyBuckets, hours)}: never null. The newest ts is {@code max(0, every ts)}, and only
   * buckets with {@code ts > newest - hours*3600} count, as in {@link #robustPrices}.
   */
  public static Map<Integer, StretchBasis> stretchBasis(List<HourBucket> buckets, int hours) {
    if (buckets == null || buckets.isEmpty()) return new TreeMap<>();
    long newest = 0;
    for (HourBucket b : buckets) if (b != null) newest = Math.max(newest, b.ts);
    StretchAcc acc = new StretchAcc(newest - hours * HOUR, buckets.size());
    for (HourBucket b : buckets) acc.add(b);
    return acc.result();
  }

  /** server.mjs {@code stretchBasisCached}'s build, at {@code nowMs}: never null (nothing is an empty map). */
  public static Map<Integer, StretchBasis> stretchBasisAt(List<HourBucket> archive, long nowMs) {
    return stretchBasis(readArchive(archive, Math.floorDiv(nowMs, 1000) - STRETCH_HOURS * HOUR, Long.MAX_VALUE), STRETCH_HOURS);
  }

  /**
   * patience.mjs {@code patienceBasis(hourlyBuckets, hours)}: never null. The newest ts is {@code max(0, every ts)}, and only
   * buckets with {@code ts > newest - hours*3600} count.
   */
  public static Map<Integer, PatienceBasis> patienceBasis(List<HourBucket> buckets, int hours) {
    if (buckets == null || buckets.isEmpty()) return new TreeMap<>();
    long newest = 0;
    for (HourBucket b : buckets) if (b != null) newest = Math.max(newest, b.ts);
    PatienceAcc acc = new PatienceAcc(newest - hours * HOUR);
    for (HourBucket b : buckets) acc.add(b);
    return acc.result();
  }

  /**
   * server.mjs {@code patienceBasisCached}'s build, at {@code nowMs}: never null. It reads back TWO windows (48 hours) so the
   * newest 24 STORED hours are inside the read whatever the Wiki's lag; the basis then keeps only those 24.
   */
  public static Map<Integer, PatienceBasis> patienceBasisAt(List<HourBucket> archive, long nowMs) {
    return patienceBasis(readArchive(archive, Math.floorDiv(nowMs, 1000) - 2L * PATIENCE_HOURS * HOUR, Long.MAX_VALUE), PATIENCE_HOURS);
  }

  /** server.mjs {@code typicalVolumesCached}'s build, at {@code nowMs}. */
  public static Map<Integer, Long> typicalVolumesAt(List<HourBucket> archive, long nowMs) {
    List<HourBucket> window = readArchive(archive, Math.floorDiv(nowMs, 1000) - TYPICAL_VOLUME_HOURS * HOUR, Long.MAX_VALUE);
    TypicalAcc acc = new TypicalAcc(window.size());
    for (HourBucket b : window) acc.add(b);
    return acc.result();
  }

  /**
   * suggestions.mjs {@code volumeReadingFor}: how much traded in the latest hour, for SIZING. Null -- no reading,
   * constrains nothing -- when there is no hour or the item is ABSENT from it; otherwise the thinner side, where a
   * listed zero is a measured 0 and must constrain.
   */
  public static Long volumeReadingFor(HourBucket latestHour, int itemId) {
    if (latestHour == null) return null;
    int i = latestHour.indexOf(itemId);
    if (i < 0) return null;
    return Math.min(latestHour.highVolume(i), latestHour.lowVolume(i));
  }
}
