package com.elyx.client;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.AbstractClientPlayer;
import net.minecraft.client.model.ModelPlayer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.entity.RenderPlayer;
import net.minecraft.client.renderer.entity.layers.LayerRenderer;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

public final class ElyxCosmeticManager {
    private static final ElyxCosmeticManager INSTANCE = new ElyxCosmeticManager();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final ResourceLocation CAPE_TEXTURE =
        new ResourceLocation("elyx", "cape/elyx-cape.png");

    private static final class CosmeticState {
        boolean elyxCape;
    }

    private static final class ElyxCapeLayer implements LayerRenderer<AbstractClientPlayer> {
        private final RenderPlayer renderer;

        ElyxCapeLayer(RenderPlayer renderer) {
            this.renderer = renderer;
        }

        @Override
        public void doRenderLayer(AbstractClientPlayer player, float limbSwing,
                float limbSwingAmount, float partialTicks, float ageInTicks,
                float netHeadYaw, float headPitch, float scale) {
            ElyxCosmeticManager cosmetics = ElyxCosmeticManager.get();
            if (!cosmetics.isCapeEquipped()
                    || player != Minecraft.getMinecraft().thePlayer
                    || player.isInvisible()) {
                return;
            }
            GlStateManager.pushMatrix();
            GlStateManager.translate(0.0F, 0.0F, 0.125F);
            renderer.bindTexture(CAPE_TEXTURE);
            ModelPlayer model = renderer.getMainModel();
            model.renderCape(0.0625F);
            GlStateManager.popMatrix();
        }

        @Override
        public boolean shouldCombineTextures() {
            return false;
        }
    }

    private Minecraft minecraft;
    private File settingsFile;
    private CosmeticState state = new CosmeticState();
    private RenderPlayer installedOn;
    private boolean initialized;

    private ElyxCosmeticManager() {
    }

    public static ElyxCosmeticManager get() {
        return INSTANCE;
    }

    public void initialize(Minecraft mc) throws IOException {
        if (initialized) {
            return;
        }
        minecraft = mc;
        File configDir = new File(mc.mcDataDir, "config/elyx");
        if (!configDir.isDirectory() && !configDir.mkdirs()) {
            throw new IOException("Could not create ELYX cosmetics configuration directory");
        }
        settingsFile = new File(configDir, "cosmetics.json");
        if (settingsFile.isFile()) {
            CosmeticState saved = GSON.fromJson(
                new String(Files.readAllBytes(settingsFile.toPath()), StandardCharsets.UTF_8),
                CosmeticState.class);
            if (saved != null) {
                state = saved;
            }
        }
        initialized = true;
    }

    public boolean isCapeEquipped() {
        return state.elyxCape;
    }

    public void setCapeEquipped(boolean equipped) throws IOException {
        state.elyxCape = equipped;
        save();
    }

    private void save() throws IOException {
        if (settingsFile != null) {
            Files.write(settingsFile.toPath(),
                GSON.toJson(state).getBytes(StandardCharsets.UTF_8));
        }
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (!initialized || event.phase != TickEvent.Phase.END
                || minecraft == null || minecraft.thePlayer == null) {
            return;
        }
        Object renderObject = minecraft.getRenderManager()
            .getEntityRenderObject(minecraft.thePlayer);
        if (!(renderObject instanceof RenderPlayer)) {
            return;
        }
        RenderPlayer renderer = (RenderPlayer) renderObject;
        if (renderer == installedOn) {
            return;
        }
        renderer.addLayer(new ElyxCapeLayer(renderer));
        installedOn = renderer;
    }
}
