package com.evi.live;

import lombok.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * Which buy offers this character placed AT A CARD'S PATIENT BID, per RuneScape account, so that the plugin can tell
 * -- days and client restarts later -- that an offer ending with nothing filled was such a bid.
 *
 * WHY (6 Dec 2026). A patient bid that stood a day unfilled was cancelled, and a minute later the same item came back
 * with nearly the same bid: the item is picked on its ordinary quote, the bid is its two-week usual price and barely
 * moves, and nothing remembered the bid that had just failed. The plugin now sets such an item aside for a day (see
 * EviLivePlugin.patientBidOfferChanged), exactly as the Skip button would for four hours. This class only remembers
 * the placement; the set-aside itself lives in SkipMemory.
 *
 * It records the player's own action and judges nothing: no price, bid, gate or size is changed anywhere.
 *
 * Stored as "itemId:price:expiryEpochMillis,..." in one RS-profile key, through the same Store SkipMemory uses (so one
 * character's bids are never read for another). One entry per item: a new bid on an item replaces the old one. An
 * entry lapses after KEEP_MILLIS whatever happened to the offer, so one that ended unseen (on another client, or while
 * logged out) cannot linger. A value that cannot be read is "nothing known": no set-aside is ever made on a guess.
 */
@RequiredArgsConstructor
final class PatientBidMemory {
  /** How long a placed bid is remembered: well past the day the card asks for. */
  static final long KEEP_MILLIS = TimeUnit.DAYS.toMillis(14);
  /** The RS-profile config key, inside the "evilive" group. */
  static final String CONFIG_KEY = "patientBidsPlaced";

  private final SkipMemory.Store store;
  private final LongSupplier clock;


  /** A buy offer of {@code itemId} was just placed at a card's patient bid of {@code price}. */
  synchronized void placed(int itemId, long price) {
    String profile = profile();
    if (profile == null || price <= 0) return;
    Map<Integer, long[]> all = read(profile);
    if (all == null) return; // unreadable just now: never a write over the stored list
    long now = clock.getAsLong();
    all.values().removeIf(e -> e[1] <= now);
    all.put(itemId, new long[] {price, now + KEEP_MILLIS});
    store.write(profile, format(all));
  }

  /** Whether this character placed a patient bid on {@code itemId} at exactly {@code price} that is still remembered. */
  synchronized boolean holds(int itemId, long price) {
    String profile = profile();
    if (profile == null) return false;
    Map<Integer, long[]> all = read(profile);
    if (all == null) return false;
    long[] e = all.get(itemId);
    return e != null && e[0] == price && e[1] > clock.getAsLong();
  }

  /** How long ago the remembered bid on {@code itemId} was placed; 0 when none is (its expiry is the placement plus KEEP_MILLIS). */
  synchronized long stoodMillis(int itemId) {
    String profile = profile();
    Map<Integer, long[]> all = profile == null ? null : read(profile);
    long[] e = all == null ? null : all.get(itemId);
    return e == null ? 0 : Math.max(0, clock.getAsLong() - (e[1] - KEEP_MILLIS));
  }

  /** The offer ended (however): the placement is no longer remembered. */
  synchronized void forget(int itemId) {
    String profile = profile();
    if (profile == null) return;
    Map<Integer, long[]> all = read(profile);
    if (all == null || all.remove(itemId) == null) return;
    store.write(profile, format(all));
  }

  private String profile() {
    try {
      String p = store.profileKey();
      return p == null || p.isEmpty() ? null : p;
    } catch (Exception ex) {
      return null;
    }
  }

  private Map<Integer, long[]> read(String profile) {
    try {
      return parse(store.read(profile));
    } catch (Exception unreadable) {
      return null;
    }
  }

  /** Lenient on purpose, as SkipMemory's: a malformed entry is dropped, never the whole list. */
  static Map<Integer, long[]> parse(String raw) {
    Map<Integer, long[]> out = new TreeMap<>();
    if (raw == null || raw.isEmpty()) return out;
    for (String part : raw.split(",")) {
      String[] f = part.split(":");
      if (f.length != 3) continue;
      try {
        long price = Long.parseLong(f[1].trim()), expiry = Long.parseLong(f[2].trim());
        if (price > 0) out.put(Integer.parseInt(f[0].trim()), new long[] {price, expiry});
      } catch (NumberFormatException ignored) {
        // dropped
      }
    }
    return out;
  }

  static String format(Map<Integer, long[]> all) {
    var b = new StringBuilder();
    for (var e : all.entrySet()) {
      if (b.length() > 0) b.append(',');
      b.append(e.getKey()).append(':').append(e.getValue()[0]).append(':').append(e.getValue()[1]);
    }
    return b.toString();
  }
}
