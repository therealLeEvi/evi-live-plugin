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
}
