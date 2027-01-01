package com.wachirawit.amath.ai;

/**
 * Roster of selectable A-Math AI engines for A-Math Studio UI and BotArena,
 * including per-bot visual identity metadata (badge, playstyle summary, accent colors).
 */
public enum BotProfile {
    ABACUS(
            "Abacus 1.0",
            "Classic Fast",
            "1-Ply Heuristic • ~15 ms/turn • Great for warm-up",
            "#455A64",
            "#ECEFF1"
    ),
    ORCA(
            "Orca 1.0",
            "Defensive Control",
            "Anti-3E Lockdown • Risk-Averse 2-Ply • Endgame Solver",
            "#00695C",
            "#E0F2F1"
    ),
    TAIPAN(
            "Taipan 2.0",
            "Balanced Pro",
            "LightGBM + 2-Ply CRN Sim + Exact Endgame",
            "#C62828",
            "#FFEBEE"
    );

    private final String displayName;
    private final String badge;
    private final String description;
    private final String accentHex;
    private final String softTintHex;

    BotProfile(String displayName, String badge, String description, String accentHex, String softTintHex) {
        this.displayName = displayName;
        this.badge = badge;
        this.description = description;
        this.accentHex = accentHex;
        this.softTintHex = softTintHex;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getBadge() {
        return badge;
    }

    public String getDescription() {
        return description;
    }

    public String getAccentHex() {
        return accentHex;
    }

    public String getSoftTintHex() {
        return softTintHex;
    }

    @Override
    public String toString() {
        return displayName;
    }
}
