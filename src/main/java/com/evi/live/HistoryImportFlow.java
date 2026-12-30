package com.evi.live;

import static com.evi.live.Texts.text;
import com.evi.live.journal.HistoryImport.*;
import lombok.*;
import com.evi.live.journal.*;
import java.time.ZoneId;
import java.util.*;
import javax.swing.SwingUtilities;

/**
 * What the history import shows and does (2 Dec 2026): asks the journal what the import folder holds for the logged-in
 * character, decides which ONE card the sidebar shows, and carries the review screen's presses to the journal. It reads no
 * file and holds no trade itself -- the journal does both, on its own thread.
 *
 * <p>Nothing happens while the setting is off: no folder is listed, no card and no line is shown. An import the character
 * already holds keeps feeding the ranking either way; its "Take out" line shows only while the setting is on.
 *
 * <p>Which card, in this order: an import just made (until OK); the first file with something new for this character; the
 * first file EVI cannot use (unreadable, or holding nothing for this character); the first spreadsheet that must be saved as
 * CSV. A file the player dismissed stays away until it changes (its name, size or time). Last, when the folder holds no
 * CSV and no spreadsheet and this character holds no import: the waiting card, which says where the file goes and copies
 * the folder's location to the clipboard (no folder is opened; the Hub forbids that). Hide puts it away for this character.
 */
@RequiredArgsConstructor
final class HistoryImportFlow implements ImportView.Actions {
  /** What the flow needs from the plugin. */
  interface Host {
    boolean enabled();
    PluginJournal journal();
    String account();
    /** The logged-in character's display name, only when it is known for {@link #account()}; else null. */
    String characterName();
    /** The item catalogue, or null while it is not loaded. */
    List<CsvImport.Named> items();
    /** The dismissed files, as last written (null: none). */
    String readHidden();
    void writeHidden(String value);
    /** Puts text on the clipboard; false when that was not possible. */
    boolean copy(String text);
    long now();
  }

  /** The hidden setting that remembers dismissed files (one per line: the account's first 8 characters, then the file's token). */
  static final String HIDDEN_KEY = "historyImportHidden";
  static final int HIDDEN_MAX = 40;
  static final long SCAN_EVERY_MS = 8_000L;
  /** The waiting card's place in the dismissed list (where a file's token would be). */
  static final String WAITING = "waiting";
  static final String WRONG_CHARACTER = text("wrong-character");
  static final String FAILED = "EVI could not import this file: ";

  private final EviLivePanel panel;
  private final Host host;
  private volatile long lastScan;
  private volatile Scan scan;
  private volatile String scanAccount;
  private volatile Result done;
  private volatile boolean drawn;
  private volatile String copyNote;


  /** Looks at the folder again when it is time. Any thread; cheap when the setting is off or nothing is due. */
  void tick() {
    if (!host.enabled()) {
      if (drawn) render();
      return;
    }
    PluginJournal j = host.journal();
    final String a = host.account(), name = host.characterName();
    if (j == null || a == null || name == null) return;
    long now = host.now();
    if (now - lastScan < SCAN_EVERY_MS) return;
    lastScan = now;
    List<CsvImport.Named> items = host.items();
    try {
      j.historyScan(a, name, items == null ? Collections.emptyList() : items, now).whenComplete((s, err) -> {
        if (err != null || s == null || !a.equals(host.account())) return;
        scan = s;
        scanAccount = a;
        render();
      });
    } catch (RuntimeException ignored) { } // the journal is going away: the next tick asks its successor
  }

  /** The character changed or logged out: nothing of the last one stays on screen. */
  void reset() {
    scan = null;
    scanAccount = null;
    done = null;
    copyNote = null;
    lastScan = 0;
    if (drawn) render();
  }

  /** The setting was switched: on looks at once, off clears. */
  void settingChanged() {
    lastScan = 0;
    if (!host.enabled()) render();
    else tick();
  }

  private void render() { SwingUtilities.invokeLater(this::renderNow); }

  static String hideKey(String account, String token) {
    String a = account == null ? "" : account;
    return (a.length() > 8 ? a.substring(0, 8) : a) + "|" + token;
  }

  private Set<String> hidden() {
    Set<String> out = new LinkedHashSet<>();
    String v = host.readHidden();
    if (v != null) for (String line : v.split("\n")) if (!line.isEmpty()) out.add(line);
    return out;
  }

  /** "EVI read this file but found no finished trades for Name. Left out: ..." */
  static String nothingLine(Review r) {
    String left = r.leftOut(false);
    return "EVI read this file but found no finished trades for " + r.characterName + "." + (left == null ? "" : " Left out: " + left + ".");
  }

  /** EDT only. Package-private so a test can draw synchronously. */
  void renderNow() {
    ImportView v = panel.importView;
    Scan s = scan;
    String a = host.account();
    if (!host.enabled() || s == null || a == null || !a.equals(scanAccount)) {
      v.clearCard();
      v.held(null);
      drawn = false;
      return;
    }
    drawn = true;
    v.held(s.held);
    Result d = done;
    if (d != null) {
      v.done(d);
      return;
    }
    Set<String> hidden = hidden();
    for (Review r : s.files) {
      String key = hideKey(a, r.token);
      if (r.hasNew() && !hidden.contains(key)) {
        v.found(r, key);
        return;
      }
    }
    for (Review r : s.files) {
      String key = hideKey(a, r.token);
      if (hidden.contains(key)) continue;
      if (!r.readable()) {
        v.problem(ImportView.PROBLEM_HEAD, r.fileName, r.unreadable, r.headings, r.understood, key);
        return;
      }
      if (!r.hasNew() && r.alreadyHeld == 0 && r.reviewedInEvi == 0) {
        v.problem(ImportView.NOTHING_HEAD, r.fileName, nothingLine(r), null, null, key);
        return;
      }
    }
    for (String n : s.notCsv) {
      String key = hideKey(a, n);
      if (hidden.contains(key)) continue;
      v.problem(ImportView.PROBLEM_HEAD, n, HistoryImport.NOT_CSV, null, null, key);
      return;
    }
    String wait = hideKey(a, WAITING);
    if (s.itemsLoaded && s.files.isEmpty() && s.notCsv.isEmpty() && s.held.isEmpty() && !hidden.contains(wait)) v.waiting(wait, copyNote);
    else v.clearCard();
  }

  // ------------------------------------------------------------------------------------------- the presses (EDT)

  @Override public void review(Review r) {
    panel.importView.zone(ZoneId.systemDefault());
    panel.showImportReview(r);
  }

  @Override public void hide(String key) {
    if (key == null) return;
    List<String> all = new ArrayList<>(hidden());
    all.remove(key);
    all.add(key);
    while (all.size() > HIDDEN_MAX) all.remove(0);
    host.writeHidden(String.join("\n", all));
    renderNow();
  }

  @Override public void doImport(Review r, boolean unnamedToo) {
    PluginJournal j = host.journal();
    final String a = host.account();
    List<CsvImport.Named> items = host.items();
    if (j == null || a == null || !a.equals(scanAccount) || !Objects.equals(r.characterName, host.characterName())) {
      panel.importView.note(WRONG_CHARACTER);
      return;
    }
    try {
      j.historyImport(a, r.characterName, r.fileName, r.token, unnamedToo, items, host.now()).whenComplete((res, err) -> SwingUtilities.invokeLater(() -> {
        if (err != null) {
          Throwable c = err.getCause() == null ? err : err.getCause();
          panel.importView.note(FAILED + (c.getMessage() == null ? c.getClass().getSimpleName() : c.getMessage()));
        } else if (res.error != null) panel.importView.note(res.error);
        else {
          done = res;
          panel.closeImportReview();
          renderNow();
          lastScan = 0;
          tick();
        }
      }));
    } catch (RuntimeException e) {
      panel.importView.note(FAILED + e.getClass().getSimpleName());
    }
  }

  @Override public void takeOut(String source) {
    PluginJournal j = host.journal();
    String a = host.account();
    if (j == null || a == null || source == null) return;
    try {
      j.historyRemove(a, source).whenComplete((res, err) -> {
        done = null;
        lastScan = 0;
        tick();
        render();
      });
    } catch (RuntimeException ignored) { }
  }

  @Override public void acknowledge() {
    done = null;
    renderNow();
  }

  @Override public void copyFolder() {
    PluginJournal j = host.journal();
    if (j == null) return;
    String where = j.importFolderLocation();
    copyNote = host.copy(where) ? ImportView.COPIED : ImportView.NOT_COPIED + where;
    renderNow();
  }

  @Override public void back() { panel.closeImportReview(); }
}
