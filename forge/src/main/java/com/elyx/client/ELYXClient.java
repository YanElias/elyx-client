package com.elyx.client;

import java.io.IOException;

import net.minecraft.client.Minecraft;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;

/**
 * Main entry point for ELYX Client (Minecraft 1.8.9).
 */
@Mod(
    modid = ELYXClient.MODID,
    name = ELYXClient.NAME,
    version = ELYXClient.VERSION,
    acceptedMinecraftVersions = "[1.8.9]"
)
public class ELYXClient {
    public static final String MODID = "elyx";
    public static final String NAME = "ELYX Client";
    public static final String VERSION = "0.3.0";

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        ElyxModuleManager modules = ElyxModuleManager.get();
        try {
            modules.initialize(Minecraft.getMinecraft());
            ElyxCosmeticManager.get().initialize(Minecraft.getMinecraft());
        } catch (IOException error) {
            throw new IllegalStateException("Could not initialize ELYX module settings", error);
        }
        MinecraftForge.EVENT_BUS.register(new ClientOverlay());
        MinecraftForge.EVENT_BUS.register(modules);
        MinecraftForge.EVENT_BUS.register(ElyxCosmeticManager.get());
    }
}
