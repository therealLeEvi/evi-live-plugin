package com.evi.live.journal;

import lombok.*;
import java.util.*;

/**
 * A flip the player reviewed and confirmed by hand (store.mjs {@code confirm}), as journalled. The
 * {@link #removed} and {@link #reopened} flags are not part of the journal line: later records set them,
 * exactly as store.mjs mutates the stored object. Null means the flag was never set, which is not the
 * same as false (a restored flip carries removed:false).
 */
@RequiredArgsConstructor
public final class ManualFlip {
  public final String id, buyId;
  /** Null when several sales were matched (the line still carries "sellId":null). */
  public final String sellId;
  /** Null only on a flip journalled before the field existed; read through {@link #sellIdsOrSingle}. */
  public final List<String> sellIds;
  public final String account;
  public final int itemId;
  public final String item;
  public final long quantity, capital, netProceeds, profit;
  public final Long firstBuy, lastSell;
  public final double hold;
  public final Long confirmedAt;
  public final String source, proceedsMethod;
  Boolean removed, reopened;


  /** {@code f.sellIds ?? [f.sellId]}. */
  public List<String> sellIdsOrSingle() { return sellIds != null ? sellIds : Collections.singletonList(sellId); }

  public Boolean removed() { return removed; }

  Boolean reopened() { return reopened; }

  boolean isRemoved() { return Boolean.TRUE.equals(removed); }

  boolean isReopened() { return Boolean.TRUE.equals(reopened); }
}
