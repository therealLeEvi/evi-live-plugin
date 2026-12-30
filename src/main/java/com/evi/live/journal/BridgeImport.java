package com.evi.live.journal;

import com.evi.live.journal.JournalRecord.*;
import java.util.*;

/**
 * Which records of a BRIDGE journal (data/events.jsonl, every account on the machine in one file) belong
 * to ONE account, for the plugin's one-time, opt-in import. Pure: records in, records out.
 *
 * <p>Ownership is always EXPLICIT EQUALITY with a non-null account -- never "no account means everyone's"
 * (the 6 Oct 2026 bug that showed a pure's holdings to the main):
 * <ul>
 *   <li>a packet: its {@code account}; a recorded purchase: its {@code account};</li>
 *   <li>a reviewed flip: its own {@code account} (or, on a flip journalled without one, its buy's owner);</li>
 *   <li>a flip mark: the owner of the flip it marks;</li>
 *   <li>personal use, a closed or reopened position, a removed recorded purchase: the owner of the offer
 *       it names, resolved through the bridge's login-time aliases exactly as the store resolves it.</li>
 * </ul>
 * Records tied to NO account -- an item-level "for my own use" mark and imported flip histories -- cannot
 * be attributed and are left out and counted. None of them changes the profit line or the holdings.
 *
 * <p>EXCEPT, when asked (since 8 Oct 2026 in both modes; the built-in engine since 8 Oct): the item-level marks ("Yours, not
 * stock" and its undo) are the bridge's MACHINE-WIDE choices, so they are copied into every importing account's selection, in
 * journal order, and counted as {@code itemMarks}. The plugin's store is machine-wide too, so they apply to every account
 * exactly as in the bridge.
 *
 * <p>AND (8 Oct 2026, approved): the flip histories imported into the bridge from another tracker ({@code flips-imported}: a
 * Flipping Copilot export, a flips.csv) name the CHARACTER each trade was made on -- its display name, not EVI's account id. Given
 * the importing character's display name, each such record is copied with only the flips made under THAT name
 * ({@link CharacterNames#same}: case, space / underscore / hyphen / non-breaking space as the game treats them), in journal
 * order, and only those the bridge still holds after every record (an import removed later is not taken; a repeated
 * fingerprint is not taken twice). A flip naming no character, or another one, is never taken. The bridge reads every
 * imported flip machine-wide in its personal-history ranking ({@code [...state.flips, ...state.importedFlips]}), and so does the
 * plugin's store: once a character is imported, every account on the machine ranks from its history, as in the bridge.
 *
 * <p>AND (8 Oct 2026, approved): a character renamed since keeps its trades under its FORMER name too, when the player says so
 * ({@link OldNames}, {@code oldNames} in import/preferences.json): such a flip is taken as if it carried the current name.
 */
public final class BridgeImport {
  private BridgeImport() {}

  /**
   * What an import already holds, by {@link #merge}'s rule: a packet by its session and seq; nothing else (a
   * plugin-written record is never one the import holds). The plugin keeps one per account so a line appended
   * to the events file later is skipped exactly as a rebuild's merge would skip it.
   */
  static final class Dedup {
    private final Set<String> packets = new HashSet<>();

    private Dedup() {}

    public static Dedup of(List<JournalRecord> imported) {
      Dedup d = new Dedup();
      for (JournalRecord r : imported) d.add(r);
      return d;
    }

    /** An import that holds nothing yet; {@link #add} each of its records as they are read. */
    static Dedup empty() { return new Dedup(); }

    void add(JournalRecord r) { if (r instanceof PacketRecord) packets.add(packetKey((PacketRecord) r)); }

    boolean contains(JournalRecord r) { return r instanceof PacketRecord && packets.contains(packetKey((PacketRecord) r)); }
  }

  private static String packetKey(PacketRecord r) { return r.packet.session + "\n" + r.packet.seq; }
}
