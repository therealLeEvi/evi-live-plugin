package com.evi.live.journal;

import static com.evi.live.Texts.text;
import lombok.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.*;

/**
 * Reading a CSV of finished flips from another tracker or a spreadsheet, so a new player does not start from nothing.
 *
 * A port of the bridge's {@code csvImport.mjs}, function for function and message for message (parity vectors:
 * {@code CsvImportVectorsTest}, recorded from the real JS by tools/parity-csv-vectors.mjs). Not written for any one
 * tracker: it parses a delimited file, guesses which column is which from the names trackers actually use, and reports
 * what it matched and what it refused, so a person can see whether the guess was right BEFORE anything is stored.
 *
 * Pure: no disk, no network, no clock. Every refusal is an {@link IllegalArgumentException} carrying the sentence the JS
 * throws. Dates are ISO timestamps with Z or an explicit offset only (what trackers export); a spreadsheet's serial
 * dates are not read here.
 */
public final class CsvImport {
  private CsvImport() {}

  static final List<String> FIELDS = Arrays.asList(
    "item", "profit", "capital", "quantity", "buyPrice", "netProceeds", "boughtAt", "soldAt", "sourceId", "account");
  static final int MAX_ROWS = 50000;
  static final int MAX_COLUMNS = 256;
  static final int MAX_TEXT = 10000000;
  static final double MAX_SAFE = 9007199254740991.0;

  // ------------------------------------------------------------------------------------------------ JS string rules

  /** {@code /\s/}: JS white space and line terminators. */
  static boolean jsSpace(char c) {
    return c == '\t' || c == '\n' || c == 0x0B || c == '\f' || c == '\r' || c == ' ' || c == 0xA0 || c == 0x1680
      || (c >= 0x2000 && c <= 0x200A) || c == 0x2028 || c == 0x2029 || c == 0x202F || c == 0x205F || c == 0x3000 || c == 0xFEFF;
  }

  /** {@code String.prototype.trim}. */
  static String jsTrim(String s) {
    int a = 0, b = s.length();
    while (a < b && jsSpace(s.charAt(a))) a++;
    while (b > a && jsSpace(s.charAt(b - 1))) b--;
    return s.substring(a, b);
  }

  /** {@code JSON.stringify} of a string. */
  static String jsonString(String s) {
    var b = new StringBuilder(s.length() + 2).append('"');
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      switch (c) {
        case '"': b.append("\\\""); break;
        case '\\': b.append("\\\\"); break;
        case '\b': b.append("\\b"); break;
        case '\f': b.append("\\f"); break;
        case '\n': b.append("\\n"); break;
        case '\r': b.append("\\r"); break;
        case '\t': b.append("\\t"); break;
        default:
          boolean lone = Character.isSurrogate(c) && !(Character.isHighSurrogate(c) && i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1)))
            && !(Character.isLowSurrogate(c) && i > 0 && Character.isHighSurrogate(s.charAt(i - 1)));
          if (c < 0x20 || lone) b.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
          else b.append(c);
      }
    }
    return b.append('"').toString();
  }

  /** {@code JSON.stringify} of a finite number: whole values in full, fractions in their shortest decimal form. */
  static String jsNumber(double d) {
    if (d == 0) return "0";
    if (d == Math.rint(d) && Math.abs(d) < 1e21) return new BigDecimal(d).toPlainString();
    var v = new BigDecimal(Double.toString(d)).stripTrailingZeros();
    double abs = Math.abs(d);
    if (abs >= 1e-6 && abs < 1e21) return v.toPlainString();
    String digits = v.unscaledValue().abs().toString();
    int exponent = digits.length() - 1 - v.scale();
    return (d < 0 ? "-" : "") + digits.charAt(0) + (digits.length() > 1 ? "." + digits.substring(1) : "") + "e" + (exponent < 0 ? "-" : "+") + Math.abs(exponent);
  }

  private static String jsonValue(Object o) {
    if (o == null) return "null";
    if (o instanceof String) return jsonString((String) o);
    if (o instanceof Long) return Long.toString((Long) o);
    return jsNumber(((Number) o).doubleValue());
  }

  private static String jsonArray(Object... values) {
    var b = new StringBuilder("[");
    for (int i = 0; i < values.length; i++) b.append(i == 0 ? "" : ",").append(jsonValue(values[i]));
    return b.append(']').toString();
  }

  // ------------------------------------------------------------------------------------------------- parseDelimited

  /** parseDelimited: rows of cells. Tolerates a BOM, a leading {@code sep=X} line, quoted cells and CR / LF / CRLF. */
  static List<List<String>> parseDelimited(String text, String delimiter) {
    if (text == null || text.length() > MAX_TEXT) throw new IllegalArgumentException("File exceeds the 10 MB text limit.");
    if (!(",".equals(delimiter) || ";".equals(delimiter) || "\t".equals(delimiter))) throw new IllegalArgumentException("Choose comma, semicolon or tab.");
    char d = delimiter.charAt(0);
    if (text.startsWith("﻿")) text = text.substring(1);
    // Excel's "sep=," directive: only the FIRST line, and only when it declares a single character (see csvImport.mjs).
    if (text.length() >= 6 && text.regionMatches(true, 0, "sep=", 0, 4)) {
      char declared = text.charAt(4);
      if (declared != '\n' && declared != '\r' && declared != 0x2028 && declared != 0x2029) {
        char next = text.charAt(5);
        if (next == '\r') text = text.substring(text.length() > 6 && text.charAt(6) == '\n' ? 7 : 6);
        else if (next == '\n') text = text.substring(6);
      }
    }
    List<List<String>> rows = new ArrayList<>();
    List<String> row = new ArrayList<>();
    var cell = new StringBuilder();
    boolean quoted = false, closed = false;
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (quoted) {
        if (c == '"') {
          if (i + 1 < text.length() && text.charAt(i + 1) == '"') { cell.append('"'); i++; }
          else { quoted = false; closed = true; }
        } else cell.append(c);
      } else if (c == d) {
        closed = pushCell(row, cell);
      } else if (c == '\n' || c == '\r') {
        if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') i++;
        closed = pushCell(row, cell);
        rows.add(row);
        row = new ArrayList<>();
        if (rows.size() > MAX_ROWS + 1) throw new IllegalArgumentException("Too many rows.");
      } else if (c == '"') {
        if (cell.length() > 0 || closed) throw new IllegalArgumentException("Unexpected quote in CSV.");
        quoted = true;
      } else if (closed) {
        if (!jsSpace(c)) throw new IllegalArgumentException("Unexpected text after a quoted cell.");
      } else cell.append(c);
    }
    if (quoted) throw new IllegalArgumentException("Unclosed quoted cell.");
    if (cell.length() > 0 || !row.isEmpty() || closed) {
      pushCell(row, cell);
      rows.add(row);
      if (rows.size() > MAX_ROWS + 1) throw new IllegalArgumentException("Too many rows.");
    }
    return rows;
  }

  private static boolean pushCell(List<String> row, StringBuilder cell) {
    row.add(cell.toString());
    cell.setLength(0);
    if (row.size() > MAX_COLUMNS) throw new IllegalArgumentException("Too many columns.");
    return false; // closed
  }

  // ---------------------------------------------------------------------------------------------------- parseNumber

  private static final Pattern DOT_NUMBER = Pattern.compile("[+-]?(?:\\d+|\\d{1,3}(?:,\\d{3})+)(?:\\.\\d+)?");
  private static final Pattern COMMA_NUMBER = Pattern.compile("[+-]?(?:\\d+|\\d{1,3}(?:\\.\\d{3})+)(?:,\\d+)?");

  /** parseNumber: null for a blank cell; a refusal for anything that is not a plain number in the chosen convention. */
  static Double parseNumber(String value, String decimal) {
    if (value == null || jsTrim(value).isEmpty()) return null;
    if (!(".".equals(decimal) || ",".equals(decimal))) throw new IllegalArgumentException("Choose a decimal separator.");
    String s = jsTrim(value);
    boolean dot = ".".equals(decimal);
    if (!(dot ? DOT_NUMBER : COMMA_NUMBER).matcher(s).matches()) throw new IllegalArgumentException("Invalid number for the selected decimal separator.");
    s = dot ? s.replace(",", "") : s.replace(".", "").replace(',', '.');
    double n = Double.parseDouble(s);
    if (Double.isNaN(n) || Double.isInfinite(n) || Math.abs(n) > MAX_SAFE) throw new IllegalArgumentException("Number is outside the supported range.");
    return n;
  }

  // ------------------------------------------------------------------------------------------------------ parseTime

  private static final Pattern ISO = Pattern.compile(
    "(\\d{4})-(\\d{2})-(\\d{2})T(\\d{2}):(\\d{2})(?::(\\d{2})(?:\\.(\\d{1,3}))?)?(?:(Z)|([+-])(\\d{2}):(\\d{2}))");

  /** parseTime (ISO): epoch milliseconds, or null for a blank cell. A time with no zone is refused, never guessed. */
  static Long parseTime(String value) {
    if (value == null || jsTrim(value).isEmpty()) return null;
    Matcher m = ISO.matcher(jsTrim(value));
    if (!m.matches()) throw new IllegalArgumentException("Use ISO timestamps with Z or an explicit timezone offset.");
    int year = Integer.parseInt(m.group(1)), month = Integer.parseInt(m.group(2)), day = Integer.parseInt(m.group(3));
    int hour = Integer.parseInt(m.group(4)), minute = Integer.parseInt(m.group(5));
    int second = m.group(6) == null ? 0 : Integer.parseInt(m.group(6));
    int milli = m.group(7) == null ? 0 : Integer.parseInt((m.group(7) + "00").substring(0, 3));
    int offHour = m.group(8) != null ? 0 : Integer.parseInt(m.group(10)), offMinute = m.group(8) != null ? 0 : Integer.parseInt(m.group(11));
    // Date.parse's own limits (V8): a day of 1-31 whatever the month, 24:00:00.000 as the one hour past 23, an offset under a day.
    boolean valid = month >= 1 && month <= 12 && day >= 1 && day <= 31 && minute <= 59 && second <= 59
      && (hour <= 23 || (hour == 24 && minute == 0 && second == 0 && milli == 0)) && offHour <= 23 && offMinute <= 59;
    if (!valid) throw new IllegalArgumentException("Invalid timestamp.");
    if (day > LocalDate.of(year, month, 1).lengthOfMonth()) throw new IllegalArgumentException("Invalid calendar date.");
    long ms = LocalDate.of(year, month, day).toEpochDay() * 86400000L + hour * 3600000L + minute * 60000L + second * 1000L + milli;
    long offset = (offHour * 60L + offMinute) * 60000L;
    if (m.group(8) == null) ms += "-".equals(m.group(9)) ? offset : -offset;
    return ms;
  }

  // ------------------------------------------------------------------------------------------------- suggestMapping

  private static final Map<String, List<String>> ALIASES = new LinkedHashMap<>();

  static {
    ALIASES.put("item", Arrays.asList("item", "item name", "name"));
    ALIASES.put("profit", Arrays.asList("profit", "net profit", "profit after tax"));
    ALIASES.put("capital", Arrays.asList("capital", "buy total", "total cost"));
    // Only 'sold' of a tracker's Bought / Sold pair: a field is accepted when exactly ONE heading matches it.
    ALIASES.put("quantity", Arrays.asList("quantity", "qty", "sold", "units", "amount"));
    ALIASES.put("buyPrice", Arrays.asList("avg. buy price", "buy price"));
    ALIASES.put("netProceeds", Arrays.asList("net proceeds", "sale proceeds after tax"));
    ALIASES.put("boughtAt", Arrays.asList("first buy time", "buy time", "bought at"));
    ALIASES.put("soldAt", Arrays.asList("last sell time", "sell time", "sold at"));
    ALIASES.put("sourceId", Arrays.asList("trade id", "transaction id"));
    ALIASES.put("account", Arrays.asList("account", "character"));
  }

  /** The headings each field answers to, in the order the fields are tried (for a message naming what is understood). */
  static Map<String, List<String>> aliases() { return Collections.unmodifiableMap(ALIASES); }

  /** suggestMapping: field -> column, for every field that exactly one heading names. */
  static Map<String, Integer> suggestMapping(List<String> headers) {
    Map<String, Integer> out = new LinkedHashMap<>();
    for (var e : ALIASES.entrySet()) {
      int found = -1, count = 0;
      for (int i = 0; i < headers.size(); i++) {
        String h = headers.get(i);
        if (e.getValue().contains(jsTrim(h == null ? "null" : h).toLowerCase(Locale.ROOT))) { found = i; count++; }
      }
      if (count == 1) out.put(e.getKey(), found);
    }
    return out;
  }

  // --------------------------------------------------------------------------------------------------- previewTable

  /** previewTable's options. {@code profitMeaning} must be "after-tax": a gross figure is never taken as profit. */
  static final class Options {
    public String profitMeaning, source;
    String decimal = ".";

    Options(String profitMeaning, String source, String decimal) {
      this.profitMeaning = profitMeaning;
      this.source = source;
      this.decimal = decimal == null || decimal.isEmpty() ? "." : decimal;
    }
  }

  /** One accepted row. Nullable fields are null exactly where the JS record holds null. */
  static final class Record {
    int row;
    public String fp, source, sourceId, account, item, identityStrength;
    public Double quantity, capital, hold, roi;
    public double profit;
    boolean win, loss;
    Long boughtAt, soldAt;
    Integer duplicateOf;
  }

  /** A refused row, or something worth knowing about an accepted one. */
  @RequiredArgsConstructor
  static final class Note {
    final int row;
    final String message;
  }

  static final class Preview {
    final List<Record> records = new ArrayList<>();
    final List<Note> errors = new ArrayList<>();
    final List<Note> warnings = new ArrayList<>();
  }

  @RequiredArgsConstructor
  private static final class Seen {
    final int row;
    final String signature;
  }

  private static boolean safeInteger(double d) { return d == Math.rint(d) && Math.abs(d) <= MAX_SAFE; }

  /**
   * previewTable: the rows a table yields under a column mapping -- accepted records, refused rows with the reason, and
   * warnings -- WITHOUT storing anything. Refuses the whole table (an exception) when the item or the profit cannot be
   * found, when the profit is not confirmed as after tax, or when the mapping names a column that is not there.
   */
  static Preview previewTable(List<List<String>> table, Map<String, Integer> mapping, Options options) {
    if (table == null || table.size() < 2 || table.size() > MAX_ROWS + 1) throw new IllegalArgumentException("Choose a table with a header and at least one trade.");
    int width = table.get(0).size();
    if (width > MAX_COLUMNS) throw new IllegalArgumentException("Too many columns.");
    for (var e : mapping.entrySet())
      if (!FIELDS.contains(e.getKey()) || e.getValue() == null || e.getValue() < 0 || e.getValue() >= width) throw new IllegalArgumentException("Invalid column mapping.");
    if (!mapping.containsKey("item")) throw new IllegalArgumentException("Map the item column.");
    if (!mapping.containsKey("profit") && !mapping.containsKey("netProceeds")) throw new IllegalArgumentException("Map net profit or actual net sale proceeds.");
    if (!"after-tax".equals(options.profitMeaning))
      throw new IllegalArgumentException(text("confirm-that-the"));
    String source = jsTrim(options.source == null ? "" : options.source);
    if (source.isEmpty() || source.length() > 100) throw new IllegalArgumentException("Name this log source.");
    Preview out = new Preview();
    Map<String, Seen> seen = new HashMap<>();
    for (int i = 1; i < table.size(); i++) {
      List<String> row = table.get(i);
      boolean blank = true;
      for (String v : row) if (v != null && !jsTrim(v).isEmpty()) { blank = false; break; }
      if (blank) continue;
      try {
        String rawItem = read(row, mapping, "item");
        String item = jsTrim(rawItem == null ? "" : rawItem);
        if (item.isEmpty() || item.length() > 200) throw new IllegalArgumentException("Missing or overly long item name.");
        String lower = item.toLowerCase(Locale.ROOT);
        if (lower.equals("__proto__") || lower.equals("constructor") || lower.equals("prototype")) throw new IllegalArgumentException("Invalid item name.");
        // A quantity of exactly 0 is a trade that has not finished, not a broken file: "no quantity yet".
        Double quantity = parseNumber(read(row, mapping, "quantity"), options.decimal);
        if (quantity != null && quantity == 0) quantity = null;
        Double price = parseNumber(read(row, mapping, "buyPrice"), options.decimal);
        Double capital = parseNumber(read(row, mapping, "capital"), options.decimal);
        Double profit = parseNumber(read(row, mapping, "profit"), options.decimal);
        if (quantity != null && (!safeInteger(quantity) || quantity < 0)) throw new IllegalArgumentException("Quantity must be a whole number and cannot be negative.");
        if (price != null && price < 0) throw new IllegalArgumentException("Buy price cannot be negative.");
        if (capital == null && quantity != null && price != null) capital = quantity * price;
        if (capital != null && (Double.isNaN(capital) || Double.isInfinite(capital) || capital < 0 || capital > MAX_SAFE)) throw new IllegalArgumentException("Invalid total cost.");
        Double proceeds = parseNumber(read(row, mapping, "netProceeds"), options.decimal);
        if (proceeds != null && proceeds < 0) throw new IllegalArgumentException("Net proceeds cannot be negative.");
        if (profit == null) {
          if (proceeds == null || capital == null) throw new IllegalArgumentException("Profit cannot be derived without net proceeds and cost.");
          profit = proceeds - capital;
        }
        if (!safeInteger(profit)) throw new IllegalArgumentException("Net profit must be a whole GP amount.");
        if (proceeds != null && capital != null && Math.abs(profit - (proceeds - capital)) > 0.5) throw new IllegalArgumentException("Profit conflicts with proceeds minus cost.");
        Long boughtAt = parseTime(read(row, mapping, "boughtAt"));
        Long soldAt = parseTime(read(row, mapping, "soldAt"));
        if (boughtAt != null && soldAt != null && soldAt < boughtAt) throw new IllegalArgumentException("Sell time precedes buy time.");
        Double hold = boughtAt != null && soldAt != null ? (soldAt - boughtAt) / 3600000.0 : null;
        String rawId = read(row, mapping, "sourceId"), rawAccount = read(row, mapping, "account");
        String sourceId = jsTrim(rawId == null ? "" : rawId), account = jsTrim(rawAccount == null ? "" : rawAccount);
        if (sourceId.length() > 200 || account.length() > 100) throw new IllegalArgumentException("Source ID or account label is too long.");
        String signature = jsonArray(lower, account, quantity, capital, profit, boughtAt, soldAt);
        String fp = "generic:" + (sourceId.isEmpty() ? jsonArray(source, signature) : jsonArray(source, account, sourceId));
        Seen previous = seen.get(fp);
        if (previous != null && !previous.signature.equals(signature)) throw new IllegalArgumentException("The same source ID has conflicting trade values.");
        if (previous == null) seen.put(fp, new Seen(i + 1, signature));
        if (sourceId.isEmpty()) out.warnings.add(new Note(i + 1, text("no-trade-id")));
        if (hold == null) out.warnings.add(new Note(i + 1, "Hold time unavailable; it will not be guessed."));
        Record r = new Record();
        r.row = i + 1;
        r.fp = fp;
        r.source = source;
        r.sourceId = sourceId.isEmpty() ? null : sourceId;
        r.account = account.isEmpty() ? null : account;
        r.item = item;
        r.quantity = quantity;
        r.capital = capital;
        r.profit = profit;
        r.hold = hold;
        r.roi = capital != null && capital > 0 ? profit / capital : null;
        r.win = profit > 0;
        r.loss = profit < 0;
        r.boughtAt = boughtAt;
        r.soldAt = soldAt;
        r.duplicateOf = previous == null ? null : previous.row;
        r.identityStrength = sourceId.isEmpty() ? "values" : "source-id";
        out.records.add(r);
      } catch (IllegalArgumentException e) {
        out.errors.add(new Note(i + 1, e.getMessage()));
      }
    }
    return out;
  }

  /** The cell a field is mapped to; null when the field is unmapped or the row is shorter than the header. */
  private static String read(List<String> row, Map<String, Integer> mapping, String field) {
    Integer at = mapping.get(field);
    return at == null || at >= row.size() ? null : row.get(at);
  }

  // --------------------------------------------------------------------------------------------------- itemResolver

  /** A catalogue entry: the item's id and its name. */
  @RequiredArgsConstructor
  public static final class Named {
    public final int id;
    public final String name;
  }

  /** name -> item id, or null. See {@link #itemResolver}. */
  public interface Resolver {
    Integer resolve(String name);
  }

  /**
   * itemResolver: an exact name wins; failing that, a name is accepted only when EXACTLY ONE catalogue entry is that name
   * followed by a parenthesis ("Varrock teleport" for "Varrock teleport (tablet)"). A base name with several variants
   * stays unresolved: attributing a trade to the wrong variant would teach EVI a history that never happened.
   */
  static Resolver itemResolver(List<Named> list) {
    Map<String, Integer> byName = new HashMap<>();
    Map<String, Integer> byBase = new HashMap<>(); // a null value: more than one, so never guess
    if (list != null) for (Named it : list) {
      if (it == null || it.name == null) continue;
      String name = jsTrim(it.name);
      if (name.isEmpty()) continue;
      byName.put(name.toLowerCase(Locale.ROOT), it.id);
      int paren = name.indexOf(" (");
      if (paren < 0) continue;
      String base = jsTrim(name.substring(0, paren)).toLowerCase(Locale.ROOT);
      if (base.isEmpty()) continue;
      byBase.put(base, byBase.containsKey(base) ? null : (Integer) it.id);
    }
    return name -> {
      String key = jsTrim(name == null ? "" : name).toLowerCase(Locale.ROOT);
      if (key.isEmpty()) return null;
      Integer exact = byName.get(key);
      if (exact != null) return exact;
      return byBase.get(key);
    };
  }
}
