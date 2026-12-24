package com.pvpbot;

import net.minecraft.world.entity.ai.control.LookControl;

/** Vanilla look control resets the pitch every tick; while the bot flies with an elytra we aim it ourselves. */
public class BotLookControl extends LookControl {
    private final BotEntity bot;

    public BotLookControl(BotEntity bot) {
        super(bot);
        this.bot = bot;
    }

    @Override
    public void tick() {
        if (!bot.isFlightControlled()) {
            super.tick();
        }
    }
}
