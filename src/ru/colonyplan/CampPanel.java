package ru.colonyplan;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.PacketDistributor;
import java.util.List;
import static ru.colonyplan.PlannerScreen.*;

final class CampPanel {
    private final PlannerScreen s;
    BlockPos chosen;
    CampPanel(PlannerScreen screen){s=screen;}
    private String label(Camps.View c){return c.large()?"Большой лагерь":"Малый лагерь";}
    private void icon(GuiGraphics g,Camps.View c,int x,int y) {
        int color=c.cleared()?0xff72c17c:c.center().equals(chosen)?0xffffdc71:0xffe77752;
        g.fill(x-10,y-10,x+10,y+10,0xff3e1e12);
        g.renderOutline(x-9,y-9,18,18,color);
        g.flush();RenderSystem.enableBlend();
        var image=ResourceLocation.fromNamespaceAndPath("minecolonies","textures/entity_icon/raiders/"+(c.large()?"barbarianchief1":"barbarian1")+".png");
        g.blit(image,x-7,y-7,14,14,0f,0f,16,16,16,16);
        RenderSystem.disableBlend();
        if(c.cleared())g.fill(x-8,y-1,x+8,y+1,color);
    }
    void markers(GuiGraphics g){
        for(var c:s.data.camps()){
            int x=s.px(c.center()),y=s.py(c.center());
            if(!s.overMap(x,y))continue;
            icon(g,c,x,y);
            Portraits.label(g,c.cleared()?"Зачищен":label(c),x,y,0xffffda8a);
        }
    }
    void select(Camps.View c){
        chosen=c.center();s.scroll=0;s.center(chosen);s.cam.zoom=5;
    }
    boolean click(double x,double y){
        for(var c:s.data.camps())if(Math.abs(s.px(c.center())-x)<=10 && Math.abs(s.py(c.center())-y)<=11){
            select(c);return true;
        }
        return false;
    }
    void send(boolean recall){
        s.pending=true;
        PacketDistributor.sendToServer(new ColonyPlan.Request(s.session,s.hall,recall?ColonyPlan.RECALL:ColonyPlan.SORTIE,
                chosen,"","",0,List.copyOf(s.group),null));
    }
    void side(GuiGraphics g,int x,int w){
        var camps=s.data.camps();
        var active=camps.stream().filter(c->!c.status().isEmpty()).findFirst().orElse(null);
        var camp=camps.stream().filter(c->c.center().equals(chosen)).findFirst().orElse(null);
        if(camp==null){
            s.text(g,"Лагеря варваров • "+camps.size(),x,34,GOLD,w);
            if(camps.isEmpty()){
                s.text(g,"Лагеря не обнаружены",x,57,TEXT,w);
                s.text(g,"Исследуйте окрестности",x,74,MUTED,w);
                s.text(g,"в радиусе 512 блоков.",x,88,MUTED,w);
                return;
            }
            s.list(g,51,camps.size(),31);
            for(int i=s.scroll;i<Math.min(s.scroll+s.rows,s.total);i++){
                var c=camps.get(i);int y=51+31*(i-s.scroll);
                var h=new PlannerScreen.Hit(x,y,w,30,()->select(c));s.hits.add(h);
                g.fill(x,y,x+w,y+30,h.has(s.mx,s.my)?ACTIVE:BG);
                icon(g,c,x+13,y+15);s.text(g,label(c),x+27,y+4,TEXT,w-30);
                s.text(g,c==active?c.status():c.cleared()?"Зачищен":s.coords(c.center()),x+27,y+17,c.cleared()?MINT:GOLD,w-30);
            }
            return;
        }
        s.button(g,x,30,w,"<  Все лагеря",false,()->{chosen=null;s.scroll=0;s.center(s.hall);});
        icon(g,camp,x+12,63);
        s.text(g,label(camp),x+27,52,GOLD,w-27);
        s.text(g,s.coords(chosen),x+27,65,TEXT,w-27);
        s.text(g,"Добыча • пшеница ×1",x,83,MINT,w);
        if(camp==active){
            s.text(g,camp.status(),x,101,GOLD,w);
            s.text(g,"В отряде • "+camp.count(),x,116,TEXT,w);
            s.button(g,x,134,w,"Отозвать отряд",false,s.pending||camp.status().startsWith("Возврат")?null:()->send(true));
            return;
        }
        if(camp.cleared() || active!=null){
            s.text(g,camp.cleared()?"Лагерь зачищен":"Отряд уже в походе",x,106,GOLD,w);
            return;
        }
        s.button(g,x,98,w,"Отправить • "+s.group.size()+" / 16",!s.group.isEmpty(),s.group.isEmpty()||s.pending||s.group.size()>16?null:()->send(false));
        s.text(g,"Выберите стражников",x,122,TEXT,w);
        s.list(g,137,s.data.guards().size(),18);
        for(int i=s.scroll;i<Math.min(s.scroll+s.rows,s.total);i++){
            var a=s.data.guards().get(i);
            s.row(g,137+18*(i-s.scroll),a.name(),a.loaded()?(int)Math.ceil(a.health())+" HP":"—",s.group.contains(a.id()),()->{
                if(!s.group.remove(a.id()) && a.loaded() && s.group.size()<16)s.group.add(a.id());
            });
        }
    }
}
