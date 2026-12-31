package ru.colonyplan;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.network.PacketDistributor;
import static ru.colonyplan.PlannerScreen.*;

final class ClearPanel {
    final PlannerScreen screen;
    String status="",error="";
    int depth=1,top;
    BlockPos start,end;
    boolean dragging;
    private final Map<Block,Integer> counts=new LinkedHashMap<>();
    private final Set<Block> chosen=new LinkedHashSet<>();
    private final List<BlockPos> targets=new ArrayList<>();
    ClearPanel(PlannerScreen s) {screen=s;}
    void enter() {
        screen.reset(CATALOG);screen.cam.overhead=true;
        start=end=null;depth=1;error="";counts.clear();chosen.clear();targets.clear();
    }
    BlockPos point(double x,double y) {
        return BlockPos.containing(screen.cam.worldX(x,y,0),0,screen.cam.worldZ(x,y,0));
    }
    void begin(double x,double y) {
        screen.confirm=false;start=end=point(x,y);dragging=true;
        screen.scroll=0;counts.clear();chosen.clear();targets.clear();error="";
    }
    void move(double x,double y) {
        if(!dragging) return;
        var q=point(Math.clamp(x,0,screen.rail-1),Math.clamp(y,26,screen.height-18));
        int r=Clearing.SIDE-1;
        end=start.offset(Math.clamp(q.getX()-start.getX(),-r,r),0,Math.clamp(q.getZ()-start.getZ(),-r,r));
    }
    void finish(double x,double y) {move(x,y);dragging=false;scan();}
    int width(){return Math.abs(start.getX()-end.getX())+1;}
    int length(){return Math.abs(start.getZ()-end.getZ())+1;}
    Clearing.Spec spec() {
        return new Clearing.Spec(BlockPos.min(start,end).atY(top),width(),length(),depth,
                chosen.stream().map(BuiltInRegistries.BLOCK::getKey).toList());
    }
    private void scan() {
        screen.confirm=false;screen.scroll=0;error="";counts.clear();targets.clear();
        if(start==null) return;
        var w=Minecraft.getInstance().level;
        var min=BlockPos.min(start,end);
        top=w.getMinBuildHeight();
        for(int x=0;x<width();x++) for(int z=0;z<length();z++) {
            var a=min.offset(x,0,z);
            if(!w.getChunkSource().hasChunk(a.getX()>>4,a.getZ()>>4)) {error="Часть карты не загружена";return;}
            top=Math.max(top,Clearing.top(w,a.getX(),a.getZ()));
        }
        var s=spec();
        for(var b:screen.data.buildings()) {
            if(b.max().getX()>=min.getX() && b.min().getX()<min.getX()+width() &&
               b.max().getZ()>=min.getZ() && b.min().getZ()<min.getZ()+length() &&
               b.max().getY()>=s.bottom() && b.min().getY()<=top) {error="Пересечение со зданием";return;}
        }
        for(int x=0;x<width();x++) for(int z=0;z<length();z++) {
            var a=min.offset(x,0,z);
            for(int y=Clearing.top(w,a.getX(),a.getZ());y>=s.bottom();y--) {
                var state=w.getBlockState(a.atY(y));
                if(state.isAir()) continue;
                if(!Clearing.allowed(state)) break;
                counts.merge(state.getBlock(),1,Integer::sum);
            }
        }
        chosen.retainAll(counts.keySet());recount();
        if(counts.isEmpty()) error="Нет доступных блоков";
    }
    void recount() {
        targets.clear();screen.confirm=false;
        var w=Minecraft.getInstance().level;
        var s=spec();
        for(int x=0;x<s.width();x++) for(int z=0;z<s.length();z++) {
            var a=s.corner().offset(x,0,z);
            for(int y=Clearing.top(w,a.getX(),a.getZ());y>=s.bottom();y--) {
                var q=a.atY(y);var state=w.getBlockState(q);
                if(state.isAir()) continue;
                if(!chosen.contains(state.getBlock())) break;
                targets.add(q);
            }
        }
    }
    void submit(boolean cancel) {
        if(!screen.confirm) {screen.confirm=true;return;}
        screen.confirm=false;screen.pending=true;
        PacketDistributor.sendToServer(new ColonyPlan.Request(screen.session,screen.hall,
            cancel?ColonyPlan.CANCEL_DIG:ColonyPlan.DIG,screen.hall,"","",0,List.of(),null,cancel?null:spec()));
    }
    void side(GuiGraphics g,int x,int w) {
        var s=screen;
        s.button(g,x,31,w,"<  К постройкам",false,()->s.reset(CATALOG));
        if(!status.isBlank()) {
            s.text(g,"Расчистка",x,57,GOLD,w);
            s.text(g,status,x,73,MINT,w);
            s.button(g,x,93,w,s.confirm?"Подтвердить отмену":"Отменить расчистку",s.confirm,s.pending?null:()->submit(true));
            return;
        }
        s.text(g,"ЛКМ • выделить до 16×16",x,54,MINT,w);
        s.button(g,x,68,20,"−",false,depth>1?()->{depth--;scan();}:null);
        s.button(g,x+w-20,68,20,"+",false,depth<Clearing.DEPTH?()->{depth++;scan();}:null);
        s.text(g,"Слоёв: "+depth+" / 8",x+26,73,TEXT,w-48);
        if(start==null || dragging) {
            s.text(g,"Высота от верхнего блока",x,95,TEXT,w);
            s.text(g,"Листья не учитываются",x,110,MUTED,w);
            s.text(g,"Нужен свободный строитель",x,132,GOLD,w);
            s.text(g,"Инструменты из его запаса",x,147,MUTED,w);
            return;
        }
        s.text(g,width()+" × "+length()+"   Y "+top+" … "+(top-depth+1),x,91,GOLD,w);
        if(!error.isEmpty()) {s.text(g,error,x,110,RED,w);return;}
        s.button(g,x,104,w,(s.confirm?"Подтвердить":"Расчистить")+" • "+targets.size()+" бл.",s.confirm,
                targets.isEmpty()||s.pending?null:()->submit(false));
        s.text(g,"Выберите типы сверху вниз",x,126,MUTED,w);
        var list=new ArrayList<>(counts.keySet());
        s.list(g,141,list.size(),18);
        for(int i=s.scroll;i<Math.min(s.scroll+s.rows,s.total);i++) {
            var block=list.get(i);
            s.row(g,141+18*(i-s.scroll),block.getName().getString(),"×"+counts.get(block),chosen.contains(block),()->{
                if(!chosen.add(block)) chosen.remove(block);
                recount();
            });
        }
    }
    private int x(int x) {return (int)Math.round(screen.cam.screenX(x,0));}
    private int z(int z) {return (int)Math.round(screen.cam.screenY(0,0,z));}
    void overlay(GuiGraphics g) {
        if(start==null) return;
        var min=BlockPos.min(start,end);
        int a=x(min.getX()),b=z(min.getZ()),u=x(min.getX()+width()),v=z(min.getZ()+length());
        g.fill(a,b,u,v,0x444cc8ba);
        if(status.isEmpty()) for(var q:targets) g.fill(x(q.getX()),z(q.getZ()),x(q.getX()+1),z(q.getZ()+1),0x66ff9a37);
        g.renderOutline(a,b,u-a,v-b,error.isEmpty()?MINT:RED);
        screen.text(g,width()+" × "+length(),a,b-11,TEXT,90);
    }
}
