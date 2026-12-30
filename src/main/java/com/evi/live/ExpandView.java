package com.evi.live;

import static com.evi.live.Texts.text;
import static com.evi.live.EviLivePanel.*;
import static com.evi.live.PriceGraph.gp;
import static com.evi.live.Ui.*;

import java.awt.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Consumer;
import javax.swing.*;
import net.runelite.client.ui.FontManager;
import java.util.List;

/**
 * What the larger window shows (the sidebar item view's Expand button; boards G and H of the 10 Nov 2026 mock-up). Three
 * tabs. MARKET: the same price graph as the sidebar, larger, with labelled price levels and the legend beside it. LEDGER:
 * the same totals and trades as the sidebar's Ledger tab, as a table. TOP MOVERS: the biggest price moves of the last 24
 * hours across the Grand Exchange ({@link TopMovers}); a click on one opens that item's Market tab here.
 *
 * <p>Like the sidebar view it makes no request and holds nothing of its own: the plugin hands it stored prices and the
 * player's own trade record. The sidebar view stays as it was while this is open. This class is only the content; the
 * window around it is made by the panel. Not shown: the profit block and the patient-price line (neither is built).
 * Swing thread only.
 */
final class ExpandView extends JPanel {
  static final int MARKET = 0, LEDGER = 1, MOVERS = 2;
  static final String[] TAB_NAMES = {"Market", "Ledger", "Top movers"};
  private static final String[] TAB_TIPS = {"The item's prices and units traded", "Your own trades of this item",
    text("the-biggest-price")};
  static final String MOVERS_ABOUT = "The biggest price moves of the last 24 hours across the whole Grand Exchange, among items worth "
    + gp(TopMovers.MIN_PRICE) + " gp or more that traded at least " + gp(TopMovers.MIN_UNITS_DAY) + " units in that day. "
    + "Each price is the middle of what buyers paid and sellers took over " + TopMovers.WINDOW_HOURS + " hours, set against the same "
    + TopMovers.WINDOW_HOURS + " hours a day earlier. Under each name: how far what buyers paid and what sellers took moved on their own. This shows what moved. It is not a forecast, and not advice to buy or sell.";
  static final String MOVERS_LOADING = "Reading EVI's price history...";
  static final String MOVERS_CLICK = "Click an item to open its Market tab.";
  static final String FROM_MOVERS = "From Top movers";
  static final String NO_ITEM = text("no-item");
  private static final String[] COLUMNS = {"When", "What", "Detail", "Result", "Source"};
  private static final DateTimeFormatter AS_OF = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.US);

  private final Consumer<ItemView.Target> loadItem;
  private final Runnable loadMovers;
  private final JLabel name = new JLabel(" "), subtitle = new JLabel(" ");
  private final JButton[] tabButtons = new JButton[3];
  private final JButton[] rangeButtons = new JButton[PriceGraph.Range.values().length];
  private final CardLayout cards = new CardLayout();
  private final JPanel body = new JPanel(cards);
  final JPanel[] panes = new JPanel[3];
  // Market
  final ItemView.Canvas canvas = new ItemView.Canvas(true);
  private final JLabel stepCaption = new JLabel(" "), axisStart = new JLabel(" ");
  final JPanel legendRows = column();
  final JTextArea latestLine = bodyText("");
  final JTextArea note = bodyText("");
  // Ledger
  final JPanel totalsRow = new JPanel(new GridLayout(1, 0, 8, 0));
  final JPanel table = new JPanel(new GridBagLayout());
  private final JScrollPane tableScroll;
  final JTextArea ledgerNote = bodyText("");
  // Top movers
  final JPanel rising = column(), falling = column();
  final JTextArea moversNote = bodyText("");

  private ItemView.Target target;
  private ItemView.Data data;
  private Ledger ledger;
  private TopMovers movers;
  private int tab = MARKET;
  private PriceGraph.Range range = PriceGraph.Range.DAY;

  private static JLabel label(String text, String role, boolean bold) {
    JLabel l = new JLabel(text);
    l.setFont(bold ? FontManager.getRunescapeBoldFont() : FontManager.getRunescapeFont());
    left(l);
    return role(l, role);
  }

  /**
   * {@code loadItem}: reads the prices and the trades of an item picked in Top movers (the answers come back through
   * {@link #data} and {@link #ledger}). {@code loadMovers}: reads the movers (the answer comes back through {@link #movers}).
   */
  ExpandView(Consumer<ItemView.Target> loadItem, Runnable loadMovers) {
    this.loadItem = loadItem == null ? t -> { } : loadItem;
    this.loadMovers = loadMovers == null ? () -> { } : loadMovers;
    setLayout(new BorderLayout(0, 10));
    role(this, "bg");
    setOpaque(true);
    setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14));

    JPanel top = column();
    JPanel head = row(12, 0);
    boldFont(name);
    role(name, "text");
    head.add(name, BorderLayout.WEST);
    plainFont(subtitle);
    role(subtitle, "muted");
    mayShrink(subtitle);
    head.add(subtitle, BorderLayout.CENTER);
    top.add(head);
    gap(top, 8);
    JPanel tabs = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 0));
    holder(tabs);
    for (int i = 0; i < 3; i++) {
      final int which = i;
      JButton b = tabButton(TAB_NAMES[i], TAB_TIPS[i], () -> tab(which));
      plainFont(b);
      tabButtons[i] = b;
      tabs.add(b);
    }
    top.add(tabs);
    add(top, BorderLayout.NORTH);

    body.setOpaque(false);
    panes[MARKET] = marketPane();
    JScrollPane[] scroll = new JScrollPane[1];
    panes[LEDGER] = ledgerPane(scroll);
    tableScroll = scroll[0];
    panes[MOVERS] = moversPane();
    for (int i = 0; i < 3; i++) body.add(panes[i], String.valueOf(i));
    add(body, BorderLayout.CENTER);
    paint();
  }

  private JPanel marketPane() {
    JPanel pane = new JPanel(new BorderLayout(16, 0));
    pane.setOpaque(false);
    JPanel left = new JPanel(new BorderLayout(0, 6));
    left.setOpaque(false);
    JPanel bar = new JPanel(new BorderLayout());
    bar.setOpaque(false);
    JPanel ranges = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
    ranges.setOpaque(false);
    for (PriceGraph.Range r : PriceGraph.Range.values()) {
      JButton b = rangeButton(r, () -> { range = r; paint(); });
      plainFont(b);
      pad(b, 5, 14, 5, 14);
      rangeButtons[r.ordinal()] = b;
      ranges.add(b);
    }
    bar.add(ranges, BorderLayout.WEST);
    small(stepCaption, "muted");
    stepCaption.setHorizontalAlignment(SwingConstants.RIGHT);
    bar.add(stepCaption, BorderLayout.EAST);
    left.add(bar, BorderLayout.NORTH);
    left.add(canvas, BorderLayout.CENTER);
    JPanel axis = new JPanel(new BorderLayout());
    axis.setOpaque(false);
    axis.add(small(axisStart, "muted"), BorderLayout.WEST);
    JLabel now = small(new JLabel("now"), "muted");
    pad(now, 0, 0, 0, 70);   // under the plot's right edge, not under the price labels
    axis.add(now, BorderLayout.EAST);
    left.add(axis, BorderLayout.SOUTH);
    pane.add(left, BorderLayout.CENTER);

    JPanel side = column();
    side.add(label("Prices", "text", true));
    gap(side, 8);
    side.add(legendRows);
    role(latestLine, "muted");
    pad(latestLine, 10, 0, 0, 0);
    side.add(latestLine);
    role(note, "muted");
    pad(note, 8, 0, 0, 0);
    side.add(note);
    JPanel right = new JPanel(new BorderLayout());
    right.setOpaque(false);
    right.add(side, BorderLayout.NORTH);
    right.setPreferredSize(new Dimension(280, 10));
    pane.add(right, BorderLayout.EAST);
    return pane;
  }

  private JPanel ledgerPane(JScrollPane[] out) {
    JPanel pane = new JPanel(new BorderLayout(0, 12));
    pane.setOpaque(false);
    totalsRow.setOpaque(false);
    pane.add(totalsRow, BorderLayout.NORTH);
    table.setOpaque(false);
    JPanel holder = new JPanel(new BorderLayout());
    role(holder, "bg");
    holder.add(table, BorderLayout.NORTH);
    var sp = new JScrollPane(holder, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
    sp.setBorder(null);
    sp.getVerticalScrollBar().setUnitIncrement(16);
    out[0] = sp;
    pane.add(sp, BorderLayout.CENTER);
    role(ledgerNote, "muted");
    pad(ledgerNote, 0, 0, 0, 0);
    pane.add(ledgerNote, BorderLayout.SOUTH);
    return pane;
  }

  private JPanel moversPane() {
    JPanel pane = new JPanel(new BorderLayout(0, 12));
    pane.setOpaque(false);
    JTextArea about = bodyText(MOVERS_ABOUT);
    plainFont(about);
    role(about, "muted");
    pad(about, 0, 0, 0, 0);
    pane.add(about, BorderLayout.NORTH);
    JPanel lists = new JPanel(new GridLayout(1, 2, 16, 0));
    lists.setOpaque(false);
    lists.add(moversCard(rising));
    lists.add(moversCard(falling));
    pane.add(lists, BorderLayout.CENTER);
    role(moversNote, "muted");
    pad(moversNote, 0, 0, 0, 0);
    pane.add(moversNote, BorderLayout.SOUTH);
    return pane;
  }

  private static JPanel moversCard(JPanel list) {
    JPanel card = new JPanel(new BorderLayout());
    role(card, "card");
    card.setOpaque(true);
    card.setBorder(BorderFactory.createCompoundBorder(new CardBorder(null), BorderFactory.createEmptyBorder(10, 12, 10, 12)));
    card.add(list, BorderLayout.NORTH);
    return card;
  }

  /** Opens on a target with nothing read yet. The chosen tab and range are kept. */
  void show(ItemView.Target t) {
    target = t;
    data = null;
    ledger = null;
    refresh();
  }

  /** Lets go of the item and of the movers; Top movers are read again at once when that tab is the one open. */
  void clear() {
    target = null;
    data = null;
    ledger = null;
    movers = null;
    refresh();
    if (tab == MOVERS) loadMovers.run();
  }

  /** The stored prices for the item on screen. Dropped when the window has moved on to another item meanwhile. */
  void data(int itemId, ItemView.Data d) {
    if (target == null || target.itemId != itemId) return;
    data = d;
    refresh();
  }

  /** The player's own trades of the item on screen. Dropped when the window has moved on to another item meanwhile. */
  void ledger(int itemId, Ledger l) {
    if (target == null || target.itemId != itemId) return;
    ledger = l;
    refresh();
  }

  /** The movers the plugin worked out from its stored hours (or why there are none). */
  void movers(TopMovers m) {
    movers = m;
    refresh();
  }

  /** Shows one tab. Top movers is read again each time it is opened: the stored hours move on. */
  void tab(int which) {
    tab = Math.max(MARKET, Math.min(MOVERS, which));
    cards.show(body, String.valueOf(tab));
    paint();
    if (tab == MOVERS) loadMovers.run();
  }

  int tab() { return tab; }

  ItemView.Target target() { return target; }

  /** The prices held for the item on screen; null while they are being read. */
  ItemView.Data data() { return data; }

  PriceGraph.Range range() { return range; }

  /** A mover was clicked: this window opens its Market tab; the sidebar view is left alone. */
  void openMover(TopMovers.Mover m) {
    var t = new ItemView.Target(m.itemId, m.name, FROM_MOVERS + " · " + m.change() + " over 24 hours", null, 0, null, 0, null);
    show(t);
    tab(MARKET);
    loadItem.accept(t);
  }

  /** The palette's colours on the tabs, the range buttons and everything rebuilt from data. Called on a theme change too. */
  void paint() {
    var p = EviTheme.palette();
    paintTree(this);   // everything tagged with a role; the window is not part of the sidebar's own tree
    paintRanges(rangeButtons, range, p);
    for (int i = 0; i < 3; i++) {
      boolean chosen = i == tab;
      tabButtons[i].setForeground(chosen ? p.text : p.muted);
      tabButtons[i].setBorder(ruled(0, 0, 2, 0, chosen ? p.accent : p.rule, 6, 16, 6, 16));
    }
    setBackground(p.background);
    tableScroll.getViewport().setBackground(p.background);
    tableScroll.setBackground(p.background);
    refresh();
  }

  private void refresh() {
    var p = EviTheme.palette();
    name.setText(target == null ? "EVI Live" : target.name);
    subtitle.setText(target == null || target.subtitle == null ? " " : target.subtitle);
    tip(subtitle, target == null ? null : target.subtitle);

    // ---- Market
    PriceGraph.Series shown = data == null || data.week == null ? null : PriceGraph.forRange(range, data.week, data.five);
    var drawn = ItemView.drawn(target, ledger);
    canvas.set(shown, drawn, target == null ? NO_ITEM : data == null ? ItemView.LOADING : data.problem);
    axisStart.setText(range.start);
    stepCaption.setText(shown == null ? " " : PriceGraph.caption(shown));
    legendRows.removeAll();
    // as in the sidebar: "Buyers paid" / "Sellers took" are the latest HOUR whatever bars are drawn
    if (target != null) for (ItemView.Entry e : ItemView.legend(drawn, data == null ? null : data.week)) legendRows.add(legendRow(e, p));
    String latest = data == null ? null : ItemView.latestText(data.latest, System.currentTimeMillis() / 1000, ZoneId.systemDefault());
    showText(latestLine, latest);
    showText(note, ItemView.coverageText(shown));

    // ---- Ledger
    boolean rows = ledger != null && ledger.problem == null && !ledger.rows.isEmpty();
    totalsRow.removeAll();
    table.removeAll();
    if (rows) {
      for (ItemView.Entry e : ItemView.totals(ledger.totals)) totalsRow.add(totalCell(e, p));
      fillTable(ledger.rows, p);
    }
    totalsRow.setVisible(rows);
    tableScroll.setVisible(rows);
    ledgerNote.setText(target == null ? NO_ITEM : ItemView.ledgerNoteText(ledger, ItemView.LEDGER_SOURCE));

    // ---- Top movers
    rising.removeAll();
    falling.removeAll();
    boolean listed = movers != null && movers.problem == null;
    fillMovers(rising, "Rising", ItemView.HIGH, listed ? movers.rising : null, "Nothing on the list rose.", p);
    fillMovers(falling, "Falling", ItemView.LOSS, listed ? movers.falling : null, "Nothing on the list fell.", p);
    moversNote.setText(moversNoteText(movers, ZoneId.systemDefault()));
    revalidate();
    repaint();
  }

  /** The line under the two lists: why they are empty, or up to when they were measured and from how much of the day. */
  static String moversNoteText(TopMovers m, ZoneId zone) {
    if (m == null) return MOVERS_LOADING;
    if (m.problem != null) return m.problem;
    return "From EVI's stored price history up to " + AS_OF.format(Instant.ofEpochSecond(m.asOf).atZone(zone))
      + (m.dayHoursStored < TopMovers.DAY_HOURS ? " (" + m.dayHoursStored + " of the last " + TopMovers.DAY_HOURS + " hours are stored, so units traded are undercounted and some items may be missing)" : "")
      + ". " + MOVERS_CLICK;
  }

  private static JPanel legendRow(ItemView.Entry e, EviTheme.Palette p) {
    JPanel row = row(8, 0);
    pad(row, 0, 0, 8, 0);
    JLabel label = new JLabel(e.label, new ItemView.Swatch(e.color, e.dashed), SwingConstants.LEFT);
    label.setIconTextGap(8);
    plainFont(label);
    label.setForeground(p.muted);
    JLabel value = new JLabel(e.value);
    plainFont(value);
    value.setForeground(p.text);
    tips(e.tip, label, value);
    row.add(label, BorderLayout.CENTER);
    row.add(value, BorderLayout.EAST);
    fullWidth(row);
    return row;
  }

  private static JPanel totalCell(ItemView.Entry e, EviTheme.Palette p) {
    JPanel cell = column();
    cell.setOpaque(true);
    cell.setBackground(p.card);
    pad(cell, 8, 10, 8, 10);
    JLabel label = small(new JLabel(e.label), "muted");
    label.setForeground(p.muted);
    JLabel value = new JLabel(e.value);
    plainFont(value);
    value.setForeground(e.color == null ? p.text : e.color);
    pad(value, 3, 0, 0, 0);
    tips(e.tip, label, value, cell);
    cell.add(label);
    cell.add(value);
    return cell;
  }

  /** The table: one header line, then one line per entry of the sidebar's own list, in the same order and the same words. */
  private void fillTable(List<Ledger.Row> rows, EviTheme.Palette p) {
    var c = new GridBagConstraints();
    c.fill = GridBagConstraints.BOTH;
    c.gridy = 0;
    double[] weight = {0, 0.35, 0.65, 0, 0};
    for (int x = 0; x < COLUMNS.length; x++) {
      c.gridx = x;
      c.weightx = weight[x];
      table.add(tableCell(COLUMNS[x], p.muted, x == 3, null, p.rule), c);
    }
    long now = System.currentTimeMillis() / 1000;
    ZoneId zone = ZoneId.systemDefault();
    for (Ledger.Row r : rows) {
      c.gridy++;
      Color edge = ItemView.edge(r);
      String[] text = {r.at > 0 ? ItemView.when(r.at / 1000, now, zone) : "", r.what, r.detail == null ? "" : r.detail,
        r.amount == null ? "" : Ledger.signed(r.amount), r.tag.label == null ? "" : r.tag.label};
      Color[] color = {p.muted, p.text, p.muted, r.amount == null ? p.text : r.loss() ? ItemView.LOSS : ItemView.PROFIT,
        r.tag == Ledger.Tag.EVI ? p.accent : p.muted};
      for (int x = 0; x < COLUMNS.length; x++) {
        c.gridx = x;
        c.weightx = weight[x];
        JLabel cell = tableCell(text[x], color[x], x == 3, x == 1 ? edge : null, p.rule);
        if (x == 2) tip(cell, r.detail);
        table.add(cell, c);
      }
    }
  }

  private static JLabel tableCell(String text, Color color, boolean right, Color edge, Color rule) {
    JLabel l = new JLabel(text == null || text.isEmpty() ? " " : text, right ? SwingConstants.RIGHT : SwingConstants.LEFT);
    plainFont(l);
    l.setForeground(color);
    mayShrink(l);
    if (edge == null) l.setBorder(ruled(0, 0, 1, 0, rule, 7, 8, 7, 12));
    else l.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, rule),
      ruled(0, 3, 0, 0, edge, 7, 8, 7, 12)));
    return l;
  }

  private void fillMovers(JPanel list, String title, Color color, List<TopMovers.Mover> items, String none, EviTheme.Palette p) {
    JLabel head = label(title, "text", true);
    head.setForeground(color);
    head.setBorder(ruled(0, 0, 1, 0, p.rule, 0, 0, 6, 0));
    fullWidth(head);
    list.add(head);
    if (items == null) return;
    if (items.isEmpty()) {
      JLabel l = label(none, "muted", false);
      l.setForeground(p.muted);
      pad(l, 8, 0, 0, 0);
      list.add(l);
      return;
    }
    for (TopMovers.Mover m : items) list.add(moverRow(m, color, p));
  }

  /** One mover: its name, its price now, and the move. A button, so it can be reached and pressed from the keyboard. */
  private JButton moverRow(TopMovers.Mover m, Color color, EviTheme.Palette p) {
    JButton b = new JButton();
    b.setLayout(new BorderLayout(8, 0));
    b.setFocusPainted(false);
    b.setContentAreaFilled(false);
    holder(b);
    hand(b);
    b.setBorder(ruled(0, 0, 1, 0, p.rule, 8, 2, 8, 2));
    JLabel item = new JLabel(m.name);
    plainFont(item);
    item.setForeground(p.text);
    mayShrink(item);
    JLabel price = new JLabel(gp(m.price), SwingConstants.RIGHT);
    plainFont(price);
    price.setForeground(p.muted);
    JLabel change = new JLabel(m.change(), SwingConstants.RIGHT);
    boldFont(change);
    change.setForeground(color);
    change.setPreferredSize(new Dimension(70, change.getPreferredSize().height));
    JPanel figures = new JPanel(new BorderLayout(10, 0));
    figures.setOpaque(false);
    figures.add(price, BorderLayout.CENTER);
    figures.add(change, BorderLayout.EAST);
    // both sides under the name: a rise on one side only then shows as one
    JPanel sides = new JPanel();
    sides.setLayout(new BoxLayout(sides, BoxLayout.X_AXIS));
    sides.setOpaque(false);
    pad(sides, 3, 0, 0, 0);
    JLabel buyers = new JLabel(m.buyers()), sellers = new JLabel(m.sellers());
    smallFont(buyers);
    smallFont(sellers);
    buyers.setForeground(ItemView.HIGH);
    sellers.setForeground(ItemView.LOW);
    sides.add(buyers);
    sides.add(Box.createHorizontalStrut(10));
    sides.add(sellers);
    b.add(item, BorderLayout.CENTER);
    b.add(figures, BorderLayout.EAST);
    b.add(sides, BorderLayout.SOUTH);
    String said = m.name + ": " + gp(m.price) + " gp now, " + gp(m.before) + " a day earlier (" + m.change() + "; " + m.buyers() + ", " + m.sellers() + ")";
    tip(b, said + ". Click to open its Market tab.");
    named(b, said);
    fullWidth(b);
    b.addActionListener(e -> openMover(m));
    return b;
  }
}
