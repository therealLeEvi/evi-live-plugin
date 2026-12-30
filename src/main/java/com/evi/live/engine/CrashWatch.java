package com.evi.live.engine;

import java.util.List;

/**
 * Where a crash watch plugs into the engine. The plugin runs none (it needs a live five-minute stream), so this is null there; the
 * detection and its wording live with the tests, which replay the recorded cases through this gate.
 */
public interface CrashWatch {
  /** The held-back answer for a pick whose item is crashing now, or null. */
  SellSupport.Result hold(Pick candidate);

  /** The notes about this account's own offers and holdings in crashing items. */
  List<AdviceNote> notes(AccountView view);
}
