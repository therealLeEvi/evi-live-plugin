package com.evi.live.journal;

import lombok.*;
/**
 * One Grand Exchange offer as the journal knows it: the record store.mjs keeps in {@code this.offers},
 * keyed by its (resolved) offerId. Immutable; every packet that changes it produces a new one, exactly as
 * the JS engine builds a fresh object with {@code {...o, ...}}.
 *
 * <p>ABSENT IS NOT ZERO, and the nullable fields carry that distinction:
 * <ul>
 *   <li>{@link #ticksToFill} null: no reading at all (journalled before the plugin sent it, or never
 *       filled while watched). -1 never appears here: the store keeps the earlier real reading instead.</li>
 *   <li>{@link #completedAt} null: not finished when last seen.</li>
 *   <li>{@link #recorded} true only for a purchase the player told EVI about ({@code recordPurchase});
 *       null for everything EVI observed.</li>
 * </ul>
 *
 * <p>Prices, totals and counters are {@code long}: a recorded purchase's spend can pass 2^31.
 */
@RequiredArgsConstructor
public final class Offer {
  final int slot;
  public final String state, offerId;
  public final int itemId;
  public final String name;
  public final long price, total, filled, spent;
  public final boolean knownStart;
  final Integer ticksToFill;
  public final String account, session;
  public final Long firstSeen, updated, completedAt;
  final Boolean recorded;


  /** store.mjs side(): BUYING, BOUGHT and CANCELLED_BUY are buys; EVERYTHING else (EMPTY included) is a sell. */
  public static String side(String state) {
    return "BUYING".equals(state) || "BOUGHT".equals(state) || "CANCELLED_BUY".equals(state) ? "buy" : "sell";
  }

  /** store.mjs finished(): a terminal state, or every unit filled. */
  static boolean finished(String state, long total, long filled) {
    return "BOUGHT".equals(state) || "SOLD".equals(state) || "CANCELLED_BUY".equals(state) || "CANCELLED_SELL".equals(state)
      || (total > 0 && filled == total);
  }

  public String side() { return side(state); }

  boolean finished() { return finished(state, total, filled); }
}
