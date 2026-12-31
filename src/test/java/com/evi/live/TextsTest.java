package com.evi.live;

import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.runelite.client.util.Filepath;

/** Every text the code asks for exists, none is left over, and no sentence carries odds or a word from the old companion app. */
public final class TextsTest {
  static int checks;

  static void check(boolean ok, String message) {
    if (!ok) throw new AssertionError(message);
    checks++;
  }

  /** How many values follow the key of a text(...) call whose key ends at {@code at}. */
  static int values(String code, int at) {
    int depth = 0, n = 0;
    for (int i = at; ; i++) {
      char c = code.charAt(i);
      if (c == '"' || c == '\'') {
        for (int j = i + 1; ; j++) {
          if (code.charAt(j) == '\\') j++;
          else if (code.charAt(j) == c) {
            i = j;
            break;
          }
        }
      } else if ("([{".indexOf(c) >= 0) depth++;
      else if (")]}".indexOf(c) >= 0 && depth-- == 0) return n;
      else if (c == ',' && depth == 0) n++;
    }
  }

  static void asked(Filepath dir, Set<String> out) throws Exception {
    try (java.util.stream.Stream<Filepath> all = dir.walk(8)) {
      for (Filepath f : all.toArray(Filepath[]::new)) {
        if (!f.isFile() || !f.getFileName().endsWith(".java")) continue;
        String code = TestFiles.text(f);
        Matcher m = Pattern.compile("(?<![\\w.])text\\(\"([^\"]+)\"").matcher(code);
        while (m.find()) {
          out.add(m.group(1));
          String t = Texts.ALL.getProperty(m.group(1));
          int given = values(code, m.end());
          check(t == null || given == t.split("\\{}", -1).length - 1, m.group(1) + " takes another number of values than the " + given + " given in " + f.getFileName());
        }
      }
    }
  }

  public static void main(String[] args) throws Exception {
    Set<String> asked = new TreeSet<>();
    asked(TestFiles.project().joinSegment("src").joinSegment("main").joinSegment("java"), asked);
    Set<String> held = new TreeSet<>(Texts.ALL.stringPropertyNames());
    check(asked.size() > 40, "the scan found only " + asked.size() + " texts: it read the wrong folder");
    check(asked.equals(held), "asked for but missing, or held but never asked for: " + asked + " / " + held);
    for (String k : held) {
      String t = Texts.text(k);
      check(!t.trim().isEmpty(), k + " is empty");
      check(!Pattern.compile("\\b(1|one) in \\d|\\bodds\\b|bridge|127\\.0\\.0\\.1|pairing", Pattern.CASE_INSENSITIVE).matcher(t).find(), k + " carries odds or an old word: " + t);
    }
    String two = null;
    for (String k : held) if (Texts.text(k).split("\\{}", -1).length == 3) two = k;
    check(two != null, "no text with two values to try");
    String[] parts = Texts.text(two).split("\\{}", -1);
    check((parts[0] + "{}" + parts[1] + null + parts[2]).equals(Texts.text(two, "{}", null)), "values go in as they are, in order");
    for (Object[] wrong : new Object[][]{{1}, {1, 2, 3}}) {
      boolean refused = false;
      try {
        Texts.text(two, wrong);
      } catch (IllegalArgumentException expected) {
        refused = true;
      }
      check(refused, wrong.length + " values for a text that takes two must fail loudly");
    }
    try {
      Texts.text("no-such-text");
      check(false, "an unknown text must fail loudly");
    } catch (IllegalArgumentException expected) {
      check(expected.getMessage().contains("no-such-text"), "it names the key");
    }
    System.out.println("PASS: texts (" + checks + " checks): " + held.size() + " sentences, each asked for by the code and present, none left over");
  }
}
