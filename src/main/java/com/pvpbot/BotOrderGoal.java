package com.pvpbot;

import java.util.EnumSet;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/**
 * Mercenary orders (/pvpbot follow | wander | stop). Runs only while the bot has no target; the combat goal has a
 * higher priority and takes over as soon as there is something to fight.
 */
public class BotOrderGoal extends Goal {
    private final BotEntity bot;
    private int repath;
    private int wanderPause;

    public BotOrderGoal(BotEntity bot) {
        this.bot = bot;
        this.setFlags(EnumSet.of(Goal.Flag.MOVE, Goal.Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        return bot.getOrder() != BotEntity.Order.IDLE;
    }

    @Override
    public boolean canContinueToUse() {
        return canUse();
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void start() {
        repath = 0;
        wanderPause = 0;
    }

    @Override
    public void stop() {
        bot.getNavigation().stop();
        bot.setSprinting(false);
    }

    @Override
    public void tick() {
        switch (bot.getOrder()) {
            case FOLLOW -> follow();
            case WANDER -> wander();
            case STOP -> hold();
            default -> {
            }
        }
    }

    /** Turn the whole body (and head) smoothly to an exact direction, so every bot of a formation looks the same way. */
    private void faceYaw(float yaw) {
        float delta = Mth.wrapDegrees(yaw - bot.getYRot());
        float turned = bot.getYRot() + Mth.clamp(delta, -30.0F, 30.0F);
        bot.setYRot(turned);
        bot.setYBodyRot(turned);
        bot.setYHeadRot(turned);
        bot.setXRot(0.0F);
    }

    // ------------------------------------------------------------------ follow (in formation, behind the commander)

    private void follow() {
        Player commander = bot.getCommander();
        if (commander == null || commander.level() != bot.level()) {
            bot.getNavigation().stop();
            bot.setSprinting(false);
            return;
        }

        float heading = Formation.heading(commander);
        double rad = Math.toRadians(heading);
        double fx = -Math.sin(rad);
        double fz = Math.cos(rad);
        double rx = -fz;
        double rz = fx;
        double spacing = bot.getFormSpacing();
        double[] offset = Formation.offset(bot.getFormIndex(), bot.getFormCount(), spacing);
        double back = 3.0D + spacing * offset[1];
        double sx = commander.getX() - fx * back + rx * offset[0];
        double sz = commander.getZ() - fz * back + rz * offset[0];
        double sy = commander.getY();

        if (bot.distanceTo(commander) > 250.0D) {
            teleportTo(commander, sx, sy, sz);
            return;
        }

        double dx = sx - bot.getX();
        double dz = sz - bot.getZ();
        double dist = Math.sqrt(dx * dx + dz * dz);
        if (dist > 0.9D) {
            bot.setSprinting(dist > 3.0D);
            if (--repath <= 0) {
                repath = 6;
                bot.getNavigation().moveTo(sx, sy, sz, 1.0D);
            }
        } else {
            bot.getNavigation().stop();
            bot.setSprinting(false);
            faceYaw(heading);
        }
    }

    /** Only teleports onto solid ground, so nobody drops into a hole or off a tower. */
    private void teleportTo(Player commander, double x, double y, double z) {
        bot.getNavigation().stop();
        if (bot.tryTeleport(x, y, z)) {
            return;
        }
        for (int i = 0; i < 12; i++) {
            double nx = commander.getX() + (bot.getRandom().nextDouble() - 0.5D) * 6.0D;
            double nz = commander.getZ() + (bot.getRandom().nextDouble() - 0.5D) * 6.0D;
            if (bot.tryTeleport(nx, commander.getY(), nz)) {
                return;
            }
        }
        // no safe spot next to the commander: stay where we are instead of falling
    }

    // ------------------------------------------------------------------ wander

    private void wander() {
        Vec3 anchor = bot.getAnchor();
        if (anchor == null) {
            anchor = bot.position();
        }
        bot.setSprinting(false);
        if (!bot.getNavigation().isDone()) {
            return; // still walking to the last spot
        }
        if (--wanderPause > 0) {
            return;
        }
        wanderPause = 40 + bot.getRandom().nextInt(80);
        double angle = bot.getRandom().nextDouble() * Math.PI * 2.0D;
        double radius = 2.0D + bot.getRandom().nextDouble() * 6.0D;
        bot.getNavigation().moveTo(anchor.x + Math.cos(angle) * radius, anchor.y,
                anchor.z + Math.sin(angle) * radius, 0.9D);
    }

    // ------------------------------------------------------------------ stop: hold the grid slot, look straight ahead

    private void hold() {
        Vec3 slot = bot.getSlot();
        if (slot != null) {
            double dx = slot.x - bot.getX();
            double dz = slot.z - bot.getZ();
            double dist = Math.sqrt(dx * dx + dz * dz);
            if (dist > 0.8D) {
                bot.setSprinting(dist > 8.0D);
                if (--repath <= 0) {
                    repath = 8;
                    bot.getNavigation().moveTo(slot.x, slot.y, slot.z, 1.0D);
                }
                return;
            }
        }
        bot.getNavigation().stop();
        bot.setSprinting(false);
        faceYaw(bot.getSlotYaw());
    }
}
