package ru.colonyplan;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.Item;
import java.util.*;

final class BuildingBadges {
    private static final ResourceLocation ART=ResourceLocation.fromNamespaceAndPath("colonyplan","textures/gui/badges.png");
    private record Badge(Survey.Building building,int x,int y,int dx,int dy){
        boolean hit(double u,double v){return Math.abs(u-x)<=9 && Math.abs(v-y)<=9 || u>=x+3 && u<x+12 && v>=y+2 && v<y+12;}
    }
    private final List<Badge> visible=new ArrayList<>();
    void layout(PlannerScreen s){
        visible.clear();
        if(s.data==null || s.tab==PlannerScreen.GUARDS || s.tab==PlannerScreen.CAMPS || s.plan!=null || s.cam.overhead)return;
        for(var b:s.data.buildings()){
            if(s.selected!=null && s.selected.pos().equals(b.pos()) && s.showModel)continue;
            int x=s.px(b.pos()),y=s.py(b.pos());
            if(!s.overMap(x,y))continue;
            search:for(int r=0;r<=4;r++)for(int j=-r;j<=r;j++)for(int i=-r;i<=r;i++){
                if(Math.max(Math.abs(i),Math.abs(j))!=r)continue;
                int u=x+i*22,v=y+j*22;
                if(!s.overMap(u,v) || occupied(u,v,21,21))continue;
                visible.add(new Badge(b,u,v,x-u,y-v));
                break search;
            }
        }
    }
    boolean occupied(int x,int y,int w,int h){
        for(var b:visible)if(Math.abs(x-b.x)<w && Math.abs(y-b.y)<h)return true;
        return false;
    }
    Survey.Building at(double x,double y){
        for(var b:visible)if(b.hit(x,y))return b.building;
        return null;
    }
    private static int glyph(String type){
        return switch(type){
            case "townhall"->0;
            case "citizen","residence","house"->1;
            case "guardtower","barrackstower","gatehouse"->2;
            case "builder"->3;
            case "tavern"->4;
            case "farmer","farm","field"->5;
            case "lumberjack","forester"->6;
            case "warehouse"->7;
            case "barracks","combatacademy"->8;
            case "hospital"->9;
            case "school","library","university"->10;
            case "miner","mine"->11;
            default->-1;
        };
    }
    private static Item item(String type){
        return switch(type){
            case "baker","bakery"->Items.BREAD;
            case "blacksmith"->Items.ANVIL;
            case "sawmill"->Items.IRON_AXE;
            case "deliveryman","courier"->Items.LEATHER_BOOTS;
            case "postbox","mailbox"->Items.PAPER;
            case "cook","restaurant"->Items.MUSHROOM_STEW;
            case "kitchen"->Items.COOKED_CHICKEN;
            case "fisherman"->Items.COD;
            case "archery","archeryrange"->Items.BOW;
            case "fletcher"->Items.ARROW;
            case "alchemist"->Items.BREWING_STAND;
            case "enchanter"->Items.ENCHANTED_BOOK;
            case "smeltery"->Items.IRON_INGOT;
            case "stonesmeltery"->Items.BRICK;
            case "stonemason"->Items.STONECUTTER;
            case "shepherd"->Items.SHEARS;
            case "chickenherder"->Items.EGG;
            case "cowboy"->Items.MILK_BUCKET;
            case "swineherder"->Items.PORKCHOP;
            case "rabbithutch"->Items.RABBIT_FOOT;
            case "stable"->Items.SADDLE;
            case "beekeeper"->Items.HONEYCOMB;
            case "plantation"->Items.SUGAR_CANE;
            case "mechanic"->Items.PISTON;
            case "florist"->Items.POPPY;
            case "dyer"->Items.BLUE_DYE;
            case "glassblower"->Items.GLASS_BOTTLE;
            case "composter"->Items.COMPOSTER;
            case "mysticalsite"->Items.AMETHYST_SHARD;
            case "netherworker"->Items.NETHERRACK;
            case "graveyard"->Items.SOUL_LANTERN;
            case "concretemixer"->Items.WATER_BUCKET;
            case "crusher"->Items.GRAVEL;
            case "sifter"->Items.FLINT;
            default->Items.OAK_DOOR;
        };
    }
    static void icon(GuiGraphics g,String type,int x,int y,int edge,boolean hover){
        g.fill(x-9,y-9,x+9,y+9,0xff301910);
        g.fillGradient(x-7,y-7,x+7,y+7,hover?0xff965839:0xff673a29,0xff311d17);
        g.renderOutline(x-8,y-8,16,16,edge);
        int k=glyph(type);
        if(k>=0){
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            g.blit(ART,x-6,y-6,k*12f,0f,12,12,144,12);
            RenderSystem.disableBlend();
        }else{
            g.pose().pushPose();g.pose().translate(x-6,y-6,0);g.pose().scale(.75f,.75f,1);
            g.renderItem(item(type).getDefaultInstance(),0,0);
            g.pose().popPose();
        }
    }
    static void arrow(GuiGraphics g,int x,int y){
        for(int i=-4;i<=4;i++){
            int top=y+Math.abs(i);
            g.fill(x+i,top-1,x+i+1,top+4,0xff174626);
            g.fill(x+i,top,x+i+1,top+2,0xff84ef62);
            g.fill(x+i,top+2,x+i+1,top+3,0xff42a548);
        }
    }
    void draw(PlannerScreen s,GuiGraphics g){
        var font=Minecraft.getInstance().font;
        for(var mark:visible){
            int d=Math.max(Math.abs(mark.dx),Math.abs(mark.dy));
            for(int i=1;i<=d;i+=2){
                int x=mark.x+mark.dx*i/d,y=mark.y+mark.dy*i/d;
                g.fill(x,y,x+1,y+1,0xffffda8e);
            }
        }
        for(var mark:visible){
            var b=mark.building;
            int x=mark.x,y=mark.y;
            boolean hover=mark.hit(s.mx,s.my)&&s.overMap(s.mx,s.my);
            if(hover)s.tip=PlannerScreen.tr(b.name())+"  /  ур. "+b.level();
            int edge=hover?0xffffffff:b.ordered()?0xff8dffbb:0xffe6b66e;
            icon(g,b.type(),x,y,edge,hover);
            if(s.upgrades && b.upgradeable())arrow(g,x-7,y-12);
            var str=Integer.toString(b.level());
            int w=(int)Math.ceil(font.width(str)*.75)+4;
            g.fill(x+3,y+2,x+3+w,y+12,0xff321c14);
            g.renderOutline(x+3,y+2,w,10,edge);
            g.pose().pushPose();g.pose().translate(x+5,y+4,0);g.pose().scale(.75f,.75f,1);
            g.drawString(font,str,0,0,0xfffff1bc,false);g.pose().popPose();
        }
    }
}
