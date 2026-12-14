package gesync;

import java.util.EnumSet;
import net.runelite.api.WorldType;

// Discard login/hop slot resets until five consecutive eligible game ticks.
final class SessionGate {
    private String world;
    private int ticks;

    static String select(Destination target, String identity, EnumSet<WorldType> types) {
        return target.matches(identity) ? economy(types) : null;
    }

    static String economy(EnumSet<WorldType> types) {
        if (types == null) return null;
        EnumSet<WorldType> unsupported = types.clone();
        unsupported.removeAll(EnumSet.of(WorldType.MEMBERS, WorldType.PVP, WorldType.BOUNTY,
            WorldType.SKILL_TOTAL, WorldType.HIGH_RISK, WorldType.HARDCORE_MAIN));
        if (!unsupported.isEmpty()) return null;
        return types.contains(WorldType.HARDCORE_MAIN) ? "hc" : "main";
    }

    boolean sameWorld(String selected) {
        return selected != null && selected.equals(world);
    }

    boolean accepts(String selected) {
        return ticks == 5 && sameWorld(selected);
    }

    boolean tick(String selected) {
        if (!sameWorld(selected)) reset();
        world = selected;
        if (world != null && ticks < 5) ticks++;
        return accepts(selected);
    }

    void reset() {
        ticks = 0;
        world = null;
    }
}
