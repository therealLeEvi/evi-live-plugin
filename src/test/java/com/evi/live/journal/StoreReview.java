package com.evi.live.journal;

import com.google.gson.*;
import java.util.*;
import java.util.function.Supplier;
import lombok.*;

/**
 * The journal actions only the old scanner page had: matching a buy and its sales by hand, recording a past purchase, and
 * undoing either. The plugin has no screen for them, so they live with the tests, which need them to write the records a
 * journal may already hold ({@link Store} still reads every one).
 */
final class StoreReview {
  private StoreReview() {}

  static Store.PersonalUseItemReply markPersonalUseItem(Store s, int itemId, boolean personal, Long kept) {
    JsonObject a = new JsonObject();
    a.addProperty("itemId", itemId);
    a.addProperty("personal", personal);
    if (kept != null) a.addProperty("kept", kept);
    return s.markPersonalUseItem(a);
  }

  /** The Java-only refusal in recordPurchase (see there). */
  static final String TOO_LARGE_TO_RECORD =
    "That purchase is too large to record: its total cost is past 9,007,199,254,740,991 GP, the most EVI can count exactly";

  /** recordPurchase's reply: {removed} | {recorded:0, offerId, duplicate:true} | {recorded:1, offerId, cost}. */
  @RequiredArgsConstructor
  public static final class RecordResult {
    public final Integer removed;
    public final Integer recorded;
    public final String offerId;
    public final Boolean duplicate;
    public final Long cost;

  }

  /**
   * A purchase EVI did not see, told to it afterwards: stored as exactly that (recorded:true), never
   * disguised as an observation, and nothing in it estimated. Undone with remove:true and its offerId.
   */
  static RecordResult recordPurchase(Store s, JsonObject a, long now) {
    if (a.has("remove") && Js.isBoolean(a.get("remove")) && a.get("remove").getAsBoolean()) {
      String offerId = Js.string(a.get("offerId"));
      if (offerId == null || !offerId.startsWith("recorded:")) throw new JournalException("Name the recorded purchase to remove");
      if (!s.offers.containsKey(offerId)) return new RecordResult(0, null, null, null, null);
      s.append(new JournalRecord.PurchaseRecordRemoved(offerId));
      return new RecordResult(1, null, null, null, null);
    }
    if (!Js.integer(a.get("itemId"), 1, Js.INT32_MAX)) throw new JournalException("A recorded purchase needs an item id");
    String name = Js.string(a.get("name"));
    if (name == null || name.isEmpty() || name.length() > 150) throw new JournalException("A recorded purchase needs the item name");
    if (!Js.integer(a.get("quantity"), 1, Js.INT32_MAX)) throw new JournalException("Quantity must be a whole number of at least one");
    if (!Js.integer(a.get("unitPrice"), 1, Js.INT32_MAX)) throw new JournalException("Price each must be a whole number of at least one gp");
    if (!Js.integer(a.get("at"), Tax.TAX_ERA_START_MS, now)) throw new JournalException("The purchase time must be in the past, and after 30 May 2025");
    int itemId = (int) (double) Js.number(a.get("itemId"));
    long quantity = (long) (double) Js.number(a.get("quantity"));
    long unitPrice = (long) (double) Js.number(a.get("unitPrice"));
    long at = (long) (double) Js.number(a.get("at"));
    // JAVA ONLY, and the one place this port refuses what the bridge accepts: a total cost past 2^53 - 1
    // (9,007,199,254,740,991 gp), which JS can no longer hold exactly and Java's running totals could
    // eventually carry past 2^63. Each factor is already capped at 2^31 - 1; a real Grand Exchange trade
    // is under 2.2e12 (max cash plus every platinum token), more than four thousand times below this.
    if (!Js.isSafe(Js.multiply(unitPrice, quantity))) throw new JournalException(TOO_LARGE_TO_RECORD);
    String given = Js.string(a.get("offerId"));
    String id = given != null && !given.isEmpty() && given.startsWith("recorded:") ? given
      : "recorded:" + itemId + ":" + at + ":" + unitPrice + ":" + quantity;
    if (s.offers.containsKey(id)) return new RecordResult(null, 0, id, Boolean.TRUE, null);
    String account = Js.string(a.get("account"));
    account = account != null && !account.isEmpty() ? (account.length() > 80 ? account.substring(0, 80) : account) : "recorded";
    s.append(new JournalRecord.PurchaseRecorded(id, itemId, name, quantity, unitPrice, at, account));
    return new RecordResult(null, 1, id, null, Js.multiply(unitPrice, quantity));
  }

  /**
   * Manual review: match a finished buy to the later finished sales of the same account and item. Proceeds
   * are the exact tax calculation unless the sales filled at mixed prices, when the player must state
   * them. newId stands in for randomUUID so a test can pin it.
   */
  static ManualFlip confirm(Store store, JsonObject a, long now, Supplier<String> newId) {
    JsonElement sellIdsEl = a.get("sellIds");
    List<JsonElement> ids = new ArrayList<>();
    boolean isArray;
    if (sellIdsEl == null || sellIdsEl.isJsonNull()) {
      isArray = true;
      ids.add(a.get("sellId"));
    } else {
      isArray = sellIdsEl.isJsonArray();
      if (isArray) for (JsonElement e : sellIdsEl.getAsJsonArray()) ids.add(e);
    }
    Set<String> distinct = new HashSet<>();
    boolean bad = !isArray || ids.isEmpty() || ids.size() > 100;
    for (JsonElement e : ids) {
      if (bad) break;
      bad = !Packet.id(e);
      if (!bad) distinct.add(e.getAsString());
    }
    if (bad || distinct.size() != ids.size()) throw new JournalException("Choose distinct completed sales");
    String buyId = store.resolve(Js.string(a.get("buyId")));
    if (store.personalUse.contains(buyId))
      throw new JournalException("That purchase is marked as personal use, so it is not a flip. Unmark it first if it really was one.");
    List<String> sorted = new ArrayList<>();
    for (JsonElement e : ids) sorted.add(store.resolve(e.getAsString()));
    Collections.sort(sorted); // String order is UTF-16 code unit order, as Array.prototype.sort's default
    if (new HashSet<>(sorted).size() != sorted.size()) throw new JournalException("Choose distinct completed sales");
    for (ManualFlip f : store.flips) {
      if (f.isReopened() || !Objects.equals(f.buyId, buyId)) continue;
      List<String> theirs = new ArrayList<>(f.sellIdsOrSingle());
      theirs.sort(StoreReview::jsDefaultCompare);
      if (!theirs.equals(sorted)) continue;
      if (f.isRemoved()) throw new JournalException("This flip was removed. Restore it before reusing this match.");
      return f;
    }
    Offer b = buyId == null ? null : store.offers.get(buyId);
    List<Offer> sales = new ArrayList<>();
    for (String id : sorted) sales.add(store.offers.get(id));
    for (Offer s : sales) {
      if (s == null || b == null || !"sell".equals(s.side()) || !s.finished() || s.filled < 1 || !Objects.equals(s.account, b.account)
        || s.itemId != b.itemId || lessJs(s.firstSeen, b.completedAt))
        throw new JournalException("Choose later completed sales for the same account/item");
    }
    long filledSum = 0, firstSeen = Long.MAX_VALUE, completedAt = Long.MIN_VALUE;
    for (Offer s : sales) {
      filledSum = Js.add(filledSum, s.filled);
      firstSeen = Math.min(firstSeen, s.firstSeen);
      completedAt = Math.max(completedAt, s.completedAt);
    }
    Offer s0 = sales.get(0);
    if (!"buy".equals(b.side()) || !"sell".equals(s0.side()) || !b.finished() || !Offer.finished(s0.state, s0.total, filledSum)
      || !Objects.equals(b.account, s0.account) || b.itemId != s0.itemId || b.filled < 1 || b.filled != filledSum
      || lessJs(firstSeen, b.completedAt) || b.spent < 1)
      throw new JournalException(b.filled != filledSum
        ? "The selected sales total " + Js.groupedUs(filledSum) + " items but the purchase was " + Js.groupedUs(b.filled)
          + ". Select every sale of this purchase, or, if the rest was used or sold outside EVI, close it under \"Still held\" instead -- the part you sold still counts."
        : "Select a completed buy and later completed sales of the same item on the same account");
    for (ManualFlip f : store.flips) {
      if (f.isReopened()) continue;
      boolean overlap = Objects.equals(f.buyId, buyId);
      for (String x : f.sellIdsOrSingle()) overlap |= sorted.contains(x);
      if (overlap) throw new JournalException("An offer is already matched");
    }
    boolean automatic = !a.has("netProceeds");
    double netProceeds;
    if (automatic) {
      long net = 0;
      for (Offer s : sales) {
        Tax.Proceeds pr = Tax.saleProceeds(s);
        if (pr == null || !pr.exact) throw new JournalException("Execution prices are mixed or historical; review actual net proceeds");
        net = Js.add(net, pr.net);
      }
      netProceeds = net;
    } else {
      Double given = Js.number(a.get("netProceeds"));
      netProceeds = given == null ? Double.NaN : given;
    }
    long maximum = 0;
    for (Offer s : sales) maximum = Js.add(maximum, s.spent);
    if (!Js.isSafeInteger(maximum)) throw new JournalException("The selected sales have invalid GP counters.");
    if (!(Js.isSafeInteger(netProceeds) && netProceeds >= 1))
      throw new JournalException("Net proceeds must be a whole GP amount greater than zero. Leave it blank for automatic tax calculation.");
    long net = (long) netProceeds;
    if (net > maximum)
      throw new JournalException("Net proceeds of " + Js.groupedUs(net) + " GP is more than the GE reported for the selected sale(s): "
        + Js.groupedUs(maximum) + " GP before tax. Enter what you received after tax for exactly these sales (not the profit, and not including other sales).");
    ManualFlip flip = new ManualFlip(newId.get(), buyId, sorted.size() == 1 ? sorted.get(0) : null, Collections.unmodifiableList(sorted),
      b.account, b.itemId, b.name, b.filled, b.spent, net, Js.subtract(net, b.spent), b.firstSeen, completedAt,
      (double) (completedAt - b.firstSeen) / 3600000, now, "runelite-reviewed", automatic ? "calculated-tax" : "user-reviewed");
    store.append(new JournalRecord.FlipRecord(flip));
    return flip;
  }

  // a < b as JS compares a number with a value that may be null (null is 0 there).
  private static boolean lessJs(Long a, Long b) {
    return (a == null ? 0 : a) < (b == null ? 0 : b);
  }

  // Array.prototype.sort's default comparator for strings (a null sorts as the string "null", as JS does).
  private static int jsDefaultCompare(String a, String b) {
    return String.valueOf(a).compareTo(String.valueOf(b));
  }

  static void setRemoved(Store s, JsonObject a) {
    String id = Js.string(a.get("id"));
    ManualFlip f = s.findFlip(id);
    if (!Js.isBoolean(a.get("removed")) || f == null) throw new JournalException("Unknown flip");
    if (f.isReopened()) throw new JournalException("This version was reopened for correction. Save a new reviewed match instead.");
    s.append(new JournalRecord.FlipMark(a.get("removed").getAsBoolean() ? JournalRecord.FlipMark.REMOVED : JournalRecord.FlipMark.RESTORED, id));
  }

  static void reopen(Store s, JsonObject a) {
    String id = Js.string(a.get("id"));
    ManualFlip f = s.findFlip(id);
    if (f == null) throw new JournalException("Unknown flip");
    if (!f.isReopened()) s.append(new JournalRecord.FlipMark(JournalRecord.FlipMark.REOPENED, id));
  }
}
