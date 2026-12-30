package com.evi.live;

import com.evi.live.journal.CsvImport;
import com.evi.live.journal.HistoryImport;
import com.evi.live.journal.HistoryImportTest;
import com.evi.live.journal.PluginJournal;
import java.awt.Component;
import java.awt.Container;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import javax.swing.AbstractButton;
import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import javax.swing.text.JTextComponent;
import net.runelite.client.util.Filepath;

/**
 * The history import in the sidebar (2 Dec 2026): the real panel, the real journal on a temporary folder, and the presses a
 * player makes -- found, review, the after-tax box, import, OK, take out, Not now, a file EVI cannot read. Every trade is made
 * up. Run by the {@code historyImportTest} task.
 */
public final class EviLiveHistoryImportTest {
  private EviLiveHistoryImportTest() {}

  static int checks;

  static void check(boolean ok, String message) {
    checks++;
    if (!ok) throw new AssertionError(message);
  }

  static void same(Object got, Object want, String what) {
    check(java.util.Objects.equals(got, want), what + ": expected <" + want + "> but got <" + got + ">");
  }

  /** The host the plugin would be: every answer a field the test sets. */
  static final class Host implements HistoryImportFlow.Host {
    volatile boolean enabled;
    volatile PluginJournal journal;
    volatile String account = HistoryImportTest.A, name = "Test Name";
    volatile List<CsvImport.Named> items = HistoryImportTest.ITEMS;
    volatile String hidden;
    volatile String copied;
    volatile boolean copyWorks = true;
    final AtomicLong clock = new AtomicLong(HistoryImportTest.NOW);

    @Override public boolean enabled() { return enabled; }
    @Override public PluginJournal journal() { return journal; }
    @Override public String account() { return account; }
    @Override public String characterName() { return name; }
    @Override public List<CsvImport.Named> items() { return items; }
    @Override public String readHidden() { return hidden; }
    @Override public void writeHidden(String value) { hidden = value; }
    @Override public long now() { return clock.get(); }
    @Override public boolean copy(String text) { if (copyWorks) copied = text; return copyWorks; }
  }

  @SuppressWarnings("unchecked")
  static EviLivePanel panel() throws Exception {
    Constructor<?> best = null;
    for (Constructor<?> c : EviLivePanel.class.getDeclaredConstructors())
      if (best == null || c.getParameterCount() < best.getParameterCount()) best = c;
    Object[] a = new Object[best.getParameterCount()];
    Class<?>[] types = best.getParameterTypes();
    for (int i = 0; i < a.length; i++) {
      if (types[i] == Consumer.class) a[i] = (Consumer<String>) x -> { };
      else if (types[i] == Runnable.class) a[i] = (Runnable) () -> { };
      else throw new AssertionError("the panel's smallest constructor takes something this test cannot build: " + types[i]);
    }
    best.setAccessible(true);
    final Constructor<?> ctor = best;
    AtomicReference<EviLivePanel> out = new AtomicReference<>();
    AtomicReference<Exception> failed = new AtomicReference<>();
    SwingUtilities.invokeAndWait(() -> {
      try { out.set((EviLivePanel) ctor.newInstance(a)); } catch (Exception e) { failed.set(e); }
    });
    if (failed.get() != null) throw failed.get();
    return out.get();
  }

  static void named(Component c, String name, List<JComponent> out) {
    if (c instanceof JComponent && name.equals(c.getName()) && c.isVisible()) out.add((JComponent) c);
    if (c instanceof Container) for (Component k : ((Container) c).getComponents()) named(k, name, out);
  }

  static List<JComponent> named(Component root, String name) {
    List<JComponent> out = new ArrayList<>();
    named(root, name, out);
    return out;
  }

  static String text(JComponent c) {
    return c instanceof JTextComponent ? ((JTextComponent) c).getText() : c instanceof AbstractButton ? ((AbstractButton) c).getText()
      : c instanceof javax.swing.JLabel ? ((javax.swing.JLabel) c).getText() : null;
  }

  /** The text of the first visible component of that name, or null when there is none. */
  static String first(Component root, String name) {
    List<JComponent> all = named(root, name);
    return all.isEmpty() ? null : text(all.get(0));
  }

  static AbstractButton link(Component root, String label) {
    for (JComponent c : named(root, ImportView.N_LINK)) if (label.equals(text(c))) return (AbstractButton) c;
    return null;
  }

  /** The journal's queue, then the Swing queue, a few times over: a press can queue a scan that queues a redraw. */
  static void settle(Host h) throws Exception {
    for (int i = 0; i < 4; i++) {
      check(h.journal.awaitIdle(30000), "the journal did not settle");
      SwingUtilities.invokeAndWait(() -> { });
    }
  }

  static void later(Host h, HistoryImportFlow flow) throws Exception {
    h.clock.addAndGet(HistoryImportFlow.SCAN_EVERY_MS + 1);
    flow.tick();
    settle(h);
  }

  static void click(AbstractButton b) throws Exception {
    check(b != null, "the control to press is not on screen");
    SwingUtilities.invokeAndWait(b::doClick);
  }

  /** Setting on, nothing in the folder, nothing imported: the waiting card, its copy link, Hide, and when it steps aside. */
  static void waiting() throws Exception {
    Filepath root = HistoryImportTest.tempRoot();
    Host h = new Host();
    h.journal = HistoryImportTest.journal(root, h.clock);
    EviLivePanel p = panel();
    HistoryImportFlow flow = new HistoryImportFlow(p, h);
    SwingUtilities.invokeAndWait(() -> p.importView.actions(flow));
    ImportView v = p.importView;
    later(h, flow);
    check(!v.card.isVisible(), "setting off and an empty folder: no card");
    h.enabled = true;
    later(h, flow);
    check(v.card.isVisible(), "setting on and nothing in the folder: a card");
    same(first(v.card, ImportView.N_HEAD), ImportView.WAITING_HEAD, "it is the waiting card");
    same(first(v.card, ImportView.N_LINE), ImportView.WAITING_LINE, "it says where the file goes");
    check(named(v.card, ImportView.N_NOTE).isEmpty() && h.copied == null, "nothing is copied, and nothing is claimed, before the press");
    String where = h.journal.importFolderLocation();
    check(where.endsWith(PluginJournal.IMPORT_DIR), "the location is the import folder");
    click(link(v.card, ImportView.COPY));
    same(h.copied, where, "the link copies the import folder's location");
    same(first(v.card, ImportView.N_NOTE), ImportView.COPIED, "and says what to do with it");
    later(h, flow);
    same(first(v.card, ImportView.N_NOTE), ImportView.COPIED, "the next look at the folder keeps that sentence");
    h.copyWorks = false;
    h.copied = null;
    click(link(v.card, ImportView.COPY));
    same(first(v.card, ImportView.N_NOTE), ImportView.NOT_COPIED + where, "a clipboard that cannot be reached: the location is shown instead, nothing claimed");
    // Hide puts it away for this character, and only this card
    click(link(v.card, ImportView.HIDE));
    check(!v.card.isVisible(), "Hide puts the waiting card away");
    later(h, flow);
    check(!v.card.isVisible(), "and it stays away");
    same(h.hidden, HistoryImportFlow.hideKey(HistoryImportTest.A, HistoryImportFlow.WAITING), "remembered for this character");
    h.hidden = null;
    later(h, flow);
    same(first(v.card, ImportView.N_HEAD), ImportView.WAITING_HEAD, "not hidden: it is back");
    // a file arriving takes its place; an import held means it never returns
    HistoryImportTest.put(root, "flips.csv", HistoryImportTest.FLIPS);
    later(h, flow);
    same(first(v.card, ImportView.N_HEAD), ImportView.FOUND_HEAD, "a file in the folder replaces the waiting card");
    click((AbstractButton) named(v.card, ImportView.N_BUTTON).get(0));
    click(v.taxBox);
    click(v.importButton);
    settle(h);
    click(link(v.card, "OK"));
    root.joinSegment(PluginJournal.IMPORT_DIR).joinSegment("flips.csv").deleteIfExists();
    later(h, flow);
    check(v.heldLines.isVisible(), "the import is held");
    check(!v.card.isVisible(), "with an import held and the folder empty again there is no waiting card");
    h.journal.shutdown();
  }

  public static void main(String[] args) throws Exception {
    waiting();
    Filepath root = HistoryImportTest.tempRoot();
    Host h = new Host();
    h.journal = HistoryImportTest.journal(root, h.clock);
    EviLivePanel p = panel();
    HistoryImportFlow flow = new HistoryImportFlow(p, h);
    SwingUtilities.invokeAndWait(() -> p.importView.actions(flow));
    ImportView v = p.importView;
    v.zone(java.time.ZoneOffset.UTC);
    HistoryImportTest.put(root, "flips.csv", HistoryImportTest.FLIPS);

    // off: nothing
    later(h, flow);
    check(!v.card.isVisible() && !v.heldLines.isVisible(), "with the setting off there is no card and no line");
    check(v.card.getParent() != null && v.heldLines.getParent() != null, "the card and the lines are part of the sidebar");

    // on: the file is found
    h.enabled = true;
    later(h, flow);
    check(v.card.isVisible(), "with the setting on the file is found");
    same(first(v.card, ImportView.N_HEAD), ImportView.FOUND_HEAD, "the card's head");
    same(first(v.card, ImportView.N_TITLE), "flips.csv", "the file's name");
    same(first(v.card, ImportView.N_LINE), "9 rows in your import folder. Nothing has been imported yet.", "the found line");
    check(!p.importReviewOpen(), "nothing is reviewed until asked");

    // review
    click((AbstractButton) named(v.card, ImportView.N_BUTTON).get(0));
    check(p.importReviewOpen(), "Review opens the review screen in the sidebar's place");
    same(v.headline.getText(), "3 finished trades for Test Name", "the review's headline");
    same(v.span.getText(), "1 Oct 2026 to 6 Oct 2026 · 3 items", "the span");
    check(v.leftOut.getText().startsWith("Left out: 2 rows of another character, 1 unfinished"), "what is left out: " + v.leftOut.getText());
    same(v.firstRow.getText(), "First row: Blood rune x 2,000, profit 1,720", "the first row");
    same(v.taxLabel.getText(), "The Profit column is after GE tax", "the after-tax box");
    check(!v.mineBox.isVisible() && !v.mineLabel.isShowing(), "no second box for a file that names its character");
    same(v.importButton.getText(), "Import 3 trades", "the button says how many");
    check(!v.importButton.isEnabled(), "Import cannot be pressed before the box is ticked");
    SwingUtilities.invokeAndWait(v.importButton::doClick);
    settle(h);
    check(p.importReviewOpen() && named(v.card, ImportView.N_HEAD).size() == 1 && ImportView.FOUND_HEAD.equals(first(v.card, ImportView.N_HEAD)),
      "pressing the disabled button imports nothing");
    // the item view and the review never share the sidebar
    SwingUtilities.invokeAndWait(() -> p.showItemNow(new ItemView.Target(565, "Blood rune", "x", "Your bid", 400, null, 0, null)));
    check(p.itemOpen() && !p.importReviewOpen(), "opening a graph replaces the review");
    SwingUtilities.invokeAndWait(p::closeItem);
    check(!p.itemOpen() && !p.importReviewOpen() && v.card.isShowing() == p.isShowing(), "Back returns to the normal sidebar");
    click((AbstractButton) named(v.card, ImportView.N_BUTTON).get(0));
    click(v.taxBox);
    check(v.importButton.isEnabled(), "ticking the box enables Import");
    click(v.taxBox);
    check(!v.importButton.isEnabled(), "unticking disables it again");
    click(v.taxBox);

    // import
    click(v.importButton);
    settle(h);
    check(!p.importReviewOpen(), "after the import the normal sidebar is back");
    same(first(v.card, ImportView.N_HEAD), ImportView.DONE_HEAD, "the imported card");
    same(first(v.card, ImportView.N_TITLE), "3 trades from flips.csv", "what was taken");
    same(first(v.card, ImportView.N_LINE), HistoryImport.USED, "what it is used for, and that it is not profit");
    check(text(named(v.card, ImportView.N_LINE).get(1)).startsWith("Not imported: 2 rows of another character"), "what was not imported");
    check(v.heldLines.isVisible() && "Imported: 3 trades (flips.csv)".equals(text(named(v.heldLines, ImportView.N_HELD).get(0))), "the import is listed with its way out");
    later(h, flow);
    same(first(v.card, ImportView.N_HEAD), ImportView.DONE_HEAD, "the imported card stays until OK");
    click(link(v.card, "OK"));
    settle(h);
    check(!v.card.isVisible(), "after OK a file that adds nothing draws no card");
    check(v.heldLines.isVisible(), "the import stays listed");

    // take it back out
    click(link(v.heldLines, "Take out"));
    settle(h);
    later(h, flow);
    check(!v.heldLines.isVisible(), "after the take-back no import is listed");
    same(first(v.card, ImportView.N_HEAD), ImportView.FOUND_HEAD, "and the file is found again, as new");

    // import again, then take out from the imported card itself
    click((AbstractButton) named(v.card, ImportView.N_BUTTON).get(0));
    click(v.taxBox);
    click(v.importButton);
    settle(h);
    click(link(v.card, ImportView.TAKE_OUT));
    settle(h);
    later(h, flow);
    check(!v.heldLines.isVisible() && ImportView.FOUND_HEAD.equals(first(v.card, ImportView.N_HEAD)), "the imported card's own link takes the import out");

    // Not now: gone until the file changes
    click(link(v.card, ImportView.NOT_NOW));
    settle(h);
    check(!v.card.isVisible(), "Not now hides the card");
    check(h.hidden != null && h.hidden.startsWith("aaaaaaaa|flips.csv|"), "and remembers the file as it was: " + h.hidden);
    later(h, flow);
    check(!v.card.isVisible(), "it stays hidden while the file is unchanged");
    HistoryImportTest.put(root, "flips.csv", HistoryImportTest.FLIPS + "2026-10-09T10:00:00Z,2026-10-09T12:00:00Z,Test Name,Death rune,FINISHED,3,3,200,210,0,24,8\n");
    later(h, flow);
    check(v.card.isVisible() && "10 rows in your import folder. Nothing has been imported yet.".equals(first(v.card, ImportView.N_LINE)),
      "a changed file is shown again");

    // a review made before the file changed is refused, on the review screen
    HistoryImport.Review stale = v.reviewed();
    SwingUtilities.invokeAndWait(() -> flow.review(stale));
    click(v.taxBox);
    click(v.importButton);
    settle(h);
    check(p.importReviewOpen() && v.note.isVisible() && HistoryImport.CHANGED.equals(v.note.getText()), "a stale review is refused where the player is looking: " + v.note.getText());
    check(v.importButton.isEnabled(), "and Import can be pressed again after going back");
    SwingUtilities.invokeAndWait(flow::back);
    check(!p.importReviewOpen(), "Back closes the review");

    // rows naming no character: the second box
    click(link(v.card, ImportView.NOT_NOW));
    HistoryImportTest.put(root, "mine.csv", HistoryImportTest.NO_ACCOUNT);
    later(h, flow);
    same(first(v.card, ImportView.N_TITLE), "mine.csv", "the next file with something new is shown");
    click((AbstractButton) named(v.card, ImportView.N_BUTTON).get(0));
    check(v.mineBox.isVisible() && "Every row is Test Name".equals(v.mineLabel.getText()), "a file naming no character gets the second box");
    same(v.importButton.getText(), "Import 0 trades", "nothing is taken before the player says the rows are theirs");
    click(v.taxBox);
    check(!v.importButton.isEnabled(), "and Import stays disabled with nothing to take");
    click(v.mineBox);
    check(v.importButton.isEnabled() && "Import 2 trades".equals(v.importButton.getText()), "ticking it takes the rows");
    same(v.headline.getText(), "2 finished trades for Test Name", "and the headline follows");
    check(!v.leftOut.isVisible(), "with nothing left out the line is gone");
    click(v.importButton);
    settle(h);
    same(first(v.card, ImportView.N_TITLE), "2 trades from mine.csv", "both unnamed rows were imported");
    click(link(v.card, "OK"));

    // a file that names some rows and not others: without the second box only the named rows are taken
    HistoryImportTest.put(root, "ab-mixed.csv", HistoryImportTest.HEADER
      + "2026-10-20T10:00:00Z,2026-10-20T12:00:00Z,,Blood rune,FINISHED,7,7,400,405,0,35,5\n"
      + "2026-10-21T10:00:00Z,2026-10-21T12:00:00Z,Test Name,Blood rune,FINISHED,8,8,400,405,0,40,5\n");
    later(h, flow);
    same(first(v.card, ImportView.N_TITLE), "ab-mixed.csv", "the mixed file is found");
    click((AbstractButton) named(v.card, ImportView.N_BUTTON).get(0));
    same(v.mineLabel.getText(), "The 1 row that names no character is Test Name", "its second box counts the unnamed rows");
    same(v.importButton.getText(), "Import 1 trade", "one named row is offered");
    click(v.taxBox);
    click(v.importButton);
    settle(h);
    same(first(v.card, ImportView.N_TITLE), "1 trade from ab-mixed.csv", "without the second box the unnamed row is not imported");
    check(first(v.card, ImportView.N_LINE + "") != null && text(named(v.card, ImportView.N_LINE).get(1)).equals("Not imported: 1 row naming no character"), "and is reported as left out");
    click(link(v.card, "OK"));
    later(h, flow);
    same(first(v.card, ImportView.N_TITLE), "ab-mixed.csv", "the file still holds its unnamed row, so it is offered again");
    click(link(v.card, ImportView.NOT_NOW));

    // a file EVI cannot read, and a spreadsheet
    HistoryImportTest.put(root, "bad.csv", "Date,Item,Qty,Gain\n2026-10-01,Blood rune,1,5\n");
    later(h, flow);
    same(first(v.card, ImportView.N_HEAD), ImportView.PROBLEM_HEAD, "an unreadable file draws the cannot-read card");
    same(first(v.card, ImportView.N_TITLE), "bad.csv", "naming the file");
    List<JComponent> lines = named(v.card, ImportView.N_LINE);
    same(text(lines.get(0)), "EVI could not tell which column is the profit. Nothing was imported.", "why");
    same(text(lines.get(1)), "Headings it found: Date, Item, Qty, Gain", "what it found");
    check(text(lines.get(2)).startsWith("Headings it understands for profit: Profit, Net profit, Profit after tax."), "what it understands");
    click(link(v.card, ImportView.HIDE));
    HistoryImportTest.put(root, "old.xlsx", "PK");
    later(h, flow);
    same(first(v.card, ImportView.N_TITLE), "old.xlsx", "a spreadsheet is named");
    same(first(v.card, ImportView.N_LINE), HistoryImport.NOT_CSV, "with how to save it as CSV");
    click(link(v.card, ImportView.HIDE));
    later(h, flow);
    check(!v.card.isVisible(), "hidden files stay hidden");

    // a file with nothing for this character says so
    HistoryImportTest.put(root, "aa-other.csv", HistoryImportTest.HEADER + "2026-10-03T10:00:00Z,2026-10-03T12:00:00Z,Other Guy,Blood rune,FINISHED,10,10,400,405,1,40,4\n");
    later(h, flow);
    check(v.card.isVisible() && ImportView.NOTHING_HEAD.equals(first(v.card, ImportView.N_HEAD)), "a file with no trade for this character says so");
    same(first(v.card, ImportView.N_LINE), "EVI read this file but found no finished trades for Test Name. Left out: 1 row of another character.", "in a sentence");

    // the character leaves, or the setting goes off: nothing stays
    SwingUtilities.invokeAndWait(flow::reset);
    settle(h);
    check(!v.card.isVisible() && !v.heldLines.isVisible(), "a reset clears the card and the lines");
    later(h, flow);
    check(v.heldLines.isVisible(), "and the next scan brings back what this character holds");
    h.enabled = false;
    flow.settingChanged();
    settle(h);
    check(!v.card.isVisible() && !v.heldLines.isVisible(), "switching the setting off clears both");
    // the item names not loaded: nothing is offered
    h.enabled = true;
    h.items = null;
    later(h, flow);
    check(!v.card.isVisible(), "without item names no file is offered");

    h.journal.shutdown();
    check(h.journal.awaitIdle(30000), "the journal did not stop");
    System.out.println("PASS: the history import in the sidebar -- found, review, the two boxes, import, take-back, Not now, files EVI cannot use -- " + checks + " checks");
  }
}
