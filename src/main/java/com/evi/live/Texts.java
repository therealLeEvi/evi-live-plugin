package com.evi.live;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

/** The longer sentences EVI shows or logs, kept in texts.properties beside this class. */
public final class Texts {
  private Texts() {}

  static final Properties ALL = load();

  private static Properties load() {
    Properties p = new Properties();
    try (InputStream in = Texts.class.getResourceAsStream("texts.properties")) {
      p.load(new InputStreamReader(in, StandardCharsets.UTF_8));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return p;
  }

  public static String text(String key) {
    String t = ALL.getProperty(key);
    if (t == null) throw new IllegalArgumentException("No text named " + key);
    return t;
  }

  /** The text with each {} replaced, in order, by one of {@code args}, written as string concatenation writes it. */
  public static String text(String key, Object... args) {
    String t = text(key);
    var out = new StringBuilder();
    int from = 0;
    for (Object a : args) {
      int at = t.indexOf("{}", from);
      if (at < 0) throw new IllegalArgumentException("Too many values for " + key);
      out.append(t, from, at).append(a);
      from = at + 2;
    }
    if (t.indexOf("{}", from) >= 0) throw new IllegalArgumentException("Too few values for " + key);
    return out.append(t, from, t.length()).toString();
  }
}
