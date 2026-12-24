package com.pvpbot;

/** Who a bot is allowed to attack on its own. */
public enum BotMode {
    /** Only the player who spawned it (practice bot). */
    OWNER,
    /** Any survival/adventure player (event / boss-style bot). */
    ALL,
    /**
     * Team bot (uses a vanilla scoreboard team). Attacks players and bots of other teams, helps its team mates:
     * it targets whoever a team mate hit and whoever hit a team mate.
     */
    TEAM
}
