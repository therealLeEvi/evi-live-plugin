package com.evi.live;

import static com.evi.live.Texts.text;
import static com.evi.live.EviLivePanel.*;
import static com.evi.live.PriceGraph.gp;
import static com.evi.live.Ui.*;

import lombok.*;
import com.evi.live.market.LatestPrices;
import java.awt.*;
import java.awt.event.MouseEvent;
import java.awt.geom.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import javax.swing.*;
import net.runelite.client.ui.*;
import java.util.List;

/**
 * The item view: the whole sidebar turned into one item, with a Back button (the maintainer's choice, board C of the 8 Nov 2026
 * mock-up; boards F and G for what sits under the graph). Two tabs. MARKET: the price graph from the record the plugin already
 * keeps (hourly, and five-minute periods for the short ranges). LEDGER: the player's own trades of the item -- marked on a
 * seven-day graph, totalled, and listed newest first ({@link Ledger}). The Expand button hands the item to a larger window
 * ({@link ExpandView}). Not built yet: the profit block and the patient-price line.
 *
 * <p>It draws what was recorded and the player's own price lines across it. No forecast line, on purpose. It makes no
 * request of its own: the plugin hands it stored prices and its own trade record. Swing thread only.
 */
final class ItemView extends JPanel {
  // The graph's own colours (chosen on the mock-up, deliberately not a competitor's blue and orange). Fixed in both themes.
  static final Color HIGH = new Color(0x6F, 0xE0, 0xC6);        // buyers paid
  static final Color LOW = new Color(0x9C, 0x7C, 0xF0);         // sellers took
  static final Color PRICE = Color.WHITE;                       // the player's ask / bid, or EVI's price
  static final Color BREAK_EVEN = new Color(0xFF, 0x8A, 0x7A);
  static final Color SECOND = new Color(0x9A, 0x9A, 0x9A);
  static final Color VOLUME = new Color(0x4D, 0x4D, 0x4D);
  static final Color PROFIT = new Color(0x37, 0xF0, 0x46);      // a sale that closed in profit (the mock-up's green)
  static final Color LOSS = BREAK_EVEN;                         // a sale that closed at a loss
  static final int GRAPH_HEIGHT = 210;

  /** What the view was opened on: an offer in a slot, or EVI's suggestion. */
  static final class Target {
    final int itemId;
    final String name, subtitle;
    /** The solid white line: "Your ask", "Your bid", "EVI's buy price" or "EVI's sell price". */
    final String priceLabel;
    final long price;
    /** The units still for sale in the sell offer the view was opened on; 0 for anything else. */
    final long left;
    /** A second, grey dashed line (EVI's sell price beside its buy price); null / 0 when there is none. */
    final String secondLabel;
    final long second;
    /** The price at which a sale covers what was paid after tax, when the engine knows it; null otherwise (never guessed). */
    final Long breakEven;

    Target(int itemId, String name, String subtitle, String priceLabel, long price, String secondLabel, long second, Long breakEven) {
      this(itemId, name, subtitle, priceLabel, price, secondLabel, second, breakEven, 0);
    }

    Target(int itemId, String name, String subtitle, String priceLabel, long price, String secondLabel, long second, Long breakEven, long left) {
      this.left = left;
      this.itemId = itemId;
      this.name = name == null || name.isEmpty() ? "item " + itemId : name;
      this.subtitle = subtitle;
      this.priceLabel = priceLabel;
      this.price = price;
      this.secondLabel = secondLabel;
      this.second = second;
      this.breakEven = breakEven != null && breakEven > 0 ? breakEven : null;
    }

    /** An offer row. {@code breakEven} only means something for a sell; it is dropped for a buy. */
    static Target ofOffer(EviLivePlugin.OfferRow row, Long breakEven) {
      String sub = (row.buying ? "BUY" : "SELL") + " · " + gp(row.filled) + " / " + gp(row.total) + " at " + gp(row.price) + " gp";
      return new Target(row.itemId, row.name, sub, row.buying ? "Your bid" : "Your ask", row.price, null, 0, row.buying ? null : breakEven,
        row.buying ? 0 : Math.max(0, row.total - row.filled));
    }

    /** EVI's suggestion: a buy shows both of its prices, a sell its price and the break-even the engine sent. A buy whose card
     *  leads with the patient bid shows that bid and, like the card, no sell price: it is not known until the bid fills. */
    static Target ofSuggestion(Suggestion s) {
      if (s.bidLeads())
        return new Target(s.itemId, s.name, EviLivePanel.PATIENT_BID_HEAD + " · " + gp(s.quantity) + " at " + gp(s.cardBuyPrice())
          + " gp · EVI's suggestion", "EVI's patient bid", s.cardBuyPrice(), null, 0, null);
      boolean sell = "sell".equals(s.action);
      String sub = (sell ? "SELL" : "BUY") + " · " + gp(s.quantity) + " at " + gp(sell ? s.sellPrice : s.buyPrice) + " gp · EVI's suggestion";
      return sell
        ? new Target(s.itemId, s.name, sub, "EVI's sell price", s.sellPrice, null, 0, s.breakEvenPrice)
        : new Target(s.itemId, s.name, sub, "EVI's buy price", s.buyPrice, "EVI's sell price", s.sellPrice, null);
    }

    Target withBreakEven(Long be) { return new Target(itemId, name, subtitle, priceLabel, price, secondLabel, second, be, left); }
  }

  /** What the plugin read for the item: a week of hours and the latest prints, or the reason there is nothing to draw. */
  @RequiredArgsConstructor(access = AccessLevel.PRIVATE)
  static final class Data {
    final PriceGraph.Series week;
    /** The last 24 hours in five-minute periods; null when the setting is off or they could not be read. */
    final PriceGraph.Series five;
    final LatestPrices.Quote latest;
    final String problem;


    static Data of(PriceGraph.Series week, LatestPrices.Quote latest) { return new Data(week, null, latest, null); }

    static Data of(PriceGraph.Series week, PriceGraph.Series five, LatestPrices.Quote latest) { return new Data(week, five, latest, null); }

    static Data unavailable(String why) { return new Data(null, null, null, why); }
  }

  static final String LOADING = "Reading EVI's price history...";
  static final String LEDGER_LOADING = "Reading your trades...";
  static final String LEDGER_EMPTY = "No trades of this item on record for this character.";
  static final String LEDGER_SOURCE = text("ledger-source");
  static final String LEDGER_COVERS = LEDGER_SOURCE + " The graph shows the last 7 days; the list goes back further.";
  static final String GRAPH_TIP = "Show the price graph";
  static final String EXPAND_TIP = "Open in a larger window (Market, Ledger, Top movers)";
  static final String BUYERS_TIP = text("buyers-tip");
  static final String SELLERS_TIP = text("sellers-tip");
  static final String BREAK_EVEN_TIP = text("break-even-tip");

  private final JLabel name = new JLabel(" ");
  private final JLabel subtitle = new JLabel(" ");
  private final JButton[] tabButtons = new JButton[2];
  private final JButton[] rangeButtons = new JButton[PriceGraph.Range.values().length];
  final JPanel marketPane = column(), ledgerPane = column();
  final Canvas canvas = new Canvas();
  private final JLabel axisStart = new JLabel(" "), axisNow = new JLabel("now"), axisCaption = new JLabel(" ");
  private final JPanel legend = new JPanel(new GridLayout(0, 2, 8, 6));
  /** What the stock cost and what it has made, above the graph; only for one of the player's own sell offers. */
  final JPanel profitRows = column();
  final JTextArea profitNote = bodyText("");
  final JTextArea latestLine = bodyText("");
  final JTextArea note = bodyText("");
  // the Ledger tab
  final Canvas ledgerCanvas = new Canvas();
  private final JLabel ledgerCaption = new JLabel(" ");
  private final JPanel markLegend = new JPanel(new GridLayout(0, 2, 8, 2));
  final JPanel totalsGrid = new JPanel(new GridLayout(0, 2, 8, 6));
  private final JLabel listHead = new JLabel("All trades, newest first");
  final JPanel ledgerRows = column();
  final JTextArea ledgerNote = bodyText("");

  /** The Expand button; null when the view was built without one. */
  JButton expandButton;
  private Target target;
  private Data data;
  private Ledger ledger;
  private boolean ledgerTab;
  private PriceGraph.Range range = PriceGraph.Range.DAY;

  /** {@code expand}: what the Expand button does; null leaves the button out. */
  ItemView(Runnable back, Runnable expand) {
    setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
    role(this, "bg");
    setBorder(BorderFactory.createEmptyBorder(12, 10, 12, 10));

    JPanel head = row(6, 0);
    JButton backButton = flatButton("‹ Back");
    pad(backButton, 4, 8, 4, 8);
    tip(backButton, "Back to the sidebar");
    named(backButton, "Back to the sidebar");
    backButton.addActionListener(e -> back.run());
    head.add(backButton, BorderLayout.WEST);
    boldFont(name);
    role(name, "text");
    mayShrink(name);
    head.add(name, BorderLayout.CENTER);
    if (expand != null) {
      JButton expandButton = flatButton("");
      expandButton.setIcon(new ExpandIcon());
      pad(expandButton, 4, 7, 4, 7);
      tip(expandButton, EXPAND_TIP);
      named(expandButton, "Expand into a larger window");
      expandButton.addActionListener(e -> expand.run());
      this.expandButton = expandButton;
      head.add(expandButton, BorderLayout.EAST);
    }
    fullWidth(head);
    add(head);

    small(subtitle, "muted");
    left(subtitle);
    pad(subtitle, 6, 0, 6, 0);
    mayShrink(subtitle);
    add(subtitle);

    // the two tabs: plain text, the chosen one underlined in the brand colour
    JPanel tabs = new JPanel(new EviLivePanel.EqualRow(0));
    holder(tabs);
    String[] tabNames = {"Market", "Ledger"};
    String[] tabTips = {"The item's prices and units traded", "Your own trades of this item"};
    for (int i = 0; i < 2; i++) {
      final boolean toLedger = i == 1;
      JButton b = tabButton(tabNames[i], tabTips[i], () -> tab(toLedger));
      smallFont(b);
      tabButtons[i] = b;
      tabs.add(b);
    }
    tabs.setMaximumSize(new Dimension(Integer.MAX_VALUE, tabs.getPreferredSize().height + 4));
    add(tabs);
    add(Box.createVerticalStrut(8));

    // ---- Market
    marketPane.add(profitRows);
    role(profitNote, "muted");
    pad(profitNote, 2, 0, 10, 0);
    // a text area takes any spare height it is offered; above the graph that would be a gap
    JPanel profitNoteRow = new JPanel(new BorderLayout()) {
      @Override public Dimension getMaximumSize() { return new Dimension(Integer.MAX_VALUE, getPreferredSize().height); }
    };
    holder(profitNoteRow);
    profitNoteRow.add(profitNote);
    marketPane.add(profitNoteRow);
    JPanel ranges = new JPanel(new EviLivePanel.EqualRow(4));
    holder(ranges);
    for (PriceGraph.Range r : PriceGraph.Range.values()) {
      JButton b = rangeButton(r, () -> { range = r; paintRanges(); refresh(); });
      smallFont(b);
      pad(b, 5, 4, 5, 4);
      rangeButtons[r.ordinal()] = b;
      ranges.add(b);
    }
    fullWidth(ranges);
    marketPane.add(ranges);
    gap(marketPane, 6);

    left(canvas);
    marketPane.add(canvas);
    marketPane.add(axis(axisStart, axisNow));
    small(axisCaption, "muted");
    left(axisCaption);
    axisCaption.setHorizontalAlignment(SwingConstants.LEFT);
    pad(axisCaption, 2, 0, 8, 0);
    marketPane.add(axisCaption);

    holder(legend);
    marketPane.add(legend);

    role(latestLine, "muted");
    pad(latestLine, 8, 0, 0, 0);
    marketPane.add(latestLine);
    role(note, "muted");
    pad(note, 6, 0, 0, 0);
    marketPane.add(note);
    add(marketPane);

    // ---- Ledger
    left(ledgerCanvas);
    ledgerPane.add(ledgerCanvas);
    ledgerPane.add(axis(small(new JLabel(PriceGraph.Range.WEEK.start), "muted"), small(new JLabel("now"), "muted")));
    small(ledgerCaption, "muted");
    left(ledgerCaption);
    pad(ledgerCaption, 2, 0, 6, 0);
    ledgerPane.add(ledgerCaption);
    holder(markLegend);
    markLegend.add(markLabel("Bought", Ledger.Mark.BUY));
    markLegend.add(markLabel("Sold, profit", Ledger.Mark.SELL_PROFIT));
    markLegend.add(markLabel("Sold, loss", Ledger.Mark.SELL_LOSS));
    fullWidth(markLegend);
    ledgerPane.add(markLegend);
    gap(ledgerPane, 10);
    holder(totalsGrid);
    ledgerPane.add(totalsGrid);
    small(listHead, "muted");
    left(listHead);
    pad(listHead, 12, 0, 4, 0);
    ledgerPane.add(listHead);
    ledgerPane.add(ledgerRows);
    role(ledgerNote, "muted");
    pad(ledgerNote, 8, 0, 0, 0);
    ledgerPane.add(ledgerNote);
    ledgerPane.setVisible(false);
    add(ledgerPane);
    paintRanges();
  }

  private static JPanel axis(JLabel start, JLabel now) {
    JPanel axis = row(0, 0);
    small(start, "muted");
    small(now, "muted");
    axis.add(start, BorderLayout.WEST);
    axis.add(now, BorderLayout.EAST);
    pad(axis, 3, 0, 0, 0);
    fullWidth(axis);
    return axis;
  }

  private static JLabel markLabel(String text, int type) {
    JLabel l = new JLabel(text, new MarkIcon(type), SwingConstants.LEFT);
    l.setIconTextGap(4);
    return small(l, "muted");
  }

  /** Opens on a target with nothing read yet. */
  void show(Target t) {
    target = t;
    data = null;
    ledger = null;
    name.setText(t.name);
    tip(name, t.name);
    subtitle.setText(t.subtitle == null ? " " : t.subtitle);
    tip(subtitle, t.subtitle);
    refresh();
  }

  /** Lets go of the item: whatever was still being read for it is dropped when it arrives. */
  void clear() {
    target = null;
    data = null;
    ledger = null;
  }

  /** The hours the plugin read. Dropped when the view has moved on to another item meanwhile. */
  void data(int itemId, Data d) {
    if (target == null || target.itemId != itemId) return;
    data = d;
    refresh();
  }

  /** The player's own trades of the item. Dropped when the view has moved on to another item meanwhile. */
  void ledger(int itemId, Ledger l) {
    if (target == null || target.itemId != itemId) return;
    ledger = l;
    refresh();
  }

  /** Shows the Market tab or the Ledger tab. */
  void tab(boolean toLedger) {
    ledgerTab = toLedger;
    marketPane.setVisible(!toLedger);
    ledgerPane.setVisible(toLedger);
    paintRanges();
    revalidate();
    repaint();
  }

  boolean ledgerTab() { return ledgerTab; }

  Target target() { return target; }

  /** What was read for the item on screen so far (null while reading): the larger window starts from the same. */
  Data data() { return data; }

  Ledger ledger() { return ledger; }

  PriceGraph.Range range() { return range; }

  /** The chosen range is the one filled button (the brand colour, dark text) and the chosen tab the underlined one; the
   *  palette decides the rest. Also redraws the Ledger's own rows, whose colours come from the palette. */
  void paintRanges() {
    var p = EviTheme.palette();
    Ui.paintRanges(rangeButtons, range, p);
    for (int i = 0; i < 2; i++) {
      boolean chosen = (i == 1) == ledgerTab;
      tabButtons[i].setForeground(chosen ? p.text : p.muted);
      tabButtons[i].setBorder(ruled(0, 0, 2, 0, chosen ? p.accent : p.rule, 5, 4, 5, 4));
    }
    if (target != null) {
      refreshLedger();
      refreshProfit();
    }
  }

  /** One legend entry: a swatch drawn like its line, a short label, and the value under it. */
  @RequiredArgsConstructor
  static final class Entry {
    final String label, value;
    final Color color;
    final boolean dashed;
    final String tip;
  }

  static final String NO_PURCHASE = text("no-purchase");
  static final String PAID_TIP = text("paid-tip");
  static final String SEVERAL_PRICES = text("several-prices");
  static final String ENDED_UNSEEN = text("ended-unseen");
  static final String PLACED_UNSEEN = text("placed-unseen");
  static final String MADE_TIP = text("made-tip");

  /**
   * The profit block's lines for the sell offer the view was opened on: what was paid, the break-even when the engine named
   * one, what the units sold so far made, and what the rest would make at the ask. Empty for anything else, and while no
   * purchase is on record (never a guessed cost).
   */
  static List<Entry> profitBlock(Target t, Ledger l) {
    List<Entry> out = new ArrayList<>();
    Ledger.Stock s = l == null ? null : l.stock;
    if (t == null || !"Your ask".equals(t.priceLabel) || s == null || s.endedUnseen) return out;
    boolean exact = !s.mixed && s.unitCost == Math.floor(s.unitCost);
    out.add(new Entry("Paid each", (exact ? "" : "about ") + gp(Math.round(s.unitCost)), null, false, PAID_TIP));
    // The engine's break-even comes from the newest purchase alone: beside units bought at another price it would contradict "Paid each".
    if (t.breakEven != null && s.onePrice) out.add(new Entry("Break-even", gp(t.breakEven), BREAK_EVEN, false, BREAK_EVEN_TIP));
    if (!s.covered() || !s.holds(t)) return out;
    long sold = s.soldBefore + s.sold;
    if (sold > 0 && s.madeKnown()) out.add(new Entry("Made on " + gp(sold) + " sold", Ledger.signed(s.made()), s.made() < 0 ? LOSS : PROFIT, false, s.placedUnseen ? PLACED_UNSEEN : MADE_TIP));
    if (t.left > 0) {
      long rest = s.at(t.itemId, t.left, t.price);
      out.add(new Entry(gp(t.left) + " left, at your ask", Ledger.signed(rest), rest < 0 ? LOSS : null, false, profitNoteText(t, l)));
    }
    return out;
  }

  /** The sentence under the block; null when there is nothing to say. */
  static String profitNoteText(Target t, Ledger l) {
    if (t == null || !"Your ask".equals(t.priceLabel) || l == null || l.stock == null) return null;
    if (l.stock.endedUnseen) return ENDED_UNSEEN;
    if (!l.stock.covered()) return NO_PURCHASE;
    List<String> said = new ArrayList<>();
    if (t.left > 0 && l.stock.holds(t)) said.add("Only if " + (t.left == 1 ? "it sells" : "they sell") + " at " + gp(t.price) + ". After tax.");
    if (t.breakEven != null && !l.stock.onePrice) said.add(SEVERAL_PRICES);
    if (l.stock.placedUnseen) said.add(PLACED_UNSEEN);
    return said.isEmpty() ? null : String.join(" ", said);
  }

  /**
   * The target as the graph and its legend draw it, in the sidebar and in the window: without the break-even once the record
   * says the item's purchases were at different prices. The engine's figure is the newest purchase's, and a line at it would
   * sit under what the units listed really need.
   */
  static Target drawn(Target t, Ledger l) {
    boolean several = t != null && t.breakEven != null && "Your ask".equals(t.priceLabel) && l != null && l.stock != null && !l.stock.onePrice;
    return several ? t.withBreakEven(null) : t;
  }

  private void refreshProfit() {
    var p = EviTheme.palette();
    profitRows.removeAll();
    for (Entry e : profitBlock(target, ledger)) {
      JLabel label = small(new JLabel(e.label), "muted"), value = small(new JLabel(e.value), "text");
      label.setForeground(p.muted);
      value.setForeground(e.color == null ? p.text : e.color);
      JPanel row = line(label, value);
      pad(row, 0, 0, 4, 0);
      fullWidth(row);
      tip(row, e.tip);
      named(row, e.label + ": " + e.value + " gp");
      profitRows.add(row);
    }
    String said = profitNoteText(target, ledger);
    profitRows.setVisible(profitRows.getComponentCount() > 0);
    profitNote.setText(said == null ? " " : said);
    profitNote.setVisible(profitRows.isVisible() || said != null);
  }

  /** The legend for a target and the series on screen: only lines that are actually drawn, only values that were recorded. */
  static List<Entry> legend(Target t, PriceGraph.Series s) {
    List<Entry> out = new ArrayList<>();
    if (t.price > 0) out.add(new Entry(t.priceLabel, gp(t.price), PRICE, false, null));
    if (t.second > 0 && t.secondLabel != null) out.add(new Entry(t.secondLabel, gp(t.second), SECOND, true, null));
    if (t.breakEven != null) out.add(new Entry("Break-even", gp(t.breakEven), BREAK_EVEN, true, BREAK_EVEN_TIP));
    if (s != null) {
      int h = s.lastPriced(s.hi), l = s.lastPriced(s.lo);
      out.add(new Entry("Buyers paid", h < 0 ? "no trades" : gp(s.hi[h]), HIGH, false, BUYERS_TIP));
      out.add(new Entry("Sellers took", l < 0 ? "no trades" : gp(s.lo[l]), LOW, false, SELLERS_TIP));
    }
    return out;
  }

  private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.US);
  private static final DateTimeFormatter DAY_CLOCK = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.US);
  private static final DateTimeFormatter HOUR_OF_DAY = DateTimeFormatter.ofPattern("EEE d MMM HH:mm", Locale.US);

  /** "14:05" for a print within the last day, "3 Nov 14:05" for an older one, in the given zone. */
  static String when(long unixSeconds, long nowSeconds, ZoneId zone) {
    ZonedDateTime t = Instant.ofEpochSecond(unixSeconds).atZone(zone);
    return (nowSeconds - unixSeconds < 86400 ? CLOCK : DAY_CLOCK).format(t);
  }

  /** "Latest buy 864,682 at 14:05" and "Latest sell 864,000 at 14:12", one line each so neither has to wrap; only the sides
   *  the Wiki has a print for; null for neither. */
  static String latestText(LatestPrices.Quote q, long nowSeconds, ZoneId zone) {
    if (q == null) return null;
    String buy = q.high > 0 ? "Latest buy " + gp(q.high) + (q.highTime > 0 ? " at " + when(q.highTime, nowSeconds, zone) : "") : null;
    String sell = q.low > 0 ? "Latest sell " + gp(q.low) + (q.lowTime > 0 ? " at " + when(q.lowTime, nowSeconds, zone) : "") : null;
    if (buy == null && sell == null) return null;
    return buy == null ? sell : sell == null ? buy : buy + "\n" + sell;
  }

  private void refresh() {
    PriceGraph.Series shown = data == null || data.week == null ? null : PriceGraph.forRange(range, data.week, data.five);
    Target drawn = drawn(target, ledger);
    canvas.set(shown, drawn, data == null ? LOADING : data.problem);
    axisStart.setText(range.start);
    axisCaption.setText(shown == null ? " " : PriceGraph.caption(shown));
    legend.removeAll();
    // "Buyers paid" / "Sellers took" are the latest HOUR whatever bars are drawn: five minutes is too thin to call a price
    if (drawn != null) for (Entry e : legend(drawn, data == null ? null : data.week)) legend.add(cell(e));
    fullWidth(legend);
    String latest = data == null ? null : latestText(data.latest, System.currentTimeMillis() / 1000, ZoneId.systemDefault());
    showText(latestLine, latest);
    showText(note, coverageText(shown));
    refreshLedger();
    refreshProfit();
    revalidate();
    repaint();
  }

  /** The note under a graph whose range is not fully stored yet; null when nothing is missing. */
  static String coverageText(PriceGraph.Series shown) {
    if (shown == null || shown.missing() <= 0) return null;
    String unit = shown.step == PriceGraph.FIVE ? "five-minute periods" : "hours";
    return "EVI's price history holds " + shown.storedHours() + " of these " + shown.size() + " " + unit + " so far. The gaps are " + unit + " not stored yet, not " + unit + " without trades.";
  }

  /** The Ledger tab from what is held now: the week's graph with the trades marked, the totals, the list. */
  private void refreshLedger() {
    PriceGraph.Series week = data == null || data.week == null ? null : PriceGraph.forRange(PriceGraph.Range.WEEK, data.week, null);
    boolean has = ledger != null && ledger.problem == null;
    ledgerCanvas.set(week, drawn(target, ledger), data == null ? LOADING : data.problem);
    ledgerCanvas.marks(has ? ledger.marks : Collections.emptyList());
    ledgerCaption.setText(week == null ? " " : "7 days · " + PriceGraph.caption(week));
    totalsGrid.removeAll();
    ledgerRows.removeAll();
    boolean rows = has && !ledger.rows.isEmpty();
    if (rows) {
      for (Entry e : totals(ledger.totals)) totalsGrid.add(totalCell(e));
      long now = System.currentTimeMillis() / 1000;
      for (Ledger.Row r : ledger.rows) ledgerRows.add(rowCell(r, now, ZoneId.systemDefault()));
    }
    totalsGrid.setVisible(rows);
    fullWidth(totalsGrid);
    listHead.setVisible(rows);
    markLegend.setVisible(rows);
    ledgerNote.setText(ledgerNoteText(ledger));
  }

  /** The line under the list: why it is empty, or what it covers (and that only the newest rows are shown, when so). */
  static String ledgerNoteText(Ledger l) { return ledgerNoteText(l, LEDGER_COVERS); }

  /** The same with the closing sentence given: the larger window's Ledger has no graph to speak of. */
  static String ledgerNoteText(Ledger l, String covers) {
    if (l == null) return LEDGER_LOADING;
    if (l.problem != null) return l.problem;
    if (l.rows.isEmpty()) return LEDGER_EMPTY + " " + covers;
    return (l.rowCount > l.rows.size() ? "Showing the newest " + l.rows.size() + " of " + gp(l.rowCount) + " entries. " : "") + covers;
  }

  /** Said on the totals while part of a purchase is sold and the rest is not. */
  static final String PART_SOLD_COUNTED = text("part-sold-counted");

  /** The six figures above the list. A value's colour says profit or loss; nothing is phrased as odds. */
  static List<Entry> totals(Ledger.Totals t) {
    List<Entry> out = new ArrayList<>();
    String part = t.partUnits > 0 ? " " + PART_SOLD_COUNTED : "";
    out.add(new Entry("TOTAL PROFIT", Ledger.signed(t.profit), PROFIT, false, "The sum of this item's flips that made a profit, after tax." + part));
    out.add(new Entry("TOTAL LOSS", Ledger.signed(t.loss), t.loss < 0 ? LOSS : null, false, "The sum of this item's flips that made a loss, after tax." + part));
    out.add(new Entry("NET", Ledger.signed(t.net()), t.net() > 0 ? PROFIT : t.net() < 0 ? LOSS : null, false, "Total profit and total loss together."));
    out.add(new Entry("FLIPS", gp(t.flips), null, false, Ledger.flipsSplit(t)));
    out.add(new Entry("UNITS SOLD", gp(t.unitsSold), null, false, t.partUnits > 0
      ? "Units sold in those flips, and " + gp(t.partUnits) + " of a purchase that is not fully sold yet." : "Units sold in those flips."));
    out.add(new Entry("HOLDING", gp(t.holding), null, false, t.holding > 0 ? "Paid " + gp(t.holdingCost) + " for them in all." : null));
    return out;
  }

  /** One trade in the list: what and the profit or loss, the detail, then when and whose idea it was. */
  /** The colour of a ledger row's left edge: how a sale ended, or that it is still running. */
  static Color edge(Ledger.Row r) {
    if (r.kind == Ledger.Kind.SOLD) return r.loss() ? LOSS : PROFIT;
    return r.kind == Ledger.Kind.HOLDING || r.kind == Ledger.Kind.BUYING || r.kind == Ledger.Kind.SELLING ? PRICE : SECOND;
  }

  static JComponent rowCell(Ledger.Row r, long nowSeconds, ZoneId zone) {
    var p = EviTheme.palette();
    Color edge = edge(r);
    JPanel cell = column();
    cell.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createEmptyBorder(0, 0, 6, 0),
      ruled(0, 2, 0, 0, edge, 1, 6, 1, 0)));
    JLabel what = small(new JLabel(r.what), "text");
    what.setForeground(p.text);
    JLabel amount = small(new JLabel(r.amount == null ? "" : Ledger.signed(r.amount)), "text");
    amount.setForeground(r.amount == null ? p.text : r.loss() ? LOSS : PROFIT);
    cell.add(line(what, amount));
    JTextArea detail = bodyText(r.detail);
    role(detail, "muted");
    detail.setForeground(p.muted);
    pad(detail, 1, 0, 1, 0);
    cell.add(detail);
    JLabel when = small(new JLabel(r.at > 0 ? when(r.at / 1000, nowSeconds, zone) : " "), "muted");
    when.setForeground(p.muted);
    JLabel tag = small(new JLabel(r.tag.label == null ? "" : r.tag.label), "muted");
    tag.setForeground(r.tag == Ledger.Tag.EVI ? p.accent : p.muted);
    cell.add(line(when, tag));
    named(cell, r.what + (r.amount == null ? "" : ", " + Ledger.signed(r.amount) + " gp") + ". " + r.detail);
    return cell;
  }

  /** One figure above the list: a small label and its value, coloured when it is a profit or a loss. */
  private static JComponent totalCell(Entry e) {
    JPanel cell = column();
    JLabel label = small(new JLabel(e.label), "muted");
    label.setForeground(EviTheme.palette().muted);
    JLabel value = small(new JLabel(e.value), "text");
    value.setForeground(e.color == null ? EviTheme.palette().text : e.color);
    pad(value, 1, 0, 0, 0);
    tips(e.tip, label, value);
    cell.add(label);
    cell.add(value);
    return cell;
  }

  private static JPanel line(JLabel left, JLabel right) {
    JPanel row = row(4, 0);
    mayShrink(left);
    row.add(left, BorderLayout.CENTER);
    row.add(right, BorderLayout.EAST);
    fullWidth(row);
    return row;
  }

  private static JComponent cell(Entry e) {
    JPanel cell = new JPanel();
    stack(cell);
    cell.setOpaque(false);
    JLabel label = new JLabel(e.label, new Swatch(e.color, e.dashed), SwingConstants.LEFT);
    label.setIconTextGap(4);
    smallFont(label);
    role(label, "muted");
    label.setForeground(EviTheme.palette().muted);
    JLabel value = new JLabel(e.value);
    smallFont(value);
    role(value, "text");
    value.setForeground(EviTheme.palette().text);
    pad(value, 1, 16, 0, 0);
    tips(e.tip, label, value);
    cell.add(label);
    cell.add(value);
    return cell;
  }

  /** A 12 px sample of a line: solid or dashed, in the line's own colour. */
  @RequiredArgsConstructor
  static final class Swatch implements Icon {
    private final Color color;
    private final boolean dashed;


    @Override public int getIconWidth() { return 12; }

    @Override public int getIconHeight() { return 8; }

    @Override public void paintIcon(Component c, Graphics g, int x, int y) {
      var g2 = (Graphics2D) g.create();
      g2.setColor(color);
      g2.setStroke(dashed ? dashes(2f, 3, 2) : new BasicStroke(2f));
      g2.drawLine(x, y + 4, x + 12, y + 4);
      g2.dispose();
    }
  }

  /** The Expand button's picture: two arrowheads pointing apart along a diagonal, in the brand colour. Drawn, so no font is needed. */
  static final class ExpandIcon implements Icon {
    @Override public int getIconWidth() { return 12; }

    @Override public int getIconHeight() { return 12; }

    @Override public void paintIcon(Component c, Graphics g, int x, int y) {
      var g2 = (Graphics2D) g.create();
      smooth(g2);
      g2.setColor(EviTheme.BRAND);
      g2.setStroke(new BasicStroke(1.5f));
      g2.drawLine(x + 2, y + 10, x + 10, y + 2);
      g2.drawLine(x + 6, y + 2, x + 10, y + 2);
      g2.drawLine(x + 10, y + 2, x + 10, y + 6);
      g2.drawLine(x + 2, y + 6, x + 2, y + 10);
      g2.drawLine(x + 2, y + 10, x + 6, y + 10);
      g2.dispose();
    }
  }

  private static Path2D.Double triangle(double x, double y, boolean up) {
    var t = new Path2D.Double();
    t.moveTo(x, up ? y - 4 : y + 4);
    t.lineTo(x + 4, up ? y + 3 : y - 3);
    t.lineTo(x - 4, up ? y + 3 : y - 3);
    t.closePath();
    return t;
  }

  static Color markColor(int type) {
    return type == Ledger.Mark.BUY ? PRICE : type == Ledger.Mark.SELL_PROFIT ? PROFIT : type == Ledger.Mark.SELL_LOSS ? LOSS : SECOND;
  }

  /** A trade's mark as an icon: up for a buy, down for a sell, in the mark's own colour. */
  @RequiredArgsConstructor
  static final class MarkIcon implements Icon {
    private final int type;


    @Override public int getIconWidth() { return 10; }

    @Override public int getIconHeight() { return 8; }

    @Override public void paintIcon(Component c, Graphics g, int x, int y) {
      var g2 = (Graphics2D) g.create();
      smooth(g2);
      g2.setColor(markColor(type));
      g2.fill(triangle(x + 5, y + 4, type == Ledger.Mark.BUY));
      g2.dispose();
    }
  }

  /** The graph itself: prices on top, units traded as bars underneath, the player's lines across, their trades marked. */
  static final class Canvas extends JPanel {   // a JPanel for its accessible context; it paints everything itself
    private static final int TOP = 6, GUTTER = 70;
    static final Color GRID = new Color(0x33, 0x33, 0x33);
    /** The larger window's graph: as tall and wide as it is given, with price labels in a gutter on the right. */
    final boolean large;
    private PriceGraph.Series series;
    private Target target;
    private String message;
    private List<Ledger.Mark> marks = Collections.emptyList();

    Canvas() { this(false); }

    Canvas(boolean large) {
      this.large = large;
      setOpaque(true);
      setBackground(ColorScheme.DARKER_GRAY_COLOR);
      ToolTipManager.sharedInstance().registerComponent(this);
      getAccessibleContext().setAccessibleName("Price graph");
    }

    void set(PriceGraph.Series s, Target t, String message) {
      this.series = s;
      this.target = t;
      this.message = message;
      describe();
      repaint();
    }

    /** The player's own trades to mark; only those inside the range on screen are drawn. */
    void marks(List<Ledger.Mark> m) {
      this.marks = m == null ? Collections.emptyList() : m;
      describe();
      repaint();
    }

    private void describe() {
      String about = target == null ? "Price graph" : target.name + ": prices buyers paid and sellers took, and units traded, per hour"
        + (marks.isEmpty() ? "" : ", with your own buys and sells marked");
      getAccessibleContext().setAccessibleDescription(about);
    }

    @Override public Dimension getPreferredSize() { return large ? new Dimension(660, 440) : new Dimension(205, GRAPH_HEIGHT); }

    @Override public Dimension getMaximumSize() { return new Dimension(Integer.MAX_VALUE, large ? Integer.MAX_VALUE : GRAPH_HEIGHT); }

    @Override public Dimension getMinimumSize() { return large ? new Dimension(240, 220) : new Dimension(0, GRAPH_HEIGHT); }

    // The sidebar's graph keeps its fixed rows; the large one takes them from its own height.
    private int priceBottom() { return large ? Math.max(TOP + 40, getHeight() - 78) : 150; }

    private int barTop() { return large ? priceBottom() + 10 : 160; }

    private int barBottom() { return large ? Math.max(barTop() + 1, getHeight() - 4) : 206; }

    /** The width prices are plotted across (the large graph keeps a gutter for its price labels). */
    int plotWidth() { return large ? Math.max(2, getWidth() - GUTTER) : getWidth(); }

    /** The prices the large graph labels: five levels, evenly spaced over the scale, lowest first. Empty for the sidebar's. */
    long[] gridPrices() {
      PriceGraph.Frame f = large ? frame() : null;
      if (f == null) return new long[0];
      long[] out = new long[5];
      for (int k = 0; k < 5; k++) out[k] = Math.round(f.min + (f.max - f.min) * (k + 0.5) / 5);
      return out;
    }

    private double x(int i, int n) { return n <= 1 ? (plotWidth() - 1) / 2.0 : i * (plotWidth() - 1.0) / (n - 1); }

    /** The pixel column of a moment, or NaN when it lies outside the range on screen. */
    double xAt(long unixSeconds) {
      if (series == null || series.size() == 0) return Double.NaN;
      int n = series.size();
      double i = (unixSeconds - series.ts(0)) / (double) series.step;
      if (i < 0 || i > n) return Double.NaN;
      return n <= 1 ? (plotWidth() - 1) / 2.0 : Math.min(i, n - 1) * (plotWidth() - 1.0) / (n - 1);
    }

    /** The marks inside the range on screen. */
    List<Ledger.Mark> marksShown() {
      List<Ledger.Mark> out = new ArrayList<>();
      for (Ledger.Mark m : marks) if (m.price > 0 && !Double.isNaN(xAt(m.ts))) out.add(m);
      return out;
    }

    private PriceGraph.Frame frame() {
      if (series == null) return null;
      List<Ledger.Mark> shown = marksShown();
      long[] lines = new long[3 + shown.size()];
      lines[0] = target == null ? 0 : target.price;
      lines[1] = target == null ? 0 : target.second;
      lines[2] = target == null || target.breakEven == null ? 0 : target.breakEven;
      for (int i = 0; i < shown.size(); i++) lines[3 + i] = shown.get(i).price;
      return PriceGraph.frame(series, lines);
    }

    /** The slot under a pixel column, or -1. */
    int slotAt(int px) {
      if (series == null || series.size() == 0 || plotWidth() <= 1) return -1;
      int n = series.size();
      int i = n <= 1 ? 0 : (int) Math.round(px * (n - 1.0) / (plotWidth() - 1.0));
      return Math.max(0, Math.min(n - 1, i));
    }

    /** What one hour recorded, in words: the hover text. */
    static String hourText(PriceGraph.Series s, int i, ZoneId zone) {
      String at = HOUR_OF_DAY.format(Instant.ofEpochSecond(s.ts(i)).atZone(zone));
      if (!s.stored[i]) return at + ": not in EVI's price history yet";
      if (s.hi[i] <= 0 && s.lo[i] <= 0) return at + ": no trades recorded";
      return at + ": buyers paid " + (s.hi[i] > 0 ? gp(s.hi[i]) : "-") + ", sellers took " + (s.lo[i] > 0 ? gp(s.lo[i]) : "-")
        + ", " + gp(s.vol[i]) + " traded";
    }

    /** One of the player's own trades in words: the hover text over its mark. */
    static String markText(Ledger.Mark m, ZoneId zone) {
      String at = HOUR_OF_DAY.format(Instant.ofEpochSecond(m.ts).atZone(zone));
      String what = m.type == Ledger.Mark.BUY ? "You bought at " : "You sold at ";
      String how = m.type == Ledger.Mark.SELL_PROFIT ? " (a profit after tax)" : m.type == Ledger.Mark.SELL_LOSS ? " (a loss after tax)" : "";
      return at + ": " + what + gp(m.price) + how;
    }

    /** The mark under the pointer (within 6 pixels), or null. */
    Ledger.Mark markAt(int px, int py) {
      var f = frame();
      if (f == null) return null;
      Ledger.Mark best = null;
      double bestD = 6.5;
      for (Ledger.Mark m : marksShown()) {
        double d = Math.max(Math.abs(xAt(m.ts) - px), Math.abs(f.y(m.price, TOP, priceBottom()) - py));
        if (d < bestD) { bestD = d; best = m; }
      }
      return best;
    }

    @Override public String getToolTipText(MouseEvent e) {
      var m = markAt(e.getX(), e.getY());
      if (m != null) return markText(m, ZoneId.systemDefault());
      int i = slotAt(e.getX());
      return i < 0 ? null : hourText(series, i, ZoneId.systemDefault());
    }

    @Override protected void paintComponent(Graphics g) {
      var g2 = (Graphics2D) g.create();
      try {
        g2.setColor(getBackground());
        g2.fillRect(0, 0, getWidth(), getHeight());
        smooth(g2);
        var f = frame();
        if (series == null || f == null || !series.hasPrices()) {
          String text = series == null ? (message == null ? "No price history to show." : message) : "No trades recorded in this range.";
          g2.setFont(FontManager.getRunescapeSmallFont());
          g2.setColor(EviTheme.palette().muted);
          int w = g2.getFontMetrics().stringWidth(text);
          g2.drawString(text, Math.max(4, (getWidth() - w) / 2), (large ? getHeight() : GRAPH_HEIGHT) / 2);
          if (series == null || f == null) return;
        }
        int n = series.size();
        if (large) {
          // five labelled price levels, drawn first so every line sits on top of them
          g2.setFont(FontManager.getRunescapeSmallFont());
          g2.setStroke(new BasicStroke(1f));
          for (long v : gridPrices()) {
            double gy = f.y(v, TOP, priceBottom());
            g2.setColor(GRID);
            g2.draw(new Line2D.Double(0, gy, plotWidth(), gy));
            g2.setColor(EviTheme.palette().muted);
            String label = gp(v);
            g2.drawString(label, getWidth() - 4 - g2.getFontMetrics().stringWidth(label), (float) gy + 4);
          }
        }
        // units traded
        long most = 1;
        for (long v : series.vol) most = Math.max(most, v);
        double bw = Math.max(1.0, plotWidth() / (double) n - 0.4);
        g2.setColor(VOLUME);
        for (int i = 0; i < n; i++) {
          if (series.vol[i] <= 0) continue;
          double h = Math.max(1.0, series.vol[i] / (double) most * (barBottom() - barTop()));
          g2.fill(new Rectangle2D.Double(x(i, n) - bw / 2, barBottom() - h, bw, h));
        }
        // the two price lines; an hour with no print breaks the line instead of being bridged
        line(g2, f, series.lo, LOW);
        line(g2, f, series.hi, HIGH);
        // the player's lines, across the whole width
        if (target != null) {
          if (target.breakEven != null) flat(g2, f, target.breakEven, BREAK_EVEN, dashes(1.4f, 3, 3));
          if (target.second > 0) flat(g2, f, target.second, SECOND, dashes(1f, 5, 4));
          if (target.price > 0) flat(g2, f, target.price, PRICE, new BasicStroke(1.6f));
        }
        // the player's own trades: a thin line from each buy to the sale that closed it, then the marks on top
        List<Ledger.Mark> shown = marksShown();
        g2.setStroke(new BasicStroke(1f));
        g2.setColor(new Color(SECOND.getRed(), SECOND.getGreen(), SECOND.getBlue(), 150));
        for (Ledger.Mark m : shown) {
          if (m.fromTs <= 0 || m.fromPrice <= 0) continue;
          double fx = xAt(m.fromTs);
          if (Double.isNaN(fx)) continue;
          g2.draw(new Line2D.Double(fx, f.y(m.fromPrice, TOP, priceBottom()), xAt(m.ts), f.y(m.price, TOP, priceBottom())));
        }
        for (Ledger.Mark m : shown) {
          g2.setColor(markColor(m.type));
          g2.fill(triangle(xAt(m.ts), f.y(m.price, TOP, priceBottom()), m.type == Ledger.Mark.BUY));
        }
      } finally {
        g2.dispose();
      }
    }

    private void line(Graphics2D g2, PriceGraph.Frame f, long[] side, Color color) {
      int n = side.length;
      var path = new Path2D.Double();
      g2.setColor(color);
      for (int i = 0; i < n; i++) {
        if (side[i] <= 0) continue;
        double px = x(i, n), py = f.y(side[i], TOP, priceBottom());
        boolean prev = i > 0 && side[i - 1] > 0, next = i + 1 < n && side[i + 1] > 0;
        if (!prev && !next) g2.fill(new Rectangle2D.Double(px - 1, py - 1, 2, 2));   // a lone hour: a dot
        else if (!prev) path.moveTo(px, py);
        else path.lineTo(px, py);
      }
      g2.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
      g2.draw(path);
    }

    private void flat(Graphics2D g2, PriceGraph.Frame f, long price, Color color, BasicStroke stroke) {
      double py = f.y(price, TOP, priceBottom());
      g2.setColor(color);
      g2.setStroke(stroke);
      g2.draw(new Line2D.Double(0, py, plotWidth(), py));
    }
  }
}
