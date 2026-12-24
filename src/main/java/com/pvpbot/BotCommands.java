package com.pvpbot;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;

import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.ColorArgument;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;

/**
 * /pvpbot spawn [difficulty] [count] [kit] [name]            practice bots that only fight you
 * /pvpbot all   [difficulty] [count] [kit] [name]            bots that fight every survival player
 * /pvpbot team create <team> [color] | delete <team> | list
 * /pvpbot team join <team> [targets] | leave [targets]
 * /pvpbot team spawn <team> [difficulty] [count] [kit] [name]  team bots (help their team, fight other teams)
 * /pvpbot nick <name>                                          rename the nearest bot
 * /pvpbot skin [all] <skin>                                    change the skin of the nearest bot (or all bots)
 * /pvpbot kit [all] <kit>                                      change the kit of the nearest bot (or all bots)
 * /pvpbot follow [spread] [all]                                         your team bots follow you in a grid (max 8x8 = 64 per grid); "spread" = wide spacing
 * /pvpbot wander [all]                                         your team bots roam around where they stand
 * /pvpbot stop [all]                                           your team bots stand still where they are
 * /pvpbot bow [on|off]  (or 활모드)                             every bot uses a bow instead of sword/mace
 * /pvpbot clear                                                remove every bot
 */
public final class BotCommands {
    private static final int MAX_COUNT = 20;
    private static final double EDIT_RANGE = 64.0D;
    private static final List<String> SKIN_SUGGESTIONS =
            List.of("black", "steve", "alex", "ari", "efe", "kai", "makena", "noor", "sunny", "zuri");

    private static final SuggestionProvider<CommandSourceStack> DIFFICULTIES =
            (ctx, builder) -> SharedSuggestionProvider.suggest(List.of("easy", "normal", "hard", "expert"), builder);
    private static final SuggestionProvider<CommandSourceStack> KITS =
            (ctx, builder) -> SharedSuggestionProvider.suggest(
                    List.of("none", "iron", "diamond", "netherite", "mace", "cart"), builder);
    private static final SuggestionProvider<CommandSourceStack> SKINS =
            (ctx, builder) -> SharedSuggestionProvider.suggest(SKIN_SUGGESTIONS, builder);
    private static final SuggestionProvider<CommandSourceStack> TEAMS =
            (ctx, builder) -> {
                List<String> names = new ArrayList<>();
                for (PlayerTeam t : ctx.getSource().getServer().getScoreboard().getPlayerTeams()) {
                    names.add(t.getName());
                }
                return SharedSuggestionProvider.suggest(names, builder);
            };

    private BotCommands() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("pvpbot")
                .requires(src -> src.hasPermission(2))
                .then(withOptions(Commands.literal("spawn"), BotMode.OWNER))
                .then(withOptions(Commands.literal("all"), BotMode.ALL))
                .then(Commands.literal("team")
                        .then(Commands.literal("create")
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .executes(ctx -> teamCreate(ctx, null))
                                        .then(Commands.argument("color", ColorArgument.color())
                                                .executes(ctx -> teamCreate(ctx, ColorArgument.getColor(ctx, "color"))))))
                        .then(Commands.literal("delete")
                                .then(Commands.argument("team", StringArgumentType.word())
                                        .suggests(TEAMS)
                                        .executes(BotCommands::teamDelete)))
                        .then(Commands.literal("join")
                                .then(Commands.argument("team", StringArgumentType.word())
                                        .suggests(TEAMS)
                                        .executes(ctx -> teamJoin(ctx, false))
                                        .then(Commands.argument("targets", EntityArgument.entities())
                                                .executes(ctx -> teamJoin(ctx, true)))))
                        .then(Commands.literal("leave")
                                .executes(ctx -> teamLeave(ctx, false))
                                .then(Commands.argument("targets", EntityArgument.entities())
                                        .executes(ctx -> teamLeave(ctx, true))))
                        .then(Commands.literal("list").executes(BotCommands::teamList))
                        .then(Commands.literal("spawn")
                                .then(withOptions(Commands.argument("teamName", StringArgumentType.word())
                                        .suggests(TEAMS), BotMode.TEAM))))
                .then(Commands.literal("nick")
                        .then(Commands.argument("name", StringArgumentType.greedyString())
                                .executes(BotCommands::nick)))
                .then(Commands.literal("skin")
                        .then(Commands.literal("all")
                                .then(Commands.argument("skin", StringArgumentType.word())
                                        .suggests(SKINS)
                                        .executes(ctx -> skin(ctx, true))))
                        .then(Commands.argument("skin", StringArgumentType.word())
                                .suggests(SKINS)
                                .executes(ctx -> skin(ctx, false))))
                .then(Commands.literal("kit")
                        .then(Commands.literal("all")
                                .then(Commands.argument("kit", StringArgumentType.word())
                                        .suggests(KITS)
                                        .executes(ctx -> kit(ctx, true))))
                        .then(Commands.argument("kit", StringArgumentType.word())
                                .suggests(KITS)
                                .executes(ctx -> kit(ctx, false))))
                .then(Commands.literal("follow")
                        .executes(ctx -> order(ctx, BotEntity.Order.FOLLOW, false, false))
                        .then(Commands.literal("all").executes(ctx -> order(ctx, BotEntity.Order.FOLLOW, true, false)))
                        .then(Commands.literal("spread")
                                .executes(ctx -> order(ctx, BotEntity.Order.FOLLOW, false, true))
                                .then(Commands.literal("all")
                                        .executes(ctx -> order(ctx, BotEntity.Order.FOLLOW, true, true)))))
                .then(Commands.literal("wander")
                        .executes(ctx -> order(ctx, BotEntity.Order.WANDER, false))
                        .then(Commands.literal("all").executes(ctx -> order(ctx, BotEntity.Order.WANDER, true))))
                .then(Commands.literal("stop")
                        .executes(ctx -> order(ctx, BotEntity.Order.STOP, false))
                        .then(Commands.literal("all").executes(ctx -> order(ctx, BotEntity.Order.STOP, true))))
                .then(bowNode("bow"))
                .then(bowNode("활모드"))
                .then(Commands.literal("clear").executes(BotCommands::clear)));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> bowNode(String literal) {
        return Commands.literal(literal)
                .executes(ctx -> bow(ctx, true))
                .then(Commands.literal("on").executes(ctx -> bow(ctx, true)))
                .then(Commands.literal("off").executes(ctx -> bow(ctx, false)));
    }

    private static <T extends ArgumentBuilder<CommandSourceStack, T>> T withOptions(T node, BotMode mode) {
        node.executes(ctx -> spawn(ctx, mode, "normal", 1, "iron", ""));
        node.then(Commands.argument("difficulty", StringArgumentType.word())
                .suggests(DIFFICULTIES)
                .executes(ctx -> spawn(ctx, mode,
                        StringArgumentType.getString(ctx, "difficulty"), 1, "iron", ""))
                .then(Commands.argument("count", IntegerArgumentType.integer(1, MAX_COUNT))
                        .executes(ctx -> spawn(ctx, mode,
                                StringArgumentType.getString(ctx, "difficulty"),
                                IntegerArgumentType.getInteger(ctx, "count"), "iron", ""))
                        .then(Commands.argument("kit", StringArgumentType.word())
                                .suggests(KITS)
                                .executes(ctx -> spawn(ctx, mode,
                                        StringArgumentType.getString(ctx, "difficulty"),
                                        IntegerArgumentType.getInteger(ctx, "count"),
                                        StringArgumentType.getString(ctx, "kit"), ""))
                                .then(Commands.argument("name", StringArgumentType.greedyString())
                                        .executes(ctx -> spawn(ctx, mode,
                                                StringArgumentType.getString(ctx, "difficulty"),
                                                IntegerArgumentType.getInteger(ctx, "count"),
                                                StringArgumentType.getString(ctx, "kit"),
                                                StringArgumentType.getString(ctx, "name")))))));
        return node;
    }

    // ------------------------------------------------------------------ spawning

    private static int spawn(CommandContext<CommandSourceStack> ctx, BotMode mode,
                             String difficultyId, int count, String kitId, String name) throws CommandSyntaxException {
        CommandSourceStack src = ctx.getSource();

        BotDifficulty difficulty = BotDifficulty.byId(difficultyId);
        if (difficulty == null) {
            src.sendFailure(Component.literal("난이도는 easy / normal / hard / expert 중에서 골라주세요."));
            return 0;
        }
        BotKit kit = BotKit.byId(kitId);
        if (kit == null) {
            src.sendFailure(Component.literal("킷은 none / iron / diamond / netherite / mace / cart 중에서 골라주세요."));
            return 0;
        }

        String team = mode == BotMode.TEAM ? StringArgumentType.getString(ctx, "teamName") : "";
        UUID owner = null;
        if (mode == BotMode.OWNER) {
            owner = src.getPlayerOrException().getUUID();
        } else if (src.getEntity() != null) {
            owner = src.getEntity().getUUID();
        }

        ServerLevel level = src.getLevel();
        Vec3 center = src.getPosition();

        int spawned = 0;
        for (int i = 0; i < count; i++) {
            BotEntity bot = ModEntities.BOT.get().create(level);
            if (bot == null) {
                continue;
            }
            place(bot, level, center, i, count);
            String nick = name.isBlank() ? "" : (count > 1 ? name.trim() + (i + 1) : name.trim());
            bot.configure(mode, owner, team, difficulty, kit, nick);
            level.addFreshEntity(bot);
            spawned++;
        }

        final int total = spawned;
        src.sendSuccess(() -> Component.literal("PvP 봇 " + total + "마리를 소환했어요."), true);
        if (level.getDifficulty() == Difficulty.PEACEFUL) {
            src.sendSystemMessage(Component.literal(
                    "주의: 평화로움 난이도에서는 봇이 플레이어에게 피해를 주지 못해요. 쉬움 이상으로 바꿔주세요."));
        }
        return spawned;
    }

    /** Spread bots on a ring around the command position, facing the centre. */
    private static void place(BotEntity bot, ServerLevel level, Vec3 center, int index, int count) {
        double radius = count == 1 ? 4.0D : 5.0D;
        double angle = (Math.PI * 2.0D * index) / Math.max(count, 1);
        double x = center.x + Math.cos(angle) * radius;
        double z = center.z + Math.sin(angle) * radius;
        float yaw = (float) (Mth.atan2(center.x - x, center.z - z) * (180.0D / Math.PI));
        yaw = -yaw;

        for (int dy = 0; dy <= 2; dy++) {
            bot.moveTo(x, center.y + dy, z, yaw, 0.0F);
            if (level.noCollision(bot)) {
                return;
            }
        }
        bot.moveTo(center.x, center.y, center.z, 0.0F, 0.0F);
    }

    // ------------------------------------------------------------------ editing bots

    private static List<BotEntity> allBots(CommandSourceStack src) {
        List<BotEntity> bots = new ArrayList<>();
        for (ServerLevel level : src.getServer().getAllLevels()) {
            for (Entity entity : level.getAllEntities()) {
                if (entity instanceof BotEntity bot) {
                    bots.add(bot);
                }
            }
        }
        return bots;
    }

    private static BotEntity nearestBot(CommandSourceStack src) {
        Vec3 pos = src.getPosition();
        List<BotEntity> bots = src.getLevel().getEntitiesOfClass(BotEntity.class,
                new AABB(pos, pos).inflate(EDIT_RANGE));
        return bots.stream().min(Comparator.comparingDouble(b -> b.distanceToSqr(pos))).orElse(null);
    }

    private static List<BotEntity> editTargets(CommandSourceStack src, boolean all) {
        if (all) {
            return allBots(src);
        }
        BotEntity bot = nearestBot(src);
        return bot == null ? List.of() : List.of(bot);
    }

    private static int nick(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack src = ctx.getSource();
        BotEntity bot = nearestBot(src);
        if (bot == null) {
            src.sendFailure(Component.literal("64블록 안에 봇이 없어요."));
            return 0;
        }
        String name = StringArgumentType.getString(ctx, "name");
        bot.setNick(name);
        src.sendSuccess(() -> Component.literal("가장 가까운 봇의 닉네임을 '" + name + "'(으)로 바꿨어요."), true);
        return 1;
    }

    private static int skin(CommandContext<CommandSourceStack> ctx, boolean all) {
        CommandSourceStack src = ctx.getSource();
        List<BotEntity> bots = editTargets(src, all);
        if (bots.isEmpty()) {
            src.sendFailure(Component.literal(all ? "봇이 없어요." : "64블록 안에 봇이 없어요."));
            return 0;
        }
        String skin = StringArgumentType.getString(ctx, "skin");
        for (BotEntity bot : bots) {
            bot.setSkinName(skin);
        }
        final int total = bots.size();
        src.sendSuccess(() -> Component.literal("봇 " + total + "마리의 스킨을 '" + skin + "'(으)로 바꿨어요."), true);
        return total;
    }

    private static int kit(CommandContext<CommandSourceStack> ctx, boolean all) {
        CommandSourceStack src = ctx.getSource();
        BotKit kit = BotKit.byId(StringArgumentType.getString(ctx, "kit"));
        if (kit == null) {
            src.sendFailure(Component.literal("킷은 none / iron / diamond / netherite / mace / cart 중에서 골라주세요."));
            return 0;
        }
        List<BotEntity> bots = editTargets(src, all);
        if (bots.isEmpty()) {
            src.sendFailure(Component.literal(all ? "봇이 없어요." : "64블록 안에 봇이 없어요."));
            return 0;
        }
        for (BotEntity bot : bots) {
            bot.changeKit(kit);
        }
        final int total = bots.size();
        src.sendSuccess(() -> Component.literal("봇 " + total + "마리의 킷을 '" + kit.id + "'(으)로 바꿨어요."), true);
        return total;
    }

    // ------------------------------------------------------------------ teams (vanilla scoreboard teams)

    private static int teamCreate(CommandContext<CommandSourceStack> ctx, ChatFormatting color) {
        CommandSourceStack src = ctx.getSource();
        String name = StringArgumentType.getString(ctx, "name");
        Scoreboard sb = src.getServer().getScoreboard();
        if (sb.getPlayerTeam(name) != null) {
            src.sendFailure(Component.literal("이미 있는 팀 이름이에요: " + name));
            return 0;
        }
        PlayerTeam team = sb.addPlayerTeam(name);
        team.setAllowFriendlyFire(false);
        if (color != null) {
            team.setColor(color);
        }
        src.sendSuccess(() -> Component.literal("팀 '" + name + "'을(를) 만들었어요."), true);
        return 1;
    }

    private static int teamDelete(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack src = ctx.getSource();
        String name = StringArgumentType.getString(ctx, "team");
        Scoreboard sb = src.getServer().getScoreboard();
        PlayerTeam team = sb.getPlayerTeam(name);
        if (team == null) {
            src.sendFailure(Component.literal("그런 팀이 없어요: " + name));
            return 0;
        }
        sb.removePlayerTeam(team);
        src.sendSuccess(() -> Component.literal("팀 '" + name + "'을(를) 지웠어요."), true);
        return 1;
    }

    private static int teamJoin(CommandContext<CommandSourceStack> ctx, boolean hasTargets)
            throws CommandSyntaxException {
        CommandSourceStack src = ctx.getSource();
        String name = StringArgumentType.getString(ctx, "team");
        Scoreboard sb = src.getServer().getScoreboard();
        PlayerTeam team = sb.getPlayerTeam(name);
        if (team == null) {
            src.sendFailure(Component.literal("그런 팀이 없어요. 먼저 /pvpbot team create " + name + " 으로 만들어주세요."));
            return 0;
        }
        Collection<? extends Entity> targets;
        if (hasTargets) {
            targets = EntityArgument.getEntities(ctx, "targets");
        } else {
            targets = List.of(src.getPlayerOrException());
        }
        int joined = 0;
        for (Entity entity : targets) {
            sb.addPlayerToTeam(entity.getScoreboardName(), team);
            if (entity instanceof BotEntity bot) {
                bot.syncTeamFromScoreboard();
            }
            joined++;
        }
        final int total = joined;
        src.sendSuccess(() -> Component.literal(total + "명이 팀 '" + name + "'에 들어갔어요."), true);
        return joined;
    }

    private static int teamLeave(CommandContext<CommandSourceStack> ctx, boolean hasTargets)
            throws CommandSyntaxException {
        CommandSourceStack src = ctx.getSource();
        Scoreboard sb = src.getServer().getScoreboard();
        Collection<? extends Entity> targets;
        if (hasTargets) {
            targets = EntityArgument.getEntities(ctx, "targets");
        } else {
            targets = List.of(src.getPlayerOrException());
        }
        int left = 0;
        for (Entity entity : targets) {
            PlayerTeam current = sb.getPlayersTeam(entity.getScoreboardName());
            if (current != null) {
                sb.removePlayerFromTeam(entity.getScoreboardName(), current);
                left++;
            }
            if (entity instanceof BotEntity bot) {
                bot.syncTeamFromScoreboard();
            }
        }
        final int total = left;
        src.sendSuccess(() -> Component.literal(total + "명이 팀에서 나왔어요."), true);
        return left;
    }

    private static int teamList(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack src = ctx.getSource();
        Collection<PlayerTeam> teams = src.getServer().getScoreboard().getPlayerTeams();
        if (teams.isEmpty()) {
            src.sendSuccess(() -> Component.literal("만들어진 팀이 없어요."), false);
            return 0;
        }
        for (PlayerTeam team : teams) {
            String line = "· " + team.getName() + " (" + team.getPlayers().size() + "명)";
            src.sendSuccess(() -> Component.literal(line), false);
        }
        return teams.size();
    }

    // ------------------------------------------------------------------ mercenary orders

    private static int order(CommandContext<CommandSourceStack> ctx, BotEntity.Order order, boolean all)
            throws CommandSyntaxException {
        return order(ctx, order, all, false);
    }

    private static int order(CommandContext<CommandSourceStack> ctx, BotEntity.Order order, boolean all,
                             boolean spread) throws CommandSyntaxException {
        CommandSourceStack src = ctx.getSource();
        ServerPlayer player = src.getPlayerOrException();

        List<BotEntity> bots = new ArrayList<>();
        for (BotEntity bot : allBots(src)) {
            if (bot.level() != src.getLevel() || bot.getBotMode() != BotMode.TEAM) {
                continue;
            }
            if (all || player.getUUID().equals(bot.getOwnerId()) || bot.isAlliedTo(player)) {
                bots.add(bot);
            }
        }
        if (bots.isEmpty()) {
            src.sendFailure(Component.literal("명령을 받을 팀 봇이 없어요. /pvpbot team spawn 으로 용병을 소환해 주세요."));
            return 0;
        }

        String text;
        switch (order) {
            case FOLLOW -> {
                followInFormation(player, bots, spread ? Formation.SPREAD_SPACING : Formation.SPACING);
                text = "따라오기 (" + formationShape(bots.size()) + (spread ? ", 넓게 퍼져서" : "") + ")";
            }
            case WANDER -> {
                for (BotEntity bot : bots) {
                    bot.orderWander();
                }
                text = "돌아다니기";
            }
            default -> {
                for (BotEntity bot : bots) {
                    bot.orderStop(player, bot.position(), bot.getYRot());
                }
                text = "그 자리에서 멈추기";
            }
        }
        final int total = bots.size();
        final String label = text;
        src.sendSuccess(() -> Component.literal("용병 " + total + "명에게 '" + label + "' 명령을 내렸어요."), true);
        return total;
    }

    private static String formationShape(int count) {
        int perGrid = Math.min(count, Formation.BLOCK);
        String shape = Formation.rows(perGrid) + "x" + Formation.cols(perGrid);
        int grids = Formation.blocks(count);
        return grids > 1 ? shape + " 대형 " + grids + "개" : shape;
    }

    /**
     * Gives every bot its grid number. Grids are filled from left to right (max 8x8 each, extra bots start a new
     * grid right next to it). Inside a grid the bots closest to the player take the first row, and inside a row they
     * are sorted left to right so they do not cross each other. Afterwards the list index is the grid index.
     */
    private static void sortIntoGrid(List<BotEntity> bots, ServerPlayer player, double rx, double rz) {
        int count = bots.size();
        Comparator<BotEntity> lateral = Comparator.comparingDouble(
                b -> (b.getX() - player.getX()) * rx + (b.getZ() - player.getZ()) * rz);
        Comparator<BotEntity> distance = Comparator.comparingDouble(b -> b.distanceToSqr(player));

        bots.sort(lateral);
        List<BotEntity> sorted = new ArrayList<>(count);
        for (int from = 0; from < count; from += Formation.BLOCK) {
            List<BotEntity> block = new ArrayList<>(bots.subList(from, Math.min(count, from + Formation.BLOCK)));
            int cols = Formation.cols(block.size());
            block.sort(distance);
            for (int r = 0; r < block.size(); r += cols) {
                List<BotEntity> row = new ArrayList<>(block.subList(r, Math.min(block.size(), r + cols)));
                row.sort(lateral);
                sorted.addAll(row);
            }
        }
        bots.clear();
        bots.addAll(sorted);
    }

    /** /pvpbot follow: a square-ish grid trailing behind the player, looking where the player walks. */
    private static void followInFormation(ServerPlayer player, List<BotEntity> bots, double spacing) {
        Formation.reset(player);
        float heading = Formation.heading(player);
        double rad = Math.toRadians(heading);
        double fx = -Math.sin(rad);
        double fz = Math.cos(rad);

        sortIntoGrid(bots, player, -fz, fx);
        for (int i = 0; i < bots.size(); i++) {
            bots.get(i).orderFollow(player, i, bots.size(), spacing);
        }
    }

    // ------------------------------------------------------------------ bow mode

    private static int bow(CommandContext<CommandSourceStack> ctx, boolean on) {
        CommandSourceStack src = ctx.getSource();
        List<BotEntity> bots = allBots(src);
        if (bots.isEmpty()) {
            src.sendFailure(Component.literal("봇이 없어요."));
            return 0;
        }
        for (BotEntity bot : bots) {
            bot.setBowMode(on);
        }
        final int total = bots.size();
        src.sendSuccess(() -> Component.literal(on
                ? "활 모드를 켰어요. 봇 " + total + "마리가 활로 싸워요. (끄기: /pvpbot bow off)"
                : "활 모드를 껐어요. 봇 " + total + "마리가 원래 무기로 돌아갔어요."), true);
        return total;
    }

    // ------------------------------------------------------------------ clear

    private static int clear(CommandContext<CommandSourceStack> ctx) {
        int removed = 0;
        for (BotEntity bot : allBots(ctx.getSource())) {
            bot.discard();
            removed++;
        }
        final int total = removed;
        ctx.getSource().sendSuccess(() -> Component.literal("PvP 봇 " + total + "마리를 제거했어요."), true);
        return removed;
    }
}
