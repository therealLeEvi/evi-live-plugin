package com.evi.live;

import static com.evi.live.Texts.text;
import static com.evi.live.Ui.*;

import com.evi.live.EviLivePlugin.*;
import lombok.*;
import com.evi.live.journal.HistoryImport;
import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.function.*;
import javax.swing.*;
import javax.swing.border.*;
import javax.swing.text.DefaultCaret;
import net.runelite.client.ui.*;
import java.util.List;

/**
 * The sidebar panel. Styled against net.runelite.client.ui.ColorScheme (the same palette every
 * other plugin's own panel, and the client shell itself, already uses) for all its neutral chrome
 * -- panel/section backgrounds, borders, body text -- plus EviTheme.BRAND as the one accent color,
 * so this reads as a native part of RuneLite rather than plain Swing/OS-native controls (a white
 * JPasswordField, a stock gray JButton) sitting on top of it. Grouped into visually distinct
 * sections separated by a thin top border and spacing, rather than one unstructured stack of labels.
 */
final class EviLivePanel extends PluginPanel {
  private final JTextArea status = bodyText("Starting up.");
  private final JTextArea suggestion = bodyText("No suggestion yet.");
  /** The signature of the card currently drawn, or null when the plain paragraph is showing.
   *  Stops the two-second poll relaying out the sidebar when nothing about the pick has changed. */
  private String shownCard = null;
  /** A six-pixel square beside the status line: green once the OSRS Wiki prices have arrived, the warn colour until
   *  then. Read from the message itself rather than a second signal, because every caller already
   *  writes one and the alternative was an overload on a method used from a dozen places. */
  private final JPanel connectionDot = new JPanel();
  /** How many items are set aside right now, and the way to get them back. Hidden at zero. Since
   *  6 Oct 2026 that is the session's own exclusions plus this account's four-hour Skips.
   *
   *  It exists because the list was invisible and one-way. Every Skip, Block, "Mark as personal use"
   *  and "I don't have this anymore" adds to it, as does a stale holding EVI re-checks and drops, and
   *  it only ever cleared on a profile change or a client restart. On 28 Sept 2026 a player worked down
   *  from a pick worth a few hundred thousand gp to one worth a few hundred, and the
   *  cause was not the ranking or any floor -- it was that everything better had quietly been set
   *  aside earlier in the session, with nothing on screen saying so or offering it back. */
  private final JLabel skipCount = new JLabel();
  private final JButton clearSkipsButton;
  // The five action-row buttons. Held as fields because which of them APPLY changes with every
  // suggestion: a buy cannot be personal use or already gone, and a holding cannot be blocked.
  private final JButton acceptButton, personalUseButton, notHeldButton, blockButton;
  /** Client-property key carrying a button's glyph, so a theme switch can redraw it in the new colours. */
  private static final String GLYPH = "eviGlyph";
  private final Runnable clearSkips;
  /** Further positions, when the player has asked for more than one. Empty and hidden by default. */
  private final JPanel alsoList = new JPanel();
  private final JLabel alsoHeader = sectionHeader("Also worth buying");
  /** What the list currently shows, so a poll that changes nothing does not relayout the sidebar. */
  private String shownAlso = "";
  // A click on an "Also worth buying" card: the item to draw as the main card instead (2 Nov 2026). No-op until wired.
  private IntConsumer promote = id -> { };
  /** The advice about offers already placed, one small card each. */
  private final JPanel adviceList = new JPanel();
  /** "Import is on, but no file was found ...", under the connection line. Hidden unless the journal says so.
   *  Package-private so a test can read it without reflection. */
  final JTextArea journalNote = bodyText("");
  /** One blocked item in the Blocked items list: its id (what Unblock sends back) and the name shown. */
  @RequiredArgsConstructor
  static final class BlockedRow {
    final int itemId;
    final String name;
  }
  /** The Blocked items list's heading, rows and its one plain line (a failed Unblock). Hidden until the built-in engine shows a
   *  list; package-private so a test can read them. */
  final JLabel blockedHeader = sectionHeader("Blocked on this character");
  final JPanel blockedList = new JPanel();
  final JTextArea blockedNote = bodyText("");
  /** What an Unblock button calls with its item id (the plugin's unblockItem); nothing until the plugin sets it. */
  private volatile IntConsumer unblock = id -> { };
  /** What a holding line's menu calls with that line (the plugin's holdingLinePersonalUse / holdingLineGone); nothing until
   *  the plugin sets them. */
  private volatile Consumer<AdviceCard> linePersonalUse = c -> { };
  private volatile Consumer<AdviceCard> lineGone = c -> { };
  /** What the list shows now, so a poll that changes nothing does not relayout the sidebar. */
  private String shownBlocked = "";
  /** "Loading price history: 140 of 336 hours. ...", under the connection line. Shown only while buy suggestions wait for
   *  the price history; hidden otherwise. A bodyText, so its caret is pinned. Package-private so a test can read it without reflection. */
  final JTextArea backfillNote = bodyText("");
  /** The invitation to share a trade log, at the very bottom: a rule, the line, "Save my trade log..." and "Not now", and the
   *  muted line under them. Hidden until the plugin shows it. Package-private so a test can read it without reflection. */
  final JPanel shareSection = new JPanel();
  private volatile Runnable shareSaveAction = () -> { };
  private volatile Runnable shareNotNowAction = () -> { };
  /** What the list currently shows, so a poll that changes nothing does not relayout the sidebar. */
  private String shownAdvice = "";
  /** A typed no-suggestion state (board D of the 12 Nov 2026 mock-up, the maintainer's choice): a short label saying WHICH
   *  kind of nothing this is, the sentence under it, and -- only while price history loads -- a count and a bar. Before
   *  this every reason drew the same grey paragraph, so "all slots are full", "nothing passes" and "something broke" looked
   *  alike. A null or empty label is the plain paragraph, as before. {@code warn} is for a state where something is
   *  wrong (EVI could not check, prices too old); the rest are neutral, never a warning colour. */
  @RequiredArgsConstructor
  static final class State {
    final String label;
    final boolean warn;
    final String body;
    /** e.g. "300 of 336 hours", with done/total for the bar; null and -1 when the state has no progress. */
    final String progress;
    final int done, total;

    State(String label, boolean warn, String body) { this(label, warn, body, null, -1, -1); }


    boolean hasProgress() { return progress != null && total > 0 && done >= 0; }
  }
  /** The state the card is showing, or null while it shows a suggestion or the plain paragraph. Swing thread only. */
  private State shownState;
  /** The client property on a state's label and on its bar (the bar's value is its share, 0..1). For the tests. */
  static final String STATE_LABEL = "eviStateLabel";
  static final String STATE_BAR = "eviStateBar";
  /** The price-history line as last told, whether or not it is drawn. Swing thread only. */
  private String backfillText;
  // Held so suggestionWarning can recolour its accent stripe, exactly as an offer row carries its own.
  private JPanel suggestionCard;
  // Whether the current suggestion would lose GP, kept so a theme switch repaints the right stripe.
  private volatile boolean warned;
  private final JTextArea offerHint = bodyText("");
  // The realised total is split in two on purpose: the figure carries the colour, the line below it
  // carries the caveats. Colouring one text area would paint "Not counted: 9 sales EVI never saw
  // bought" green as well, which reads as if those were profit -- the precise misreading that line
  // exists to prevent.
  private final JLabel profitFigure = new JLabel(" ");
  private final JTextArea profitLine = bodyText("Waiting for your trade record.");
  private final JPanel offerList = new JPanel();
  /** The normal sidebar, and the item view that takes its place while a price graph is open (the 8 Nov 2026 mock-up, board C:
   *  the WHOLE sidebar becomes the item view, and Back returns). Exactly one of the two is attached at a time. */
  private JPanel mainContent;
  final ItemView itemView = new ItemView(this::closeItem, this::expandItem);
  /** The history import: its card and its "imported" lines sit in the normal sidebar; the view itself is the review screen,
   *  which takes the sidebar's place as the item view does. */
  final ImportView importView = new ImportView();
  /** What the larger window shows (the item view's Expand button). The window around it is made on first use. */
  final ExpandView expandView = new ExpandView(t -> this.loadWindowItem.accept(t), () -> this.loadMovers.run());
  private JFrame expandFrame;
  private Consumer<ItemView.Target> loadWindowItem = t -> { };
  private Runnable loadMovers = () -> { };
  /** What a click on an offer row or on the suggested item's name calls (the plugin's openItemView); nothing until it is set. */
  private volatile Consumer<ItemView.Target> openItem = t -> { };
  /** The three risk buttons, Low / Medium / High, in RiskLevel order. All drawn identically; the chosen
   *  one differs ONLY by a lighter outline (see paintRisk). */
  private final JButton[] riskButtons = new JButton[RiskLevel.values().length];
  /** The one quiet line under the buttons: the chosen level's aim. */
  private final JTextArea riskAim = bodyText(RiskLevel.LOW.aim());
  /** Which level the buttons currently show, so a theme switch can redraw the right outline. */
  private volatile RiskLevel shownRisk = RiskLevel.LOW;
  /** The player's "Max share of cash per trade", as last told; null until the plugin says. It decides whether the
   *  High line names the missing trade-size limit. */
  private volatile MaxTradeShare shownShare;
  /** Client-property key carrying a risk button's level. */
  static final String RISK = "eviRisk";
  /** Every component of the Risk level section -- its rule, heading, button row and the line under it -- so ONE
   *  switch (RiskLevel.SHOWN) shows or hides all four together. Hidden since 7 Oct 2026; BoxLayout gives an
   *  invisible child no room, so a hidden section leaves no gap. */
  final List<JComponent> riskSection = new ArrayList<>();

  // What a component is, so applyTheme can repaint it: "bg" panel background, "card" a raised card,
  // "accent" EVI-coloured text, "text" body text, "muted" a section heading, "button", "field",
  // "rule" a separator, "stripe" the suggestion card's accent border.
  private static final String ROLE = "eviRole";
  static <T extends JComponent> T role(T c, String role) { c.putClientProperty(ROLE, role); return c; }

  EviLivePanel(Runnable skip, Runnable personalUse, Runnable notHeld, Runnable block,
               Runnable resetProfit, Runnable clearSkips, Runnable accept, Consumer<RiskLevel> chooseRisk) {
    this.clearSkips = clearSkips;
    setLayout(new BorderLayout());
    role(this, "bg");

    JPanel content = new JPanel();
    stack(content);
    role(content, "bg");
    pad(content, 12, 10, 12, 10);

    // -- About --
    JLabel title = new JLabel("EVI Live");
    boldFont(title);
    role(title, "accent");
    // The profit strip (board C of the 12 Nov 2026 mock-up, chosen by the maintainer): the realised figure shares the title's
    // line and one muted line with a Reset link sits under it, so the suggestion card is the first thing under the strip
    // instead of halfway down the panel. What the figure covers and leaves out is the tooltip of both (see profit()).
    JPanel titleRow = row(6, 0);
    titleRow.add(title, BorderLayout.WEST);
    boldFont(profitFigure);
    profitFigure.setHorizontalAlignment(SwingConstants.RIGHT);
    role(profitFigure, "text");
    titleRow.add(profitFigure, BorderLayout.CENTER);
    fullWidth(titleRow);
    content.add(titleRow);
    JPanel profitRow = row(6, 0);
    role(profitLine, "muted");
    pad(profitLine, 3, 0, 0, 0);
    profitRow.add(profitLine, BorderLayout.CENTER);
    // A link, not a button: the same weight as the line it sits on, so resetting never looks like the thing to press.
    JButton resetButton = new JButton("Reset");
    smallFont(resetButton);
    resetButton.setFocusPainted(false);
    resetButton.setContentAreaFilled(false);
    resetButton.setBorderPainted(false);
    pad(resetButton, 3, 0, 0, 0);
    hand(resetButton);
    role(resetButton, "accent");
    tip(resetButton, RESET_TIP);
    named(resetButton, "Reset profit count");
    resetButton.getAccessibleContext().setAccessibleDescription(RESET_TIP);
    resetButton.addActionListener(e -> resetProfit.run());
    JPanel resetHolder = new JPanel(new BorderLayout());
    resetHolder.setOpaque(false);
    resetHolder.add(resetButton, BorderLayout.NORTH);
    profitRow.add(resetHolder, BorderLayout.EAST);
    content.add(profitRow);
    content.add(importView.card);
    // The "observes only / you place every offer" line used to sit here. It is the plugin's own
    // description on the Hub listing and the first line of its README, so the sidebar was the third
    // place saying it -- and on a 225px panel those two lines cost more room than they were worth.
    // The connection state moved to the bottom (see the status strip at the end of this method): it is
    // something to glance at when EVI goes quiet, not something to read past on the way to the pick.

    // -- Current suggestion, styled exactly like an Active offers row below (see renderOffers):
    // RuneLite's own darker-gray card with a coloured stripe down the left edge, body text in the
    // client's standard light gray. It used to be dark navy with brand-teal body text, which made
    // the one card the player reads most the only part of the sidebar that did not look like the
    // rest of the client. The stripe keeps EVI's teal, and turns orange for a sale that would lose
    // GP right now -- the same colour an offer row uses for its own in-progress state. --
    // -- Realised profit since the count began, with a Reset. Deliberately the journal's own matched-flip
    // total, and it says what it leaves out rather than rounding the story: unmatched sales and unsold
    // purchases are not profit. --

    // -- Risk level: Layout B of the 6 Oct 2026 mock-up, chosen by the maintainer. Between the profit and the
    // pick on purpose -- the choice sits right above the result it shapes, and a press shows on the
    // next poll. Three EQUAL buttons: same face, same font, same text colour, nothing filled. The
    // chosen one is marked by a lighter outline and nothing else, because the panel must never give
    // one level visual prominence that nudges a player into it (the sidebar rule that rejected an
    // orange "I took this one"). Deliberately NO green/amber/red anywhere in this row: those colours
    // already mean the verdict, and a green Low would read as "recommended", a red High as a warning.
    // Pressing one writes the same config key the settings panel uses (see EviLivePlugin.chooseRisk),
    // so the two can never disagree. --
    // HIDDEN since 7 Oct 2026 until the levels are calibrated on live sells: built exactly as before, so the code
    // and its tests stay whole, and shown only when RiskLevel.SHOWN is true (see the end of this block).
    JPanel riskRule = section();
    content.add(riskRule);
    JLabel riskHeader = sectionHeader("Risk level");
    content.add(riskHeader);
    JPanel riskRow = new JPanel(new GridLayout(1, RiskLevel.values().length, 5, 0));
    holder(riskRow);
    for (RiskLevel level : RiskLevel.values()) {
      JButton b = new JButton(level.label());
      smallFont(b);
      b.setFocusPainted(false);
      tip(b, level.aim());
      b.putClientProperty(RISK, level);
      b.addActionListener(e -> chooseRisk.accept(level));
      role(b, "button");
      riskButtons[level.ordinal()] = b;
      riskRow.add(b);
    }
    paintRisk(RiskLevel.LOW);
    fullWidth(riskRow);
    content.add(riskRow);
    pad(riskAim, 5, 0, 0, 0);
    content.add(riskAim);
    riskSection.addAll(Arrays.asList(riskRule, riskHeader, riskRow, riskAim));
    for (JComponent c : riskSection) c.setVisible(RiskLevel.SHOWN);

    content.add(section());
    suggestionCard = new JPanel(new BorderLayout());
    left(suggestionCard);
    role(suggestionCard, "card");
    role(suggestion, "text");
    smallFont(suggestion);
    suggestion.setOpaque(false);
    suggestionCard.add(suggestion, BorderLayout.CENTER);
    content.add(suggestionCard);
    // The five actions as ONE row of icons rather than five stacked buttons.
    //
    // They were added one at a time, each justified on its own, and together they became a stack
    // that crowded a panel 225px wide -- which is all RuneLite gives a plugin. Five icons at 37px
    // is exactly what that width allows, so this row is at its limit and a sixth action would have
    // to earn its place by displacing something.
    //
    // Every one is drawn identically: same face, same border, same colour. None is filled or
    // accented to stand out, because these are ALTERNATIVES and the panel must not express a
    // preference between them. That matters most for "I took this one": a record-keeping control
    // people press because it is the brightest thing on screen produces a record that only looks
    // like evidence, which is worse than having none. A one-word caption under each icon means the
    // row can be read without hovering; the tooltip carries the full sentence.
    JPanel actionRow = new JPanel(new EqualRow(5));
    holder(actionRow);
    actionRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 44));
    acceptButton = iconButton(EviIcons.Glyph.TOOK_IT, "Took it",
      text("tell-you-acted"), accept);
    personalUseButton = iconButton(EviIcons.Glyph.PERSONAL_USE, "Mine",
      text("for-something-you"), personalUse);
    notHeldButton = iconButton(EviIcons.Glyph.GONE, "Gone",
      text("for-something-you-are"), notHeld);
    JButton skipButton = iconButton(EviIcons.Glyph.SKIP, "Skip",
      text("set-this-suggestion"), skip);
    blockButton = iconButton(EviIcons.Glyph.BLOCK, "Block",
      BLOCK_TIP_HERE, block);
    actionRow.add(acceptButton);
    actionRow.add(personalUseButton);
    actionRow.add(notHeldButton);
    actionRow.add(skipButton);
    actionRow.add(blockButton);
    // Until a suggestion says otherwise, only what always applies is shown (see actions()).
    personalUseButton.setVisible(false);
    notHeldButton.setVisible(false);
    blockButton.setVisible(false);
    actionRow.setVisible(false);
    gap(content, 6);
    content.add(actionRow);

    // What this session has set aside, and the way back. Hidden entirely at zero, so it costs nothing
    // on screen until it is the thing actually shaping what EVI can offer.
    smallFont(skipCount);
    left(skipCount);
    skipCount.setVisible(false);
    role(skipCount, "muted");
    gap(content, 6);
    content.add(skipCount);
    clearSkipsButton = secondaryButton("Show skipped items again");
    left(clearSkipsButton);
    clearSkipsButton.setVisible(false);
    clearSkipsButton.getAccessibleContext().setAccessibleDescription(
      text("clears-everything-you"));
    clearSkipsButton.addActionListener(e -> clearSkips.run());
    gap(content, 4);
    content.add(clearSkipsButton);

    // -- Also worth buying: the second and third positions, when the player has asked for more than
    // one ("Suggestions at once"). Deliberately BELOW the buttons above, so Skip, Block and the rest
    // read as belonging to the primary card they sit under, which is the only one they act on.
    // Hidden entirely at the default of one, so nothing about this panel changes for anyone who has
    // not gone looking for it. --
    alsoHeader.setVisible(false);
    content.add(alsoHeader);
    stack(alsoList);
    holder(alsoList);
    alsoList.setVisible(false);
    role(alsoList, "bg");
    content.add(alsoList);

    // -- Blocked items (8 Oct 2026): the plugin keeps Block per character, and this is where it is undone -- one row per
    // blocked item, its name and an Unblock button. Shown only while this character has something blocked, so an empty list
    // costs no room at all. --
    blockedHeader.setVisible(false);
    content.add(blockedHeader);
    stack(blockedList);
    holder(blockedList);
    blockedList.setVisible(false);
    role(blockedList, "bg");
    content.add(blockedList);
    blockedNote.setVisible(false);
    content.add(blockedNote);

    // -- Active offers: one row per occupied GE slot (see offers()), so everything sitting in the
    // GE is visible at a glance, followed by any cancel/relist or slow-fill hint for those offers
    // (see EviLivePlugin.offerDriftHint/offerFillHint), hidden when there's nothing to flag. Text
    // only, same as every other panel element here -- EVI never opens a menu, clicks a button, or
    // touches the offer itself; the player decides whether to act on it. --
    content.add(section());
    content.add(sectionHeader("Your offers"));
    stack(offerList);
    holder(offerList);
    renderOffers(Collections.emptyList());
    content.add(offerList);
    offerHint.setForeground(ColorScheme.PROGRESS_INPROGRESS_COLOR);
    offerHint.setVisible(false);
    content.add(offerHint);
    stack(adviceList);
    holder(adviceList);
    role(adviceList, "bg");
    content.add(adviceList);

    // -- The status strip, last on purpose. What EVI is doing is worth a glance when it goes quiet; it
    // is not worth the top of the panel every time you look for a trade. --
    content.add(section());
    JPanel strip = row(6, 0);
    role(strip, "bg");
    connectionDot.setPreferredSize(new Dimension(6, 6));
    connectionDot.setMaximumSize(new Dimension(6, 6));
    connectionDot.setOpaque(true);
    strip.add(connectionDot, BorderLayout.WEST);
    strip.add(status, BorderLayout.CENTER);
    content.add(strip);

    // The import line (the maintainer's decision, 6 Oct 2026): ONLY while "Import old trade history" is on and its
    // file is missing. A fact about setup, so it sits with the connection line; neutral body text, never a
    // warning colour, because nothing is wrong -- a file has not been put there yet. Hidden otherwise.
    journalNote.setVisible(false);
    pad(journalNote, 4, 0, 0, 0);
    content.add(journalNote);
    content.add(importView.heldLines);

    // The price-history line (Phase 6): a fact about setup, like the import line, so it sits with the connection line in
    // neutral body text. Hidden unless the engine says buys are waiting for it.
    backfillNote.setVisible(false);
    pad(backfillNote, 4, 0, 0, 0);
    content.add(backfillNote);

    // The invitation to share a trade log (9 Oct 2026, the maintainer's approved layout B): the very bottom of the sidebar, under
    // the status strip and its notes, because it is about EVI, not about a trade. Presented PLAINLY -- the same body text and the
    // same ordinary buttons as everything else, no accent colour, nothing filled -- because the sidebar never nudges. "Not now"
    // hides it until the next EVI update (the plugin keeps the version it was dismissed at); hidden until the plugin says.
    stack(shareSection);
    holder(shareSection);
    shareSection.add(section());
    shareSection.add(bodyText(ShareInvite.INVITE));
    JPanel shareRow = new JPanel();
    shareRow.setLayout(new BoxLayout(shareRow, BoxLayout.X_AXIS));
    holder(shareRow);
    JButton shareSave = secondaryButton(ShareInvite.SAVE_BUTTON);
    pad(shareSave, 6, 8, 6, 8);
    shareSave.addActionListener(e -> shareSaveAction.run());
    JButton shareLater = secondaryButton(ShareInvite.NOT_NOW_BUTTON);
    pad(shareLater, 6, 8, 6, 8);
    shareLater.addActionListener(e -> shareNotNowAction.run());
    shareRow.add(shareSave);
    shareRow.add(Box.createHorizontalStrut(5));
    shareRow.add(shareLater);
    shareRow.add(Box.createHorizontalGlue());
    fullWidth(shareRow);
    shareSection.add(shareRow);
    JTextArea shareNote = bodyText(ShareInvite.NOT_NOW_NOTE);
    role(shareNote, "muted");
    shareSection.add(shareNote);
    shareSection.setVisible(false);
    content.add(shareSection);

    mainContent = content;
    add(content, BorderLayout.NORTH);
  }

  /** What opens the price graph for a target (the plugin reads the stored hours and answers through {@link #itemData}). */
  void onOpenItem(Consumer<ItemView.Target> open) { openItem = open == null ? t -> { } : open; }

  /** Turns the sidebar into the item view for {@code t}, with nothing drawn until {@link #itemData} arrives. Any thread. */
  void showItem(ItemView.Target t) { SwingUtilities.invokeLater(() -> showItemNow(t)); }

  /** EDT only. Package-private so the panel test can open it synchronously. */
  void showItemNow(ItemView.Target t) {
    if (t == null) return;
    itemView.show(t);
    attach(itemView);
    revalidate();
    repaint();
  }

  /** The stored hours for the item the view is open on; dropped when it has moved to another item. Any thread. */
  void itemData(int itemId, ItemView.Data d) {
    SwingUtilities.invokeLater(() -> { itemView.data(itemId, d); expandView.data(itemId, d); });
  }

  /** The player's own trades of the item the view is open on; dropped when it has moved to another item. Any thread. */
  void itemLedger(int itemId, Ledger l) {
    SwingUtilities.invokeLater(() -> { itemView.ledger(itemId, l); expandView.ledger(itemId, l); });
  }

  /** What the larger window asks the plugin for: the prices and trades of an item picked in Top movers (answered through
   *  {@link #itemData} and {@link #itemLedger}), and the movers themselves (answered through {@link #movers}). */
  void onExpand(Consumer<ItemView.Target> loadItem, Runnable movers) {
    loadWindowItem = loadItem == null ? t -> { } : loadItem;
    loadMovers = movers == null ? () -> { } : movers;
  }

  /** The Expand button: the larger window opens on the sidebar view's item, with what was already read for it and on the
   *  same tab. Nothing is read again, and the sidebar view stays as it is. EDT only. */
  void expandItem() {
    fillExpand();
    showExpandWindow();
  }

  /** EDT only. Package-private so a test can fill the window's content without a screen. */
  void fillExpand() {
    var t = itemView.target();
    if (t == null) return;
    expandView.show(t);
    if (itemView.data() != null) expandView.data(t.itemId, itemView.data());
    if (itemView.ledger() != null) expandView.ledger(t.itemId, itemView.ledger());
    expandView.tab(itemView.ledgerTab() ? ExpandView.LEDGER : ExpandView.MARKET);
  }

  /** Makes the window on first use and brings it to the front. Closing it only hides it; the plugin disposes of it. */
  private void showExpandWindow() {
    if (GraphicsEnvironment.isHeadless()) return;
    if (expandFrame == null) {
      JFrame f = new JFrame("EVI Live");
      f.setIconImage(icon());
      f.setDefaultCloseOperation(WindowConstants.HIDE_ON_CLOSE);
      f.setContentPane(expandView);
      f.setMinimumSize(new Dimension(760, 480));
      f.setSize(1040, 680);
      f.setLocationRelativeTo(SwingUtilities.getWindowAncestor(this));
      expandFrame = f;
    }
    var t = expandView.target();
    expandFrame.setTitle(t == null ? "EVI Live" : "EVI Live - " + t.name);
    expandFrame.setVisible(true);
    expandFrame.setState(Frame.NORMAL);
    expandFrame.toFront();
  }

  /** The plugin is stopping: the larger window goes with it. Any thread. */
  void closeExpand() {
    SwingUtilities.invokeLater(() -> {
      if (expandFrame != null) {
        expandFrame.setVisible(false);
        expandFrame.dispose();
        expandFrame = null;
      }
    });
  }

  /** The movers the plugin worked out for the larger window's Top movers tab. Any thread. */
  void movers(TopMovers m) { SwingUtilities.invokeLater(() -> expandView.movers(m)); }

  /** The character changed or logged out: the item view closes and the larger window lets go of its item, so no trade, total or
   *  price of the last character stays on screen. The window itself stays open; its Top movers are read again. Any thread. */
  void forgetItem() {
    SwingUtilities.invokeLater(() -> {
      closeItem();
      itemView.clear();
      expandView.clear();
      if (expandFrame != null) expandFrame.setTitle("EVI Live");
    });
  }

  /** Back: the normal sidebar again, exactly as the polls kept it meanwhile. EDT only. */
  void closeItem() {
    if (itemView.getParent() != this) return;
    attach(mainContent);
    revalidate();
    repaint();
  }

  /** Exactly one of the normal sidebar, the item view and the import review is attached: this makes it {@code view}. EDT only. */
  private void attach(JComponent view) {
    if (view.getParent() == this) return;
    remove(mainContent);
    remove(itemView);
    remove(importView);
    add(view, BorderLayout.NORTH);
  }

  /** Turns the sidebar into the review of one history file. EDT only. */
  void showImportReview(HistoryImport.Review r) {
    if (r == null) return;
    importView.review(r);
    attach(importView);
    revalidate();
    repaint();
  }

  /** Back or Cancel on the review, or an import that went through: the normal sidebar again. EDT only. */
  void closeImportReview() {
    if (importView.getParent() != this) return;
    attach(mainContent);
    revalidate();
    repaint();
  }

  /** Whether the import review is what the sidebar shows right now. EDT only. */
  boolean importReviewOpen() { return importView.getParent() == this; }

  /** Whether the item view is what the sidebar shows right now. EDT only. */
  boolean itemOpen() { return itemView.getParent() == this; }

  /** Makes a name open the price graph on a click: the arrow behind it, a hand cursor, the tooltip, and the click itself. */
  private void opensGraph(JLabel c, Supplier<ItemView.Target> target) {
    var arrow = new CardBorder.Arrow();
    c.setIcon(arrow);
    c.setHorizontalTextPosition(SwingConstants.LEADING);
    c.setIconTextGap(6);
    hand(c);
    tip(c, ItemView.GRAPH_TIP);
    c.addMouseListener(new MouseAdapter() {
      @Override public void mouseClicked(MouseEvent e) {
        if (!SwingUtilities.isLeftMouseButton(e)) return;
        var t = target.get();
        if (t == null) return;
        light(false); // the view takes the sidebar's place, so the mouse never leaves the name
        openItem.accept(t);
      }
      @Override public void mouseEntered(MouseEvent e) { light(true); }
      @Override public void mouseExited(MouseEvent e) { light(false); }
      private void light(boolean on) { arrow.lit(on); c.repaint(); }
    });
  }

  /** A CARD that a click opens (28 Dec 2026, the maintainer: nothing showed that the offer rows could be clicked): the hand cursor, the
   *  arrow its border draws, and a lighter card while the mouse is over it. {@code parts} are the pieces that take the mouse
   *  themselves (a text area). The target is asked for on the click; null opens nothing. */
  private void opensItem(JPanel card, CardBorder edge, Supplier<ItemView.Target> target, JComponent... parts) {
    MouseAdapter mouse = new MouseAdapter() {
      @Override public void mouseEntered(MouseEvent e) { light(true); }
      @Override public void mouseExited(MouseEvent e) { light(false); }
      @Override public void mouseClicked(MouseEvent e) {
        if (!SwingUtilities.isLeftMouseButton(e)) return;
        var t = target.get();
        if (t == null) return;
        light(false); // the view takes the sidebar's place, so the mouse never leaves the card
        openItem.accept(t);
      }
      private void light(boolean on) {
        var p = EviTheme.palette();
        edge.lit(on);
        card.setBackground(on ? EviTheme.hover(p) : p.card);
        card.repaint();
      }
    };
    List<JComponent> all = new ArrayList<>(Arrays.asList(parts));
    all.add(card);
    for (JComponent c : all) {
      hand(c);
      c.addMouseListener(mouse);
    }
  }

  /** A card as wide as the sidebar whatever its text: left to itself a short one ends where its longest line does. */
  private static JPanel wideCard() {
    return new JPanel() {
      @Override public Dimension getMaximumSize() { return new Dimension(Integer.MAX_VALUE, getPreferredSize().height); }
    };
  }

  /** The row now shown for the offer a warning is about, as the item view's target; null once that offer is gone, also when another
   *  offer of the same item still runs: the warning was not about that one. */
  ItemView.Target rowOf(ActiveOffer o) {
    for (OfferRow r : shownRows) {
      if (r.itemId != o.itemId || r.buying != o.buying || r.price != o.price || !("BUYING".equals(r.state) || "SELLING".equals(r.state))) continue;
      if (o.slot >= 0 && r.slot != o.slot) continue;
      return ItemView.Target.ofOffer(r, null);
    }
    return null;
  }

  /** What the share invitation's two buttons call (the plugin's saveTradeLog / dismissShareInvite); nothing until it sets them. */
  void onShare(Runnable save, Runnable notNow) {
    shareSaveAction = save == null ? () -> { } : save;
    shareNotNowAction = notNow == null ? () -> { } : notNow;
  }

  /** Shows or hides the share invitation ({@link ShareInvite#shown} decides which). Safe from any thread. */
  void shareInvite(boolean show) {
    SwingUtilities.invokeLater(() -> {
      if (shareSection.isVisible() == show) return;
      shareSection.setVisible(show);
      shareSection.revalidate();
      shareSection.repaint();
    });
  }

  /** The journal's health line (a trade record that is full, nearly full or unreadable); null hides it. Any thread. */
  void journalNotice(String message) {
    SwingUtilities.invokeLater(() -> { showNote(message); });
  }

  private void showNote(String message) {
    boolean show = message != null && !message.isEmpty();
    setIfChanged(journalNote, show ? message : "");
    if (journalNote.isVisible() != show) {
      journalNote.setVisible(show);
      journalNote.revalidate();
      journalNote.repaint();
    }
  }

  /** The price-history line: the text to show it, null or empty to hide it. Safe from any thread. */
  void backfillNotice(String message) {
    SwingUtilities.invokeLater(() -> {
      backfillText = message;
      showBackfill();
    });
  }

  /** The bottom line is drawn unless the card itself is carrying the progress: one place at a time, never both. EDT. */
  private void showBackfill() {
    boolean has = backfillText != null && !backfillText.isEmpty();
    boolean show = has && !(shownState != null && shownState.hasProgress());
    setIfChanged(backfillNote, has ? backfillText : "");
    if (backfillNote.isVisible() != show) {
      backfillNote.setVisible(show);
      backfillNote.revalidate();
      backfillNote.repaint();
    }
  }

  /** The profit line's text before the first figure arrives. Safe from any thread. */
  void profitWaiting(String message) { SwingUtilities.invokeLater(() -> setIfChanged(profitLine, message)); }

  void status(String message) {
    SwingUtilities.invokeLater(() -> {
      setIfChanged(status, message);
      var p = EviTheme.palette();
      connectionDot.setBackground(message != null && message.startsWith("Connected") ? p.good : p.warn);
      connectionDot.repaint();
    });
  }

  /** How many items this session has set aside. Zero hides the line and the button entirely.
   *
   *  Worth stating on screen rather than only in the request, because the list is cumulative, it is
   *  fed by four buttons and one automatic path, and until 28 Sept 2026 nothing revealed it: a player
   *  who had skipped their way down to a worthless suggestion had no way to tell that was why, and no
   *  way back short of restarting the client. EDT only. */
  /** One action in the row: a drawn glyph, a one-word caption beneath it, and the whole sentence as
   *  its tooltip. An icon-only row is guessable only after hovering everything once; the caption
   *  costs about ten pixels and removes that. */
  private JButton iconButton(EviIcons.Glyph glyph, String caption, String description, Runnable action) {
    JButton b = new JButton(caption);
    var p = EviTheme.palette();
    b.setIcon(EviIcons.of(glyph, p.buttonText, 16));
    b.setDisabledIcon(EviIcons.of(glyph, p.muted, 16));
    b.setVerticalTextPosition(SwingConstants.BOTTOM);
    b.setHorizontalTextPosition(SwingConstants.CENTER);
    b.setIconTextGap(3);
    smallFont(b);
    b.setFocusPainted(false);
    b.setMargin(new Insets(3, 0, 2, 0));
    tip(b, description);
    b.getAccessibleContext().setAccessibleDescription(description);
    b.addActionListener(e -> action.run());
    role(b, "button");
    b.putClientProperty(GLYPH, glyph);
    return b;
  }

  /** Which of the five row actions apply to what is on screen.
   *
   *  Since board C of the 12 Nov 2026 mock-up (the maintainer's choice) the ones that cannot apply are HIDDEN, and the rest
   *  share the row's width equally: a buy shows Took it, Skip and Block; something held shows Took it, Mine, Gone and
   *  Skip. They keep their order, so a control is always found in the same place relative to the others. Before this
   *  they were dimmed in place. Gone stays visible but dimmed for stock EVI cannot trace to one purchase, because its
   *  tooltip is what points the player to Mine.
   *
   *  With no suggestion at all the whole row is hidden (board D): there is nothing for Took it or Skip to act on.
   *
   *  "Took it" is dimmed rather than shown doing nothing when the suggestion carries no id (the engine gives every
   *  suggestion one, so this should be rare). EDT only. */
  void actions(boolean canAccept, boolean accepted, boolean holding, boolean canForget, boolean buying) {
    SwingUtilities.invokeLater(() -> {
      acceptButton.setEnabled(canAccept);
      acceptButton.setText(accepted ? "Taken" : "Took it");
      tip(acceptButton, !canAccept
        ? text("has-no-record")
        : accepted
          ? "Recorded as taken. Press again to take that back."
          : text("tell-you-acted"));
      personalUseButton.setEnabled(holding);
      tip(personalUseButton, holding
        ? PERSONAL_USE_TIP
        : "Only applies to something you are already holding.");
      // Not just `holding`: this closes one specific purchase, so it needs a buy behind it. Gear the
      // idle-inventory tier offered was never watched being bought and has none.
      notHeldButton.setEnabled(canForget);
      tip(notHeldButton, canForget
        ? GONE_TIP
        : holding
          ? text("cannot-trace-this")
          : "Only applies to something you are already holding.");
      // Block stays buy-only on purpose: when you already own some, EVI keeps reminding you to sell
      // it, because going quiet about stock you hold is how GP gets stuck.
      blockButton.setEnabled(buying);
      tip(blockButton, buying
        ? BLOCK_TIP_HERE
        : text("only-applies-to"));
      personalUseButton.setVisible(holding);
      notHeldButton.setVisible(holding);
      blockButton.setVisible(buying);
      Container row = acceptButton.getParent();
      // No suggestion on screen (neither a buy nor something held): the row has nothing to act on, so it is not drawn.
      if (row != null) { row.setVisible(holding || buying); row.revalidate(); row.repaint(); }
    });
  }

  /** Shows which risk level is chosen. Called with the stored setting at startup, on every change
   *  made in the settings panel, and on a press of one of the buttons. Null means Low, the default.
   *  Safe from any thread. */
  void riskLevel(RiskLevel level) {
    RiskLevel chosen = level == null ? RiskLevel.LOW : level;
    SwingUtilities.invokeLater(() -> paintRisk(chosen));
  }

  /** The level AND the player's "Max share of cash per trade": at High with "No limit" the line under the buttons
   *  says plainly that nothing caps the size of one trade. Called at startup, on a change of either setting and
   *  on a button press. Safe from any thread. */
  void riskLevel(RiskLevel level, MaxTradeShare share) {
    RiskLevel chosen = level == null ? RiskLevel.LOW : level;
    SwingUtilities.invokeLater(() -> {
      shownShare = share;
      paintRisk(chosen);
    });
  }

  /** EDT only. The chosen button gets the palette's TEXT colour as a 1px outline and the others its
   *  RULE colour -- the same neutral pair a section rule and body text already use, so the marking is
   *  quiet and works under both schemes. Everything else (face, font, text colour) is left exactly as
   *  the theme paints every other button, which is what keeps the three equal. */
  void paintRisk(RiskLevel chosen) {
    shownRisk = chosen;
    var p = EviTheme.palette();
    for (JButton b : riskButtons) {
      if (b == null) continue;
      boolean on = b.getClientProperty(RISK) == chosen;
      b.setBorder(new CompoundBorder(
        BorderFactory.createLineBorder(on ? p.text : p.rule, 1),
        BorderFactory.createEmptyBorder(5, 0, 5, 0)));
      named(b, "Risk level " + ((RiskLevel) b.getClientProperty(RISK)).label() + (on ? ", chosen" : ""));
      b.repaint();
    }
    setIfChanged(riskAim, chosen.aim(shownShare));
  }

  /** Personal use and Gone, as the card's buttons explain them when they apply -- and as a holding line's menu items do. */
  static final String PERSONAL_USE_TIP = text("personal-use-tip");
  static final String GONE_TIP = text("gone-tip");

  /** A holding line's menu (8 Oct 2026, the maintainer's approved mock): these two choices, in this order, drawn alike -- neither is
   *  highlighted or made to stand out (the sidebar never nudges a press). */
  static final String LINE_PERSONAL_USE = "Personal use";
  static final String LINE_GONE = "I don't have this anymore";
  /** Added after a holding line's own sentence in its tooltip, so the menu can be found. ASCII. */
  static final String LINE_MENU_HINT = text("line-menu-hint");
  /** The client property a holding line's card carries: the AdviceCard its menu acts on. Package-private for the tests. */
  static final String HOLDING_LINE = "eviHoldingLine";

  /** What a holding line's two menu items call. Any thread. */
  /** What a click on an "Also worth buying" card does: the plugin draws that item as the main card. */
  void onPromote(IntConsumer onPromote) { promote = onPromote == null ? id -> { } : onPromote; }

  void onHoldingLine(Consumer<AdviceCard> personalUse, Consumer<AdviceCard> gone) {
    linePersonalUse = personalUse == null ? c -> { } : personalUse;
    lineGone = gone == null ? c -> { } : gone;
  }

  /** The menu one holding line opens: Personal use, then I don't have this anymore. Two plain items, identical in every
   *  respect but their words and what they do; nothing is preselected. Package-private so a test can open it without a
   *  screen. EDT only. */
  JPopupMenu holdingMenu(AdviceCard c) {
    var menu = new JPopupMenu();
    var personal = new JMenuItem(LINE_PERSONAL_USE);
    tip(personal, PERSONAL_USE_TIP);
    personal.addActionListener(e -> linePersonalUse.accept(c));
    var gone = new JMenuItem(LINE_GONE);
    tip(gone, GONE_TIP);
    gone.addActionListener(e -> lineGone.accept(c));
    menu.add(personal);
    menu.add(gone);
    return menu;
  }

  /** Block's tooltip: per character, undone in this panel. ASCII. */
  static final String BLOCK_TIP_HERE = text("block-tip-here");

  /** What each Unblock button calls with its item id. */
  void onUnblock(IntConsumer action) {
    unblock = action == null ? id -> { } : action;
  }

  /** The built-in engine's Blocked items list for the current character, ascending by id. Empty or null hides the whole section.
   *  Rebuilt only when it changed. Any thread. */
  void blockedItems(List<BlockedRow> rows) {
    SwingUtilities.invokeLater(() -> {
      var sig = new StringBuilder();
      if (rows != null) for (BlockedRow r : rows) sig.append(r.itemId).append('|').append(r.name).append(';');
      if (sig.toString().equals(shownBlocked)) return;
      shownBlocked = sig.toString();
      blockedList.removeAll();
      boolean any = rows != null && !rows.isEmpty();
      blockedHeader.setVisible(any);
      blockedList.setVisible(any);
      if (any) {
        var p = EviTheme.palette();
        for (BlockedRow r : rows) {
          JPanel row = row(6, 0);
          row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 28));
          JLabel name = new JLabel(r.name);
          smallFont(name);
          role(name, "text");
          name.setForeground(p.text);
          tip(name, r.name);
          JButton undo = secondaryButton("Unblock");
          pad(undo, 3, 8, 3, 8);
          undo.setBackground(p.buttonFace);
          undo.setForeground(p.buttonText);
          tip(undo, "Let EVI suggest buying " + r.name + " again on this character.");
          named(undo, "Unblock " + r.name);
          final int id = r.itemId;
          undo.addActionListener(e -> unblock.accept(id));
          row.add(name, BorderLayout.CENTER);
          row.add(undo, BorderLayout.EAST);
          gap(blockedList, 3);
          blockedList.add(row);
        }
      }
      blockedList.revalidate();
      blockedList.repaint();
    });
  }

  /** One plain line under the Blocked items list (a failed Unblock); null or empty hides it. Any thread. */
  void blockedNotice(String message) {
    SwingUtilities.invokeLater(() -> {
      boolean any = message != null && !message.isEmpty();
      setIfChanged(blockedNote, any ? message : "");
      if (blockedNote.isVisible() != any) blockedNote.setVisible(any);
    });
  }

  void skipped(int count) {
    SwingUtilities.invokeLater(() -> {
      boolean any = count > 0;
      // Cleared rather than merely hidden at zero, so nothing stale is left behind a hidden label for
      // a screen reader or a future caller to pick up.
      // No longer "this session": since 6 Oct 2026 a Skip lasts four hours and outlives the session,
      // so the line says what is set aside without claiming when it ends -- the Skip tooltip says that.
      skipCount.setText(!any ? "" : count == 1 ? "1 item set aside" : count + " items set aside");
      skipCount.setVisible(any);
      clearSkipsButton.setVisible(any);
      skipCount.revalidate();
      skipCount.repaint();
    });
  }

  /** The second and third positions, when the player has asked for more than one.
   *
   *  Drawn smaller and plainer than the primary card on purpose. These are not alternatives to it and
   *  not a plan for the whole stack: each was ranked on the cash the ones before it left unspent, and
   *  each passed the same checks, so the order is the order to buy them in. The Skip and Block buttons
   *  sit above this list and act only on the primary, which is why the list is placed below them.
   *
   *  An empty or absent list hides the section completely, so the default of one suggestion leaves the
   *  panel exactly as it was. EDT only. */
  void alsoSuggested(List<Suggestion> extras) { alsoSuggested(extras, false); }

  /** clickable: the main card is a buy, so a click on an extra can swap it in ("I'm taking this one"). Over a holding's
   *  sell the cards stay plain: a buy never displaces a sell reminder. */
  void alsoSuggested(List<Suggestion> extras, boolean clickable) {
    SwingUtilities.invokeLater(() -> {
      var sig = new StringBuilder(clickable ? "c;" : "p;");
      if (extras != null) for (Suggestion s : extras)
        if (s != null) sig.append(s.itemId).append('|').append(s.quantity).append('|')
          .append(s.buyPrice).append('|').append(s.cardBuyPrice()).append('|').append(s.expectedProfit).append(';');
      if (sig.toString().equals(shownAlso)) return;
      shownAlso = sig.toString();

      alsoList.removeAll();
      boolean any = extras != null && !extras.isEmpty();
      alsoHeader.setVisible(any);
      alsoList.setVisible(any);
      if (any) {
        var p = EviTheme.palette();
        int n = 1;
        for (Suggestion s : extras) {
          if (s == null) continue;
          JPanel card = wideCard();
          stack(card);
          left(card);
          role(card, "card");
          card.setBorder(new CompoundBorder(
            new CardBorder(p.muted),
            BorderFactory.createEmptyBorder(6, 8, 6, 8)));
          if (s.reasoning != null && !s.reasoning.isEmpty()) tip(card, s.reasoning);
          if (clickable) {
            final int itemId = s.itemId;
            hand(card);
            card.getAccessibleContext().setAccessibleDescription("Click to make this your main suggestion");
            card.addMouseListener(new MouseAdapter() {
              @Override public void mouseClicked(MouseEvent ev) { if (SwingUtilities.isLeftMouseButton(ev)) promote.accept(itemId); }
            });
          }

          JLabel name = new JLabel((++n) + ". " + (s.name == null ? "" : s.name));
          smallFont(name);
          name.setForeground(p.text);
          left(name);
          card.add(name);

          if (s.quantity > 0 && s.buyPrice > 0) {
            JLabel line = new JLabel(String.format(Locale.US,s.bidLeads()?"Bid for %,d at %,d gp":"Buy %,d at %,d gp", s.quantity, s.cardBuyPrice()));
            smallFont(line);
            line.setForeground(p.muted);
            left(line);
            card.add(line);
          }
          String total = totalCost(s);
          if (total != null) {
            JLabel cost = new JLabel(total);
            smallFont(cost);
            cost.setForeground(p.muted);
            left(cost);
            card.add(cost);
          }
          // As on the main card: the engine's figure is for the quote, so a card that leads with the bid names none.
          if (s.expectedProfit != null && !s.bidLeads()) {
            JLabel profit = new JLabel((s.expectedProfit >= 0 ? "+" : "") + String.format(Locale.US,"%,d", s.expectedProfit));
            smallFont(profit);
            profit.setForeground(s.expectedProfit >= 0 ? p.good : p.bad);
            left(profit);
            card.add(profit);
          }
          // The same verdict the primary card carries. An extra position that nobody checked would be
          // the weakest card on the panel wearing the same clothes as the strongest.
          if (s.verdict != null && s.verdict.label != null && !s.verdict.label.isEmpty()) {
            JLabel v = new JLabel(s.verdict.label.toUpperCase());
            smallFont(v);
            v.setForeground("warn".equals(s.verdict.level) ? p.bad
              : "caution".equals(s.verdict.level) ? p.warn : p.good);
            left(v);
            card.add(v);
          }
          if (clickable) {
            JLabel use = new JLabel("Click to take this one instead");
            smallFont(use);
            use.setForeground(p.muted);
            left(use);
            card.add(use);
          }
          gap(alsoList, 6);
          alsoList.add(card);
          paintTree(card);
        }
      }
      alsoList.revalidate();
      alsoList.repaint();
    });
  }

  /** Advice about offers already placed, as small cards rather than one paragraph.
   *
   *  These used to be concatenated into a single text area with blank lines between them: four full
   *  sentences, each carrying every figure, stacked under Active offers. On a 225px panel that is a
   *  wall. Each is now a coloured edge, the item, a few words and one line of figures -- and the whole
   *  sentence is the tooltip, so nothing is lost, it is just one hover away instead of always there.
   *
   *  A card with no label came from a bridge older than this and is drawn as its sentence, the way it
   *  always was. EDT only. */
  void advice(List<AdviceCard> cards) {
    SwingUtilities.invokeLater(() -> {
      var sig = new StringBuilder();
      if (cards != null) for (AdviceCard c : cards)
        sig.append(c.level).append(c.label).append(c.name).append(c.figures).append(c.message).append(c.detail).append(c.itemId).append(c.buyId)
          .append(c.offer == null ? "" : (c.offer.buying ? "b" : "s") + c.offer.itemId + "@" + c.offer.price).append('|');
      if (sig.toString().equals(shownAdvice)) return;
      shownAdvice = sig.toString();

      adviceList.removeAll();
      if (cards == null || cards.isEmpty()) {
        adviceList.setVisible(false);
        adviceList.revalidate();
        adviceList.repaint();
        return;
      }
      adviceList.setVisible(true);
      var p = EviTheme.palette();
      for (AdviceCard c : cards) {
        if (c == null) continue;
        if (c.label == null || c.label.isEmpty()) {          // older bridge: the sentence, as before
          JTextArea plain = bodyText(c.message == null ? "" : c.message);
          left(plain);
          gap(adviceList, 6);
          adviceList.add(plain);
          continue;
        }
        // Three tones, not two. "warn" is red, "info" is the THEME'S OWN TEXT colour, and anything
        // else is amber. Before 1 Oct 2026 there were only two, so every card that was not a warning
        // drew amber -- and the holdings lines added 30 Sept ("you're holding 1 of an item, so much
        // over cost") therefore looked exactly like "your sell is below
        // break-even". A plain statement of what you own must not wear a warning's colour.
        //
        // The theme's text colour rather than a literal white: that is near-white under RuneLite's
        // scheme and a parchment cream under the Old School one, so it stays right in both. Green is
        // deliberately not an option here -- it already means a FILLED offer in the Active offers
        // list (ColorScheme.PROGRESS_COMPLETE_COLOR) and a positive profit figure.
        Color edge = "warn".equals(c.level) ? p.bad : "info".equals(c.level) ? p.text : p.warn;
        JPanel card = wideCard();
        stack(card);
        left(card);
        role(card, "card");
        boolean opens = c.offer != null && c.buyId == null;
        var cardEdge = new CardBorder(edge, opens);
        card.setBorder(new CompoundBorder(cardEdge,
          BorderFactory.createEmptyBorder(6, 8, 6, 8)));
        // The full sentence, one hover away. It is the same text the scanner shows. A note that comes as a short line AND a
        // detail (8 Oct 2026, the maintainer: crash notes, whose one sentence was too long to read as a single tooltip line) shows its
        // line ON the card, under the figures, and keeps the detail for the tooltip; any other note is exactly as before.
        boolean split = c.detail != null && !c.detail.isEmpty() && c.message != null && !c.message.isEmpty();
        String cardTip = split ? c.detail : c.message;
        tip(card, cardTip);
        // A HOLDING line naming its lot (8 Oct 2026): a click, left or right, opens Personal use / I don't have this anymore
        // for that lot -- the card's two buttons, for stock that is not the card. The line looks exactly as before; only the
        // tooltip says it can be clicked. Not on any other line: an offer, a crash note or a hint is not a position.
        if (c.buyId != null) {
          tip(card, (c.message == null || c.message.isEmpty() ? "" : c.message + " ") + LINE_MENU_HINT);
          card.putClientProperty(HOLDING_LINE, c);
          final JPanel line = card;
          // mouseClicked, not mousePressed: opened on the press, the release could land on the first item and choose it.
          card.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) { if (line.isShowing()) holdingMenu(c).show(line, e.getX(), e.getY()); }
          });
        }

        JLabel name = new JLabel(c.name == null ? "" : c.name);
        smallFont(name);
        name.setForeground(p.text);
        left(name);
        if (opens) name.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, CardBorder.ARROW_ROOM));
        card.add(name);

        JLabel label = new JLabel(c.label.toUpperCase());
        smallFont(label);
        label.setForeground(edge);
        left(label);
        card.add(label);

        if (c.figures != null && !c.figures.isEmpty()) {
          JLabel figures = new JLabel(c.figures);
          smallFont(figures);
          figures.setForeground(p.muted);
          left(figures);
          card.add(figures);
        }
        if (split) {
          // Wrapped, read-only, caret pinned (bodyText); the theme's own text colour, never green. It carries the card's
          // tooltip too: a text area takes the mouse, so without it hovering the line would show nothing.
          JTextArea line = bodyText(c.message);
          line.setForeground(p.text);
          pad(line, 3, 0, 0, 0);
          tip(line, cardTip);
          line.putClientProperty(CARD_LINE, Boolean.TRUE);
          card.add(line);
          if (opens) opensItem(card, cardEdge, () -> rowOf(c.offer), line);
        } else if (opens) opensItem(card, cardEdge, () -> rowOf(c.offer));
        gap(adviceList, 6);
        adviceList.add(card);
      }
      paintTree(adviceList); // the cards are new, so they have no colours of the theme yet
      adviceList.revalidate();
      adviceList.repaint();
    });
  }

  /** Draws a typed no-suggestion state in the card's place; a state with no label is the plain paragraph. Any thread. */
  void emptyState(State st) {
    if (st == null || st.label == null || st.label.isEmpty()) {
      suggestion(st == null ? null : st.body);
      return;
    }
    SwingUtilities.invokeLater(() -> {
      // Rebuilt only when the label, tone or progress changed: the poll re-sends the same state every two seconds.
      String signature = "state|" + st.label + '|' + st.warn + '|' + st.progress + '|' + st.done + '|' + st.total;
      if (!signature.equals(shownCard)) {
        shownCard = signature;
        shownState = st;
        buildState(st);
      }
      setIfChanged(suggestion, st.body == null ? "" : st.body);
      showBackfill();
      suggestionCard.revalidate();
      suggestionCard.repaint();
    });
  }

  private void buildState(State st) {
    var p = EviTheme.palette();
    suggestionCard.removeAll();
    stack(suggestionCard);
    suggestionCard.setBorder(suggestionBorder(cardStripe()));
    JLabel label = new JLabel(st.label);
    smallFont(label);
    role(label, st.warn ? "warn" : "muted");
    label.setForeground(st.warn ? p.warn : p.muted);
    left(label);
    label.putClientProperty(STATE_LABEL, Boolean.TRUE);
    suggestionCard.add(label);
    if (st.hasProgress()) {
      JLabel count = new JLabel(st.progress);
      smallFont(count);
      role(count, "text");
      count.setForeground(p.text);
      left(count);
      gap(suggestionCard, 3);
      suggestionCard.add(count);
      final double share = Math.max(0, Math.min(1, st.done / (double) st.total));
      // Colours are read when it paints, so a theme switch needs nothing from it.
      JComponent bar = new JComponent() {
        @Override protected void paintComponent(Graphics g) {
          var now = EviTheme.palette();
          g.setColor(now.rule);
          g.fillRect(0, 0, getWidth(), getHeight());
          g.setColor(now.accent);
          g.fillRect(0, 0, (int) Math.round(getWidth() * share), getHeight());
        }
      };
      bar.putClientProperty(STATE_BAR, share);
      bar.setPreferredSize(new Dimension(10, 4));
      bar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 4));
      left(bar);
      gap(suggestionCard, 3);
      suggestionCard.add(bar);
    }
    suggestionCard.add(suggestion);
  }

  /** The card's stripe: a state's own (the rule colour, or the warn colour), else the loss warning's, else EVI's accent. */
  private Color cardStripe() {
    var p = EviTheme.palette();
    if (shownState != null) return shownState.warn ? p.warn : p.rule;
    return warned ? p.warn : p.accent;
  }

  void suggestion(String message) {
    SwingUtilities.invokeLater(() -> {
      showProse();
      setIfChanged(suggestion, message == null || message.isEmpty() ? "No suggestion yet." : message);
    });
  }

  /** The suggestion as a card rather than a paragraph.
   *
   *  The sidebar used to state a number and bury whether EVI trusted it. On 28 September 2026 a player
   *  bought a batch of an item expecting the profit the quoted spread implied; it
   *  was worth about a tenth of that, and EVI knew -- it had demoted the pick and said so, in the middle of a
   *  paragraph. The figure was visible and the doubt was not.
   *
   *  So the doubt gets a shape: a coloured edge, a few words of verdict, the headline profit, and the
   *  checks as short lines. `prose` is the reasoning that used to be the whole card; it is still what
   *  gets shown when the bridge sends no verdict, which is how this stays compatible with a bridge
   *  older than it. EDT only. */
  void suggestion(Suggestion s, String prose) {
    SwingUtilities.invokeLater(() -> {
      if (s == null || s.verdict == null || s.verdict.checks == null || s.verdict.checks.isEmpty()) {
        showProse();
        String total = totalCost(s);
        boolean any = prose != null && !prose.isEmpty();
        // A buy drawn as a paragraph still states its total, on its own last line.
        setIfChanged(suggestion, !any ? "No suggestion yet." : total == null ? prose : prose + "\n" + total);
        return;
      }
      // The poll re-sends the same pick every two seconds. Rebuilding the card each time would relayout
      // the sidebar for nothing, the same reason setIfChanged exists for the text areas.
      String signature = cardSignature(s);
      if (signature.equals(shownCard)) return;
      shownCard = signature;
      shownState = null;
      showBackfill();
      buildCard(s);
      suggestionCard.revalidate();
      suggestionCard.repaint();
    });
  }

  /**
   * "Total 1,396,000 gp": what a BUY costs in full, buy price times quantity (the maintainer's decision, 6 Oct 2026,
   * in place of a share of cash). Null -- show nothing -- for a sell or holding, when the quantity or the price is
   * not known (zero or less), and when the product does not fit a long: never a wrapped or guessed figure. long
   * arithmetic throughout (a unit price can pass max cash), and en-US grouping whatever the machine's locale, so
   * a Dutch client prints 1,396,000 and not 1.396.000.
   */
  static String totalCost(Suggestion s) {
    Long total = totalGp(s);
    return total == null ? null : String.format(Locale.US, "Total %,d gp", total);
  }

  /** Buy price times quantity for a BUY, or null under exactly the conditions {@link #totalCost} shows nothing. */
  private static Long totalGp(Suggestion s) {
    if (s == null || !"buy".equals(s.action) || s.quantity <= 0 || s.cardBuyPrice() <= 0) return null;
    try {
      return Math.multiplyExact((long) s.quantity, s.cardBuyPrice());
    } catch (ArithmeticException e) {
      return null;
    }
  }

  /** The card's price line, with its units (board C, 12 Nov 2026): "Buy 1,045 -> sell 1,112 gp each" for a buy, the arrow
   *  being U+2192. Anything else keeps the two figures as they always were, now with "gp each", and claims nothing about
   *  what the first one is. en-US grouping whatever the machine's locale. */
  static String priceLine(Suggestion s) {
    // A patient bid names one price only: what it will sell for is read when it fills, not promised now.
    if (s.bidLeads()) return String.format(Locale.US, "Bid %,d gp each", s.patientBid.price);
    return String.format(Locale.US, "buy".equals(s.action) ? "Buy %,d \u2192 sell %,d gp each" : "%,d \u2192 %,d gp each",
      s.buyPrice, s.sellPrice);
  }

  /** The card's size line: "x 400 . Total cost 418,000 gp" for a buy whose total is known (the dot is U+00B7), "x 400" for
   *  anything else with a quantity, null -- no line -- when the quantity is not known. The total is {@link #totalGp}'s:
   *  never wrapped, never guessed. */
  static String sizeLine(Suggestion s) {
    if (s == null || s.quantity <= 0) return null;
    Long total = totalGp(s);
    return total == null ? String.format(Locale.US, "x %,d", s.quantity)
      : String.format(Locale.US, "x %,d \u00b7 Total cost %,d gp", s.quantity, total);
  }

  private static String cardSignature(Suggestion s) {
    var b = new StringBuilder();
    b.append(s.itemId).append('|').append(s.quantity).append('|').append(s.buyPrice).append('|')
      .append(s.cardBuyPrice()).append('|').append(s.buyNow).append('|')
      .append(s.sellPrice).append('|').append(s.expectedProfit).append('|').append(s.action).append('|')
      .append(s.verdict.level).append('|').append(s.verdict.label);
    for (Suggestion.Check c : s.verdict.checks) b.append('|').append(c.ok).append(c.text);
    return b.toString();
  }

  /** Puts the plain reasoning paragraph back, undoing any card built over it. */
  private void showProse() {
    if (shownCard == null) return;
    shownCard = null;
    shownState = null;
    showBackfill();
    suggestionCard.removeAll();
    suggestionCard.setBorder(cardPadding());
    suggestionCard.add(suggestion, BorderLayout.CENTER);
    suggestionCard.revalidate();
    suggestionCard.repaint();
  }

  private static CompoundBorder cardPadding() {
    return new CompoundBorder(BorderFactory.createEmptyBorder(0, 0, 0, 0),
      BorderFactory.createEmptyBorder(8, 8, 8, 8));
  }

  private void buildCard(Suggestion s) {
    var p = EviTheme.palette();
    Color edge = "clear".equals(s.verdict.level) ? p.good
      : "warn".equals(s.verdict.level) ? p.bad : p.warn;

    suggestionCard.removeAll();
    stack(suggestionCard);
    // The coloured edge IS the verdict at a glance; the words beside it are for when that is not enough.
    suggestionCard.setBorder(new CompoundBorder(
      new CardBorder(edge),
      BorderFactory.createEmptyBorder(8, 8, 8, 8)));

    JPanel head = row(0, 0);
    JLabel what = new JLabel("sell".equals(s.action) ? "SELL" : s.bidLeads() ? PATIENT_BID_HEAD : "BUY");
    smallFont(what);
    what.setForeground(p.muted);
    JLabel verdict = new JLabel(s.verdict.label == null ? "" : s.verdict.label.toUpperCase());
    smallFont(verdict);
    verdict.setForeground(edge);
    head.add(what, BorderLayout.WEST);
    head.add(verdict, BorderLayout.EAST);
    suggestionCard.add(head);

    JLabel name = new JLabel(s.name == null ? "" : s.name);
    boldFont(name);
    name.setForeground(p.text);
    left(name);
    if (s.itemId > 0) opensGraph(name, () -> ItemView.Target.ofSuggestion(s));
    gap(suggestionCard, 3);
    suggestionCard.add(name);

    // No profit figure on a patient bid: the engine's figure is for the quote, and the sell price is not known until it fills.
    if (s.expectedProfit != null && !s.bidLeads()) {
      JLabel profit = new JLabel((s.expectedProfit >= 0 ? "+" : "") + String.format(Locale.US,"%,d", s.expectedProfit));
      boldFont(profit);
      profit.setForeground(s.expectedProfit >= 0 ? p.good : p.bad);
      left(profit);
      gap(suggestionCard, 2);
      suggestionCard.add(profit);
    }

    JLabel prices = new JLabel(priceLine(s));
    smallFont(prices);
    prices.setForeground(p.muted);
    left(prices);
    gap(suggestionCard, 2);
    suggestionCard.add(prices);

    // What the buy costs in full (the maintainer's decision, 6 Oct 2026: the total, always, not a share of cash).
    String total = sizeLine(s);
    if (total != null) {
      JLabel cost = new JLabel(total);
      smallFont(cost);
      cost.setForeground(p.muted);
      left(cost);
      gap(suggestionCard, 2);
      suggestionCard.add(cost);
    }

    gap(suggestionCard, 5);
    if (s.bidLeads()) {
      if (s.patientBid.message != null) {
        JTextArea why = bodyText(s.patientBid.message);
        why.setForeground(p.muted);
        left(why);
        suggestionCard.add(why);
      }
      if (s.patientBid.caution != null) {
        JTextArea may = bodyText("! " + s.patientBid.caution);
        may.setForeground(edge);
        left(may);
        suggestionCard.add(may);
      }
    }
    for (Suggestion.Check c : s.verdict.checks) {
      if (c == null || c.text == null) continue;
      // The bid's own sentence already says the price is above usual; "Consider waiting" is what the bid does.
      if (s.bidLeads() && c.text.endsWith(STRETCH_LINE_END)) continue;
      // A mark as well as a colour: colour alone is not a distinction everyone can see, and these lines
      // carry the reason a pick is or is not trustworthy.
      String mark = Boolean.TRUE.equals(c.ok) ? "✓ " : Boolean.FALSE.equals(c.ok) ? "! " : "· ";
      JTextArea line = bodyText(mark + c.text);
      line.setForeground(Boolean.FALSE.equals(c.ok) ? edge : p.muted);
      left(line);
      suggestionCard.add(line);
    }
    // The other price, one click away: "Buy now at X instead" under a patient bid, "Bid X instead" once that was chosen.
    String other = buyChoiceLink(s);
    if (other != null) {
      JButton choice = new JButton(other);
      smallFont(choice);
      choice.setFocusPainted(false);
      choice.setContentAreaFilled(false);
      choice.setBorderPainted(false);
      pad(choice, 4, 0, 0, 0);
      choice.setHorizontalAlignment(SwingConstants.LEFT);
      left(choice);
      hand(choice);
      role(choice, "accent");
      choice.setForeground(p.accent);
      choice.putClientProperty(BUY_CHOICE, Boolean.TRUE);
      tip(choice, s.buyNow ? BID_INSTEAD_TIP : BUY_NOW_TIP);
      final int itemId = s.itemId;
      final boolean toBuyNow = !s.buyNow;
      choice.addActionListener(e -> buyChoice.accept(itemId, toBuyNow));
      suggestionCard.add(choice);
    }
  }

  /** The client property the patient bid's link carries, so the tests can find it. */
  static final String BUY_CHOICE = "eviBuyChoice";
  static final String BUY_NOW_TIP = text("buy-now-tip");
  static final String BID_INSTEAD_TIP = text("bid-instead-tip");

  /** The card's heading when it leads with a patient bid (the dot is U+00B7). */
  static final String PATIENT_BID_HEAD = "BUY \u00b7 PATIENT BID";
  /** How the engine's stretched-price card line ends (engine/Stretch.line): the line the bid's own sentence replaces. */
  static final String STRETCH_LINE_END = "often falls back. Consider waiting.";

  /** The text of the link under a card that has a patient bid: the OTHER price, the one a click switches to. Null: no link. */
  static String buyChoiceLink(Suggestion s) {
    if (s == null || !s.hasPatientBid()) return null;
    return s.buyNow ? String.format(Locale.US, "Bid %,d instead (its usual price)", s.patientBid.price)
      : String.format(Locale.US, "Buy now at %,d instead", s.buyPrice);
  }

  /** What a click on that link calls: the item, and true for "buy now" / false for "back to the bid". */
  void onBuyChoice(BiConsumer<Integer, Boolean> choose) { buyChoice = choose == null ? (id, now) -> { } : choose; }
  private BiConsumer<Integer, Boolean> buyChoice = (id, now) -> { };

  /** Rewrites a text area only when its text actually differs. The poll re-sends the same text every
   *  two seconds, and rewriting it anyway re-lays-out the sidebar for nothing -- and, before the
   *  caret fix in bodyText, scrolled it too. EDT only. Package-private so the panel test can check it. */
  static boolean setIfChanged(JTextArea area, String text) {
    String next = text == null ? "" : text;
    if (next.equals(area.getText())) return false;
    area.setText(next);
    return true;
  }

  /** An orange stripe and orange text for a sell that would lose GP right now; the usual teal stripe
   *  and light-gray text otherwise. The text colour still changes as well as the stripe: a losing
   *  sale is the one thing here the player must not skim past. */
  void suggestionWarning(boolean loss) {
    warned = loss;
    SwingUtilities.invokeLater(() -> {
      var p = EviTheme.palette();
      suggestion.putClientProperty(ROLE, loss ? "warn" : "text");
      suggestion.setForeground(loss ? p.warn : p.text);
      if (suggestionCard != null) suggestionCard.setBorder(suggestionBorder(cardStripe()));
    });
  }

  /** Repaints every component this panel owns in the chosen scheme (see PanelTheme). Called once at
   *  construction and again whenever the setting changes, so switching schemes never needs the panel
   *  rebuilt or the client restarted. Components are found by the role they were tagged with rather
   *  than by being held in fields: the offer rows and the suggestion card are rebuilt constantly, and
   *  a list of references would go stale every poll. EDT only. */
  void applyTheme(PanelTheme theme) {
    SwingUtilities.invokeLater(() -> {
      EviTheme.use(theme);
      paintTree(this);
      // only one of the two is attached; the other is repainted as well so Back never shows the old colours
      if (mainContent != null) paintTree(mainContent);
      paintTree(itemView);
      itemView.paintRanges();
      paintTree(importView);
      paintTree(expandView);
      expandView.paint();
      paintRisk(shownRisk); // the outline colours belong to the palette, so they are redrawn too
      if (suggestionCard != null) suggestionCard.setBorder(suggestionBorder(cardStripe()));
      revalidate();
      repaint();
    });
  }

  static void paintTree(Component c) {
    if (c instanceof JComponent) {
      var p = EviTheme.palette();
      var jc = (JComponent) c;
      Object role = jc.getClientProperty(ROLE);
      if ("bg".equals(role)) jc.setBackground(p.background);
      else if ("card".equals(role)) jc.setBackground(p.card);
      else if ("accent".equals(role)) jc.setForeground(p.accent);
      else if ("sell".equals(role)) jc.setForeground(ColorScheme.GRAND_EXCHANGE_PRICE);
      else if ("text".equals(role)) jc.setForeground(p.text);
      else if ("muted".equals(role)) jc.setForeground(p.muted);
      else if ("warn".equals(role)) jc.setForeground(p.warn);
      else if ("good".equals(role)) jc.setForeground(p.good);
      else if ("bad".equals(role)) jc.setForeground(p.bad);
      else if ("field".equals(role)) { jc.setBackground(p.card); jc.setForeground(p.text); }
      else if ("button".equals(role) || "primary".equals(role)) {
        jc.setBackground(p.buttonFace);
        jc.setForeground(p.buttonText);
        // A drawn glyph carries its colour inside the Icon, so a theme switch has to rebuild it --
        // repainting the button alone would leave the old colour sitting in the icon.
        Object glyph = jc.getClientProperty(GLYPH);
        if (glyph instanceof EviIcons.Glyph && jc instanceof JButton) {
          ((JButton) jc).setIcon(EviIcons.of((EviIcons.Glyph) glyph, p.buttonText, 16));
          ((JButton) jc).setDisabledIcon(EviIcons.of((EviIcons.Glyph) glyph, p.muted, 16));
        }
        if ("primary".equals(role)) jc.setBorder(new CompoundBorder(
          BorderFactory.createLineBorder(p.accent), BorderFactory.createEmptyBorder(5, 9, 5, 9)));
      }
    }
    if (c instanceof Container) for (Component child : ((Container) c).getComponents()) paintTree(child);
  }

  /** The Active offers row's own border: a 3px accent stripe on the left, then padding. */
  private static Border suggestionBorder(Color accent) {
    return new CompoundBorder(new CardBorder(accent),
      BorderFactory.createEmptyBorder(6, 6, 6, 8));
  }

  void offerHint(String message) {
    SwingUtilities.invokeLater(() -> {
      boolean any = message != null && !message.isEmpty();
      setIfChanged(offerHint, any ? message : "");
      if (offerHint.isVisible() != any) offerHint.setVisible(any);
    });
  }

  /** Replaces the Active offers list with one row per occupied GE slot. Safe from any thread. */
  /** The journal's realised-profit figure, or null when the answer carried none this poll. EDT only. */
  void profit(Profit p) {
    SwingUtilities.invokeLater(() -> {
      if (p == null) {
        profitFigure.setText(" ");
        role(profitFigure, "text");
        profitFigure.setForeground(EviTheme.palette().text);
        setIfChanged(profitLine, "Profit unavailable just now.");
        profitFigure.setToolTipText(null);
        profitLine.setToolTipText(null);
        return;
      }
      // Green up, red down, plain at nothing. Zero is deliberately NOT green: a player who has made
      // exactly nothing has not made a profit, and a green nought says otherwise at a glance. The
      // colour is set through the role so a theme switch repaints it with everything else.
      String tone = p.gp > 0 ? "good" : p.gp < 0 ? "bad" : "text";
      profitFigure.setText((p.gp >= 0 ? "+" : "") + String.format(Locale.US,"%,d", p.gp) + " gp");
      role(profitFigure, tone);
      var pal = EviTheme.palette();
      profitFigure.setForeground("good".equals(tone) ? pal.good : "bad".equals(tone) ? pal.bad : pal.text);
      var text = new StringBuilder();
      text.append(p.since == null ? "(everything EVI has matched" : "(since you reset");
      text.append(", ").append(p.trades).append(p.trades == 1 ? " trade" : " trades");
      if (p.winners + p.losers > 0) text.append(": ").append(p.winners).append(" up, ").append(p.losers).append(" down");
      text.append(")");
      // What the figure is not: a running tally of the cash stack. Said every time, because it is the
      // difference between a total a player can trust and one they quietly stop believing.
      if (p.unmatchedSales > 0 || p.openPositions > 0) {
        text.append("\nNot counted: ");
        if (p.unmatchedSales > 0) text.append(p.unmatchedSales).append(" sale").append(p.unmatchedSales == 1 ? "" : "s").append(" EVI never saw bought");
        if (p.unmatchedSales > 0 && p.openPositions > 0) text.append(", ");
        if (p.openPositions > 0) text.append(p.openPositions).append(" purchase").append(p.openPositions == 1 ? "" : "s").append(" not yet sold");
        text.append(".");
      }
      // The strip stays one line; what the figure covers and what it leaves out is one hover away, on the figure and the line.
      setIfChanged(profitLine, PROFIT_LINE);
      tip(profitFigure, text.toString());
      tip(profitLine, text.toString());
    });
  }

  /** The profit strip's one line while a figure is showing. ASCII. */
  static final String PROFIT_LINE = "Counted from trades EVI saw";
  static final String RESET_TIP = text("reset-tip");

  /** One row whose VISIBLE children share its width equally, in order, with a fixed gap. GridLayout gives a hidden child
   *  its cell anyway, which would leave holes in the action row; this gives it none. */
  @RequiredArgsConstructor
  static final class EqualRow implements LayoutManager {
    private final int gap;


    @Override public void addLayoutComponent(String name, Component c) { }
    @Override public void removeLayoutComponent(Component c) { }

    @Override public Dimension preferredLayoutSize(Container parent) {
      int n = 0, w = 0, h = 0;
      for (Component c : parent.getComponents()) {
        if (!c.isVisible()) continue;
        Dimension d = c.getPreferredSize();
        n++;
        w = Math.max(w, d.width);
        h = Math.max(h, d.height);
      }
      Insets in = parent.getInsets();
      return new Dimension(in.left + in.right + n * w + Math.max(0, n - 1) * gap, in.top + in.bottom + h);
    }

    @Override public Dimension minimumLayoutSize(Container parent) {
      Insets in = parent.getInsets();
      return new Dimension(in.left + in.right, in.top + in.bottom + preferredLayoutSize(parent).height);
    }

    @Override public void layoutContainer(Container parent) {
      int n = 0;
      for (Component c : parent.getComponents()) if (c.isVisible()) n++;
      if (n == 0) return;
      Insets in = parent.getInsets();
      int width = parent.getWidth() - in.left - in.right - (n - 1) * gap;
      int height = parent.getHeight() - in.top - in.bottom;
      int x = in.left, i = 0;
      for (Component c : parent.getComponents()) {
        if (!c.isVisible()) continue;
        // the remainder goes to the first cells one pixel each, so the row always ends flush
        int w = width / n + (i < width % n ? 1 : 0);
        c.setBounds(x, in.top, Math.max(0, w), Math.max(0, height));
        x += w + gap;
        i++;
      }
    }
  }

  /** Immediate feedback on the Reset click; the real figure arrives with the next poll. */
  void profitResetPending() {
    SwingUtilities.invokeLater(() -> {
      // The old figure has to go with the old count -- leaving a green total above "Counting from
      // now..." would show a number that no longer describes anything.
      profitFigure.setText(" ");
      role(profitFigure, "text");
      profitFigure.setForeground(EviTheme.palette().text);
      setIfChanged(profitLine, "Counting from now...");
      profitFigure.setToolTipText(null);
      profitLine.setToolTipText(null);
    });
  }

  void offers(List<OfferRow> rows) {
    List<OfferRow> snapshot = rows == null ? Collections.emptyList() : rows;
    SwingUtilities.invokeLater(() -> renderOffers(snapshot));
  }

  private List<OfferRow> shownRows = Collections.emptyList(); // Swing thread only, as is the next
  private String shownOffers;

  /** EDT only; offers() is the thread-safe entry point. Package-private so the panel test can
   *  render synchronously. */
  void renderOffers(List<OfferRow> rows) {
    shownRows = rows;
    // Rebuilt only when a row changed: every poll sends the same rows again, and a rebuild under the mouse would drop the
    // highlight and lose a click that was half way.
    var sig = new StringBuilder("rows|");
    for (OfferRow r : rows)
      sig.append(r.slot).append(' ').append(r.itemId).append(' ').append(r.price).append(' ').append(r.filled).append('/').append(r.total)
        .append(r.buying).append(r.state).append(r.name).append('|');
    if (sig.toString().equals(shownOffers)) return;
    shownOffers = sig.toString();
    offerList.removeAll();
    if (rows.isEmpty()) {
      offerList.add(bodyText("No offers in the Grand Exchange."));
    } else {
      for (OfferRow row : rows) {
        offerList.add(offerRow(row));
        gap(offerList, 4);
      }
    }
    paintTree(offerList); // the rows are new, so they have no colours of the theme yet
    offerList.revalidate();
    offerList.repaint();
  }

  /** e.g. "BUY  Steel cannonball". */
  static String offerTitle(OfferRow row) {
    return (row.buying ? "BUY  " : "SELL  ") + (row.name == null || row.name.isEmpty() ? "item " + row.itemId : row.name);
  }

  /** e.g. "4,000 / 11,000 at 243 gp - Buying". */
  static String offerDetail(OfferRow row) {
    return String.format(Locale.US,"%,d / %,d at %,d gp - %s", row.filled, row.total, row.price, offerStatus(row));
  }

  /** Short status text for a raw GrandExchangeOfferState name. */
  static String offerStatus(OfferRow row) {
    switch (row.state == null ? "" : row.state) {
      case "BUYING": return "Buying";
      case "SELLING": return "Selling";
      case "BOUGHT": return "Bought, collect";
      case "SOLD": return "Sold, collect";
      case "CANCELLED_BUY":
      case "CANCELLED_SELL": return "Cancelled, collect";
      default: return row.state == null ? "" : row.state;
    }
  }

  /** Left accent: green once finished (ready to collect), red if cancelled, orange while still
   *  trading -- RuneLite's own progress colors, so the state reads without the text. */
  private JPanel offerRow(OfferRow row) {
    String state = row.state == null ? "" : row.state;
    Color accent = state.startsWith("CANCELLED") ? ColorScheme.PROGRESS_ERROR_COLOR
      : ("BOUGHT".equals(state) || "SOLD".equals(state)) ? ColorScheme.PROGRESS_COMPLETE_COLOR
      : ColorScheme.PROGRESS_INPROGRESS_COLOR;
    JPanel card = new JPanel(new BorderLayout());
    left(card);
    role(card, "card");
    boolean opens = row.itemId > 0;
    var edge = new CardBorder(accent, opens);
    card.setBorder(new CompoundBorder(edge, BorderFactory.createEmptyBorder(4, 6, 4, 6)));
    JLabel title = new JLabel(offerTitle(row));
    smallFont(title);
    role(title, row.buying ? "accent" : "sell");
    if (opens) title.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, CardBorder.ARROW_ROOM));
    JLabel detail = new JLabel(offerDetail(row));
    smallFont(detail);
    role(detail, "text");
    card.add(title, BorderLayout.NORTH);
    card.add(detail, BorderLayout.SOUTH);
    int height = card.getPreferredSize().height;
    card.setMaximumSize(new Dimension(Integer.MAX_VALUE, height));
    // A long item name would otherwise force the card wider than the sidebar and get clipped; with
    // no minimum width the labels shrink to fit and Swing ends them with "...".
    card.setMinimumSize(new Dimension(0, height));
    if (opens) {
      tip(card, ItemView.GRAPH_TIP);
      opensItem(card, edge, () -> ItemView.Target.ofOffer(row, null));
    }
    return card;
  }

  /** A thin top rule with breathing room above/below it, used to visually separate the panel's
   *  three sections instead of one unbroken stack of labels. */
  private static JPanel section() {
    JPanel rule = new JPanel();
    holder(rule);
    rule.setBorder(BorderFactory.createCompoundBorder(
      BorderFactory.createEmptyBorder(10, 0, 10, 0),
      BorderFactory.createMatteBorder(1, 0, 0, 0, EviTheme.palette().rule)));
    role(rule, "rule");
    rule.setMaximumSize(new Dimension(Integer.MAX_VALUE, 1));
    return rule;
  }

  private static JLabel sectionHeader(String value) {
    JLabel label = new JLabel(value);
    boldFont(label);
    role(label, "muted");
    left(label);
    pad(label, 0, 0, 4, 0);
    return label;
  }

  /** Every sidebar tooltip goes through here (8 Oct 2026, the maintainer: a crash alert's tooltip was one line wider than the screen).
   *  A tooltip longer than {@link #TIP_PLAIN_MAX} characters is drawn as HTML at a fixed {@link #TIP_WIDTH} px, so Swing wraps
   *  it into a few short lines; a short one stays plain text. The text is escaped, so nothing in it is read as markup. */
  static void tip(JComponent c, String text) { c.setToolTipText(wrapTip(text)); }

  static final int TIP_WIDTH = 300;
  static final int TIP_PLAIN_MAX = 60;
  private static final String TIP_OPEN = "<html><body style='width:" + TIP_WIDTH + "px'>";
  private static final String TIP_CLOSE = "</body></html>";
  /** The client property on an advice card's own line (a split note's short message). Package-private for the tests. */
  static final String CARD_LINE = "eviCardLine";

  /** The tooltip form of {@code text}: unchanged when null, empty or short; otherwise escaped and width-wrapped HTML. */
  static String wrapTip(String text) {
    if (text == null || text.length() <= TIP_PLAIN_MAX) return text;
    var sb = new StringBuilder(text.length() + 48).append(TIP_OPEN);
    for (int i = 0; i < text.length(); i++) {
      char ch = text.charAt(i);
      if (ch == '&') sb.append("&amp;");
      else if (ch == '<') sb.append("&lt;");
      else if (ch == '>') sb.append("&gt;");
      else if (ch == '\n') sb.append("<br>");
      else sb.append(ch);
    }
    return sb.append(TIP_CLOSE).toString();
  }

  /** The text a tooltip shows, with {@link #wrapTip}'s wrapping undone: what the tests compare. */
  static String plainTip(String tip) {
    if (tip == null || !tip.startsWith(TIP_OPEN) || !tip.endsWith(TIP_CLOSE)) return tip;
    return tip.substring(TIP_OPEN.length(), tip.length() - TIP_CLOSE.length())
      .replace("<br>", "\n").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&");
  }

  static JTextArea bodyText(String value) {
    var field = new JTextArea(value);
    // A JTextArea's default caret follows every setText to the end of the new text and then scrolls
    // the sidebar to keep that caret visible. These areas are rewritten on every 2-second poll, and
    // the offer warnings sit at the bottom -- so the sidebar was dragged back down to them every two
    // seconds and could not stay scrolled to the top (reported from the live client). Read-only text
    // has no use for a caret that moves, so it never does.
    ((DefaultCaret) field.getCaret()).setUpdatePolicy(DefaultCaret.NEVER_UPDATE);
    field.setEditable(false);
    field.setLineWrap(true);
    field.setWrapStyleWord(true);
    field.setOpaque(false);
    role(field, "text");
    smallFont(field);
    left(field);
    pad(field, 6, 0, 6, 0);
    return field;
  }

  /** Flat, RuneLite-native button chrome shared by both buttons -- no OS-native gray/beveled look. */
  static JButton flatButton(String text) {
    JButton button = new JButton(text);
    button.setFocusPainted(false);
    smallFont(button);
    role(button, "button");
    pad(button, 6, 10, 6, 10);
    return button;
  }

  private static JButton secondaryButton(String text) { return flatButton(text); }

  static BufferedImage icon() {
    var image = new BufferedImage(24, 24, BufferedImage.TYPE_INT_ARGB);
    Graphics2D g = image.createGraphics();
    try {
      g.setColor(EviTheme.BRAND);
      g.fillRoundRect(2, 2, 20, 20, 6, 6);
      g.setColor(EviTheme.BRAND_DARK);
      g.fillRect(7, 6, 3, 12);
      g.fillRect(10, 6, 7, 3);
      g.fillRect(10, 11, 5, 2);
      g.fillRect(10, 15, 7, 3);
    } finally { g.dispose(); }
    return image;
  }
}
