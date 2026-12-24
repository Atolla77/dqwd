package com.pvpbot;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ThrownEnderpearl;
import net.minecraft.world.entity.vehicle.MinecartTNT;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * PvP brain. Techniques used:
 * - chase + circle strafing, spacing control (never strafes off a ledge or into a wall)
 * - weapon cooldown aware hits (attack speed of the held weapon)
 * - jump crits (hit while falling for 1.5x damage)
 * - sprint hits for extra knockback, w-tap (sprint reset) and s-tap (back-step) after hits
 * - shield blocking when the target is about to hit
 * - swapping to an axe to break a blocking target's shield
 * - eating golden apples, splash-healing at low health, pre-fight buff potions
 * - ender pearls to close large gaps
 * - totem of undying in the off hand when health is low
 * - cobweb under the target
 * - wind burst + mace smash combo
 */
public class PvpBotCombatGoal extends Goal {
    private final BotEntity bot;

    private int attackCooldown;
    private int strafeTicks;
    private int strafeDir = 1;
    private int repathTicks;
    private int shieldTicks;
    private int shieldWait;
    private int retreatTicks;
    private int wTapTicks;
    private int utilityCooldown;
    private int pearlCooldown;
    private int axeTicks;
    private boolean plannedCrit;
    private boolean jumpedForCrit;
    private int critWait;

    private int comboState;     // 0 = idle, 1 = wind burst, 2 = elytra, 3 = pearl catch
    private int phase;
    private int phaseTicks;
    private int rocketWait;
    private int maceTicks;
    private int stunStage;      // 0 = no stun needed yet, 1 = axe out, 2 = shield disabled -> mace
    private double goalY;
    private ThrownEnderpearl catchPearl;
    private MinecartTNT cartEntity;
    private int comboTicks;
    private int comboCooldown;
    private int webCooldown;

    private int bowCharge = -1; // -1 = not drawing, otherwise ticks the bow has been drawn
    private int bowCooldown;
    private int bowBlind;

    private int hitDelay;       // ticks between the arm swing and the damage landing
    private boolean hitCrit;

    public PvpBotCombatGoal(BotEntity bot) {
        this.bot = bot;
        this.setFlags(EnumSet.of(Goal.Flag.MOVE, Goal.Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        LivingEntity target = bot.getTarget();
        return target != null && target.isAlive();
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
        bot.setAggressive(true);
        attackCooldown = 12;
        repathTicks = 0;
        strafeTicks = 0;
        shieldTicks = 0;
        shieldWait = 0;
        retreatTicks = 0;
        wTapTicks = 0;
        utilityCooldown = 0;
        pearlCooldown = 60;
        axeTicks = 0;
        jumpedForCrit = false;
        critWait = 0;
        comboState = 0;
        stunStage = 0;
        comboTicks = 0;
        comboCooldown = 40;
        webCooldown = 40;
        hitDelay = 0;
        bowCharge = -1;
        bowCooldown = 20;
        bowBlind = 0;
        plannedCrit = bot.getRandom().nextFloat() < bot.getBotDifficulty().critChance;
    }

    @Override
    public void stop() {
        bot.setAggressive(false);
        bot.setSprinting(false);
        bot.getNavigation().stop();
        bot.setZza(0.0F);
        bot.setXxa(0.0F);
        bot.lowerShield();
        bot.cancelDraw();
        bot.selectWeapon(bot.isBowMode() ? BotEntity.Weapon.BOW : BotEntity.Weapon.SWORD);
        comboState = 0;
        phase = 0;
        catchPearl = null;
        cartEntity = null;
        bot.setFlightScripted(false);
        hitDelay = 0;
        bowCharge = -1;
    }

    @Override
    public void tick() {
        LivingEntity target = bot.getTarget();
        if (target == null) {
            return;
        }
        BotDifficulty diff = bot.getBotDifficulty();

        bot.getLookControl().setLookAt(target, 30.0F, 30.0F);

        if (attackCooldown > 0) {
            attackCooldown--;
        }
        if (utilityCooldown > 0) {
            utilityCooldown--;
        }
        if (pearlCooldown > 0) {
            pearlCooldown--;
        }
        if (retreatTicks > 0) {
            retreatTicks--;
        }
        if (wTapTicks > 0) {
            wTapTicks--;
        }
        if (comboCooldown > 0) {
            comboCooldown--;
        }
        if (webCooldown > 0) {
            webCooldown--;
        }
        if (--strafeTicks <= 0) {
            strafeTicks = 12 + bot.getRandom().nextInt(25);
            strafeDir = bot.getRandom().nextBoolean() ? 1 : -1;
        }

        double dist = distanceToHitbox(target);
        float hp = bot.getHealth() / bot.getMaxHealth();

        // The damage of a swing lands 2 ticks after the arm starts moving.
        if (hitDelay > 0 && --hitDelay == 0 && dist <= diff.reach + 0.6D) {
            landHit(target, diff, hitCrit);
        }

        // Eating or drinking: back away from the fight until it is done.
        if (bot.isBusy()) {
            bowCharge = -1;
            bot.lookAt(target, 30.0F, 30.0F);
            bot.getNavigation().stop();
            bot.setSprinting(false);
            if (!bot.strafe(-0.9F, 0.4F * strafeDir, 0.9D)) {
                strafeDir = -strafeDir;
            }
            return;
        }

        // Bow mode: stay at a distance and shoot.
        if (bot.isBowMode()) {
            bot.selectWeapon(BotEntity.Weapon.BOW);
            if (utilityCooldown <= 0 && useUtilities(dist, hp, diff)) {
                return;
            }
            tickBow(target, dist, diff);
            return;
        }

        // Weapon choice: axe breaks shields, mace only while smashing down.
        if (diff.smart && target.isBlocking()) {
            axeTicks = 30;
        }
        if (axeTicks > 0) {
            axeTicks--;
        }
        BotEntity.Weapon wanted = BotEntity.Weapon.SWORD;
        if (comboState == 2 || comboState == 4 || (comboState != 0 && diff.swaps)) {
            wanted = null; // the combo swaps weapons by itself (elytra order, stun slam)
        } else if (comboState == 1 || comboState == 3) {
            wanted = BotEntity.Weapon.MACE;
        } else if (diff.smart && axeTicks > 0) {
            wanted = BotEntity.Weapon.AXE;
        }
        if (wanted != null && bot.selectWeapon(wanted)) {
            attackCooldown = Math.max(attackCooldown, 4);
        }

        // Wind burst + mace combo in progress.
        if (comboState != 0) {
            runCombo(target, dist, diff);
            return;
        }

        // Survival and buffs.
        if (utilityCooldown <= 0 && useUtilities(dist, hp, diff)) {
            return;
        }

        if (canPlaceCart(target, dist, diff)) {
            startCart(target);
            return;
        }

        int chosen = pickCombo(target, diff);
        if (chosen != 0) {
            startCombo(target, chosen);
            return;
        }

        // Ender pearl to close a big gap.
        if (diff.smart && pearlCooldown <= 0 && bot.getPearls() > (bot.hasMace() ? 6 : 0)
                && dist > 14.0D && dist < 32.0D && bot.hasLineOfSight(target)) {
            bot.throwPearlAt(target);
            pearlCooldown = 200;
        }

        handleShield(target, dist, diff);
        tryWeb(target, dist, diff);
        move(target, dist, diff);
        tryAttack(target, dist, diff);
    }

    // ------------------------------------------------------------------ bow

    private void tickBow(LivingEntity target, double dist, BotDifficulty diff) {
        bot.lowerShield();
        bot.lookAt(target, 40.0F, 40.0F);
        boolean sight = bot.hasLineOfSight(target);

        // Keep 6-22 blocks away and circle sideways while drawing.
        if (dist < 6.0D) {
            bot.setSprinting(false);
            if (!bot.strafe(-0.9F, 0.5F * strafeDir, 1.0D)) {
                strafeDir = -strafeDir;
            }
        } else if (dist > 22.0D || !sight) {
            bot.setSprinting(dist > 30.0D);
            if (--repathTicks <= 0) {
                repathTicks = 6;
                bot.getNavigation().moveTo(target, 1.0D);
            }
        } else {
            bot.getNavigation().stop();
            bot.setSprinting(false);
            if (!bot.strafe(0.0F, 0.5F * strafeDir, 0.6D)) {
                strafeDir = -strafeDir;
            }
        }

        if (bowCharge >= 0) {
            if (!sight) {
                bowBlind++;
            } else {
                bowBlind = 0;
            }
            if (bowBlind > 15) {
                bot.cancelDraw();
                bowCharge = -1;
                bowCooldown = 10;
                return;
            }
            bowCharge++;
            if (bowCharge >= 20) { // full draw takes 1 second, like a player
                if (sight && !bot.isAllyInLine(target)) {
                    float inaccuracy = diff == BotDifficulty.EXPERT ? 0.3F
                            : (diff == BotDifficulty.HARD ? 0.8F : (diff == BotDifficulty.NORMAL ? 2.5F : 6.0F));
                    bot.shootArrowAt(target, inaccuracy);
                }
                bot.cancelDraw();
                bowCharge = -1;
                bowCooldown = 4 + diff.extraDelay + bot.getRandom().nextInt(4);
            }
        } else if (bowCooldown > 0) {
            bowCooldown--;
        } else if (sight && dist <= 48.0D && !bot.isBusy()) {
            bot.startUsingItem(InteractionHand.MAIN_HAND);
            bowCharge = 0;
            bowBlind = 0;
        }
    }

    // ------------------------------------------------------------------ mace combo

    /** Picks one of the combos the bot can do right now: 1 = wind burst, 2 = elytra, 3 = pearl catch (0 = none). */
    private int pickCombo(LivingEntity target, BotDifficulty diff) {
        if (!diff.canCombo || !bot.hasMace() || comboCooldown > 0) {
            return 0;
        }
        boolean canStun = diff.swaps && bot.hasAxe();
        if (!bot.onGround() || bot.isBusy() || (target.isBlocking() && !canStun)) {
            return 0;
        }
        if (bot.getHealth() < bot.getMaxHealth() * 0.3F) {
            return 0;
        }
        double dx = target.getX() - bot.getX();
        double dz = target.getZ() - bot.getZ();
        double horizontal = Math.sqrt(dx * dx + dz * dz);

        List<Integer> options = new ArrayList<>(3);
        if (bot.getWindCharges() > 0 && horizontal >= 2.0D && horizontal <= 7.0D
                && bot.hasHeadroom(7) && bot.hasLineOfSight(target)) {
            options.add(1);
        }
        if (bot.hasElytraGear() && horizontal >= 8.0D && horizontal <= 45.0D
                && !bot.isInWater() && bot.hasHeadroom(50)) {
            options.add(2);
        }
        if (bot.getPearls() > 0 && bot.getWindCharges() > 0 && horizontal >= 6.0D && horizontal <= 40.0D
                && bot.getHealth() > 12.0F && bot.hasHeadroom(30)) {
            options.add(3);
        }
        if (options.isEmpty()) {
            return 0;
        }
        return options.get(bot.getRandom().nextInt(options.size()));
    }

    private void startCombo(LivingEntity target, int kind) {
        bot.lowerShield();
        bot.setSprinting(false);
        bot.getNavigation().stop();
        hitDelay = 0;
        comboTicks = 0;
        phase = 1;
        phaseTicks = 0;
        maceTicks = 0;
        comboState = kind;
        stunStage = 0;
        switch (kind) {
            case 1 -> {
                phase = 0;
                bot.windBurst(target);
            }
            case 2 -> {
                double dx = target.getX() - bot.getX();
                double dz = target.getZ() - bot.getZ();
                double horizontal = Math.sqrt(dx * dx + dz * dz);
                goalY = target.getY() + Mth.clamp(18.0D + horizontal * 0.6D, 25.0D, 45.0D);
                goalY = Math.min(goalY, bot.level().getMaxBuildHeight() - 6);
                rocketWait = 0;
                bot.wearElytra();
                bot.setFlightScripted(true);
            }
            default -> {
                catchPearl = null;
                bot.selectWeapon(BotEntity.Weapon.MACE);
            }
        }
    }

    private void runCombo(LivingEntity target, double dist, BotDifficulty diff) {
        switch (comboState) {
            case 2 -> runElytraCombo(target, dist, diff);
            case 3 -> runPearlCombo(target, dist, diff);
            case 4 -> runCartCombo(target, dist, diff);
            default -> runWindCombo(target, dist, diff);
        }
    }

    // ---- cart PvP: rail + TNT minecart next to the target, flint and steel for a fire,
    //      crossbow arrow through the fire = flaming arrow that sets off the cart. The bot stays and takes the blast.

    private boolean canPlaceCart(LivingEntity target, double dist, BotDifficulty diff) {
        if (!diff.smart || comboCooldown > 0 || bot.getCarts() <= 0 || bot.isBusy()) {
            return false;
        }
        // PvP: the bot has to be able to take the damage too (totem or lots of health)
        float hp = bot.getHealth() / bot.getMaxHealth();
        if (hp < 0.6F || (bot.getTotems() <= 0 && hp < 0.9F)) {
            return false;
        }
        if (dist > 4.5D || !target.onGround() || target.isInWater()) {
            return false;
        }
        return cartSpot(target) != null;
    }

    /** The block next to the target on the bot's side, so the arrow reaches the cart without crossing the target. */
    private BlockPos cartSpot(LivingEntity target) {
        double dx = bot.getX() - target.getX();
        double dz = bot.getZ() - target.getZ();
        double len = Math.max(Math.sqrt(dx * dx + dz * dz), 1.0E-4D);
        BlockPos beside = BlockPos.containing(target.getX() + dx / len, target.getY(), target.getZ() + dz / len);
        if (bot.canPlaceCartAt(beside)) {
            return beside;
        }
        BlockPos under = target.blockPosition();
        return bot.canPlaceCartAt(under) ? under : null;
    }

    private void startCart(LivingEntity target) {
        bot.lowerShield();
        bot.setSprinting(false);
        bot.getNavigation().stop();
        hitDelay = 0;
        BlockPos spot = cartSpot(target);
        cartEntity = spot == null ? null : bot.placeCart(spot);
        if (cartEntity == null) {
            comboCooldown = 60;
            return;
        }
        comboState = 4;
        phase = 1;
        phaseTicks = 0;
        bot.selectWeapon(BotEntity.Weapon.FLINT);
    }

    private void runCartCombo(LivingEntity target, double dist, BotDifficulty diff) {
        phaseTicks++;
        bot.lowerShield();
        if (cartEntity == null || !cartEntity.isAlive()) {
            endCombo(160); // it went off (or the target broke it)
            return;
        }
        bot.lookAt(cartEntity, 60.0F, 60.0F);

        switch (phase) {
            case 1 -> { // flint and steel: light a fire next to us (4 ticks after the cart was placed)
                if (phaseTicks >= 4) {
                    if (bot.lightFireToward(cartEntity)) {
                        bot.selectWeapon(BotEntity.Weapon.CROSSBOW);
                        phase = 2;
                        phaseTicks = 0;
                    } else {
                        endCombo(100);
                    }
                }
            }
            case 2 -> { // crossbow: the arrow goes through the fire and hits the cart as a flaming arrow
                if (phaseTicks >= 6) {
                    if (bot.isFireLit() && bot.hasLineOfSight(cartEntity)) {
                        bot.swing(InteractionHand.MAIN_HAND);
                        bot.shootArrowAt(cartEntity, 0.3F, true);
                        phase = 3;
                        phaseTicks = 0;
                    } else if (phaseTicks > 20) {
                        endCombo(100);
                    }
                }
            }
            default -> {
                if (phaseTicks > 40) {
                    endCombo(120); // the leftover cart and rail are removed by the bot
                }
            }
        }
    }

    // ---- wind burst combo

    private void runWindCombo(LivingEntity target, double dist, BotDifficulty diff) {
        comboTicks++;
        phaseTicks++;
        bot.lookAt(target, 60.0F, 60.0F);
        bot.lowerShield();
        bot.steerToward(target, 0.05D, 0.30D);

        boolean falling = bot.getDeltaMovement().y < 0.0D;
        if (diff.swaps && falling) {
            fallAndSmash(target, dist, diff); // stun slam logic
            return;
        }
        if (falling && bot.fallDistance > 1.5F && dist <= diff.reach + 0.5D && bot.hasLineOfSight(target)) {
            bot.maceSmash(target);
            endCombo(140);
            return;
        }
        if (falling && bot.fallDistance > 5.0F && bot.heightAboveGround() <= 4) {
            bot.landingSave();
        }
        if ((bot.onGround() && comboTicks > 5) || comboTicks > 90 || bot.isInWater()) {
            endCombo(80);
        }
    }

    // ---- elytra combo: elytra on -> hop -> rockets up -> glide dive -> chestplate -> mace -> smash

    private void runElytraCombo(LivingEntity target, double dist, BotDifficulty diff) {
        phaseTicks++;
        bot.lowerShield();
        switch (phase) {
            case 1 -> { // jump off the ground
                aimAtHorizontal(target, -80.0F);
                if (phaseTicks == 1) {
                    Vec3 mv = bot.getDeltaMovement();
                    bot.setDeltaMovement(mv.x, 0.55D, mv.z);
                } else if (!bot.onGround()) {
                    phase = 2;
                    phaseTicks = 0;
                } else if (phaseTicks > 20) {
                    endCombo(100);
                }
            }
            case 2 -> { // wings open, first rocket
                aimAtHorizontal(target, -85.0F);
                bot.setGliding(true);
                if (bot.fireRocket()) {
                    rocketWait = 16;
                    phase = 3;
                    phaseTicks = 0;
                } else {
                    endCombo(200);
                }
            }
            case 3 -> { // climb with rockets until the goal height
                aimAtHorizontal(target, -85.0F);
                bot.setGliding(true);
                rocketWait--;
                if (bot.getY() >= goalY) {
                    phase = 4;
                    phaseTicks = 0;
                } else if (rocketWait <= 0) {
                    if (bot.fireRocket()) {
                        rocketWait = 16;
                    } else {
                        phase = 4;
                        phaseTicks = 0;
                    }
                }
                if ((bot.onGround() && phaseTicks > 5) || phaseTicks > 200) {
                    endCombo(200);
                }
            }
            case 4 -> { // glide down at the target at full speed
                bot.setGliding(true);
                aimAtTarget(target);
                if (dist <= 18.0D) {
                    bot.wearArmorAgain();          // 1) chestplate back on (this also ends the glide)
                    bot.setFlightScripted(false);
                    phase = 5;
                    phaseTicks = 0;
                } else if (bot.onGround() || phaseTicks > 200) {
                    endCombo(200);
                }
            }
            default -> fallAndSmash(target, dist, diff); // 2) mace in hand, 3) smash
        }
    }

    // ---- pearl catch: pearl -> wind charge hits the pearl -> teleport to it up in the air -> smash

    private void runPearlCombo(LivingEntity target, double dist, BotDifficulty diff) {
        phaseTicks++;
        bot.lowerShield();
        switch (phase) {
            case 1 -> { // throw the pearl (the mace is already in hand)
                bot.lookAt(target, 60.0F, 60.0F);
                if (phaseTicks >= 2) {
                    catchPearl = bot.throwCatchPearl(target);
                    if (catchPearl == null) {
                        endCombo(200);
                        return;
                    }
                    phase = 2;
                    phaseTicks = 0;
                }
            }
            case 2 -> { // the wind charge hits the pearl in mid-air
                if (catchPearl == null || !catchPearl.isAlive()) {
                    endCombo(100); // the pearl landed before we could catch it
                    return;
                }
                if (phaseTicks >= 5) {
                    bot.windChargeHit(catchPearl);
                    phase = 3;
                    phaseTicks = 0;
                }
            }
            case 3 -> { // the pearl shoots up; catch it at height
                if (catchPearl == null || !catchPearl.isAlive()) {
                    endCombo(100);
                    return;
                }
                double rise = catchPearl.getY() - target.getY();
                if (rise >= 16.0D || phaseTicks >= 14) {
                    bot.catchPearl(catchPearl);
                    catchPearl = null;
                    phase = 6;
                    phaseTicks = 0;
                }
            }
            default -> fallAndSmash(target, dist, diff);
        }
    }

    /**
     * Last part of the elytra, pearl and (expert) wind combos: drop onto the target with the mace.
     * Stun slam (expert): against a blocking target the bot first swaps to the axe and disables the shield right
     * before landing, then swaps to the mace and smashes through.
     */
    private void fallAndSmash(LivingEntity target, double dist, BotDifficulty diff) {
        boolean needStun = diff.swaps && bot.hasAxe() && target.isBlocking() && stunStage < 2;
        if (needStun) {
            if (stunStage == 0 && dist <= 16.0D) {
                bot.selectWeapon(BotEntity.Weapon.AXE);
                stunStage = 1;
            } else if (stunStage == 1 && dist <= 5.0D && bot.getWeapon() == BotEntity.Weapon.AXE) {
                bot.swing(InteractionHand.MAIN_HAND);
                bot.stunShield(target);
                stunStage = 2;
                needStun = false;
            }
        }
        if (!needStun && bot.getWeapon() != BotEntity.Weapon.MACE) {
            bot.selectWeapon(BotEntity.Weapon.MACE); // weapon swap comes after the chestplate / axe swap
        }
        boolean maceReady = !needStun && bot.getWeapon() == BotEntity.Weapon.MACE;

        bot.lookAt(target, 60.0F, 60.0F);
        bot.homeToward(target, 0.9D);

        if (!bot.isFallFlying() && maceReady && bot.fallDistance > 1.5F && dist <= diff.reach + 1.5D) {
            bot.maceSmash(target);
            endCombo(140);
            return;
        }
        if (bot.fallDistance > 5.0F && bot.heightAboveGround() <= 4) {
            bot.landingSave(); // missed: water bucket so the landing does not kill the bot
        }
        if ((bot.onGround() && phaseTicks > 2) || phaseTicks > 160 || bot.isInWater()) {
            endCombo(120);
        }
    }

    private void aimAtHorizontal(LivingEntity target, float pitch) {
        double dx = target.getX() - bot.getX();
        double dz = target.getZ() - bot.getZ();
        bot.aim((float) (Mth.atan2(dz, dx) * (180.0D / Math.PI)) - 90.0F, pitch);
    }

    /** Aims the glide at where the target will be when we arrive. */
    private void aimAtTarget(LivingEntity target) {
        double speed = Math.max(bot.getDeltaMovement().length(), 1.0D);
        double t = Math.max(bot.distanceTo(target) / speed, 1.0D);
        double tx = target.getX() + (target.getX() - target.xo) * t;
        double tz = target.getZ() + (target.getZ() - target.zo) * t;
        double ty = target.getY(0.5D);
        double dx = tx - bot.getX();
        double dy = ty - bot.getEyeY();
        double dz = tz - bot.getZ();
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) (Mth.atan2(dz, dx) * (180.0D / Math.PI)) - 90.0F;
        float pitch = (float) (-(Mth.atan2(dy, horizontal) * (180.0D / Math.PI)));
        bot.aim(yaw, pitch);
    }

    private void endCombo(int cooldown) {
        comboState = 0;
        phase = 0;
        stunStage = 0;
        catchPearl = null;
        cartEntity = null;
        bot.extinguishFire();
        comboCooldown = (int) (cooldown * bot.getBotDifficulty().comboCooldownFactor);
        attackCooldown = Math.max(attackCooldown, 10);
        bot.setFlightScripted(false);
    }

    // ------------------------------------------------------------------ cobwebs

    private void tryWeb(LivingEntity target, double dist, BotDifficulty diff) {
        if (!diff.useWebs || webCooldown > 0 || bot.getWebs() <= 0) {
            return;
        }
        if (dist < 2.0D || dist > 5.0D || !target.onGround() || !bot.hasLineOfSight(target)) {
            return;
        }
        if (bot.placeWebAt(target.blockPosition())) {
            webCooldown = 160;
        }
    }

    // ------------------------------------------------------------------ utilities

    /** Returns true if the bot started eating or drinking (so the rest of this tick is skipped). */
    private boolean useUtilities(double dist, float hp, BotDifficulty diff) {
        if (diff.smart && hp <= 0.35F && bot.getHealPotions() > 0) {
            bot.throwHealingPotion();
            utilityCooldown = 15;
            return false; // instant action, keep fighting
        }
        boolean recentlyAte = bot.getAbsorptionAmount() > 0.0F && hp > 0.3F;
        if (hp <= 0.55F && bot.getGapples() > 0 && !recentlyAte && (dist > 3.5D || hp <= 0.3F)) {
            bot.startEating();
            utilityCooldown = 25;
            return true;
        }
        if (bot.hasPendingBuffs() && dist > 7.0D) {
            bot.startDrinkingBuff();
            utilityCooldown = 10;
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ shield

    private void handleShield(LivingEntity target, double dist, BotDifficulty diff) {
        if (!bot.hasShield()) {
            return;
        }
        if (shieldTicks > 0) {
            shieldTicks--;
            if (shieldTicks == 0) {
                bot.lowerShield();
            }
            return;
        }
        if (shieldWait > 0) {
            shieldWait--;
            return;
        }
        if (dist <= diff.reach + 2.0D && isThreatening(target)) {
            shieldWait = 10;
            if (bot.getRandom().nextFloat() < diff.blockChance) {
                shieldTicks = 8 + bot.getRandom().nextInt(12);
                bot.raiseShield();
            }
        }
    }

    private boolean isThreatening(LivingEntity target) {
        if (target instanceof Player player) {
            return player.getAttackStrengthScale(0.0F) > 0.85F;
        }
        return target.swinging;
    }

    // ------------------------------------------------------------------ movement

    private void move(LivingEntity target, double dist, BotDifficulty diff) {
        boolean retreating = retreatTicks > 0;
        boolean tapping = wTapTicks > 0;

        if (dist > diff.reach + 1.0D && !retreating) {
            // Far away: run at the target.
            bot.setSprinting(!tapping);
            if (--repathTicks <= 0) {
                repathTicks = 4 + bot.getRandom().nextInt(4);
                bot.getNavigation().moveTo(target, 1.0D);
            }
        } else {
            // In range: face the target and circle-strafe, keeping a hitting distance.
            // (Strafe directions are relative to the body, so the body has to face the target.)
            bot.lookAt(target, 40.0F, 40.0F);
            bot.getNavigation().stop();
            bot.setSprinting(!tapping && !retreating && (diff.smart || dist > diff.reach + 0.5D));
            float forward;
            if (retreating) {
                forward = -0.7F;
            } else if (dist > diff.reach - 0.6D) {
                forward = 0.8F;
            } else if (dist < 1.0D) {
                forward = -0.6F;
            } else {
                forward = 0.0F;
            }
            if (!bot.strafe(forward, 0.6F * strafeDir, 1.0D)) {
                strafeDir = -strafeDir;
            }
        }
    }

    // ------------------------------------------------------------------ attacking

    private void tryAttack(LivingEntity target, double dist, BotDifficulty diff) {
        // Start the jump a little early so we are falling when the cooldown is ready.
        if (plannedCrit && !jumpedForCrit && bot.onGround()
                && attackCooldown <= 9 && dist <= diff.reach + 1.0D) {
            bot.getJumpControl().jump();
            jumpedForCrit = true;
        }

        if (attackCooldown > 0 || dist > diff.reach || !bot.hasLineOfSight(target) || !isFacing(target)) {
            return;
        }

        if (!plannedCrit) {
            attack(target, diff, false);
            return;
        }

        critWait++;
        if (critWait > 25) {
            attack(target, diff, false); // could not line up a crit, just hit
        } else if (!bot.onGround() && bot.fallDistance > 0.0F && bot.getDeltaMovement().y < 0.0D) {
            attack(target, diff, true);
        } else if (bot.onGround() && !jumpedForCrit) {
            bot.getJumpControl().jump();
            jumpedForCrit = true;
        }
    }

    /** Starts a swing: the arm moves now, the damage follows 2 ticks later (see landHit). */
    private void attack(LivingEntity target, BotDifficulty diff, boolean crit) {
        bot.lowerShield();
        shieldTicks = 0;
        shieldWait = Math.max(shieldWait, 8);
        bot.swing(InteractionHand.MAIN_HAND);
        hitDelay = 2;
        hitCrit = crit;

        attackCooldown = bot.getAttackDelayTicks() + diff.extraDelay + bot.getRandom().nextInt(3);
        plannedCrit = bot.getRandom().nextFloat() < diff.critChance;
        jumpedForCrit = false;
        critWait = 0;
    }

    private boolean isFacing(LivingEntity target) {
        double dx = target.getX() - bot.getX();
        double dz = target.getZ() - bot.getZ();
        float wanted = (float) (Mth.atan2(dz, dx) * (180.0D / Math.PI)) - 90.0F;
        return Math.abs(Mth.wrapDegrees(wanted - bot.getYRot())) < 45.0F;
    }

    private void landHit(LivingEntity target, BotDifficulty diff, boolean crit) {
        boolean hit = false;
        if (bot.getRandom().nextFloat() >= diff.missChance) {
            float base = (float) bot.getAttributeValue(Attributes.ATTACK_DAMAGE);

            // Sprint hits knock back further.
            AttributeInstance knockback = bot.getAttribute(Attributes.ATTACK_KNOCKBACK);
            if (knockback != null) {
                knockback.setBaseValue(bot.isSprinting() ? 1.0D : 0.0D);
            }

            boolean shieldUp = target.isBlocking();
            hit = bot.doHurtTarget(target);
            if (shieldUp && bot.getWeapon() == BotEntity.Weapon.AXE) {
                bot.stunShield(target); // the axe disables the shield (smart bots only use the axe against shields)
            }

            if (hit && crit) {
                // A second, larger hit inside the invulnerability window only deals the difference,
                // so the total becomes 1.5x - exactly like a vanilla critical hit.
                target.hurt(bot.damageSources().mobAttack(bot), base * 1.5F);
                if (bot.level() instanceof ServerLevel server) {
                    server.sendParticles(ParticleTypes.CRIT, target.getX(), target.getY(0.5D), target.getZ(),
                            12, 0.3D, 0.3D, 0.3D, 0.2D);
                }
                bot.level().playSound(null, target.blockPosition(), SoundEvents.PLAYER_ATTACK_CRIT,
                        SoundSource.HOSTILE, 1.0F, 1.0F);
            }
        }

        if (hit && diff.smart) {
            wTapTicks = 4; // sprint reset
            if (bot.getRandom().nextFloat() < 0.4F) {
                retreatTicks = 6 + bot.getRandom().nextInt(6); // s-tap / back-step
            }
        }

    }

    /** Distance from the bot's eyes to the closest point of the target's hitbox. */
    private double distanceToHitbox(LivingEntity target) {
        Vec3 eye = bot.getEyePosition();
        AABB box = target.getBoundingBox();
        double dx = Math.max(Math.max(box.minX - eye.x, 0.0D), eye.x - box.maxX);
        double dy = Math.max(Math.max(box.minY - eye.y, 0.0D), eye.y - box.maxY);
        double dz = Math.max(Math.max(box.minZ - eye.z, 0.0D), eye.z - box.maxZ);
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
