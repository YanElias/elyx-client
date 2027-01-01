package com.elyx.client;

import java.io.IOException;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.nio.ByteBuffer;
import javax.imageio.ImageIO;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.Display;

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
    public static final String VERSION = "0.4.0";

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        setWindowIcon();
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

    private void setWindowIcon() {
        try (InputStream stream = ELYXClient.class.getResourceAsStream("/assets/elyx/html/icon.png")) {
            if (stream == null) return;
            BufferedImage image = ImageIO.read(stream);
            if (image == null) return;
            int width = image.getWidth();
            int height = image.getHeight();
            int[] argbPixels = new int[width * height];
            image.getRGB(0, 0, width, height, argbPixels, 0, width);
            ByteBuffer pixels = BufferUtils.createByteBuffer(width * height * 4);
            for (int y = height - 1; y >= 0; y--) {
                int rowOffset = y * width;
                for (int x = 0; x < width; x++) {
                    int argb = argbPixels[rowOffset + x];
                    pixels.put((byte) ((argb >> 16) & 0xFF));
                    pixels.put((byte) ((argb >> 8) & 0xFF));
                    pixels.put((byte) (argb & 0xFF));
                    pixels.put((byte) ((argb >> 24) & 0xFF));
                }
            }
            pixels.flip();
            Display.setIcon(new ByteBuffer[] { pixels });
        } catch (Exception error) {
            System.err.println("[ELYX] Could not set window icon: " + error.getMessage());
        }
    }
}
