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
        confirming=inspect=-1;report=false;chosen=c.center();s.scroll=0;s.center(chosen);s.cam.zoom=5;
    }
    boolean click(double x,double y){
        for(var c:s.data.camps())if(Math.abs(s.px(c.center())-x)<=10 && Math.abs(s.py(c.center())-y)<=11){
            select(c);return true;
        }
        return false;
    }
    private int confirming=-1,inspect=-1;
    private boolean report;
    void send(boolean recall,int odds){
        s.pending=true;
        PacketDistributor.sendToServer(new ColonyPlan.Request(s.session,s.hall,recall?ColonyPlan.RECALL:ColonyPlan.SORTIE,
                chosen,"","",odds,List.copyOf(s.group),null));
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
                s.text(g,c==active?c.status():c.cleared()?"Зачищен":!c.info().isEmpty()?c.info().split("\\n")[0]:s.coords(c.center()),x+27,y+17,c.cleared()?MINT:GOLD,w-30);
            }
            return;
        }
        s.button(g,x,30,w,"<  Все лагеря",false,()->{chosen=null;s.scroll=0;s.center(s.hall);});
        icon(g,camp,x+12,63);
        s.text(g,label(camp),x+27,52,GOLD,w-27);
        boolean previous=active==null&&!camp.cleared()&&!camp.info().isEmpty();
        if(!previous)s.text(g,s.coords(chosen),x+27,65,TEXT,w-27);
        if(camp==active){
            confirming=inspect=-1;
            s.text(g,camp.status(),x,84,GOLD,w);
            s.button(g,x,100,w,"Отозвать без добычи",false,s.pending?null:()->send(true,0));
            s.text(g,"В походе • "+camp.count()+"   /   Побег",x,123,TEXT,w);
            lines(g,camp.info(),138);return;
        }
        if(camp.cleared() || active!=null){
            s.text(g,camp.cleared()?"Лагерь зачищен":"Отряд уже в походе",x,88,GOLD,w);
            lines(g,camp.info(),107);return;
        }
        if(previous){
            s.button(g,x+27,62,w-27,report?"К отряду":"Итог прошлого похода",false,()->{report=!report;s.scroll=0;});
            if(report){lines(g,camp.info(),88);return;}
        }
        var guards=s.data.guards();
        int strength=0;
        for(var a:guards)if(s.group.contains(a.id()))strength+=a.power();
        int odds=Camps.chance(strength,camp.large());
        if(confirming!=odds)confirming=-1;
        s.text(g,"Сутки • Пшеница ×1",x,83,GOLD,w);
        s.text(g,"Победа "+odds+"%   Отряд "+s.group.size()+"/16",x,96,odds>50?MINT:TEXT,w);
        s.text(g,"При провале возможна гибель",x,109,RED,w);
        boolean ready=!s.pending && odds>0 && s.group.size()<=16 && guards.stream().noneMatch(a->s.group.contains(a.id())&&a.power()==0);
        s.button(g,x,122,w,confirming<0?"Отправить отряд":"Подтвердить поход",confirming>=0,!ready?null:()->{
            if(confirming<0)confirming=odds;
            else{confirming=-1;send(false,odds);}
        });
        var focus=guards.stream().filter(a->a.id()==inspect).findFirst().orElse(null);
        int y=146;
        if(focus!=null){
            if(s.height<339){
                g.fill(x,48,x+w,s.height-4,BG);
                s.hits.removeIf(h->h.y()>=48);
                s.card(g,x,54,w,focus);
                s.button(g,x,165,w,"К отряду",false,()->inspect=-1);
                return;
            }
            s.card(g,x,y,w,focus);y+=110;
            s.button(g,x,y,w,"Скрыть характеристики",false,()->inspect=-1);y+=21;
        }
        s.text(g,"Состав отряда     /     Побег",x,y,TEXT,w);y+=13;
        s.list(g,y,guards.size(),19);
        for(int i=s.scroll;i<Math.min(s.scroll+s.rows,s.total);i++){
            var a=guards.get(i);int top=y+19*(i-s.scroll);
            boolean selected=s.group.contains(a.id());
            String value=!a.loaded()?"Далеко":a.power()==0?"Без оружия":Camps.escape(a.dexterity(),a.athletics())+"%";
            s.button(g,x,top,18,selected?"−":"+",selected,selected||a.power()>0&&s.group.size()<16?()->{
                confirming=-1;
                if(!s.group.remove(a.id()))s.group.add(a.id());
            }:null);
            var h=new Hit(x+20,top,w-20,17,()->inspect=inspect==a.id()?-1:a.id());s.hits.add(h);
            g.fill(x+20,top,x+w,top+17,h.has(s.mx,s.my)||inspect==a.id()?ACTIVE:BG);
            int right=a.power()==0?64:30;
            s.text(g,a.name(),x+23,top+5,selected?MINT:TEXT,w-25-right);
            s.text(g,value,x+w-right,top+5,GOLD,right);
        }
    }
    void lines(GuiGraphics g,String info,int y){
        if(info.isEmpty())return;
        String[] parts=info.split("\\n");
        s.list(g,y,parts.length,14);
        for(int i=s.scroll;i<Math.min(s.scroll+s.rows,s.total);i++)
            s.text(g,parts[i],s.rail+8,y+(i-s.scroll)*14,parts[i].startsWith("−")?RED:parts[i].startsWith("+")?MINT:TEXT,s.width-s.rail-16);
    }
}
