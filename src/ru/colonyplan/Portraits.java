package ru.colonyplan;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import java.util.*;

final class Portraits {
    private final Map<ResourceLocation,Optional<ResourceLocation>> icons=new HashMap<>();
    private static ResourceLocation icon(String suffix) {
        return ResourceLocation.fromNamespaceAndPath("minecolonies","textures/entity_icon/"+suffix+".png");
    }
    static String role(String key) {
        String id=key.toLowerCase(Locale.ROOT);
        if(id.startsWith("resident:")){
            String job=key.substring(9);
            String name=PlannerScreen.tr(job);
            return job.isEmpty() || name.equals(job)?"Житель":name;
        }
        if(id.startsWith("entity.minecraft.")) return PlannerScreen.tr(key);
        if(id.contains("cavalry")) return "Кавалерист";
        if(id.contains("marksman")) return "Стрелок";
        if(id.contains("archer") || id.endsWith("ranger")) return "Лучник";
        if(id.contains("druid")) return "Друид";
        if(id.contains("huscarl")) return "Хускарл";
        if(id.contains("knight")) return "Рыцарь";
        if(id.contains("chief") || id.contains("phara")) return "Вождь";
        if(id.contains("captain")) return "Капитан";
        if(id.contains("spear")) return "Копейщик";
        if(id.contains("shield")) return "Щитоносец";
        if(id.contains("pirate")) return "Пират";
        if(id.contains("barbarian")) return "Варвар";
        if(id.contains("footman")) return "Пехотинец";
        return id.contains(".job.")?"Страж":"Воин";
    }
    private ResourceLocation resolve(int entityId,String role,boolean hostile,boolean resident) {
        var mc=Minecraft.getInstance();
        var e=entityId<0?null:mc.level.getEntity(entityId);
        if(e instanceof net.minecraft.world.entity.LivingEntity mob) {
            ResourceLocation tex=null;
            try {tex=mc.getEntityRenderDispatcher().getRenderer(mob).getTextureLocation(mob);}
            catch(RuntimeException ignored) {}
            if(tex!=null && tex.getNamespace().equals("minecraft") && tex.getPath().startsWith("textures/entity/"))
                return tex;
            if(tex!=null) {
                var known=icons.computeIfAbsent(tex,t->{
                    if(!t.getPath().startsWith("textures/entity/")) return Optional.empty();
                    var path=t.withPath(t.getPath().replace("textures/entity/","textures/entity_icon/"));
                    return mc.getResourceManager().getResource(path).map(r->path);
                });
                if(known.isPresent()) return known.get();
            }
        }
        if(resident)return icon("citizen/medieval/citizenmale1_d");
        boolean bow=role.equals("Лучник") || role.equals("Стрелок");
        if(hostile) return icon("raiders/"+(bow?"norsemen_archer1":role.equals("Вождь")?"barbarianchief1":"barbarian1"));
        return icon("citizen/medieval/"+(bow?"archer":role.equals("Друид")?"druid":"knight")+"male1_d");
    }
    void draw(GuiGraphics g,int id,String role,int x,int y,int color,boolean selected,boolean hostile,boolean labels) {
        draw(g,id,role,x,y,color,selected,hostile,labels,false);
    }
    void draw(GuiGraphics g,int id,String role,int x,int y,int color,boolean selected,boolean hostile,boolean labels,boolean resident) {
        int n=selected?18:14, r=n/2;
        g.fill(x-r-2,y-r-2,x+r+2,y+r+2,0xff2e1b14);
        g.renderOutline(x-r-1,y-r-1,n+2,n+2,color);
        if(selected) g.renderOutline(x-r-2,y-r-2,n+4,n+4,hostile?0xffffd247:0xffffffff);
        g.flush();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        var image=resolve(id,role,hostile,resident);
        if(image.getNamespace().equals("minecraft")) {
            String path=image.getPath();
            boolean spider=path.contains("spider");
            boolean tall=path.contains("zombie") || path.contains("enderman") || path.contains("witch") || path.contains("illager");
            g.blit(image,x-r,y-r,n,n,spider?40f:8f,spider?12f:8f,8,8,64,tall?64:32);
        } else g.blit(image,x-r,y-r,n,n,0f,0f,16,16,16,16);
        RenderSystem.disableBlend();
        if(labels) label(g,role,x,y,color);
    }
    static void label(GuiGraphics g,String role,int x,int y,int color) {
            var font=Minecraft.getInstance().font;
            int w=(int)Math.ceil(font.width(role)*.33)+2;
            g.fill(x-w,y-20,x+w,y-12,0xf02e1b14);
            g.pose().pushPose();
            g.pose().translate(x,y-19,0);
            g.pose().scale(.65f,.65f,1);
            g.drawString(font,role,-font.width(role)/2,0,color,false);
            g.pose().popPose();
    }
}
