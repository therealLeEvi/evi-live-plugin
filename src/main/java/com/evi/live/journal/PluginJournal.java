package com.evi.live.journal;

import static com.evi.live.Texts.text;
import com.evi.live.journal.HistoryImport.*;
import com.evi.live.journal.JournalRecord.*;
import lombok.*;
import com.google.gson.*;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import java.util.stream.Stream;
import net.runelite.client.util.Filepath;

/**
 * The plugin's OWN trade journal: every Grand Exchange packet the plugin observes, recorded into a Java {@link Store} (ported
 * with parity from the old companion app's store.mjs), persisted in the same events.jsonl line format, and reloaded at
 * startup. The engine reads everything it knows about the player's trades from here.
 *
 * <h3>Threads</h3>
 * Every file operation and every touch of the Store happens on ONE plugin-owned thread,
 * {@value #THREAD_NAME}, and is checked there (a file operation anywhere else throws). The client thread
 * only hands over the packet text it built. {@link #shutdown()} uses {@code shutdown()}, never {@code shutdownNow()}: queued
 * writes finish, and no thread is ever interrupted (Thread.interrupt is on the Hub's forbidden list).
 *
 * <p>HANDOVER: when the plugin is switched off and on again, the old journal may still be finishing its
 * queue. The new one is started with the old one as its predecessor ({@link #start(PluginJournal)}), and its
 * own thread -- never the caller's -- waits (bounded) for the old one to finish before it reads anything, so
 * the two never write one file at the same time and every queued packet lands in its original order.
 *
 * <h3>Files</h3> (in the plugin's data folder, {@link PluginFolder#PATH}, through {@link Filepath} only)
 * <ul>
 *   <li>{@code journal/events-<account>.jsonl}: one per account, so two clients never share a file.
 *       APPEND-ONLY: never rewritten, so another client can follow it by the bytes it has read.
 *       The Store is MACHINE-WIDE like the bridge's (every account's file is replayed into it, which is
 *       what the profit line sums), and it re-reads files another client has appended to before it acts.</li>
 *   <li>{@code journal/imported-<account>.jsonl}: the one-time import's result -- the bridge's records for
 *       that account -- created once under a new name and never changed. Replayed BEFORE the account's
 *       events file, skipping any event the import already holds ({@link BridgeImport#merge}).</li>
 *   <li>{@code import/events.jsonl}: a copy of the bridge's data/events.jsonl, placed there BY THE PLAYER.
 *       Read only while the "Import old trade history" setting is on, once per account (the imported
 *       file records that it happened; {@code journal/import-done-<account>.json} holds its counts).</li>
 *   <li>{@code import/identity-salt.txt} (optional, 9 Oct 2026): the FORMER data folder's salt, placed there by the player. The
 *       bridge journalled each account under the id that salt gives ({@link AccountIds}); a new data folder has a new salt, so
 *       its ids match none of the bridge's records. When present, the import selects this account's records by the id the old
 *       salt gives and files them under the account's current id. Read only, never changed; absent, the import is as before.</li>
 * </ul>
 *
 * <h3>The sidebar's marks (SELF-CONTAINED decision 12)</h3>
 * Personal use (a buy, or an item: "Yours, not stock") and "I don't have this anymore" are the SAME records the bridge
 * journals (store.mjs markPersonalUse / markPersonalUseItem / closePosition, through the same {@link Store}), written to an
 * events file like every other record, so they survive a restart exactly as the bridge's do and the machine-wide Store
 * replays them as the bridge's does. A record names no account of its own: it goes to the file of the account that OWNS the
 * offer it names (as {@link BridgeImport} attributes it), else -- an item mark names no offer -- to the file of the account
 * that pressed the button. Nothing reaches a file without an account.
 */
public final class PluginJournal {
  public static final String THREAD_NAME = "evi-journal";
  public static final String JOURNAL_DIR = "journal";
  public static final String IMPORT_DIR = "import";
  /** The bridge's preferences copied beside the import file; this journal reads only its {@code oldNames} ({@link OldNames}). */
  static final String PREFERENCES_FILE = "preferences.json";
  /** A preferences file is a few hundred bytes; anything past this is not one. */
  static final long PREFERENCES_MAX_BYTES = 1024 * 1024;
  private static final int MAX_PENDING = 4096;
  /** How long a new journal's thread waits for its predecessor to finish its queue before going on anyway. */
  static final long HANDOVER_WAIT_MS = 30_000;

  /** TEST SEAM: told the current thread's name at every file operation. Null in production. */
  static volatile Consumer<String> ioThreadSeam;

  private final Filepath root, dir;
  private final LongSupplier clock;
  private final Function<String, JsonElement> parser;
  private final Consumer<String> log;
  private final ThreadPoolExecutor executor;
  private volatile Thread thread;
  private volatile boolean closed;
  /** Told when a character's journal cannot take new trades, or soon will not (12 Nov 2026). See {@link #healthText}. */
  private volatile Consumer<String> healthNotice;
  private boolean healthSent;
  private String healthShown;
  /** From this share of {@link JournalFile#MAX_BYTES} on, the sidebar says how full the record is. */
  static final double NEARLY_FULL = 0.8;

  // ---- owned by the journal thread
  private Store store;
  /** Bytes of each account's events file already applied to the store (complete lines only). */
  private final Map<String, Long> consumed = new TreeMap<>();
  /**
   * The last line applied from each account's events file, as bytes. Before reading on from
   * {@link #consumed}, sync checks those bytes are still where they were: a file that was REPLACED rather
   * than appended to (by anything outside EVI) is then re-read whole instead of being read from the middle.
   */
  private final Map<String, byte[]> tails = new TreeMap<>();
  /**
   * Each account's imported file as it was when the store was built ({@link JournalFile.Fingerprint}: length,
   * time and both ends). Any change -- grown, SHRUNK or replaced -- rebuilds the store from disk.
   */
  private final Map<String, JournalFile.Fingerprint> importedPrints = new TreeMap<>();
  /** Per account, the events its imported file already holds (skipped in the events file, as merge skips them). */
  private final Map<String, BridgeImport.Dedup> imported = new TreeMap<>();
  /** Accounts whose file has a line that does not decode: never written, never applied. */
  private final Set<String> broken = new TreeSet<>();
  /** Accounts whose imported file does not decode: logged once, left out. */
  private final Set<String> brokenImports = new TreeSet<>();
  /** Accounts this process has started writing (an interrupted tail is recovered first). */
  private final Set<String> claimed = new TreeSet<>();
  private boolean rebuildNeeded = true;
  private String failure;
  /** The account that pressed a sidebar mark being written right now (journal thread only), or null between marks. */
  private String markAccount;

  /**
   * @param root           the plugin's data folder ({@code Plugin.getPluginDirectory()})
   * @param clock          epoch milliseconds; read where a packet is handed over, as the bridge reads its clock on receipt
   * @param parser         JSON text to a tree: the plugin passes the client's injected Gson
   * @param importEnabled  the opt-in import setting, read each time it could apply
   * @param log            one line of local diagnostics (the client log)
   */
  public PluginJournal(Filepath root, LongSupplier clock, Function<String, JsonElement> parser, Consumer<String> log) {
    this.root = root;
    this.dir = root.joinSegment(JOURNAL_DIR);
    this.clock = clock;
    this.parser = parser;
    this.log = log;
    this.executor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(MAX_PENDING), r -> {
      Thread t = new Thread(r, THREAD_NAME);
      t.setDaemon(true); // never holds the client open
      thread = t;
      return t;
    });
  }

  // ------------------------------------------------------------------------------------- any thread

  /** Loads every account's journal, on the journal thread. */
  public void start() { start(null); }

  /**
   * Loads every account's journal, on the journal thread, after {@code predecessor} -- the journal this one
   * replaces, when the plugin was switched off and on -- has finished every packet it had queued. The wait
   * runs on THIS journal's thread (packets handed over meanwhile queue behind it), never on the caller's,
   * and is bounded by {@value #HANDOVER_WAIT_MS} ms; past that this journal goes on, and whatever the old one
   * still writes is read as any other writer's appends are.
   */
  public void start(PluginJournal predecessor) {
    final PluginJournal before = predecessor == this ? null : predecessor;
    if (before != null) before.shutdown(); // a predecessor takes no new work; it only finishes what it has
    submit(() -> {
      if (before != null && !before.executor.awaitTermination(HANDOVER_WAIT_MS, TimeUnit.MILLISECONDS)) {
        log.accept("EVI journal: the previous journal was still writing after " + HANDOVER_WAIT_MS / 1000
          + " s; going on, and its remaining lines are read as another writer's");
      }
      ioCheck();
      dir.createDirectories();
      rebuild();
    });
  }

  /**
   * One packet, exactly the text the plugin built from the slots. Called on the client thread: only the hand-over
   * happens here; parsing, the store and the file are all on the journal thread.
   */
  public void offerPacket(String json) {
    if (json == null) return;
    final long now = clock.getAsLong();
    submit(() -> ingest(json, now));
  }

  /**
   * The sidebar's "Personal use" on a held buy (store.mjs markPersonalUse with personal:true). Returns at once; the future
   * completes, on the journal thread, with null when the mark is in the journal (or already was), or with the refusal the
   * bridge would have answered 400 with (an unknown buy, an invalid account...). Never throws to the caller.
   */
  public CompletableFuture<String> markPersonalUse(String account, String buyId) { return mark(account, s -> s.markPersonalUse(buyId, true)); }

  /**
   * "Yours, not stock" on idle stock (store.mjs markPersonalUseItem with personal:true): {@code kept} is the count the bridge's
   * route reads from the last bag (null: none, which is the blanket mark the plugin's own request has always made). See
   * {@link #markPersonalUse} for the future.
   */
  public CompletableFuture<String> markPersonalUseItem(String account, int itemId, Double kept) {
    return mark(account, s -> {
      var a = new JsonObject();
      a.addProperty("itemId", itemId);
      a.addProperty("personal", true);
      if (kept != null) a.addProperty("kept", kept);
      s.markPersonalUseItem(a);
    });
  }

  /** "I don't have this anymore" (store.mjs closePosition, reason "sold-untracked" as the plugin sends it). See {@link #markPersonalUse}. */
  public CompletableFuture<String> closePosition(String account, String buyId) {
    final long now = clock.getAsLong();
    return mark(account, s -> s.closePosition(buyId, "sold-untracked", now));
  }

  private interface Mark {
    void apply(Store s);
  }

  private CompletableFuture<String> mark(String account, Mark m) {
    CompletableFuture<String> f = new CompletableFuture<>();
    if (closed) {
      f.complete("the journal is shut down");
      return f;
    }
    try {
      executor.execute(() -> {
        try {
          ioCheck();
          if (failure != null) {
            f.complete("the journal stopped: " + failure);
            return;
          }
          sync();
          if (store == null) {
            f.complete("the journal is not loaded");
            return;
          }
          markAccount = account;
          try {
            for (int attempt = 0; ; attempt++) {
              try {
                m.apply(store);
                break;
              } catch (JournalFile.ConcurrentWrite e) {
                if (attempt >= 2) throw e;
                sync(); // another client wrote: re-read, then try again on the current state
              }
            }
          } finally {
            markAccount = null;
          }
          f.complete(null);
        } catch (JournalException e) {
          log.accept("EVI journal: a sidebar mark was refused: " + e.getMessage());
          f.complete(e.getMessage());
        } catch (Throwable e) { // never reaches the game or the Swing thread
          log.accept("EVI journal: a sidebar mark could not be saved: " + e);
          f.complete(String.valueOf(e));
        }
      });
    } catch (RejectedExecutionException e) {
      f.complete("the journal's queue is full");
    }
    return f;
  }

  /**
   * What the plugin's engine reads from the journal at one moment: one {@code store.state(now)}
   * and a copy of the list of every offer (each offer is immutable), taken together on the journal thread.
   */
  public static final class EngineView {
    public final StoreState state;
    /** Every account's offers, in the store's order ({@code store.offers()}). */
    public final List<Offer> offers;
    /** How many accounts the store was built from. */
    final int accounts;

    EngineView(StoreState state, List<Offer> offers, int accounts) {
      this.state = state;
      this.offers = Collections.unmodifiableList(offers);
      this.accounts = accounts;
    }
  }

  /**
   * DEVELOPER SHADOW MODE ONLY: the journal as the engine reads it at {@code now}, built on the journal thread after catching
   * up with every file (as a packet would). Returns at once. The future completes with null when the journal has stopped (it
   * did not replay), and exceptionally when it is shut down or its queue is full. Reads; never writes.
   */
  public CompletableFuture<EngineView> engineView(long now) {
    CompletableFuture<EngineView> f = new CompletableFuture<>();
    if (closed) {
      f.completeExceptionally(new IllegalStateException("the journal is shut down"));
      return f;
    }
    try {
      executor.execute(() -> {
        try {
          ioCheck();
          sync();
          f.complete(store == null ? null : new EngineView(store.state(now), new ArrayList<>(store.offers()), knownAccounts()));
        } catch (Throwable t) { // reaches the caller's future, never the game
          f.completeExceptionally(t);
        }
      });
    } catch (RejectedExecutionException e) {
      f.completeExceptionally(e);
    }
    return f;
  }

  /**
   * Reads the record for a DISPLAY (the item view's Ledger): {@code reader} gets one {@code store.state(now)} and a copy of the
   * list of every offer, on the journal thread, after catching up with every file (as a packet would), and its answer completes
   * the future. Returns at once. The future completes with null when the journal has stopped or never replayed, and
   * exceptionally when it is shut down, its queue is full, or the reader throws. Reads; never writes.
   */
  public <T> CompletableFuture<T> read(long now,
      BiFunction<StoreState, Collection<Offer>, T> reader) {
    CompletableFuture<T> f = new CompletableFuture<>();
    if (closed) {
      f.completeExceptionally(new IllegalStateException("the journal is shut down"));
      return f;
    }
    try {
      executor.execute(() -> {
        try {
          ioCheck();
          sync();
          f.complete(store == null || failure != null ? null
            : reader.apply(store.state(now), Collections.unmodifiableList(new ArrayList<>(store.offers()))));
        } catch (Throwable t) { // reaches the caller's future, never the game
          f.completeExceptionally(t);
        }
      });
    } catch (RejectedExecutionException e) {
      f.completeExceptionally(e);
    }
    return f;
  }

  // ------------------------------------------------------------------------------ the history import (2 Dec 2026)
  //
  // A CSV the player placed in import/ (the opt-in "Import trade history from a file"). Everything here runs on the journal
  // thread: the folder is listed, a file is read, and the flips are written to the importing character's own events file.
  // Nothing is read unless the plugin asks (it asks only while the setting is on), and nothing leaves the machine.

  /** The last review of each file with what it was made from ({key, review}): re-read only when that changes. Journal thread. */
  private final Map<String, Object[]> historyReviews = new HashMap<>();

  private interface HistoryJob<T> {
    T run() throws Exception;
  }

  /** The names of the files directly in the import folder. */
  private List<String> importFolderNames() throws IOException {
    List<String> out = new ArrayList<>();
    Filepath d = root.joinSegment(IMPORT_DIR);
    if (!d.isDirectory()) return out;
    try (Stream<Filepath> s = d.walk(1)) {
      s.forEach(f -> {
        if (f.isFile()) out.add(f.getFileName());
      });
    }
    return out;
  }

  /** The player's stated former names; none when the preferences file is absent or unreadable (this import can be run again). */
  private OldNames historyOldNames() {
    try {
      Filepath prefs = root.joinSegment(IMPORT_DIR).joinSegment(PREFERENCES_FILE);
      if (!prefs.exists() || JournalFile.size(prefs) > PREFERENCES_MAX_BYTES) return OldNames.NONE;
      return OldNames.parse(new String(JournalFile.readAll(prefs), StandardCharsets.UTF_8));
    } catch (IOException | RuntimeException e) {
      return OldNames.NONE;
    }
  }

  /** The former-names file as it stands (size and time), so a review is made again when the player edits it. */
  private String historyPrefsKey() {
    try {
      Filepath prefs = root.joinSegment(IMPORT_DIR).joinSegment(PREFERENCES_FILE);
      return prefs.exists() ? prefs.size() + ":" + prefs.getLastModifiedTime().toMillis() : "-";
    } catch (IOException | RuntimeException e) {
      return "?";
    }
  }

  private Review historyReview(String fileName, String account, String name, List<CsvImport.Named> items, long now,
                                             boolean fresh) throws IOException {
    Filepath f = root.joinSegment(IMPORT_DIR).joinSegment(fileName);
    long size = f.size();
    String token = fileName + "|" + size + "|" + f.getLastModifiedTime().toMillis();
    List<ImportedFlip> heldFlips = store.importedFlipsNow();
    List<ManualFlip> reviewed = store.reviewedFlipsNow(account);
    String key = token + "|" + account + "|" + CharacterNames.key(name) + "|" + heldFlips.size() + "|" + reviewed.size() + "|" + items.size() + "|" + historyPrefsKey();
    Object[] cached = historyReviews.get(fileName);
    if (!fresh && cached != null && key.equals(cached[0])) return (Review) cached[1];
    Review r;
    if (size > HistoryImport.MAX_FILE_BYTES) {
      r = HistoryImport.unread(fileName, token, name, HistoryImport.TOO_LARGE + HistoryImport.NOTHING_IMPORTED);
    } else {
      Set<String> fps = new HashSet<>(), content = new HashSet<>();
      for (ImportedFlip x : heldFlips) {
        fps.add(x.fp);
        content.add(x.contentKey());
      }
      String text = new String(JournalFile.readAll(f), StandardCharsets.UTF_8);
      r = HistoryImport.review(fileName, token, text, account, name, historyOldNames(), items, fps, content, reviewed, now);
    }
    historyReviews.put(fileName, new Object[]{key, r});
    return r;
  }

  private int importedFrom(String source) {
    int n = 0;
    for (ImportedFlip f : store.importedFlipsNow()) if (source.equals(f.source)) n++;
    return n;
  }

  /** Runs {@code job} on the journal thread on the current store; a write inside it goes to {@code account}'s file. */
  private <T> CompletableFuture<T> historyTask(String account, HistoryJob<T> job) {
    CompletableFuture<T> f = new CompletableFuture<>();
    if (closed) {
      f.completeExceptionally(new IllegalStateException("the journal is shut down"));
      return f;
    }
    try {
      executor.execute(() -> {
        try {
          ioCheck();
          if (failure != null) throw new IllegalStateException("the journal stopped: " + failure);
          sync();
          if (store == null) throw new IllegalStateException("the journal is not loaded");
          markAccount = account;
          try {
            for (int attempt = 0; ; attempt++) {
              try {
                f.complete(job.run());
                break;
              } catch (JournalFile.ConcurrentWrite e) {
                if (attempt >= 2) throw e;
                sync(); // another client wrote: re-read, then try again on the current state
              }
            }
          } finally {
            markAccount = null;
          }
        } catch (Throwable t) { // reaches the caller's future, never the game
          f.completeExceptionally(t);
        }
      });
    } catch (RejectedExecutionException e) {
      f.completeExceptionally(e);
    }
    return f;
  }

  /** Where the import folder is, as text the player can paste into a file window. Touches no file. */
  public String importFolderLocation() { return root.joinSegment(IMPORT_DIR).toString(); }

  /**
   * What the import folder holds for {@code account}'s character {@code name}: each CSV as reviewed, the spreadsheets EVI does
   * not read, and the file imports this character already holds. {@code items} is the item catalogue; null or empty (not
   * loaded yet) reviews nothing. Reads only, except that a missing import folder is made (empty), so the place the
   * instructions name exists as soon as the setting is on; a file in use by another program is left for the next scan.
   */
  public CompletableFuture<Scan> historyScan(String account, String name, List<CsvImport.Named> items,
                                                                              long now) {
    return historyTask(null, () -> {
      try {
        Filepath folder = root.joinSegment(IMPORT_DIR);
        if (!folder.isDirectory()) folder.createDirectories();
      } catch (IOException | RuntimeException e) {
        // not possible right now: the scan still answers, and the next one tries again
      }
      List<List<String>> names = HistoryImport.sort(importFolderNames());
      historyReviews.keySet().retainAll(names.get(0));
      boolean loaded = items != null && !items.isEmpty();
      List<Review> files = new ArrayList<>();
      if (loaded) for (String n : names.get(0)) {
        try {
          files.add(historyReview(n, account, name, items, now, false));
        } catch (IOException | RuntimeException e) {
          // in use by another program, or gone since the listing: looked at again at the next scan
        }
      }
      return new Scan(files, names.get(1), HistoryImport.held(account, store.importedFlipsNow()), loaded);
    });
  }

  /**
   * Imports {@code fileName} for {@code account}'s character {@code name}, as the player reviewed it ({@code token}: a file
   * that changed since is refused, to be reviewed again). The rows naming no character are taken only with {@code unnamedToo}.
   * The flips go to this account's own events file; they feed ranking and never the profit line. The future completes with
   * what was taken, or with a {@link HistoryImport.Result#error} sentence.
   */
  public CompletableFuture<Result> historyImport(String account, String name, String fileName,
      String token, boolean unnamedToo, List<CsvImport.Named> items, long now) {
    final int[] before = {-1};
    return historyTask(account, () -> {
      if (!Packet.id(account)) throw new JournalException("Invalid account");
      if (items == null || items.isEmpty() || !HistoryImport.isCsv(fileName) || !importFolderNames().contains(fileName))
        return new Result(fileName, null, 0, 0, null, HistoryImport.CHANGED);
      Review r = historyReview(fileName, account, name, items, now, true);
      if (!r.readable()) return new Result(fileName, null, 0, 0, null, r.unreadable);
      if (!r.token.equals(token)) return new Result(fileName, null, 0, 0, null, HistoryImport.CHANGED);
      String source = HistoryImport.source(account, fileName);
      if (before[0] < 0) before[0] = importedFrom(source);
      for (JsonObject req : HistoryImport.requests(source, account, r.take(unnamedToo))) store.importFlips(req);
      int accepted = importedFrom(source) - before[0];
      log.accept("EVI journal: imported " + accepted + " trades from " + IMPORT_DIR + "/" + fileName);
      return new Result(fileName, source, accepted, 0, r.leftOut(unnamedToo), null);
    });
  }

  /** Takes one file import of {@code account} back out, whole ({@code source} as {@link HistoryImport.Held} names it). */
  public CompletableFuture<Result> historyRemove(String account, String source) {
    return historyTask(account, () -> {
      if (!Packet.id(account) || source == null || !source.startsWith(HistoryImport.accountPrefix(account)))
        throw new JournalException("That import belongs to another character");
      var res = store.importFlips(HistoryImport.removal(source));
      int removed = res.removed == null ? 0 : res.removed;
      log.accept("EVI journal: took " + removed + " imported trades back out (" + HistoryImport.label(source) + ")");
      return new Result(HistoryImport.label(source), source, 0, removed, null, null);
    });
  }

  /** What {@link #exportTradeLog} saved: the file and how many offers and flips it holds. */
  @RequiredArgsConstructor
  public static final class SavedLog {
    public final Filepath file;
    public final int offers, flips;
  }

  /**
   * The sidebar's "Save my trade log..." (9 Oct 2026, voluntary sharing): every account's journal as {@link TradeLogExport}
   * writes it, saved to {@code share/<fileName>} in the plugin's data folder, built and written on the journal thread after
   * catching up with every file (as a packet would). A file of the same name is REPLACED (the same day's export, refreshed),
   * whole or not at all: it is written to a temporary file first and renamed over it. Returns at once; the future completes
   * with what was saved, or exceptionally (the file could not be written, the journal stopped, or it never replayed).
   * Reads the journal; writes only that one file. Nothing is sent anywhere.
   *
   * <p>{@code linker} (null: none) names, by offer id, the offers linked to a suggestion EVI showed (the suggestion-outcome join,
   * which the caller owns); it runs here, on the journal thread, with the same state and offers the file is built from. A linker
   * that throws is logged and the file is saved without links, never with a guessed one.
   */
  public CompletableFuture<SavedLog> exportTradeLog(String fileName, long now,
      BiFunction<StoreState, Collection<Offer>, Map<String, TradeLogExport.Link>> linker) {
    CompletableFuture<SavedLog> f = new CompletableFuture<>();
    if (closed) {
      f.completeExceptionally(new IllegalStateException("the journal is shut down"));
      return f;
    }
    try {
      executor.execute(() -> {
        try {
          ioCheck();
          sync();
          if (store == null || failure != null) throw new IllegalStateException(failure != null ? failure : "EVI's trade record is not loaded");
          StoreState state = store.state(now);
          List<Offer> offers = new ArrayList<>(store.offers());
          Map<String, TradeLogExport.Link> links = null;
          if (linker != null) {
            try {
              links = linker.apply(state, Collections.unmodifiableList(offers));
            } catch (RuntimeException e) {
              log.accept("EVI trade log: saved without EVI's suggested prices, which could not be read: " + e);
            }
          }
          var csv = TradeLogExport.of(state, offers, links);
          Filepath folder = root.joinSegment(TradeLogExport.SHARE_DIR);
          folder.createDirectories();
          Filepath target = folder.joinSegment(fileName);
          Filepath tmp = folder.joinSegment(fileName + ".tmp");
          tmp.deleteIfExists();
          try {
            tmp.write(csv.bytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            tmp.moveTo(target, StandardCopyOption.REPLACE_EXISTING);
          } finally {
            tmp.deleteIfExists();
          }
          f.complete(new SavedLog(target, csv.offers, csv.flips));
        } catch (Throwable t) { // reaches the caller's future, never the game
          f.completeExceptionally(t);
        }
      });
    } catch (RejectedExecutionException e) {
      f.completeExceptionally(e);
    }
    return f;
  }

  /** Stops accepting work; queued writes still finish. Never interrupts. */
  public void shutdown() {
    closed = true;
    executor.shutdown();
  }

  public boolean isShutdown() { return executor.isShutdown(); }

  /** Tests and diagnostics only (it blocks): waits for every task queued so far. Never call on the client thread. */
  public boolean awaitIdle(long timeoutMs) throws Exception {
    if (Thread.currentThread() == thread) throw new IllegalStateException("awaitIdle on the journal thread");
    if (executor.isShutdown()) return executor.awaitTermination(timeoutMs, TimeUnit.MILLISECONDS);
    executor.submit(() -> { }).get(timeoutMs, TimeUnit.MILLISECONDS);
    return true;
  }

  /** Tests only: run {@code task} on the journal thread with the store current, and return its answer. */
  <T> T call(Function<Store, T> task) throws Exception {
    Callable<T> c = () -> {
      ioCheck();
      sync();
      return store == null ? null : task.apply(store);
    };
    Future<T> f = executor.submit(c);
    return f.get(30, TimeUnit.SECONDS);
  }

  /** Tests only: why journalling stopped, or null. */
  String failure() throws Exception { return executor.submit(() -> failure).get(30, TimeUnit.SECONDS); }

  /** A unit of journal-thread work; may throw, and whatever it throws is logged, never propagated. */
  private interface Task {
    void run() throws Exception;
  }

  private void submit(Task task) {
    if (closed) return;
    try {
      executor.execute(() -> {
        try {
          task.run();
        } catch (Throwable t) { // a failure here must never reach the game or the bridge path
          log.accept("EVI journal: " + t);
        }
      });
    } catch (RejectedExecutionException e) {
      if (!closed) log.accept("EVI journal: work queue full; a packet was not journalled");
    }
  }

  // -------------------------------------------------------------------------------- journal thread

  private void ioCheck() {
    Thread t = Thread.currentThread();
    Consumer<String> seam = ioThreadSeam;
    if (seam != null) seam.accept(t.getName());
    if (t != thread) throw new IllegalStateException("EVI journal file work attempted on " + t.getName() + ", not " + THREAD_NAME);
  }

  private Filepath file(String account) { return dir.joinSegment(JournalFile.fileName(account)); }

  private List<JournalRecord> decode(byte[] bytes) {
    List<JournalRecord> out = new ArrayList<>();
    for (String line : JournalFile.lines(bytes)) out.add(JournalCodec.decode(parser.apply(line)));
    return out;
  }

  private Filepath importedFile(String account) { return dir.joinSegment(JournalFile.importedFileName(account)); }

  /** Every account the store was built from: an events file, an imported file, or both. */
  private int knownAccounts() {
    Set<String> all = new TreeSet<>(consumed.keySet());
    all.addAll(importedPrints.keySet());
    return all.size();
  }

  /** A line that does not decode, told apart from a record the store itself cannot apply. */
  private static final class Unreadable extends RuntimeException {
    Unreadable(RuntimeException cause) { super(cause.getMessage(), cause); }
  }

  /** Applies one file to {@code into} line by line, so the journal is never held decoded as a whole. */
  private JournalFile.Lines replayFile(Filepath f, Store into, Consumer<JournalRecord> each, Predicate<JournalRecord> skip) throws IOException {
    return JournalFile.eachLine(f, line -> {
      JournalRecord r;
      try {
        r = JournalCodec.decode(parser.apply(line));
      } catch (RuntimeException e) {
        throw new Unreadable(e);
      }
      if (skip.test(r)) return;
      each.accept(r);
      into.apply(r);
    });
  }

  /**
   * Replays every account into a fresh store: its imported file first, then its events file minus what the
   * import already holds. An events file with an unreadable line is left out (with its imported file) and
   * never written; an imported file with an unreadable line is left out on its own. Each line is applied as it is
   * read, so a file found unreadable part way has already changed the store: that store is thrown away and the
   * replay starts again without the file (at most once per file).
   */
  void rebuild() throws IOException { // package-private only so a test can call it off the journal thread and see it refused
    ioCheck();
    Set<String> bad = new TreeSet<>();
    Set<String> badImports = new TreeSet<>();
    while (!replayAll(bad, badImports)) {
      // replayAll named one more file to leave out
    }
  }

  /** One replay of every file but those left out; false when it met another one to leave out (added to its set). */
  private boolean replayAll(Set<String> bad, Set<String> badImports) throws IOException {
    List<String> eventAccounts = JournalFile.accounts(dir);
    List<String> importedAccounts = JournalFile.importedAccounts(dir);
    Set<String> accounts = new TreeSet<>(eventAccounts);
    accounts.addAll(importedAccounts);
    Store fresh = new Store(this::write);
    Map<String, Long> sizes = new TreeMap<>();
    Map<String, byte[]> lastLines = new TreeMap<>();
    Map<String, JournalFile.Fingerprint> impPrints = new TreeMap<>();
    Map<String, BridgeImport.Dedup> dedups = new TreeMap<>();
    try {
      for (String a : accounts) {
        var held = BridgeImport.Dedup.empty();
        if (importedAccounts.contains(a)) {
          Filepath g = importedFile(a);
          impPrints.put(a, JournalFile.fingerprint(g)); // taken BEFORE the read: a change during it shows at the next sync
          if (!bad.contains(a) && !badImports.contains(a)) {
            try {
              replayFile(g, fresh, held::add, r -> false);
            } catch (Unreadable e) {
              badImports.add(a);
              if (!brokenImports.contains(a)) log.accept("EVI journal: " + JournalFile.importedFileName(a) + " has an unreadable line and is left out: " + e.getMessage());
              return false;
            }
          }
        }
        if (bad.contains(a)) continue;
        if (eventAccounts.contains(a)) {
          try {
            JournalFile.Lines read = replayFile(file(a), fresh, r -> { }, held::contains);
            sizes.put(a, read.bytes);
            lastLines.put(a, read.lastLine);
          } catch (Unreadable e) {
            bad.add(a);
            if (!broken.contains(a)) log.accept("EVI journal: " + JournalFile.fileName(a) + " has an unreadable line and is left untouched: " + e.getMessage());
            return false;
          }
        }
        dedups.put(a, held);
      }
      fresh.endReplay();
      store = fresh;
    } catch (RuntimeException e) {
      store = null;
      failure = "the journal does not replay: " + e;
      log.accept("EVI journal: stopped -- " + failure);
      throw e;
    }
    consumed.clear();
    consumed.putAll(sizes);
    tails.clear();
    tails.putAll(lastLines);
    importedPrints.clear();
    importedPrints.putAll(impPrints);
    imported.clear();
    imported.putAll(dedups);
    broken.clear();
    broken.addAll(bad);
    brokenImports.clear();
    brokenImports.addAll(badImports);
    claimed.clear();
    rebuildNeeded = false;
    return true;
  }

  /**
   * Brings the store up to date with every file: new lines another client appended are applied in order.
   * Anything that is not a plain append -- an imported file appearing or changing, an events file whose
   * last-read line is no longer where it was (shrunk or replaced), or new lines that do not decode --
   * rebuilds the whole store from disk instead, so a read never starts in the middle of a line.
   */
  void sync() throws IOException { // package-private only so a test can call it off the journal thread and see it refused
    ioCheck();
    if (failure != null) return;
    if (rebuildNeeded || store == null) {
      rebuild();
      return;
    }
    List<String> imps = JournalFile.importedAccounts(dir);
    if (!imps.equals(new ArrayList<>(importedPrints.keySet()))) {
      rebuild(); // another client ran its import (or an imported file was removed)
      return;
    }
    for (String a : imps) {
      if (!JournalFile.fingerprint(importedFile(a)).equals(importedPrints.get(a))) { // grown, shrunk or replaced
        rebuild();
        return;
      }
    }
    List<String> accounts = JournalFile.accounts(dir);
    for (String a : consumed.keySet()) {
      if (!accounts.contains(a)) {
        rebuild();
        return;
      }
    }
    for (String a : accounts) {
      if (broken.contains(a)) continue;
      Filepath f = file(a);
      long size = JournalFile.size(f);
      long have = consumed.getOrDefault(a, 0L);
      if (size == have) continue; // EVI never rewrites an events file, so an unchanged length is an unchanged file
      // Re-read the last line already applied together with what follows it. If those bytes are no longer
      // where they were -- the file shrank, or was replaced by different content of any length -- it was
      // not appended to, and the store is rebuilt from disk rather than read on from the middle of a line.
      byte[] tail = tails.getOrDefault(a, new byte[0]);
      byte[] b = JournalFile.readComplete(f, have - tail.length);
      if (b.length < tail.length || !Arrays.equals(b, 0, tail.length, tail, 0, tail.length)) {
        rebuild();
        return;
      }
      if (b.length == tail.length) continue; // only part of a line so far
      byte[] fresh = Arrays.copyOfRange(b, tail.length, b.length);
      try {
        var d = imported.get(a);
        for (JournalRecord r : decode(fresh)) if (d == null || !d.contains(r)) store.apply(r);
      } catch (RuntimeException e) {
        rebuild(); // re-read everything (an unreadable line marks only its own file) rather than drop the work in hand
        return;
      }
      consumed.put(a, have + fresh.length);
      tails.put(a, JournalFile.lastLine(fresh, fresh.length));
    }
  }

  /** The Store's journal: each record goes to its account's file, or nowhere. Never a shared file. */
  private void write(JournalRecord r) {
    ioCheck();
    String account;
    if (r instanceof PacketRecord) account = ((PacketRecord) r).packet.account;
    else if (r instanceof PurchaseRecorded) account = ((PurchaseRecorded) r).account;
    else if (markAccount != null && (r instanceof PersonalUse || r instanceof PositionClosed))
      account = ownerOr(r instanceof PersonalUse ? ((PersonalUse) r).buyId : ((PositionClosed) r).buyId, markAccount);
    else if (markAccount != null && r instanceof PersonalUseItem) account = markAccount;
    // A history file the player imported, or took back out (2 Dec 2026): kept in the file of the character that did it.
    else if (markAccount != null && (r instanceof FlipsImported || r instanceof FlipsImportRemoved)) account = markAccount;
    else throw new JournalException("A " + r.type() + " record names no account; the plugin journal does not write it yet");
    if (!Packet.id(account)) throw new JournalException("Invalid account");
    if (broken.contains(account)) throw new JournalException(text("this-account-s"));
    Filepath f = file(account);
    try {
      if (claimed.add(account)) {
        String saved = JournalFile.recoverTail(f, clock.getAsLong());
        if (saved != null) log.accept("EVI journal: an interrupted last line was saved to " + saved);
      }
      String line = JournalCodec.encodeLine(r) + "\n";
      long size = JournalFile.append(f, line, consumed.getOrDefault(account, 0L));
      consumed.put(account, size);
      tails.put(account, line.getBytes(StandardCharsets.UTF_8));
    } catch (JournalFile.ConcurrentWrite e) {
      rebuildNeeded = true;
      claimed.remove(account);
      throw e;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** The account whose offer {@code buyId} names (resolved through the login-time aliases), else {@code fallback}. */
  private String ownerOr(String buyId, String fallback) {
    if (store != null && buyId != null) {
      String id = store.resolve(buyId);
      for (Offer o : store.offers()) if (o.offerId.equals(id) && Packet.id(o.account)) return o.account;
    }
    return fallback;
  }

  private void ingest(String json, long now) {
    ioCheck();
    if (failure != null) return;
    JsonElement el;
    Packet p;
    try {
      el = parser.apply(json);
      p = Packet.validate(el);
    } catch (RuntimeException e) {
      log.accept("EVI journal: refused a packet: " + e.getMessage());
      return;
    }
    // The import never costs the packet that triggered it: whatever it throws -- an I/O failure, a bug, or
    // an Error such as OutOfMemoryError on a huge file -- the packet is journalled next. An Error is not
    // retried this session (the same file would most likely do it again); switching the setting on resets it.
    try {
      journalPacket(p, el, now);
    } finally {
      tellHealth(p.account);
    }
  }

  /**
   * What the sidebar says about one character's journal, or null when there is nothing to say. Until 12 Nov 2026 both
   * failures were silent: a file with an unreadable line, and a file past 100 MB, each refuse every new packet, and only
   * the client log said so -- EVI went on suggesting while recording nothing. ASCII; states facts, promises nothing.
   */
  static String healthText(boolean unreadable, long sizeBytes) {
    if (unreadable)
      return text("cannot-read-part");
    if (sizeBytes > JournalFile.MAX_BYTES)
      return text("this-character-s");
    if (sizeBytes >= (long) (JournalFile.MAX_BYTES * NEARLY_FULL))
      return "This character's trade record is " + Math.min(99, sizeBytes * 100 / JournalFile.MAX_BYTES)
        + "% full. Nothing is lost yet; please check for an EVI update before it fills.";
    return null;
  }

  /** Sets the listener for {@link #healthText}; told once per change, from the journal thread. */
  public void onHealthNotice(Consumer<String> listener) { healthNotice = listener; }

  private void tellHealth(String account) {
    try {
      String text = healthText(broken.contains(account), consumed.getOrDefault(account, 0L));
      if (healthSent && Objects.equals(text, healthShown)) return;
      healthSent = true;
      healthShown = text;
      Consumer<String> l = healthNotice;
      if (l != null) l.accept(text);
    } catch (RuntimeException e) { // a notice must never cost a packet
      log.accept("EVI journal: could not report the journal's state: " + e);
    }
  }

  private void journalPacket(Packet p, JsonElement el, long now) {
    try {
      sync();
      if (store == null) return;
      for (int attempt = 0; ; attempt++) {
        try {
          store.ingest(el, now);
          return;
        } catch (JournalFile.ConcurrentWrite e) {
          if (attempt >= 2) throw e;
          sync(); // another process wrote: re-read, then try again on the current state
        }
      }
    } catch (JournalException e) {
      log.accept("EVI journal: refused a packet: " + e.getMessage());
    } catch (IOException | RuntimeException e) {
      log.accept("EVI journal: could not journal a packet: " + e);
    }
  }

}
