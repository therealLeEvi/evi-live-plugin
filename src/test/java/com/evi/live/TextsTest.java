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

  static void asked(Filepath dir, Set<String> out) throws Exception {
    try (java.util.stream.Stream<Filepath> all = dir.walk(8)) {
      for (Filepath f : all.toArray(Filepath[]::new)) {
        if (!f.isFile() || !f.getFileName().endsWith(".java")) continue;
        Matcher m = Pattern.compile("(?<![\\w.])text\\(\"([^\"]+)\"\\)").matcher(TestFiles.text(f));
        while (m.find()) out.add(m.group(1));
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
    try {
      Texts.text("no-such-text");
      check(false, "an unknown text must fail loudly");
    } catch (IllegalArgumentException expected) {
      check(expected.getMessage().contains("no-such-text"), "it names the key");
    }
    System.out.println("PASS: texts (" + checks + " checks): " + held.size() + " sentences, each asked for by the code and present, none left over");
  }
}
