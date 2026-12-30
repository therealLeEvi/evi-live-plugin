package com.evi.live;

import static com.evi.live.Texts.text;
import static com.evi.live.EviLivePanel.*;
import static com.evi.live.Ui.*;

import com.evi.live.journal.HistoryImport.*;
import com.evi.live.journal.HistoryImport;
import java.awt.*;
import java.awt.event.*;
import java.time.ZoneId;
import java.util.*;
import javax.swing.*;
import javax.swing.border.CompoundBorder;
import net.runelite.client.ui.FontManager;
import java.util.List;

/**
 * The history import's screens (the 2 Dec 2026 mock-up, all four boards chosen by the maintainer). Two parts:
 * <ul>
 *   <li>{@link #card}, one card in the normal sidebar under the profit strip: a file was FOUND, a file was IMPORTED, or a file
 *       EVI CANNOT USE -- and {@link #heldLines}, one quiet line per file import the character holds, with the way to take it
 *       back out;</li>
 *   <li>this panel itself, the REVIEW screen, which takes the sidebar's place as the item view does: how EVI read the
 *       columns, what would be imported, what is left out and why. Import stays disabled until the player ticks that the
 *       profit is after tax.</li>
 * </ul>
 * It only draws and reports presses; every sentence about a file's content comes from {@link HistoryImport}. Swing thread only.
 */
final class ImportView extends JPanel {
  /** What the buttons and links call. */
  interface Actions {
    void review(Review r);
    /** "Not now" / "Hide": do not show this file again until it changes. */
    void hide(String key);
    void doImport(Review r, boolean unnamedToo);
    void takeOut(String source);
    /** "OK" on the imported card. */
    void acknowledge();
    /** Back / Cancel on the review screen. */
    void back();
    /** "Copy folder location" on the waiting card. */
    void copyFolder();
  }

  static final String FOUND_HEAD = "TRADE HISTORY FOUND";
  static final String DONE_HEAD = "HISTORY IMPORTED";
  static final String PROBLEM_HEAD = "COULD NOT READ THIS FILE";
  static final String NOTHING_HEAD = "NOTHING TO IMPORT";
  static final String WAITING_HEAD = "IMPORT TRADE HISTORY";
  static final String WAITING_TITLE = "Waiting for your file";
  static final String WAITING_LINE = text("waiting-line");
  static final String COPY = "Copy folder location";
  static final String COPIED = text("copied");
  static final String NOT_COPIED = "EVI could not reach the clipboard. The folder is ";
  static final String N_NOTE = "eviImportNote";
  static final String COLUMNS_HEAD = "HOW EVI READ THE COLUMNS";
  static final String TAKE_HEAD = "WHAT WOULD BE IMPORTED";
  static final String REVIEW = "Review this file";
  static final String NOT_NOW = "Not now";
  static final String HIDE = "Hide";
  static final String TAKE_OUT = "Take this import back out";
  static final String IMPORTING = "Importing...";
  /** Component names, for the tests. */
  static final String N_HEAD = "eviImportHead", N_TITLE = "eviImportTitle", N_LINE = "eviImportLine", N_BUTTON = "eviImportButton",
    N_LINK = "eviImportLink", N_HELD = "eviImportHeld";

  final JPanel card = column();
  final JPanel heldLines = column();
  private Actions actions = new Actions() {
    @Override public void review(Review r) { }
    @Override public void hide(String key) { }
    @Override public void doImport(Review r, boolean unnamedToo) { }
    @Override public void takeOut(String source) { }
    @Override public void acknowledge() { }
    @Override public void back() { }
    @Override public void copyFolder() { }
  };

  // the review screen
  private final JLabel fileName = new JLabel(" ");
  private final JPanel columns = column();
  final JTextArea headline = bodyText("");
  final JTextArea span = bodyText(""), leftOut = bodyText(""), firstRow = bodyText("");
  final JCheckBox taxBox = new JCheckBox(), mineBox = new JCheckBox();
  /** What each box confirms, beside it: a text area, because a check box cannot wrap its own text at sidebar width. */
  final JTextArea taxLabel = bodyText(""), mineLabel = bodyText("");
  private final JPanel mineRow = new JPanel(new BorderLayout(4, 0));
  final JButton importButton = flatButton("Import");
  final JTextArea note = bodyText("");
  private Review shown;
  private ZoneId zone = ZoneId.systemDefault();

  ImportView() {
    setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
    role(this, "bg");
    setBorder(BorderFactory.createEmptyBorder(12, 10, 12, 10));
    card.setVisible(false);
    heldLines.setVisible(false);

    JPanel top = row(6, 0);
    top.add(link("‹ Back", () -> actions.back()), BorderLayout.WEST);
    boldFont(fileName);
    fileName.setHorizontalAlignment(JLabel.RIGHT);
    fileName.setMinimumSize(new Dimension(0, 0));
    role(fileName, "text");
    top.add(fileName, BorderLayout.CENTER);
    fullWidth(top);
    add(top);
    add(Box.createVerticalStrut(8));

    JPanel how = box();
    how.add(head(COLUMNS_HEAD, "muted"));
    how.add(columns);
    add(how);
    add(Box.createVerticalStrut(8));

    JPanel what = box();
    what.add(head(TAKE_HEAD, "muted"));
    boldFont(headline);
    pad(headline, 0, 0, 0, 0);
    what.add(headline);
    for (JTextArea t : new JTextArea[]{span, leftOut, firstRow}) {
      pad(t, 3, 0, 0, 0);
      what.add(t);
    }
    role(leftOut, "muted");
    role(firstRow, "muted");
    add(what);
    add(Box.createVerticalStrut(8));

    JCheckBox[] boxes = {taxBox, mineBox};
    JTextArea[] labels = {taxLabel, mineLabel};
    for (int i = 0; i < boxes.length; i++) {
      final JCheckBox b = boxes[i];
      b.setOpaque(false);
      b.setFocusPainted(false);
      b.addActionListener(e -> refresh());
      JTextArea l = labels[i];
      pad(l, 3, 0, 3, 0);
      hand(l);
      l.addMouseListener(new MouseAdapter() {
        @Override public void mouseClicked(MouseEvent e) { b.doClick(); }
      });
      JPanel row = i == 0 ? new JPanel(new BorderLayout(4, 0)) : mineRow;
      holder(row);
      JPanel holder = new JPanel(new BorderLayout());
      holder.setOpaque(false);
      holder.add(b, BorderLayout.NORTH);
      row.add(holder, BorderLayout.WEST);
      row.add(l, BorderLayout.CENTER);
      add(row);
    }
    add(Box.createVerticalStrut(6));

    JPanel buttons = row(6, 0);
    role(importButton, "primary");
    importButton.addActionListener(e -> {
      if (shown == null || !importButton.isEnabled()) return;
      importButton.setEnabled(false);
      importButton.setText(IMPORTING);
      actions.doImport(shown, mineBox.isVisible() && mineBox.isSelected());
    });
    buttons.add(importButton, BorderLayout.CENTER);
    JButton cancel = flatButton("Cancel");
    cancel.addActionListener(e -> actions.back());
    buttons.add(cancel, BorderLayout.EAST);
    fullWidth(buttons);
    add(buttons);
    role(note, "warn");
    note.setVisible(false);
    add(note);
  }

  void actions(Actions a) { if (a != null) actions = a; }

  void zone(ZoneId z) { if (z != null) zone = z; }

  // ------------------------------------------------------------------------------------------------ the review screen

  /** Fills the review screen for {@code r}: both boxes unticked, Import disabled. */
  void review(Review r) {
    shown = r;
    fileName.setText(r.fileName);
    columns.removeAll();
    for (String[] c : r.columns) {
      JPanel row = row(6, 0);
      JLabel what = small(new JLabel(c[0]), "muted"), heading = small(new JLabel(c[1]), "text");
      heading.setHorizontalAlignment(JLabel.RIGHT);
      heading.setMinimumSize(new Dimension(0, 0));
      row.add(what, BorderLayout.WEST);
      row.add(heading, BorderLayout.CENTER);
      fullWidth(row);
      columns.add(row);
    }
    taxBox.setSelected(false);
    taxLabel.setText(r.taxBox());
    named(taxBox, r.taxBox());
    mineBox.setSelected(false);
    String mine = r.mineBox();
    mineBox.setVisible(mine != null);
    mineRow.setVisible(mine != null);
    mineLabel.setText(mine == null ? "" : mine);
    named(mineBox, mine == null ? "" : mine);
    note(null);
    refresh();
    paintTree(this);
    revalidate();
    repaint();
  }

  Review reviewed() { return shown; }

  /** A sentence under the buttons (an import that was refused); null hides it. Import can be pressed again. */
  void note(String message) {
    boolean show = message != null && !message.isEmpty();
    note.setText(show ? message : "");
    note.setVisible(show);
    if (shown != null) refresh();
  }

  /** What the boxes change: the count, the lines, and whether Import can be pressed. */
  private void refresh() {
    Review r = shown;
    if (r == null) return;
    boolean all = mineBox.isVisible() && mineBox.isSelected();
    int k = r.take(all).size();
    headline.setText(r.headline(all));
    line(span, r.span(all, zone));
    String left = r.leftOut(all);
    line(leftOut, left == null ? null : "Left out: " + left);
    line(firstRow, r.firstRow(all));
    importButton.setText("Import " + String.format(Locale.US, "%,d", k) + (k == 1 ? " trade" : " trades"));
    importButton.setEnabled(taxBox.isSelected() && k > 0);
    revalidate();
    repaint();
  }

  private static void line(JTextArea t, String s) {
    t.setText(s == null ? "" : s);
    t.setVisible(s != null);
  }

  // ---------------------------------------------------------------------------------------------------------- the card

  /** "1,291 rows in your import folder. Nothing has been imported yet." */
  static String foundLine(Review r) {
    String rows = String.format(Locale.US, "%,d", r.rows) + (r.rows == 1 ? " row" : " rows") + " in your import folder. ";
    int fresh = r.named.size() + r.unnamed.size();
    return rows + (r.alreadyHeld > 0
      ? String.format(Locale.US, "%,d", fresh) + (fresh == 1 ? " trade is" : " trades are") + " new since the last import."
      : "Nothing has been imported yet.");
  }

  /** A file with something new for this character: Review, or Not now. */
  void found(Review r, String hideKey) {
    start(FOUND_HEAD, "accent", r.fileName);
    card.add(area(foundLine(r), "text"));
    JButton b = flatButton(REVIEW);
    b.setName(N_BUTTON);
    left(b);
    fullWidth(b);
    b.addActionListener(e -> actions.review(r));
    card.add(b);
    gap(card, 4);
    card.add(links(link(NOT_NOW, () -> actions.hide(hideKey))));
    finish();
  }

  /**
   * The setting is on and there is no file yet: where it goes, and the folder's location to copy. {@code note} is what the
   * last press of the copy link came to (null before any).
   */
  void waiting(String hideKey, String note) {
    start(WAITING_HEAD, "accent", WAITING_TITLE);
    card.add(area(WAITING_LINE, "text"));
    if (note != null) {
      JTextArea n = area(note, "muted");
      n.setName(N_NOTE);
      card.add(n);
    }
    card.add(links(link(COPY, () -> actions.copyFolder()), link(HIDE, () -> actions.hide(hideKey))));
    finish();
  }

  /** A file EVI cannot use: why, what it found, what it understands, and Hide. */
  void problem(String head, String file, String sentence, List<String> headings, String understood, String hideKey) {
    start(head, "warn", file);
    card.add(area(sentence, "text"));
    if (headings != null && !headings.isEmpty()) card.add(area("Headings it found: " + String.join(", ", headings), "muted"));
    if (understood != null) card.add(area(understood, "muted"));
    card.add(links(link(HIDE, () -> actions.hide(hideKey))));
    finish();
  }

  /** After an import: what was taken, what it is used for, what was left out, OK and the way back. */
  void done(Result res) {
    start(DONE_HEAD, "good", res.headline());
    card.add(area(HistoryImport.USED, "text"));
    if (res.leftOut != null) card.add(area("Not imported: " + res.leftOut, "muted"));
    card.add(links(link("OK", () -> actions.acknowledge()), link(TAKE_OUT, () -> actions.takeOut(res.source))));
    finish();
  }

  /** No card. */
  void clearCard() {
    if (!card.isVisible() && card.getComponentCount() == 0) return;
    card.removeAll();
    card.setVisible(false);
    card.revalidate();
    card.repaint();
  }

  /** One quiet line per file import this character holds, each with its way back out; none hides the block. */
  void held(List<Held> held) {
    heldLines.removeAll();
    if (held != null) for (Held h : held) {
      JPanel row = row(6, 0);
      JLabel l = small(new JLabel("Imported: " + String.format(Locale.US, "%,d", h.count) + (h.count == 1 ? " trade (" : " trades (") + h.label + ")"), "muted");
      l.setName(N_HELD);
      l.setMinimumSize(new Dimension(0, 0));
      row.add(l, BorderLayout.CENTER);
      JButton out = link("Take out", () -> actions.takeOut(h.source));
      tip(out, text("removes-these-imported"));
      row.add(out, BorderLayout.EAST);
      fullWidth(row);
      heldLines.add(row);
    }
    heldLines.setVisible(heldLines.getComponentCount() > 0);
    paintTree(heldLines);
    heldLines.revalidate();
    heldLines.repaint();
  }

  private void start(String head, String role, String title) {
    card.removeAll();
    card.setOpaque(true);
    role(card, "card");
    card.setBorder(new CompoundBorder(new CardBorder(null), BorderFactory.createEmptyBorder(14, 8, 6, 8)));
    JLabel h = head(head, role);
    h.setName(N_HEAD);
    card.add(h);
    JTextArea t = area(title, "text");
    t.setName(N_TITLE);
    boldFont(t);
    card.add(t);
  }

  private void finish() {
    card.setVisible(true);
    paintTree(card);
    card.revalidate();
    card.repaint();
  }

  // ------------------------------------------------------------------------------------------------------- the pieces

  private static JPanel box() {
    JPanel p = column();
    p.setOpaque(true);
    role(p, "card");
    p.setBorder(new CompoundBorder(new CardBorder(null), BorderFactory.createEmptyBorder(6, 8, 6, 8)));
    return p;
  }

  private static JLabel head(String text, String role) {
    JLabel l = small(new JLabel(text), role);
    left(l);
    pad(l, 0, 0, 3, 0);
    return l;
  }

  private static JTextArea area(String value, String role) {
    JTextArea t = bodyText(value);
    t.setName(N_LINE);
    pad(t, 2, 0, 3, 0);
    role(t, role);
    return t;
  }

  /** A link, not a button: the same weight as the text beside it. */
  static JButton link(String text, Runnable action) {
    JButton b = new JButton(text);
    b.setName(N_LINK);
    smallFont(b);
    b.setFocusPainted(false);
    b.setContentAreaFilled(false);
    b.setBorderPainted(false);
    pad(b, 2, 0, 2, 0);
    hand(b);
    role(b, "accent");
    b.addActionListener(e -> action.run());
    return b;
  }

  private static JComponent links(JButton... links) {
    JPanel row = new JPanel();
    row.setLayout(new BoxLayout(row, BoxLayout.X_AXIS));
    holder(row);
    for (int i = 0; i < links.length; i++) {
      if (i > 0) row.add(Box.createHorizontalStrut(12));
      row.add(links[i]);
    }
    return row;
  }
}
