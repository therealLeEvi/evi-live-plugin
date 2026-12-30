package com.evi.live.journal;

import lombok.*;
import java.util.*;

/**
 * One line of the journal ({@code events.jsonl}). The twelve kinds store.mjs writes and replays; the line
 * format itself lives in {@link JournalCodec}.
 */
public abstract class JournalRecord {
  private JournalRecord() {}

  /** The {@code type} field of the line. */
  abstract String type();

  /** {type:'packet', received, packet}: a validated slot snapshot, journalled only when something changed. */
  @RequiredArgsConstructor
  static final class PacketRecord extends JournalRecord {
    final long received;
    final Packet packet;


    @Override public String type() { return "packet"; }
  }

  /** {type:'flip', flip}: a manually reviewed flip. */
  @RequiredArgsConstructor
  static final class FlipRecord extends JournalRecord {
    final ManualFlip flip;


    @Override public String type() { return "flip"; }
  }

  /** flip-removed, flip-restored, flip-reopened: {type, id}. */
  static final class FlipMark extends JournalRecord {
    static final String REMOVED = "flip-removed", RESTORED = "flip-restored", REOPENED = "flip-reopened";
    private final String type;
    public final String id;

    FlipMark(String type, String id) {
      if (!REMOVED.equals(type) && !RESTORED.equals(type) && !REOPENED.equals(type)) throw new IllegalArgumentException(type);
      this.type = type;
      this.id = id;
    }

    @Override public String type() { return type; }
  }

  /** personal-use / personal-use-undo: {type, buyId}, one specific observed purchase. */
  @RequiredArgsConstructor
  static final class PersonalUse extends JournalRecord {
    final boolean undo;
    public final String buyId;


    @Override public String type() { return undo ? "personal-use-undo" : "personal-use"; }
  }

  /**
   * personal-use-item: {type, itemId, kept?}. kept is the raw number as written (it can be any integer
   * the caller passed); apply() only honours it when it is a whole number from 1 to 2^31-1, as JS does.
   * Null means the line carries no kept count: the blanket, pre-1-Oct kind of mark.
   */
  @RequiredArgsConstructor
  static final class PersonalUseItem extends JournalRecord {
    public final int itemId;
    final Double kept;


    @Override public String type() { return "personal-use-item"; }
  }

  /** personal-use-item-undo: {type, itemId}. */
  @RequiredArgsConstructor
  static final class PersonalUseItemUndo extends JournalRecord {
    public final int itemId;


    @Override public String type() { return "personal-use-item-undo"; }
  }

  /** flips-imported: {type, flips}. */
  static final class FlipsImported extends JournalRecord {
    public final List<ImportedFlip> flips;

    FlipsImported(List<ImportedFlip> flips) { this.flips = Collections.unmodifiableList(new ArrayList<>(flips)); }

    @Override public String type() { return "flips-imported"; }
  }

  /** flips-import-removed: {type, source}. */
  @RequiredArgsConstructor
  static final class FlipsImportRemoved extends JournalRecord {
    public final String source;


    @Override public String type() { return "flips-import-removed"; }
  }

  /** purchase-recorded: {type, purchase:{offerId,itemId,name,quantity,unitPrice,at,account}}. */
  @RequiredArgsConstructor
  static final class PurchaseRecorded extends JournalRecord {
    public final String offerId;
    public final int itemId;
    public final String name;
    public final long quantity, unitPrice, at;
    public final String account;


    @Override public String type() { return "purchase-recorded"; }
  }

  /** purchase-record-removed: {type, offerId}. */
  @RequiredArgsConstructor
  static final class PurchaseRecordRemoved extends JournalRecord {
    public final String offerId;


    @Override public String type() { return "purchase-record-removed"; }
  }

  /** position-closed: {type, buyId, reason, at}. */
  @RequiredArgsConstructor
  static final class PositionClosed extends JournalRecord {
    public final String buyId, reason;
    public final long at;


    @Override public String type() { return "position-closed"; }
  }

  /** position-reopened: {type, buyId}. */
  @RequiredArgsConstructor
  static final class PositionReopened extends JournalRecord {
    public final String buyId;


    @Override public String type() { return "position-reopened"; }
  }
}
