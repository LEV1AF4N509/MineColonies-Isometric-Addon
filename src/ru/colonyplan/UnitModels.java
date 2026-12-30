package ru.colonyplan;

import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.GlStateBackup;
import net.neoforged.neoforge.client.event.RenderNameTagEvent;
import net.neoforged.neoforge.common.util.TriState;
import org.joml.Quaternionf;

import java.util.LinkedHashMap;
import java.util.WeakHashMap;

/** Client-side models for close-up tactical pins. All state belongs to the render thread. */
@EventBusSubscriber(modid = "colonyplan", value = Dist.CLIENT)
public final class UnitModels {
    private UnitModels() {}

    private static PoseStack activePose;
    private static final WeakHashMap<LivingEntity, Integer> retryAt = new WeakHashMap<>();

    private static final class UnitBuffers extends MultiBufferSource.BufferSource implements AutoCloseable {
        boolean used;

        UnitBuffers() {
            super(new ByteBufferBuilder(16384), new LinkedHashMap<>());
        }

        @Override public VertexConsumer getBuffer(RenderType type) {
            // Enchanted gear writes simultaneously to the item and glint buffers.
            if (type == RenderType.armorEntityGlint() || type == RenderType.entityGlint()
                    || type == RenderType.glint() || type == RenderType.glintTranslucent()
                    || type == RenderType.entityGlintDirect()) {
                fixedBuffers.computeIfAbsent(type, ignored -> new ByteBufferBuilder(4096));
            }
            used = true;
            return super.getBuffer(type);
        }

        @Override public void close() {
            fixedBuffers.values().forEach(ByteBufferBuilder::close);
            sharedBuffer.close();
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void nameTag(RenderNameTagEvent event) {
        // The planner draws its own labels. Do not change name tags in the world.
        if (activePose != null && event.getPoseStack() == activePose) event.setCanRender(TriState.FALSE);
    }

    static boolean closeUp(IsoCamera cam) {
        return cam.zoom >= 10;
    }

    static Quaternionf view(IsoCamera cam) {
        // Same orthogonal basis as IsoCamera.matrix, with the GUI Y flip applied by scale.
        return new Quaternionf().rotationX((float)Math.asin(IsoCamera.C))
                .rotateY((float)Math.toRadians(-45 - cam.angle()));
    }

    @SuppressWarnings("deprecation") // Match the inventory screen's 1.21.1 Fabulous rendering path.
    static boolean draw(GuiGraphics g, IsoCamera cam, int entityId) {
        if (!closeUp(cam) || entityId < 0 || activePose != null) return false;
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || !(mc.level.getEntity(entityId) instanceof LivingEntity mob)
                || !mob.isAlive() || mob.isRemoved() || mob.isInvisibleTo(mc.player)
                || retryAt.getOrDefault(mob, 0) > mob.tickCount) return false;

        var dispatcher = mc.getEntityRenderDispatcher();
        var camera = dispatcher.cameraOrientation();
        var rotation = view(cam);
        float partial = mc.getTimer().getGameTimeDeltaPartialTick(false);
        var feet=mob.getPosition(partial);
        float scale=(float)cam.zoom;
        int light=dispatcher.getPackedLightCoords(mob,partial);

        // A separate stack and vertex buffer contain any unbalanced pushes or incomplete
        // vertices from third-party entity renderers without corrupting subsequent GUI draws.
        var pose = new PoseStack();
        pose.mulPose(g.pose().last().pose());
        pose.translate(cam.screenX(feet.x,feet.z),cam.screenY(feet.x,feet.y,feet.z),cam.depth(feet.x,feet.y,feet.z));
        pose.scale(scale, -scale, 1);
        pose.mulPose(rotation);
        var previous = new GlStateBackup();
        g.flush();
        RenderSystem.backupGlState(previous);
        var shader = RenderSystem.getShader();
        var color = RenderSystem.getShaderColor().clone();
        int texture = RenderSystem.getShaderTexture(0);
        int overlay = RenderSystem.getShaderTexture(1);
        int lightmap = RenderSystem.getShaderTexture(2);
        var graphicsMode = mc.options.graphicsMode();
        var quality = graphicsMode.get();
        try (var buffers = new UnitBuffers()) {
            var renderer = dispatcher.getRenderer(mob);
            if (renderer == null) return false;
            activePose = pose;
            dispatcher.overrideCameraOrientation(rotation.conjugate(new Quaternionf()));
            Lighting.setupForEntityInInventory();
            RenderSystem.setShaderColor(1, 1, 1, 1);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            // Calling the actual renderer directly keeps equipment and animation layers
            // without world shadows, debug boxes, or modifying global shadow settings.
            RenderSystem.runAsFancy(() -> {
                renderer.render(mob, mob.getViewYRot(partial), partial, pose, buffers, light);
                buffers.endBatch();
            });
            retryAt.remove(mob);
            return buffers.used;
        } catch (RuntimeException failed) {
            if (retryAt.put(mob, mob.tickCount + 100) == null)
                LogUtils.getLogger().warn("Using portrait for entity {}", entityId, failed);
            return false;
        } finally {
            activePose = null;
            dispatcher.overrideCameraOrientation(camera);
            if (graphicsMode.get() != quality) graphicsMode.set(quality);
            Lighting.setupFor3DItems();
            RenderSystem.setShader(() -> shader);
            RenderSystem.setShaderColor(color[0], color[1], color[2], color[3]);
            RenderSystem.setShaderTexture(0, texture);
            RenderSystem.setShaderTexture(1, overlay);
            RenderSystem.setShaderTexture(2, lightmap);
            RenderSystem.restoreGlState(previous);
        }
    }
}
