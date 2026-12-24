package com.pvpbot;

public enum BotDifficulty {
    //     id        extraDelay miss   reach speed  block  crit   smart webs  combo totemHp swaps comboCooldown
    EASY("easy",     8, 0.25F, 2.6F, 0.90D, 0.15F, 0.00F, false, false, false, 0.35F, false, 1.0F),
    NORMAL("normal", 3, 0.10F, 2.9F, 1.00D, 0.45F, 0.40F, false, true,  true,  0.45F, false, 1.0F),
    HARD("hard",     0, 0.00F, 3.0F, 1.05D, 0.75F, 0.85F, true,  true,  true,  0.65F, false, 1.0F),
    EXPERT("expert", 0, 0.00F, 3.0F, 1.05D, 0.95F, 1.00F, true,  true,  true,  0.75F, true,  0.5F);

    public final String id;
    /** Extra ticks added on top of the weapon's own attack cooldown (reaction time). */
    public final int extraDelay;
    public final float missChance;
    public final float reach;
    /** Multiplier on the player-like base walking speed. */
    public final double speedScale;
    /** Chance to raise the shield when the target is about to hit. */
    public final float blockChance;
    /** Chance that a swing is a jump-crit. */
    public final float critChance;
    /** Advanced tricks: axe vs shield, w-tap, s-tap, pearls, healing splash potions. */
    public final boolean smart;
    /** Places cobwebs under its target. */
    public final boolean useWebs;
    /** Uses the wind burst + mace smash combo. */
    public final boolean canCombo;
    /** Health fraction under which a shield-kit bot swaps its shield for a totem. */
    public final float totemHp;
    /** Swap techniques: stun slam (axe breaks the shield, then the mace smashes) and combos even against shields. */
    public final boolean swaps;
    /** Multiplier on the pause between two combos (expert bots chain combos twice as fast). */
    public final float comboCooldownFactor;

    BotDifficulty(String id, int extraDelay, float missChance, float reach, double speedScale,
                  float blockChance, float critChance, boolean smart, boolean useWebs, boolean canCombo,
                  float totemHp, boolean swaps, float comboCooldownFactor) {
        this.id = id;
        this.extraDelay = extraDelay;
        this.missChance = missChance;
        this.reach = reach;
        this.speedScale = speedScale;
        this.blockChance = blockChance;
        this.critChance = critChance;
        this.smart = smart;
        this.useWebs = useWebs;
        this.canCombo = canCombo;
        this.totemHp = totemHp;
        this.swaps = swaps;
        this.comboCooldownFactor = comboCooldownFactor;
    }

    public static BotDifficulty byId(String id) {
        for (BotDifficulty d : values()) {
            if (d.id.equalsIgnoreCase(id)) {
                return d;
            }
        }
        return null;
    }
}
