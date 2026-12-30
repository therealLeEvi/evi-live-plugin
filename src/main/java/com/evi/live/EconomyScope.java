package com.evi.live;

import java.util.*;
import java.util.stream.Collectors;
import net.runelite.api.WorldType;

/** Keep separate game economies from sharing a trade-history identity. */
final class EconomyScope {
  private static final EnumSet<WorldType> SHARED = EnumSet.of(
    WorldType.MEMBERS, WorldType.PVP, WorldType.BOUNTY,
    WorldType.HIGH_RISK, WorldType.SKILL_TOTAL);

  /** Worlds whose Grand Exchange is not the main game's. The prices EVI downloads describe the main game only, so on
   *  these it must not suggest a trade or show a price. Named one by one on purpose: an unrecognised flag is NOT assumed
   *  separate (that would switch EVI off on an ordinary world the day a new flag appears), and PVP_ARENA and
   *  LAST_MAN_STANDING are left out because those worlds trade on the main game's Grand Exchange or not at all. */
  private static final EnumSet<WorldType> SEPARATE = EnumSet.of(
    WorldType.DEADMAN, WorldType.SEASONAL, WorldType.TOURNAMENT_WORLD, WorldType.FRESH_START_WORLD,
    WorldType.BETA_WORLD, WorldType.NOSAVE_MODE, WorldType.QUEST_SPEEDRUNNING);

  /** Whether this world's prices are not the main game's. An unknown world (null) is not called separate. */
  static boolean separate(Collection<WorldType> types) {
    if(types==null)return false;
    for(WorldType t:types)if(SEPARATE.contains(t))return true;
    return false;
  }

  static String of(Collection<WorldType> types) {
    if(types==null)return "unknown";
    // Unrecognized/new flags remain in the namespace rather than silently
    // merging their observations into ordinary-world history.
    return types.stream().filter(t->!SHARED.contains(t)).map(Enum::name)
      .sorted().collect(Collectors.joining(","));
  }
}
