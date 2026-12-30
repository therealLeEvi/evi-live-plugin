package com.evi.live;

import lombok.*;
import com.evi.live.inprocess.SuggestionOutcomes;
import com.evi.live.journal.*;
import com.google.gson.*;
import java.util.*;
import java.util.function.*;

/**
 * The item view's Ledger tab as plain facts: ONE character's own trades of ONE item, from the trade record the plugin already
 * keeps on this computer (the maintainer's design of 8 Nov 2026: one list, newest first, with totals above it, and the buys and
 * sells marked on the graph). PURE: no file, no thread, no network, no Swing.
 *
 * <p>WHAT IT STATES, and nothing it does not hold:
 * <ul>
 *   <li>every finished flip of the item (the same flips the profit line counts, plus imported ones, which are tagged as
 *       imported) with what was paid, what came back after tax, and the profit or loss -- the journal's own figures, never
 *       worked out again here;</li>
 *   <li>the sold part of a purchase that is not fully sold yet ("Sold 38 of 82"), with the record's own figures for those
 *       units. It counts in the totals here; the profit line counts it only once the rest is sold or the lot is closed;</li>
 *   <li>what is still held, running offers, cancelled offers that filled nothing, offers that ended while EVI was not
 *       watching (stated as that, never as a sale), and sales with no purchase on record (no profit is counted for those);</li>
 *   <li>suggestions EVI showed for the item that no offer followed.</li>
 * </ul>
 *
 * <p>ONE ACCOUNT, BY EQUALITY: every row is filtered on a non-null account id. An imported flip that names no account is the
 * one exception, and it is tagged "Imported". The tag "EVI suggestion" needs an offer the suggestion record links at the
 * suggested price (or one the player marked as taken); "Your own" is only said for an offer placed after that record begins,
 * so an older trade carries no tag rather than a guessed one. Nothing here predicts anything, and no total is phrased as odds.
 */
final class Ledger {
  /** Suggestions for the item that no offer followed are shown once per run: a new row only after this long without one. */
  static final long NOT_PLACED_GAP_MS = 6L * 3600 * 1000;
  /** The list shows at most this many rows, the newest; the totals always count everything. */
  static final int MAX_ROWS = 60;

  enum Kind { SOLD, SOLD_NO_PURCHASE, HOLDING, BUYING, SELLING, CANCELLED, ENDED_UNSEEN, NOT_PLACED }

  @RequiredArgsConstructor
  enum Tag {
    EVI("EVI suggestion"), OWN("Your own"), IMPORTED("Imported"), NONE(null);

    final String label;
  }

  /** One line of the list. {@code amount} is a finished flip's profit or loss, null for everything else. */
  @RequiredArgsConstructor
  static final class Row {
    final Kind kind;
    final String what, detail;
    final Long amount;
    /** Unix milliseconds; 0 when the record holds no time. */
    final long at;
    final Tag tag;


    boolean loss() { return amount != null && amount < 0; }
  }

  /** A trade on the graph. A sell that closed a flip also knows the buy it came from, for the thin line between the two. */
  @RequiredArgsConstructor
  static final class Mark {
    static final int BUY = 0, SELL_PROFIT = 1, SELL_LOSS = 2, SELL_PLAIN = 3;
    final int type;
    /** Unix seconds. */
    final long ts, price;
    /** The buy this sell closed (unix seconds and price); 0 when there is none to draw from. */
    final long fromTs, fromPrice;
  }

  @RequiredArgsConstructor
  static final class Totals {
    /** The sum of the flips that made a profit, and of those that made a loss (zero or negative). */
    final long profit, loss;
    final int flips, evi, own, imported;
    final long unitsSold, holding, holdingCost;
    /** Of {@code unitsSold}, the units of purchases that are not fully sold yet (in no flip, and not in {@code flips}). */
    final long partUnits;

    Totals(long profit, long loss, int flips, int evi, int own, int imported, long unitsSold, long holding, long holdingCost) {
      this(profit, loss, flips, evi, own, imported, unitsSold, holding, holdingCost, 0);
    }


    long net() { return profit + loss; }
  }

  /**
   * What the item view's profit block works from: this character's running sell listings of the item and what the units
   * in them cost, taken from the open purchases OLDEST FIRST -- the order the record books a finished listing in, so the
   * block agrees with the Ledger afterwards and does not move when a later buy fills. A buy still running is no purchase
   * yet and is left out. The tax is the journal's ({@link Tax}); nothing is estimated. The engine's break-even is worked
   * from the NEWEST purchase alone, so it describes these units only when {@link #onePrice}. Null in a ledger without a
   * known purchase.
   */
  @RequiredArgsConstructor
  static final class Stock {
    /** What was paid per unit for the units listed. Without a covered listing: the average over everything held ({@link CostBasis#held}). */
    final double unitCost;
    /** {@link #unitCost} is an average over purchases at different prices. */
    final boolean mixed;
    /** Every open purchase of this item was at the same price: the one case in which the engine's break-even is about these units. */
    final boolean onePrice;
    /** The units in open purchases that no FINISHED sale has taken: a running listing's sold units are still in it. */
    final long held;
    /** Units the running listings were placed for and have sold, all of them together. */
    final long listed, sold;
    /** What came back after tax for {@code sold}. */
    final long net;
    /** What {@code sold} cost, taken from the open purchases oldest first: the order the record books a finished listing in, so
     *  the figure does not move when a later buy fills. NaN when the open purchases do not cover them. */
    final double soldCost;
    /** What the units listed and not yet sold cost, from the purchases after those. NaN when the open purchases do not cover them. */
    final double restCost;
    /** The part of these purchases that earlier, finished listings sold, and the matcher's own profit on it. */
    final long soldBefore, madeBefore;
    /** An earlier listing of the purchases used here ended while EVI was not watching: they may be sold already, so no figure is certain. */
    final boolean endedUnseen;
    /** A running listing was not seen being placed. The matcher leaves such an offer out, so its sale never reaches the record. */
    final boolean placedUnseen;


    /** Every unit listed has a purchase on record. When not, no profit is worked out: part of it would be a guess. */
    boolean covered() { return listed <= held; }

    /** The record still has the listing the view was opened on as running. When not, what it sold is not known here. */
    boolean holds(ItemView.Target t) { return listed - sold >= Math.max(1, t.left); }

    /** What the sold units cost is on record. When not, no "made so far" is said. */
    boolean madeKnown() { return !Double.isNaN(soldCost); }

    /** The profit on the units sold so far, after tax. Only when {@link #madeKnown()}. */
    long made() { return madeBefore + Math.round(net - soldCost); }

    /** The profit on {@code units} more if every one of them sells at {@code ask}, after tax. */
    long at(int itemId, long units, long ask) { return Math.round(units * (ask - Tax.estimateUnitTax(itemId, ask) - restCost / (listed - sold))); }

    static Stock of(String account, int itemId, StoreState state) {
      CostBasis basis = CostBasis.held(state.autoOpenPositions, state.active, itemId, account);
      if (basis == null) return null;
      long listed = 0, sold = 0, net = 0, soldBefore = 0, madeBefore = 0;
      boolean placedUnseen = false, endedUsed = false, endedAny = false;
      for (Offer o : state.active) {
        if (o.itemId != itemId || !account.equals(o.account) || !"sell".equals(o.side())) continue;
        listed += o.total;
        if (!o.knownStart) placedUnseen = true;
        if (!(o.filled > 0)) continue;
        var p = Tax.saleProceeds(o);
        if (p == null) return null;   // no usable counter: say nothing rather than part of it
        sold += o.filled;
        net += p.net;
      }
      // The listed units, costed as the record will book them: oldest purchase first, the sold ones before the rest, a buy
      // still running left out.
      double soldCost = 0, restCost = 0, anyCost = Double.NaN, usedCost = Double.NaN;
      long soldLeft = sold, restLeft = Math.max(0, listed - sold), held = 0;
      boolean onePrice = true, mixed = false;
      for (FifoMatcher.OpenPosition p : state.autoOpenPositions) {
        if (p.itemId != itemId || !account.equals(p.account) || !(p.unitCost > 0) || !(p.remaining > 0)) continue;
        held += p.remaining;
        if (p.endedUnseen != null) endedAny = true;
        if (Double.isNaN(anyCost)) anyCost = p.unitCost;
        else if (p.unitCost != anyCost) onePrice = false;
        long forSold = Math.min(soldLeft, p.remaining), forRest = Math.min(restLeft, p.remaining - forSold);
        soldCost += forSold * p.unitCost;
        restCost += forRest * p.unitCost;
        soldLeft -= forSold;
        restLeft -= forRest;
        if (forSold + forRest > 0) {
          if (p.endedUnseen != null) endedUsed = true;
          if (Double.isNaN(usedCost)) usedCost = p.unitCost;
          else if (p.unitCost != usedCost) mixed = true;
        }
      }
      if (soldLeft > 0) soldCost = Double.NaN;
      if (soldLeft > 0 || restLeft > 0) restCost = Double.NaN;
      boolean walked = listed > 0 && !Double.isNaN(restCost);
      double unitCost = walked ? (soldCost + restCost) / listed : basis.unitCost;
      if (!walked) mixed = !onePrice || basis.quantity != held;
      for (FifoMatcher.OpenPosition p : state.autoOpenPositions) {
        if (p.itemId != itemId || !account.equals(p.account) || p.soldSoFar == null) continue;
        soldBefore += p.soldSoFar.quantity;
        madeBefore += p.soldSoFar.profit;
      }
      return new Stock(unitCost, mixed, onePrice, held, listed, sold, net, soldCost, restCost, soldBefore, madeBefore,
        listed > 0 ? endedUsed : endedAny, placedUnseen);
    }
  }

  /** For the profit block; null when nothing held has a known purchase. */
  final Stock stock;
  /** Newest first, at most {@link #MAX_ROWS}. */
  final List<Row> rows;
  /** How many rows the record holds for the item, shown or not. */
  final int rowCount;
  final List<Mark> marks;
  final Totals totals;
  /** Why there is nothing to show; null when there is a ledger. */
  final String problem;

  private Ledger(List<Row> rows, int rowCount, List<Mark> marks, Totals totals, Stock stock, String problem) {
    this.stock = stock;
    this.rows = Collections.unmodifiableList(rows);
    this.rowCount = rowCount;
    this.marks = Collections.unmodifiableList(marks);
    this.totals = totals;
    this.problem = problem;
  }

  static Ledger unavailable(String why) {
    return new Ledger(new ArrayList<>(), 0, new ArrayList<>(), new Totals(0, 0, 0, 0, 0, 0, 0, 0, 0), null, why);
  }

  private static String gp(long v) { return PriceGraph.gp(v); }

  private static long time(Offer o) {
    return o == null ? 0 : o.completedAt != null ? o.completedAt : o.updated != null ? o.updated : o.firstSeen != null ? o.firstSeen : 0;
  }

  /** What one unit actually traded at, as the offer's own counters say; the asked price when they say nothing. */
  private static long unitPrice(Offer o) { return o.filled > 0 && o.spent > 0 ? Math.round((double) o.spent / o.filled) : o.price; }

  /** A finite JSON number, else null. */
  private static Double number(JsonElement e) {
    if (e == null || !e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) return null;
    double d = e.getAsDouble();
    return Double.isFinite(d) ? d : null;
  }

  private static String string(JsonElement e) {
    return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isString() ? e.getAsString() : null;
  }

  /** The suggested price for the suggestion's own side, when the record holds a whole number. */
  private static Long suggestedPrice(JsonObject s) {
    Double p = number("buy".equals(string(s.get("action"))) ? s.get("buyPrice") : s.get("sellPrice"));
    return p == null || p != Math.floor(p) ? null : (long) (double) p;
  }

  /**
   * The suggestion record joined to the trade record for ONE character: only that account's suggestions against only that
   * account's offers. ({@link SuggestionOutcomes#join} itself matches on the item alone, so handing it every account's lines
   * would let one character's suggestion claim another character's offer.) Null in, null out.
   */
  static List<SuggestionOutcomes.Row> joinFor(String account, List<JsonObject> logged, Collection<Offer> offers, StoreState state,
                                              Predicate<String> wasAccepted) {
    if (account == null || logged == null || offers == null || state == null) return null;
    List<JsonObject> mine = new ArrayList<>();
    for (JsonObject s : logged) if (s != null && account.equals(string(s.get("account")))) mine.add(s);
    List<Offer> own = new ArrayList<>();
    for (Offer o : offers) if (o != null && account.equals(o.account)) own.add(o);
    return SuggestionOutcomes.join(mine, own, SuggestionOutcomes.Flip.of(state.flips, state.autoFlips), SuggestionOutcomes.TAKEN_WINDOW_MS, wasAccepted);
  }

  /**
   * @param account the character's account id; null gives {@link #unavailable}
   * @param offers  every offer the record holds ({@code Store.offers()})
   * @param joined  this character's suggestions joined to its offers ({@link #joinFor}); null or empty: no tags and
   *                no "suggested, not placed" rows
   */
  static Ledger of(String account, int itemId, StoreState state, Collection<Offer> offers, List<SuggestionOutcomes.Row> joined) {
    if (account == null) return unavailable("Log in to see your trades of this item.");
    if (state == null || offers == null) return unavailable("EVI's trade record is not loaded.");
    Map<String, Offer> byId = new HashMap<>();
    for (Offer o : offers) if (o != null && o.offerId != null) byId.put(o.offerId, o);

    // which offers EVI's own suggestion stands behind, and from when the suggestion record can say so at all
    Set<String> evi = new HashSet<>();
    long recordFrom = Long.MAX_VALUE;
    if (joined != null) for (SuggestionOutcomes.Row r : joined) {
      if (r == null || r.suggestion == null) continue;
      Double ts = number(r.suggestion.get("ts"));
      if (ts != null) recordFrom = Math.min(recordFrom, (long) (double) ts);
      if (r.offerId == null || r.attribution == null) continue;
      Double wanted = SuggestionOutcomes.suggestedPrice(r.suggestion, r.actualPrice); // the quote, or the patient bid when placed at it
      boolean atPrice = wanted != null && r.actualPrice != null && wanted == r.actualPrice.doubleValue();
      if ("observed".equals(r.attribution) || atPrice) evi.add(r.offerId);
    }
    final long from = recordFrom;
    Function<String, Tag> tagOf = id -> {
      if (id != null && evi.contains(id)) return Tag.EVI;
      Offer o = id == null ? null : byId.get(id);
      return o != null && o.firstSeen != null && o.firstSeen >= from ? Tag.OWN : Tag.NONE;
    };

    List<Row> rows = new ArrayList<>();
    List<Mark> marks = new ArrayList<>();
    long profit = 0, loss = 0, unitsSold = 0;
    int flips = 0, eviFlips = 0, ownFlips = 0, importedFlips = 0;
    Set<String> buyMarked = new HashSet<>();

    // finished flips: the FIFO matches and the reviewed ones (the set the profit line counts)
    List<Object[]> finished = new ArrayList<>();   // {buyId, sellIds, quantity, capital, netProceeds, profit, firstBuy, lastSell}
    for (FifoMatcher.AutoFlip f : state.autoFlips)
      if (f.itemId == itemId && account.equals(f.account)) finished.add(new Object[] {f.buyId, f.sellIds, f.quantity, f.capital, f.netProceeds, f.profit, f.firstBuy, f.lastSell});
    for (ManualFlip f : state.flips)
      if (f.itemId == itemId && account.equals(f.account)) finished.add(new Object[] {f.buyId, f.sellIdsOrSingle(), f.quantity, f.capital, f.netProceeds, f.profit, f.firstBuy, f.lastSell});
    for (Object[] f : finished) {
      String buyId = (String) f[0];
      @SuppressWarnings("unchecked") List<String> sellIds = (List<String>) f[1];
      long quantity = (Long) f[2], capital = (Long) f[3], net = (Long) f[4], p = (Long) f[5];
      Long firstBuy = (Long) f[6], lastSell = (Long) f[7];
      Tag tag = tagOf.apply(buyId);
      rows.add(new Row(Kind.SOLD, "Sold " + gp(quantity) + (p < 0 ? " · loss" : ""), "paid " + gp(capital) + ", got " + gp(net) + " after tax",
        p, lastSell != null ? lastSell : firstBuy != null ? firstBuy : 0, tag));
      flips++;
      unitsSold += quantity;
      if (p > 0) profit += p; else loss += p;
      if (tag == Tag.EVI) eviFlips++; else if (tag == Tag.OWN) ownFlips++;
      // the graph: where it was bought, where it was sold, and the line between
      Offer buy = buyId == null ? null : byId.get(buyId);
      long buyTs = buy != null ? time(buy) / 1000 : firstBuy != null ? firstBuy / 1000 : 0;
      long buyPrice = buy != null ? unitPrice(buy) : quantity > 0 ? Math.round((double) capital / quantity) : 0;
      if (buyTs > 0 && buyPrice > 0 && (buyId == null || buyMarked.add(buyId))) marks.add(new Mark(Mark.BUY, buyTs, buyPrice, 0, 0));
      long sold = 0, gross = 0;
      if (sellIds != null) for (String id : sellIds) {
        Offer s = id == null ? null : byId.get(id);
        if (s == null || !(s.filled > 0)) continue;
        sold += s.filled;
        gross += unitPrice(s) * s.filled;
      }
      if (sold > 0 && lastSell != null)
        marks.add(new Mark(p < 0 ? Mark.SELL_LOSS : Mark.SELL_PROFIT, lastSell / 1000, Math.round((double) gross / sold), buyTs, buyPrice));
    }
    // imported flips: another tracker's record of trades EVI never saw. Listed and counted, tagged, never drawn.
    // One that EVI did see (both were running) is the finished flip above already, and is not counted a second time.
    List<Object[]> unclaimed = new ArrayList<>(finished);
    for (ImportedFlip f : state.importedFlips) {
      if (f.itemId != itemId || !(f.account == null || account.equals(f.account))) continue;
      Object[] same = null;
      for (Object[] o : unclaimed)
        if (ImportedFlip.sameTrade(itemId, f.quantity, f.lastSell, itemId, (Long) o[2], (Long) o[7])
          && (same == null || Math.abs((Long) o[7] - f.lastSell) < Math.abs((Long) same[7] - f.lastSell))) same = o;
      if (same != null) {
        unclaimed.remove(same);
        continue;
      }
      rows.add(new Row(Kind.SOLD, "Sold " + gp(f.quantity) + (f.profit < 0 ? " · loss" : ""), "paid " + gp(f.capital) + ", got " + gp(f.netProceeds) + " after tax",
        f.profit, f.lastSell, Tag.IMPORTED));
      flips++;
      importedFlips++;
      unitsSold += f.quantity;
      if (f.profit > 0) profit += f.profit; else loss += f.profit;
    }

    // running offers
    Set<String> running = new HashSet<>();
    for (Offer o : state.active) {
      if (o.itemId != itemId || !account.equals(o.account)) continue;
      running.add(o.offerId);
      boolean buy = "buy".equals(o.side());
      rows.add(new Row(buy ? Kind.BUYING : Kind.SELLING, (buy ? "Buying " : "Selling ") + gp(o.total),
        gp(o.filled) + " of " + gp(o.total) + (buy ? " filled" : " sold") + ", at " + gp(o.price), null, o.firstSeen != null ? o.firstSeen : 0, tagOf.apply(o.offerId)));
    }
    // what is still held. A running buy's filled units are held too, and are counted, but its row above already says so.
    long holding = 0, partUnits = 0;
    double holdingCost = 0;
    for (FifoMatcher.OpenPosition p : state.autoOpenPositions) {
      if (p.itemId != itemId || !account.equals(p.account)) continue;
      holding += p.remaining;
      holdingCost += p.unitCost * p.remaining;
      Offer buy = p.buyId == null ? null : byId.get(p.buyId);
      long ts = buy != null ? time(buy) : p.firstSeen != null ? p.firstSeen : 0;
      if (ts > 0 && p.unitCost > 0 && (p.buyId == null || buyMarked.add(p.buyId))) marks.add(new Mark(Mark.BUY, ts / 1000, Math.round(p.unitCost), 0, 0));
      // the part of this purchase already sold: the matcher's own figures for those units, counted here although the
      // flip is not finished (the profit line waits for the rest)
      var part = p.soldSoFar;
      if (part != null && part.quantity > 0) {
        long soldAt = part.lastSell != null ? part.lastSell : ts;
        rows.add(new Row(Kind.SOLD, "Sold " + gp(part.quantity) + " of " + gp(p.totalQty) + (part.profit < 0 ? " · loss" : ""),
          "paid " + gp(part.capital) + ", got " + gp(part.netProceeds) + " after tax · the other " + gp(p.remaining) + " not sold yet",
          part.profit, soldAt, tagOf.apply(p.buyId)));
        unitsSold += part.quantity;
        partUnits += part.quantity;
        if (part.profit > 0) profit += part.profit; else loss += part.profit;
        long sold = 0, gross = 0;
        for (String id : part.sellIds) {
          Offer s = id == null ? null : byId.get(id);
          if (s == null || !(s.filled > 0)) continue;
          sold += s.filled;
          gross += unitPrice(s) * s.filled;
        }
        if (sold > 0 && soldAt > 0)
          marks.add(new Mark(part.profit < 0 ? Mark.SELL_LOSS : Mark.SELL_PROFIT, soldAt / 1000, Math.round((double) gross / sold), ts / 1000, Math.round(p.unitCost)));
      }
      if (p.buyId != null && running.contains(p.buyId)) continue;
      String paid = p.unitCost == Math.floor(p.unitCost) ? "at " + gp((long) p.unitCost) + " each" : "paid " + gp(Math.round(p.unitCost * p.remaining));
      rows.add(new Row(Kind.HOLDING, "Bought " + gp(p.remaining), paid + " · holding"
        + (p.partiallySold ? ", the rest of this buy is sold" : "")
        + (p.endedUnseen != null ? " · a listing of it ended while EVI was not watching" : ""), null, ts, tagOf.apply(p.buyId)));
    }
    // offers that ended while EVI was not watching: stated as that, never as a sale
    Set<String> unseen = new HashSet<>();
    for (StoreState.EndedUnseenOffer u : state.endedUnseen) {
      Offer o = byId.get(u.offerId);
      if (o == null || o.itemId != itemId || !account.equals(o.account) || !unseen.add(o.offerId)) continue;
      rows.add(new Row(Kind.ENDED_UNSEEN, ("buy".equals(o.side()) ? "Buy offer" : "Listing") + " ended unseen",
        gp(o.total) + " at " + gp(o.price) + ", " + gp(o.filled) + " filled when EVI last saw it. EVI was not watching when it ended.", null, u.at, tagOf.apply(o.offerId)));
    }
    // cancelled with nothing filled (a cancelled offer that did fill is a lot or a flip above)
    for (Offer o : offers) {
      if (o == null || o.itemId != itemId || !account.equals(o.account) || o.filled != 0) continue;
      if (!"CANCELLED_BUY".equals(o.state) && !"CANCELLED_SELL".equals(o.state)) continue;
      rows.add(new Row(Kind.CANCELLED, "CANCELLED_BUY".equals(o.state) ? "Cancelled buy" : "Cancelled sell",
        gp(o.total) + " at " + gp(o.price) + " · 0 filled", null, time(o), tagOf.apply(o.offerId)));
    }
    // sales with no purchase on record: a drop, or stock bought before EVI was watching. No profit is counted for them.
    for (FifoMatcher.UnmatchedSell u : state.autoUnmatchedSells) {
      Offer o = u.offer;
      if (o == null || o.itemId != itemId || !account.equals(o.account)) continue;
      long q = u.unmatchedQty != null ? u.unmatchedQty : o.filled;
      if (!(q > 0)) continue;
      rows.add(new Row(Kind.SOLD_NO_PURCHASE, "Sold " + gp(q), "at " + gp(unitPrice(o)) + " · no purchase on record, so no profit is counted", null, time(o), Tag.NONE));
      if (time(o) > 0) marks.add(new Mark(Mark.SELL_PLAIN, time(o) / 1000, unitPrice(o), 0, 0));
    }
    // suggestions for the item that no offer followed, one row per run of them
    if (joined != null) {
      long lastAt = Long.MIN_VALUE;
      String lastAction = null;
      int open = -1;
      for (SuggestionOutcomes.Row r : joined) {   // oldest first, as the record is
        if (r == null || r.suggestion == null || r.taken) continue;
        JsonObject s = r.suggestion;
        Double id = number(s.get("itemId")), ts = number(s.get("ts")), quantity = number(s.get("quantity"));
        String action = string(s.get("action"));
        Long price = suggestedPrice(s);
        if (id == null || id != itemId || ts == null || !account.equals(string(s.get("account"))) || price == null || quantity == null) continue;
        if (!"buy".equals(action) && !"sell".equals(action)) continue;
        long at = (long) (double) ts;
        Row row = new Row(Kind.NOT_PLACED, "Suggested, not placed", ("buy".equals(action) ? "Buy " : "Sell ") + gp((long) (double) quantity) + " at " + gp(price), null, at, Tag.NONE);
        if (open >= 0 && action.equals(lastAction) && at - lastAt <= NOT_PLACED_GAP_MS) rows.set(open, row);   // the same run: keep its latest
        else { rows.add(row); open = rows.size() - 1; }
        lastAt = at;
        lastAction = action;
      }
    }

    List<Row> sorted = new ArrayList<>(rows);
    sorted.sort((a, b) -> Long.compare(b.at, a.at));   // newest first; a stable sort keeps the order above for equal times
    int count = sorted.size();
    if (sorted.size() > MAX_ROWS) sorted = new ArrayList<>(sorted.subList(0, MAX_ROWS));
    return new Ledger(sorted, count, marks, new Totals(profit, loss, flips, eviFlips, ownFlips, importedFlips, unitsSold, holding, Math.round(holdingCost), partUnits),
      Stock.of(account, itemId, state), null);
  }

  /** "+12,300" / "-4,100" / "0": a profit or loss with its sign. */
  static String signed(long v) { return (v > 0 ? "+" : "") + gp(v); }

  /** How the flips divide, for the tooltip of the count: only the parts that are not zero. */
  static String flipsSplit(Totals t) {
    List<String> parts = new ArrayList<>();
    if (t.evi > 0) parts.add(t.evi + " from EVI's suggestions");
    if (t.own > 0) parts.add(t.own + " your own");
    if (t.imported > 0) parts.add(t.imported + " imported");
    int other = t.flips - t.evi - t.own - t.imported;
    if (other > 0) parts.add(other + " from before EVI's suggestion record begins");
    return parts.isEmpty() ? null : String.join(", ", parts);
  }
}
