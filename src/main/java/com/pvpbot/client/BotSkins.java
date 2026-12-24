package com.pvpbot.client;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.pvpbot.PvpBotMod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.resources.ResourceLocation;

/**
 * Finds the texture for a bot's skin name, in this order:
 * 1. a png at assets/pvpbot/textures/entity/skins/NAME.png (put your own skins there with a resource pack)
 * 2. one of the nine vanilla skins (steve, alex, ari, efe, kai, makena, noor, sunny, zuri)
 * 3. the skin of a player with that name who is currently on the server (tab list)
 * 4. steve
 */
public final class BotSkins {
    private static final List<String> VANILLA =
            List.of("steve", "alex", "ari", "efe", "kai", "makena", "noor", "sunny", "zuri");
    private static final ResourceLocation STEVE =
            ResourceLocation.withDefaultNamespace("textures/entity/player/wide/steve.png");

    private static final Map<String, ResourceLocation> STATIC = new HashMap<>();
    private static final Set<String> NOT_STATIC = new HashSet<>();

    private BotSkins() {
    }

    public static ResourceLocation resolve(String name) {
        if (name == null || name.isBlank()) {
            return STEVE;
        }
        String key = name.toLowerCase(Locale.ROOT);

        ResourceLocation cached = STATIC.get(key);
        if (cached != null) {
            return cached;
        }

        if (!NOT_STATIC.contains(key)) {
            ResourceLocation found = findStatic(key);
            if (found != null) {
                STATIC.put(key, found);
                return found;
            }
            NOT_STATIC.add(key);
        }

        // Online players can show up later, so this part is not cached.
        ClientPacketListener connection = Minecraft.getInstance().getConnection();
        if (connection != null) {
            PlayerInfo info = connection.getPlayerInfo(name);
            if (info != null) {
                return info.getSkin().texture();
            }
        }
        return STEVE;
    }

    private static ResourceLocation findStatic(String key) {
        if (key.matches("[a-z0-9_.-]+")) {
            ResourceLocation custom = ResourceLocation.fromNamespaceAndPath(
                    PvpBotMod.MODID, "textures/entity/skins/" + key + ".png");
            if (Minecraft.getInstance().getResourceManager().getResource(custom).isPresent()) {
                return custom;
            }
        }
        if (VANILLA.contains(key)) {
            return ResourceLocation.withDefaultNamespace("textures/entity/player/wide/" + key + ".png");
        }
        return null;
    }
}
