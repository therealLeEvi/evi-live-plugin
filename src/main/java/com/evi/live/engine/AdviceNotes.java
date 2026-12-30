package com.evi.live.engine;

import com.evi.live.journal.*;
import com.evi.live.market.LatestPrices;
import java.util.*;
import java.util.function.IntFunction;

/**
 * The advice channel the plugin draws under "Active offers": server.mjs's {@code relistAdvice} array, composed for ONE
 * account, in the bridge's order -- crash notes, then sell-below-break-even, margin-gone buys, relist advice, buy progress
 * and holdings. Pure: the account's view, the prices, the pace and the crash watch are handed in.
 *
 * <p>ACCOUNT SCOPING HOLDS BY CONSTRUCTION. Everything this class (and every module it composes) knows about offers,
 * positions and cost basis comes from one {@link AccountView}, built once per poll for the account the poll names. There is
 * no journal state here at all -- no {@code state().active}, no {@code autoOpenPositions}, no other account's lots -- so no
 * line below can widen to another account however it is edited. A poll with no account gets {@link AccountView#nobody()}
 * and therefore no advice (the 6 Oct pure/main bug, fixed in JS first). The only other inputs are MARKET-WIDE by nature
 * and named so: /latest and the crash watch.
 *
 * <p>Each module's own answer is TRIMMED to the fields the server sends (only the relist notes go out whole), so the
 * notes here are exactly the JSON the plugin parses.
 *
 * <p>CORRELATION IS NOT HERE AND NOT PORTED (a documented seam): the bridge's correlation gate needs more than 60 six-hour
 * blocks of archive (over 15 days) while the plugin keeps 14, so it could never arm. When retention allows, it plugs into
 * {@link PickChain.Options#correlationFor}, which every chain already honours.
 */
public final class AdviceNotes {
  private AdviceNotes() {}

  /** The inputs of one poll's advice. Everything may be null; a null view is {@link AccountView#nobody()}. */
  static final class Inputs {
    /** The poll's account, as {@link AccountView#of} built it: its offers, lots and cost basis, and nothing else's. */
    AccountView view;
    /** MARKET-WIDE: /latest as the bridge last fetched it (null: no prices -- no market-relative advice, holdings unpriced). */
    LatestPrices marketLatest;
    /** The player's pace in minutes (null: none set -- relist falls back to 1440, buy progress says nothing). */
    Double targetDurationMinutes;
    /** Items slotFill already says "may not fill in time" about ({@code likelyToFillInTime === false}). */
    Set<Integer> slowFillItemIds;
    /** The item this poll suggests (null: none), which the holdings lines skip. */
    Integer suggestedItemId;
    /** MARKET-WIDE: the crash watch (null: none running, so no crash notes). */
    public CrashWatch crashWatch;
    /** The clock, in ms. */
    double now;
    /**
     * The patient price (engine/Patience) for an item id, judged at the player's REAL pace, or null where that rule does not
     * speak; null for none at all. A FUNCTION of market data, not a map, so these inputs still carry no collection a journal
     * record could ride in on (scopingHoldsByConstruction): Relist asks it only about this account's own listings.
     */
    public IntFunction<Long> patience;
  }

  /** relistAdvice: [...crashNotes, ...sellNotes, ...buyNotes, ...relist, ...buyProgressNotes, ...holdingNotes]. */
  static List<AdviceNote> compose(Inputs in) {
    AccountView view = in.view == null ? AccountView.nobody() : in.view;

    List<AdviceNote> sellNotes = new ArrayList<>();
    for (AdviceNote n : SellAdvice.forAccount(view)) {
      var t = new AdviceNote(n.itemId);
      t.message = n.message;
      t.belowBreakEven = true;
      sellNotes.add(t);
    }

    List<AdviceNote> buyNotes = new ArrayList<>();
    for (AdviceNote n : BuyAdvice.forAccount(view, in.marketLatest)) {
      var t = new AdviceNote(n.itemId);
      t.name = n.name;
      t.message = n.message;
      t.belowBreakEven = false;
      buyNotes.add(t);
    }

    List<AdviceNote> relist = Relist.forAccount(view, in.marketLatest, in.targetDurationMinutes != null ? in.targetDurationMinutes : 1440, in.now,
      in.patience);

    List<AdviceNote> progressNotes = new ArrayList<>();
    for (AdviceNote n : BuyProgress.forAccount(view, in.targetDurationMinutes, in.slowFillItemIds == null ? new HashSet<>() : in.slowFillItemIds, in.now)) {
      AdviceNote t = card(n);
      t.belowBreakEven = false;
      progressNotes.add(t);
    }

    List<AdviceNote> holdingNotes = new ArrayList<>();
    for (AdviceNote n : HoldingsAdvice.forAccount(view, in.marketLatest, in.suggestedItemId)) {
      AdviceNote t = card(n);
      t.holding = true;
      t.belowBreakEven = false;
      t.buyId = n.buyId;                                  // the lot, for the line menu; absent with no id
      holdingNotes.add(t);
    }

    List<AdviceNote> out = in.crashWatch == null ? new ArrayList<>() : in.crashWatch.notes(view);
    out.addAll(sellNotes);
    out.addAll(buyNotes);
    out.addAll(relist);
    out.addAll(progressNotes);
    out.addAll(holdingNotes);
    return out;
  }

  /** {itemId, name, message, level, label, figures}: the card fields the server keeps from a module's note. */
  private static AdviceNote card(AdviceNote n) {
    var t = new AdviceNote(n.itemId);
    t.name = n.name;
    t.message = n.message;
    t.level = n.level;
    t.label = n.label;
    t.figures = n.figures;
    return t;
  }

  /**
   * {@code Object.fromEntries(offers.map(o => [String(o.itemId), lookupItemPrice(latest, o.itemId)]).filter(([, p]) => p))}:
   * MARKET-WIDE prices, keyed only by the items of the offers given (a view's own).
   */
  static Map<Integer, AdviceNote.Price> pricesFor(LatestPrices marketLatest, List<Offer> offers) {
    Map<Integer, AdviceNote.Price> out = new LinkedHashMap<>();
    for (Offer o : offers) {
      ItemPrice p = Prices.lookupItemPrice(marketLatest, o.itemId);
      if (p != null) out.put(o.itemId, AdviceNote.Price.of(p));
    }
    return out;
  }

}
