package com.evi.live;

import com.evi.live.market.HourBucket;
import com.evi.live.market.LatestPrices;
import com.evi.live.market.WikiJson;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.awt.image.BufferedImage;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.text.DefaultCaret;

/**
 * The price graph (stage 1: the item view's Market side). Synthetic hours only. The numbers ({@link PriceGraph}), the words
 * ({@link ItemView}'s legend, latest line and hover text), an offscreen drawing read back pixel by pixel, and the sidebar
 * turning into the item view and back.
 */
public final class EviLivePriceGraphTest {
  private static int checks;

  private static void check(boolean ok, String what) {
    checks++;
    if (!ok) throw new AssertionError(what);
  }

  private static void same(Object want, Object got, String what) {
    checks++;
    if (want == null ? got != null : !want.equals(got)) throw new AssertionError(what + ": wanted [" + want + "], got [" + got + "]");
  }

  private static final long NOW = 1_800_000_000L + 1234;                      // some second inside an hour
  private static final long END = Math.floorDiv(NOW, 3600) * 3600 - 3600;     // the last complete hour's start
  private static final int ITEM = 4151;

  /** An archive line for one hour: {@code rows} are "id:[hi,hv,lo,lv]" in ascending id order. */
  private static HourBucket hour(long ts, String... rows) throws Exception {
    StringBuilder sb = new StringBuilder("{\"ts\":").append(ts).append(",\"d\":{");
    for (int i = 0; i < rows.length; i++) {
      String[] kv = rows[i].split(":", 2);
      sb.append(i > 0 ? "," : "").append('"').append(kv[0]).append("\":").append(kv[1]);
    }
    return HourBucket.parseLine(sb.append("}}").toString());
  }

  private static void visit(Container parent, List<Component> out) {
    for (Component c : parent.getComponents()) {
      out.add(c);
      if (c instanceof Container) visit((Container) c, out);
    }
  }

  private static List<Component> all(Container root) {
    List<Component> out = new ArrayList<>();
    visit(root, out);
    return out;
  }

  private static void click(Component c) {
    MouseEvent e = new MouseEvent(c, MouseEvent.MOUSE_CLICKED, 0, 0, 3, 3, 1, false, MouseEvent.BUTTON1);
    for (MouseListener l : c.getMouseListeners()) l.mouseClicked(e);
  }

  private static int near(BufferedImage img, Color c, int y0, int y1) {
    int n = 0;
    for (int y = y0; y < y1; y++) for (int x = 0; x < img.getWidth(); x++) {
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

  private static void numbers() throws Exception {
    List<HourBucket> hours = new ArrayList<>();
    hours.add(hour(END, ITEM + ":[900,10,880,5]", "9999:[5,1,4,1]"));
    hours.add(hour(END - 3600, ITEM + ":[null,0,870,7]"));               // only sellers that hour
    hours.add(hour(END - 2 * 3600, "9999:[5,1,4,1]"));                   // stored, the item did not trade
    hours.add(hour(END - 5 * 3600, ITEM + ":[910,3,860,2]"));
    hours.add(hour(END - 24 * 3600, ITEM + ":[1,1,1,1]"));               // outside a 24h window (slot -1)
    hours.add(hour(END + 3600, ITEM + ":[7777,1,7777,1]"));              // the running hour: not part of the graph
    hours.add(hour(END - 1800, ITEM + ":[5555,1,5555,1]"));              // not on the hour: ignored
    hours.add(null);
    PriceGraph.Series s = PriceGraph.series(hours, ITEM, NOW, 24);
    same(24, s.size(), "one slot per hour");
    same(END, s.ts(23), "the newest slot is the last complete hour");
    same(END - 23L * 3600, s.ts(0), "the oldest slot");
    same(900L, s.hi[23], "buyers paid, newest hour");
    same(880L, s.lo[23], "sellers took, newest hour");
    same(15L, s.vol[23], "units traded are both sides");
    same(0L, s.hi[22], "a missing average is an empty slot, never a guess");
    same(870L, s.lo[22], "the other side of that hour is kept");
    check(s.stored[21] && s.hi[21] == 0 && s.lo[21] == 0 && s.vol[21] == 0, "a stored hour the item did not trade in is empty but stored");
    check(!s.stored[20], "an hour the archive does not hold is not stored");
    same(910L, s.hi[18], "five hours back");
    for (int i = 0; i < 24; i++) check(s.hi[i] != 1 && s.hi[i] != 7777 && s.hi[i] != 5555, "nothing from outside the window, the running hour or an off-hour stamp");
    same(4, s.storedHours(), "stored hours counted");
    same(15L + 7 + 5, s.unitsTraded(), "units over the range");
    same(23, s.lastPriced(s.hi), "the last hour buyers paid");
    PriceGraph.Series quiet = PriceGraph.series(hours.subList(3, 4), ITEM, NOW, 24);
    same(-1, quiet.lastPriced(quiet.hi), "a print five hours old is not 'the last hour'");
    PriceGraph.Series tail = s.tail(6);
    same(6, tail.size(), "the tail is the newest slots");
    same(910L, tail.hi[0], "the tail keeps its order");
    same(END, tail.ts(5), "the tail ends at the same hour");
    same(24, s.tail(99).size(), "a tail longer than the series is the series");
    check(!PriceGraph.series(null, ITEM, NOW, 24).hasPrices(), "no buckets: nothing to draw, no exception");

    PriceGraph.Frame f = PriceGraph.frame(s, 1000, 0, 800);
    check(f != null && f.min < 800 && f.max > 1000, "the scale holds the player's lines as well as the prints");
    check(Math.abs(f.y(1000, 0, 100) - f.y(800, 0, 100)) > 80, "the lines sit near the two ends");
    check(f.y(1000, 0, 100) < f.y(800, 0, 100), "a higher price is drawn higher");
    check(PriceGraph.frame(PriceGraph.series(null, ITEM, NOW, 24)) == null, "nothing to scale to is null, not a made-up range");
    PriceGraph.Frame flat = PriceGraph.frame(PriceGraph.series(null, ITEM, NOW, 24), 500);
    check(flat != null && flat.max > flat.min, "one flat price still gets a band");

    // five-minute periods: the same layout with a 300 s step
    long end5 = Math.floorDiv(NOW, 300) * 300 - 300;
    List<HourBucket> fives = new ArrayList<>();
    fives.add(hour(end5, ITEM + ":[905,2,885,1]"));
    fives.add(hour(end5 - 300, ITEM + ":[904,1,null,0]"));
    fives.add(hour(end5 - 71 * 300L, ITEM + ":[890,4,870,4]"));        // the oldest slot of the 6h view
    fives.add(hour(end5 - 72 * 300L, ITEM + ":[1,1,1,1]"));            // just outside it
    fives.add(hour(end5 - 150, ITEM + ":[5555,1,5555,1]"));            // not on a five-minute boundary: ignored
    PriceGraph.Series five = PriceGraph.series(fives, ITEM, NOW, PriceGraph.FIVE_SLOTS, PriceGraph.FIVE);
    same(288, five.size(), "24 hours of five-minute periods");
    same(300, five.step, "the step is carried");
    same(end5, five.ts(287), "the newest slot is the last complete period");
    same(end5 - 300, five.ts(286), "slots are five minutes apart");
    same(905L, five.hi[287], "the newest period");
    check(five.hi[286] == 904 && five.lo[286] == 0, "one side missing stays missing");
    PriceGraph.Series six = PriceGraph.forRange(PriceGraph.Range.SIX_HOURS, s, five);
    check(six.step == 300 && six.size() == 72, "6h is drawn from 72 five-minute periods when they are stored");
    same(890L, six.hi[0], "its oldest slot");
    for (long v : six.hi) check(v != 1 && v != 5555, "nothing from outside the six hours or off the boundary");
    same("5m bars · 12 traded", PriceGraph.caption(six), "the caption names the bars drawn");
    check(PriceGraph.forRange(PriceGraph.Range.DAY, s, five).size() == 288, "24h is the whole five-minute day");
    PriceGraph.Series weekOnly = PriceGraph.forRange(PriceGraph.Range.WEEK, s, five);
    check(weekOnly.step == 3600, "7d is always hourly");
    PriceGraph.Series off = PriceGraph.forRange(PriceGraph.Range.DAY, s, null);
    check(off.step == 3600 && off.size() == 24, "the setting off: 24h falls back to hourly bars");
    same(6, PriceGraph.forRange(PriceGraph.Range.SIX_HOURS, s, null).size(), "and 6h to six hourly bars");
    PriceGraph.Series nothingYet = PriceGraph.series(new ArrayList<>(), ITEM, NOW, PriceGraph.FIVE_SLOTS, PriceGraph.FIVE);
    check(PriceGraph.forRange(PriceGraph.Range.DAY, s, nothingYet).step == 3600, "on but nothing stored yet: hourly bars, not an empty graph");
    check(PriceGraph.forRange(PriceGraph.Range.DAY, null, null) == null, "no series at all is null");
    same(288 - 2 - 2, five.missing(), "periods not stored are counted, leaving out the newest two (the Wiki is always a little behind)");
    List<HourBucket> edge = new ArrayList<>();
    for (int i = 2; i < 288; i++) edge.add(hour(end5 - i * 300L, ITEM + ":[900,1,890,1]"));
    same(0, PriceGraph.series(edge, ITEM, NOW, 288, 300).missing(), "only the two newest periods absent is not a gap worth naming");

    Locale before = Locale.getDefault();
    try {
      Locale.setDefault(new Locale("nl", "NL"));
      same("1,234,567", PriceGraph.gp(1234567), "grouping is en-US on a Dutch machine");
      same("1h bars · 27 traded", PriceGraph.caption(s), "the axis caption");
    } finally {
      Locale.setDefault(before);
    }
  }

  private static void words() throws Exception {
    EviLivePlugin.OfferRow sell = new EviLivePlugin.OfferRow(0, ITEM, 910000, 4, 12, false, "Abyssal whip", "SELLING");
    EviLivePlugin.OfferRow buy = new EviLivePlugin.OfferRow(1, ITEM, 794000, 0, 12, true, "Abyssal whip", "BUYING");
    ItemView.Target ask = ItemView.Target.ofOffer(sell, 901632L);
    same("Your ask", ask.priceLabel, "a sell offer's line");
    same("SELL · 4 / 12 at 910,000 gp", ask.subtitle, "a sell offer's subtitle");
    same(901632L, ask.breakEven, "a sell keeps the break-even the engine named");
    ItemView.Target bid = ItemView.Target.ofOffer(buy, 901632L);
    same("Your bid", bid.priceLabel, "a buy offer's line");
    check(bid.breakEven == null, "a buy offer has no break-even line");
    check(ItemView.Target.ofOffer(sell, null).breakEven == null && ItemView.Target.ofOffer(sell, 0L).breakEven == null, "an unknown break-even is absent, never zero");
    same("item 7", ItemView.Target.ofOffer(new EviLivePlugin.OfferRow(0, 7, 1, 0, 1, true, null, "BUYING"), null).name, "a nameless item is named by its id");

    Suggestion s = new Suggestion();
    s.itemId = ITEM; s.name = "Abyssal whip"; s.action = "buy"; s.quantity = 12; s.buyPrice = 794000; s.sellPrice = 833000;
    ItemView.Target sug = ItemView.Target.ofSuggestion(s);
    same("EVI's buy price", sug.priceLabel, "a buy suggestion's first line");
    same("EVI's sell price", sug.secondLabel, "a buy suggestion's second line");
    same(833000L, sug.second, "the second line's price");
    check(sug.subtitle.endsWith("EVI's suggestion"), "the subtitle says whose price it is");
    // a card that leads with the patient bid: the view shows the bid, not the quote, and no sell price
    s.patientBid = new Suggestion.PatientBid(); s.patientBid.price = 700000;
    ItemView.Target led = ItemView.Target.ofSuggestion(s);
    same(700000L, led.price, "the line is the bid the card, the hint and the hotkey use");
    same("EVI's patient bid", led.priceLabel, "under its own name");
    check(led.subtitle.startsWith(EviLivePanel.PATIENT_BID_HEAD) && led.subtitle.contains("700,000") && !led.subtitle.contains("794,000"), "the subtitle too: " + led.subtitle);
    check(led.second == 0 && led.secondLabel == null, "no sell price is promised on a bid");
    s.buyNow = true;
    same(794000L, ItemView.Target.ofSuggestion(s).price, "after 'buy now' it is the quote again");
    s.patientBid = null; s.buyNow = false;
    s.action = "sell"; s.breakEvenPrice = 810000L;
    ItemView.Target sugSell = ItemView.Target.ofSuggestion(s);
    same("EVI's sell price", sugSell.priceLabel, "a sell suggestion's line");
    same(810000L, sugSell.breakEven, "a sell suggestion's break-even is the engine's");
    check(sugSell.second == 0, "a sell suggestion has one price line");

    List<HourBucket> hours = new ArrayList<>();
    hours.add(hour(END, ITEM + ":[900000,10,880000,5]"));
    PriceGraph.Series series = PriceGraph.series(hours, ITEM, NOW, 24);
    List<ItemView.Entry> legend = ItemView.legend(ask, series);
    same(4, legend.size(), "ask, break-even, buyers, sellers");
    same("Your ask", legend.get(0).label, "legend order");
    same("910,000", legend.get(0).value, "the ask's value");
    same("Break-even", legend.get(1).label, "break-even second");
    check(legend.get(1).dashed && !legend.get(0).dashed, "break-even is dashed, the ask solid");
    same("900,000", legend.get(2).value, "buyers paid");
    same("880,000", legend.get(3).value, "sellers took");
    same(3, ItemView.legend(bid, series).size(), "no break-even entry without a break-even");
    List<ItemView.Entry> none = ItemView.legend(bid, PriceGraph.series(null, ITEM, NOW, 24));
    same("no trades", none.get(1).value, "no print is said, not shown as 0");
    same(1, ItemView.legend(bid, null).size(), "before the hours arrive only the player's own line is listed");
    for (ItemView.Entry e : legend) check(!e.label.toLowerCase(Locale.ROOT).contains("forecast") && !e.label.toLowerCase(Locale.ROOT).contains("predict"), "no predicted line");

    ZoneId utc = ZoneId.of("UTC");
    LatestPrices latest = WikiJson.latest("{\"data\":{\"" + ITEM + "\":{\"high\":864682,\"highTime\":" + (NOW - 600) + ",\"low\":864000,\"lowTime\":" + (NOW - 3 * 86400) + "},"
      + "\"7\":{\"high\":null,\"highTime\":null,\"low\":55,\"lowTime\":" + (NOW - 60) + "}}}");
    String text = ItemView.latestText(latest.get(ITEM), NOW, utc);
    String[] two = text.split("\n");
    same(2, two.length, "one line per side, so neither wraps: " + text);
    check(two[0].matches("Latest buy 864,682 at \\d\\d:\\d\\d"), "today is a clock time: " + two[0]);
    check(two[1].matches("Latest sell 864,000 at \\d{1,2} [A-Z][a-z]{2} \\d\\d:\\d\\d"), "an older print carries its date: " + two[1]);
    String one = ItemView.latestText(latest.get(7), NOW, utc);
    check(one.startsWith("Latest sell 55 at ") && !one.contains("buy"), "only the side that has a print: " + one);
    check(ItemView.latestText(null, NOW, utc) == null, "no quote, no line");

    String hover = ItemView.Canvas.hourText(series, 23, utc);
    check(hover.endsWith(": buyers paid 900,000, sellers took 880,000, 15 traded"), "the hover text: " + hover);
    check(ItemView.Canvas.hourText(series, 0, utc).endsWith("not in EVI's price history yet"), "a missing hour says so");
  }

  private static void drawing() throws Exception {
    List<HourBucket> hours = new ArrayList<>();
    for (int i = 0; i < 24; i++) hours.add(hour(END - i * 3600L, ITEM + ":[" + (900 + i * 3) + ",10," + (850 - i * 2) + ",5]"));
    PriceGraph.Series series = PriceGraph.series(hours, ITEM, NOW, 24);
    AtomicReference<AssertionError> failed = new AtomicReference<>();
    SwingUtilities.invokeAndWait(() -> {
      try {
        ItemView.Canvas canvas = new ItemView.Canvas();
        EviLivePlugin.OfferRow sell = new EviLivePlugin.OfferRow(0, ITEM, 940, 0, 12, false, "Abyssal whip", "SELLING");
        canvas.set(series, ItemView.Target.ofOffer(sell, 920L), null);
        BufferedImage img = draw(canvas);
        check(near(img, ItemView.HIGH, 0, 155) > 40, "the buyers' line is drawn");
        check(near(img, ItemView.LOW, 0, 155) > 40, "the sellers' line is drawn");
        check(near(img, ItemView.VOLUME, 156, ItemView.GRAPH_HEIGHT) > 200, "units traded are bars under the prices");
        check(near(img, ItemView.PRICE, 0, 155) > 150, "the ask runs across the whole width");
        check(near(img, ItemView.BREAK_EVEN, 0, 155) > 30, "the break-even line is drawn");
        check(near(img, ItemView.SECOND, 0, 155) == 0, "no second line without a second price");
        canvas.set(series, ItemView.Target.ofOffer(sell, null), null);
        check(near(draw(canvas), ItemView.BREAK_EVEN, 0, 155) == 0, "no break-even line when the engine named none");
        canvas.set(null, ItemView.Target.ofOffer(sell, null), ItemView.LOADING);
        BufferedImage empty = draw(canvas);
        check(near(empty, ItemView.HIGH, 0, 155) == 0 && near(empty, ItemView.PRICE, 0, 155) == 0, "nothing is drawn before the hours arrive");
        same(-1, canvas.slotAt(204), "no series, no slot");
        canvas.set(series, ItemView.Target.ofOffer(sell, null), null);
        canvas.setSize(205, ItemView.GRAPH_HEIGHT);
        same(0, canvas.slotAt(0), "the left edge is the oldest hour");
        same(23, canvas.slotAt(204), "the right edge is the newest hour");
        same(ItemView.GRAPH_HEIGHT, canvas.getPreferredSize().height, "the graph's height is fixed");
      } catch (AssertionError e) {
        failed.set(e);
      }
    });
    if (failed.get() != null) throw failed.get();
  }

  private static void sidebar() throws Exception {
    AtomicReference<AssertionError> failed = new AtomicReference<>();
    AtomicReference<EviLivePanel> built = new AtomicReference<>();
    List<ItemView.Target> opened = new ArrayList<>();
    SwingUtilities.invokeAndWait(() -> {
      EviLivePanel panel = new EviLivePanel(() -> { }, () -> { }, () -> { }, () -> { }, () -> { }, () -> { }, () -> { });
      built.set(panel);
      panel.onOpenItem(opened::add);
      List<EviLivePlugin.OfferRow> rows = new ArrayList<>();
      rows.add(new EviLivePlugin.OfferRow(0, ITEM, 910000, 4, 12, false, "Abyssal whip", "SELLING"));
      rows.add(new EviLivePlugin.OfferRow(1, 0, 5, 0, 1, true, "Unknown", "BUYING"));
      panel.renderOffers(rows);
    });
    EviLivePanel panel = built.get();
    Suggestion s = new Suggestion();
    s.itemId = 561; s.name = "Nature rune"; s.action = "buy"; s.quantity = 1000; s.buyPrice = 100; s.sellPrice = 110;
    s.verdict = new Suggestion.Verdict();
    s.verdict.level = "clear"; s.verdict.label = "Looks fine";
    Suggestion.Check c = new Suggestion.Check();
    c.ok = Boolean.TRUE; c.text = "Margin clears the tax";
    s.verdict.checks = new ArrayList<>();
    s.verdict.checks.add(c);
    panel.suggestion(s, "Buy Nature rune");
    SwingUtilities.invokeAndWait(() -> {
      try {
        List<Component> opens = new ArrayList<>();
        for (Component x : all(panel)) if (x instanceof JComponent && ItemView.GRAPH_TIP.equals(((JComponent) x).getToolTipText())) opens.add(x);
        same(2, opens.size(), "the offer row with an item and the suggested item's name open the graph; an offer without an item id does not");
        check(!panel.itemOpen(), "the sidebar starts as the sidebar");
        for (Component x : opens) if (x instanceof JLabel) {
          JLabel named = (JLabel) x;
          check("Nature rune".equals(named.getText()) && named.getIcon() instanceof CardBorder.Arrow
            && named.getHorizontalTextPosition() == javax.swing.SwingConstants.LEADING, "the suggested item's name has the arrow behind it");
          mouse(named, MouseEvent.MOUSE_ENTERED);
          check(((CardBorder.Arrow) named.getIcon()).isLit(), "lit under the mouse");
          mouse(named, MouseEvent.MOUSE_EXITED);
          check(!((CardBorder.Arrow) named.getIcon()).isLit(), "and not once it has left");
          mouse(named, MouseEvent.MOUSE_ENTERED);
          click(named);
          check(!((CardBorder.Arrow) named.getIcon()).isLit(), "nor once the view has opened");
          opened.clear();
        }
        for (Component x : opens) click(x);
        same(2, opened.size(), "each click asks for one item");
        ItemView.Target offer = null, sug = null;
        for (ItemView.Target t : opened) { if (t.itemId == ITEM) offer = t; if (t.itemId == 561) sug = t; }
        check(offer != null && "Your ask".equals(offer.priceLabel) && offer.price == 910000, "the offer row asks for its own offer");
        check(offer != null && offer.breakEven == null, "the panel names no break-even itself; the plugin adds the engine's");
        check(sug != null && "EVI's buy price".equals(sug.priceLabel) && sug.second == 110, "the suggestion asks with both of its prices");

        panel.showItemNow(offer.withBreakEven(901632L));
        check(panel.itemOpen(), "the sidebar turned into the item view");
        List<Component> shown = all(panel);
        check(shown.contains(panel.itemView.canvas), "the graph is on screen");
        boolean named = false, sidebarGone = true;
        for (Component x : shown) {
          if (x instanceof JLabel && "Abyssal whip".equals(((JLabel) x).getText())) named = true;
          if (x instanceof JButton && "Skip".equals(((JButton) x).getText())) sidebarGone = false;
        }
        check(named, "the item's name heads the view");
        check(sidebarGone, "the normal sidebar is not shown at the same time");
        for (Component x : all(panel.itemView)) if (x instanceof JTextArea)
          same(DefaultCaret.NEVER_UPDATE, ((DefaultCaret) ((JTextArea) x).getCaret()).getUpdatePolicy(), "every text area in the view pins its caret");
        same(PriceGraph.Range.DAY, panel.itemView.range(), "it opens on 24h");
        JButton week = null, back = null;
        for (Component x : shown) if (x instanceof JButton) {
          if ("7d".equals(((JButton) x).getText())) week = (JButton) x;
          if (((JButton) x).getText() != null && ((JButton) x).getText().endsWith("Back")) back = (JButton) x;
        }
        check(week != null && back != null, "the range buttons and Back exist");
        week.doClick();
        same(PriceGraph.Range.WEEK, panel.itemView.range(), "a range button changes the range");
        same(EviTheme.palette().accent, week.getBackground(), "the chosen range is the filled one");

        // data for another item is dropped; data for this one is drawn
        panel.itemView.data(ITEM, ItemView.Data.of(PriceGraph.series(new ArrayList<>(), ITEM, NOW, 168), null));
        check(panel.itemView.note.isVisible() && panel.itemView.note.getText().contains("0 of these 168 hours"), "missing hours are named as missing: " + panel.itemView.note.getText());
        panel.itemView.data(999, ItemView.Data.unavailable("wrong item"));
        check(panel.itemView.note.isVisible() && panel.itemView.note.getText().contains("0 of these 168 hours"), "an answer for another item (a slow read after the view moved on) changes nothing");
        check(!panel.itemView.latestLine.isVisible(), "no latest line without a quote");

        back.doClick();
        check(!panel.itemOpen(), "Back returns to the sidebar");
        boolean skipBack = false;
        for (Component x : all(panel)) if (x instanceof JButton && "Skip".equals(((JButton) x).getText())) skipBack = true;
        check(skipBack, "the normal sidebar is back");
        panel.closeItem();
        check(!panel.itemOpen(), "closing twice is harmless");
      } catch (AssertionError e) {
        failed.set(e);
      }
    });
    if (failed.get() != null) throw failed.get();

    // the plugin's hand-off with no built-in price record: the view opens and says why it is empty
    SwingUtilities.invokeAndWait(() -> panel.showItemNow(new ItemView.Target(ITEM, "Abyssal whip", null, "Your ask", 910000, null, 0, null)));
    EviLivePlugin.loadItemData(panel, ITEM, null, NOW, true);
    SwingUtilities.invokeAndWait(() -> { });
    SwingUtilities.invokeAndWait(() -> {
      try {
        BufferedImage img = draw(panel.itemView.canvas);
        check(near(img, ItemView.HIGH, 0, 155) == 0, "no price record, no lines");
        check(panel.itemOpen(), "the view stays open with its reason");
      } catch (AssertionError e) {
        failed.set(e);
      }
    });
    if (failed.get() != null) throw failed.get();
  }

  private static void mouse(Component c, int id) {
    MouseEvent e = new MouseEvent(c, id, 0, 0, 3, 3, 0, false, MouseEvent.NOBUTTON);
    for (MouseListener l : c.getMouseListeners()) if (id == MouseEvent.MOUSE_ENTERED) l.mouseEntered(e); else l.mouseExited(e);
  }

  private static CardBorder edgeOf(Component c) {
    if (!(c instanceof JPanel) || !(((JPanel) c).getBorder() instanceof javax.swing.border.CompoundBorder)) return null;
    javax.swing.border.Border out = ((javax.swing.border.CompoundBorder) ((JPanel) c).getBorder()).getOutsideBorder();
    return out instanceof CardBorder ? (CardBorder) out : null;
  }

  /** The card whose first label reads {@code first} and that also holds {@code second}. */
  private static JPanel card(EviLivePanel panel, String first, String second) {
    for (Component c : all(panel)) if (edgeOf(c) != null) {
      List<String> said = new ArrayList<>();
      for (Component x : all((java.awt.Container) c)) if (x instanceof JLabel) said.add(((JLabel) x).getText());
      if (said.contains(first) && said.contains(second)) return (JPanel) c;
    }
    throw new AssertionError("no card " + first + " / " + second);
  }

  private static EviLivePlugin.RelistAdvice note(int itemId, String label, Double offerPrice, Boolean holding) {
    EviLivePlugin.RelistAdvice a = new EviLivePlugin.RelistAdvice();
    a.itemId = itemId; a.name = "Item " + itemId; a.label = label; a.level = "caution"; a.message = label + ", said in full."; a.figures = "figures";
    a.offerPrice = offerPrice; a.holding = holding; a.buyId = Boolean.TRUE.equals(holding) ? "lot" : null;
    return a;
  }

  private static String engineSource(String engineClass) throws Exception {
    return TestFiles.text(TestFiles.at(TestFiles.project(), "src", "main", "java", "com", "evi", "live", "engine", engineClass + ".java"));
  }

  /** Which offer a warning belongs to, and the warnings and rows on screen: the arrow, the highlight, the click. */
  private static void clickableCards() throws Exception {
    EviLivePlugin.ActiveOffer buy = new EviLivePlugin.ActiveOffer(-1, 1, 100, true, "Both", 5), sell = new EviLivePlugin.ActiveOffer(-1, 1, 120, false, "Both", 5),
      sell2 = new EviLivePlugin.ActiveOffer(-1, 1, 130, false, "Both", 5), only = new EviLivePlugin.ActiveOffer(-1, 2, 50, true, "Only", 5);
    List<EviLivePlugin.ActiveOffer> offers = java.util.Arrays.asList(buy, sell, sell2, only);
    same(sell2, EviLivePlugin.offerOf(note(1, "Not selling", 130.0, null), offers), "a relist note is the sell offer at its own price");
    same(null, EviLivePlugin.offerOf(note(1, "Market moved away", 999.0, null), offers), "a relist note at a price no offer has now: none, not a guess");
    same(null, EviLivePlugin.offerOf(note(1, "Below break-even", null, null), offers), "two sells and a note without a price: none, not the first");
    same(sell, EviLivePlugin.offerOf(note(1, "Below break-even", null, null), java.util.Arrays.asList(buy, sell, only)), "with one sell it is about that one");
    same(null, EviLivePlugin.offerOf(note(2, "No fills yet", null, null), java.util.Arrays.asList(only, new EviLivePlugin.ActiveOffer(-1, 2, 48, true, "Only", 5))), "nor the first of two buys");
    for (String b : new String[]{"Nobody selling", "Margin gone", "No fills yet", "Part filled"})
      same(buy, EviLivePlugin.offerOf(note(1, b, null, null), offers), b + " is about the buy");
    same(null, EviLivePlugin.offerOf(note(1, "Crashing", null, null), offers), "bought and sold at once, and the note does not say which: no offer, not a guess");
    same(only, EviLivePlugin.offerOf(note(2, "Crashing", null, null), offers), "one offer on the item: that one");
    same(null, EviLivePlugin.offerOf(note(3, "Crashing", null, null), offers), "no offer on the item");
    same(null, EviLivePlugin.offerOf(note(2, "Below break-even", null, null), offers), "a sell note never opens a buy");
    same(null, EviLivePlugin.offerOf(note(2, "Holding", null, true), offers), "a holding keeps its own menu");
    // 31 Dec 2026: the engine's below-break-even and margin-gone notes carry NO label at all. Read as the plugin reads them; a
    // throw here ends the whole poll, so the player gets no suggestion until the offer is gone.
    EviLivePlugin.RelistAdvice[] bare = new com.google.gson.Gson().fromJson("[{\"itemId\":1,\"message\":\"Selling now is a loss.\",\"belowBreakEven\":true},"
      + "{\"itemId\":2,\"name\":\"Only\",\"message\":\"The margin is gone.\",\"belowBreakEven\":false},{\"itemId\":1,\"message\":\"Which offer?\",\"belowBreakEven\":false}]", EviLivePlugin.RelistAdvice[].class);
    List<EviLivePlugin.ActiveOffer> each = java.util.Arrays.asList(buy, sell, only);
    List<EviLivePlugin.AdviceCard> unlabelled = EviLivePlugin.offerCards(each, null, null, bare, null, true);
    if (unlabelled.size() != 3 || unlabelled.get(0).label != null) throw new AssertionError("a note without a label is still shown: " + unlabelled.size());
    same(sell, EviLivePlugin.offerOf(bare[0], each), "a below-break-even note is about the sell, label or not");
    same(only, EviLivePlugin.offerOf(bare[1], each), "a note without a label on an item with one offer: that one");
    same(null, EviLivePlugin.offerOf(bare[2], each), "bought and sold at once and no label: no offer, not a guess");
    // the labels above are the engine's own words: a renamed one would quietly lose its arrow
    java.util.Set<String> engine = new java.util.HashSet<>();
    for (String file : new String[]{"BuyAdvice", "BuyProgress", "SellAdvice"}) {
      String text = engineSource(file);
      java.util.regex.Matcher m = java.util.regex.Pattern.compile("label = ([^;]*);").matcher(text);
      while (m.find()) { java.util.regex.Matcher q = java.util.regex.Pattern.compile("\"([^\"]+)\"").matcher(m.group(1)); while (q.find()) engine.add(q.group(1)); }
    }
    same(new java.util.HashSet<>(java.util.Arrays.asList("Nobody selling", "Margin gone", "No fills yet", "Part filled", "Below break-even")), engine, "the buy and sell notes' labels");

    // the plugin's own hints carry the offer they were made from
    Suggestion live = new Suggestion();
    live.itemId = 2; live.buyPrice = 100; live.sellPrice = 110;
    EviLivePlugin.OfferFillEstimate slow = new EviLivePlugin.OfferFillEstimate();
    slow.itemId = 2; slow.likelyToFillInTime = false; slow.estimatedFillMinutes = 6000;
    List<EviLivePlugin.AdviceCard> hints = EviLivePlugin.offerCards(offers, new Suggestion[]{live}, new EviLivePlugin.OfferFillEstimate[]{slow}, null, null, true);
    same(2, hints.size(), "a price hint and a fill hint");
    for (EviLivePlugin.AdviceCard h : hints) same(only, h.offer, h.label + " knows its offer");

    AtomicReference<AssertionError> failed = new AtomicReference<>();
    AtomicReference<EviLivePanel> built = new AtomicReference<>();
    List<ItemView.Target> opened = new ArrayList<>();
    SwingUtilities.invokeAndWait(() -> {
      EviLivePanel panel = new EviLivePanel(() -> { }, () -> { }, () -> { }, () -> { }, () -> { }, () -> { }, () -> { });
      built.set(panel);
      panel.onOpenItem(opened::add);
      panel.applyTheme(PanelTheme.RUNELITE);
    });
    SwingUtilities.invokeAndWait(() -> built.get().renderOffers(rows(3)));
    EviLivePanel panel = built.get();
    EviLivePlugin.RelistAdvice split = note(1, "Not selling", 120.0, null);
    split.message = "Market is under your break-even."; split.detail = "The whole story.";
    panel.advice(EviLivePlugin.offerCards(offers, null, null, new EviLivePlugin.RelistAdvice[]{split, note(2, "Part filled", null, null),
      note(2, "Holding", null, true), note(3, "Crashing", null, null)}, null, true));
    SwingUtilities.invokeAndWait(() -> {
      try {
        JPanel relist = card(panel, "Item 1", "NOT SELLING"), part = card(panel, "Item 2", "PART FILLED"), held = card(panel, "Item 2", "HOLDING"), crash = card(panel, "Item 3", "CRASHING");
        JPanel row = card(panel, "SELL  Both", "0 / 5 at 120 gp - Selling"), blank = card(panel, "BUY  Unknown", "0 / 1 at 5 gp - Buying");
        check(edgeOf(relist).hasArrow() && edgeOf(part).hasArrow() && edgeOf(row).hasArrow(), "rows and the warnings about them carry the arrow");
        check(!edgeOf(held).hasArrow() && !edgeOf(crash).hasArrow() && !edgeOf(blank).hasArrow(), "a holding, a note about no offer and a row without an item do not");
        same(0, crash.getMouseListeners().length - tipListeners(), "and a click there does nothing");
        click(relist);
        click(part);
        same(2, opened.size(), "each warning opens one item");
        check("Your ask".equals(opened.get(0).priceLabel) && opened.get(0).itemId == 1 && opened.get(0).price == 120, "the sell warning opened the sell at 120, not the one at 130 or the buy");
        check("Your bid".equals(opened.get(1).priceLabel) && opened.get(1).itemId == 2, "the buy warning opened the buy");
        for (Component x : all(relist)) if (x instanceof JTextArea) click(x);
        same(3, opened.size(), "the sentence on a card opens it too");

        same(EviTheme.palette().card, relist.getBackground(), "a new warning wears the theme at once");
        same(EviTheme.palette().card, row.getBackground(), "and so does a new row");
        for (Component x : all(row)) if (x instanceof JLabel && "SELL  Both".equals(((JLabel) x).getText())) same(net.runelite.client.ui.ColorScheme.GRAND_EXCHANGE_PRICE, x.getForeground(), "a sell row's title");
        same(Integer.MAX_VALUE, part.getMaximumSize().width, "a short warning is as wide as a long one");
        Color plain = relist.getBackground();
        mouse(relist, MouseEvent.MOUSE_ENTERED);
        check(edgeOf(relist).isLit() && !plain.equals(relist.getBackground()), "the card under the mouse is lit");
        click(relist);
        check(!edgeOf(relist).isLit() && plain.equals(relist.getBackground()), "and dark again once the view has opened, for the way back");
        mouse(relist, MouseEvent.MOUSE_ENTERED);
        mouse(relist, MouseEvent.MOUSE_EXITED);
        check(!edgeOf(relist).isLit() && plain.equals(relist.getBackground()), "or once the mouse has left");

        panel.renderOffers(rows(3));
        check(row == card(panel, "SELL  Both", "0 / 5 at 120 gp - Selling"), "the same rows again leave the cards alone");
        opened.clear();
        List<EviLivePlugin.OfferRow> other = rows(3);
        other.removeIf(r -> r.price == 120);
        panel.renderOffers(other);
        click(relist);
        same(0, opened.size(), "the 120 is gone and a sell at 130 still runs: the warning was not about that one");
        EviLivePlugin.OfferRow twin = new EviLivePlugin.OfferRow(6, 1, 120, 3, 5, false, "Both", "SELLING");
        other.add(twin);
        other.add(new EviLivePlugin.OfferRow(7, 1, 120, 0, 9, false, "Both", "SELLING"));
        panel.renderOffers(other);
        same(9L, panel.rowOf(new EviLivePlugin.ActiveOffer(7, 1, 120, false, "Both", 9)).left, "two at one price: the one in its own slot");
        panel.renderOffers(rows(1));
        check(all(panel).stream().noneMatch(x -> x == row), "changed rows are drawn again");
        click(relist);
        same(0, opened.size(), "a warning whose offer is gone opens nothing");

        // the corners are the sidebar's colour, the middle the card's
        relist.setSize(200, 60);
        BufferedImage img = new BufferedImage(200, 60, BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics g = img.getGraphics();
        relist.paint(g);
        g.dispose();
        EviTheme.Palette p = EviTheme.palette();
        for (int[] at : new int[][]{{0, 0}, {199, 0}, {0, 59}, {199, 59}}) same(p.background, new Color(img.getRGB(at[0], at[1])), "a rounded corner at " + at[0] + "," + at[1]);
        same(p.card, new Color(img.getRGB(100, 1)), "the card's own colour between the corners");
        check(img.getRGB(192, 12) != p.card.getRGB() && img.getRGB(192, 40) == p.card.getRGB(), "the arrow is drawn at the right of the first line, and only there");
      } catch (AssertionError e) {
        failed.set(e);
      }
    });
    if (failed.get() != null) throw failed.get();
  }

  private static int tipListeners() {
    JPanel p = new JPanel();
    p.setToolTipText("x");
    return p.getMouseListeners().length;
  }

  private static List<EviLivePlugin.OfferRow> rows(int n) {
    List<EviLivePlugin.OfferRow> rows = new ArrayList<>();
    rows.add(new EviLivePlugin.OfferRow(3, 0, 5, 0, 1, true, "Unknown", "BUYING"));
    if (n > 1) {
      rows.add(new EviLivePlugin.OfferRow(0, 1, 130, 0, 5, false, "Both", "SELLING"));
      rows.add(new EviLivePlugin.OfferRow(1, 1, 120, 0, 5, false, "Both", "SELLING"));
      rows.add(new EviLivePlugin.OfferRow(4, 1, 100, 0, 5, true, "Both", "BUYING"));
      rows.add(new EviLivePlugin.OfferRow(2, 2, 50, 1, 6, true, "Only", "BUYING"));
    }
    return rows;
  }

  public static void main(String[] args) throws Exception {
    numbers();
    words();
    drawing();
    sidebar();
    clickableCards();
    System.out.println("PASS: price graph (" + checks + " checks): hours laid out one slot each with gaps kept as gaps, the scale holding the player's lines, "
      + "en-US figures, the legend and latest line stating only what was recorded, an offscreen drawing read back by colour, "
      + "the sidebar turning into the item view and back, and the rows and warnings a click opens (arrow, highlight, the right offer, rounded corners)");
  }
}
