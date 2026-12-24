package com.pvpbot;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ThrownEnderpearl;
import net.minecraft.world.entity.projectile.ThrownPotion;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.entity.vehicle.MinecartTNT;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;

public class BotEntity extends PathfinderMob {
    /** Same walking speed as a player (0.1). Sprinting adds the usual +30 %. */
    public static final double BASE_SPEED = 0.1D;

    public enum Weapon { SWORD, AXE, MACE, BOW, CROSSBOW, FLINT }

    /** Mercenary orders. IDLE = no order (the old behaviour). */
    public enum Order { IDLE, FOLLOW, WANDER, STOP }

    private static final EntityDataAccessor<String> DATA_SKIN =
            SynchedEntityData.defineId(BotEntity.class, EntityDataSerializers.STRING);
    private static final String NICK_LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    private static final String NICK_DIGITS = "0123456789";

    private static final EquipmentSlot[] SLOTS = {
            EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND,
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
    };

    private record Web(BlockPos pos, long expiresAt) {
    }

    private record PlacedCart(MinecartTNT cart, BlockPos rail, long expiresAt) {
    }

    private final BotMoveControl botMove;

    private BotMode mode = BotMode.OWNER;
    private BotDifficulty difficulty = BotDifficulty.NORMAL;
    private BotKit kit = BotKit.IRON;
    private UUID ownerId = null;
    private String team = "";
    private String nick = "";

    // Mercenary orders
    private Order order = Order.IDLE;
    private UUID commanderId = null;
    private Vec3 anchor = null;
    private Vec3 slot = null;
    private float slotYaw = 0.0F;
    private int formIndex = 0;
    private int formCount = 1;
    private double formSpacing = Formation.SPACING;

    // Gear and supplies (the "hotbar" of the bot)
    private ItemStack swordStack = ItemStack.EMPTY;
    private ItemStack axeStack = ItemStack.EMPTY;
    private ItemStack maceStack = ItemStack.EMPTY;
    private ItemStack bowStack = new ItemStack(Items.BOW);
    private ItemStack crossbowStack = new ItemStack(Items.CROSSBOW);
    private ItemStack flintStack = new ItemStack(Items.FLINT_AND_STEEL);
    private boolean bowMode = false;
    private Weapon weapon = Weapon.SWORD;
    private boolean shieldKit = false;
    private int gapples = 0;
    private int healPotions = 0;
    private int pearls = 0;
    private int pendingBuffs = 0;
    private int totems = 0;
    private int webs = 0;
    private int windCharges = 0;
    private int waterBuckets = 0;
    private int shieldDisabledUntil = 0;
    private int rockets = 0;
    private int tntCarts = 0;
    private BlockPos firePos = null;
    private long fireExpires = 0L;

    // Elytra combo state
    private boolean elytraWorn = false;
    private boolean flightScripted = false;

    // Water bucket escape from cobwebs
    private int stuckTicks = 0;
    private int waterCooldown = 0;
    private int waterTicks = 0;
    private BlockPos waterPos = null;

    private boolean totemEquipped = false;
    private boolean teamRestored = false;
    private int lastSwitchTick = 0;
    private final List<Web> placedWebs = new ArrayList<>();
    private final List<PlacedCart> placedCarts = new ArrayList<>();

    // Eating / drinking state
    private int busyTicks = 0;
    private PotionContents pendingEffects = null;

    public BotEntity(EntityType<? extends BotEntity> type, Level level) {
        super(type, level);
        this.botMove = new BotMoveControl(this);
        this.moveControl = this.botMove;
        this.lookControl = new BotLookControl(this);
        this.setPersistenceRequired();
    }

    public static AttributeSupplier.Builder createAttributes() {
        return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 20.0D)
                .add(Attributes.MOVEMENT_SPEED, BASE_SPEED)
                .add(Attributes.ATTACK_DAMAGE, 1.0D)
                .add(Attributes.ATTACK_SPEED, 4.0D)
                .add(Attributes.ATTACK_KNOCKBACK, 0.0D)
                .add(Attributes.FOLLOW_RANGE, 40.0D);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(DATA_SKIN, "black");
    }

    @Override
    protected void registerGoals() {
        this.goalSelector.addGoal(0, new FloatGoal(this));
        this.goalSelector.addGoal(1, new BotTntGoal(this));
        this.goalSelector.addGoal(2, new PvpBotCombatGoal(this));
        this.goalSelector.addGoal(3, new BotOrderGoal(this));
        this.goalSelector.addGoal(6, new LookAtPlayerGoal(this, Player.class, 8.0F));
        this.goalSelector.addGoal(7, new RandomLookAroundGoal(this));
    }

    // ------------------------------------------------------------------ mercenary orders

    public Order getOrder() {
        return order;
    }

    public UUID getOwnerId() {
        return ownerId;
    }

    public Vec3 getAnchor() {
        return anchor;
    }

    public Vec3 getSlot() {
        return slot;
    }

    /** Direction the bot looks in while it holds its slot (all bots of a formation share it). */
    public float getSlotYaw() {
        return slotYaw;
    }

    public int getFormIndex() {
        return formIndex;
    }

    public int getFormCount() {
        return formCount;
    }

    public double getFormSpacing() {
        return formSpacing;
    }

    public boolean isOwnCart(MinecartTNT cart) {
        for (PlacedCart placed : placedCarts) {
            if (placed.cart() == cart) {
                return true;
            }
        }
        return false;
    }

    /** The player who gave the last order (null if offline / in another dimension). */
    public Player getCommander() {
        return commanderId == null ? null : this.level().getPlayerByUUID(commanderId);
    }

    public void orderFollow(Player commander, int index, int count, double spacing) {
        this.order = Order.FOLLOW;
        this.commanderId = commander.getUUID();
        this.slot = null;
        this.formIndex = index;
        this.formCount = Math.max(1, count);
        this.formSpacing = spacing;
    }

    public void orderWander() {
        this.order = Order.WANDER;
        this.anchor = this.position();
        this.slot = null;
    }

    public void orderStop(Player commander, Vec3 slot, float facingYaw) {
        this.order = Order.STOP;
        this.commanderId = commander.getUUID();
        this.slot = slot;
        this.slotYaw = facingYaw;
        this.setTarget(null);
    }

    /** Centre of the area a bot with an order may fight in (null = no limit). */
    private Vec3 leashCenter() {
        return switch (order) {
            case FOLLOW -> {
                Player commander = getCommander();
                yield commander == null ? null : commander.position();
            }
            case STOP -> slot != null ? slot : this.position();
            case WANDER -> anchor;
            case IDLE -> null;
        };
    }

    private boolean outsideLeash(LivingEntity target) {
        Vec3 center = leashCenter();
        return center != null && target.distanceToSqr(center) > 24.0D * 24.0D;
    }

    // ------------------------------------------------------------------ skin / name

    public String getSkinName() {
        return this.getEntityData().get(DATA_SKIN);
    }

    public void setSkinName(String skin) {
        this.getEntityData().set(DATA_SKIN, skin == null || skin.isBlank() ? "black" : skin);
    }

    public void setNick(String nick) {
        this.nick = nick == null ? "" : nick.trim();
        refreshLabel();
    }

    /** Random nickname like HBIFD685: 4-5 capital letters followed by 2-3 digits, at most 8 characters. */
    public static String randomNick(RandomSource random) {
        StringBuilder sb = new StringBuilder();
        int letters = 4 + random.nextInt(2);
        int digits = 2 + random.nextInt(2);
        for (int i = 0; i < letters; i++) {
            sb.append(NICK_LETTERS.charAt(random.nextInt(NICK_LETTERS.length())));
        }
        for (int i = 0; i < digits; i++) {
            sb.append(NICK_DIGITS.charAt(random.nextInt(NICK_DIGITS.length())));
        }
        return sb.toString();
    }

    public void refreshLabel() {
        String base = nick.isEmpty() ? "PvP 봇 · " + difficulty.id : nick;
        String text = team.isEmpty() ? base : "[" + team + "] " + base;
        this.setCustomName(Component.literal(text));
        this.setCustomNameVisible(true);
    }

    // ------------------------------------------------------------------ teams (vanilla scoreboard teams)

    public String getTeamName() {
        return this.team;
    }

    public void joinTeam(String name) {
        Scoreboard sb = this.level().getScoreboard();
        PlayerTeam pt = sb.getPlayerTeam(name);
        if (pt == null) {
            pt = sb.addPlayerTeam(name);
            pt.setAllowFriendlyFire(false);
        }
        sb.addPlayerToTeam(this.getScoreboardName(), pt);
        this.team = name;
        refreshLabel();
    }

    public void leaveTeam() {
        Scoreboard sb = this.level().getScoreboard();
        PlayerTeam current = sb.getPlayersTeam(this.getScoreboardName());
        if (current != null) {
            sb.removePlayerFromTeam(this.getScoreboardName(), current);
        }
        this.team = "";
        refreshLabel();
    }

    /** Called after someone changed the bot's team with /team or /pvpbot team. */
    public void syncTeamFromScoreboard() {
        String current = this.getTeam() != null ? this.getTeam().getName() : "";
        if (!current.equals(this.team)) {
            this.team = current;
            refreshLabel();
        }
    }

    /** Scoreboard membership of non-player entities is wiped when they unload, so put the bot back. */
    private void restoreTeam() {
        if (team.isEmpty() || this.getTeam() != null) {
            return;
        }
        Scoreboard sb = this.level().getScoreboard();
        PlayerTeam pt = sb.getPlayerTeam(team);
        if (pt != null) {
            sb.addPlayerToTeam(this.getScoreboardName(), pt);
        } else {
            team = "";
            refreshLabel();
        }
    }

    // ------------------------------------------------------------------ targeting

    public boolean isAllyOf(net.minecraft.world.entity.Entity e) {
        if (e == this) {
            return true;
        }
        if (e instanceof BotEntity other && mode != BotMode.TEAM && mode == other.mode
                && Objects.equals(ownerId, other.ownerId)) {
            return true;
        }
        return this.isAlliedTo(e);
    }

    public boolean isValidTarget(LivingEntity e) {
        if (e == this || !e.isAlive() || isAllyOf(e)) {
            return false;
        }
        if (e instanceof Player player) {
            if (player.isCreative() || player.isSpectator()) {
                return false;
            }
            return mode != BotMode.OWNER || player.getUUID().equals(ownerId);
        }
        if (e instanceof BotEntity) {
            return mode == BotMode.TEAM; // team bots may fight any bot that is not on their team
        }
        // Team bots fight anything their team picked a fight with (mobs, animals, ...), except armor stands.
        return mode == BotMode.TEAM && !(e instanceof ArmorStand);
    }

    private boolean isAutoHostile(LivingEntity e) {
        if (!isValidTarget(e)) {
            return false;
        }
        return switch (mode) {
            case OWNER -> true; // isValidTarget already limits this to the owner
            case ALL -> e instanceof Player;
            case TEAM -> e.getTeam() != null; // members of other teams (team mates are filtered out already)
        };
    }

    @Override
    protected void customServerAiStep() {
        super.customServerAiStep();
        if (!teamRestored) {
            teamRestored = true;
            restoreTeam();
        }
        if (this.tickCount % 20 == 0) {
            syncTeamFromScoreboard();
        }
        if ((this.tickCount + this.getId()) % 8 == 0) {
            retarget();
        }
        tickTotem();
        tickWebs();
        tickCarts();
        tickWaterEscape();
        tickElytraCleanup();
    }

    private void retarget() {
        LivingEntity current = this.getTarget();
        if (current != null && (!isValidTarget(current) || this.distanceToSqr(current) > 48.0D * 48.0D
                || outsideLeash(current))) {
            this.setTarget(null);
            current = null;
        }

        if (order == Order.STOP) {
            // holding position: only defend against whoever is hitting us
            LivingEntity attacker = this.getLastHurtByMob();
            if (current == null && attacker != null && this.tickCount - this.getLastHurtByMobTimestamp() < 100
                    && isValidTarget(attacker) && !outsideLeash(attacker)) {
                this.setTarget(attacker);
            }
            return;
        }

        if (mode != BotMode.OWNER) {
            LivingEntity assist = findAssistTarget();
            if (assist != null && assist != current && !outsideLeash(assist)) {
                if (current == null || (this.tickCount - lastSwitchTick > 40
                        && this.distanceToSqr(assist) < this.distanceToSqr(current))) {
                    this.setTarget(assist);
                    lastSwitchTick = this.tickCount;
                    return;
                }
            }
        }
        if (current != null) {
            return;
        }

        LivingEntity best = null;
        double bestDist = Double.MAX_VALUE;
        for (LivingEntity e : this.level().getEntitiesOfClass(LivingEntity.class,
                this.getBoundingBox().inflate(32.0D), e -> isAutoHostile(e) && !outsideLeash(e))) {
            double d = this.distanceToSqr(e);
            if (d < bestDist) {
                bestDist = d;
                best = e;
            }
        }
        if (best != null) {
            this.setTarget(best);
            lastSwitchTick = this.tickCount;
        }
    }

    /** Whoever hit me, whoever a team mate hit, and whoever hit a team mate. */
    private LivingEntity findAssistTarget() {
        LivingEntity attacker = this.getLastHurtByMob();
        if (attacker != null && this.tickCount - this.getLastHurtByMobTimestamp() < 100 && isValidTarget(attacker)) {
            return attacker;
        }
        if (this.getTeam() == null) {
            return null;
        }

        List<LivingEntity> near = this.level().getEntitiesOfClass(LivingEntity.class,
                this.getBoundingBox().inflate(32.0D),
                e -> e != this);
        LivingEntity best = null;
        double bestDist = Double.MAX_VALUE;
        for (LivingEntity e : near) {
            LivingEntity candidate = null;
            LivingEntity hitBy = e.getLastHurtByMob();
            boolean recent = hitBy != null && e.tickCount - e.getLastHurtByMobTimestamp() < 100;
            if (isAllyOf(e)) {
                // a team mate was attacked -> go after the attacker
                if (recent && isValidTarget(hitBy)) {
                    candidate = hitBy;
                }
            } else if (isValidTarget(e)) {
                // a team mate attacked this one -> help
                if (recent && isAllyOf(hitBy)) {
                    candidate = e;
                }
            }
            if (candidate != null) {
                double d = this.distanceToSqr(candidate);
                if (d < bestDist) {
                    bestDist = d;
                    best = candidate;
                }
            }
        }
        return best;
    }

    // ------------------------------------------------------------------ setup

    public void configure(BotMode mode, UUID owner, String teamName, BotDifficulty difficulty, BotKit kit,
                          String nick) {
        this.mode = mode;
        this.ownerId = owner;
        this.nick = nick == null || nick.isBlank() ? randomNick(this.getRandom()) : nick.trim();
        applyDifficulty(difficulty);
        equip(kit);
        if (mode == BotMode.TEAM && teamName != null && !teamName.isEmpty()) {
            joinTeam(teamName);
        } else {
            this.team = "";
        }
        this.teamRestored = true;
        refreshLabel();
        this.setHealth(this.getMaxHealth());
    }

    public void changeKit(BotKit kit) {
        equip(kit);
    }

    private void applyDifficulty(BotDifficulty difficulty) {
        this.difficulty = difficulty;
        AttributeInstance speed = this.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) {
            speed.setBaseValue(BASE_SPEED * difficulty.speedScale);
        }
    }

    private void equip(BotKit kit) {
        this.kit = kit;
        this.busyTicks = 0;
        this.pendingEffects = null;
        this.totemEquipped = false;

        for (EquipmentSlot slot : SLOTS) {
            this.setItemSlot(slot, ItemStack.EMPTY);
        }

        this.swordStack = stackOf(kit.sword());
        this.axeStack = stackOf(kit.axe());
        this.maceStack = stackOf(kit.mace());
        this.weapon = bowMode ? Weapon.BOW : Weapon.SWORD;
        this.shieldKit = kit.hasShield();
        this.gapples = kit.gapples;
        this.healPotions = kit.healPotions;
        this.pearls = kit.pearls;
        this.pendingBuffs = kit.buffs;
        this.totems = kit.totems;
        this.webs = kit.cobwebs;
        this.windCharges = kit.windCharges;
        this.waterBuckets = kit.waterBuckets;
        this.rockets = kit.rockets;
        this.tntCarts = kit.tntCarts;
        this.elytraWorn = false;
        this.flightScripted = false;
        this.stuckTicks = 0;
        this.waterCooldown = 0;

        ItemStack main = currentWeaponStack();
        if (!main.isEmpty()) {
            this.setItemSlot(EquipmentSlot.MAINHAND, main);
        }
        if (kit.helmet() != null) {
            this.setItemSlot(EquipmentSlot.HEAD, new ItemStack(kit.helmet()));
            this.setItemSlot(EquipmentSlot.CHEST, new ItemStack(kit.chestplate()));
            this.setItemSlot(EquipmentSlot.LEGS, new ItemStack(kit.leggings()));
            this.setItemSlot(EquipmentSlot.FEET, new ItemStack(kit.boots()));
        }
        if (shieldKit) {
            this.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        }

        // Bots never drop their gear.
        for (EquipmentSlot slot : SLOTS) {
            this.setDropChance(slot, 0.0F);
        }
    }

    private static ItemStack stackOf(Item item) {
        return item == null ? ItemStack.EMPTY : new ItemStack(item);
    }

    // ------------------------------------------------------------------ accessors

    public BotDifficulty getBotDifficulty() {
        return difficulty;
    }

    public BotMode getBotMode() {
        return mode;
    }

    public BotKit getBotKit() {
        return kit;
    }

    public int getGapples() {
        return gapples;
    }

    public int getHealPotions() {
        return healPotions;
    }

    public int getPearls() {
        return pearls;
    }

    public int getTotems() {
        return totems;
    }

    public int getWebs() {
        return webs;
    }

    public int getWindCharges() {
        return windCharges;
    }

    public int getWaterBuckets() {
        return waterBuckets;
    }

    public Weapon getWeapon() {
        return weapon;
    }

    public boolean hasAxe() {
        return !axeStack.isEmpty();
    }

    /** A bot's shield stops working for a while (the axe hit of a stun). */
    public void disableShield(int ticks) {
        this.lowerShield();
        this.shieldDisabledUntil = this.tickCount + ticks;
    }

    /** Axe hit on a blocking target: its shield is disabled for 5 seconds (like a player's axe does). */
    public void stunShield(LivingEntity target) {
        if (target instanceof Player player) {
            if (player.isBlocking()) {
                player.getCooldowns().addCooldown(Items.SHIELD, 100);
                player.stopUsingItem();
                this.level().broadcastEntityEvent(player, (byte) 30);
            }
        } else if (target instanceof BotEntity other) {
            other.disableShield(100);
        }
    }

    public boolean hasMace() {
        return !maceStack.isEmpty();
    }

    public boolean hasPendingBuffs() {
        return pendingBuffs != 0;
    }

    public boolean isBusy() {
        return busyTicks > 0;
    }

    /**
     * Moves the bot like a player pressing W/A/S/D. Directions that lead into a wall or off a ledge/into lava are
     * replaced by a safe one. Returns false when the requested direction was not safe.
     */
    public boolean strafe(float forward, float right, double speed) {
        boolean ok = true;
        if (!isStepSafe(forward, right)) {
            ok = false;
            if (right != 0.0F && isStepSafe(forward, -right)) {
                right = -right;
            } else if (isStepSafe(forward, 0.0F)) {
                right = 0.0F;
            } else if (isStepSafe(0.0F, right)) {
                forward = 0.0F;
            } else {
                forward = 0.0F;
                right = 0.0F;
            }
        }
        this.botMove.strafeAt(forward, right, speed);
        return ok;
    }

    public boolean isStepSafe(float forward, float right) {
        if (forward == 0.0F && right == 0.0F) {
            return true;
        }
        float yaw = this.getYRot() * Mth.DEG_TO_RAD;
        double sin = Mth.sin(yaw);
        double cos = Mth.cos(yaw);
        double dx = right * cos - forward * sin;
        double dz = forward * cos + right * sin;
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 1.0E-4D) {
            return true;
        }
        dx /= len;
        dz /= len;

        Level lvl = this.level();
        BlockPos feet = BlockPos.containing(this.getX() + dx, this.getY() + 0.1D, this.getZ() + dz);
        if (isSolid(lvl, feet) && isSolid(lvl, feet.above())) {
            return false; // wall
        }
        for (int i = 1; i <= 3; i++) {
            BlockPos below = feet.below(i);
            BlockState state = lvl.getBlockState(below);
            if (state.getFluidState().is(FluidTags.LAVA)) {
                return false;
            }
            if (!state.getCollisionShape(lvl, below).isEmpty() || !state.getFluidState().isEmpty()) {
                return true;
            }
        }
        return false; // a hole deeper than 3 blocks
    }

    private static boolean isSolid(Level lvl, BlockPos pos) {
        return !lvl.getBlockState(pos).getCollisionShape(lvl, pos).isEmpty();
    }

    /** True if the bot has {@code blocks} free blocks above its head (needed for the wind burst). */
    public boolean hasHeadroom(int blocks) {
        if (this.getY() + blocks >= this.level().getMaxBuildHeight() - 2) {
            return false;
        }
        for (int i = 2; i <= blocks; i++) {
            BlockPos pos = this.blockPosition().above(i);
            if (isSolid(this.level(), pos)) {
                return false;
            }
        }
        return true;
    }

    /** Ticks between attacks for the weapon currently held (like a player's attack cooldown). */
    public int getAttackDelayTicks() {
        double speed = Math.max(this.getAttributeValue(Attributes.ATTACK_SPEED), 0.5D);
        return (int) Math.ceil(20.0D / speed);
    }

    // ------------------------------------------------------------------ shield

    public boolean hasShield() {
        return shieldKit && this.getOffhandItem().is(Items.SHIELD);
    }

    public void raiseShield() {
        if (isBusy() || this.isUsingItem() || !hasShield() || this.tickCount < shieldDisabledUntil) {
            return;
        }
        this.startUsingItem(InteractionHand.OFF_HAND);
    }

    public void lowerShield() {
        if (!isBusy() && this.isUsingItem() && this.getUsedItemHand() == InteractionHand.OFF_HAND) {
            this.stopUsingItem();
        }
    }

    // ------------------------------------------------------------------ totem

    /**
     * Keeps a totem in the off hand when it matters. Vanilla itself consumes the totem and saves the bot from
     * dying; here we only move the totem into the off hand (and the shield back afterwards).
     */
    private void tickTotem() {
        if (totemEquipped && !this.getOffhandItem().is(Items.TOTEM_OF_UNDYING)) {
            totemEquipped = false; // it just popped
            if (totems > 0) {
                totems--;
            }
        }

        float hp = this.getHealth() / this.getMaxHealth();
        boolean want = totems > 0 && (!shieldKit
                || hp <= difficulty.totemHp
                || (totemEquipped && hp < 0.85F));

        if (want && !totemEquipped) {
            if (this.isUsingItem() && this.getUsedItemHand() == InteractionHand.OFF_HAND) {
                this.stopUsingItem();
            }
            this.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
            totemEquipped = true;
        } else if (!want && totemEquipped) {
            this.setItemSlot(EquipmentSlot.OFFHAND, shieldKit ? new ItemStack(Items.SHIELD) : ItemStack.EMPTY);
            totemEquipped = false;
        } else if (!totemEquipped && shieldKit && this.getOffhandItem().isEmpty()) {
            this.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD)); // after the last totem popped
        }
    }

    // ------------------------------------------------------------------ weapon swap

    /** Swap between sword, axe (breaks shields) and mace. Returns true if the held item changed. */
    public boolean selectWeapon(Weapon wanted) {
        if (isBusy() || wanted == this.weapon || weaponStack(wanted).isEmpty()) {
            return false;
        }
        this.weapon = wanted;
        this.setItemSlot(EquipmentSlot.MAINHAND, weaponStack(wanted));
        return true;
    }

    // ------------------------------------------------------------------ bow mode

    public boolean isBowMode() {
        return bowMode;
    }

    /** Bow mode: the bot holds a bow instead of its sword/mace and shoots from a distance. */
    public void setBowMode(boolean on) {
        this.bowMode = on;
        if (!isBusy()) {
            cancelDraw();
            this.lowerShield();
            selectWeapon(on ? Weapon.BOW : Weapon.SWORD);
        }
    }

    public void cancelDraw() {
        if (!isBusy() && this.isUsingItem() && this.getUsedItemHand() == InteractionHand.MAIN_HAND) {
            this.stopUsingItem();
        }
    }

    /** Fires a full-draw arrow (like a player: speed 3.0, crit) with a lead on moving targets. */
    public void shootArrowAt(LivingEntity target, float inaccuracy) {
        shootArrowAt(target, inaccuracy, false);
    }

    /** Same, at any entity; flaming arrows (crossbow) set off TNT minecarts. */
    public void shootArrowAt(Entity target, float inaccuracy, boolean flaming) {
        Arrow arrow = new Arrow(EntityType.ARROW, this.level());
        arrow.setOwner(this);
        arrow.setPos(this.getX(), this.getEyeY() - 0.1D, this.getZ());

        double dxFlat = target.getX() - this.getX();
        double dzFlat = target.getZ() - this.getZ();
        double flight = Math.max(Math.sqrt(dxFlat * dxFlat + dzFlat * dzFlat) / 3.0D, 1.0D) * 1.05D;
        double tx = target.getX() + (target.getX() - target.xo) * flight;
        double tz = target.getZ() + (target.getZ() - target.zo) * flight;
        double ty = target.getY(0.5D);

        double dx = tx - arrow.getX();
        double dy = ty - arrow.getY();
        double dz = tz - arrow.getZ();
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        arrow.shoot(dx, dy + horizontal * horizontal / 360.0D, dz, flaming ? 3.15F : 3.0F, inaccuracy);
        arrow.setBaseDamage(2.0D);
        arrow.setCritArrow(true);
        if (flaming) {
            arrow.setRemainingFireTicks(100);
        }
        arrow.pickup = AbstractArrow.Pickup.DISALLOWED;
        this.level().addFreshEntity(arrow);
        this.level().playSound(null, this.blockPosition(), SoundEvents.ARROW_SHOOT, SoundSource.HOSTILE,
                1.0F, 1.0F / (this.getRandom().nextFloat() * 0.4F + 0.8F));
    }

    /** True if a team mate stands (almost) on the line between the bot and the target. */
    public boolean isAllyInLine(LivingEntity target) {
        Vec3 from = this.getEyePosition();
        Vec3 to = target.getEyePosition();
        Vec3 line = to.subtract(from);
        double lengthSq = line.lengthSqr();
        if (lengthSq < 1.0D) {
            return false;
        }
        AABB box = new AABB(from, to).inflate(1.5D);
        for (LivingEntity other : this.level().getEntitiesOfClass(LivingEntity.class, box,
                c -> c != this && c != target && isAllyOf(c))) {
            Vec3 center = other.position().add(0.0D, other.getBbHeight() * 0.5D, 0.0D);
            double t = center.subtract(from).dot(line) / lengthSq;
            if (t <= 0.0D || t >= 1.0D) {
                continue;
            }
            Vec3 closest = from.add(line.scale(t));
            if (center.distanceTo(closest) < 1.0D) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ cart PvP

    public int getCarts() {
        return tntCarts;
    }

    public boolean canPlaceCartAt(BlockPos pos) {
        Level lvl = this.level();
        return lvl.getBlockState(pos).isAir() && lvl.getFluidState(pos).isEmpty()
                && isSolid(lvl, pos.below()) && !pos.equals(this.blockPosition());
    }

    /** Lays a rail and sets a real TNT minecart on it. Returns null if the spot does not work. */
    public MinecartTNT placeCart(BlockPos pos) {
        if (tntCarts <= 0 || !canPlaceCartAt(pos)) {
            return null;
        }
        Level lvl = this.level();
        lvl.setBlock(pos, Blocks.RAIL.defaultBlockState(), 3);
        MinecartTNT cart = new MinecartTNT(EntityType.TNT_MINECART, lvl);
        cart.setPos(pos.getX() + 0.5D, pos.getY() + 0.0625D, pos.getZ() + 0.5D);
        lvl.addFreshEntity(cart);
        tntCarts--;
        placedCarts.add(new PlacedCart(cart, pos.immutable(), lvl.getGameTime() + 600L));
        this.swing(InteractionHand.MAIN_HAND);
        return cart;
    }

    public boolean canPlaceFireAt(BlockPos pos) {
        Level lvl = this.level();
        return lvl.getBlockState(pos).isAir() && lvl.getFluidState(pos).isEmpty() && isSolid(lvl, pos.below());
    }

    /**
     * Flint and steel: lights a fire on the ground right next to the bot, on the side of the cart. The crossbow
     * arrow flies through this fire and becomes a flaming arrow, which is what sets off a TNT minecart.
     */
    public boolean lightFireToward(Entity target) {
        double dx = target.getX() - this.getX();
        double dz = target.getZ() - this.getZ();
        int sx = (int) Math.signum(dx);
        int sz = (int) Math.signum(dz);
        BlockPos base = this.blockPosition();
        BlockPos[] options = Math.abs(dx) >= Math.abs(dz)
                ? new BlockPos[] {base.offset(sx, 0, 0), base.offset(0, 0, sz), base.offset(-sx, 0, 0), base.offset(0, 0, -sz)}
                : new BlockPos[] {base.offset(0, 0, sz), base.offset(sx, 0, 0), base.offset(0, 0, -sz), base.offset(-sx, 0, 0)};
        for (BlockPos pos : options) {
            if (!pos.equals(base) && canPlaceFireAt(pos)) {
                this.level().setBlock(pos, Blocks.FIRE.defaultBlockState(), 3);
                this.firePos = pos.immutable();
                this.fireExpires = this.level().getGameTime() + 200L;
                this.swing(InteractionHand.MAIN_HAND);
                return true;
            }
        }
        return false;
    }

    public boolean isFireLit() {
        return firePos != null && this.level().getBlockState(firePos).is(Blocks.FIRE);
    }

    public void extinguishFire() {
        if (firePos != null) {
            if (this.level().getBlockState(firePos).is(Blocks.FIRE)) {
                this.level().removeBlock(firePos, false);
            }
            firePos = null;
        }
    }

    /** Leftover carts and rails disappear after 30 seconds (or when the cart has exploded). */
    private void tickCarts() {
        if (this.tickCount % 10 != 0) {
            return;
        }
        long now = this.level().getGameTime();
        if (firePos != null && now >= fireExpires) {
            extinguishFire();
        }
        if (placedCarts.isEmpty()) {
            return;
        }
        Iterator<PlacedCart> it = placedCarts.iterator();
        while (it.hasNext()) {
            PlacedCart placed = it.next();
            boolean gone = !placed.cart().isAlive();
            if (gone || now >= placed.expiresAt()) {
                if (!gone) {
                    placed.cart().discard();
                }
                removeRail(placed.rail());
                it.remove();
            }
        }
    }

    private void removeRail(BlockPos pos) {
        if (this.level().getBlockState(pos).is(Blocks.RAIL)) {
            this.level().removeBlock(pos, false);
        }
    }

    // ------------------------------------------------------------------ elytra combo helpers

    public boolean hasElytraGear() {
        return kit.rockets > 0 && rockets >= 3;
    }

    public int getRockets() {
        return rockets;
    }

    /** While true the bot aims itself with {@link #aim} (the vanilla look control would reset the pitch). */
    public void setFlightScripted(boolean scripted) {
        this.flightScripted = scripted;
    }

    public boolean isFlightControlled() {
        return flightScripted || elytraWorn;
    }

    public void aim(float yaw, float pitch) {
        this.setYRot(yaw);
        this.setYBodyRot(yaw);
        this.setYHeadRot(yaw);
        this.setXRot(pitch);
    }

    /** Elytra on the chest slot (the chestplate comes back with {@link #wearArmorAgain}). */
    public void wearElytra() {
        this.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.ELYTRA));
        this.elytraWorn = true;
    }

    public void wearArmorAgain() {
        if (kit.chestplate() != null) {
            this.setItemSlot(EquipmentSlot.CHEST, new ItemStack(kit.chestplate()));
        } else {
            this.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
        }
        this.elytraWorn = false;
        this.setGliding(false);
    }

    /** Starts / stops gliding (the elytra only works while the bot is in the air). */
    public void setGliding(boolean on) {
        this.setSharedFlag(7, on);
    }

    /** Fires a firework rocket that boosts the bot in the direction it looks while it glides. */
    public boolean fireRocket() {
        if (rockets <= 0) {
            return false;
        }
        rockets--;
        FireworkRocketEntity rocket = new FireworkRocketEntity(this.level(), new ItemStack(Items.FIREWORK_ROCKET), this);
        this.level().addFreshEntity(rocket);
        return true;
    }

    /**
     * Elytra still on while no combo is steering (target died, combo aborted): glide down, land, and put the
     * chestplate back on, so the bot never falls from the sky without wings.
     */
    private void tickElytraCleanup() {
        if (!elytraWorn || flightScripted) {
            return;
        }
        if (this.onGround() || this.isInWater()) {
            wearArmorAgain();
            return;
        }
        this.setGliding(true);
        this.setXRot(30.0F);
    }

    /** Steers the horizontal speed of a falling bot towards the target (used for the final drop of the combos). */
    public void homeToward(LivingEntity target, double maxHorizontal) {
        double dx = target.getX() - this.getX();
        double dz = target.getZ() - this.getZ();
        double len = Math.sqrt(dx * dx + dz * dz);
        Vec3 mv = this.getDeltaMovement();
        if (len < 0.3D) {
            this.setDeltaMovement(mv.x * 0.5D, mv.y, mv.z * 0.5D);
            return;
        }
        double speed = Math.min(maxHorizontal, len * 0.3D);
        this.setDeltaMovement(dx / len * speed, mv.y, dz / len * speed);
    }

    /** Number of blocks between the bot and the ground (or water) below it. */
    public int heightAboveGround() {
        BlockPos pos = this.blockPosition();
        Level lvl = this.level();
        for (int i = 0; i <= 16; i++) {
            BlockPos below = pos.below(i);
            BlockState state = lvl.getBlockState(below);
            if (!state.getCollisionShape(lvl, below).isEmpty() || !state.getFluidState().isEmpty()) {
                return i;
            }
        }
        return 99;
    }

    /** Water bucket "MLG": pours water on the landing spot so the fall does not hurt; the bucket is picked up later. */
    public boolean landingSave() {
        if (waterBuckets <= 0 || waterPos != null || this.level().dimensionType().ultraWarm()) {
            return false;
        }
        Level lvl = this.level();
        BlockPos pos = this.blockPosition();
        for (int i = 0; i <= 6; i++) {
            BlockPos ground = pos.below(i);
            BlockState state = lvl.getBlockState(ground);
            if (state.getFluidState().is(FluidTags.LAVA)) {
                return false;
            }
            if (!state.getFluidState().isEmpty()) {
                this.fallDistance = 0.0F; // already water
                return true;
            }
            if (!state.getCollisionShape(lvl, ground).isEmpty()) {
                BlockPos cell = ground.above();
                if (!lvl.getBlockState(cell).isAir()) {
                    return false;
                }
                lvl.setBlock(cell, Blocks.WATER.defaultBlockState(), 3);
                waterPos = cell.immutable();
                waterTicks = 30;
                waterBuckets--;
                this.fallDistance = 0.0F;
                this.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.WATER_BUCKET));
                this.swing(InteractionHand.MAIN_HAND);
                if (lvl instanceof ServerLevel server) {
                    server.sendParticles(ParticleTypes.SPLASH, this.getX(), this.getY(), this.getZ(),
                            20, 0.4D, 0.2D, 0.4D, 0.1D);
                }
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ pearl catch helpers

    /** Throws the ender pearl of a pearl catch (a real pearl) towards the target. */
    public ThrownEnderpearl throwCatchPearl(LivingEntity target) {
        if (pearls <= 0) {
            return null;
        }
        pearls--;
        ThrownEnderpearl pearl = new ThrownEnderpearl(this.level(), this);
        double dx = target.getX() - this.getX();
        double dz = target.getZ() - this.getZ();
        double dy = target.getEyeY() - pearl.getY();
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        pearl.shoot(dx, dy + horizontal * 0.2D, dz, 1.3F, 0.0F);
        this.level().addFreshEntity(pearl);
        this.swing(InteractionHand.MAIN_HAND);
        return pearl;
    }

    /** A wind charge (simulated) hits the pearl in the air and throws it up. */
    public void windChargeHit(Entity pearl) {
        if (windCharges > 0) {
            windCharges--;
        }
        Vec3 mv = pearl.getDeltaMovement();
        pearl.setDeltaMovement(mv.x * 0.5D, 2.0D, mv.z * 0.5D);
        if (this.level() instanceof ServerLevel server) {
            server.sendParticles(ParticleTypes.CLOUD, pearl.getX(), pearl.getY(), pearl.getZ(),
                    20, 0.3D, 0.3D, 0.3D, 0.1D);
            server.sendParticles(ParticleTypes.POOF, pearl.getX(), pearl.getY(), pearl.getZ(),
                    8, 0.2D, 0.2D, 0.2D, 0.05D);
        }
        this.level().playSound(null, pearl.blockPosition(), SoundEvents.PLAYER_ATTACK_KNOCKBACK,
                SoundSource.HOSTILE, 1.0F, 1.4F);
    }

    /** The "catch": teleport onto the pearl high in the air (like a pearl, this costs 5 health). */
    public void catchPearl(Entity pearl) {
        this.moveTo(pearl.getX(), pearl.getY(), pearl.getZ(), this.getYRot(), 0.0F);
        pearl.discard();
        this.setDeltaMovement(0.0D, 0.0D, 0.0D);
        this.fallDistance = 0.0F;
        this.getNavigation().stop();
        if (this.level() instanceof ServerLevel server) {
            server.sendParticles(ParticleTypes.PORTAL, this.getX(), this.getY() + 1.0D, this.getZ(),
                    30, 0.4D, 0.8D, 0.4D, 0.3D);
        }
        this.level().playSound(null, this.blockPosition(), SoundEvents.ENDERMAN_TELEPORT,
                SoundSource.HOSTILE, 1.0F, 1.0F);
        this.hurt(this.damageSources().fall(), 5.0F);
    }

    // ------------------------------------------------------------------ safe teleport

    private boolean canStandAt(BlockPos feet) {
        Level lvl = this.level();
        BlockPos below = feet.below();
        BlockState ground = lvl.getBlockState(below);
        if (ground.getCollisionShape(lvl, below).isEmpty() || ground.getFluidState().is(FluidTags.LAVA)) {
            return false;
        }
        return !isSolid(lvl, feet) && !isSolid(lvl, feet.above()) && lvl.getFluidState(feet).isEmpty();
    }

    /** Teleports onto solid ground near the given spot. Returns false (and does nothing) if there is none. */
    public boolean tryTeleport(double x, double y, double z) {
        BlockPos base = BlockPos.containing(x, y, z);
        double ox = this.getX();
        double oy = this.getY();
        double oz = this.getZ();
        for (int dy : new int[] {0, -1, -2, 1}) {
            BlockPos feet = base.offset(0, dy, 0);
            if (!canStandAt(feet)) {
                continue;
            }
            this.moveTo(feet.getX() + 0.5D, feet.getY(), feet.getZ() + 0.5D, this.getYRot(), 0.0F);
            if (this.level().noCollision(this)) {
                this.setDeltaMovement(0.0D, 0.0D, 0.0D);
                this.fallDistance = 0.0F;
                return true;
            }
            this.moveTo(ox, oy, oz, this.getYRot(), 0.0F);
        }
        return false;
    }

    private ItemStack weaponStack(Weapon w) {
        return switch (w) {
            case SWORD -> swordStack;
            case AXE -> axeStack;
            case MACE -> maceStack;
            case BOW -> bowStack;
            case CROSSBOW -> crossbowStack;
            case FLINT -> flintStack;
        };
    }

    private ItemStack currentWeaponStack() {
        ItemStack stack = weaponStack(weapon);
        if (stack.isEmpty()) {
            stack = !swordStack.isEmpty() ? swordStack : maceStack;
        }
        return stack;
    }

    // ------------------------------------------------------------------ eating / drinking / throwing

    public void startEating() {
        if (gapples <= 0 || isBusy()) {
            return;
        }
        gapples--;
        beginUse(new ItemStack(Items.GOLDEN_APPLE), null);
    }

    public void startDrinkingBuff() {
        if (pendingBuffs == 0 || isBusy()) {
            return;
        }
        Holder<Potion> potion;
        if ((pendingBuffs & 1) != 0) {
            pendingBuffs &= ~1;
            potion = Potions.STRONG_STRENGTH;
        } else if ((pendingBuffs & 2) != 0) {
            pendingBuffs &= ~2;
            potion = Potions.STRONG_SWIFTNESS;
        } else {
            pendingBuffs &= ~4;
            potion = Potions.FIRE_RESISTANCE;
        }
        PotionContents contents = new PotionContents(potion);
        ItemStack stack = new ItemStack(Items.POTION);
        stack.set(DataComponents.POTION_CONTENTS, contents);
        beginUse(stack, contents);
    }

    private void beginUse(ItemStack visual, PotionContents effects) {
        this.stopUsingItem(); // also lowers the shield
        this.getNavigation().stop();
        this.setItemSlot(EquipmentSlot.MAINHAND, visual);
        this.startUsingItem(InteractionHand.MAIN_HAND);
        this.busyTicks = 60; // safety timeout
        this.pendingEffects = effects;
    }

    private void tickConsumable() {
        if (busyTicks <= 0) {
            return;
        }
        busyTicks--;
        if (busyTicks == 0 || !this.isUsingItem()) {
            finishUse();
        }
    }

    private void finishUse() {
        this.busyTicks = 0;
        if (pendingEffects != null) {
            for (MobEffectInstance effect : pendingEffects.getAllEffects()) {
                this.addEffect(new MobEffectInstance(effect));
            }
            pendingEffects = null;
        }
        if (this.isUsingItem()) {
            this.stopUsingItem();
        }
        this.setItemSlot(EquipmentSlot.MAINHAND, currentWeaponStack());
    }

    /** Throws a splash potion of healing at the bot's own feet. */
    public void throwHealingPotion() {
        if (healPotions <= 0) {
            return;
        }
        healPotions--;
        ItemStack stack = new ItemStack(Items.SPLASH_POTION);
        stack.set(DataComponents.POTION_CONTENTS, new PotionContents(Potions.STRONG_HEALING));
        ThrownPotion potion = new ThrownPotion(this.level(), this);
        potion.setItem(stack);
        potion.shoot(0.0D, -1.0D, 0.0D, 0.5F, 0.0F);
        this.level().addFreshEntity(potion);
    }

    /** Throws an ender pearl towards the target to close a big gap. */
    public void throwPearlAt(LivingEntity target) {
        if (pearls <= 0) {
            return;
        }
        pearls--;
        ThrownEnderpearl pearl = new ThrownEnderpearl(this.level(), this);
        double dx = target.getX() - this.getX();
        double dz = target.getZ() - this.getZ();
        double dy = target.getEyeY() - pearl.getY();
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        pearl.shoot(dx, dy + horizontal * 0.2D, dz, 1.6F, 1.0F);
        this.level().addFreshEntity(pearl);
        this.swing(InteractionHand.MAIN_HAND);
    }

    // ------------------------------------------------------------------ cobwebs

    /** Places a cobweb in an empty block (the web disappears again after 10 seconds). */
    public boolean placeWebAt(BlockPos pos) {
        if (webs <= 0 || !this.level().getBlockState(pos).isAir()) {
            return false;
        }
        this.level().setBlock(pos, Blocks.COBWEB.defaultBlockState(), 3);
        webs--;
        placedWebs.add(new Web(pos.immutable(), this.level().getGameTime() + 200L));
        this.swing(InteractionHand.MAIN_HAND);
        return true;
    }

    private void tickWebs() {
        if (placedWebs.isEmpty() || this.tickCount % 10 != 0) {
            return;
        }
        long now = this.level().getGameTime();
        Iterator<Web> it = placedWebs.iterator();
        while (it.hasNext()) {
            Web web = it.next();
            if (now >= web.expiresAt()) {
                removeWeb(web.pos());
                it.remove();
            }
        }
    }

    private void removeWeb(BlockPos pos) {
        if (this.level().getBlockState(pos).is(Blocks.COBWEB)) {
            this.level().removeBlock(pos, false);
        }
    }

    // ------------------------------------------------------------------ water bucket escape

    private boolean isStuckInWeb() {
        BlockPos pos = this.blockPosition();
        Level lvl = this.level();
        return lvl.getBlockState(pos).is(Blocks.COBWEB) || lvl.getBlockState(pos.above()).is(Blocks.COBWEB);
    }

    /**
     * Stuck in a cobweb: pour water at the feet (water washes cobwebs away), then pick the water up again.
     * The bucket is simulated: the bot holds a water bucket while doing it and gets it back afterwards.
     */
    private void tickWaterEscape() {
        Level lvl = this.level();

        if (waterPos != null) {
            if (--waterTicks <= 0) {
                if (lvl.getFluidState(waterPos).isSource()) {
                    lvl.setBlock(waterPos, Blocks.AIR.defaultBlockState(), 3);
                }
                waterPos = null;
                waterBuckets++;
                waterCooldown = 40;
                if (!isBusy()) {
                    this.setItemSlot(EquipmentSlot.MAINHAND, currentWeaponStack());
                }
                this.swing(InteractionHand.MAIN_HAND);
            }
            return;
        }

        if (waterCooldown > 0) {
            waterCooldown--;
        }
        if (waterBuckets <= 0 || !difficulty.useWebs || isBusy() || waterCooldown > 0) {
            stuckTicks = 0;
            return;
        }
        if (!isStuckInWeb()) {
            stuckTicks = 0;
            return;
        }
        if (++stuckTicks < 6 || lvl.dimensionType().ultraWarm()) {
            return; // short reaction time (and no water in the Nether)
        }

        BlockPos feet = this.blockPosition();
        BlockPos head = feet.above();
        if (lvl.getBlockState(head).is(Blocks.COBWEB)) {
            lvl.removeBlock(head, false);
        }
        lvl.setBlock(feet, Blocks.WATER.defaultBlockState(), 3);
        waterPos = feet.immutable();
        waterTicks = 12;
        waterBuckets--;
        stuckTicks = 0;
        this.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.WATER_BUCKET));
        this.swing(InteractionHand.MAIN_HAND);
        if (lvl instanceof ServerLevel server) {
            server.sendParticles(ParticleTypes.SPLASH, this.getX(), this.getY() + 0.5D, this.getZ(),
                    20, 0.4D, 0.4D, 0.4D, 0.1D);
        }
    }

    @Override
    public void remove(Entity.RemovalReason reason) {
        if (!this.level().isClientSide
                && (reason == Entity.RemovalReason.KILLED || reason == Entity.RemovalReason.DISCARDED)) {
            if (waterPos != null && this.level().getFluidState(waterPos).isSource()) {
                this.level().setBlock(waterPos, Blocks.AIR.defaultBlockState(), 3);
            }
            waterPos = null;
            extinguishFire();
            for (PlacedCart placed : placedCarts) {
                if (placed.cart().isAlive()) {
                    placed.cart().discard();
                }
                removeRail(placed.rail());
            }
            placedCarts.clear();
            for (Web web : placedWebs) {
                removeWeb(web.pos());
            }
            placedWebs.clear();
        }
        super.remove(reason);
    }

    // ------------------------------------------------------------------ wind burst + mace smash

    /**
     * Simulated wind charge burst under the bot's feet: launches it ~7 blocks up. (It is not a real wind charge
     * entity, but the effect on the bot is the same: it flies up, then falls on the target with the mace.)
     */
    public void windBurst(LivingEntity target) {
        if (windCharges <= 0) {
            return;
        }
        windCharges--;
        selectWeapon(Weapon.MACE);
        double dx = target.getX() - this.getX();
        double dz = target.getZ() - this.getZ();
        double len = Math.max(Math.sqrt(dx * dx + dz * dz), 1.0E-4D);
        this.getNavigation().stop();
        this.setDeltaMovement(dx / len * 0.22D, 1.15D, dz / len * 0.22D);
        this.fallDistance = 0.0F;
        if (this.level() instanceof ServerLevel server) {
            server.sendParticles(ParticleTypes.CLOUD, this.getX(), this.getY(), this.getZ(),
                    24, 0.4D, 0.1D, 0.4D, 0.08D);
            server.sendParticles(ParticleTypes.POOF, this.getX(), this.getY(), this.getZ(),
                    10, 0.3D, 0.1D, 0.3D, 0.05D);
        }
        this.level().playSound(null, this.blockPosition(), SoundEvents.PLAYER_ATTACK_KNOCKBACK,
                SoundSource.HOSTILE, 1.0F, 1.4F);
    }

    /** Pushes the bot sideways in the air so it can steer towards the target during the combo. */
    public void steerToward(LivingEntity target, double accel, double maxSpeed) {
        double dx = target.getX() - this.getX();
        double dz = target.getZ() - this.getZ();
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 0.3D) {
            return;
        }
        net.minecraft.world.phys.Vec3 mv = this.getDeltaMovement();
        double nx = mv.x + dx / len * accel;
        double nz = mv.z + dz / len * accel;
        double h = Math.sqrt(nx * nx + nz * nz);
        if (h > maxSpeed) {
            nx *= maxSpeed / h;
            nz *= maxSpeed / h;
        }
        this.setDeltaMovement(nx, mv.y, nz);
    }

    /** Mace smash with the vanilla damage formula (more fall height = more damage). */
    public boolean maceSmash(LivingEntity target) {
        float fall = this.fallDistance;
        float bonus;
        if (fall <= 1.5F) {
            bonus = 0.0F;
        } else if (fall <= 3.0F) {
            bonus = 4.0F * fall;
        } else if (fall <= 8.0F) {
            bonus = 12.0F + 2.0F * (fall - 3.0F);
        } else {
            bonus = 22.0F + (fall - 8.0F);
        }
        float base = 6.0F; // mace damage; fixed so the smash does not depend on the swap having updated the attributes

        this.swing(InteractionHand.MAIN_HAND);
        boolean hit = this.doHurtTarget(target);
        if (hit && bonus > 0.0F) {
            // second hit inside the invulnerability window only deals the difference -> total = base + bonus
            target.hurt(this.damageSources().mobAttack(this), base + bonus);
            if (this.level() instanceof ServerLevel server) {
                server.sendParticles(ParticleTypes.CLOUD, target.getX(), target.getY(0.5D), target.getZ(),
                        20, 0.4D, 0.4D, 0.4D, 0.15D);
                server.sendParticles(ParticleTypes.CRIT, target.getX(), target.getY(0.5D), target.getZ(),
                        16, 0.4D, 0.4D, 0.4D, 0.25D);
            }
            this.level().playSound(null, target.blockPosition(), SoundEvents.PLAYER_ATTACK_CRIT,
                    SoundSource.HOSTILE, 1.2F, 0.7F);
        }
        this.fallDistance = 0.0F;
        return hit;
    }

    @Override
    public void aiStep() {
        super.aiStep();
        if (!this.level().isClientSide) {
            tickConsumable();
        }
    }

    // ------------------------------------------------------------------ save / load

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putString("BotMode", mode.name());
        tag.putString("BotDifficulty", difficulty.name());
        tag.putString("BotKit", kit.name());
        tag.putString("BotTeam", team);
        tag.putString("BotNick", nick);
        tag.putString("BotSkin", getSkinName());
        tag.putInt("BotGapples", gapples);
        tag.putInt("BotHealPotions", healPotions);
        tag.putInt("BotPearls", pearls);
        tag.putInt("BotBuffs", pendingBuffs);
        tag.putInt("BotTotems", totems);
        tag.putInt("BotWebs", webs);
        tag.putInt("BotWind", windCharges);
        tag.putInt("BotBuckets", waterBuckets);
        tag.putBoolean("BotBow", bowMode);
        tag.putInt("BotRockets", rockets);
        tag.putInt("BotCarts", tntCarts);
        tag.putBoolean("BotSkinV2", true);
        tag.putString("BotOrder", order.name());
        tag.putFloat("BotSlotYaw", slotYaw);
        tag.putInt("BotFormIndex", formIndex);
        tag.putInt("BotFormCount", formCount);
        tag.putDouble("BotFormSpacing", formSpacing);
        if (commanderId != null) {
            tag.putUUID("BotCommander", commanderId);
        }
        if (anchor != null) {
            tag.putDouble("BotAnchorX", anchor.x);
            tag.putDouble("BotAnchorY", anchor.y);
            tag.putDouble("BotAnchorZ", anchor.z);
            tag.putBoolean("BotHasAnchor", true);
        }
        if (slot != null) {
            tag.putDouble("BotSlotX", slot.x);
            tag.putDouble("BotSlotY", slot.y);
            tag.putDouble("BotSlotZ", slot.z);
            tag.putBoolean("BotHasSlot", true);
        }
        if (ownerId != null) {
            tag.putUUID("BotOwner", ownerId);
        }
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        this.mode = readEnum(tag, "BotMode", BotMode.class, BotMode.OWNER);
        this.difficulty = readEnum(tag, "BotDifficulty", BotDifficulty.class, BotDifficulty.NORMAL);
        this.kit = readEnum(tag, "BotKit", BotKit.class, BotKit.IRON);
        this.team = tag.getString("BotTeam");
        this.nick = tag.getString("BotNick");
        if (tag.contains("BotSkin")) {
            String saved = tag.getString("BotSkin");
            if (!tag.getBoolean("BotSkinV2") && saved.equalsIgnoreCase("steve")) {
                saved = "black"; // the old default skin becomes the new default (black)
            }
            setSkinName(saved);
        }
        this.ownerId = tag.hasUUID("BotOwner") ? tag.getUUID("BotOwner") : null;

        this.gapples = tag.getInt("BotGapples");
        this.healPotions = tag.getInt("BotHealPotions");
        this.pearls = tag.getInt("BotPearls");
        this.pendingBuffs = tag.getInt("BotBuffs");
        this.totems = tag.getInt("BotTotems");
        this.webs = tag.getInt("BotWebs");
        this.windCharges = tag.getInt("BotWind");
        this.waterBuckets = tag.getInt("BotBuckets");
        this.rockets = tag.getInt("BotRockets");
        this.tntCarts = tag.getInt("BotCarts");
        this.order = readEnum(tag, "BotOrder", Order.class, Order.IDLE);
        this.slotYaw = tag.getFloat("BotSlotYaw");
        this.formIndex = tag.getInt("BotFormIndex");
        this.formCount = Math.max(1, tag.getInt("BotFormCount"));
        this.formSpacing = tag.contains("BotFormSpacing") ? tag.getDouble("BotFormSpacing") : Formation.SPACING;
        this.commanderId = tag.hasUUID("BotCommander") ? tag.getUUID("BotCommander") : null;
        this.anchor = tag.getBoolean("BotHasAnchor")
                ? new Vec3(tag.getDouble("BotAnchorX"), tag.getDouble("BotAnchorY"), tag.getDouble("BotAnchorZ"))
                : null;
        this.slot = tag.getBoolean("BotHasSlot")
                ? new Vec3(tag.getDouble("BotSlotX"), tag.getDouble("BotSlotY"), tag.getDouble("BotSlotZ"))
                : null;

        this.shieldKit = kit.hasShield();
        this.swordStack = stackOf(kit.sword());
        this.axeStack = stackOf(kit.axe());
        this.maceStack = stackOf(kit.mace());
        this.bowMode = tag.getBoolean("BotBow");
        this.weapon = bowMode ? Weapon.BOW : Weapon.SWORD;
        this.busyTicks = 0;
        this.pendingEffects = null;
        this.totemEquipped = this.getOffhandItem().is(Items.TOTEM_OF_UNDYING);
        if (this.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) {
            wearArmorAgain(); // saved in the middle of a combo: chestplate back on
        }
        this.teamRestored = false;

        AttributeInstance speed = this.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) {
            speed.setBaseValue(BASE_SPEED * difficulty.speedScale);
        }
        ItemStack main = currentWeaponStack();
        if (!main.isEmpty()) {
            this.setItemSlot(EquipmentSlot.MAINHAND, main);
        }
    }

    private static <E extends Enum<E>> E readEnum(CompoundTag tag, String key, Class<E> type, E fallback) {
        try {
            return Enum.valueOf(type, tag.getString(key));
        } catch (IllegalArgumentException ex) {
            return fallback;
        }
    }
}
