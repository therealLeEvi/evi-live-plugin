package com.evi.live.journal;

import java.nio.charset.StandardCharsets;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import net.runelite.client.util.Filepath;

/**
 * The history import (2 Dec 2026): what {@link HistoryImport} makes of a file, and the journal carrying it out -- the folder
 * scan, the import into the importing character's own file, the take-back, and what survives a restart. Every trade here is
 * made up. Run by the {@code historyImportTest} task.
 */
public final class HistoryImportTest {
  private HistoryImportTest() {}

  static int checks;

  static void check(boolean ok, String message) {
    checks++;
    if (!ok) throw new AssertionError(message);
  }

  static void same(Object got, Object want, String what) {
    check(java.util.Objects.equals(got, want), what + ": expected <" + want + "> but got <" + got + ">");
  }

  public static final String A = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
  public static final String B = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
  /** 1 Nov 2026 00:00Z: after every trade below. */
  public static final long NOW = 1793491200000L;

  public static final List<CsvImport.Named> ITEMS = Arrays.asList(new CsvImport.Named(565, "Blood rune"), new CsvImport.Named(560, "Death rune"),
    new CsvImport.Named(8007, "Varrock teleport (tablet)"));

  public static final String HEADER = "First buy time,Last sell time,Account,Item,Status,Bought,Sold,Avg. buy price,Avg. sell price,Tax,Profit,Profit ea.\n";
  /** Nine rows: 3 for Test Name (one spelt test_name, one by its base item name), 1 Other Guy, 1 Old Name, 1 unfinished, 1 unknown
   *  item, 1 listed twice, 1 with a profit that is not a number. */
  public static final String FLIPS = HEADER
    + "2026-10-01T10:00:00Z,2026-10-01T12:00:00Z,Test Name,Blood rune,FINISHED,2000,2000,400,405,40,1720,0\n"
    + "2026-10-02T10:00:00Z,2026-10-02T12:00:00Z,test_name,Death rune,FINISHED,100,100,200,210,4,596,5\n"
    + "2026-10-03T10:00:00Z,2026-10-03T12:00:00Z,Other Guy,Blood rune,FINISHED,10,10,400,405,1,40,4\n"
    + "2026-10-04T10:00:00Z,,Test Name,Blood rune,BUYING,50,0,400,0,0,0,0\n"
    + "2026-10-05T10:00:00Z,2026-10-05T12:00:00Z,Test Name,Old thing,FINISHED,1,1,100,120,2,18,18\n"
    + "2026-10-06T10:00:00Z,2026-10-06T12:00:00Z,Test Name,Varrock teleport,FINISHED,5,5,100,120,2,90,18\n"
    + "2026-10-01T10:00:00Z,2026-10-01T12:00:00Z,Test Name,Blood rune,FINISHED,2000,2000,400,405,40,1720,0\n"
    + "2026-10-07T10:00:00Z,2026-10-07T12:00:00Z,Old Name,Death rune,FINISHED,1,1,200,210,0,10,10\n"
    + "2026-10-08T10:00:00Z,2026-10-08T12:00:00Z,Test Name,Death rune,FINISHED,1,1,200,210,0,ten,10\n";
  public static final String NO_ACCOUNT = "Item,Profit,Qty,Buy price,Bought at,Sold at\n"
    + "Blood rune,100,10,400,2026-10-10T10:00:00Z,2026-10-10T11:00:00Z\n"
    + "Death rune,-50,10,200,2026-10-11T10:00:00Z,2026-10-11T11:00:00Z\n";

  static final Set<String> NONE = Collections.emptySet();

  static HistoryImport.Review review(String text, String name, OldNames old) {
    return HistoryImport.review("flips.csv", "t", text, A, name, old, ITEMS, NONE, NONE, Collections.emptyList(), NOW);
  }

  /** Puts {@code text} in the import folder as {@code name}, replacing a file of that name. For this test and the sidebar's. */
  public static void put(Filepath root, String name, String text) throws Exception {
    Filepath dir = root.joinSegment(PluginJournal.IMPORT_DIR);
    dir.createDirectories();
    Filepath f = dir.joinSegment(name);
    f.deleteIfExists();
    f.write(text.getBytes(StandardCharsets.UTF_8));
  }

  public static Filepath tempRoot() throws Exception {
    return PluginJournalTest.tempRoot();
  }

  public static PluginJournal journal(Filepath root, AtomicLong clock) {
    PluginJournal j = new PluginJournal(root, clock::get, ParityJson::parse, m -> { });
    j.start();
    return j;
  }

  public static void main(String[] args) throws Exception {
    pure();
    refusals();
    names();
    journal();
    System.out.println("PASS: the history import -- the review of a file, the character rule, refusals, and the journal's scan, import and take-back -- " + checks + " checks");
  }

  static void pure() {
    HistoryImport.Review r = review(FLIPS, "Test Name", OldNames.NONE);
    check(r.readable() && r.hasNew(), "a tracker's export is readable and holds something new");
    same(r.rows, 9, "rows that hold anything");
    same(r.named.size(), 3, "rows naming this character (case, underscore and a base item name all match)");
    same(r.unnamed.size(), 0, "a file that names a character on every row has no unnamed rows");
    same(r.otherCharacter, 2, "rows of another character (a former name nobody stated is another character)");
    same(r.unfinished, 1, "a row that sold nothing is unfinished, not refused");
    same(r.unknownRows, 1, "an item name the catalogue does not hold");
    same(r.unknownExample, "Old thing", "the unknown item is named");
    same(r.duplicates, 1, "a trade listed twice is taken once");
    same(r.refused, 1, "a profit that is not a number refuses its row only");
    check(r.refusedExample != null && r.refusedExample.startsWith("row 10: "), "the refused row is named by its line in the file: " + r.refusedExample);
    same(r.accountColumn, true, "the character column was found");
    HistoryImport.Row first = r.named.get(0);
    same(first.item, "Blood rune", "first row's item");
    same(first.itemId, 565, "first row's item id");
    same(first.quantity, 2000L, "quantity is the Sold column");
    same(first.capital, 800000L, "cost is quantity times the average buy price");
    same(first.profit, 1720L, "profit is the file's own figure");
    same(first.firstBuy, 1790848800000L, "bought at, epoch ms");
    same(first.lastSell, 1790856000000L, "sold at, epoch ms");
    same(r.named.get(2).item, "Varrock teleport (tablet)", "a base name resolves to its only variant, and the catalogue's name is kept");
    // the sentences
    same(r.headline(false), "3 finished trades for Test Name", "headline");
    same(r.span(false, ZoneOffset.UTC), "1 Oct 2026 to 6 Oct 2026 · 3 items", "span");
    same(r.firstRow(false), "First row: Blood rune x 2,000, profit 1,720", "first row");
    same(r.leftOut(false), "2 rows of another character, 1 unfinished, 1 listed twice, 1 row with an item name EVI does not know (Old thing), "
      + "1 row EVI could not read (" + r.refusedExample + ")", "left out");
    same(r.taxBox(), "The Profit column is after GE tax", "the after-tax box names the file's own heading");
    same(r.mineBox(), null, "no second box when every row names a character");
    same(r.columns.size(), 7, "seven columns were understood");
    same(r.columns.get(0)[0] + "=" + r.columns.get(0)[1], "Item=Item", "the item column");
    same(r.columns.get(2)[0] + "=" + r.columns.get(2)[1], "Quantity=Sold", "the quantity is read from Sold, never from Bought");

    // one character only
    same(review(FLIPS, "Other Guy", OldNames.NONE).named.size(), 1, "another character takes only its own row");
    same(review(FLIPS, "Nobody", OldNames.NONE).hasNew(), false, "a character the file never names takes nothing");
    same(review(FLIPS, null, OldNames.NONE).readable(), false, "with no character known nothing is reviewed");
    // a stated former name
    OldNames old = OldNames.of(Collections.singletonList(new String[]{"Old Name", "Test Name"}), true);
    HistoryImport.Review viaOld = review(FLIPS, "Test Name", old);
    same(viaOld.named.size(), 4, "a stated former name is taken as the current name");
    same(viaOld.otherCharacter, 1, "and no longer counted as another character");
    same(review(FLIPS, "Old Name", old).named.size(), 0, "the former name itself takes nothing once it maps elsewhere");

    // rows naming no character
    HistoryImport.Review u = HistoryImport.review("mine.csv", "t", NO_ACCOUNT, A, "Test Name", OldNames.NONE, ITEMS, NONE, NONE, Collections.emptyList(), NOW);
    same(u.named.size(), 0, "a file with no character column names nobody");
    same(u.unnamed.size(), 2, "its rows are kept apart");
    same(u.take(false).size(), 0, "and not taken");
    same(u.take(true).size(), 2, "until the player says they are this character's");
    same(u.mineBox(), "Every row is Test Name", "the second box");
    same(u.leftOut(false), "2 rows naming no character", "unnamed rows count as left out until confirmed");
    same(u.leftOut(true), null, "and as taken once confirmed");
    same(u.unnamed.get(1).profit, -50L, "a loss is imported as a loss");
    same(u.hasNew(), true, "such a file still counts as holding something new");
    String mixed = HEADER + "2026-10-01T10:00:00Z,2026-10-01T12:00:00Z,,Blood rune,FINISHED,1,1,400,405,0,5,5\n"
      + "2026-10-02T10:00:00Z,2026-10-02T12:00:00Z,Test Name,Blood rune,FINISHED,1,1,400,405,0,5,5\n";
    same(review(mixed, "Test Name", OldNames.NONE).mineBox(), "The 1 row that names no character is Test Name", "the second box for a file that names some rows");

    // already held: by content or by fingerprint
    Set<String> content = new HashSet<>(Collections.singletonList(HistoryImport.contentKey(r.named.get(1), A)));
    HistoryImport.Review again = HistoryImport.review("flips.csv", "t", FLIPS, A, "Test Name", OldNames.NONE, ITEMS, NONE, content, Collections.emptyList(), NOW);
    same(again.named.size(), 2, "a trade already held by content is not offered again");
    same(again.alreadyHeld, 1, "and is counted as already imported");
    Set<String> fps = new HashSet<>();
    for (HistoryImport.Row x : r.named) fps.add(x.fp);
    HistoryImport.Review all = HistoryImport.review("flips.csv", "t", FLIPS, A, "Test Name", OldNames.NONE, ITEMS, fps, NONE, Collections.emptyList(), NOW);
    same(all.hasNew(), false, "a file whose every trade is held by fingerprint adds nothing");
    same(all.alreadyHeld, 3, "all three counted");
    same(HistoryImport.contentKey(r.named.get(0), A), new ImportedFlip(first.fp, "s", 565, "Blood rune", 2000, 800000, 801720, 1720, first.firstBuy, first.lastSell, 2, A).contentKey(),
      "the review's content key is the stored flip's own");

    // a sale dated after now
    same(HistoryImport.review("flips.csv", "t", FLIPS, A, "Test Name", OldNames.NONE, ITEMS, NONE, NONE, Collections.emptyList(), 1790856000000L - 1).refused, 4,
      "sales dated in the future are refused, row by row");

    // a trade that cost more than the record can hold (2^31 - 1 gp) is refused HERE, row by row: accepted, it would make the whole import fail
    HistoryImport.Review big = HistoryImport.review("big.csv", "t", HEADER
      + "2026-10-01T10:00:00Z,2026-10-01T12:00:00Z,Test Name,Blood rune,FINISHED,3,3,1000000000,1010000000,15000000,15000000,5000000\n"
      + "2026-10-01T07:00:00Z,2026-10-01T09:00:00Z,Test Name,Blood rune,FINISHED,2,2,1000000000,1010000000,10000000,10000000,5000000\n",
      A, "Test Name", OldNames.NONE, ITEMS, NONE, NONE, Collections.emptyList(), 1790856000000L);
    same(big.refused, 1, "3,000,000,000 gp of cost is refused in the review");
    same(big.named.size(), 1, "and 2,000,000,000 beside it is taken");
    // a loss larger than the cost
    String impossible = "Item,Profit,Qty,Buy price,Bought at,Sold at\nBlood rune,-5000,10,400,2026-10-10T10:00:00Z,2026-10-10T11:00:00Z\n";
    same(review(impossible, "Test Name", OldNames.NONE).refused, 1, "a loss larger than the whole cost is refused");

    // trade IDs: the same ID is the same trade only for the same item and buy time
    String ids = "Trade ID,Item,Profit,Qty,Buy price,Bought at,Sold at\n";
    HistoryImport.Review one = review(ids + "1,Blood rune,100,10,400,2026-10-10T10:00:00Z,2026-10-10T11:00:00Z\n", "Test Name", OldNames.NONE);
    Set<String> idHeld = Collections.singleton(one.unnamed.get(0).fp);
    HistoryImport.Review second = HistoryImport.review("b.csv", "t", ids + "1,Death rune,70,5,200,2026-10-12T10:00:00Z,2026-10-12T11:00:00Z\n"
      + "1x,Blood rune,9,9,400,2026-10-10T10:00:00Z,2026-10-10T11:00:00Z\n", A, "Test Name", OldNames.NONE, ITEMS, idHeld, NONE, Collections.emptyList(), NOW);
    same(second.unnamed.size() + "/" + second.alreadyHeld, "2/0", "another tracker's trade 1 is a new trade");
    HistoryImport.Review grown = HistoryImport.review("a.csv", "t", ids + "1,Blood rune,200,20,400,2026-10-10T10:00:00Z,2026-10-10T12:00:00Z\n",
      A, "Test Name", OldNames.NONE, ITEMS, idHeld, NONE, Collections.emptyList(), NOW);
    same(grown.unnamed.size() + "/" + grown.alreadyHeld, "0/1", "the same trade exported again after it sold more is still that trade");

    // a trade this character reviewed in EVI: left out once, whatever the other tracker made of the tax
    ManualFlip mine = new ManualFlip("m", "b", "s", null, A, 565, "Blood rune", 10, 4000, 4101, 101, 1791626400000L - 5000, 1791630000000L + 30_000, 1, 1L, "manual", "exact");
    String twins = "Item,Profit,Qty,Buy price,Bought at,Sold at\nBlood rune,100,10,400,2026-10-10T10:00:00Z,2026-10-10T11:00:00Z\n"
      + "Blood rune,90,10,401,2026-10-10T10:00:30Z,2026-10-10T11:01:00Z\nDeath rune,100,10,400,2026-10-10T10:00:00Z,2026-10-10T11:00:00Z\n";
    HistoryImport.Review seen = HistoryImport.review("f.csv", "t", twins, A, "Test Name", OldNames.NONE, ITEMS, NONE, NONE, Collections.singletonList(mine), NOW);
    same(seen.unnamed.size() + "/" + seen.reviewedInEvi, "2/1", "one reviewed flip stands for one row; its twin and another item are taken");
    check(seen.leftOut(true).contains("1 you already reviewed in EVI"), "and the review says so: " + seen.leftOut(true));

    // the requests
    List<HistoryImport.Row> many = new ArrayList<>();
    for (int i = 0; i < 1201; i++) many.add(new HistoryImport.Row(i + 2, "fp" + i, 565, "Blood rune", 1, 400, 5, 1000 + i, 2000 + i));
    List<com.google.gson.JsonObject> reqs = HistoryImport.requests("csv:x", A, many);
    same(reqs.size(), 3, "1,201 rows go in three requests");
    same(reqs.get(2).getAsJsonArray("flips").size(), 201, "the last one holds the rest");
    same(String.valueOf(reqs.get(0).getAsJsonArray("flips").get(0).getAsJsonObject().get("account")), "\"" + A + "\"", "each flip carries the importing account");
  }

  static void refusals() {
    HistoryImport.Review noProfit = review("Date,Item,Qty,Gain\n2026-10-01,Blood rune,1,5\n", "Test Name", OldNames.NONE);
    same(noProfit.unreadable, "EVI could not tell which column is the profit. Nothing was imported.", "no profit column");
    same(String.join(", ", noProfit.headings), "Date, Item, Qty, Gain", "the headings found are listed");
    same(noProfit.understood, "Headings it understands for profit: Profit, Net profit, Profit after tax. Rename the column in your spreadsheet, save, and it is read again.",
      "the headings understood are listed");
    same(noProfit.hasNew(), false, "an unreadable file holds nothing new");
    HistoryImport.Review noItem = review("Date,Thing,Qty,Profit\n2026-10-01,Blood rune,1,5\n", "Test Name", OldNames.NONE);
    same(noItem.unreadable, "EVI could not tell which column is the item. Nothing was imported.", "no item column");
    check(noItem.understood.startsWith("Headings it understands for the item: Item, Item name, Name."), "the item headings understood: " + noItem.understood);
    same(review("", "Test Name", OldNames.NONE).unreadable, HistoryImport.NO_TRADES + HistoryImport.NOTHING_IMPORTED, "an empty file");
    same(review("Item,Profit\n", "Test Name", OldNames.NONE).unreadable, HistoryImport.NO_TRADES + HistoryImport.NOTHING_IMPORTED, "a header with no rows");
    check(!review("Item,Profit\n\"Blood rune,5\n", "Test Name", OldNames.NONE).readable(), "a broken quote refuses the file");
    // two columns that could both be the profit: neither is taken, so the file is refused rather than read by a guess
    check(!review("Item,Profit,Net profit\nBlood rune,5,5\n", "Test Name", OldNames.NONE).readable(), "two profit columns are not chosen between");

    // semicolons with decimal commas: read as that convention
    String semi = "Item;Profit;Qty;Buy price;Bought at;Sold at\nBlood rune;1.720;2.000;400;2026-10-10T10:00:00Z;2026-10-10T11:00:00Z\n";
    HistoryImport.Review s = review(semi, "Test Name", OldNames.NONE);
    check(s.readable() && s.unnamed.size() == 1, "a semicolon file is read: " + s.unreadable);
    same(s.unnamed.get(0).profit, 1720L, "1.720 is one thousand seven hundred and twenty when the other reading is not a whole profit");
    same(s.unnamed.get(0).quantity, 2000L, "and the quantity follows the same convention");
    // ...but a file that reads cleanly both ways, differently, is refused
    String both = "Item;Profit;Qty;Buy price;Bought at;Sold at\nBlood rune;1720;2.000;400;2026-10-10T10:00:00Z;2026-10-10T11:00:00Z\n";
    same(review(both, "Test Name", OldNames.NONE).unreadable, HistoryImport.AMBIGUOUS + HistoryImport.NOTHING_IMPORTED, "a number that reads two ways is never guessed");
    // ...and just the same when its rows carry trade IDs (the ID says nothing about how the numbers were read)
    String bothIds = "Trade ID,Item,Profit,Qty,Buy price,Bought at,Sold at\nt1,Blood rune,500,2,1.234,2026-10-10T10:00:00Z,2026-10-10T11:00:00Z\n";
    same(review(bothIds, "Test Name", OldNames.NONE).unreadable, HistoryImport.AMBIGUOUS + HistoryImport.NOTHING_IMPORTED, "a price that reads two ways is refused with a trade ID too");
    // a column EVI needs is missing, or two could be it: said once, not counted row by row as "unfinished"
    String tail = "\nBlood rune,5,1,400,2026-10-10T10:00:00Z,2026-10-10T11:00:00Z\n";
    HistoryImport.Review noQty = review("Item,Profit,Pieces,Buy price,Bought at,Sold at" + tail, "Test Name", OldNames.NONE);
    same(noQty.unreadable, "EVI could not tell which column is the quantity. Nothing was imported.", "no quantity column");
    check(noQty.understood.startsWith("Headings it understands for the quantity: Quantity, Qty, Sold"), "the quantity headings: " + noQty.understood);
    HistoryImport.Review noCost = review("Item,Profit,Qty,Paid,Bought at,Sold at" + tail, "Test Name", OldNames.NONE);
    same(noCost.unreadable, "EVI could not tell which column is the cost. Nothing was imported.", "no cost column");
    check(noCost.understood.contains("Total cost") && noCost.understood.contains("Buy price"), "either kind of cost is named: " + noCost.understood);
    same(review("Item,Profit,Qty,Buy price,From,Sold at" + tail, "Test Name", OldNames.NONE).unreadable, "EVI could not tell which column is the buy time. Nothing was imported.", "no buy time");
    same(review("Item,Profit,Qty,Buy price,Bought at,To" + tail, "Test Name", OldNames.NONE).unreadable, "EVI could not tell which column is the sell time. Nothing was imported.", "no sell time");
    HistoryImport.Review twoQty = review("Item,Profit,Quantity,Sold,Buy price,Bought at,Sold at\nBlood rune,5,1,1,400,2026-10-10T10:00:00Z,2026-10-10T11:00:00Z\n", "Test Name", OldNames.NONE);
    same(twoQty.unreadable, "More than one column could be the quantity: Quantity, Sold. Nothing was imported.", "two quantity columns are named");
    // plain whole numbers read the same both ways and are fine
    check(review(NO_ACCOUNT, "Test Name", OldNames.NONE).readable(), "whole numbers are not ambiguous");
  }

  static void names() {
    String s = HistoryImport.source(A, "flips.csv");
    check(s.startsWith("csv:aaaaaaaa:") && s.endsWith(":flips.csv"), "the source names the account and the file: " + s);
    check(s.length() <= 40, "the source fits the store's limit");
    String longName = "a very long export file name from some tracker 2026.csv";
    check(HistoryImport.source(A, longName).length() <= 40, "a long file name still fits");
    check(!HistoryImport.source(A, longName).equals(HistoryImport.source(A, longName.replace("2026", "2025"))), "two long names that start alike are two sources");
    check(!s.equals(HistoryImport.source(B, "flips.csv")), "the same file is another source for another account");
    same(HistoryImport.label(s), "flips.csv", "the label is the file name");
    check(HistoryImport.isCsv("Flips.CSV") && !HistoryImport.isCsv("events.jsonl") && !HistoryImport.isCsv("x.xlsx"), "only .csv is read");
    check(HistoryImport.isSpreadsheet("History.XLSX") && HistoryImport.isSpreadsheet("a.ods") && !HistoryImport.isSpreadsheet("preferences.json"), "spreadsheets are recognised by name only");
    List<List<String>> sorted = HistoryImport.sort(Arrays.asList("b.csv", "events.jsonl", "a.csv", "h.xlsx", "identity-salt.txt"));
    same(sorted.get(0), Arrays.asList("a.csv", "b.csv"), "CSV files in name order");
    same(sorted.get(1), Collections.singletonList("h.xlsx"), "spreadsheets apart; everything else ignored");
    List<ImportedFlip> flips = Arrays.asList(new ImportedFlip("1", s, 565, "x", 1, 1, 2, 1, 1, 2, 0, A), new ImportedFlip("2", s, 565, "x", 1, 1, 2, 1, 1, 2, 0, A),
      new ImportedFlip("3", HistoryImport.source(B, "flips.csv"), 565, "x", 1, 1, 2, 1, 1, 2, 0, B), new ImportedFlip("4", "exchange-logger", 565, "x", 1, 1, 2, 1, 1, 2, 0, null));
    List<HistoryImport.Held> held = HistoryImport.held(A, flips);
    same(held.size(), 1, "only this account's file imports are listed");
    same(held.get(0).count + " " + held.get(0).label, "2 flips.csv", "with their count and file name");
  }

  static <T> T get(java.util.concurrent.CompletableFuture<T> f) throws Exception {
    return f.get(30, TimeUnit.SECONDS);
  }

  /** The refusal sentence of an import, or what it threw: a refusal must be a sentence, never an exception. */
  static String errorOf(java.util.concurrent.CompletableFuture<HistoryImport.Result> f) throws Exception {
    try {
      return get(f).error;
    } catch (java.util.concurrent.ExecutionException e) {
      return "threw " + e.getCause();
    }
  }

  static StoreState state(PluginJournal j) throws Exception {
    return get(j.read(NOW, (s, offers) -> s));
  }

  static void journal() throws Exception {
    Filepath root = tempRoot();
    AtomicLong clock = new AtomicLong(NOW);
    PluginJournal j = journal(root, clock);
    // no folder yet: the scan makes it, so the place the instructions name exists once the setting is on
    check(!root.joinSegment(PluginJournal.IMPORT_DIR).isDirectory(), "before the first scan there is no import folder");
    HistoryImport.Scan empty = get(j.historyScan(A, "Test Name", ITEMS, NOW));
    check(root.joinSegment(PluginJournal.IMPORT_DIR).isDirectory(), "the first scan makes the import folder");
    check(empty.files.isEmpty() && empty.notCsv.isEmpty() && empty.held.isEmpty() && empty.itemsLoaded, "no import folder: nothing found, nothing wrong");
    put(root, "flips.csv", FLIPS);
    put(root, "history.xlsx", "PK");
    put(root, "events.jsonl", "");
    HistoryImport.Scan scan = get(j.historyScan(A, "Test Name", ITEMS, NOW));
    same(scan.files.size(), 1, "one CSV is reviewed");
    same(scan.notCsv, Collections.singletonList("history.xlsx"), "the spreadsheet is listed, unread");
    HistoryImport.Review r = scan.files.get(0);
    same(r.named.size(), 3, "the scan's review is the pure review");
    check(r.token.startsWith("flips.csv|" + FLIPS.length() + "|"), "the token names the file as it was read: " + r.token);
    check(get(j.historyScan(A, "Test Name", ITEMS, NOW)).files.get(0) == r, "an unchanged file is not read again");
    // the item names not loaded yet
    HistoryImport.Scan early = get(j.historyScan(A, "Test Name", Collections.emptyList(), NOW));
    check(!early.itemsLoaded && early.files.isEmpty(), "without item names nothing is reviewed");
    same(state(j).importedFlips.size(), 0, "scanning imports nothing");
    same(PluginJournalTest.fileLines(root, A).size(), 0, "and writes nothing");

    // refused: a stale token, a file that is not there, a path outside the folder
    same(errorOf(j.historyImport(A, "Test Name", "flips.csv", "flips.csv|1|1", false, ITEMS, NOW)), HistoryImport.CHANGED, "a review of another version of the file is refused");
    same(errorOf(j.historyImport(A, "Test Name", "gone.csv", r.token, false, ITEMS, NOW)), HistoryImport.CHANGED, "a file that is not in the folder is refused");
    same(errorOf(j.historyImport(A, "Test Name", "../journal/x.csv", r.token, false, ITEMS, NOW)), HistoryImport.CHANGED, "a name outside the folder is refused");
    same(state(j).importedFlips.size(), 0, "a refused import stores nothing");

    // the import
    HistoryImport.Result res = get(j.historyImport(A, "Test Name", "flips.csv", r.token, false, ITEMS, NOW));
    same(res.error, null, "the import goes through");
    same(res.accepted, 3, "three trades taken");
    same(res.headline(), "3 trades from flips.csv", "the imported card's headline");
    same(res.leftOut, r.leftOut(false), "what was left out is reported as reviewed");
    StoreState st = state(j);
    same(st.importedFlips.size(), 3, "the store holds them");
    for (ImportedFlip f : st.importedFlips) {
      same(f.account, A, "each imported flip carries the importing account");
      same(f.source, HistoryImport.source(A, "flips.csv"), "and this file's source");
    }
    same(st.netProfit, 0L, "imported history never counts as profit");
    same(st.tradeCount, 0, "nor as a trade EVI saw");
    same(PluginJournalTest.fileLines(root, A).size(), 1, "one line in the importing character's own file");
    same(PluginJournalTest.fileLines(root, B).size(), 0, "nothing in another character's");

    // the same file again adds nothing
    HistoryImport.Scan after = get(j.historyScan(A, "Test Name", ITEMS, NOW));
    same(after.files.get(0).hasNew(), false, "the same file holds nothing new");
    same(after.files.get(0).alreadyHeld, 3, "its trades are counted as already imported");
    same(after.held.size(), 1, "the import is listed for this character");
    same(after.held.get(0).count, 3, "with its count");
    same(get(j.historyImport(A, "Test Name", "flips.csv", after.files.get(0).token, false, ITEMS, NOW)).accepted, 0, "importing it again takes nothing");
    same(PluginJournalTest.fileLines(root, A).size(), 1, "and writes nothing");

    // another character: its own row, its own file, its own source
    HistoryImport.Scan other = get(j.historyScan(B, "Other Guy", ITEMS, NOW));
    same(other.files.get(0).named.size(), 1, "another character is offered its own row");
    check(other.held.isEmpty(), "and holds no import yet");
    same(get(j.historyImport(B, "Other Guy", "flips.csv", other.files.get(0).token, false, ITEMS, NOW)).accepted, 1, "it imports that row");
    same(PluginJournalTest.fileLines(root, B).size(), 1, "into its own file");
    boolean threw = false;
    try {
      get(j.historyRemove(B, HistoryImport.source(A, "flips.csv")));
    } catch (java.util.concurrent.ExecutionException e) {
      threw = e.getCause() instanceof JournalException;
    }
    check(threw, "one character cannot take another's import out");
    same(state(j).importedFlips.size(), 4, "nothing was removed");

    // a restart reads it all back
    PluginJournalTest.stop(j);
    j = journal(root, clock);
    same(state(j).importedFlips.size(), 4, "the imports survive a restart");

    // take A's back out
    HistoryImport.Result out = get(j.historyRemove(A, HistoryImport.source(A, "flips.csv")));
    same(out.removed, 3, "the whole import of that file is taken out");
    StoreState left = state(j);
    same(left.importedFlips.size(), 1, "the other character's import stays");
    same(left.importedFlips.get(0).account, B, "and it is the other character's");
    HistoryImport.Scan back = get(j.historyScan(A, "Test Name", ITEMS, NOW));
    same(back.files.get(0).named.size(), 3, "after a take-back the file is new again");
    check(back.held.isEmpty(), "and no import is listed");
    PluginJournalTest.stop(j);
    j = journal(root, clock);
    same(state(j).importedFlips.size(), 1, "the take-back survives a restart");

    // rows naming no character: only with the player's word
    put(root, "mine.csv", NO_ACCOUNT);
    HistoryImport.Review mine = null;
    for (HistoryImport.Review x : get(j.historyScan(A, "Test Name", ITEMS, NOW)).files) if (x.fileName.equals("mine.csv")) mine = x;
    check(mine != null && mine.unnamed.size() == 2, "the unnamed file is reviewed");
    same(get(j.historyImport(A, "Test Name", "mine.csv", mine.token, false, ITEMS, NOW)).accepted, 0, "without the player's word no unnamed row is taken");
    same(get(j.historyImport(A, "Test Name", "mine.csv", mine.token, true, ITEMS, NOW)).accepted, 2, "with it, both are");
    // the other character cannot then claim the same unnamed rows
    HistoryImport.Review theirs = null;
    for (HistoryImport.Review x : get(j.historyScan(B, "Other Guy", ITEMS, NOW)).files) if (x.fileName.equals("mine.csv")) theirs = x;
    check(theirs != null && theirs.unnamed.isEmpty() && theirs.alreadyHeld == 2, "a trade belongs to one character: the second claim is offered nothing");

    // the file changes after the review
    HistoryImport.Review before = get(j.historyScan(A, "Test Name", ITEMS, NOW)).files.get(0);
    put(root, "flips.csv", FLIPS + "2026-10-09T10:00:00Z,2026-10-09T12:00:00Z,Test Name,Death rune,FINISHED,3,3,200,210,0,24,8\n");
    same(get(j.historyImport(A, "Test Name", "flips.csv", before.token, false, ITEMS, NOW)).error, HistoryImport.CHANGED, "a file changed since its review is refused");
    HistoryImport.Review fresh = get(j.historyScan(A, "Test Name", ITEMS, NOW)).files.get(0);
    same(fresh.named.size(), 4, "the changed file is read again");
    // the player states a former name afterwards: the same file is reviewed again, with it
    put(root, PluginJournal.PREFERENCES_FILE, "{\"oldNames\": {\"Old Name\": \"Test Name\"}}");
    same(get(j.historyScan(A, "Test Name", ITEMS, NOW)).files.get(0).named.size(), 5, "a former name stated after the first review is picked up");
    // a file too large to read is not read
    StringBuilder big = new StringBuilder(HEADER);
    while (big.length() <= HistoryImport.MAX_FILE_BYTES) big.append(FLIPS, HEADER.length(), FLIPS.length());
    put(root, "zz-big.csv", big.toString());
    HistoryImport.Review tooBig = null;
    for (HistoryImport.Review x : get(j.historyScan(A, "Test Name", ITEMS, NOW)).files) if (x.fileName.equals("zz-big.csv")) tooBig = x;
    check(tooBig != null && (HistoryImport.TOO_LARGE + HistoryImport.NOTHING_IMPORTED).equals(tooBig.unreadable), "a file over the limit is refused unread");
    PluginJournalTest.stop(j);
  }
}
