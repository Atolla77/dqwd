package com.pvpbot;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;

@Mod(PvpBotMod.MODID)
public class PvpBotMod {
    public static final String MODID = "pvpbot";

    public PvpBotMod(IEventBus modEventBus) {
        ModEntities.ENTITIES.register(modEventBus);
        modEventBus.addListener(PvpBotMod::onAttributes);
        NeoForge.EVENT_BUS.addListener(PvpBotMod::onCommands);
    }

    private static void onAttributes(EntityAttributeCreationEvent event) {
        event.put(ModEntities.BOT.get(), BotEntity.createAttributes().build());
    }

    private static void onCommands(RegisterCommandsEvent event) {
        BotCommands.register(event.getDispatcher());
    }
}
