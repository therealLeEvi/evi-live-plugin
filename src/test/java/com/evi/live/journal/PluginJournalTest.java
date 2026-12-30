package com.evi.live.journal;

import com.evi.live.TestFiles;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import net.runelite.client.util.Filepath;

/**
 * The plugin's own journal (PluginJournal / JournalFile / BridgeImport): persistence, restart, two clients,
 * the opt-in import, the developer comparison, and the thread rule. Every check asserts a VALUE -- a line
 * byte for byte, a state field for field, a count -- and each section was proven by breaking the code it
 * covers and watching it fail (see the sabotage list in the stage report).
 *
 * <p>Uses only SYNTHETIC data: the public golden transcripts and packets written below. Temporary folders
 * are created under the system temp directory and deleted afterwards. (They come from
 * TestFiles.tempDir, and every file is read and written through Filepath; the plugin itself only ever uses getPluginDirectory().)
 */
public final class PluginJournalTest {
  static final String A = "a1".repeat(32);
  static final String B = "b2".repeat(32);
  static final long T0 = 1789992000000L;
  static final List<String> threadNames = Collections.synchronizedList(new ArrayList<>());
  static final List<String> logs = Collections.synchronizedList(new ArrayList<>());
  static int checks;

  static void check(boolean ok, String message) {
    if (!ok) throw new AssertionError(message);
    checks++;
  }

  public static void main(String[] args) throws Exception {
    PluginJournal.ioThreadSeam = threadNames::add;
    try {
      roundTripOverPublicTranscripts();
      interruptedTailAndRestart();
      twoClientsInParallel();
      engineViewSeesOtherWriter();
      accountHandover();
      externalRewritesRebuild();
      replayReadsLineByLine();
      replayOrderImportedFirst();
      importedFileChangedRebuilds();
      importedFileShrunkOrReplacedRebuilds();
      fingerprintSeesEveryKindOfChange();
      pluginMarkSurvivesIdenticalImportedLine();
      concurrentWriteRetry();
      toggleHandsOver();
    } finally {
      PluginJournal.ioThreadSeam = null;
    }
    // Every file operation above ran on the journal's own thread, and nowhere else.
    List<String> names = new ArrayList<>(threadNames);
    check(names.size() > 100, "the thread seam saw only " + names.size() + " file operations");
    for (String n : names) check(PluginJournal.THREAD_NAME.equals(n), "a journal file operation ran on thread '" + n + "'");
    wrongThreadRefused();
    System.out.println("PASS: plugin journal (" + checks + " checks; " + names.size() + " file operations, all on " + PluginJournal.THREAD_NAME + ")");
  }

  // ------------------------------------------------------------------------------------------- helpers

  static Filepath tempRoot() throws Exception {
    return TestFiles.tempDir("evi-journal-test");
  }

  static PluginJournal journal(Filepath root, AtomicLong clock, BooleanSupplier importEnabled) {
    PluginJournal j = new PluginJournal(root, clock::get, ParityJson::parse, logs::add);
    j.start();
    return j;
  }

  static void stop(PluginJournal j) throws Exception {
    j.shutdown();
    check(j.awaitIdle(30000), "the journal thread did not finish its queued work");
  }

  static List<String> fileLines(Filepath root, String account) throws Exception {
    Filepath f = root.joinSegment(PluginJournal.JOURNAL_DIR).joinSegment(JournalFile.fileName(account));
    return f.exists() ? JournalFile.lines(JournalFile.readComplete(f, 0)) : new ArrayList<>();
  }

  static List<String> importedLines(Filepath root, String account) throws Exception {
    Filepath f = root.joinSegment(PluginJournal.JOURNAL_DIR).joinSegment(JournalFile.importedFileName(account));
    return f.exists() ? JournalFile.lines(JournalFile.readComplete(f, 0)) : new ArrayList<>();
  }

  /** Every offer a store holds, with its times: what a replay from the wrong offset gets wrong first. */
  static List<String> offers(Store s) {
    List<String> out = new ArrayList<>();
    for (Offer o : s.offers()) {
      out.add(o.offerId + "|" + o.account + "|" + o.session + "|" + o.state + "|" + o.filled + "|" + o.spent + "|" + o.firstSeen + "|"
        + o.updated + "|" + o.completedAt);
    }
    out.sort(null);
    return out;
  }

  /**
   * What is on disk, replayed the way the plugin defines it: per account in ascending order, the imported
   * file first, then the events file minus what the import already holds.
   */
  static Store diskReplay(Filepath root) throws Exception {
    Filepath dir = root.joinSegment(PluginJournal.JOURNAL_DIR);
    java.util.Set<String> accounts = new java.util.TreeSet<>(JournalFile.accounts(dir));
    accounts.addAll(JournalFile.importedAccounts(dir));
    List<JournalRecord> all = new ArrayList<>();
    for (String a : accounts) all.addAll(merge(decode(importedLines(root, a)), decode(fileLines(root, a))));
    return Store.replay(all, r -> {
      throw new IllegalStateException("a reference replay must not write");
    });
  }

  static int logsContaining(int from, String text) {
    int n = 0;
    synchronized (logs) {
      for (int i = from; i < logs.size(); i++) if (logs.get(i).contains(text)) n++;
    }
    return n;
  }

  static List<JournalRecord> decode(List<String> lines) {
    List<JournalRecord> out = new ArrayList<>();
    for (String l : lines) out.add(JournalCodec.decode(ParityJson.parse(l)));
    return out;
  }

  static Store replay(List<String> lines) {
    return Store.replay(decode(lines), r -> {
      throw new IllegalStateException("a reference replay must not write");
    });
  }

  /** Arrays sorted, object keys sorted: equal when two states hold the same things in any order. */
  static JsonElement canon(JsonElement e) {
    if (e == null || e.isJsonNull() || e.isJsonPrimitive()) return e;
    if (e.isJsonArray()) {
      List<JsonElement> items = new ArrayList<>();
      for (JsonElement x : e.getAsJsonArray()) items.add(canon(x));
      items.sort((x, y) -> String.valueOf(x).compareTo(String.valueOf(y)));
      JsonArray out = new JsonArray();
      for (JsonElement x : items) out.add(x);
      return out;
    }
    TreeMap<String, JsonElement> sorted = new TreeMap<>();
    for (Map.Entry<String, JsonElement> en : e.getAsJsonObject().entrySet()) sorted.put(en.getKey(), canon(en.getValue()));
    JsonObject out = new JsonObject();
    for (Map.Entry<String, JsonElement> en : sorted.entrySet()) out.add(en.getKey(), en.getValue());
    return out;
  }

  /** The trading content of a state: everything but the live-connection view, which differs by design. */
  static JsonElement trading(StoreState s) {
    JsonObject o = ParityJson.state(s);
    for (String k : new String[]{"sessions", "active", "occupied", "serverTime"}) o.remove(k);
    return canon(o);
  }

  static String account(String line) {
    JournalRecord r = JournalCodec.decode(ParityJson.parse(line));
    return ((JournalRecord.PacketRecord) r).packet.account;
  }

  // ---- a synthetic client: eight slots, packets exactly as EviLivePlugin.enqueue writes them

  static JsonObject offer(int slot, String id, String state, int itemId, String name, long price, long total, long filled, long spent,
                          boolean knownStart, int ticks) {
    JsonObject o = new JsonObject();
    o.addProperty("slot", slot);
    o.addProperty("itemId", itemId);
    o.addProperty("total", total);
    o.addProperty("filled", filled);
    o.addProperty("price", price);
    o.addProperty("spent", spent);
    o.addProperty("offerId", id);
    o.addProperty("state", state);
    o.addProperty("name", name);
    o.addProperty("knownStart", knownStart);
    o.addProperty("ticksToFill", ticks);
    return o;
  }

  static final class Client {
    final String session, account;
    final JsonObject[] slots = new JsonObject[8];
    long seq;
    final List<long[]> times = new ArrayList<>(); // {ts, now} per packet
    final List<String> packets = new ArrayList<>();

    Client(String session, String account) {
      this.session = session;
      this.account = account;
      for (int i = 0; i < 8; i++) empty(i, session + "-e" + i);
    }

    Client empty(int slot, String id) {
      slots[slot] = offer(slot, id, "EMPTY", 0, "", 0, 0, 0, 0, false, -1);
      return this;
    }

    Client set(JsonObject o) {
      slots[o.get("slot").getAsInt()] = o;
      return this;
    }

    /** n packets of a buy in slot 7 filling one unit at a time: each one changes something, so each is journalled. */
    Client sendAll(long ts, int n) {
      for (int i = 0; i < n; i++) {
        set(offer(7, session + "-b7", "BUYING", 1515, "Yew logs", 300, 100, i, 300L * i, true, i == 0 ? -1 : 3));
        send(ts + i * 1000L, true);
      }
      return this;
    }

    void send(long ts, boolean loggedIn) {
      JsonObject p = new JsonObject();
      p.addProperty("version", 1);
      p.addProperty("session", session);
      p.addProperty("account", account);
      p.addProperty("seq", ++seq);
      p.addProperty("ts", ts);
      p.addProperty("loggedIn", loggedIn);
      JsonArray offers = new JsonArray();
      if (loggedIn) for (JsonObject o : slots) offers.add(o.deepCopy());
      p.add("offers", offers);
      packets.add(p.toString());
      times.add(new long[]{ts, ts + 200});
    }
  }

  /** Account A, first session: a whip flip (all 10 bought and sold), then a nature-rune buy left part-filled, then logout. */
  static Client streamA() {
    Client c = new Client("sa1", A);
    c.send(T0, true);
    c.set(offer(0, "sa1-b1", "BUYING", 4151, "Abyssal whip", 1_500_000, 10, 0, 0, true, -1)).send(T0 + 60_000, true);
    c.set(offer(0, "sa1-b1", "BOUGHT", 4151, "Abyssal whip", 1_500_000, 10, 10, 15_000_000, true, 40)).send(T0 + 120_000, true);
    c.empty(0, "sa1-e0b").set(offer(1, "sa1-s1", "SELLING", 4151, "Abyssal whip", 1_600_000, 10, 0, 0, true, -1)).send(T0 + 180_000, true);
    c.set(offer(1, "sa1-s1", "SOLD", 4151, "Abyssal whip", 1_600_000, 10, 10, 16_000_000, true, 30)).send(T0 + 240_000, true);
    c.set(offer(2, "sa1-b2", "BUYING", 561, "Nature rune", 100, 1000, 300, 30_000, true, 5)).send(T0 + 300_000, true);
    c.send(T0 + 310_000, false);
    return c;
  }

  /** Account A again after a relog: the plugin gives every offer a NEW id, so both carry-overs must be linked. */
  static Client streamA2() {
    Client c = new Client("sa2", A);
    c.set(offer(1, "sa2-s1", "SOLD", 4151, "Abyssal whip", 1_600_000, 10, 10, 16_000_000, false, -1));
    c.set(offer(2, "sa2-b2", "BUYING", 561, "Nature rune", 100, 1000, 500, 50_000, false, -1)).send(T0 + 600_000, true);
    c.set(offer(2, "sa2-b2", "BOUGHT", 561, "Nature rune", 100, 1000, 1000, 100_000, false, -1)).send(T0 + 660_000, true);
    return c;
  }

  /** Account B: two chestplates bought and sold, then dragon bones bought and held. */
  static Client streamB() {
    Client c = new Client("sb1", B);
    c.send(T0 + 5_000, true);
    c.set(offer(0, "sb1-b1", "BUYING", 11832, "Bandos chestplate", 20_000_000, 2, 0, 0, true, -1)).send(T0 + 65_000, true);
    c.set(offer(0, "sb1-b1", "BOUGHT", 11832, "Bandos chestplate", 20_000_000, 2, 2, 40_000_000, true, 100)).send(T0 + 125_000, true);
    c.empty(0, "sb1-e0b").set(offer(3, "sb1-s1", "SELLING", 11832, "Bandos chestplate", 21_000_000, 2, 0, 0, true, -1)).send(T0 + 185_000, true);
    c.set(offer(3, "sb1-s1", "SOLD", 11832, "Bandos chestplate", 21_000_000, 2, 2, 42_000_000, true, 20)).send(T0 + 245_000, true);
    c.set(offer(4, "sb1-b4", "BUYING", 536, "Dragon bones", 3000, 100, 0, 0, true, -1)).send(T0 + 305_000, true);
    c.set(offer(4, "sb1-b4", "BOUGHT", 536, "Dragon bones", 3000, 100, 100, 300_000, true, 10)).send(T0 + 365_000, true);
    return c;
  }

  /** Feeds a client's packets to a journal and to a reference store, with the same clock. */
  static void feed(Client c, int from, int to, PluginJournal j, AtomicLong clock, Store ref) {
    for (int i = from; i < to; i++) {
      long now = c.times.get(i)[1];
      clock.set(now);
      if (j != null) j.offerPacket(c.packets.get(i));
      if (ref != null) ref.ingest(ParityJson.parse(c.packets.get(i)), now);
    }
  }

  // --------------------------------------------------------------------------------------------- tests

  /**
   * Every public golden transcript's packets, through the file-backed journal and through an in-memory
   * Store: the same lines byte for byte, each in its own account's file; the same live state; and after a
   * restart, the same state again.
   */
  static void roundTripOverPublicTranscripts() throws Exception {
    String index = ParityJson.readText("/parity/transcripts/index.txt");
    check(index != null, "parity/transcripts/index.txt missing");
    int transcripts = 0, packets = 0, lines = 0, multiAccount = 0;
    for (String name : index.split("\n")) {
      if (name.isBlank()) continue;
      JsonObject t = ParityJson.read("/parity/transcripts/" + name.trim() + ".json.gz").getAsJsonObject();
      Filepath root = tempRoot();
      AtomicLong clock = new AtomicLong();
      PluginJournal j = journal(root, clock, () -> false);
      List<String> refLines = new ArrayList<>();
      Store ref = new Store(r -> refLines.add(JournalCodec.encodeLine(r)));
      long last = 0;
      for (JsonElement s : t.getAsJsonArray("steps")) {
        JsonObject step = s.getAsJsonObject();
        if (!step.has("request")) continue;
        JsonObject req = step.getAsJsonObject("request");
        if (!"POST".equals(req.get("method").getAsString()) || !"/api/events".equals(req.get("path").getAsString())) continue;
        if (!req.has("auth") || !"plugin".equals(req.get("auth").getAsString())) continue;
        long at = step.get("at").getAsLong();
        int repeat = step.has("repeat") ? step.get("repeat").getAsInt() : 1;
        for (int k = 0; k < repeat; k++) {
          clock.set(at);
          j.offerPacket(req.get("body").toString());
          try {
            ref.ingest(req.get("body"), at);
          } catch (JournalException ignored) {
            // refused by both
          }
          packets++;
        }
        last = Math.max(last, at);
      }
      check(j.awaitIdle(30000), name + ": journal did not drain");
      final long when = last;
      // The same live state as the in-memory store, field for field and in the same order.
      JsonObject live = j.call(st -> ParityJson.state(st.state(when)));
      check(live.equals(ParityJson.state(ref.state(when))), name + ": the file-backed journal's live state differs from the in-memory store's");
      // Each account's file holds exactly that account's lines, in order, byte for byte.
      Map<String, List<String>> byAccount = new TreeMap<>();
      for (String l : refLines) byAccount.computeIfAbsent(account(l), k -> new ArrayList<>()).add(l);
      List<String> files = new ArrayList<>();
      for (String a : byAccount.keySet()) files.add(a);
      Filepath dir = root.joinSegment(PluginJournal.JOURNAL_DIR);
      check(JournalFile.accounts(dir).equals(files), name + ": journal files " + JournalFile.accounts(dir) + ", expected " + files);
      for (Map.Entry<String, List<String>> e : byAccount.entrySet()) {
        check(fileLines(root, e.getKey()).equals(e.getValue()), name + ": " + JournalFile.fileName(e.getKey()) + " differs from the store's own lines");
        lines += e.getValue().size();
      }
      if (byAccount.size() > 1) multiAccount++;
      stop(j);
      // Restart: a new journal over the same folder replays to the same state.
      PluginJournal k = journal(root, clock, () -> false);
      JsonObject reloaded = k.call(st -> ParityJson.state(st.state(when)));
      check(canon(reloaded).equals(canon(ParityJson.state(replay(refLines).state(when)))), name + ": the reloaded journal differs from a replay of the same lines");
      check(k.failure() == null, name + ": reload failed");
      stop(k);
      root.deleteRecursively();
      transcripts++;
    }
    check(transcripts >= 30 && lines > 50 && multiAccount >= 1, "too little coverage: " + transcripts + " transcripts, " + lines + " lines, " + multiAccount + " multi-account");
    System.out.println("  round trip: " + transcripts + " public transcripts, " + packets + " packets, " + lines + " journal lines byte-identical; reload equal");
  }

  /** A crash mid-line: the reload ignores the cut line; the next write saves it aside and cuts it, like store.mjs. */
  static void interruptedTailAndRestart() throws Exception {
    Filepath root = tempRoot();
    AtomicLong clock = new AtomicLong();
    Client a = streamA();
    List<String> refLines = new ArrayList<>();
    Store ref = new Store(r -> refLines.add(JournalCodec.encodeLine(r)));
    PluginJournal j = journal(root, clock, () -> false);
    feed(a, 0, 4, j, clock, ref);
    stop(j);
    List<String> firstHalf = new ArrayList<>(refLines);
    check(fileLines(root, A).equals(firstHalf) && firstHalf.size() == 4, "first half not persisted: " + fileLines(root, A).size() + " lines");
    String cut = "{\"type\":\"packet\",\"received\":17899";
    Filepath f = root.joinSegment(PluginJournal.JOURNAL_DIR).joinSegment(JournalFile.fileName(A));
    JournalFile.appendText(f, cut);
    PluginJournal k = journal(root, clock, () -> false);
    long t = a.times.get(3)[1];
    JsonObject reloaded = k.call(st -> ParityJson.state(st.state(t)));
    check(canon(reloaded).equals(canon(ParityJson.state(replay(firstHalf).state(t)))), "reload with a cut last line differs from the complete lines");
    feed(a, 4, a.packets.size(), k, clock, ref);
    check(k.awaitIdle(30000), "drain");
    check(fileLines(root, A).equals(refLines), "after recovery the file is not exactly the store's lines");
    byte[] raw = JournalFile.readAll(f);
    check(raw.length > 0 && raw[raw.length - 1] == '\n', "the journal does not end in a complete line");
    List<String> tails = new ArrayList<>();
    try (java.util.stream.Stream<Filepath> s = root.joinSegment(PluginJournal.JOURNAL_DIR).walk(1)) {
      s.forEach(p -> {
        if (p.getFileName().startsWith("interrupted-tail-")) tails.add(p.getFileName());
      });
    }
    check(tails.size() == 1, "expected one saved tail, found " + tails);
    String saved = new String(JournalFile.readAll(root.joinSegment(PluginJournal.JOURNAL_DIR).joinSegment(tails.get(0))), StandardCharsets.UTF_8);
    check(saved.equals(cut), "the saved tail is not the cut line: " + saved);
    stop(k);
    PluginJournal m = journal(root, clock, () -> false);
    long end = a.times.get(a.times.size() - 1)[1];
    JsonObject again = m.call(st -> ParityJson.state(st.state(end)));
    check(canon(again).equals(canon(ParityJson.state(replay(refLines).state(end)))), "second restart differs");
    StoreState st = m.call(s -> s.state(end));
    check(st.autoFlips.size() == 1 && st.autoOpenPositions.isEmpty(), "restart lost the whip flip or a position: " + st.autoFlips.size() + " flips, " + st.autoOpenPositions.size() + " open");
    stop(m);
    root.deleteRecursively();
  }

  /** Two clients (two journals, one folder), two accounts, writing at the same time. */
  static void twoClientsInParallel() throws Exception {
    for (int round = 0; round < 5; round++) {
      Filepath root = tempRoot();
      AtomicLong c1 = new AtomicLong(), c2 = new AtomicLong();
      PluginJournal j1 = journal(root, c1, () -> false);
      PluginJournal j2 = journal(root, c2, () -> false);
      Client a = streamA(), b = streamB();
      List<String> linesA = new ArrayList<>(), linesB = new ArrayList<>();
      Store refA = new Store(r -> linesA.add(JournalCodec.encodeLine(r)));
      Store refB = new Store(r -> linesB.add(JournalCodec.encodeLine(r)));
      Thread ta = new Thread(() -> feed(a, 0, a.packets.size(), j1, c1, refA), "Client");
      Thread tb = new Thread(() -> feed(b, 0, b.packets.size(), j2, c2, refB), "Client");
      ta.start();
      tb.start();
      ta.join();
      tb.join();
      check(j1.awaitIdle(30000) && j2.awaitIdle(30000), "drain");
      check(fileLines(root, A).equals(linesA), "round " + round + ": account A's file is not exactly A's lines");
      check(fileLines(root, B).equals(linesB), "round " + round + ": account B's file is not exactly B's lines");
      // Each client also sees what the OTHER wrote, without writing anything itself first.
      List<String> both = new ArrayList<>(linesA);
      both.addAll(linesB);
      long t = T0 + 400_000;
      JsonElement expected = trading(replay(both).state(t));
      check(trading(j1.call(s -> s.state(t))).equals(expected), "round " + round + ": client 1 does not see client 2's trades");
      check(trading(j2.call(s -> s.state(t))).equals(expected), "round " + round + ": client 2 does not see client 1's trades");
      StoreState st = j1.call(s -> s.state(t));
      check(Profit.sinceAllAccounts(st, null).trades == 2, "machine-wide profit line should count both accounts' flips");
      stop(j1);
      stop(j2);
      root.deleteRecursively();
    }
  }

  /**
   * DEVELOPER SHADOW MODE's door (S3, 8 Oct verifier): {@link PluginJournal#engineView} catches up with EVERY file before it
   * answers, as a packet would. Client 2 writes account B's trades to the shared folder AFTER client 1 started and while client 1
   * receives nothing: client 1's view must hold them -- read from B's file at the moment of the view, not the state it loaded at
   * start.
   */
  static void engineViewSeesOtherWriter() throws Exception {
    Filepath root = tempRoot();
    AtomicLong c1 = new AtomicLong(), c2 = new AtomicLong();
    PluginJournal j1 = journal(root, c1, () -> false);
    long t = T0 + 400_000;
    PluginJournal.EngineView before = j1.engineView(t).get(30, TimeUnit.SECONDS);
    check(before != null && before.offers.isEmpty() && before.accounts == 0, "setup: client 1 starts on an empty folder");
    PluginJournal j2 = journal(root, c2, () -> false);
    Client b = streamB();
    List<String> linesB = new ArrayList<>();
    feed(b, 0, b.packets.size(), j2, c2, new Store(r -> linesB.add(JournalCodec.encodeLine(r))));
    check(j2.awaitIdle(30000), "drain");
    check(fileLines(root, B).equals(linesB) && !linesB.isEmpty(), "setup: client 2 wrote account B's file");
    PluginJournal.EngineView view = j1.engineView(t).get(30, TimeUnit.SECONDS);
    JsonElement expected = trading(replay(linesB).state(t));
    check(view != null && trading(view.state).equals(expected) && view.offers.size() == replay(linesB).offers().size() && !view.offers.isEmpty() && view.accounts == 1,
      "the engine's view must include what ANOTHER writer appended since (it syncs first): " + (view == null ? "null" : view.offers.size() + " offers, " + view.accounts + " accounts"));
    stop(j1);
    stop(j2);
    root.deleteRecursively();
  }

  /**
   * One account moves between clients: client 1 trades on A and logs out, client 2 (started before any of
   * that was written) logs in to A. Client 2 must read client 1's lines before it writes, or the relog's
   * new offer ids could not be linked to the offers they continue.
   */
  static void accountHandover() throws Exception {
    Filepath root = tempRoot();
    AtomicLong c1 = new AtomicLong(), c2 = new AtomicLong();
    PluginJournal j2 = journal(root, c2, () -> false);
    check(j2.awaitIdle(30000), "drain");
    PluginJournal j1 = journal(root, c1, () -> false);
    Client a = streamA(), a2 = streamA2();
    List<String> refLines = new ArrayList<>();
    Store ref = new Store(r -> refLines.add(JournalCodec.encodeLine(r)));
    feed(a, 0, a.packets.size(), j1, c1, ref);
    check(j1.awaitIdle(30000), "drain");
    feed(a2, 0, a2.packets.size(), j2, c2, ref);
    check(j2.awaitIdle(30000), "drain");
    long t = T0 + 700_000;
    StoreState st = j2.call(s -> s.state(t));
    check(st.linkedLoginOffers == 2, "client 2 linked " + st.linkedLoginOffers + " login offers, expected 2 (the sale and the rune buy)");
    check(trading(st).equals(trading(ref.state(t))), "client 2's state differs from one store that saw every packet");
    check(fileLines(root, A).equals(refLines), "the handed-over account's file is not exactly the store's lines");
    stop(j1);
    stop(j2);
    root.deleteRecursively();
  }

  /** A synthetic bridge journal: both accounts' packets interleaved, plus records of every other kind. */
  static final class BridgeJournal {
    final List<String> lines = new ArrayList<>();
    final List<String> owner = new ArrayList<>(); // A, B or "" (names no account), per line
    final Store store = new Store(r -> lines.add(JournalCodec.encodeLine(r)));

    void tag(String who) {
      while (owner.size() < lines.size()) owner.add(who);
    }

    List<String> of(String who) {
      List<String> out = new ArrayList<>();
      for (int i = 0; i < lines.size(); i++) if (owner.get(i).equals(who)) out.add(lines.get(i));
      return out;
    }

    static BridgeJournal build() {
      BridgeJournal bj = new BridgeJournal();
      Client a = streamA(), a2 = streamA2(), b = streamB();
      for (int i = 0; i < Math.max(a.packets.size(), b.packets.size()); i++) {
        if (i < b.packets.size()) {
          feed(b, i, i + 1, null, new AtomicLong(), bj.store);
          bj.tag(B);
        }
        if (i < a.packets.size()) {
          feed(a, i, i + 1, null, new AtomicLong(), bj.store);
          bj.tag(A);
        }
      }
      feed(a2, 0, a2.packets.size(), null, new AtomicLong(), bj.store);
      bj.tag(A);
      long now = T0 + 700_000;
      JsonObject rec = new JsonObject();
      rec.addProperty("itemId", 2);
      rec.addProperty("name", "Steel cannonball");
      rec.addProperty("quantity", 100);
      rec.addProperty("unitPrice", 5);
      rec.addProperty("at", T0 + 50_000);
      rec.addProperty("account", A);
      StoreReview.recordPurchase(bj.store, rec, now);
      bj.tag(A);
      bj.store.closePosition("sb1-b4", "used", now);
      bj.tag(B);
      StoreReview.markPersonalUseItem(bj.store, 1038, true, null);
      bj.tag("");
      bj.store.markPersonalUse("sa2-b2", true); // named by its relog id: the import must resolve it to A
      bj.tag(A);
      return bj;
    }
  }

  /** What the journal replays for one account: its imported records, then its own minus the packets the import already holds. */
  static List<JournalRecord> merge(List<JournalRecord> imported, List<JournalRecord> existing) {
    BridgeImport.Dedup d = BridgeImport.Dedup.of(imported);
    List<JournalRecord> out = new ArrayList<>(imported);
    for (JournalRecord r : existing) if (!d.contains(r)) out.add(r);
    return out;
  }

  /** The events file of a test account, written whole (as something outside EVI might). */
  static void writeLines(Filepath f, List<String> lines) throws Exception {
    StringBuilder sb = new StringBuilder();
    for (String l : lines) sb.append(l).append('\n');
    f.write(sb.toString().getBytes(StandardCharsets.UTF_8));
  }

  /**
   * An events file changed by anything but an append is re-read whole, never read on from the middle: one
   * that shrank, one replaced by different content of greater length, and one that gained a line that does
   * not decode (that file is then left out, and the packet in hand -- another account's -- is still kept).
   */
  static void externalRewritesRebuild() throws Exception {
    Client a = streamA();
    List<String> ref = new ArrayList<>();
    feed(a, 0, 4, null, new AtomicLong(), new Store(r -> ref.add(JournalCodec.encodeLine(r))));
    check(ref.size() == 4, "setup: " + ref.size() + " reference lines");
    Filepath root = tempRoot();
    AtomicLong clock = new AtomicLong();
    PluginJournal j = journal(root, clock, () -> false);
    feed(a, 0, 3, j, clock, null);
    check(j.awaitIdle(30000) && fileLines(root, A).equals(ref.subList(0, 3)), "setup: the first three lines");
    check(j.call(PluginJournalTest::offers).equals(offers(replay(ref.subList(0, 3)))), "setup: the store");
    Filepath f = root.joinSegment(PluginJournal.JOURNAL_DIR).joinSegment(JournalFile.fileName(A));
    // 1. Shrunk to two lines.
    writeLines(f, ref.subList(0, 2));
    check(j.call(PluginJournalTest::offers).equals(offers(replay(ref.subList(0, 2)))), "a file that shrank was not re-read whole");
    // 2. Replaced: the second line (the store's last-read line) now says the whip buy started a second later
    //    -- same length -- and a further line follows. Read on from the old length, the store would apply only
    //    the new line and keep the old start time.
    String ts = "\"ts\":" + a.times.get(1)[0] + ",";
    String moved = "\"ts\":" + (a.times.get(1)[0] + 1000) + ",";
    check(ref.get(1).split(java.util.regex.Pattern.quote(ts), -1).length == 2 && ts.length() == moved.length(), "setup: the second line's ts");
    List<String> replaced = new ArrayList<>(ref.subList(0, 3));
    replaced.set(1, ref.get(1).replace(ts, moved));
    writeLines(f, replaced);
    List<String> expect = j.call(PluginJournalTest::offers);
    check(expect.equals(offers(replay(replaced))) && !expect.equals(offers(replay(ref.subList(0, 3)))),
      "a file replaced by different, longer content was read on from the middle instead of re-read whole");
    // 3. A line that does not decode, appended by another writer: A's file is left out and logged; B's packets are kept.
    List<String> health = new java.util.concurrent.CopyOnWriteArrayList<>();
    j.onHealthNotice(m -> health.add(String.valueOf(m)));
    JournalFile.appendText(f, "{not json\n");
    Client b = streamB();
    List<String> lb = new ArrayList<>();
    int from = logs.size();
    feed(b, 0, 2, j, clock, new Store(r -> lb.add(JournalCodec.encodeLine(r))));
    check(j.awaitIdle(30000), "drain");
    check(fileLines(root, B).equals(lb) && lb.size() == 2, "a packet for B was dropped because A's file gained an unreadable line");
    check(logsContaining(from, JournalFile.fileName(A) + " has an unreadable line") == 1, "the unreadable line was not logged once: " + logs.subList(from, logs.size()));
    check(j.call(PluginJournalTest::offers).equals(offers(replay(lb))), "A's unreadable file must be left out and B's packets kept");
    // 12 Nov 2026: the sidebar is TOLD. B's journal is healthy (nothing to say); the next packet for A, whose
    // file cannot be read and so takes no new trade, says so instead of leaving it to the client log.
    check(health.isEmpty(), "a healthy journal has nothing new to say (it was healthy before the listener came): " + health);
    feed(a, 3, 4, j, clock, null);
    check(j.awaitIdle(30000), "drain");
    check(health.size() == 1 && health.get(0).startsWith("EVI cannot read part of this character's trade record, so new trades are not being recorded"),
      "an unreadable journal must reach the sidebar, once: " + health);
    long cap = JournalFile.MAX_BYTES;
    check(PluginJournal.healthText(false, 0) == null && PluginJournal.healthText(false, cap * 79 / 100) == null, "under 80% full: nothing to say");
    check("This character's trade record is 80% full. Nothing is lost yet; please check for an EVI update before it fills.".equals(PluginJournal.healthText(false, cap * 80 / 100)),
      "from 80% the share is stated: " + PluginJournal.healthText(false, cap * 80 / 100));
    check(PluginJournal.healthText(false, cap).contains("99% full"), "exactly at the cap an append still succeeds, so it is not called full: " + PluginJournal.healthText(false, cap));
    check(PluginJournal.healthText(false, cap + 1).startsWith("This character's trade record is full (100 MB), so new trades are not being recorded"), "past the cap: full");
    check(PluginJournal.healthText(true, 5).startsWith("EVI cannot read part"), "unreadable wins over size");
    stop(j);
    root.deleteRecursively();
  }

  /**
   * The replay order is the account's imported file FIRST, then its events file: a relog session in the
   * events file (new offer ids, knownStart false) links to the offers its imported history holds only in
   * that order. Pinned at startup and when the imported file appears under a running journal.
   */
  static void replayOrderImportedFirst() throws Exception {
    Client a = streamA(), a2 = streamA2();
    List<String> all = new ArrayList<>();
    Store ref = new Store(r -> all.add(JournalCodec.encodeLine(r)));
    feed(a, 0, a.packets.size(), null, new AtomicLong(), ref);
    int nA = all.size();
    feed(a2, 0, a2.packets.size(), null, new AtomicLong(), ref);
    List<String> bridgePart = new ArrayList<>(all.subList(0, nA)), pluginPart = new ArrayList<>(all.subList(nA, all.size()));
    long t = T0 + 700_000;
    check(nA == 7 && pluginPart.size() == 2 && ref.state(t).linkedLoginOffers == 2, "setup: " + nA + "/" + pluginPart.size() + " lines");
    List<String> eventsFirst = new ArrayList<>(pluginPart);
    eventsFirst.addAll(bridgePart);
    check(replay(eventsFirst).state(t).linkedLoginOffers == 0 && !offers(replay(eventsFirst)).equals(offers(ref)),
      "setup: replayed events-first the relog must link nothing, or this test cannot see the order");
    Filepath root = tempRoot();
    Filepath dir = root.joinSegment(PluginJournal.JOURNAL_DIR);
    dir.createDirectories();
    writeLines(dir.joinSegment(JournalFile.importedFileName(A)), bridgePart);
    writeLines(dir.joinSegment(JournalFile.fileName(A)), pluginPart);
    AtomicLong clock = new AtomicLong();
    PluginJournal j = journal(root, clock, () -> false);
    StoreState st = j.call(s -> s.state(t));
    check(st.linkedLoginOffers == 2, "at startup the relog linked " + st.linkedLoginOffers + " offers, expected 2 (imported file replayed first)");
    check(j.call(PluginJournalTest::offers).equals(offers(ref)) && trading(st).equals(trading(ref.state(t))),
      "at startup the store is not the imported history followed by the events file");
    stop(j);
    root.deleteRecursively();
    // The imported file appears while a journal runs (another client's import): the rebuild keeps the order.
    Filepath root2 = tempRoot();
    Filepath dir2 = root2.joinSegment(PluginJournal.JOURNAL_DIR);
    dir2.createDirectories();
    writeLines(dir2.joinSegment(JournalFile.fileName(A)), pluginPart);
    PluginJournal k = journal(root2, clock, () -> false);
    check(k.call(s -> s.state(t)).linkedLoginOffers == 0, "setup: the events file alone links nothing");
    writeLines(dir2.joinSegment(JournalFile.importedFileName(A)), bridgePart);
    StoreState st2 = k.call(s -> s.state(t));
    check(st2.linkedLoginOffers == 2 && k.call(PluginJournalTest::offers).equals(offers(ref)),
      "after the imported file appeared the relog linked " + st2.linkedLoginOffers + ", expected 2 (imported first)");
    stop(k);
    root2.deleteRecursively();
  }

  /**
   * An imported file that CHANGES SIZE while a journal runs (the list of files staying the same) is re-read:
   * the store is rebuilt from disk. Here the imported file first holds only the first four of A's bridge
   * lines, then all seven; the store must end up holding all seven, imported first.
   */
  static void importedFileChangedRebuilds() throws Exception {
    Client a = streamA(), a2 = streamA2();
    List<String> all = new ArrayList<>();
    Store ref = new Store(r -> all.add(JournalCodec.encodeLine(r)));
    feed(a, 0, a.packets.size(), null, new AtomicLong(), ref);
    int nA = all.size();
    feed(a2, 0, a2.packets.size(), null, new AtomicLong(), ref);
    List<String> bridgePart = new ArrayList<>(all.subList(0, nA)), pluginPart = new ArrayList<>(all.subList(nA, all.size()));
    List<String> partial = new ArrayList<>(bridgePart.subList(0, 4));
    List<String> partialThenPlugin = new ArrayList<>(partial);
    partialThenPlugin.addAll(pluginPart);
    check(nA == 7 && !offers(replay(partialThenPlugin)).equals(offers(ref)), "setup: four imported lines must hold less than seven");
    Filepath root = tempRoot();
    Filepath dir = root.joinSegment(PluginJournal.JOURNAL_DIR);
    dir.createDirectories();
    writeLines(dir.joinSegment(JournalFile.importedFileName(A)), partial);
    writeLines(dir.joinSegment(JournalFile.fileName(A)), pluginPart);
    AtomicLong clock = new AtomicLong();
    PluginJournal j = journal(root, clock, () -> false);
    check(j.call(PluginJournalTest::offers).equals(offers(replay(partialThenPlugin))), "setup: at startup the store holds the four imported lines, then the events file");
    writeLines(dir.joinSegment(JournalFile.importedFileName(A)), bridgePart); // same file name, new size
    long t = T0 + 700_000;
    check(j.call(PluginJournalTest::offers).equals(offers(ref)), "an imported file that grew was not re-read: the store still holds the old four lines");
    check(j.call(s -> s.state(t)).linkedLoginOffers == 2, "after the imported file grew the relog must link both carry-overs");
    stop(j);
    root.deleteRecursively();
  }

  /**
   * The imported file is written once and never changed by EVI -- but anything outside it can change it. Growth is
   * pinned above; here the file SHRINKS to its first four lines, and then is REPLACED by content of exactly the
   * same length (one packet's ts moved by a second). Both times the store must be rebuilt from what is on disk,
   * and both expectations are checked to differ from what the store held before, so neither passes by accident.
   */
  static void importedFileShrunkOrReplacedRebuilds() throws Exception {
    Client a = streamA(), a2 = streamA2();
    List<String> all = new ArrayList<>();
    Store ref = new Store(r -> all.add(JournalCodec.encodeLine(r)));
    feed(a, 0, a.packets.size(), null, new AtomicLong(), ref);
    int nA = all.size();
    feed(a2, 0, a2.packets.size(), null, new AtomicLong(), ref);
    List<String> bridgePart = new ArrayList<>(all.subList(0, nA)), pluginPart = new ArrayList<>(all.subList(nA, all.size()));
    Filepath root = tempRoot();
    Filepath dir = root.joinSegment(PluginJournal.JOURNAL_DIR);
    dir.createDirectories();
    Filepath imp = dir.joinSegment(JournalFile.importedFileName(A));
    writeLines(imp, bridgePart);
    writeLines(dir.joinSegment(JournalFile.fileName(A)), pluginPart);
    PluginJournal j = journal(root, new AtomicLong(), () -> false);
    check(j.call(PluginJournalTest::offers).equals(offers(ref)), "setup: at startup the store holds all seven imported lines, then the events file");
    // 1. SHRUNK to four lines.
    List<String> shrunk = new ArrayList<>(bridgePart.subList(0, 4));
    List<String> shrunkThenPlugin = new ArrayList<>(shrunk);
    shrunkThenPlugin.addAll(pluginPart);
    check(!offers(replay(shrunkThenPlugin)).equals(offers(ref)), "setup: four imported lines must hold less than seven");
    writeLines(imp, shrunk);
    check(j.call(PluginJournalTest::offers).equals(offers(replay(shrunkThenPlugin))), "an imported file that SHRANK was not re-read: the store still holds the old seven lines");
    // 2. REPLACED, same length: the second line says the whip buy started a second later.
    String ts = "\"ts\":" + a.times.get(1)[0] + ",", moved = "\"ts\":" + (a.times.get(1)[0] + 1000) + ",";
    List<String> replaced = new ArrayList<>(shrunk);
    replaced.set(1, shrunk.get(1).replace(ts, moved));
    check(shrunk.get(1).split(java.util.regex.Pattern.quote(ts), -1).length == 2 && !replaced.get(1).equals(shrunk.get(1))
      && String.join("\n", replaced).length() == String.join("\n", shrunk).length(), "setup: the replacement must change one ts and keep the file's length");
    List<String> replacedThenPlugin = new ArrayList<>(replaced);
    replacedThenPlugin.addAll(pluginPart);
    check(!offers(replay(replacedThenPlugin)).equals(offers(replay(shrunkThenPlugin))), "setup: the replaced file must replay differently");
    writeLines(imp, replaced);
    check(j.call(PluginJournalTest::offers).equals(offers(replay(replacedThenPlugin))),
      "an imported file REPLACED by content of the same length was not re-read: the store still holds the old start time");
    stop(j);
    root.deleteRecursively();
  }

  /**
   * The fingerprint the imported file is checked by, one component at a time, on a 1,000-byte file read through
   * 64-byte windows. Each change below is visible to exactly ONE component: the length (a middle line removed),
   * the head window (byte 10 changed), the tail window (the last line changed), and the modified time (a middle
   * byte changed, read with a later time). Dropping any component from the comparison fails the line that names it.
   * Unchanged, it is equal; a missing file is not. The size and both windows are read from the real file; the time
   * each is compared at is pinned in the fingerprint itself ({@link #atTime}), because Filepath -- the only file API
   * these tests use, as the plugin does -- cannot set a file's modified time.
   */
  static void fingerprintSeesEveryKindOfChange() throws Exception {
    int saved = JournalFile.fingerprintWindow;
    Filepath root = TestFiles.tempDir("evi-journal-test");
    try {
      JournalFile.fingerprintWindow = 64;
      Filepath f = root.joinSegment("imported-x.jsonl");
      StringBuilder sb = new StringBuilder();
      for (int i = 0; i < 10; i++) sb.append(String.format(java.util.Locale.US, "line-%03d-", i)).append("x".repeat(90)).append('\n');
      byte[] orig = sb.toString().getBytes(StandardCharsets.UTF_8);
      check(orig.length == 1000, "setup: " + orig.length + " bytes");
      f.write(orig);
      java.nio.file.attribute.FileTime t0 = java.nio.file.attribute.FileTime.fromMillis(1_700_000_000_000L);
      JournalFile.Fingerprint read0 = JournalFile.fingerprint(f);
      check(read0.modified != null && read0.modified.equals(f.getLastModifiedTime()), "the fingerprint carries the file's own modified time: " + read0.modified);
      JournalFile.Fingerprint fp0 = atTime(read0, t0);
      check(fp0.size == 1000 && fp0.head.length == 64 && fp0.tail.length == 64, "the fingerprint's parts: " + fp0.size + "/" + fp0.head.length + "/" + fp0.tail.length);
      check(Arrays.equals(fp0.head, Arrays.copyOfRange(orig, 0, 64)) && Arrays.equals(fp0.tail, Arrays.copyOfRange(orig, 936, 1000)),
        "the windows are the file's first and last 64 bytes");
      check(fp0.equals(atTime(JournalFile.fingerprint(f), t0)), "an unchanged file must give an equal fingerprint");
      // Length only: line 5 removed; head, tail and time all as before.
      byte[] shorter = new byte[900];
      System.arraycopy(orig, 0, shorter, 0, 500);
      System.arraycopy(orig, 600, shorter, 500, 400);
      f.write(shorter);
      JournalFile.Fingerprint fp1 = atTime(JournalFile.fingerprint(f), t0);
      check(fp1.size == 900 && Arrays.equals(fp1.head, fp0.head) && Arrays.equals(fp1.tail, fp0.tail), "setup: only the length differs");
      check(!fp1.equals(fp0), "a file that SHRANK (same ends, same time) must not match: the LENGTH is not compared");
      // Head only.
      byte[] head = orig.clone();
      head[10] = 'Z';
      f.write(head);
      JournalFile.Fingerprint fp2 = atTime(JournalFile.fingerprint(f), t0);
      check(fp2.size == 1000 && !Arrays.equals(fp2.head, fp0.head) && Arrays.equals(fp2.tail, fp0.tail), "setup: only the head differs");
      check(!fp2.equals(fp0), "a change in the first bytes (same length, same time) must not match: the HEAD is not compared");
      // Tail only.
      byte[] tail = orig.clone();
      tail[990] = 'Z';
      f.write(tail);
      JournalFile.Fingerprint fp3 = atTime(JournalFile.fingerprint(f), t0);
      check(fp3.size == 1000 && Arrays.equals(fp3.head, fp0.head) && !Arrays.equals(fp3.tail, fp0.tail), "setup: only the tail differs");
      check(!fp3.equals(fp0), "a change in the last bytes (same length, same time) must not match: the TAIL is not compared");
      // Time only (a middle byte, outside both windows, read with a later time).
      byte[] middle = orig.clone();
      middle[500] = 'Z';
      f.write(middle);
      JournalFile.Fingerprint fp4 = atTime(JournalFile.fingerprint(f), java.nio.file.attribute.FileTime.fromMillis(1_700_000_002_000L));
      check(fp4.size == 1000 && Arrays.equals(fp4.head, fp0.head) && Arrays.equals(fp4.tail, fp0.tail), "setup: only the time differs");
      check(!fp4.equals(fp0), "a middle change written afresh (same length, same ends) must not match: the TIME is not compared");
      // Missing.
      f.delete();
      check(!JournalFile.fingerprint(f).equals(fp0) && JournalFile.fingerprint(f).size == 0, "a missing file must not match an existing one");
    } finally {
      JournalFile.fingerprintWindow = saved;
      root.deleteRecursively();
    }
  }

  /** {@code fp} as read from the file, with its modified time replaced by {@code time}. */
  static JournalFile.Fingerprint atTime(JournalFile.Fingerprint fp, java.nio.file.attribute.FileTime time) {
    return new JournalFile.Fingerprint(fp.size, time, fp.head, fp.tail);
  }

  /**
   * 17 Dec 2026: the journal is replayed line by line, never held whole. (1) The line reader hands over exactly what
   * readComplete + lines give, over blank lines, a line longer than its block, a multi-byte character cut by a block's end
   * and an unfinished last line. (2) A file found unreadable only at its LAST line has already changed the store by then:
   * nothing of it may stay. An imported file is left out on its own, an events file with its import, each logged once.
   */
  static void replayReadsLineByLine() throws Exception {
    Filepath root = tempRoot();
    Filepath dir = root.joinSegment(PluginJournal.JOURNAL_DIR);
    dir.createDirectories();
    Filepath f = dir.joinSegment("lines.txt");
    int block = 64 * 1024;
    String[] files = {"", "\n", "\n\na\n\nb\n", "no newline at all", "a\nb\nunfinished", "x".repeat(block) + "\ny\n", "x".repeat(block - 1) + "\ny\n",
      "x".repeat(block - 1) + "\u00e9\u20ac" + "z".repeat(3 * block) + "\nlast\n\n", "a\r\nb\r\n"};
    for (String text : files) {
      f.write(text.getBytes(StandardCharsets.UTF_8));
      byte[] whole = JournalFile.readComplete(f, 0);
      List<String> got = new ArrayList<>();
      JournalFile.Lines read = JournalFile.eachLine(f, got::add);
      String what = "a file of " + text.length() + " characters";
      check(got.equals(JournalFile.lines(whole)), what + ": the lines differ from a whole read");
      check(read.bytes == whole.length, what + ": " + read.bytes + " complete bytes, a whole read gives " + whole.length);
      check(java.util.Arrays.equals(read.lastLine, JournalFile.lastLine(whole, whole.length)), what + ": the last line differs from a whole read");
    }
    f.deleteIfExists();
    JournalFile.Lines none = JournalFile.eachLine(f, l -> check(false, "a missing file has no lines"));
    check(none.bytes == 0 && none.lastLine.length == 0, "a missing file reads as empty");

    BridgeJournal bj = BridgeJournal.build();
    List<String> importedA = new ArrayList<>(bj.of(A));
    List<String> eventsA = new ArrayList<>();
    feed(streamA(), 0, 4, null, new AtomicLong(), new Store(r -> eventsA.add(JournalCodec.encodeLine(r))));
    List<String> eventsB = new ArrayList<>();
    feed(streamB(), 0, 2, null, new AtomicLong(), new Store(r -> eventsB.add(JournalCodec.encodeLine(r))));
    check(importedA.size() > 1 && eventsA.size() == 4 && eventsB.size() == 2, "setup");
    for (int bad = 1; bad <= 3; bad++) { // 1 the import, 2 the journal, 3 both
      boolean badImport = bad != 2, badEvents = bad != 1;
      List<String> imp = new ArrayList<>(importedA);
      if (badImport) imp.add("{not json");
      List<String> ev = new ArrayList<>(eventsA);
      if (badEvents) ev.add("{\"type\":\"packet\"}"); // decodes as JSON, not as a record
      writeLines(dir.joinSegment(JournalFile.importedFileName(A)), imp);
      writeLines(dir.joinSegment(JournalFile.fileName(A)), ev);
      writeLines(dir.joinSegment(JournalFile.fileName(B)), eventsB);
      int from = logs.size();
      PluginJournal j = journal(root, new AtomicLong(T0), () -> false);
      List<String> want = new ArrayList<>(badEvents ? new ArrayList<>() : eventsA);
      want.addAll(eventsB);
      check(j.call(PluginJournalTest::offers).equals(offers(replay(want))), badEvents
        ? "A's journal is unreadable, so its import stays out too: only B may be in the store" : "an import unreadable at its last line must leave nothing behind, and A's own file stays");
      check(logsContaining(from, JournalFile.importedFileName(A) + " has an unreadable line") == (badImport ? 1 : 0), "an unreadable import is logged once, a good one never");
      check(logsContaining(from, JournalFile.fileName(A) + " has an unreadable line") == (badEvents ? 1 : 0), "an unreadable journal is logged once, a good one never");
      stop(j);
    }
    root.deleteRecursively();
  }

  /**
   * The counts marker on its own means "already imported": an imported file removed by hand is not imported
   * a second time. B, which has no marker, is imported from the same file in the same session (the control).
   */
  /**
   * 8 Oct 2026: a mark pressed IN the plugin is never dropped as a "duplicate" of an imported line. The import holds the
   * bridge's personal-use mark on A's buy AND its undo; the player then marks the same buy again in the plugin. Marks carry no
   * time, so the plugin's line is byte-identical to the imported mark -- and until the fix the rebuild's merge dropped it, so
   * the buy came back as "not personal use" after the next restart. Packets the bridge also holds are still not doubled.
   */
  static void pluginMarkSurvivesIdenticalImportedLine() throws Exception {
    BridgeJournal bj = BridgeJournal.build();
    List<String> imp = new ArrayList<>(bj.of(A));
    Store bridge = Store.replay(decode(imp), r -> imp.add(JournalCodec.encodeLine(r)));
    String markLine = imp.get(imp.size() - 1);
    check(markLine.contains("\"type\":\"personal-use\""), "setup: the bridge's last A record is its personal-use mark: " + markLine);
    bridge.markPersonalUse("sa2-b2", false); // undone later, in the scanner
    check(imp.get(imp.size() - 1).contains("\"type\":\"personal-use-undo\""), "setup: the undo is imported too");
    Filepath root = tempRoot();
    Filepath dir = root.joinSegment(PluginJournal.JOURNAL_DIR);
    dir.createDirectories();
    writeLines(dir.joinSegment(JournalFile.importedFileName(A)), imp);
    AtomicLong clock = new AtomicLong(T0 + 1_000_000);
    long t = T0 + 1_000_000;
    PluginJournal j = journal(root, clock, () -> false);
    check(j.call(s -> s.state(t)).personalUseBuyIds.isEmpty(), "setup: imported mark then undo leaves the buy unmarked");
    // the player marks it again, in the plugin
    check(j.markPersonalUse(A, "sa2-b2").get(30, java.util.concurrent.TimeUnit.SECONDS) == null, "the plugin's mark is taken");
    check(j.awaitIdle(30000), "drain");
    check(fileLines(root, A).equals(Collections.singletonList(markLine)), "the plugin's line is byte-identical to the imported mark: " + fileLines(root, A));
    check(j.call(s -> s.state(t)).personalUseBuyIds.equals(Collections.singletonList("sa1-b2")), "marked at once");
    stop(j);
    PluginJournal k = journal(root, clock, () -> false); // a restart: the store rebuilt from disk, imported file first
    check(k.call(s -> s.state(t)).personalUseBuyIds.equals(Collections.singletonList("sa1-b2")),
      "after a rebuild the plugin's own mark must still hold: " + k.call(s -> s.state(t)).personalUseBuyIds);
    check(diskReplay(root).state(t).personalUseBuyIds.equals(Collections.singletonList("sa1-b2")), "the merge itself keeps it");
    // a packet the bridge also holds is still the same packet, once
    List<JournalRecord> packetTwice = merge(decode(bj.of(A).subList(0, 1)), decode(bj.of(A).subList(0, 1)));
    check(packetTwice.size() == 1, "a packet held by the import and the events file is replayed once: " + packetTwice.size());
    stop(k);
    root.deleteRecursively();
  }


  /**
   * Another writer appends to this account's file at the moment this journal writes (before its length
   * check, or between its write and the check after it). The journal re-reads and tries again: up to two
   * such interruptions in a row cost nothing, in order; a third is reported, never silent.
   */
  static void concurrentWriteRetry() throws Exception {
    String[][] cases = {{"before", "1"}, {"before", "2"}, {"before", "3"}, {"after", "1"}};
    for (String[] c : cases) {
      String phase = c[0];
      int n = Integer.parseInt(c[1]);
      Filepath root = tempRoot();
      AtomicLong clock = new AtomicLong();
      PluginJournal j = journal(root, clock, () -> false);
      Client a = streamA();
      List<String> own = new ArrayList<>();
      Store ref = new Store(r -> own.add(JournalCodec.encodeLine(r)));
      feed(a, 0, 2, j, clock, ref);
      check(j.awaitIdle(30000), "drain");
      Client x = new Client("ext", A);
      x.sendAll(T0 + 30_000, n);
      List<String> ext = new ArrayList<>();
      Store xs = new Store(r -> ext.add(JournalCodec.encodeLine(r)));
      feed(x, 0, n, null, new AtomicLong(), xs);
      check(ext.size() == n, "setup: " + ext.size() + " external lines");
      AtomicInteger used = new AtomicInteger();
      JournalFile.appendSeam = (f, at) -> {
        if (!at.equals(phase) || !f.getFileName().equals(JournalFile.fileName(A)) || used.get() >= n) return;
        try {
          JournalFile.appendText(f, ext.get(used.getAndIncrement()) + "\n");
        } catch (IOException e) {
          throw new UncheckedIOException(e);
        }
      };
      int from = logs.size();
      try {
        feed(a, 2, 3, j, clock, ref);
        check(j.awaitIdle(30000), "drain");
      } finally {
        JournalFile.appendSeam = null;
      }
      String what = phase + " x" + n + ": ";
      check(used.get() == n, what + "the other writer appended " + used.get() + " times");
      List<String> expected = new ArrayList<>(own.subList(0, 2));
      if (phase.equals("after")) {
        expected.add(own.get(2));
        expected.addAll(ext);
      } else {
        expected.addAll(ext);
        if (n <= 2) expected.add(own.get(2));
      }
      check(fileLines(root, A).equals(expected), what + "the file is not the lines in the order they were written: " + fileLines(root, A).size() + " lines, expected " + expected.size());
      int lost = logsContaining(from, "could not journal a packet");
      check(lost == (n <= 2 ? 0 : 1), what + (n <= 2 ? "a retry was not absorbed" : "the third interruption was not reported") + ": " + logs.subList(from, logs.size()));
      check(j.call(PluginJournalTest::offers).equals(offers(diskReplay(root))), what + "the store differs from what is on disk");
      stop(j);
      root.deleteRecursively();
    }
  }

  /**
   * The plugin switched off and straight on again while the old journal still has packets queued (held
   * here by a parser that waits on a gate). The new journal is started with the old one as predecessor and
   * waits for it on its OWN thread: every queued packet is journalled, in the order it was handed over,
   * and the new session's relog links to it. Without the handover the new journal writes first.
   */
  static void toggleHandsOver() throws Exception {
    Filepath root = tempRoot();
    AtomicLong c1 = new AtomicLong(), c2 = new AtomicLong();
    CountDownLatch gate = new CountDownLatch(1);
    Function<String, JsonElement> gated = s -> {
      try {
        if (!gate.await(60, TimeUnit.SECONDS)) throw new IllegalStateException("the test never opened the gate");
      } catch (InterruptedException e) {
        throw new IllegalStateException(e);
      }
      return ParityJson.parse(s);
    };
    PluginJournal j1 = new PluginJournal(root, c1::get, gated, logs::add);
    j1.start();
    Client a = streamA(), a2 = streamA2();
    List<String> refLines = new ArrayList<>();
    Store ref = new Store(r -> refLines.add(JournalCodec.encodeLine(r)));
    feed(a, 0, a.packets.size(), j1, c1, ref); // queued in the old journal, held at its first packet
    j1.shutdown();                             // the plugin is switched off...
    PluginJournal j2 = new PluginJournal(root, c2::get, ParityJson::parse, logs::add);
    j2.start(j1);                              // ...and on again, before the old queue has drained
    feed(a2, 0, a2.packets.size(), j2, c2, ref);
    int from = logs.size();
    // Given two seconds, the new journal is still waiting for the old one (it must not get ahead of it).
    boolean ranAhead;
    try {
      ranAhead = j2.awaitIdle(2000);
    } catch (java.util.concurrent.TimeoutException waiting) {
      ranAhead = false;
    }
    check(!ranAhead, "the new journal ran ahead of the old one's queued packets");
    gate.countDown();
    check(j2.awaitIdle(60000), "the new journal did not drain");
    check(j1.awaitIdle(1000), "the old journal had not finished when the new one did");
    check(fileLines(root, A).equals(refLines), "after an off/on the file is not every packet in hand-over order: "
      + fileLines(root, A).size() + " lines, expected " + refLines.size());
    long t = T0 + 700_000;
    check(j2.call(s -> s.state(t)).linkedLoginOffers == 2, "the new session's relog did not link to the old journal's offers");
    check(logsContaining(from, "could not journal") == 0 && logsContaining(from, "still writing") == 0, "the handover was not clean: " + logs.subList(from, logs.size()));
    stop(j2);
    root.deleteRecursively();
  }

  /** A journal file operation attempted off the journal thread is refused, not performed. */
  static void wrongThreadRefused() throws Exception {
    Filepath root = tempRoot();
    PluginJournal j = journal(root, new AtomicLong(), () -> false);
    check(j.awaitIdle(30000), "drain");
    for (String name : new String[]{"sync", "rebuild"}) {
      try {
        if ("sync".equals(name)) j.sync();
        else j.rebuild();
        check(false, name + "() ran on the caller's thread");
      } catch (IllegalStateException e) {
        check(e.getMessage().contains("not " + PluginJournal.THREAD_NAME), name + "() off-thread: wrong refusal " + e);
      }
    }
    stop(j);
    check(j.isShutdown(), "shutdown() did not shut the executor");
    root.deleteRecursively();
  }
}
