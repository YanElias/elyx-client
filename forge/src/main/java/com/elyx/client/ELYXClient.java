package com.elyx.client;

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
    acceptedMinecraftVersions = "[1.8.9]",
    dependencies = "after:mcef"
)
public class ELYXClient {
    public static final String MODID = "elyx";
    public static final String NAME = "ELYX Client";
    public static final String VERSION = "0.2.0";

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        MinecraftForge.EVENT_BUS.register(new ClientOverlay());
    }
}
