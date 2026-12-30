package com.evi.live.journal;

import lombok.*;
/**
 * A completed trade imported from another tracker (store.mjs {@code importFlips}). Feeds ranking, never
 * the profit total: EVI did not observe it.
 */
@RequiredArgsConstructor
public final class ImportedFlip {
  public final String fp, source;
  public final int itemId;
  public final String item;
  public final long quantity, capital, netProceeds, profit, firstBuy, lastSell;
  public final double hold;
  /** Null when the import named no account (the line carries "account":null). */
  public final String account;


  /** How far apart two trackers may time the same last sale: each stamps it when IT saw the offer finish. */
  static final long SAME_SALE_MS = 120_000L;

  /**
   * Whether a trade another tracker recorded is one EVI recorded itself: the same item, as many units, the last sale within
   * {@link #SAME_SALE_MS}. The profit is not compared, because two trackers may round the tax differently. A caller matches
   * one to one, so two equal trades close together are never both taken for a single one.
   */
  public static boolean sameTrade(int itemA, long quantityA, long lastSellA, int itemB, long quantityB, Long lastSellB) {
    return itemA == itemB && quantityA == quantityB && lastSellB != null && Math.abs(lastSellA - lastSellB) <= SAME_SALE_MS;
  }

  /**
   * What the trade IS, so the same trade cannot be imported twice through two routes with different
   * fingerprints: {@code [itemId, account ?? '', quantity, profit, firstBuy, lastSell].join('|')}.
   */
  String contentKey() { return itemId + "|" + (account == null ? "" : account) + "|" + quantity + "|" + profit + "|" + firstBuy + "|" + lastSell; }
}
