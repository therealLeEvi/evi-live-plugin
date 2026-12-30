package com.evi.live.engine;

import static com.evi.live.Texts.text;
import lombok.*;
import com.evi.live.journal.*;
import java.util.*;

/**
 * The eight Grand Exchange slots (bridge/suggestions.mjs slotCapacity, slotExposure, slotNote). Pure.
 *
 * <p>THE PORT WARNING, honoured: the JS {@code slotExposure} scopes with {@code !account || x.account === account}, so
 * called with no account it counts EVERY account's positions and offers, and it is safe only because server.mjs
 * filters both lists with {@code ownedBy} first (6 Oct: a pure account's restock showed up as the main's holding).
 * This port scopes ITSELF with the server's rule: no account (null or empty) owns nothing. EngineVectorsTest compares
 * it with the JS answer on the lists server.mjs would actually pass.
 */
public final class GeSlots {
  private GeSlots() {}

  /** GE_SLOTS. */
  static final int GE_SLOTS = 8;

  /** slotCapacity's answer. {@code free}/{@code collectable} are null when the plugin sent no usable count. */
  @RequiredArgsConstructor
  static final class Capacity {
    final Integer free, collectable;
    /** Every slot occupied and none holds a finished offer: nothing can be placed. */
    final boolean full;
    /** Every slot occupied, but collecting one is a click away: ranking continues with a note. */
    final boolean tight;
  }

  /** A raw query value as a slot count: a whole number from 0 to 8 as {@code Number()} reads it, else null. */
  static Integer count(String raw) {
    if (raw == null || raw.isEmpty()) return null;
    double n = JsValues.toNumber(raw);
    return JsValues.isInteger(n) && n >= 0 && n <= GE_SLOTS ? Integer.valueOf((int) n) : null;
  }

  /** slotCapacity, from the two raw counts the plugin sends (null when absent). Unknown never invents a constraint. */
  static Capacity slotCapacity(String freeRaw, String collectableRaw) {
    Integer free = count(freeRaw), collectable = count(collectableRaw);
    boolean freeZero = free != null && free == 0;
    boolean full = freeZero && collectable != null && collectable == 0;
    return new Capacity(free, collectable, full, freeZero && !full);
  }

  /** One sentence for a tight GE, or null when there is nothing to say. */
  static String slotNote(Capacity capacity) {
    if (capacity == null || !capacity.tight) return null;
    Integer n = capacity.collectable;
    return n != null && n > 0
      ? "All GE slots are in use, but " + n + " finished offer" + (n == 1 ? "" : "s") + " can be collected to free one."
      : text("all-ge-slots");
  }

  /** slotExposure's answer. */
  static final class Exposure {
    /** Every item the account is committed to, held or being bought, in the JS Set's insertion order. */
    final Set<Integer> exposure;
    /** Held stock with no slot of its own, in first-seen order. */
    final List<Integer> owedItems;
    final int sellSlotsOwed;

    Exposure(Set<Integer> exposure, List<Integer> owedItems) {
      this.exposure = Collections.unmodifiableSet(exposure);
      this.owedItems = Collections.unmodifiableList(owedItems);
      this.sellSlotsOwed = owedItems.size();
    }
  }

  /** server.mjs's {@code ownedBy}: a real account, and this record is that account's. */
  static boolean ownedBy(String account, String recordAccount) { return account != null && !account.isEmpty() && account.equals(recordAccount); }

  /**
   * slotExposure for ONE account: what it is committed to (open positions and offers buying), and how many sells
   * need a slot they do not already have -- stock held with no offer in any slot. A buy vacates its own slot when
   * collected and the sell goes straight into it, so anything in a slot brings its own slot with it.
   *
   * <p>PACKAGE-PRIVATE: the kernel the JS vectors call with the lists the bridge passes. Production reads it through
   * {@link AccountView#slotExposure}, which can only hand it one account's own lots and slots.
   */
  static Exposure slotExposure(List<FifoMatcher.OpenPosition> openPositions, List<Offer> occupiedOffers, String account) {
    List<Integer> held = new ArrayList<>();
    if (openPositions != null) for (FifoMatcher.OpenPosition p : openPositions) if (p != null && ownedBy(account, p.account)) held.add(p.itemId);
    Set<Integer> inASlot = new HashSet<>();
    List<Integer> buying = new ArrayList<>();
    if (occupiedOffers != null) for (Offer o : occupiedOffers) {
      if (o == null || !ownedBy(account, o.account)) continue;
      inASlot.add(o.itemId);
      if ("BUYING".equals(o.state) || "BOUGHT".equals(o.state)) buying.add(o.itemId);
    }
    List<Integer> owed = new ArrayList<>();
    for (Integer id : new LinkedHashSet<>(held)) if (!inASlot.contains(id)) owed.add(id);
    Set<Integer> exposure = new LinkedHashSet<>(held);
    exposure.addAll(buying);
    return new Exposure(exposure, owed);
  }
}
