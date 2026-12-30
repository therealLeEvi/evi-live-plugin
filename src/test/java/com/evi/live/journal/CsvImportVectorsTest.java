package com.evi.live.journal;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * CsvImport against the REAL JS (bridge/csvImport.mjs), over the vectors tools/parity-csv-vectors.mjs recorded: every
 * answer, and for every refusal the exact sentence. Synthetic inputs only.
 */
public final class CsvImportVectorsTest {
  static int compared;
  static final List<String> diffs = new ArrayList<>();

  static void fail(String where, String what) {
    if (diffs.size() < 25) diffs.add(where + ": " + what);
    else if (diffs.size() == 25) diffs.add("...");
  }

  static String str(JsonElement e) { return e == null || e.isJsonNull() ? null : e.getAsString(); }

  static boolean sameNumber(JsonElement exp, Number act) {
    if (exp == null || exp.isJsonNull()) return act == null;
    return act != null && exp.getAsDouble() == act.doubleValue();
  }

  static boolean sameString(JsonElement exp, String act) {
    String e = str(exp);
    return e == null ? act == null : e.equals(act);
  }

  public static void main(String[] args) throws Exception {
    JsonElement root = ParityJson.read("/parity/csv-import-vectors.json.gz");
    if (root == null) throw new AssertionError("csv-import-vectors.json.gz is missing: run tools/parity-csv-vectors.mjs and tools/parity-copy-public.mjs");
    JsonObject calls = root.getAsJsonObject().getAsJsonObject("calls");
    if (!CsvImport.FIELDS.equals(strings(root.getAsJsonObject().getAsJsonArray("fields")))) throw new AssertionError("FIELDS differ from the JS list");
    delimited(calls.getAsJsonArray("parseDelimited"));
    numbers(calls.getAsJsonArray("parseNumber"));
    times(calls.getAsJsonArray("parseTime"));
    mappings(calls.getAsJsonArray("suggestMapping"));
    previews(calls.getAsJsonArray("previewTable"));
    resolvers(calls.getAsJsonArray("itemResolver"));
    if (!diffs.isEmpty()) throw new AssertionError(diffs.size() + " CSV import divergence(s) from the JS:\n  " + String.join("\n  ", diffs));
    if (compared < 1000) throw new AssertionError("only " + compared + " vectors compared: the file is not the one the tool writes");
    System.out.println("PASS: CSV import vs the JS (parseDelimited, parseNumber, parseTime, suggestMapping, previewTable, itemResolver): "
      + compared + " calls, 0 divergences");
  }

  static List<String> strings(JsonArray a) {
    List<String> out = new ArrayList<>();
    for (JsonElement e : a) out.add(str(e));
    return out;
  }

  static List<List<String>> table(JsonArray a) {
    List<List<String>> out = new ArrayList<>();
    for (JsonElement r : a) out.add(strings(r.getAsJsonArray()));
    return out;
  }

  /** Runs one call; returns null and records a diff when the refusal (or its absence) is not the JS's. */
  interface Call<T> { T run(); }

  static <T> T expect(JsonObject c, String where, Call<T> call) {
    compared++;
    String wantError = str(c.get("error"));
    try {
      T got = call.run();
      if (wantError != null) { fail(where, "the JS refuses with \"" + wantError + "\", Java answered"); return null; }
      return got;
    } catch (IllegalArgumentException e) {
      if (wantError == null) fail(where, "Java refuses with \"" + e.getMessage() + "\", the JS answers");
      else if (!wantError.equals(e.getMessage())) fail(where, "refusal \"" + e.getMessage() + "\", the JS says \"" + wantError + "\"");
      return null;
    }
  }

  static void delimited(JsonArray calls) {
    int n = 0;
    for (JsonElement e : calls) {
      JsonObject c = e.getAsJsonObject();
      String where = "parseDelimited[" + (n++) + "]";
      List<List<String>> got = expect(c, where, () -> CsvImport.parseDelimited(str(c.get("text")), str(c.get("delimiter"))));
      if (got != null && !got.equals(table(c.getAsJsonArray("out")))) fail(where, "rows " + got + ", the JS " + c.get("out"));
    }
  }

  static void numbers(JsonArray calls) {
    int n = 0;
    for (JsonElement e : calls) {
      JsonObject c = e.getAsJsonObject();
      String where = "parseNumber[" + (n++) + "] " + c.get("value") + " / " + c.get("decimal");
      boolean refused = c.has("error");
      Double got = expect(c, where, () -> CsvImport.parseNumber(str(c.get("value")), str(c.get("decimal"))));
      if (!refused && !sameNumber(c.get("out"), got)) fail(where, got + ", the JS " + c.get("out"));
    }
  }

  static void times(JsonArray calls) {
    int n = 0;
    for (JsonElement e : calls) {
      JsonObject c = e.getAsJsonObject();
      String where = "parseTime[" + (n++) + "] " + c.get("value");
      boolean refused = c.has("error");
      Long got = expect(c, where, () -> CsvImport.parseTime(str(c.get("value"))));
      if (!refused && !sameNumber(c.get("out"), got)) fail(where, got + ", the JS " + c.get("out"));
    }
  }

  static Map<String, Integer> mapping(JsonObject o) {
    Map<String, Integer> out = new LinkedHashMap<>();
    for (Map.Entry<String, JsonElement> e : o.entrySet()) {
      double v = e.getValue().getAsDouble();
      out.put(e.getKey(), v == Math.rint(v) ? (Integer) (int) v : null); // a fractional index is "not an integer": invalid in both
    }
    return out;
  }

  static void mappings(JsonArray calls) {
    int n = 0;
    for (JsonElement e : calls) {
      JsonObject c = e.getAsJsonObject();
      compared++;
      Map<String, Integer> got = CsvImport.suggestMapping(strings(c.getAsJsonArray("headers")));
      Map<String, Integer> want = mapping(c.getAsJsonObject("out"));
      if (!got.equals(want)) fail("suggestMapping[" + n + "] " + c.get("headers"), got + ", the JS " + want);
      n++;
    }
  }

  static void notes(String where, String kind, JsonArray want, List<CsvImport.Note> got) {
    if (want.size() != got.size()) { fail(where, kind + ": " + got.size() + ", the JS " + want.size()); return; }
    for (int i = 0; i < got.size(); i++) {
      JsonObject w = want.get(i).getAsJsonObject();
      if (w.get("row").getAsInt() != got.get(i).row || !w.get("message").getAsString().equals(got.get(i).message))
        fail(where, kind + "[" + i + "] row " + got.get(i).row + " \"" + got.get(i).message + "\", the JS " + w);
    }
  }

  static void previews(JsonArray calls) {
    int n = 0;
    for (JsonElement e : calls) {
      JsonObject c = e.getAsJsonObject();
      String where = "previewTable[" + (n++) + "]";
      JsonObject o = c.getAsJsonObject("options");
      CsvImport.Options options = new CsvImport.Options(str(o.get("profitMeaning")), str(o.get("source")), str(o.get("decimal")));
      CsvImport.Preview got = expect(c, where, () -> CsvImport.previewTable(table(c.getAsJsonArray("table")), mapping(c.getAsJsonObject("mapping")), options));
      if (got == null) continue;
      JsonObject out = c.getAsJsonObject("out");
      notes(where, "errors", out.getAsJsonArray("errors"), got.errors);
      notes(where, "warnings", out.getAsJsonArray("warnings"), got.warnings);
      JsonArray want = out.getAsJsonArray("records");
      if (want.size() != got.records.size()) { fail(where, "records: " + got.records.size() + ", the JS " + want.size()); continue; }
      for (int i = 0; i < want.size(); i++) {
        JsonObject w = want.get(i).getAsJsonObject();
        CsvImport.Record r = got.records.get(i);
        String at = where + " record " + i;
        if (w.get("row").getAsInt() != r.row) fail(at, "row " + r.row);
        if (!sameString(w.get("fp"), r.fp)) fail(at, "fp " + r.fp + ", the JS " + w.get("fp"));
        if (!sameString(w.get("source"), r.source)) fail(at, "source " + r.source);
        if (!sameString(w.get("sourceId"), r.sourceId)) fail(at, "sourceId " + r.sourceId);
        if (!sameString(w.get("account"), r.account)) fail(at, "account " + r.account);
        if (!sameString(w.get("item"), r.item)) fail(at, "item " + r.item);
        if (!sameString(w.get("identityStrength"), r.identityStrength)) fail(at, "identityStrength " + r.identityStrength);
        if (!sameNumber(w.get("quantity"), r.quantity)) fail(at, "quantity " + r.quantity + ", the JS " + w.get("quantity"));
        if (!sameNumber(w.get("capital"), r.capital)) fail(at, "capital " + r.capital + ", the JS " + w.get("capital"));
        if (!sameNumber(w.get("profit"), r.profit)) fail(at, "profit " + r.profit + ", the JS " + w.get("profit"));
        if (!sameNumber(w.get("hold"), r.hold)) fail(at, "hold " + r.hold + ", the JS " + w.get("hold"));
        if (!sameNumber(w.get("roi"), r.roi)) fail(at, "roi " + r.roi + ", the JS " + w.get("roi"));
        if (!sameNumber(w.get("boughtAt"), r.boughtAt)) fail(at, "boughtAt " + r.boughtAt);
        if (!sameNumber(w.get("soldAt"), r.soldAt)) fail(at, "soldAt " + r.soldAt);
        if (!sameNumber(w.get("duplicateOf"), r.duplicateOf)) fail(at, "duplicateOf " + r.duplicateOf);
        if (w.get("win").getAsBoolean() != r.win || w.get("loss").getAsBoolean() != r.loss) fail(at, "win/loss " + r.win + "/" + r.loss);
      }
    }
  }

  static void resolvers(JsonArray calls) {
    int n = 0;
    for (JsonElement e : calls) {
      JsonObject c = e.getAsJsonObject();
      List<CsvImport.Named> list = new ArrayList<>();
      // The Java catalogue holds whole ids and real names; an entry the JS itself skips (no id, a non-text name) is left out,
      // and one only JS can hold (a fractional id) is left out and not compared.
      List<String> jsOnly = new ArrayList<>();
      for (JsonElement it : c.getAsJsonArray("list")) {
        if (!it.isJsonObject()) continue;
        JsonObject o = it.getAsJsonObject();
        JsonElement id = o.get("id"), name = o.get("name");
        if (id == null || !id.isJsonPrimitive() || !id.getAsJsonPrimitive().isNumber()) continue;
        if (name == null || !name.isJsonPrimitive() || !name.getAsJsonPrimitive().isString()) continue;
        double d = id.getAsDouble();
        if (d != Math.rint(d)) { jsOnly.add(name.getAsString().trim().toLowerCase()); continue; }
        list.add(new CsvImport.Named((int) d, name.getAsString()));
      }
      CsvImport.Resolver resolve = CsvImport.itemResolver(list);
      JsonArray names = c.getAsJsonArray("names"), out = c.getAsJsonArray("out");
      for (int i = 0; i < names.size(); i++) {
        String name = str(names.get(i));
        if (name != null && jsOnly.contains(name.trim().toLowerCase())) continue;
        compared++;
        Integer got = resolve.resolve(name);
        if (!sameNumber(out.get(i), got)) fail("itemResolver[" + n + "] " + names.get(i), got + ", the JS " + out.get(i));
      }
      n++;
    }
  }
}
