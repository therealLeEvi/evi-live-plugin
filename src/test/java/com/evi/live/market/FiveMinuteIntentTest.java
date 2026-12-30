package com.evi.live.market;

import static com.evi.live.market.MarketTestSupport.check;

import com.evi.live.market.MarketTestSupport.Answer;
import com.evi.live.market.MarketTestSupport.FakeWiki;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import net.runelite.client.util.Filepath;

/**
 * 22 Nov 2026, the price graph's five-minute prices, as intent. They are NETWORK TRAFFIC the maintainer agreed to with its
 * README wording first, so every promise in that wording is pinned here: one all-items URL naming no item and nothing about
 * the player; never asked for while the setting is off, and never while logged out; only once no hour of the hourly history
 * is waiting; newest first; at most 288 periods (24 hours) to catch up; one request at a time with the usual spacing; a
 * failure backs off on its own and never slows the latest prices; kept apart from the hourly archive the suggestions read.
 * A fake Wiki and synthetic prices only.
 */
public final class FiveMinuteIntentTest {
  static final long T0 = MarketIntentTest.T0;   // 12:10:00 UTC: the newest settled five-minute period is then 12:00
  static final String FIVE_URL = "https://prices.runescape.wiki/api/v2/osrs/5m?timestamp=";

  private static Function<String, Answer> answers(AtomicBoolean fail) {
    Function<String, Answer> base = MarketIntentTest.wikiAnswers();
    return url -> {
      int i = url.indexOf("/5m?timestamp=");
      if (i < 0) return base.apply(url);
      return fail.get() ? Answer.status(503) : Answer.ok(MarketTestSupport.hourBody(Long.parseLong(url.substring(i + 14)), 5, true));
    };
  }

  private static List<Long> fives(FakeWiki fake) {
    List<Long> out = new ArrayList<>();
    for (String u : fake.urls()) if (u.startsWith(FIVE_URL)) out.add(Long.parseLong(u.substring(FIVE_URL.length())));
    return out;
  }

  private static void steps(PriceDataService s, AtomicLong clock, int n, long eachMs) throws Exception {
    for (int i = 0; i < n; i++) {
      s.step();
      clock.addAndGet(eachMs);
    }
  }

  public static void main(String[] args) throws Exception {
    readmeFigures();
    client();
    offLoggedOutAndOrder();
    hourlyHistoryBackingOffStillComesFirst();
    catchUpIsBounded();
    failureBacksOffAlone();
    System.out.println("FIVE-MINUTE INTENT PASS: " + MarketTestSupport.checks + " checks -- the one /5m URL and its User-Agent, never while the setting is off, "
      + "never while logged out, only after the hourly history, newest first, at most 288 periods to catch up and 24 hours kept, "
      + "spacing kept, its own back-off, apart from the hourly archive");
  }

  /**
   * The README's five-minute paragraph and the setting's hover text, each figure against the constant behind it, so a change
   * of period, window or spacing fails here until the wording is revisited (as MarketIntentTest.disclosure does for the rest).
   */
  static void readmeFigures() {
    PriceDataService.Settings d = PriceDataService.Settings.DEFAULT;
    check(PriceDataService.FIVE == 300, "the README says 'one request every five minutes'; the period is " + PriceDataService.FIVE + " s");
    check(PriceDataService.FIVE_SLOTS == 288 && PriceDataService.FIVE_SLOTS * PriceDataService.FIVE == 24 * 3600,
      "the README says 'up to 24 hours back: at most 288 requests'; the window is " + PriceDataService.FIVE_SLOTS + " periods");
    double floorMinutes = PriceDataService.FIVE_SLOTS * d.gapMs / 60_000.0;
    check(floorMinutes >= 11.5 && floorMinutes <= 12.5, "the README says 'a full day takes about 12 to 15 minutes' with a 12-minute floor from the spacing; the floor is " + floorMinutes);
    check("5m".equals(PriceDataService.FIVE_DIR), "the README's prices/ row is about the folder prices/5m");
    String tip = com.evi.live.EviLiveConfig.FIVE_MINUTE_DISCLOSURE;
    check(tip.contains("Downloads") && tip.contains("5-minute prices") && tip.contains("while logged in") && tip.contains("README"),
      "the setting's hover text says it is a download, of what, when, and where the details are: " + tip);
    check(tip.chars().allMatch(ch -> ch < 128), "settings text is ASCII only");
  }

  static void client() throws Exception {
    FakeWiki fake = new FakeWiki(answers(new AtomicBoolean()));
    WikiPriceClient c = new WikiPriceClient(fake.injected(), () -> false);
    c.fiveMinutes(1790856000L);
    check(fake.urls().equals(List.of(FIVE_URL + "1790856000")), "exactly this URL, nothing else in it: " + fake.urls());
    okhttp3.Request r = fake.seen.get(0).request;
    check(r.headers().names().equals(java.util.Set.of("User-Agent")), "the only header EVI sets is its User-Agent: " + r.headers().names());
    check(String.format(MarketIntentTest.UA, "five-minute prices for the price graph").equals(r.header("User-Agent")), "the User-Agent says what it is for: " + r.header("User-Agent"));
    check("GET".equals(r.method()) && r.body() == null && r.url().querySize() == 1, "a GET with no body and one parameter, the period");
    for (long bad : new long[] {0, -300, 1790856001L, 1790856000L + 150}) {
      boolean refused = false;
      try {
        c.fiveMinutes(bad);
      } catch (IllegalArgumentException e) {
        refused = true;
      }
      check(refused, "a timestamp that is not the start of a five-minute period is refused before any request: " + bad);
    }
    check(fake.seen.size() == 1, "the refused ones made no request");
  }

  static void offLoggedOutAndOrder() throws Exception {
    Filepath root = MarketTestSupport.tempRoot("evi-prices-five");
    List<String> log = new CopyOnWriteArrayList<>();
    try {
      AtomicLong clock = new AtomicLong(T0);
      FakeWiki fake = new FakeWiki(answers(new AtomicBoolean()));
      PriceDataService s = MarketIntentTest.service(root, fake, clock, log, 2);
      AtomicBoolean follow = new AtomicBoolean(false);
      s.followFiveMinutes(follow::get);
      s.loggedIn(true);
      steps(s, clock, 12, 2500);
      check(fives(fake).isEmpty(), "the setting off: /5m is never asked for, logged in or not: " + fake.urls());
      check(s.readFiveMinutes(0).get(10, TimeUnit.SECONDS).isEmpty(), "and nothing is stored");
      int hoursStored = s.snapshot().hoursStored;
      check(hoursStored == 3, "setup: the hourly history (3 hours here) is complete: " + hoursStored);

      follow.set(true);
      s.loggedIn(false);
      steps(s, clock, 4, 2500);
      check(fives(fake).isEmpty(), "the setting on but logged out: never asked for (like the latest prices): " + fake.urls());

      s.loggedIn(true);
      long expectNewest = PriceDataService.newestClosedFive(clock.get());
      check(expectNewest == 1790856000L, "setup: at 12:10:40 the newest settled period is 12:00, was " + expectNewest);
      steps(s, clock, 6, 2500);
      List<Long> asked = fives(fake);
      check(asked.size() >= 4, "on and logged in: the periods are fetched: " + asked);
      for (int i = 0; i < asked.size(); i++)
        check(asked.get(i) == expectNewest - i * 300L, "NEWEST first, then back one period at a time: " + asked);
      MarketTestSupport.Seen seen = null;
      for (MarketTestSupport.Seen x : fake.seen) if (x.url.startsWith(FIVE_URL)) seen = x;
      check(seen != null && PriceDataService.THREAD_NAME.equals(seen.thread), "on the price-data thread");
      check(fake.maxInFlight.get() == 1, "never two requests in flight");
      List<HourBucket> stored = s.readFiveMinutes(0).get(10, TimeUnit.SECONDS);
      check(stored.size() == asked.size() && stored.get(stored.size() - 1).ts == expectNewest, "each period is stored, oldest first when read: " + stored.size());
      check(s.readFiveMinutes(expectNewest).get(10, TimeUnit.SECONDS).size() == 1, "a read from a time on returns only that part");
      check(!s.archive().storedHours().contains(expectNewest) && s.archive().storedHours().size() == 3 && s.snapshot().hoursStored == hoursStored,
        "kept apart: the hourly archive the suggestions read holds no five-minute period and is unchanged: " + s.archive().storedHours());

      int before = fives(fake).size();
      follow.set(false);
      steps(s, clock, 6, 2500);
      check(fives(fake).size() == before, "switched off again: the download stops at once");
      s.shutdown();
      check(s.awaitTermination(10_000), "the price-data thread did not stop");
      boolean refused = false;
      try {
        s.readFiveMinutes(0).get(10, TimeUnit.SECONDS);
      } catch (java.util.concurrent.ExecutionException e) {
        refused = true;
      }
      check(refused, "a read after shutdown completes exceptionally, never hangs");
    } finally {
      MarketTestSupport.deleteTree(root);
    }

    // On from the first moment: every hour of the hourly history goes before the first five-minute period.
    Filepath root2 = MarketTestSupport.tempRoot("evi-prices-five-order");
    try {
      AtomicLong clock = new AtomicLong(T0);
      FakeWiki fake = new FakeWiki(answers(new AtomicBoolean()));
      PriceDataService s = MarketIntentTest.service(root2, fake, clock, new CopyOnWriteArrayList<>(), 6);
      s.followFiveMinutes(() -> true);
      s.loggedIn(true);
      steps(s, clock, 14, 2500);
      List<String> urls = fake.urls();
      int firstFive = -1, lastHour = -1;
      for (int i = 0; i < urls.size(); i++) {
        if (urls.get(i).startsWith(FIVE_URL) && firstFive < 0) firstFive = i;
        if (urls.get(i).contains("/1h?timestamp=")) lastHour = i;
      }
      check(firstFive > 0 && lastHour >= 0 && lastHour < firstFive, "the hourly history (7 hours here) is complete before the first /5m: " + urls);
      long hours = urls.stream().filter(u -> u.contains("/1h?timestamp=")).count();
      check(hours == 7, "setup: all 7 hours were fetched: " + hours);
      s.shutdown();
      check(s.awaitTermination(10_000), "the price-data thread did not stop");
    } finally {
      MarketTestSupport.deleteTree(root2);
    }
  }

  /** An hour that is merely BACKING OFF still counts as waiting: the five-minute prices do not slip in ahead of it. */
  static void hourlyHistoryBackingOffStillComesFirst() throws Exception {
    Filepath root = MarketTestSupport.tempRoot("evi-prices-five-wait");
    try {
      AtomicLong clock = new AtomicLong(T0);
      Function<String, Answer> ok = answers(new AtomicBoolean());
      FakeWiki fake = new FakeWiki(url -> url.contains("/1h?timestamp=") ? Answer.status(503) : ok.apply(url));
      PriceDataService s = MarketIntentTest.service(root, fake, clock, new CopyOnWriteArrayList<>(), 1);
      s.followFiveMinutes(() -> true);
      s.loggedIn(true);
      steps(s, clock, 3, 2500);                         // item list, latest prices, one refused hour: it now backs off 10 s
      check(fake.urls().stream().anyMatch(u -> u.contains("/1h?timestamp=")), "setup: an hour was asked for and refused: " + fake.urls());
      steps(s, clock, 3, 2500);                         // 7.5 s more, inside that back-off
      check(fives(fake).isEmpty(), "while an hour of the history is waiting (even backing off), no /5m goes: " + fake.urls());
      s.shutdown();
      check(s.awaitTermination(10_000), "the price-data thread did not stop");
    } finally {
      MarketTestSupport.deleteTree(root);
    }
  }

  static void catchUpIsBounded() throws Exception {
    Filepath root = MarketTestSupport.tempRoot("evi-prices-five-bound");
    try {
      AtomicLong clock = new AtomicLong(T0);
      FakeWiki fake = new FakeWiki(answers(new AtomicBoolean()));
      PriceDataService s = MarketIntentTest.service(root, fake, clock, new CopyOnWriteArrayList<>(), 1);
      s.followFiveMinutes(() -> true);
      s.loggedIn(true);
      long start = clock.get();
      steps(s, clock, 330, 2500);                       // 13.75 minutes: the whole catch-up and a little more
      List<Long> asked = fives(fake);
      long newPeriods = (PriceDataService.newestClosedFive(clock.get()) - PriceDataService.newestClosedFive(start)) / 300;
      // The window slides while the catch-up runs: a period that closes meanwhile is fetched, and the oldest one, not reached
      // yet (newest first), has left the 24 hours by then. So the day costs 288 requests, not more.
      check(asked.size() >= PriceDataService.FIVE_SLOTS && asked.size() <= PriceDataService.FIVE_SLOTS + newPeriods,
        "a full catch-up is 288 periods (at most " + newPeriods + " more for those that closed meanwhile): " + asked.size());
      check(new java.util.HashSet<>(asked).size() == asked.size(), "no period is asked for twice");
      long oldestAllowed = PriceDataService.newestClosedFive(start) - 287L * 300;
      for (long ts : asked) check(ts % 300 == 0 && ts >= oldestAllowed, "nothing older than 24 hours is asked for: " + ts);
      check(fake.maxInFlight.get() == 1, "never two requests in flight during the catch-up");
      int before = fake.seen.size();
      steps(s, clock, 10, 2500);
      check(fives(fake).size() == asked.size(), "caught up: no further /5m until the next period settles (" + (fake.seen.size() - before) + " other requests)");
      clock.addAndGet(5 * 60_000);
      steps(s, clock, 4, 2500);
      check(fives(fake).size() == asked.size() + 1, "five minutes later: exactly one more");
      List<HourBucket> stored = s.readFiveMinutes(0).get(10, TimeUnit.SECONDS);
      check(stored.size() <= PriceDataService.FIVE_SLOTS, "24 hours are kept, older periods are deleted as new ones arrive: " + stored.size());
      check(stored.get(0).ts >= PriceDataService.newestClosedFive(clock.get()) - 287L * 300, "the oldest kept period is inside the 24 hours");
      s.shutdown();
      check(s.awaitTermination(10_000), "the price-data thread did not stop");

      // A second start on the same folder: only the gap is fetched, not the day again.
      FakeWiki fake2 = new FakeWiki(answers(new AtomicBoolean()));
      PriceDataService s2 = MarketIntentTest.service(root, fake2, clock, new CopyOnWriteArrayList<>(), 1);
      s2.followFiveMinutes(() -> true);
      s2.loggedIn(true);
      clock.addAndGet(10 * 60_000);
      steps(s2, clock, 12, 2500);
      check(fives(fake2).size() >= 2 && fives(fake2).size() <= 4, "after a restart only the periods missed are fetched: " + fives(fake2));
      s2.shutdown();
      check(s2.awaitTermination(10_000), "the price-data thread did not stop");
    } finally {
      MarketTestSupport.deleteTree(root);
    }
  }

  static void failureBacksOffAlone() throws Exception {
    Filepath root = MarketTestSupport.tempRoot("evi-prices-five-fail");
    List<String> log = new CopyOnWriteArrayList<>();
    try {
      AtomicLong clock = new AtomicLong(T0);
      AtomicBoolean fail = new AtomicBoolean(true);
      FakeWiki fake = new FakeWiki(answers(fail));
      PriceDataService s = MarketIntentTest.service(root, fake, clock, log, 1);
      s.followFiveMinutes(() -> true);
      s.loggedIn(true);
      steps(s, clock, 60, 2500);                        // 2.5 minutes of a /5m that always fails
      int failed = fives(fake).size();
      check(failed >= 2 && failed <= 6, "a failing /5m backs off (10 s, 20 s, 40 s ...) instead of going every 2.5 s: " + failed + " requests in 2.5 minutes");
      check(log.stream().anyMatch(l -> l.contains("five-minute period") && l.contains("not fetched")), "the failure is logged: " + log);
      long latest = fake.urls().stream().filter(u -> u.endsWith("/latest")).count();
      check(latest >= 3, "the latest prices go on once a minute beside it: " + latest);
      check(s.snapshot().hoursStored == 2, "and the hourly history is complete: " + s.snapshot().hoursStored);
      check(s.readFiveMinutes(0).get(10, TimeUnit.SECONDS).isEmpty(), "nothing is stored from a failed answer");
      fail.set(false);
      clock.addAndGet(6 * 60_000);
      steps(s, clock, 8, 2500);
      check(!s.readFiveMinutes(0).get(10, TimeUnit.SECONDS).isEmpty(), "once the Wiki answers again the periods are fetched");
      s.shutdown();
      check(s.awaitTermination(10_000), "the price-data thread did not stop");
    } finally {
      MarketTestSupport.deleteTree(root);
    }
  }
}
