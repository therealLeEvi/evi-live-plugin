package com.evi.live.journal;

import lombok.*;
import java.util.*;

/**
 * Everything store.mjs's {@code state(now)} returns, field for field (the bridge serves it as
 * {@code GET /api/state}). Built fresh on every call; FIFO is recomputed each time, as in JS.
 *
 * <p>MACHINE-WIDE BY DESIGN, like the JS: it lists every account's offers, flips and positions, and
 * {@link #netProfit} sums all of them (the maintainer's 26 Sept decision about the profit line). Anything that
 * speaks for ONE account must filter by account itself, by equality, with a non-null account -- never
 * the {@code !account || x.account === account} shape that leaked one account's holdings to another on 6 Oct.
 */
public final class StoreState {
  final int version = 1;
  final long serverTime;
  final List<SessionView> sessions;
  /** Offers in a live, logged-in session's slots that are not finished. */
  public final List<Offer> active;
  /** Offers in a live, logged-in session's slots, finished-but-uncollected included. */
  public final List<Offer> occupied;
  /** Finished offers (empty cancels left out), newest update first. */
  final List<CompletedOffer> completed;
  public final List<ManualFlip> flips, removedFlips;
  public final List<FifoMatcher.AutoFlip> autoFlips;
  public final List<FifoMatcher.OpenPosition> autoOpenPositions;
  public final List<FifoMatcher.UnmatchedSell> autoUnmatchedSells;
  final FifoMatcher.DataHealth dataHealth;
  public final List<String> personalUseBuyIds;
  public final List<Integer> personalUseItemIds, personalUseItems;
  /** Item id to kept count. Sorted ascending, because a JS object with integer keys iterates that way. */
  public final SortedMap<Integer, Long> personalUseKept;
  public final List<ImportedFlip> importedFlips;
  /** Null when nothing was imported. */
  final ImportedSummary importedSummary;
  public final List<ClosedPosition> closedPositions;
  final int linkedLoginOffers;
  /** Offers that ended while EVI was not watching (store.mjs {@code endedUnseen}), in the order they were found gone. */
  public final List<EndedUnseenOffer> endedUnseen;
  final long netProfit;
  final int tradeCount;

  /** The history of {@code history} (no record was applied since it was worked out) with the sessions and slots as they are now. */
  StoreState(long serverTime, List<SessionView> sessions, List<Offer> active, List<Offer> occupied, StoreState history) {
    this.serverTime = serverTime;
    this.sessions = Collections.unmodifiableList(sessions);
    this.active = Collections.unmodifiableList(active);
    this.occupied = Collections.unmodifiableList(occupied);
    this.completed = history.completed;
    this.flips = history.flips;
    this.removedFlips = history.removedFlips;
    this.autoFlips = history.autoFlips;
    this.autoOpenPositions = history.autoOpenPositions;
    this.autoUnmatchedSells = history.autoUnmatchedSells;
    this.dataHealth = history.dataHealth;
    this.personalUseBuyIds = history.personalUseBuyIds;
    this.personalUseItemIds = history.personalUseItemIds;
    this.personalUseItems = history.personalUseItems;
    this.personalUseKept = history.personalUseKept;
    this.importedFlips = history.importedFlips;
    this.importedSummary = history.importedSummary;
    this.closedPositions = history.closedPositions;
    this.linkedLoginOffers = history.linkedLoginOffers;
    this.endedUnseen = history.endedUnseen;
    this.netProfit = history.netProfit;
    this.tradeCount = history.tradeCount;
  }

  StoreState(long serverTime, List<SessionView> sessions, List<Offer> active, List<Offer> occupied, List<CompletedOffer> completed,
             List<ManualFlip> flips, List<ManualFlip> removedFlips, FifoMatcher.Result auto, FifoMatcher.DataHealth dataHealth,
             List<String> personalUseBuyIds, List<Integer> personalUseItemIds, List<Integer> personalUseItems,
             SortedMap<Integer, Long> personalUseKept, List<ImportedFlip> importedFlips, ImportedSummary importedSummary,
             List<ClosedPosition> closedPositions, int linkedLoginOffers, List<EndedUnseenOffer> endedUnseen, long netProfit, int tradeCount) {
    this.serverTime = serverTime;
    this.sessions = Collections.unmodifiableList(sessions);
    this.active = Collections.unmodifiableList(active);
    this.occupied = Collections.unmodifiableList(occupied);
    this.completed = Collections.unmodifiableList(completed);
    this.flips = Collections.unmodifiableList(flips);
    this.removedFlips = Collections.unmodifiableList(removedFlips);
    this.autoFlips = auto.flips;
    this.autoOpenPositions = auto.openPositions;
    this.autoUnmatchedSells = auto.unmatchedSells;
    this.dataHealth = dataHealth;
    this.personalUseBuyIds = Collections.unmodifiableList(personalUseBuyIds);
    this.personalUseItemIds = Collections.unmodifiableList(personalUseItemIds);
    this.personalUseItems = Collections.unmodifiableList(personalUseItems);
    this.personalUseKept = Collections.unmodifiableSortedMap(personalUseKept);
    this.importedFlips = Collections.unmodifiableList(importedFlips);
    this.importedSummary = importedSummary;
    this.closedPositions = Collections.unmodifiableList(closedPositions);
    this.linkedLoginOffers = linkedLoginOffers;
    this.endedUnseen = Collections.unmodifiableList(endedUnseen);
    this.netProfit = netProfit;
    this.tradeCount = tradeCount;
  }

  /** A client session: {id, account, seq, lastSeen, loggedIn, slots, capturedAt?, live}. */
  static final class SessionView {
    public final String id, account;
    final long seq, lastSeen;
    public final boolean loggedIn;
    /** The packet's offerIds as sent (not resolved through aliases), EMPTY slots included. */
    final List<String> slots;
    /** Null after a bridge restart until the session's next packet: a replayed session was never captured live. */
    final Long capturedAt;
    final boolean live;

    SessionView(String id, Store.Session s, boolean live) {
      this.id = id;
      this.account = s.account;
      this.seq = s.seq;
      this.lastSeen = s.lastSeen;
      this.loggedIn = s.loggedIn;
      this.slots = s.slots;
      this.capturedAt = s.capturedAt;
      this.live = live;
    }
  }

  /** A finished offer as listed: the offer, its exact sale proceeds (sells only) and whether it was a probe. */
  @RequiredArgsConstructor
  static final class CompletedOffer {
    public final Offer offer;
    /** Null for a buy, and for a sale with no usable tax calculation. */
    final Tax.Proceeds proceeds;
    final boolean marginCheck;
  }

  static final class ImportedSummary {
    public final int count, items;
    public final long profit, from, to;
    final List<String> sources;

    ImportedSummary(int count, int items, long profit, long from, long to, List<String> sources) {
      this.count = count;
      this.items = items;
      this.profit = profit;
      this.from = from;
      this.to = to;
      this.sources = Collections.unmodifiableList(sources);
    }
  }

  /** {offerId, at}: an offer found gone at its account's next login, and that packet's ts. */
  @RequiredArgsConstructor
  public static final class EndedUnseenOffer {
    public final String offerId;
    public final long at;
  }

  /** A closed position, with the buy's name, item and account when the buy is still known (null otherwise). */
  @RequiredArgsConstructor
  public static final class ClosedPosition {
    public final String buyId, reason;
    public final long at;
    public final String item;
    public final Integer itemId;
    public final String account;
  }
}
