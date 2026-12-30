package com.evi.live;

import com.evi.live.inprocess.SuggestionOutcomes;
import com.evi.live.journal.Offer;
import com.evi.live.journal.Store;
import com.evi.live.journal.StoreState;
import com.evi.live.market.HourBucket;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.SwingUtilities;

/**
 * The item view's Ledger tab. Synthetic trades only, played through the real trade record ({@link Store}) so the rows are
 * what the record's own FIFO matching and tax arithmetic produce: one character's flips, holdings, running and cancelled
 * offers, a sale with no purchase, an imported flip, and suggestions nobody placed -- then the totals, the tags, the marks on
 * the graph, another character's trades staying out, and the tab itself drawn offscreen.
 */
public final class EviLiveLedgerTest {
  private static int checks;

  private static void check(boolean ok, String what) {
    checks++;
    if (!ok) throw new AssertionError(what);
  }

  private static void same(Object want, Object got, String what) {
    checks++;
    if (want == null ? got != null : !want.equals(got)) throw new AssertionError(what + ": wanted [" + want + "], got [" + got + "]");
  }

  private static final long NOW_SEC = 1_800_000_000L + 1234;
  private static final long END = Math.floorDiv(NOW_SEC, 3600) * 3600 - 3600;
  private static final long HOUR = 3600_000L;
  /** The story starts 30 hours before the newest hour on the graph. */
  private static final long T0 = (END - 30 * 3600L) * 1000;
  private static final int ITEM = 100, OTHER_ITEM = 200;
  private static final String A = "acct-a", B = "acct-b";

  private static long at(double hours) { return T0 + Math.round(hours * HOUR); }

  private static JsonObject offer(int slot, String state, String id, int item, long price, long total, long filled, long spent) {
    JsonObject o = new JsonObject();
    o.addProperty("slot", slot);
    o.addProperty("state", state);
    o.addProperty("offerId", id);
    o.addProperty("itemId", item);
    o.addProperty("name", item == 0 ? "" : item == ITEM ? "Widget" : "Gadget");
    o.addProperty("price", price);
    o.addProperty("total", total);
    o.addProperty("filled", filled);
    o.addProperty("spent", spent);
    o.addProperty("knownStart", true);
    return o;
  }

  private static final class Player {
    final Store store;
    final String account, session;
    long seq;
    final JsonObject[] slots = new JsonObject[8];

    Player(Store store, String account) { this(store, account, "session-" + account); }

    Player(Store store, String account, String session) {
      this.store = store;
      this.account = account;
      this.session = session;
    }

    /** One packet: the given offers in their slots, every other slot empty. Slots keep what they held until changed. */
    void send(double hours, JsonObject... changed) {
      for (JsonObject o : changed) slots[o.get("slot").getAsInt()] = o;
      JsonObject p = new JsonObject();
      p.addProperty("version", 1);
      p.addProperty("session", session);
      p.addProperty("account", account);
      p.addProperty("seq", ++seq);
      p.addProperty("ts", at(hours));
      p.addProperty("loggedIn", true);
      JsonArray offers = new JsonArray();
      for (int i = 0; i < 8; i++) offers.add(slots[i] != null ? slots[i] : offer(i, "EMPTY", "empty-" + account + "-" + i, 0, 0, 0, 0, 0));
      p.add("offers", offers);
      check(!store.ingest(p, at(hours)), "the packet at hour " + hours + " is new to the record");
    }

    void clear(double hours, int slot) {
      slots[slot] = null;
      send(hours);
    }
  }

  private static JsonObject suggestion(String id, double hours, String account, int item, String action, long buy, long sell, long quantity) {
    JsonObject s = new JsonObject();
    s.addProperty("id", id);
    s.addProperty("ts", at(hours));
    s.addProperty("account", account);
    s.addProperty("itemId", item);
    s.addProperty("action", action);
    s.addProperty("buyPrice", buy);
    s.addProperty("sellPrice", sell);
    s.addProperty("quantity", quantity);
    return s;
  }

  private static Store story() {
    Store store = new Store(r -> { });
    Player a = new Player(store, A), b = new Player(store, B);
    // a sale with nothing bought before it
    a.send(0.05, offer(0, "SELLING", "s4", ITEM, 1300, 5, 0, 0));
    a.send(0.10, offer(0, "SOLD", "s4", ITEM, 1300, 5, 5, 6500));
    a.clear(0.15, 0);
    // another character flips the same item
    b.send(2.0, offer(0, "BUYING", "bb", ITEM, 1000, 3, 0, 0));
    b.send(2.2, offer(0, "BOUGHT", "bb", ITEM, 1000, 3, 3, 3000));
    b.clear(2.3, 0);
    b.send(2.5, offer(0, "SELLING", "sb", ITEM, 1500, 3, 0, 0));
    b.send(3.0, offer(0, "SOLD", "sb", ITEM, 1500, 3, 3, 4500));
    b.clear(3.1, 0);
    // EVI's suggestion, placed to the gp and the unit, sold at a profit
    a.send(4.05, offer(0, "BUYING", "b1", ITEM, 1000, 20, 0, 0));
    a.send(4.5, offer(0, "BOUGHT", "b1", ITEM, 1000, 20, 20, 20000));
    a.clear(4.6, 0);
    a.send(5.0, offer(0, "SELLING", "s1", ITEM, 1100, 20, 0, 0));
    a.send(6.0, offer(0, "SOLD", "s1", ITEM, 1100, 20, 20, 22000));
    a.clear(6.1, 0);
    // the player's own idea, sold at a loss
    a.send(7.0, offer(0, "BUYING", "b2", ITEM, 2000, 10, 0, 0));
    a.send(7.5, offer(0, "BOUGHT", "b2", ITEM, 2000, 10, 10, 20000));
    a.clear(7.6, 0);
    a.send(7.7, offer(0, "SELLING", "s2", ITEM, 1900, 10, 0, 0));
    a.send(8.0, offer(0, "SOLD", "s2", ITEM, 1900, 10, 10, 19000));
    a.clear(8.1, 0);
    // a buy cancelled with nothing filled
    a.send(9.0, offer(0, "BUYING", "c1", ITEM, 900, 15, 0, 0));
    a.send(9.5, offer(0, "CANCELLED_BUY", "c1", ITEM, 900, 15, 0, 0));
    a.clear(9.6, 0);
    // bought and still held, and another item altogether
    a.send(10.0, offer(0, "BUYING", "b3", ITEM, 1050, 16, 0, 0), offer(1, "BUYING", "o200", OTHER_ITEM, 500, 2, 0, 0));
    a.send(10.5, offer(0, "BOUGHT", "b3", ITEM, 1050, 16, 16, 16800), offer(1, "BOUGHT", "o200", OTHER_ITEM, 500, 2, 2, 1000));
    a.clear(10.6, 0);
    // listed, nothing sold yet
    a.send(11.0, offer(0, "SELLING", "s3", ITEM, 1200, 16, 0, 0));
    return store;
  }

  private static List<JsonObject> suggestions() {
    List<JsonObject> out = new ArrayList<>();
    out.add(suggestion("x0", 0.0, A, OTHER_ITEM, "buy", 480, 520, 40));     // where the record begins
    out.add(suggestion("x2", 1.0, A, ITEM, "buy", 950, 1040, 12));          // shown, never placed ...
    out.add(suggestion("x3", 1.2, A, ITEM, "buy", 955, 1040, 12));          // ... re-quoted a little later: the same run
    out.add(suggestion("xb", 1.3, B, ITEM, "buy", 960, 1040, 12));          // another character's: never in A's ledger
    out.add(suggestion("xc", 3.9, B, ITEM, "buy", 1000, 1100, 20));         // and theirs must not claim A's buy b1
    out.add(suggestion("x1", 4.0, A, ITEM, "buy", 1000, 1100, 20));         // the one b1 follows to the gp and the unit
    return out;
  }

  private static Ledger ledger(Store store, String account, List<JsonObject> log) {
    StoreState state = store.state(at(11.0) + 1000);
    List<Offer> offers = new ArrayList<>(store.offers());
    List<SuggestionOutcomes.Row> joined = Ledger.joinFor(account, log, offers, state, id -> false);
    return Ledger.of(account, ITEM, state, offers, joined);
  }

  private static Ledger.Row row(Ledger l, Ledger.Kind kind, int nth) {
    for (Ledger.Row r : l.rows) if (r.kind == kind && nth-- == 0) return r;
    throw new AssertionError("no " + kind + " row");
  }

  private static void facts() {
    Store store = story();
    Ledger l = ledger(store, A, suggestions());
    same(null, l.problem, "there is a ledger");
    same(7, l.rows.size(), "seven entries for this character and item");
    same(7, l.rowCount, "and seven in all");
    for (int i = 1; i < l.rows.size(); i++) check(l.rows.get(i - 1).at >= l.rows.get(i).at, "newest first");

    // the flips: the record's own figures (20 x 1,100 less 22 gp tax a unit; 10 x 1,900 less 38 a unit)
    Ledger.Row loss = row(l, Ledger.Kind.SOLD, 0), win = row(l, Ledger.Kind.SOLD, 1);
    same("Sold 20", win.what, "the profitable flip");
    same(1560L, win.amount, "its profit after tax");
    same("paid 20,000, got 21,560 after tax", win.detail, "what was paid and what came back");
    same(Ledger.Tag.EVI, win.tag, "placed at EVI's price and quantity: EVI's suggestion");
    same(at(6.0), win.at, "dated at the sale");
    same("Sold 10 · loss", loss.what, "the losing flip is named as a loss, in words and not only by colour");
    same(-1380L, loss.amount, "its loss after tax");
    same("paid 20,000, got 18,620 after tax", loss.detail, "what was paid and what came back (loss)");
    check(loss.loss() && !win.loss(), "only the loss is a loss");
    same(Ledger.Tag.OWN, loss.tag, "no suggestion behind it: the player's own");

    // everything that is not a finished flip carries no profit figure
    Ledger.Row selling = row(l, Ledger.Kind.SELLING, 0);
    same("Selling 16", selling.what, "the running listing");
    same("0 of 16 sold, at 1,200", selling.detail, "how far it is");
    same(null, selling.amount, "a running offer has no profit");
    Ledger.Row holding = row(l, Ledger.Kind.HOLDING, 0);
    same("Bought 16", holding.what, "what is held");
    same("at 1,050 each · holding", holding.detail, "at what it was bought");
    same(null, holding.amount, "held stock has no profit yet: none is projected here");
    Ledger.Row cancelled = row(l, Ledger.Kind.CANCELLED, 0);
    same("Cancelled buy", cancelled.what, "the cancelled buy");
    same("15 at 900 · 0 filled", cancelled.detail, "what it asked for");
    Ledger.Row unmatched = row(l, Ledger.Kind.SOLD_NO_PURCHASE, 0);
    same("Sold 5", unmatched.what, "a sale with no purchase is still listed");
    same(null, unmatched.amount, "and no profit is counted for it");
    check(unmatched.detail.contains("no purchase on record"), "it says why");
    Ledger.Row skipped = row(l, Ledger.Kind.NOT_PLACED, 0);
    same("Suggested, not placed", skipped.what, "a suggestion nobody placed");
    same("Buy 12 at 955", skipped.detail, "one row for the run, with its latest price");
    same(at(1.2), skipped.at, "dated at the latest of the run");
    int notPlaced = 0;
    for (Ledger.Row r : l.rows) if (r.kind == Ledger.Kind.NOT_PLACED) notPlaced++;
    same(1, notPlaced, "re-quotes within the run are one row, and the other character's suggestion is not here");

    // totals: sums of the rows above, never odds
    same(1560L, l.totals.profit, "total profit");
    same(-1380L, l.totals.loss, "total loss");
    same(180L, l.totals.net(), "net");
    same(2, l.totals.flips, "flips");
    same(1, l.totals.evi, "one from EVI");
    same(1, l.totals.own, "one of the player's own");
    same(30L, l.totals.unitsSold, "units sold in flips");
    same(16L, l.totals.holding, "units held");
    same(16800L, l.totals.holdingCost, "what they cost");
    same("1 from EVI's suggestions, 1 your own", Ledger.flipsSplit(l.totals), "the count's tooltip");
    for (ItemView.Entry e : ItemView.totals(l.totals)) {
      check(!(e.label + e.value + e.tip).matches(".*\\b1 in \\d.*"), "no total is phrased as odds: " + e.label);
    }
    same("+1,560", ItemView.totals(l.totals).get(0).value, "a profit carries its sign");
    same("-1,380", ItemView.totals(l.totals).get(1).value, "and so does a loss");

    // the marks: three buys, a sale in profit and one at a loss each tied to its buy, a plain sale
    int buys = 0, wins = 0, losses = 0, plain = 0;
    for (Ledger.Mark m : l.marks) {
      if (m.type == Ledger.Mark.BUY) buys++;
      if (m.type == Ledger.Mark.SELL_PROFIT) { wins++; same(1100L, m.price, "sold at"); same(1000L, m.fromPrice, "bought at"); same(at(4.5) / 1000, m.fromTs, "bought when"); }
      if (m.type == Ledger.Mark.SELL_LOSS) { losses++; same(1900L, m.price, "sold at (loss)"); same(2000L, m.fromPrice, "bought at (loss)"); }
      if (m.type == Ledger.Mark.SELL_PLAIN) { plain++; same(1300L, m.price, "the plain sale's price"); same(0L, m.fromTs, "nothing to draw a line from"); }
    }
    same("3/1/1/1", buys + "/" + wins + "/" + losses + "/" + plain, "marks: buys / profit / loss / plain");

    // ONE character: the other one's flip of the same item is theirs alone
    Ledger other = ledger(store, B, suggestions());
    same(2, other.rows.size(), "the other character sees only their own flip and their own unplaced suggestion");
    same(Ledger.Tag.OWN, row(other, Ledger.Kind.SOLD, 0).tag, "bought 40 gp away from what EVI suggested to them: their own");
    same(1410L, row(other, Ledger.Kind.SOLD, 0).amount, "3 x 1,500 less 30 a unit, less 3,000 paid");
    same(1, other.totals.flips, "one flip there");
    same(0L, other.totals.holding, "and nothing held: the first character's stock is not theirs");
    same(0, ledger(store, "acct-nobody", suggestions()).rows.size(), "an account with no trades has an empty ledger");

    // whose idea a trade was is only said where the suggestion record can say it
    Ledger untagged = ledger(store, A, null);
    for (Ledger.Row r : untagged.rows) same(Ledger.Tag.NONE, r.tag, "no suggestion record, no tag: " + r.what);
    same(6, untagged.rows.size(), "and no unplaced suggestions without the record");
    same(0, untagged.totals.evi + untagged.totals.own, "neither count is guessed");
    same("2 from before EVI's suggestion record begins", Ledger.flipsSplit(untagged.totals), "the tooltip says why");
    List<JsonObject> late = new ArrayList<>();
    late.add(suggestion("late", 6.5, A, OTHER_ITEM, "buy", 480, 520, 40));
    Ledger half = ledger(store, A, late);
    same(Ledger.Tag.NONE, row(half, Ledger.Kind.SOLD, 1).tag, "a buy placed before the record begins is not called the player's own");
    same(Ledger.Tag.OWN, row(half, Ledger.Kind.SOLD, 0).tag, "one placed after it begins is");
    // a suggestion followed at ANOTHER price, and never marked as taken, is not EVI's trade
    List<JsonObject> off = new ArrayList<>();
    off.add(suggestion("x0", 0.0, A, OTHER_ITEM, "buy", 480, 520, 40));
    off.add(suggestion("near", 4.0, A, ITEM, "buy", 990, 1100, 20));
    same(Ledger.Tag.OWN, row(ledger(store, A, off), Ledger.Kind.SOLD, 1).tag, "bought 10 gp away from the suggested price: the player's own");

    // a buy shown with a patient bid named two prices: the trade placed at the bid is EVI's, and the export names the bid
    List<JsonObject> bid = new ArrayList<>();
    JsonObject withBid = suggestion("bid", 4.0, A, ITEM, "buy", 1300, 1400, 20);
    withBid.addProperty("patientBid", 1000);
    bid.add(withBid);
    same(Ledger.Tag.EVI, row(ledger(store, A, bid), Ledger.Kind.SOLD, 1).tag, "bought at EVI's patient bid: EVI's suggestion");
    same(1000.0, SuggestionOutcomes.suggestedPrice(withBid, 1000L), "an offer at the bid is answered with the bid");
    same(1300.0, SuggestionOutcomes.suggestedPrice(withBid, 1290L), "any other with the quote");
    same(1300.0, SuggestionOutcomes.suggestedPrice(withBid, null), "and so is no offer at all");

    // logged out, or no record: said, never an empty list posing as "no trades"
    check(Ledger.of(null, ITEM, null, null, null).problem.startsWith("Log in"), "logged out says so");
    same("EVI's trade record is not loaded.", Ledger.of(A, ITEM, null, null, null).problem, "no record says so");
    same(ItemView.LEDGER_LOADING, ItemView.ledgerNoteText(null), "before the read answers");
    check(ItemView.ledgerNoteText(ledger(store, "acct-nobody", null)).startsWith(ItemView.LEDGER_EMPTY), "an empty ledger says it is empty");
    same(ItemView.LEDGER_COVERS, ItemView.ledgerNoteText(l), "a full one says what it covers");
  }

  /** An imported flip is listed and counted, tagged as imported, and never drawn on the graph. */
  private static void imported() {
    Store store = story();
    JsonObject f = new JsonObject();
    f.addProperty("fp", "import-1");
    f.addProperty("item", "Widget");
    f.addProperty("itemId", ITEM);
    f.addProperty("quantity", 4);
    f.addProperty("capital", 4000);
    f.addProperty("profit", 250);
    f.addProperty("firstBuy", at(-50));
    f.addProperty("lastSell", at(-48));
    f.addProperty("account", A);
    JsonObject g = f.deepCopy();
    g.addProperty("fp", "import-2");
    g.addProperty("profit", 90);
    g.addProperty("account", B);
    JsonArray flips = new JsonArray();
    flips.add(f);
    flips.add(g);
    JsonObject req = new JsonObject();
    req.addProperty("source", "test");
    req.add("flips", flips);
    store.importFlips(req);
    Ledger l = ledger(store, A, suggestions());
    same(8, l.rows.size(), "one more entry");
    Ledger.Row last = l.rows.get(l.rows.size() - 1);
    same(Ledger.Tag.IMPORTED, last.tag, "tagged as imported");
    same(250L, last.amount, "with the import's own profit");
    same("paid 4,000, got 4,250 after tax", last.detail, "and its own figures");
    same(3, l.totals.flips, "counted with the flips");
    same(1, l.totals.imported, "and counted apart");
    same(1810L, l.totals.profit, "its profit is in the total above the list it is in");
    same(6, l.marks.size(), "but it is not drawn: EVI never saw its offers");
    same(2, ledger(store, B, suggestions()).totals.flips, "the other character's import is theirs");

    // the other tracker ran beside EVI: its copy of a flip EVI recorded itself is not a second flip; a second like it is
    JsonObject copy = f.deepCopy();
    copy.addProperty("fp", "import-3");
    copy.addProperty("quantity", 20);
    copy.addProperty("profit", 1555);
    copy.addProperty("lastSell", at(6.0) + 20_000);
    JsonObject twin = copy.deepCopy();
    twin.addProperty("fp", "import-4");
    twin.addProperty("profit", 1500);
    twin.addProperty("lastSell", at(6.0) + 60_000);
    JsonArray more = new JsonArray();
    more.add(copy);
    req.add("flips", more);
    store.importFlips(req);
    Ledger once = ledger(store, A, suggestions());
    same(3, once.totals.flips, "a flip both trackers saw is counted once");
    same(1810L, once.totals.profit, "with EVI's own figure");
    same(8, once.rows.size(), "and listed once");
    more = new JsonArray();
    more.add(twin);
    req.add("flips", more);
    store.importFlips(req);
    same(4, ledger(store, A, suggestions()).totals.flips, "one flip of EVI's stands for one imported copy, never for two");
  }

  /** A long history: the list shows the newest sixty and says so; the totals still count everything. */
  private static void longHistory() {
    Store store = new Store(r -> { });
    Player a = new Player(store, A);
    for (int i = 0; i < 70; i++) {
      a.send(i * 0.1, offer(0, "BUYING", "c" + i, ITEM, 900 + i, 15, 0, 0));
      a.send(i * 0.1 + 0.03, offer(0, "CANCELLED_BUY", "c" + i, ITEM, 900 + i, 15, 0, 0));
      a.clear(i * 0.1 + 0.06, 0);
    }
    StoreState state = store.state(at(8));
    Ledger l = Ledger.of(A, ITEM, state, new ArrayList<>(store.offers()), null);
    same(Ledger.MAX_ROWS, l.rows.size(), "the list is capped");
    same(70, l.rowCount, "the count is not");
    same("15 at 969 · 0 filled", l.rows.get(0).detail, "the newest is kept");
    check(ItemView.ledgerNoteText(l).startsWith("Showing the newest 60 of 70 entries."), "and the cap is said");
  }

  private static HourBucket hour(long ts, int item, int hi, int lo) throws Exception {
    return HourBucket.parseLine("{\"ts\":" + ts + ",\"d\":{\"" + item + "\":[" + hi + ",10," + lo + ",5]}}");
  }

  private static int near(BufferedImage img, Color c) {
    int n = 0;
    for (int y = 0; y < 155; y++) for (int x = 0; x < img.getWidth(); x++) {
      Color p = new Color(img.getRGB(x, y));
      if (Math.abs(p.getRed() - c.getRed()) + Math.abs(p.getGreen() - c.getGreen()) + Math.abs(p.getBlue() - c.getBlue()) < 40) n++;
    }
    return n;
  }

  private static BufferedImage draw(ItemView.Canvas canvas) {
    canvas.setSize(205, ItemView.GRAPH_HEIGHT);
    BufferedImage img = new BufferedImage(205, ItemView.GRAPH_HEIGHT, BufferedImage.TYPE_INT_RGB);
    Graphics2D g = img.createGraphics();
    canvas.paint(g);
    g.dispose();
    return img;
  }

  private static void view() throws Exception {
    Store store = story();
    Ledger l = ledger(store, A, suggestions());
    List<HourBucket> hours = new ArrayList<>();
    for (int i = 0; i < 168; i++) hours.add(hour(END - i * 3600L, ITEM, 1400 + (i % 7), 1250 - (i % 5)));
    PriceGraph.Series week = PriceGraph.series(hours, ITEM, NOW_SEC, 168);
    AtomicReference<Throwable> failed = new AtomicReference<>();
    SwingUtilities.invokeAndWait(() -> {
      try {
        ItemView view = new ItemView(() -> { }, null);
        ItemView.Target target = new ItemView.Target(ITEM, "Widget", "SELL · 0 / 16 at 1,200 gp", "Your ask", 0, null, 0, null);
        view.show(target);
        check(view.marketPane.isVisible() && !view.ledgerPane.isVisible(), "the view opens on the Market tab");
        same(ItemView.LEDGER_LOADING, view.ledgerNote.getText(), "the Ledger says it is reading until the trades arrive");
        view.data(ITEM, ItemView.Data.of(week, null));
        view.ledger(OTHER_ITEM, Ledger.unavailable("another item's answer"));
        same(ItemView.LEDGER_LOADING, view.ledgerNote.getText(), "a ledger for another item is dropped");
        view.ledger(ITEM, l);
        view.tab(true);
        check(view.ledgerTab() && view.ledgerPane.isVisible() && !view.marketPane.isVisible(), "the Ledger tab replaces the Market tab");
        same(7, view.ledgerRows.getComponentCount(), "one row per entry");
        same(6, view.totalsGrid.getComponentCount(), "six totals");
        check(view.totalsGrid.isVisible(), "the totals are shown");
        same(ItemView.LEDGER_COVERS, view.ledgerNote.getText(), "what the list covers");

        // the graph: the week, with this character's trades marked on it
        same(6, view.ledgerCanvas.marksShown().size(), "every trade of the last 30 hours is inside the week");
        same(0, view.canvas.marksShown().size(), "the Market graph carries no trade marks");
        BufferedImage img = draw(view.ledgerCanvas);
        check(near(img, ItemView.PROFIT) >= 10, "the sale in profit is marked in green");
        check(near(img, ItemView.LOSS) >= 10, "the sale at a loss is marked in the loss colour");
        check(near(img, ItemView.PRICE) >= 30, "the buys are marked in white");
        check(near(img, ItemView.HIGH) > 40 && near(img, ItemView.LOW) > 40, "over the market's two lines");
        BufferedImage market = draw(view.canvas);
        same(0, near(market, ItemView.PROFIT), "no green mark on the Market graph");
        same(0, near(market, ItemView.LOSS), "and no loss mark there");
        // the scale makes room for a trade far from the market (the loss was bought at 2,000, the market is near 1,300)
        Ledger.Mark lossMark = null;
        for (Ledger.Mark m : l.marks) if (m.type == Ledger.Mark.SELL_LOSS) lossMark = m;
        double x = view.ledgerCanvas.xAt(lossMark.ts);
        check(x > 0 && x < 204, "the loss sits inside the week, not at an edge");
        int found = -1;
        for (int y = 0; y < 155 && found < 0; y++) if (view.ledgerCanvas.markAt((int) Math.round(x), y) == lossMark) found = y;
        check(found >= 0, "the pointer finds the mark");
        same("You sold at 1,900 (a loss after tax)", ItemView.Canvas.markText(lossMark, ZoneId.of("UTC")).split(": ", 2)[1], "its hover text");
        check(view.ledgerCanvas.markAt(2, 150) == null, "away from any mark the hour's own text is shown");
        check(Double.isNaN(view.ledgerCanvas.xAt(END - 200 * 3600L)), "a trade older than the week is not drawn");

        // a ledger that could not be read says so and shows no totals
        view.ledger(ITEM, Ledger.unavailable("Your trades could not be read."));
        same("Your trades could not be read.", view.ledgerNote.getText(), "the reason is shown");
        same(0, view.ledgerRows.getComponentCount(), "with no rows");
        check(!view.totalsGrid.isVisible(), "and no totals");
        same(0, view.ledgerCanvas.marksShown().size(), "and no marks");

        // opening another item forgets this one's trades
        view.ledger(ITEM, l);
        view.show(new ItemView.Target(OTHER_ITEM, "Gadget", "BUY", "Your bid", 500, null, 0, null));
        same(0, view.ledgerRows.getComponentCount(), "another item starts empty");
        same(ItemView.LEDGER_LOADING, view.ledgerNote.getText(), "and reading");
        check(view.ledgerTab(), "the chosen tab is kept");
        view.tab(false);
        check(view.marketPane.isVisible() && !view.ledgerPane.isVisible(), "and Market comes back");
      } catch (Throwable t) {
        failed.set(t);
      }
    });
    if (failed.get() instanceof AssertionError) throw (AssertionError) failed.get();
    if (failed.get() != null) throw new RuntimeException(failed.get());
  }

  /**
   * A purchase sold in part (the real case of 28 Nov 2026: 82 bought, 38 sold, the listing cancelled, 44 listed again):
   * the sold part is a row and is in the totals, with the record's own figures; the profit line's flips do not hold it;
   * and once the rest sells it is ONE finished flip, counted once.
   */
  private static void partSold() {
    Store store = new Store(r -> { });
    Player a = new Player(store, A);
    a.send(9.0, offer(0, "BUYING", "pb", ITEM, 122935, 82, 0, 0));
    a.send(9.5, offer(0, "BOUGHT", "pb", ITEM, 122935, 82, 82, 10080670));
    a.clear(9.6, 0);
    a.send(10.0, offer(0, "SELLING", "ps1", ITEM, 145608, 82, 0, 0));
    a.send(10.5, offer(0, "SELLING", "ps1", ITEM, 145608, 82, 38, 5533104));
    a.send(10.6, offer(0, "CANCELLED_SELL", "ps1", ITEM, 145608, 82, 38, 5533104));
    a.clear(10.7, 0);
    a.send(11.0, offer(0, "SELLING", "ps2", ITEM, 139906, 44, 0, 0));
    Ledger l = ledger(store, A, null);
    // 38 x (145,608 less 2,912 tax) = 5,422,448 back; 38 x 122,935 = 4,671,530 paid
    Ledger.Row sold = row(l, Ledger.Kind.SOLD, 0);
    same("Sold 38 of 82", sold.what, "the sold part of a purchase not fully sold yet is its own row");
    same("paid 4,671,530, got 5,422,448 after tax · the other 44 not sold yet", sold.detail, "what those units cost and brought back, and what is left");
    same(750918L, sold.amount, "the profit on the sold part");
    same(at(10.6), sold.at, "dated at the sale");
    check(!sold.loss(), "a profit, not a loss");
    same("Bought 44", row(l, Ledger.Kind.HOLDING, 0).what, "the rest is still held");
    same("at 122,935 each · holding, the rest of this buy is sold", row(l, Ledger.Kind.HOLDING, 0).detail, "and says the rest is sold");
    same(null, row(l, Ledger.Kind.HOLDING, 0).amount, "held stock still has no profit");
    same("Selling 44", row(l, Ledger.Kind.SELLING, 0).what, "the new listing");
    same(3, l.rows.size(), "three entries");
    same(750918L, l.totals.profit, "the sold part is in the total profit");
    same(0L, l.totals.loss, "no loss");
    same(38L, l.totals.unitsSold, "its units are in units sold");
    same(38L, l.totals.partUnits, "and known to be of an unfinished purchase");
    same(0, l.totals.flips, "but it is not a finished flip");
    same(44L, l.totals.holding, "44 held");
    same(5409140L, l.totals.holdingCost, "at what they cost");
    StoreState state = store.state(at(11.0) + 1000);
    same(0, state.autoFlips.size(), "the profit line's flips do not hold it: nothing outside the Ledger changed");
    same(1, state.autoOpenPositions.size(), "one open lot");
    same(38L, state.autoOpenPositions.get(0).soldSoFar.quantity, "which carries its sold part");
    List<ItemView.Entry> totals = ItemView.totals(l.totals);
    check(totals.get(0).tip.contains(ItemView.PART_SOLD_COUNTED), "the total says it counts a sold part");
    same("Units sold in those flips, and 38 of a purchase that is not fully sold yet.", totals.get(4).tip, "and so does the unit count");
    for (ItemView.Entry e : totals) check(!(e.label + e.value + e.tip).matches(".*\\b1 in \\d.*"), "no total is phrased as odds: " + e.label);
    int buys = 0, wins = 0;
    for (Ledger.Mark m : l.marks) {
      if (m.type == Ledger.Mark.BUY) buys++;
      if (m.type == Ledger.Mark.SELL_PROFIT) { wins++; same(145608L, m.price, "sold at"); same(122935L, m.fromPrice, "bought at"); same(at(9.5) / 1000, m.fromTs, "bought when"); }
    }
    same("1/1", buys + "/" + wins, "one buy mark and one sale tied to it");

    // a lot with nothing sold carries no sold part, and the totals say nothing about one
    Ledger whole = ledger(story(), A, suggestions());
    same(0L, whole.totals.partUnits, "nothing part-sold in the first story");
    same("Units sold in those flips.", ItemView.totals(whole.totals).get(4).tip, "so the unit count says nothing of it");
    check(!ItemView.totals(whole.totals).get(0).tip.contains("not fully sold"), "nor does the total");

    // a sold part at a loss is a loss, and goes to the loss total
    Store down = new Store(r -> { });
    Player d = new Player(down, A);
    d.send(1.0, offer(0, "BUYING", "db", ITEM, 2000, 10, 0, 0));
    d.send(1.5, offer(0, "BOUGHT", "db", ITEM, 2000, 10, 10, 20000));
    d.clear(1.6, 0);
    d.send(2.0, offer(0, "SELLING", "ds", ITEM, 1900, 10, 0, 0));
    d.send(3.0, offer(0, "SELLING", "ds", ITEM, 1900, 10, 4, 7600));
    d.send(3.1, offer(0, "CANCELLED_SELL", "ds", ITEM, 1900, 10, 4, 7600));
    d.clear(3.2, 0);
    Ledger dl = ledger(down, A, null);
    same("Sold 4 of 10 · loss", row(dl, Ledger.Kind.SOLD, 0).what, "a sold part at a loss is named as one");
    same(-552L, row(dl, Ledger.Kind.SOLD, 0).amount, "4 x (1,900 less 38) less 4 x 2,000");
    same(-552L, dl.totals.loss, "in the loss total");
    same(0L, dl.totals.profit, "not the profit total");
    same(6L, dl.totals.holding, "six still held");

    // the rest sells: ONE finished flip of 82, the part row is gone, nothing is counted twice
    a.send(11.1, offer(0, "SOLD", "ps2", ITEM, 139906, 44, 44, 6155864));
    a.clear(11.2, 0);
    Ledger done = Ledger.of(A, ITEM, store.state(at(11.2) + 1000), new ArrayList<>(store.offers()), null);
    same(1, done.rows.size(), "one entry once it is all sold");
    same("Sold 82", row(done, Ledger.Kind.SOLD, 0).what, "the finished flip");
    same(1374530L, row(done, Ledger.Kind.SOLD, 0).amount, "38 x 142,696 + 44 x 137,108 less 10,080,670");
    same(1374530L, done.totals.profit, "counted once");
    same(82L, done.totals.unitsSold, "82 units, not 82 + 38");
    same(0L, done.totals.partUnits, "nothing part-sold any more");
    same(1, done.totals.flips, "one flip");
    same(0L, done.totals.holding, "nothing held");
  }

  private static String said(List<ItemView.Entry> block) {
    StringBuilder sb = new StringBuilder();
    for (ItemView.Entry e : block) sb.append(e.label).append('=').append(e.value).append('|');
    return sb.toString();
  }

  private static boolean named(java.awt.Container root, String text) {
    for (java.awt.Component c : root.getComponents()) {
      if (c instanceof javax.swing.JLabel && ((javax.swing.JLabel) c).getText() != null && ((javax.swing.JLabel) c).getText().contains(text)) return true;
      if (c instanceof java.awt.Container && named((java.awt.Container) c, text)) return true;
    }
    return false;
  }

  /** A text area with exactly this text, visible itself and in everything up to the view. */
  private static boolean shows(java.awt.Container root, String text) {
    for (java.awt.Component c : root.getComponents()) {
      if (!c.isVisible()) continue;
      if (c instanceof javax.swing.text.JTextComponent && text.equals(((javax.swing.text.JTextComponent) c).getText())) return true;
      if (c instanceof java.awt.Container && shows((java.awt.Container) c, text)) return true;
    }
    return false;
  }

  private static ItemView.Target ask(long price, long total, long filled, Long breakEven) {
    return new ItemView.Target(ITEM, "Widget", "SELL", "Your ask", price, null, 0, breakEven, total - filled);
  }

  /** The profit block over the graph (choice 2B): paid, break-even, made so far, and the rest at the ask. */
  private static void profitBlock() throws Exception {
    Store store = new Store(r -> { });
    Player a = new Player(store, A), b = new Player(store, B);
    b.send(8.0, offer(0, "BUYING", "xb", ITEM, 1, 50, 0, 0));
    b.send(8.5, offer(0, "BOUGHT", "xb", ITEM, 1, 50, 50, 50));             // another character's stock never counts
    a.send(9.0, offer(0, "BUYING", "pb", ITEM, 850_640, 12, 0, 0));
    a.send(9.5, offer(0, "BOUGHT", "pb", ITEM, 850_640, 12, 12, 10_207_680));
    a.clear(9.6, 0);
    a.send(11.0, offer(0, "SELLING", "ps", ITEM, 905_000, 12, 0, 0));
    Ledger none = ledger(store, A, null);
    same("Paid each=850,640|Break-even=868,000|12 left, at your ask=+435,120|", said(ItemView.profitBlock(ask(905_000, 12, 0, 868_000L), none)), "nothing sold yet");
    a.send(11.0, offer(0, "SELLING", "ps", ITEM, 905_000, 12, 4, 3_620_000));
    Ledger l = ledger(store, A, null);
    ItemView.Target t = ask(905_000, 12, 4, 868_000L);
    // 4 x (905,000 - 18,100 - 850,640) and 8 x the same
    same("Paid each=850,640|Break-even=868,000|Made on 4 sold=+145,040|8 left, at your ask=+290,080|", said(ItemView.profitBlock(t, l)), "the chosen board, figure for figure");
    same("Only if they sell at 905,000. After tax.", ItemView.profitNoteText(t, l), "and its condition");
    same("Only if it sells at 905,000. After tax.", ItemView.profitNoteText(ask(905_000, 12, 11, null), l), "one left");
    same(ItemView.PROFIT, ItemView.profitBlock(t, l).get(2).color, "what was made is in the profit colour");
    same(null, ItemView.profitBlock(t, l).get(3).color, "what might be made is not");
    check(!said(ItemView.profitBlock(ask(905_000, 12, 4, null), l)).contains("Break-even"), "without the engine's break-even there is none");
    same(0, ItemView.profitBlock(new ItemView.Target(ITEM, "Widget", "", "Your bid", 905_000, null, 0, null), l).size(), "a buy offer has no block");
    same(0, ItemView.profitBlock(new ItemView.Target(ITEM, "Widget", "", "EVI's sell price", 905_000, null, 0, 868_000L), l).size(), "nor has a suggestion");
    same(0, ItemView.profitBlock(t, null).size(), "nor anything while the trades are being read");
    same(null, ItemView.profitNoteText(t, Ledger.unavailable("x")), "nor when they could not be read");
    List<ItemView.Entry> low = ItemView.profitBlock(ask(860_000, 12, 4, 868_000L), l);
    same("-62,720", low.get(3).value, "an ask under break-even shows the loss: 8 x (860,000 - 17,200 - 850,640)");
    same(ItemView.LOSS, low.get(3).color, "in the loss colour");

    // what a click on the offer row hands over, and the break-even added to it afterwards
    ItemView.Target row = ItemView.Target.ofOffer(new EviLivePlugin.OfferRow(0, ITEM, 905_000, 4, 12, false, "Widget", "SELLING"), null).withBreakEven(868_000L);
    same(8L, row.left, "the row of a sell offer knows how many are left");
    same(said(ItemView.profitBlock(t, l)), said(ItemView.profitBlock(row, l)), "and gives the same block");
    same(0L, ItemView.Target.ofOffer(new EviLivePlugin.OfferRow(0, ITEM, 905_000, 4, 12, true, "Widget", "BUYING"), null).left, "a buy has none");
    // another character selling the same item changes nothing here
    b.clear(11.0, 0);
    b.send(11.0, offer(0, "SELLING", "xs", ITEM, 2, 50, 10, 20));
    same(said(ItemView.profitBlock(t, l)), said(ItemView.profitBlock(t, ledger(store, A, null))), "another character's listing never counts");

    // a listing the record has not heard of for a while is not in its live list: only what is certain is said
    Ledger stale = Ledger.of(A, ITEM, store.state(at(14.0)), new ArrayList<>(store.offers()), null);
    same("Paid each=850,640|Break-even=868,000|", said(ItemView.profitBlock(t, stale)), "no made-so-far and no rest from a listing that is not live");
    same(null, ItemView.profitNoteText(t, stale), "and no condition");

    // sold in part, listing cancelled, the rest listed again: the sold part stays in "made"
    a.send(11.0, offer(0, "CANCELLED_SELL", "ps", ITEM, 905_000, 12, 4, 3_620_000));
    a.clear(11.0, 0);
    a.send(11.0, offer(0, "SELLING", "ps2", ITEM, 880_000, 8, 0, 0));
    a.send(11.0, offer(0, "SELLING", "ps2", ITEM, 880_000, 8, 1, 840_000));
    Ledger again = ledger(store, A, null);
    // 145,040 + (840,000 - 16,800 - 850,640)
    same("Paid each=850,640|Made on 5 sold=+117,600|7 left, at your ask=+82,320|", said(ItemView.profitBlock(ask(880_000, 8, 1, null), again)), "both listings together");

    // what was made on the sold units does not move when a later, cheaper buy of the same item fills
    Store later = new Store(r -> { });
    Player two = new Player(later, A);
    two.send(9.0, offer(0, "BUYING", "pb", ITEM, 850_640, 12, 0, 0));
    two.send(9.5, offer(0, "BOUGHT", "pb", ITEM, 850_640, 12, 12, 10_207_680));
    two.clear(9.6, 0);
    two.send(11.0, offer(0, "SELLING", "ps", ITEM, 905_000, 12, 4, 3_620_000));
    same("+145,040", ItemView.profitBlock(t, ledger(later, A, null)).get(2).value, "before the second buy");
    two.send(11.0, offer(0, "SELLING", "ps", ITEM, 905_000, 12, 4, 3_620_000), offer(1, "BUYING", "pb2", ITEM, 800_000, 6, 3, 2_400_000));
    List<ItemView.Entry> rebuy = ItemView.profitBlock(t, ledger(later, A, null));
    same("Made on 4 sold", rebuy.get(2).label, "still said while a second buy runs");
    same("+145,040", rebuy.get(2).value, "and still 4 x (905,000 - 18,100 - 850,640): the first purchase's cost, not the new average");
    // while the second buy RUNS it is no purchase yet: one price on record, so the block is the first purchase's alone and agrees with the break-even
    ItemView.Target under = ask(860_000, 12, 4, 868_000L);
    same("Paid each=850,640|Break-even=868,000|Made on 4 sold=+145,040|8 left, at your ask=-62,720|", said(ItemView.profitBlock(under, ledger(later, A, null))),
      "an ask under the break-even is a loss in the block too, whatever a running buy paid");
    two.send(11.0, offer(0, "SELLING", "ps", ITEM, 905_000, 12, 4, 3_620_000), offer(1, "BOUGHT", "pb2", ITEM, 800_000, 6, 6, 4_800_000));
    check(said(ItemView.profitBlock(t, ledger(later, A, null))).contains("|Made on 4 sold=+145,040|"), "nor when that buy has finished and is a purchase of its own");
    // once it is a purchase at ANOTHER price the engine's break-even (the newest purchase's) is not about these 12: it is left out, and said
    Ledger twoPrices = ledger(later, A, null);
    same("Paid each=850,640|Made on 4 sold=+145,040|8 left, at your ask=+290,080|", said(ItemView.profitBlock(ask(905_000, 12, 4, 816_400L), twoPrices)),
      "the listing's own 12 at what THEY cost, and no break-even beside them");
    same("Only if they sell at 905,000. After tax. " + ItemView.SEVERAL_PRICES, ItemView.profitNoteText(ask(905_000, 12, 4, 816_400L), twoPrices), "with the reason");
    same("Only if they sell at 905,000. After tax.", ItemView.profitNoteText(ask(905_000, 12, 4, null), twoPrices), "nothing to explain when the engine named no break-even");
    // and the graph and its legend, in the sidebar and in the window, draw no line at that other purchase's break-even either
    ItemView.Target ofNewest = ask(905_000, 12, 4, 816_400L);
    same(null, ItemView.drawn(ofNewest, twoPrices).breakEven, "no break-even line at another purchase's break-even");
    same(8L, ItemView.drawn(ofNewest, twoPrices).left, "the rest of the target as it was");
    same(ofNewest, ItemView.drawn(ofNewest, null), "while the trades are being read nothing is known against it");
    same(t, ItemView.drawn(t, l), "one price on record keeps the line");
    ItemView.Target idea = new ItemView.Target(ITEM, "Widget", "", "EVI's sell price", 905_000, null, 0, 816_400L);
    same(idea, ItemView.drawn(idea, twoPrices), "a suggestion keeps the break-even it was given");
    SwingUtilities.invokeAndWait(() -> {
      ItemView side = new ItemView(() -> { }, null);
      side.show(ofNewest);
      check(named(side, "Break-even"), "drawn at first");
      side.ledger(ITEM, twoPrices);
      check(!named(side, "Break-even"), "and gone from the sidebar once the record is read");
      ExpandView window = new ExpandView(x -> { }, () -> { });
      window.show(ofNewest);
      check(named(window, "Break-even"), "drawn in the window at first");
      window.ledger(ITEM, twoPrices);
      check(!named(window, "Break-even"), "and gone from the window too");
    });
    // a listing that reaches into the second purchase: an average, and it says "about"
    two.send(11.0, offer(0, "CANCELLED_SELL", "ps", ITEM, 905_000, 12, 4, 3_620_000), offer(1, "BOUGHT", "pb2", ITEM, 800_000, 6, 6, 4_800_000));
    two.clear(11.0, 0);
    two.clear(11.0, 1);
    two.send(11.0, offer(0, "SELLING", "ps3", ITEM, 905_000, 14, 0, 0));
    // 8 left of the first purchase at 850,640 and 6 at 800,000: 11,605,120 for 14; 14 x (905,000 - 18,100) - 11,605,120
    same("Paid each=about 828,937|Made on 4 sold=+145,040|14 left, at your ask=+811,480|", said(ItemView.profitBlock(ask(905_000, 14, 0, 816_400L), ledger(later, A, null))),
      "both purchases, oldest first");
    two.send(11.0, offer(0, "SELLING", "ps3", ITEM, 905_000, 14, 9, 8_145_000));
    // sold: the 8 at 850,640 and 1 at 800,000 (7,982,100 back after tax, less 7,605,120); left: 5 x (905,000 - 18,100 - 800,000)
    same("Paid each=about 828,937|Made on 13 sold=+522,020|5 left, at your ask=+434,500|", said(ItemView.profitBlock(ask(905_000, 14, 9, 816_400L), ledger(later, A, null))),
      "the sold units take the older purchase, the rest what is left of the newer");
    // an average of two prices says "about" even when it happens to be a whole number
    Store even = new Store(r -> { });
    Player three = new Player(even, A);
    three.send(9.0, offer(0, "BUYING", "e1", ITEM, 1000, 1, 0, 0));
    three.send(9.1, offer(0, "BOUGHT", "e1", ITEM, 1000, 1, 1, 1000));
    three.clear(9.2, 0);
    three.send(9.3, offer(0, "BUYING", "e2", ITEM, 2000, 1, 0, 0));
    three.send(9.4, offer(0, "BOUGHT", "e2", ITEM, 2000, 1, 1, 2000));
    three.clear(9.5, 0);
    three.send(11.0, offer(0, "SELLING", "e3", ITEM, 3000, 2, 0, 0));
    check(said(ItemView.profitBlock(ask(3000, 2, 0, null), ledger(even, A, null))).startsWith("Paid each=about 1,500|"), "1,000 and 2,000 are about 1,500 each");

    // an earlier listing ended while EVI was not watching: those units may be gone, so nothing is worked out from them
    Store away = new Store(r -> { });
    Player w = new Player(away, A);
    w.send(9.0, offer(0, "BUYING", "u", ITEM, 1000, 10, 0, 0));
    w.send(9.1, offer(0, "BOUGHT", "u", ITEM, 1000, 10, 10, 10_000));
    w.clear(9.2, 0);
    w.send(9.3, offer(0, "SELLING", "us", ITEM, 1100, 10, 0, 0));
    w = new Player(away, A, "session-later");                      // logged out and back: the listing is gone, its end was not seen
    w.send(9.4, offer(0, "BUYING", "u2", ITEM, 1200, 4, 0, 0));
    w.send(9.5, offer(0, "BOUGHT", "u2", ITEM, 1200, 4, 4, 4800));
    w.clear(9.6, 0);
    w.send(11.0, offer(0, "SELLING", "us2", ITEM, 1210, 4, 0, 0));
    Ledger gone = ledger(away, A, null);
    check(gone.stock != null && gone.stock.endedUnseen, "the older purchase carries the mark");
    same("", said(ItemView.profitBlock(ask(1210, 4, 0, null), gone)), "no paid, no made, no rest: the units listed may be the newer ones");
    same(ItemView.ENDED_UNSEEN, ItemView.profitNoteText(ask(1210, 4, 0, null), gone), "and it says why");
    SwingUtilities.invokeAndWait(() -> {
      ItemView side = new ItemView(() -> { }, null);
      side.show(ask(1210, 4, 0, null));
      side.ledger(ITEM, gone);
      check(shows(side, ItemView.ENDED_UNSEEN), "the sentence shows although there are no figures above it");
    });

    // a listing placed on another client: the figures hold, but its sale will never be in the record
    Store mobile = new Store(r -> { });
    Player m = new Player(mobile, A);
    m.send(9.0, offer(0, "BUYING", "v", ITEM, 850_640, 12, 0, 0));
    m.send(9.5, offer(0, "BOUGHT", "v", ITEM, 850_640, 12, 12, 10_207_680));
    m.clear(9.6, 0);
    JsonObject unseen = offer(0, "SELLING", "vs", ITEM, 905_000, 12, 4, 3_620_000);
    unseen.addProperty("knownStart", false);
    m.send(11.0, unseen);
    Ledger elsewhere = ledger(mobile, A, null);
    List<ItemView.Entry> placed = ItemView.profitBlock(t, elsewhere);
    same("Paid each=850,640|Break-even=868,000|Made on 4 sold=+145,040|8 left, at your ask=+290,080|", said(placed), "the same figures");
    same(ItemView.PLACED_UNSEEN, placed.get(2).tip, "what was made does not promise a place in the profit line");
    same("Only if they sell at 905,000. After tax. " + ItemView.PLACED_UNSEEN, ItemView.profitNoteText(t, elsewhere), "and the sentence says so");
    check(!l.stock.placedUnseen && !l.stock.endedUnseen, "neither is said of an offer EVI watched");

    // more listed than was bought: no profit is worked out, and it says why
    Store drops = new Store(r -> { });
    Player d = new Player(drops, A);
    d.send(9.0, offer(0, "BUYING", "q", ITEM, 1000, 3, 0, 0));
    d.send(9.5, offer(0, "BOUGHT", "q", ITEM, 1000, 3, 3, 3001));
    d.clear(9.6, 0);
    d.send(11.0, offer(0, "SELLING", "r", ITEM, 1200, 5, 0, 0));
    Ledger part = ledger(drops, A, null);
    same("Paid each=about 1,000|", said(ItemView.profitBlock(ask(1200, 5, 0, null), part)), "only what is known, and an average says so");
    same(ItemView.NO_PURCHASE, ItemView.profitNoteText(ask(1200, 5, 0, null), part), "with the reason");
    d.send(11.0, offer(0, "CANCELLED_SELL", "r", ITEM, 1200, 5, 0, 0));
    d.clear(11.0, 0);
    d.send(11.0, offer(0, "SELLING", "r3", ITEM, 1200, 3, 0, 0), offer(1, "SELLING", "r2", ITEM, 1250, 1, 0, 0));
    same(ItemView.NO_PURCHASE, ItemView.profitNoteText(ask(1200, 3, 0, null), ledger(drops, A, null)), "two listings count together against what was bought");
    // a drop: nothing bought at all
    Store loot = new Store(r -> { });
    new Player(loot, A).send(11.0, offer(0, "SELLING", "z", ITEM, 1200, 5, 0, 0));
    same(0, ItemView.profitBlock(ask(1200, 5, 0, null), ledger(loot, A, null)).size(), "a drop has no cost, so no block");

    AtomicReference<Throwable> failed = new AtomicReference<>();
    SwingUtilities.invokeAndWait(() -> {
      try {
        ItemView view = new ItemView(() -> { }, null);
        view.show(t);
        check(!view.profitRows.isVisible() && !view.profitNote.isVisible(), "nothing until the trades are read");
        view.ledger(ITEM, l);
        same(4, view.profitRows.getComponentCount(), "four lines");
        check(view.profitRows.isVisible() && view.profitNote.isVisible(), "shown over the graph");
        for (java.awt.Component each : view.profitRows.getComponents()) check(each.getPreferredSize().width <= 205, "a line fits the sidebar");
        view.setSize(205, 700);   // taller than it needs: the spare height must not open a gap above the graph
        EviLivePanel.paintTree(view);
        view.paintRanges();   // as EviLivePanel's own repaint does
        same(ItemView.PROFIT, ((java.awt.Container) view.profitRows.getComponent(2)).getComponent(1).getForeground(), "the profit keeps its colour after a repaint");
        for (int i = 0; i < 3; i++) { stale(view); layoutAll(view); }
        check(view.profitNote.getHeight() <= 50, "the sentence takes two lines, not the spare height: " + view.profitNote.getHeight());
        view.show(new ItemView.Target(ITEM, "Widget", "BUY", "Your bid", 900_000, null, 0, null));
        view.ledger(ITEM, l);
        check(!view.profitRows.isVisible() && !view.profitNote.isVisible(), "gone when the view moves to a buy offer");
      } catch (Throwable e) { failed.set(e); }
    });
    if (failed.get() != null) throw new AssertionError(failed.get().getMessage(), failed.get());
  }

  private static void stale(java.awt.Container c) {
    for (java.awt.Component x : c.getComponents()) if (x instanceof java.awt.Container) stale((java.awt.Container) x);
    c.invalidate();
  }

  private static void layoutAll(java.awt.Container c) {
    c.doLayout();
    for (java.awt.Component x : c.getComponents()) if (x instanceof java.awt.Container) layoutAll((java.awt.Container) x);
  }

  public static void main(String[] args) throws Exception {
    facts();
    profitBlock();
    partSold();
    imported();
    longHistory();
    view();
    System.out.println("PASS: the Ledger -- " + checks + " checks");
  }
}
