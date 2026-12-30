package com.evi.live.journal;

import static com.evi.live.Texts.text;
import lombok.*;
import com.google.gson.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * The history import (2 Dec 2026): a CSV the player placed in the plugin's {@code import} folder, turned into a REVIEW -- what
 * would be imported for the logged-in character, what is left out and why -- and, once the player confirms it, into the
 * requests {@link Store#importFlips} takes. Pure: no file, no clock of its own, no store. {@link CsvImport} reads the table;
 * this class decides which of its rows may become an imported flip.
 *
 * <p>The rules, each deliberate:
 * <ul>
 *   <li><b>One character.</b> A row naming a character is taken only when that name is the logged-in character's
 *       ({@link CharacterNames}, a stated former name resolved through {@link OldNames}). A row naming NO character is kept
 *       apart ({@link Review#unnamed}) and taken only when the player says every such row is this character's.</li>
 *   <li><b>Nothing guessed.</b> A row with no quantity (an unfinished trade), no buy or sell time, no cost, or an item name
 *       the catalogue does not hold is left out and counted with its reason; a missing figure is never filled in.</li>
 *   <li><b>The profit is the file's own</b>, and only after the player confirms it is after tax (the review screen's box).</li>
 *   <li><b>A number is never read two ways.</b> The table is read with "." and with "," as the decimal mark; when the two
 *       readings differ and neither is clearly the right one, the file is refused rather than read by a guess.</li>
 *   <li>A trade already held (by fingerprint or by content) is not offered again, so a file adds only what is new. A trade ID
 *       counts as the same trade only for the same item and buy time: two trackers both number their trades from 1.</li>
 *   <li>A trade the player already reviewed in EVI is left out: the ranking reads both lists and would count it twice. One EVI
 *       only matched by itself is taken, because the ranking does not read those; the Ledger lists it once.</li>
 * </ul>
 */
public final class HistoryImport {
  private HistoryImport() {}

  /** Every import made here carries a source that begins with this, then the account's first 8 characters. */
  static final String SOURCE_PREFIX = "csv:";
  /** A file larger than this is not read at all ({@link CsvImport}'s own text limit). */
  static final long MAX_FILE_BYTES = 10_000_000L;
  /** {@link Store#importFlips} takes at most this many flips per request. */
  static final int CHUNK = 500;
  private static final long INT32_MAX = 2147483647L;
  private static final long MAX_SAFE = 9007199254740991L;

  static final String NOTHING_IMPORTED = " Nothing was imported.";
  public static final String NOT_CSV = text("not-csv");
  static final String TOO_LARGE = "This file is larger than 10 MB, so EVI did not read it.";
  static final String NO_TRADES = "EVI found no trades in this file.";
  static final String AMBIGUOUS = text("ambiguous");
  public static final String USED = text("used");
  public static final String CHANGED = "The file changed after you reviewed it. Review it again.";

  /** One row that may become an imported flip. */
  @RequiredArgsConstructor
  public static final class Row {
    final int row;
    final String fp;
    public final int itemId;
    public final String item;
    public final long quantity, capital, profit, firstBuy, lastSell;
  }

  /** What EVI made of one file, for one character. Immutable. */
  public static final class Review {
    public final String fileName;
    /** The file as it was when read (name, size, time): an import is refused when this no longer matches. */
    public final String token, characterName;
    /** Why the file cannot be read, as a sentence; null when it can. */
    public final String unreadable;
    /** The headings found, when the file got that far (for a file that cannot be read). */
    public final List<String> headings;
    /** "Headings it understands for profit: ..." for the column that is missing; null otherwise. */
    public final String understood;
    /** How EVI read the columns: {what, heading}. */
    public final List<String[]> columns;
    /** Rows that hold anything at all. */
    public final int rows;
    /** New, importable rows naming this character; and those naming no character. */
    public final List<Row> named, unnamed;
    public final int otherCharacter, unfinished, noTime, noCost, unknownRows, refused, duplicates, alreadyHeld, reviewedInEvi;
    final String unknownExample, refusedExample;
    /** Whether the file has a character column at all. */
    final boolean accountColumn;
    /** The heading the after-tax box names ("Profit"). */
    final String taxHeading;

    Review(String fileName, String token, String characterName, String unreadable, List<String> headings, String understood,
           List<String[]> columns, int rows, List<Row> named, List<Row> unnamed, int otherCharacter, int unfinished, int noTime,
           int noCost, int unknownRows, int refused, int duplicates, int alreadyHeld, int reviewedInEvi, String unknownExample, String refusedExample,
           boolean accountColumn, String taxHeading) {
      this.fileName = fileName;
      this.token = token;
      this.characterName = characterName;
      this.unreadable = unreadable;
      this.headings = Collections.unmodifiableList(headings);
      this.understood = understood;
      this.columns = Collections.unmodifiableList(columns);
      this.rows = rows;
      this.named = Collections.unmodifiableList(named);
      this.unnamed = Collections.unmodifiableList(unnamed);
      this.otherCharacter = otherCharacter;
      this.unfinished = unfinished;
      this.noTime = noTime;
      this.noCost = noCost;
      this.unknownRows = unknownRows;
      this.refused = refused;
      this.duplicates = duplicates;
      this.alreadyHeld = alreadyHeld;
      this.reviewedInEvi = reviewedInEvi;
      this.unknownExample = unknownExample;
      this.refusedExample = refusedExample;
      this.accountColumn = accountColumn;
      this.taxHeading = taxHeading;
    }

    public boolean readable() { return unreadable == null; }

    /** Whether the file holds anything new for this character (with or without the rows naming no character). */
    public boolean hasNew() { return readable() && named.size() + unnamed.size() > 0; }

    /** The rows an import takes: those naming the character, and those naming none only when the player said so. */
    public List<Row> take(boolean unnamedToo) {
      if (!unnamedToo || unnamed.isEmpty()) return named;
      List<Row> all = new ArrayList<>(named);
      all.addAll(unnamed);
      all.sort((a, b) -> Integer.compare(a.row, b.row));
      return all;
    }

    /** "The Profit column is after GE tax". */
    public String taxBox() { return "The " + taxHeading + " column is after GE tax"; }

    /** The second box, when rows name no character; null when none does. */
    public String mineBox() {
      if (unnamed.isEmpty()) return null;
      return accountColumn ? "The " + n(unnamed.size()) + (unnamed.size() == 1 ? " row that names" : " rows that name") + " no character "
        + (unnamed.size() == 1 ? "is " : "are ") + characterName
        : "Every row is " + characterName;
    }

    /** "1,180 finished trades for Name". */
    public String headline(boolean unnamedToo) {
      int k = take(unnamedToo).size();
      return n(k) + (k == 1 ? " finished trade for " : " finished trades for ") + characterName;
    }

    /** "12 Sep 2025 to 9 Nov 2026 · 204 items"; null when nothing would be taken. */
    public String span(boolean unnamedToo, ZoneId zone) {
      List<Row> rows = take(unnamedToo);
      if (rows.isEmpty()) return null;
      long from = Long.MAX_VALUE, to = Long.MIN_VALUE;
      Set<Integer> items = new HashSet<>();
      for (Row r : rows) {
        from = Math.min(from, r.firstBuy);
        to = Math.max(to, r.lastSell);
        items.add(r.itemId);
      }
      DateTimeFormatter f = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.US).withZone(zone);
      return f.format(Instant.ofEpochMilli(from)) + " to " + f.format(Instant.ofEpochMilli(to)) + " · " + n(items.size())
        + (items.size() == 1 ? " item" : " items");
    }

    /** "First row: Blood rune x 2,000, profit 1,720"; null when nothing would be taken. */
    public String firstRow(boolean unnamedToo) {
      List<Row> rows = take(unnamedToo);
      if (rows.isEmpty()) return null;
      Row r = rows.get(0);
      return "First row: " + r.item + " x " + n(r.quantity) + ", profit " + n(r.profit);
    }

    /**
     * What is not taken and why, non-zero counts only, joined with commas; null when everything is taken. The rows naming no
     * character count as left out until the player says they are this character's.
     */
    public String leftOut(boolean unnamedToo) {
      List<String> p = new ArrayList<>();
      if (otherCharacter > 0) p.add(n(otherCharacter) + rows(otherCharacter) + " of another character");
      if (!unnamedToo && !unnamed.isEmpty()) p.add(n(unnamed.size()) + rows(unnamed.size()) + " naming no character");
      if (alreadyHeld > 0) p.add(n(alreadyHeld) + " already imported");
      if (reviewedInEvi > 0) p.add(n(reviewedInEvi) + " you already reviewed in EVI");
      if (unfinished > 0) p.add(n(unfinished) + " unfinished");
      if (duplicates > 0) p.add(n(duplicates) + " listed twice");
      if (noTime > 0) p.add(n(noTime) + " with no buy or sell time");
      if (noCost > 0) p.add(n(noCost) + " with no cost");
      if (unknownRows > 0) p.add(n(unknownRows) + rows(unknownRows) + " with an item name EVI does not know (" + unknownExample + ")");
      if (refused > 0) p.add(n(refused) + rows(refused) + " EVI could not read (" + refusedExample + ")");
      return p.isEmpty() ? null : String.join(", ", p);
    }
  }

  private static String rows(int k) { return k == 1 ? " row" : " rows"; }

  static String n(long v) { return String.format(Locale.US, "%,d", v); }

  /** An import this character already holds: its source, the file name it was made from, how many trades. */
  @RequiredArgsConstructor
  public static final class Held {
    public final String source, label;
    public final int count;
  }

  /** What is in the import folder for one character, at one moment. */
  public static final class Scan {
    /** Every CSV, in name order, as reviewed. */
    public final List<Review> files;
    /** Spreadsheet files EVI does not read (.xlsx, .xls, .ods), in name order. */
    public final List<String> notCsv;
    public final List<Held> held;
    /** False while the item names are not loaded: nothing was reviewed, look again later. */
    public final boolean itemsLoaded;

    public Scan(List<Review> files, List<String> notCsv, List<Held> held, boolean itemsLoaded) {
      this.files = Collections.unmodifiableList(files);
      this.notCsv = Collections.unmodifiableList(notCsv);
      this.held = Collections.unmodifiableList(held);
      this.itemsLoaded = itemsLoaded;
    }
  }

  /** What an import or a take-back did. {@code error} is a sentence, or null. */
  @RequiredArgsConstructor
  public static final class Result {
    public final String fileName, source;
    public final int accepted, removed;
    public final String leftOut, error;

    /** "1,180 trades from flips.csv". */
    public String headline() { return n(accepted) + (accepted == 1 ? " trade from " : " trades from ") + fileName; }
  }

  // ------------------------------------------------------------------------------------------------------- names

  /** Whether a file in the import folder is one EVI reads as trade history. */
  static boolean isCsv(String fileName) { return fileName != null && fileName.toLowerCase(Locale.ROOT).endsWith(".csv"); }

  /** A spreadsheet the player must save as CSV first. */
  static boolean isSpreadsheet(String fileName) {
    if (fileName == null) return false;
    String f = fileName.toLowerCase(Locale.ROOT);
    return f.endsWith(".xlsx") || f.endsWith(".xls") || f.endsWith(".ods");
  }

  /**
   * The source an import of {@code fileName} by {@code account} carries (at most 40 characters, the Store's limit): the prefix,
   * the account's first 8 characters, a hash of the whole file name, and as much of the name as fits. One file of one
   * character is one source, so taking an import back out touches nothing else.
   */
  public static String source(String account, String fileName) {
    String name = fileName == null ? "" : fileName;
    int h = 0x811c9dc5;
    for (char c : name.toLowerCase(Locale.ROOT).toCharArray()) {
      h ^= c;
      h *= 0x01000193;
    }
    String shown = name.length() > 18 ? name.substring(0, 18) : name;
    return accountPrefix(account) + String.format(Locale.ROOT, "%08x", h) + ":" + shown;
  }

  static String accountPrefix(String account) {
    String a = account == null ? "" : account;
    return SOURCE_PREFIX + (a.length() > 8 ? a.substring(0, 8) : a) + ":";
  }

  /** The file name a source shows (cut at 18 characters when it was longer). */
  public static String label(String source) {
    int at = source == null ? -1 : source.indexOf(':', source.indexOf(':', SOURCE_PREFIX.length()) + 1);
    return at < 0 ? String.valueOf(source) : source.substring(at + 1);
  }

  /** The imports {@code account} holds that were made from a file, in source order. */
  public static List<Held> held(String account, List<ImportedFlip> flips) {
    String prefix = accountPrefix(account);
    Map<String, Integer> counts = new TreeMap<>();
    for (ImportedFlip f : flips) if (f.source != null && f.source.startsWith(prefix)) counts.merge(f.source, 1, Integer::sum);
    List<Held> out = new ArrayList<>();
    for (var e : counts.entrySet()) out.add(new Held(e.getKey(), label(e.getKey()), e.getValue()));
    return out;
  }

  // ------------------------------------------------------------------------------------------------------ review

  private static final Map<String, String> LABELS = new LinkedHashMap<>();

  static {
    LABELS.put("item", "Item");
    LABELS.put("profit", "Profit");
    LABELS.put("netProceeds", "Sale proceeds");
    LABELS.put("quantity", "Quantity");
    LABELS.put("buyPrice", "Buy price");
    LABELS.put("capital", "Total cost");
    LABELS.put("boughtAt", "Bought at");
    LABELS.put("soldAt", "Sold at");
    LABELS.put("account", "Character");
    LABELS.put("sourceId", "Trade ID");
  }

  private static Review unreadable(String fileName, String token, String name, String why, List<String> headings, String understood) {
    return new Review(fileName, token, name, why, headings == null ? Collections.emptyList() : headings, understood,
      Collections.emptyList(), 0, Collections.emptyList(), Collections.emptyList(), 0, 0, 0, 0, 0, 0, 0, 0, 0, null, null, false, "Profit");
  }

  /** A file that is not a CSV, or too large to read: no content was looked at. */
  static Review unread(String fileName, String token, String name, String why) { return unreadable(fileName, token, name, why, null, null); }

  private static String understood(String what, String... fields) {
    List<String> shown = new ArrayList<>();
    for (String field : fields) for (String a : CsvImport.aliases().get(field)) shown.add(Character.toUpperCase(a.charAt(0)) + a.substring(1));
    return "Headings it understands for " + what + ": " + String.join(", ", shown)
      + ". Rename the column in your spreadsheet, save, and it is read again.";
  }

  /**
   * The file lacks a column EVI needs, or has two that could be it ({@link CsvImport#suggestMapping} takes a heading only when
   * exactly one fits). Said once for the file, instead of counting every row as unfinished or without a time.
   */
  private static Review missing(String fileName, String token, String name, List<String> header, String column, String what, String... fields) {
    for (String field : fields) {
      List<String> fits = new ArrayList<>();
      for (String h : header) {
        String t = CsvImport.jsTrim(h == null ? "" : h);
        if (CsvImport.aliases().get(field).contains(t.toLowerCase(Locale.ROOT))) fits.add(t);
      }
      if (fits.size() > 1)
        return unreadable(fileName, token, name, "More than one column could be " + column + ": " + String.join(", ", fits) + "." + NOTHING_IMPORTED,
          clean(header), "Rename every one that is not " + column + " in your spreadsheet, save, and it is read again.");
    }
    return unreadable(fileName, token, name, "EVI could not tell which column is " + column + "." + NOTHING_IMPORTED, clean(header), understood(what, fields));
  }

  private static List<String> clean(List<String> header) {
    List<String> out = new ArrayList<>();
    for (String h : header) {
      String t = CsvImport.jsTrim(h == null ? "" : h);
      if (!t.isEmpty()) out.add(t.length() > 30 ? t.substring(0, 30) : t);
      if (out.size() == 12) break;
    }
    return out;
  }

  /** Every figure as read, not only the fingerprint: with a trade ID that names the ID alone, whatever the numbers became. */
  private static String signature(CsvImport.Preview p) {
    var b = new StringBuilder();
    for (CsvImport.Record r : p.records)
      b.append(r.row).append(' ').append(r.fp).append(' ').append(r.quantity).append(' ').append(r.capital).append(' ').append(r.profit).append('\n');
    return b.toString();
  }

  /**
   * What {@code text} (the file's content) holds for the character {@code characterName} of {@code account}.
   *
   * @param items            the item catalogue (id and name)
   * @param heldFingerprints the fingerprints of every imported flip the store holds
   * @param heldContent      their {@link ImportedFlip#contentKey}s
   * @param reviewed         the flips this character reviewed in EVI: a row that is one of them is left out
   * @param now              epoch milliseconds: a sale dated after it is refused
   */
  static Review review(String fileName, String token, String text, String account, String characterName, OldNames oldNames,
                              List<CsvImport.Named> items, Set<String> heldFingerprints, Set<String> heldContent,
                              List<ManualFlip> reviewed, long now) {
    String me = CharacterNames.key(characterName);
    if (me == null) return unreadable(fileName, token, characterName, text("imports-a-file"), null, null);
    // The delimiter: the first of comma, semicolon and tab under which both the item and the profit are found.
    List<List<String>> table = null, widest = null;
    Map<String, Integer> mapping = null;
    String parseError = null;
    for (String d : new String[]{",", ";", "\t"}) {
      List<List<String>> t;
      try {
        t = CsvImport.parseDelimited(text, d);
      } catch (IllegalArgumentException e) {
        if (parseError == null) parseError = e.getMessage();
        continue;
      }
      if (t.isEmpty()) continue;
      if (widest == null || t.get(0).size() > widest.get(0).size()) widest = t;
      Map<String, Integer> m = CsvImport.suggestMapping(t.get(0));
      if (m.containsKey("item") && (m.containsKey("profit") || m.containsKey("netProceeds"))) {
        table = t;
        mapping = m;
        break;
      }
    }
    if (table == null) {
      if (widest == null) return unreadable(fileName, token, characterName, (parseError == null ? NO_TRADES : "EVI could not read this file as a table: " + parseError) + NOTHING_IMPORTED, null, null);
      Map<String, Integer> m = CsvImport.suggestMapping(widest.get(0));
      if (!m.containsKey("item")) return missing(fileName, token, characterName, widest.get(0), "the item", "the item", "item");
      return missing(fileName, token, characterName, widest.get(0), "the profit", "profit", "profit");
    }
    List<String> headings = clean(table.get(0));
    if (table.size() < 2) return unreadable(fileName, token, characterName, NO_TRADES + NOTHING_IMPORTED, headings, null);
    List<String> header = table.get(0);
    if (!mapping.containsKey("quantity")) return missing(fileName, token, characterName, header, "the quantity", "the quantity", "quantity");
    if (!mapping.containsKey("capital") && !mapping.containsKey("buyPrice"))
      return missing(fileName, token, characterName, header, "the cost", "the cost", "capital", "buyPrice");
    if (!mapping.containsKey("boughtAt")) return missing(fileName, token, characterName, header, "the buy time", "the buy time", "boughtAt");
    if (!mapping.containsKey("soldAt")) return missing(fileName, token, characterName, header, "the sell time", "the sell time", "soldAt");
    // The decimal mark: read both ways; a file whose two readings differ with no clear winner is refused, never guessed.
    CsvImport.Preview dot, comma;
    try {
      dot = CsvImport.previewTable(table, mapping, new CsvImport.Options("after-tax", "csv", "."));
      comma = CsvImport.previewTable(table, mapping, new CsvImport.Options("after-tax", "csv", ","));
    } catch (IllegalArgumentException e) {
      return unreadable(fileName, token, characterName, "EVI could not read this file: " + e.getMessage() + NOTHING_IMPORTED, headings, null);
    }
    CsvImport.Preview preview;
    if (signature(dot).equals(signature(comma)) && dot.errors.size() == comma.errors.size()) preview = dot;
    else if (dot.errors.size() < comma.errors.size()) preview = dot;
    else if (comma.errors.size() < dot.errors.size()) preview = comma;
    else return unreadable(fileName, token, characterName, AMBIGUOUS + NOTHING_IMPORTED, headings, null);

    List<String[]> columns = new ArrayList<>();
    for (var e : LABELS.entrySet()) {
      Integer at = mapping.get(e.getKey());
      if (at != null) columns.add(new String[]{e.getValue(), CsvImport.jsTrim(table.get(0).get(at))});
    }
    String taxHeading = CsvImport.jsTrim(table.get(0).get(mapping.containsKey("profit") ? mapping.get("profit") : mapping.get("netProceeds")));

    var resolver = CsvImport.itemResolver(items);
    Map<Integer, String> names = new HashMap<>();
    if (items != null) for (CsvImport.Named it : items) if (it != null && it.name != null) names.put(it.id, it.name);

    List<Row> named = new ArrayList<>(), unnamed = new ArrayList<>();
    int other = 0, unfinished = 0, noTime = 0, noCost = 0, unknown = 0, refused = preview.errors.size(), duplicates = 0, held = 0, inEvi = 0;
    List<ManualFlip> unclaimed = new ArrayList<>(reviewed); // each reviewed flip stands for one row at most
    String unknownExample = null;
    String refusedExample = preview.errors.isEmpty() ? null : "row " + preview.errors.get(0).row + ": " + preview.errors.get(0).message;
    Set<String> batch = new HashSet<>();
    for (CsvImport.Record r : preview.records) {
      boolean mine = false;
      if (r.account != null) {
        String k = CharacterNames.key(r.account);
        String current = oldNames.currentOf(k); // a stated former name: compared as its current name, and only as that
        if (!oldNames.refused(k) && me.equals(current != null ? current : k)) mine = true;
        else {
          other++;
          continue;
        }
      }
      if (r.quantity == null) { unfinished++; continue; }
      if (r.duplicateOf != null) { duplicates++; continue; }
      if (r.boughtAt == null || r.soldAt == null) { noTime++; continue; }
      if (r.capital == null) { noCost++; continue; }
      Integer id = resolver.resolve(r.item);
      if (id == null) {
        unknown++;
        if (unknownExample == null) unknownExample = r.item.length() > 40 ? r.item.substring(0, 40) : r.item;
        continue;
      }
      String why = null;
      String fp = fingerprint(r, id);
      long capital = Math.round(r.capital);
      long profit = (long) r.profit;
      String item = names.get(id);
      if (r.quantity < 1 || r.quantity > INT32_MAX) why = "the quantity is out of range";
      // The record takes a cost up to 2^31 - 1 and no more (Store.importFlips, as the reference engine's): a row past it
      // would make the WHOLE import fail after this review had accepted it.
      else if (capital > INT32_MAX || Math.abs(profit) > MAX_SAFE || capital + profit > MAX_SAFE) why = "a figure is too large";
      else if (capital + profit < 0) why = "the loss is larger than the cost";
      else if (r.boughtAt < 1) why = "the buy time is out of range";
      else if (r.soldAt > now) why = "the sale is dated in the future";
      else if (fp.length() > 300 || item == null || item.isEmpty() || item.length() > 150 || id < 1) why = "the item name is too long";
      if (why != null) {
        refused++;
        if (refusedExample == null) refusedExample = "row " + r.row + ": " + why;
        continue;
      }
      Row row = new Row(r.row, fp, id, item, (long) (double) r.quantity, capital, profit, r.boughtAt, r.soldAt);
      String content = contentKey(row, account);
      if (heldFingerprints.contains(fp) || heldContent.contains(content)) { held++; continue; }
      if (claim(unclaimed, row)) { inEvi++; continue; }
      if (!batch.add(content)) { duplicates++; continue; }
      (mine ? named : unnamed).add(row);
    }
    return new Review(fileName, token, characterName, null, headings, null, columns, preview.records.size() + preview.errors.size(),
      named, unnamed, other, unfinished, noTime, noCost, unknown, refused, duplicates, held, inEvi, unknownExample, refusedExample,
      mapping.containsKey("account"), taxHeading);
  }

  /**
   * What the store remembers the row by. A row with a trade ID is that ID AND the item and buy time: trackers number from 1, so
   * the ID alone would make another tracker's trade "already imported". A re-exported trade whose sale went on keeps all three.
   */
  static String fingerprint(CsvImport.Record r, int itemId) { return r.sourceId == null ? r.fp : itemId + "|" + r.boughtAt + "|" + r.fp; }

  /** Takes the reviewed flip that is this row (the nearest sale, when several fit) out of {@code unclaimed}. */
  private static boolean claim(List<ManualFlip> unclaimed, Row row) {
    ManualFlip best = null;
    for (ManualFlip f : unclaimed)
      if (ImportedFlip.sameTrade(row.itemId, row.quantity, row.lastSell, f.itemId, f.quantity, f.lastSell)
        && (best == null || Math.abs(f.lastSell - row.lastSell) < Math.abs(best.lastSell - row.lastSell))) best = f;
    return best != null && unclaimed.remove(best);
  }

  /** {@link ImportedFlip#contentKey} of the flip {@code r} becomes for {@code account}. */
  static String contentKey(Row r, String account) {
    return r.itemId + "|" + (account == null ? "" : account) + "|" + r.quantity + "|" + r.profit + "|" + r.firstBuy + "|" + r.lastSell;
  }

  /** The {@link Store#importFlips} requests that take {@code rows} for {@code account}, at most {@value #CHUNK} flips each. */
  static List<JsonObject> requests(String source, String account, List<Row> rows) {
    List<JsonObject> out = new ArrayList<>();
    for (int i = 0; i < rows.size(); i += CHUNK) {
      var flips = new JsonArray();
      for (Row r : rows.subList(i, Math.min(rows.size(), i + CHUNK))) {
        var f = new JsonObject();
        f.addProperty("fp", r.fp);
        f.addProperty("itemId", r.itemId);
        f.addProperty("item", r.item);
        f.addProperty("quantity", r.quantity);
        f.addProperty("capital", r.capital);
        f.addProperty("profit", r.profit);
        f.addProperty("firstBuy", r.firstBuy);
        f.addProperty("lastSell", r.lastSell);
        f.addProperty("account", account);
        flips.add(f);
      }
      var req = new JsonObject();
      req.addProperty("source", source);
      req.add("flips", flips);
      out.add(req);
    }
    return out;
  }

  /** The request that takes every flip of {@code source} back out. */
  static JsonObject removal(String source) {
    var req = new JsonObject();
    req.addProperty("source", source);
    req.addProperty("remove", true);
    return req;
  }

  /** The file names of a folder listing that matter here, sorted: CSVs first list, spreadsheets second. */
  static List<List<String>> sort(List<String> fileNames) {
    Set<String> csv = new TreeSet<>(), sheets = new TreeSet<>();
    for (String f : fileNames) {
      if (isCsv(f)) csv.add(f);
      else if (isSpreadsheet(f)) sheets.add(f);
    }
    List<List<String>> out = new ArrayList<>();
    out.add(new ArrayList<>(csv));
    out.add(new ArrayList<>(sheets));
    return out;
  }
}
