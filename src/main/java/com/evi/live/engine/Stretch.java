package com.evi.live.engine;

import static com.evi.live.Texts.text;
import static com.evi.live.engine.JsValues.*;
import lombok.*;
import com.evi.live.market.MarketAggregates;
import java.util.Map;

/**
 * A buy quoted far above the item's OWN usual price (bridge/stretch.mjs {@code stretchOf}, {@code stretchLine},
 * {@code stretchSentence}, and server.mjs's enrich): a card line and a sentence, NEVER a block, a demotion or a change of
 * pick. Pure.
 *
 * <p>Asked for on 15 Oct 2026 after a Tome of Earth (empty) was bought at 1.72m against weeks at ~1.10m. Measured first
 * (STRETCH-VERDICT-2026-10-15, private): with z = ln(buy / level) / move, buys at z >= 2 lost money more often, on real
 * trades and market-wide; a market-tier BLOCK was replayed the same day and failed, so this only warns. Dips (z below 0) are
 * the best-measured group and never speak. Fails open: no basis (thin data, a move of 0, before the first build) or a level
 * under {@link #STRETCH_PRICE_FLOOR} is no reading and no line.
 */
public final class Stretch {
  private Stretch() {}

  static final int STRETCH_Z = 2;
  static final long STRETCH_PRICE_FLOOR = 1000;

  /** {@code {level, abovePct}}: the usual price and how far above it, as a whole percent (at least 1). */
  @RequiredArgsConstructor
  static final class Reading {
    public final long level, abovePct;
  }

  /** stretchOf: null unless the price sits at least {@link #STRETCH_Z} of the item's typical daily moves above its level. */
  public static Reading of(MarketAggregates.StretchBasis basis, long buyPrice) {
    if (basis == null || !(buyPrice > 0) || !(basis.level >= STRETCH_PRICE_FLOOR) || !(basis.move > 0)) return null;
    if (!(StrictMath.log((double) buyPrice / basis.level) / basis.move >= STRETCH_Z)) return null;
    return new Reading(basis.level, Math.max(1, (long) jsRound(((double) buyPrice / basis.level - 1) * 100)));
  }

  /** stretchLine: the card line. */
  static String line(Reading r) { return text("above-usual", r.abovePct); }

  /** stretchSentence: a market-wide statement only, never a rate from anyone's own trades, never odds. */
  static String sentence(Reading r) {
    return text("price-above", r.abovePct, localeUs(r.level));
  }

  /**
   * stretch.mjs patientBidOf (2 Dec 2026): the bid the card leads with when the warning speaks -- the item's usual price,
   * beside the quote. Attached, never applied: buyPrice stays the quote every gate judged. Null when there is no reading
   * or the level is not below the quote.
   */
  public static final class Bid {
    public final long price, quickPrice, abovePct;
    final String message, caution;

    Bid(long price, long quickPrice, long abovePct) {
      this.price = price;
      this.quickPrice = quickPrice;
      this.abovePct = abovePct;
      this.message = text("usual-price", localeUs(quickPrice), abovePct);
      this.caution = PATIENT_BID_CAUTION;
    }
  }

  static final String PATIENT_BID_CAUTION = text("bid-may");

  static Bid bidOf(Reading r, long buyPrice) {
    if (r == null || !(buyPrice > 0)) return null;
    long price = r.level; // Math.floor of a whole number
    if (!(price >= 1) || !(price < buyPrice)) return null;
    return new Bid(price, buyPrice, r.abovePct);
  }

  /** patientBidSentence: after the stretch sentence. Market-wide, never odds, never a promise. */
  static String bidSentence(Bid b) {
    return text("bid-usual", localeUs(b.price));
  }

  /** patientBidWaiting: for a standing buy offer on a stretched item, instead of "the market moved away from your price". */
  static String bidWaiting(Bid b) {
    return text("market-above", b.abovePct, localeUs(b.price));
  }

  /** server.mjs's enrich, for one pick: on a buy with a reading, attach it and append the sentence. A null basis map is no warning. */
  static void apply(Pick s, Map<Integer, MarketAggregates.StretchBasis> basis) {
    if (s == null || !s.isBuy() || basis == null) return;
    Reading r = of(basis.get(s.itemId), s.buyPrice);
    if (r == null) return;
    s.stretch = r;
    s.reasoning = ((s.reasoning == null ? "" : s.reasoning) + " " + sentence(r)).trim();
    Bid bid = bidOf(r, s.buyPrice);
    if (bid != null) {
      s.patientBid = bid;
      s.reasoning = s.reasoning + " " + bidSentence(bid);
    }
  }
}
