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
    int sizeX=10,sizeZ=10,focus,highest;
    String input="";
    boolean replace;
    private final Map<Block,Integer> counts=new LinkedHashMap<>();
    private final Set<Block> chosen=new LinkedHashSet<>();
    private final Set<Block> excluded=new HashSet<>();
    private final List<BlockPos> targets=new ArrayList<>();
    ClearPanel(PlannerScreen s) {screen=s;}
    void enter() {
        screen.reset(CATALOG);screen.cam.overhead=true;
        excluded.clear();
        start=end=null;depth=1;focus=0;sizeX=sizeZ=10;error="";counts.clear();chosen.clear();targets.clear();
    }
    BlockPos point(double x,double y) {
        return BlockPos.containing(screen.cam.worldX(x,y,0),0,screen.cam.worldZ(x,y,0));
    }
    void begin(double x,double y) {
        focus=0;
        var q=point(x,y);
        var w=Minecraft.getInstance().level;
        if(!w.getChunkSource().hasChunk(q.getX()>>4,q.getZ()>>4)) {
            start=null;error="Чанк не загружен";screen.confirm=false;return;
        }
        top=Clearing.top(w,q.getX(),q.getZ());
        start=q.atY(top);
        scan();
    }
    void edit(int axis){
        focus=axis;replace=true;input=Integer.toString(axis==1?sizeX:sizeZ);
        screen.confirm=false;
    }
    boolean key(int key){
        if(focus==0)return false;
        if(key==258){edit(3-focus);return true;}
        if(key==256 || key==257 || key==335){focus=0;return true;}
        if(key==259 || key==261){
            input=replace||input.isEmpty()?"":input.substring(0,input.length()-1);
            replace=false;update();
        }
        return true;
    }
    void type(char c){
        if(c<'0'||c>'9')return;
        if(replace)input="";
        replace=false;
        if(input.length()<2)input+=c;
        update();
    }
    void update(){
        int n=input.isEmpty()?0:Integer.parseInt(input);
        if(n<1||n>Clearing.SIDE){input="";screen.say("Размер от 1 до 16");return;}
        if(focus==1)sizeX=n;else sizeZ=n;
        scan();
    }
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
        end=start.offset(sizeX-1,0,sizeZ-1);
        var min=start;
        highest=top;
        for(int x=0;x<width();x++) for(int z=0;z<length();z++) {
            var a=min.offset(x,0,z);
            if(!w.getChunkSource().hasChunk(a.getX()>>4,a.getZ()>>4)) {error="Часть карты не загружена";return;}
            highest=Math.max(highest,Clearing.surface(w,a.getX(),a.getZ()));
        }
        var s=spec();
        for(var b:screen.data.buildings()) {
            if(b.max().getX()>=min.getX() && b.min().getX()<min.getX()+width() &&
               b.max().getZ()>=min.getZ() && b.min().getZ()<min.getZ()+length() &&
               b.max().getY()>=s.bottom() && b.min().getY()<=highest) {error="Пересечение со зданием";return;}
        }
        for(int x=0;x<width();x++) for(int z=0;z<length();z++) {
            var a=min.offset(x,0,z);
            for(int y=Clearing.surface(w,a.getX(),a.getZ());y>=s.bottom();y--) {
                var state=w.getBlockState(a.atY(y));
                if(state.isAir()) continue;
                if(!Clearing.allowed(state)) break;
                counts.merge(state.getBlock(),1,Integer::sum);
            }
        }
        chosen.clear();chosen.addAll(counts.keySet());chosen.removeAll(excluded);recount();
        if(counts.size()>64)error="Слишком много типов";
        if(counts.isEmpty()) error="Нет доступных блоков";
    }
    void recount() {
        targets.clear();screen.confirm=false;
        var w=Minecraft.getInstance().level;
        var s=spec();
        for(int x=0;x<s.width();x++) for(int z=0;z<s.length();z++) {
            var a=s.corner().offset(x,0,z);
            for(int y=Clearing.surface(w,a.getX(),a.getZ());y>=s.bottom();y--) {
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
        s.text(g,"ЛКМ • левый верхний угол",x,54,MINT,w);
        int half=(w-4)/2;
        s.button(g,x,67,half,"X  "+(focus==1?input+"|":sizeX),focus==1,()->edit(1));
        s.button(g,x+half+4,67,half,"Z  "+(focus==2?input+"|":sizeZ),focus==2,()->edit(2));
        s.button(g,x,88,20,"−",false,depth>1?()->{depth--;scan();}:null);
        s.button(g,x+w-20,88,20,"+",false,depth<Clearing.DEPTH?()->{depth++;scan();}:null);
        s.text(g,"Глубже на "+(depth-1),x+26,93,TEXT,w-48);
        if(start==null) {
            s.text(g,error.isEmpty()?"Введите X и Z от 1 до 16":error,x,114,error.isEmpty()?TEXT:RED,w);
            s.text(g,"Сверху до выбранного Y",x,130,GOLD,w);
            s.text(g,"Включая кроны и стволы",x,146,MUTED,w);
            return;
        }
        s.text(g,"Y "+highest+" → "+(top-depth+1)+" включительно",x,111,GOLD,w);
        if(!error.isEmpty()) {s.text(g,error,x,130,RED,w);return;}
        s.button(g,x,125,w,(s.confirm?"Подтвердить":"Расчистить")+" • "+targets.size()+" бл.",s.confirm,
                targets.isEmpty()||s.pending?null:()->{focus=0;submit(false);});
        s.text(g,"Убирать сверху вниз",x,148,MUTED,w);
        var list=new ArrayList<>(counts.keySet());
        s.list(g,162,list.size(),18);
        for(int i=s.scroll;i<Math.min(s.scroll+s.rows,s.total);i++) {
            var block=list.get(i);
            s.row(g,162+18*(i-s.scroll),block.getName().getString(),"×"+counts.get(block),chosen.contains(block),()->{
                if(chosen.remove(block))excluded.add(block);
                else {chosen.add(block);excluded.remove(block);}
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
        g.renderOutline(a,b,x(min.getX()+1)-a,z(min.getZ()+1)-b,0xffffde69);
        g.fill(a,b-13,a+98,b-1,0xdb412717);
        screen.text(g,width()+" × "+length()+"   Y "+top,a+3,b-11,BG,94);
    }
}
