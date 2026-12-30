package ru.colonyplan;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.*;

final class UnitOutline implements AutoCloseable {
    private TextureTarget mask;
    private static ShaderInstance shader;
    static void register(RegisterShadersEvent e) {
        try {
            e.registerShader(new ShaderInstance(e.getResourceProvider(),
                ResourceLocation.fromNamespaceAndPath("colonyplan","silhouette"),DefaultVertexFormat.POSITION_TEX_COLOR),
                value->shader=value);
        } catch(IOException ex) {throw new UncheckedIOException(ex);}
    }

    // Render each faction to a separate transparent mask. The map depth still
    // determines which parts of the original model show through the contour.
    void draw(GuiGraphics g,IsoCamera cam,Map<Integer,List<Integer>> groups) {
        if(groups.isEmpty() || shader==null) return;
        var mc=Minecraft.getInstance();
        var main=mc.getMainRenderTarget();
        g.flush();
        int old=RenderSystem.getShaderTexture(0);
        try {
            if(mask==null || mask.width!=main.width || mask.height!=main.height) {
                close();
                mask=new TextureTarget(main.width,main.height,true,Minecraft.ON_OSX);
                mask.setClearColor(0,0,0,0);
            }
            for(var entry:groups.entrySet()) {
                mask.clear(Minecraft.ON_OSX);
                mask.bindWrite(false);
                for(int id:entry.getValue()) UnitModels.draw(g,cam,id);
                main.bindWrite(false);
                RenderSystem.disableDepthTest();
                RenderSystem.depthMask(false);
                RenderSystem.enableBlend();
                RenderSystem.defaultBlendFunc();
                RenderSystem.setShaderTexture(0,mask.getColorTextureId());
                RenderSystem.setShader(()->shader);
                int color=entry.getKey();
                float w=mc.getWindow().getGuiScaledWidth(),h=mc.getWindow().getGuiScaledHeight();
                var m=g.pose().last().pose();
                var b=Tesselator.getInstance().begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_TEX_COLOR);
                b.addVertex(m,0,0,0).setUv(0,1).setColor(color);
                b.addVertex(m,0,h,0).setUv(0,0).setColor(color);
                b.addVertex(m,w,h,0).setUv(1,0).setColor(color);
                b.addVertex(m,w,0,0).setUv(1,1).setColor(color);
                BufferUploader.drawWithShader(b.buildOrThrow());
                RenderSystem.depthMask(true);
                RenderSystem.enableDepthTest();
            }
        } finally {
            main.bindWrite(false);
            RenderSystem.setShaderTexture(0,old);
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
            RenderSystem.disableBlend();
        }
    }
    public void close() {
        if(mask!=null) mask.destroyBuffers();
        mask=null;
    }
}
