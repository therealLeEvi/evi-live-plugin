package com.evi.live;

import com.evi.live.journal.Store;
import com.evi.live.market.HourBucket;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.JButton;
import javax.swing.SwingUtilities;

/**
 * The larger window behind the item view's Expand button. Synthetic prices and trades only. Top movers as numbers (what
 * counts as a move, what is left out, when nothing is listed), the window's three tabs drawn offscreen, and the panel
 * handing the sidebar view's item across. The window frame itself needs a screen and is not opened here.
 */
public final class EviLiveExpandTest {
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
  /** The last complete hour. */
  private static final long END = Math.floorDiv(NOW_SEC, 3600) * 3600 - 3600;
  private static final int RISER = 1, FALLER = 2, CHEAP = 3, THIN = 4, ONE_SIDED = 5, STRAY = 6, ONE_HOUR = 7, NAMELESS = 8, FLAT = 9, SPIKE = 30;

  /** One item's row in one hour: both sides at {@code mid} +/- 1%, {@code units} on each side. */
  private static void row(StringBuilder sb, int id, long mid, long units) {
    row(sb, id, String.valueOf(mid + mid / 100), units, String.valueOf(mid - mid / 100), units);
  }

  private static void row(StringBuilder sb, int id, String hi, long hv, String lo, long lv) {
    if (sb.charAt(sb.length() - 1) != '{') sb.append(',');
    sb.append('"').append(id).append("\":[").append(hi).append(',').append(hv).append(',').append(lo).append(',').append(lv).append(']');
  }

  /**
   * The market {@code back} hours before the last complete one. The day-earlier window is hours 24-26 back, the newest
   * window hours 0-2 back. Items 10..18 rise by 1%..9% so the list has more risers than it shows.
   */
  private static HourBucket hour(int back) throws Exception {
    boolean now = back <= 2;
    StringBuilder sb = new StringBuilder("{\"ts\":").append(END - back * 3600L).append(",\"d\":{");
    row(sb, RISER, now ? 240_000 : 200_000, 10);
    row(sb, FALLER, now ? 900_000 : 1_000_000, 10);
    row(sb, CHEAP, now ? 80_000 : 50_000, 500);                      // a 60% rise, but under 100,000 gp
    row(sb, THIN, now ? 600_000 : 300_000, 2);                       // doubled, but 96 units in the day
    row(sb, SPIKE, now ? "180000" : "100000", 10, now ? "102000" : "100000", 10);   // buyers overpaid; sellers got what they got
    if (now) row(sb, ONE_SIDED, "500000", 10, "null", 0);            // buyers only: no middle to speak of
    else row(sb, ONE_SIDED, 250_000, 10);
    row(sb, STRAY, back == 1 ? 900_000 : now ? 210_000 : 200_000, 10);   // one wild hour of the newest three
    if (back != 0 && back != 1) row(sb, ONE_HOUR, back == 2 ? 400_000 : 200_000, 10);   // priced in one of the newest three
    row(sb, NAMELESS, now ? 330_000 : 300_000, 10);
    row(sb, FLAT, 150_000, 10);
    for (int k = 1; k <= 9; k++) row(sb, 9 + k, now ? 1_000_000 + k * 10_000 : 1_000_000, 10);
    return HourBucket.parseLine(sb.append("}}").toString());
  }

  private static List<HourBucket> hours(int newestBack, int oldestBack) throws Exception {
    List<HourBucket> out = new ArrayList<>();
    for (int back = oldestBack; back >= newestBack; back--) out.add(hour(back));
    return out;
  }

  /** The same hours without one item. */
  private static List<HourBucket> without(List<HourBucket> hours, int id) throws Exception {
    List<HourBucket> out = new ArrayList<>();
    for (HourBucket b : hours) {
      StringBuilder sb = new StringBuilder("{\"ts\":").append(b.ts).append(",\"d\":{");
      for (int r = 0; r < b.size(); r++) if (b.id(r) != id)
        row(sb, b.id(r), b.avgHigh(r) == HourBucket.NONE ? "null" : String.valueOf(b.avgHigh(r)), b.highVolume(r), b.avgLow(r) == HourBucket.NONE ? "null" : String.valueOf(b.avgLow(r)), b.lowVolume(r));
      out.add(HourBucket.parseLine(sb.append("}}").toString()));
    }
    return out;
  }

  private static List<String> texts(java.awt.Container c) {
    List<String> out = new ArrayList<>();
    for (Component x : c.getComponents()) {
      if (x instanceof javax.swing.JLabel) out.add(((javax.swing.JLabel) x).getText());
      else if (x instanceof java.awt.Container) out.addAll(texts((java.awt.Container) x));
    }
    return out;
  }

  private static String nameOf(int id) {
    return id == RISER ? "Riser" : id == FALLER ? "Faller" : id == STRAY ? "Stray" : id == NAMELESS ? null : "Item " + id;
  }

  private static TopMovers.Mover find(List<TopMovers.Mover> list, int id) {
    for (TopMovers.Mover m : list) if (m.itemId == id) return m;
    return null;
  }

  private static void movers() throws Exception {
    TopMovers m = TopMovers.of(hours(0, 30), NOW_SEC, EviLiveExpandTest::nameOf);
    same(null, m.problem, "a full day of stored hours gives lists");
    same(TopMovers.LIST, m.rising.size(), "the rising list is capped");
    same(SPIKE, m.rising.get(0).itemId, "a rise on one side only is still listed, by the middle of the two");
    same("+41.0%", m.rising.get(0).change(), "41% on the middle");
    same("buyers +80.0%", m.rising.get(0).buyers(), "but it was buyers who paid more");
    same("sellers +2.0%", m.rising.get(0).sellers(), "and sellers hardly got more");
    m = TopMovers.of(without(hours(0, 30), SPIKE), NOW_SEC, EviLiveExpandTest::nameOf);
    same("buyers +20.0%", m.rising.get(0).buyers(), "when both sides moved, both say so");
    same("sellers +20.0%", m.rising.get(0).sellers(), "the sellers' side too");
    same("sellers -10.0%", m.falling.get(0).sellers(), "a fall has its sides as well");
    same("sellers +0.0%", new TopMovers.Mover(1, "x", 1, 1, 1, 1, -0.0).sellers(), "no minus zero");
    check(ExpandView.MOVERS_ABOUT.contains("what buyers paid and what sellers took moved on their own"), "the two figures are explained");
    same(RISER, m.rising.get(0).itemId, "the largest rise comes first");
    same("Riser", m.rising.get(0).name, "under its name");
    same("+20.0%", m.rising.get(0).change(), "with the move in percent");
    same(240_000L, m.rising.get(0).price, "the price now is the middle of the two sides");
    same(200_000L, m.rising.get(0).before, "and so is the price a day earlier");
    for (int i = 1; i < m.rising.size(); i++) check(m.rising.get(i - 1).changePct >= m.rising.get(i).changePct, "risers are in order, place " + i);
    same(1, m.falling.size(), "one item fell");
    same(FALLER, m.falling.get(0).itemId, "the faller");
    same("-10.0%", m.falling.get(0).change(), "its move");
    same(END + 3600, m.asOf, "measured to the end of the newest stored hour");
    same(24, m.dayHoursStored, "from a whole day");
    for (List<TopMovers.Mover> list : List.of(m.rising, m.falling)) {
      check(find(list, CHEAP) == null, "an item under 100,000 gp is not listed, however far it moved");
      check(find(list, THIN) == null, "an item that barely traded is not listed");
      check(find(list, ONE_SIDED) == null, "an item with one side only has no price to compare");
      check(find(list, ONE_HOUR) == null, "one priced hour of three is not enough");
      check(find(list, FLAT) == null, "an item that did not move is on neither list");
    }
    TopMovers.Mover stray = find(m.rising, STRAY);
    check(stray != null, "the item with one wild hour is still measured");
    same("+5.0%", stray.change(), "from the middle hour of its three, not the wild one");
    same("item " + NAMELESS, find(m.rising, NAMELESS).name, "an item with no known name is called by its number");
    check(find(m.rising, 10) == null && find(m.rising, 11) == null, "the smallest rises fall off the capped list");

    // The Wiki publishes an hour late: the lists are measured to the newest hour that is stored.
    TopMovers late = TopMovers.of(hours(2, 32), NOW_SEC, EviLiveExpandTest::nameOf);
    same(null, late.problem, "two hours behind is still up to date");
    same(END - 2 * 3600L + 3600, late.asOf, "and says up to when");
    // an hour that has not closed yet is not read
    List<HourBucket> early = hours(0, 30);
    StringBuilder open = new StringBuilder("{\"ts\":").append(END + 3600).append(",\"d\":{");
    row(open, FALLER, 5_000_000, 10);
    early.add(HourBucket.parseLine(open.append("}}").toString()));
    TopMovers closed = TopMovers.of(early, NOW_SEC, EviLiveExpandTest::nameOf);
    same("-10.0%", closed.falling.get(0).change(), "the hour still open is left out");
    same(END + 3600, closed.asOf, "and the lists are not measured to its end");
    same(900_000L, closed.falling.get(0).price, "nor priced from it");

    same(TopMovers.NOT_UP_TO_DATE, TopMovers.of(hours(5, 40), NOW_SEC, null).problem, "stored hours that stop five hours ago list nothing");
    same(TopMovers.NOT_ENOUGH, TopMovers.of(hours(0, 10), NOW_SEC, null).problem, "ten stored hours cannot say what a day did");
    same(TopMovers.NOT_UP_TO_DATE, TopMovers.of(null, NOW_SEC, null).problem, "no hours at all");
    same(0, TopMovers.of(hours(5, 40), NOW_SEC, null).rising.size(), "and a problem carries no list");
    List<HourBucket> holes = new ArrayList<>();
    for (HourBucket b : hours(0, 30)) { long back = (END - b.ts) / 3600; if (back < 3 || back > 16) holes.add(b); }
    TopMovers holed = TopMovers.of(holes, NOW_SEC, null);
    same(TopMovers.NOT_ENOUGH, holed.problem, "with most of the day missing, units traded cannot be judged");
    List<HourBucket> few = new ArrayList<>();
    for (HourBucket b : hours(0, 30)) { long back = (END - b.ts) / 3600; if (back < 5 || back > 9) few.add(b); }
    TopMovers part = TopMovers.of(few, NOW_SEC, EviLiveExpandTest::nameOf);
    same(null, part.problem, "five missing hours still give lists");
    same(19, part.dayHoursStored, "and the count of stored hours says so");
    check(ExpandView.moversNoteText(part, ZoneId.of("UTC")).contains("19 of the last 24 hours are stored"), "which the note under the lists repeats");
    check(!ExpandView.moversNoteText(m, ZoneId.of("UTC")).contains("of the last 24 hours"), "a whole day needs no such remark");
    check(ExpandView.moversNoteText(m, ZoneId.of("UTC")).endsWith(ExpandView.MOVERS_CLICK), "the note says a click opens the item");
    same(ExpandView.MOVERS_LOADING, ExpandView.moversNoteText(null, ZoneId.of("UTC")), "before the answer it says it is reading");

    // the sentence above the lists states the same limits the numbers use
    check(ExpandView.MOVERS_ABOUT.contains("100,000 gp") && TopMovers.MIN_PRICE == 100_000, "the price limit is said");
    check(ExpandView.MOVERS_ABOUT.contains("at least 120 units") && TopMovers.MIN_UNITS_DAY == 120, "the units limit is said");
    check(ExpandView.MOVERS_ABOUT.contains("over 3 hours") && TopMovers.WINDOW_HOURS == 3, "the three hours are said");
    check(ExpandView.MOVERS_ABOUT.contains("not a forecast"), "and that it is not a forecast");
    check(!ExpandView.MOVERS_ABOUT.matches(".*\\b1 in \\d.*"), "nothing is phrased as odds");
  }

  // ---- a small trade record: one flip and one cancelled buy of item 100
  private static final int ITEM = 100, OTHER_ITEM = 200;
  private static final String ACCOUNT = "acct-a";
  private static final long T0 = (END - 30 * 3600L) * 1000;

  private static JsonObject offer(String state, String id, long price, long total, long filled, long spent) {
    JsonObject o = new JsonObject();
    o.addProperty("slot", 0);
    o.addProperty("state", state);
    o.addProperty("offerId", id);
    o.addProperty("itemId", "EMPTY".equals(state) ? 0 : ITEM);
    o.addProperty("name", "EMPTY".equals(state) ? "" : "Widget");
    o.addProperty("price", price);
    o.addProperty("total", total);
    o.addProperty("filled", filled);
    o.addProperty("spent", spent);
    o.addProperty("knownStart", true);
    return o;
  }

  private static long seq;

  private static void send(Store store, double hours, JsonObject first) {
    long ts = T0 + Math.round(hours * 3600_000L);
    JsonObject p = new JsonObject();
    p.addProperty("version", 1);
    p.addProperty("session", "session-a");
    p.addProperty("account", ACCOUNT);
    p.addProperty("seq", ++seq);
    p.addProperty("ts", ts);
    p.addProperty("loggedIn", true);
    JsonArray offers = new JsonArray();
    for (int i = 0; i < 8; i++) {
      JsonObject o = i == 0 ? first : offer("EMPTY", "empty-" + i, 0, 0, 0, 0);
      o.addProperty("slot", i);
      offers.add(o);
    }
    p.add("offers", offers);
    check(!store.ingest(p, ts), "the packet at hour " + hours + " is new to the record");
  }

  static Ledger ledger() {
    Store store = new Store(r -> { });
    send(store, 1.0, offer("BUYING", "b1", 1000, 20, 0, 0));
    send(store, 1.5, offer("BOUGHT", "b1", 1000, 20, 20, 20000));
    send(store, 1.6, offer("EMPTY", "e1", 0, 0, 0, 0));
    send(store, 2.0, offer("SELLING", "s1", 1100, 20, 0, 0));
    send(store, 3.0, offer("SOLD", "s1", 1100, 20, 20, 22000));
    send(store, 3.1, offer("EMPTY", "e2", 0, 0, 0, 0));
    send(store, 4.0, offer("BUYING", "c1", 900, 15, 0, 0));
    send(store, 4.2, offer("CANCELLED_BUY", "c1", 900, 15, 0, 0));
    send(store, 4.3, offer("EMPTY", "e3", 0, 0, 0, 0));
    long now = T0 + 6 * 3600_000L;
    return Ledger.of(ACCOUNT, ITEM, store.state(now), new ArrayList<>(store.offers()), null);
  }

  private static HourBucket priced(long ts, int item, int hi, int lo) throws Exception {
    return HourBucket.parseLine("{\"ts\":" + ts + ",\"d\":{\"" + item + "\":[" + hi + ",10," + lo + ",5]}}");
  }

  private static PriceGraph.Series week(int item) throws Exception {
    List<HourBucket> hours = new ArrayList<>();
    for (int i = 0; i < 168; i++) hours.add(priced(END - i * 3600L, item, 1400 + (i % 7), 1250 - (i % 5)));
    return PriceGraph.series(hours, item, NOW_SEC, 168);
  }

  private static int near(BufferedImage img, Color c) {
    int n = 0;
    for (int y = 0; y < img.getHeight(); y++) for (int x = 0; x < img.getWidth(); x++) {
      Color p = new Color(img.getRGB(x, y));
      if (Math.abs(p.getRed() - c.getRed()) + Math.abs(p.getGreen() - c.getGreen()) + Math.abs(p.getBlue() - c.getBlue()) < 40) n++;
    }
    return n;
  }

  private static BufferedImage draw(Component c, int w, int h) {
    c.setSize(w, h);
    layoutAll(c);
    BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
    Graphics2D g = img.createGraphics();
    c.paint(g);
    g.dispose();
    return img;
  }

  private static void layoutAll(Component c) {
    c.doLayout();
    if (c instanceof java.awt.Container) for (Component k : ((java.awt.Container) c).getComponents()) layoutAll(k);
  }

  private static void onEdt(ThrowingRunnable r) throws Exception {
    AtomicReference<Throwable> failed = new AtomicReference<>();
    SwingUtilities.invokeAndWait(() -> {
      try { r.run(); } catch (Throwable t) { failed.set(t); }
    });
    if (failed.get() instanceof AssertionError) throw (AssertionError) failed.get();
    if (failed.get() != null) throw new AssertionError("the window could not be built", failed.get());
  }

  private interface ThrowingRunnable { void run() throws Exception; }

  private static void window() throws Exception {
    Ledger l = ledger();
    same(2, l.rows.size(), "the record gives a flip and a cancelled buy");
    PriceGraph.Series week = week(ITEM);
    TopMovers m = TopMovers.of(without(hours(0, 30), SPIKE), NOW_SEC, EviLiveExpandTest::nameOf);
    onEdt(() -> {
      List<ItemView.Target> asked = new ArrayList<>();
      int[] moversAsked = {0};
      ExpandView view = new ExpandView(asked::add, () -> moversAsked[0]++);
      same(ExpandView.MARKET, view.tab(), "the window opens on the Market tab");
      ItemView.Target target = new ItemView.Target(ITEM, "Widget", "SELL · 0 / 16 at 1,500 gp", "Your ask", 1500, null, 0, 1480L);
      view.show(target);
      draw(view, 1040, 680);
      check(view.panes[ExpandView.MARKET].isVisible() && !view.panes[ExpandView.LEDGER].isVisible() && !view.panes[ExpandView.MOVERS].isVisible(), "only the Market tab is on screen");
      same(2, view.legendRows.getComponentCount(), "before the prices arrive the legend holds the player's own lines");
      view.data(OTHER_ITEM, ItemView.Data.unavailable("another item's answer"));
      check(view.data() == null, "prices for another item are dropped");
      view.data(ITEM, ItemView.Data.of(week, null));
      same(4, view.legendRows.getComponentCount(), "the ask, the break-even, and the two market sides");
      check(!view.note.isVisible(), "a fully stored range needs no note");

      // the large graph: both market lines, the player's lines, five labelled price levels, a gutter for the labels
      BufferedImage img = draw(view, 1040, 680);
      check(view.canvas.large, "the window's graph is the large one");
      check(view.canvas.getWidth() > 500 && view.canvas.getHeight() > 300, "and takes the room the window gives it");
      same(view.canvas.getWidth() - 70, view.canvas.plotWidth(), "prices are plotted left of the label gutter");
      long[] levels = view.canvas.gridPrices();
      same(5, levels.length, "five price levels are labelled");
      for (int i = 1; i < 5; i++) check(levels[i] > levels[i - 1], "lowest first, level " + i);
      check(levels[0] > 1200 && levels[4] < 1550, "inside the range the graph spans");
      check(near(img, ItemView.HIGH) > 200 && near(img, ItemView.LOW) > 200, "both market lines are drawn large");
      check(near(img, ItemView.BREAK_EVEN) > 50, "with the break-even across");
      same(23, view.canvas.slotAt(view.canvas.plotWidth() - 1), "the right edge of the plot is the newest of the 24 hours shown");
      ItemView.Canvas small = new ItemView.Canvas();
      small.setSize(205, ItemView.GRAPH_HEIGHT);
      small.set(week.tail(24), target, null);
      same(205, small.plotWidth(), "the sidebar's graph still spans its whole width");
      same(0, small.gridPrices().length, "and labels no levels");

      // Ledger: the sidebar's own totals and rows, as a table
      check(!view.totalsRow.isVisible(), "no totals before the trades arrive");
      same(ItemView.LEDGER_LOADING, view.ledgerNote.getText(), "the Ledger says it is reading");
      view.ledger(OTHER_ITEM, l);
      same(ItemView.LEDGER_LOADING, view.ledgerNote.getText(), "trades of another item are dropped");
      view.ledger(ITEM, l);
      view.tab(ExpandView.LEDGER);
      draw(view, 1040, 680);
      check(view.panes[ExpandView.LEDGER].isVisible() && !view.panes[ExpandView.MARKET].isVisible(), "the Ledger tab replaces the Market tab");
      same(6, view.totalsRow.getComponentCount(), "six totals");
      same(5 * (1 + l.rows.size()), view.table.getComponentCount(), "a header line and one line per entry, five columns each");
      same(l.rows.get(0).what, ((javax.swing.JLabel) view.table.getComponent(5 + 1)).getText(), "the first line is the list's first entry");
      same(Ledger.signed(l.rows.get(1).amount), ((javax.swing.JLabel) view.table.getComponent(10 + 3)).getText(), "the flip's result is in its column");
      same(ItemView.LEDGER_SOURCE, view.ledgerNote.getText(), "what the table covers");
      check(!view.ledgerNote.getText().contains("graph"), "with no word about a graph the window's Ledger does not have");
      same(0, moversAsked[0], "nothing has asked for the movers yet");
      view.ledger(ITEM, Ledger.unavailable("Your trades could not be read."));
      same(0, view.table.getComponentCount(), "an unreadable record shows no table");
      same("Your trades could not be read.", view.ledgerNote.getText(), "and says why");
      view.ledger(ITEM, l);

      // Top movers: asked for when the tab opens, listed, and a click opens that item here
      view.tab(ExpandView.MOVERS);
      same(1, moversAsked[0], "opening Top movers asks for them");
      same(ExpandView.MOVERS_LOADING, view.moversNote.getText(), "and says it is reading");
      same(1, view.rising.getComponentCount(), "only the heading until they arrive");
      view.movers(m);
      draw(view, 1040, 680);
      same(1 + TopMovers.LIST, view.rising.getComponentCount(), "the heading and seven risers");
      same(1 + 1, view.falling.getComponentCount(), "the heading and the one faller");
      JButton first = (JButton) view.rising.getComponent(1);
      check(first.getAccessibleContext().getAccessibleName().startsWith("Riser: 240,000 gp now, 200,000 a day earlier (+20.0%; buyers +20.0%, sellers +20.0%)"), "a row says what it shows");
      check(texts(first).contains("buyers +20.0%") && texts(first).contains("sellers +20.0%"), "and both sides are drawn under the name");
      first.doClick();
      same(1, asked.size(), "a click asks for that item's prices and trades");
      same(RISER, asked.get(0).itemId, "the clicked item");
      same(RISER, view.target().itemId, "the window is now on it");
      same(ExpandView.MARKET, view.tab(), "on its Market tab");
      check(view.target().subtitle.startsWith(ExpandView.FROM_MOVERS) && view.target().subtitle.contains("+20.0%"), "saying where it came from");
      check(view.data() == null, "the previous item's prices are gone");
      same(0, view.table.getComponentCount(), "and so are its trades");
      same(0, view.legendRows.getComponentCount(), "an item from the list has no ask or bid of the player's to draw");
      view.data(RISER, ItemView.Data.of(week(RISER), null));
      same(2, view.legendRows.getComponentCount(), "only the two market sides");
      same(1, moversAsked[0], "going to the Market tab does not ask for the movers again");
      view.tab(ExpandView.MOVERS);
      same(2, moversAsked[0], "coming back to Top movers reads them afresh");
      same(1 + TopMovers.LIST, view.rising.getComponentCount(), "the last lists stay on screen meanwhile");
      view.movers(TopMovers.unavailable(TopMovers.NOT_ENOUGH));
      same(1, view.rising.getComponentCount(), "a problem leaves only the headings");
      same(TopMovers.NOT_ENOUGH, view.moversNote.getText(), "and the reason under them");
      view.paint();   // a theme change repaints without losing the state
      same(ExpandView.MOVERS, view.tab(), "the tab survives a repaint");
    });
  }

  private static void panel() throws Exception {
    Ledger l = ledger();
    PriceGraph.Series week = week(ITEM);
    EviLivePanel[] made = new EviLivePanel[1];
    List<ItemView.Target> asked = new ArrayList<>();
    onEdt(() -> {
      EviLivePanel panel = new EviLivePanel(() -> { }, () -> { }, () -> { }, () -> { }, () -> { }, () -> { }, () -> { }, level -> { });
      made[0] = panel;
      panel.onExpand(asked::add, () -> { });
      check(new ItemView(() -> { }, null).expandButton == null, "a view built without an Expand action has no button");
      JButton expand = panel.itemView.expandButton;
      check(expand != null, "the sidebar's item view has the Expand button");
      same(ItemView.EXPAND_TIP, EviLivePanel.plainTip(expand.getToolTipText()), "its tooltip");
      same("Expand into a larger window", expand.getAccessibleContext().getAccessibleName(), "its name for a screen reader");
      check(expand.getIcon() != null && expand.getText().isEmpty(), "drawn as a picture, so no font glyph is needed");
      panel.fillExpand();
      check(panel.expandView.target() == null, "with no item open there is nothing to expand");
      ItemView.Target target = new ItemView.Target(ITEM, "Widget", "SELL", "Your ask", 1500, null, 0, null);
      panel.showItemNow(target);
      panel.itemView.data(ITEM, ItemView.Data.of(week, null));
      panel.itemView.ledger(ITEM, l);
      panel.itemView.tab(true);
      expand.doClick();   // no screen here: the content is filled, no window is made
      check(panel.expandView.target() == target, "Expand hands the sidebar view's item to the window");
      check(panel.expandView.data() == panel.itemView.data(), "with the prices already read, not read again");
      same(5 * (1 + l.rows.size()), panel.expandView.table.getComponentCount(), "and the trades already read");
      same(ExpandView.LEDGER, panel.expandView.tab(), "on the tab the sidebar view was on");
      check(panel.itemOpen() && panel.itemView.target() == target, "the sidebar view stays as it was");
      // a mover picked in the window: its answers reach the window and not the sidebar view
      panel.expandView.openMover(new TopMovers.Mover(OTHER_ITEM, "Gadget", 240_000, 200_000, 20, 20, 20));
      same(1, asked.size(), "the panel passes the request on to the plugin");
      same(OTHER_ITEM, asked.get(0).itemId, "for the picked item");
    });
    ItemView.Data other = ItemView.Data.of(week(OTHER_ITEM), null);
    made[0].itemData(OTHER_ITEM, other);
    made[0].itemLedger(OTHER_ITEM, Ledger.unavailable("Your trades could not be read."));
    made[0].itemData(ITEM, ItemView.Data.unavailable("late"));
    EviLivePlugin.loadMovers(made[0], null, NOW_SEC);
    onEdt(() -> {
      EviLivePanel panel = made[0];
      check(panel.expandView.data() == other, "the window took the picked item's prices");
      same("Your trades could not be read.", panel.expandView.ledgerNote.getText(), "and its trades");
      same(ITEM, panel.itemView.target().itemId, "the sidebar view is still on its own item");
      same("late", panel.itemView.data().problem, "and took its own answer");
      same("No price history on this setup.", panel.expandView.moversNote.getText(), "without a price record the movers tab says so");
      panel.closeItem();
      same(OTHER_ITEM, panel.expandView.target().itemId, "Back in the sidebar leaves the window alone");
    });
    made[0].closeExpand();   // nothing was opened: must be harmless
    onEdt(() -> { });
  }

  public static void main(String[] args) throws Exception {
    movers();
    window();
    panel();
    System.out.println("PASS: the Expand window -- " + checks + " checks");
  }
}
