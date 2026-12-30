package com.evi.live.engine;

import com.evi.live.journal.FifoMatcher;

/**
 * One suggestion as the tiers build it and the checks after them annotate it: the object {@code computeSuggestion},
 * {@code computeHoldingSuggestion} and {@code computeInventorySuggestion} return in bridge/suggestions.mjs, which
 * {@code pickWithForecast} and the server's enrichment then MUTATE (reasoning grows, a sell-support reading, a demotion,
 * a verdict, the headline profit are attached). It is mutable for exactly that reason: the JS order of those mutations is
 * part of the behaviour (a warning goes FIRST in the reasoning, a demotion note LAST), and a copy-on-write object would
 * hide which step wrote what.
 *
 * <p>Every field the JS leaves undefined is null here, and a null field is simply absent from the answer.
 *
 * <p>GP is a {@code long} everywhere a price or a price times a quantity is held, with ONE deliberate exception:
 * {@link #netIfSoldNow} is the double JS {@code Math.round} left. Since the maintainer's 7 Oct fix the holding tier folds minus
 * zero into zero, and the verdict prints any -0 handed to it as "0" (see {@link Verdict}); the field stays a double so a
 * vector carrying -0 still reaches it as the JS sees it. It is always a whole number.
 */
public final class Pick {
  public final int itemId;
  public final String name;
  /** "buy" or "sell". */
  public final String action;
  public final long quantity, buyPrice;
  /** Not final: the patient price on a holding below break-even replaces it (engine/Patience), as the JS writes sellPrice. */
  public long sellPrice;
  /** "personal", "holding" or "inventory" in the tiers ported so far ("market" and "scanner" later). */
  public final String source;

  /** The personal tier's flip count on the item (so the verdict can say "your N flips here"). */
  public Integer trades;
  String reasoning;
  /** The buy offer a holding came from, for the personal-use button; null when there is none. */
  public String buyId;
  /** Holding tier: never estimated, null when the cost basis is unknown. */
  public Long breakEvenPrice, lossIfSoldNow;
  /** Holding tier: what selling now nets after tax, a whole number (never -0 from the holding tier, see the class note); null when unknown. */
  Double netIfSoldNow;
  /** Holding tier: the position's sell listing ended while EVI was not watching (null for every other holding). */
  public FifoMatcher.EndedUnseenMark endedUnseen;
  /** Set by the caller when a holding was reconstructed from the journal rather than watched this session. */
  public Boolean persisted;

  /** The sell-support reading attached by the pick chain, whether or not anything was wrong with it. */
  SellSupport.Detail sellSupport;
  /** Set when this pick is shown only because nothing better passed the sell-support check. */
  Boolean demoted;
  /** An opaque forecast handed in by the forecast hook (off by default; plan decision 13). */
  public Object forecast, fillOutlook;

  // ------------------------------------------------------------------------------------- the enrichment (Verdict.enrich)
  Verdict.Result verdict;
  Long quotedProfit;
  /** The headline figure; null for idle stock, which has no cost basis to state a profit against. */
  Long expectedProfit;
  /** The fill-history reading the thin-market index carried, when there was one. */
  Integer fillHistoryHoursTraded, fillHistoryHours;
  /** The stretched-price reading (engine/Stretch), on a buy quoted far above the item's usual price; null otherwise. */
  public Stretch.Reading stretch;
  /** The patient bid (engine/Stretch), beside the quote on a buy the stretch warning speaks about; null otherwise. */
  public Stretch.Bid patientBid;
  /** The patient price (engine/Patience), on a holding whose quick sale is a loss; null otherwise. */
  public Patience.Reading patience;
  /** Set by the Auto step-down: the minimum this pick fell below. */
  Double belowUsualBar;

  public Pick(int itemId, String name, String action, long quantity, long buyPrice, long sellPrice, String source) {
    this.itemId = itemId;
    this.name = name;
    this.action = action;
    this.quantity = quantity;
    this.buyPrice = buyPrice;
    this.sellPrice = sellPrice;
    this.source = source;
  }

  boolean isBuy() { return "buy".equals(action); }
}
