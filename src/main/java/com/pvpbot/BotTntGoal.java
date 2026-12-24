package com.pvpbot;

import java.util.EnumSet;
import java.util.List;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.vehicle.MinecartTNT;

/**
 * Bots with a shield turn to the closest TNT (lit TNT or a TNT minecart), raise the shield and walk up to it slowly.
 * Higher priority than the combat goal, so the bots stop fighting while there is TNT around.
 */
public class BotTntGoal extends Goal {
    private final BotEntity bot;
    private Entity tnt;
    private int repath;

    public BotTntGoal(BotEntity bot) {
        this.bot = bot;
        this.setFlags(EnumSet.of(Goal.Flag.MOVE, Goal.Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        if (!bot.hasShield()) {
            return false;
        }
        if (bot.tickCount % 5 == 0 || tnt == null) {
            tnt = findNearestTnt();
        }
        return tnt != null && tnt.isAlive();
    }

    @Override
    public boolean canContinueToUse() {
        if (!bot.hasShield()) {
            return false;
        }
        if (bot.tickCount % 5 == 0) {
            tnt = findNearestTnt();
        }
        return tnt != null && tnt.isAlive();
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void start() {
        repath = 0;
    }

    @Override
    public void stop() {
        bot.lowerShield();
        bot.getNavigation().stop();
        bot.setSprinting(false);
        tnt = null;
    }

    @Override
    public void tick() {
        if (tnt == null || !tnt.isAlive()) {
            return;
        }
        double dist = bot.distanceTo(tnt);
        bot.getLookControl().setLookAt(tnt, 30.0F, 30.0F);
        bot.lookAt(tnt, 30.0F, 30.0F); // the body has to face it so the shield covers that side
        bot.setSprinting(false);
        bot.raiseShield();

        if (dist > 4.0D) {
            if (--repath <= 0) {
                repath = 10;
                bot.getNavigation().moveTo(tnt, 0.45D); // slow walk
            }
        } else {
            bot.getNavigation().stop();
        }
    }

    private Entity findNearestTnt() {
        List<Entity> list = bot.level().getEntitiesOfClass(Entity.class, bot.getBoundingBox().inflate(24.0D),
                e -> e.isAlive() && (e instanceof PrimedTnt || (e instanceof MinecartTNT cart && !bot.isOwnCart(cart))));
        Entity best = null;
        double bestDist = Double.MAX_VALUE;
        for (Entity e : list) {
            double d = bot.distanceToSqr(e);
            if (d < bestDist && bot.hasLineOfSight(e)) {
                bestDist = d;
                best = e;
            }
        }
        return best;
    }
}
