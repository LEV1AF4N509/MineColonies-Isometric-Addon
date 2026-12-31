package ru.colonyplan;

import com.mojang.logging.LogUtils;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;
import java.util.*;
import static ru.colonyplan.ColonyPlan.*;

final class PlannerScreen extends Screen {
    static final int CITY=0, CATALOG=1, GUARDS=2,CAMPS=3;
    final CampPanel camps=new CampPanel(this);
    static final int TEXT=0xff301e13, MUTED=0xff67503b, GOLD=0xff854315, MINT=0xff28602b,
            BG=0xfffff5db, PANEL=0xfff7e8c7, ACTIVE=0xffe6c286, RED=0xff982d21;
    static final int BINDING=0xff572523, BRASS=0xffbc8d4a;
    final IsoCamera cam=new IsoCamera();
    final ClearPanel clearing=new ClearPanel(this);
    BlockPos hall;
    private boolean locateHall;
    final int session=new Random().nextInt();
    IsometricMap map;
    Survey data;
    Survey.Building selected;
    final Set<Integer> group=new LinkedHashSet<>();
    Blueprints.Plan plan;
    Blueprints.Preview preview;
    List<Blueprints.Material> materials;
    List<String> styles;
    List<Blueprints.Plan> plans=List.of();
    private List<Blueprints.Plan> catalogPlans=List.of();
    private final Map<net.minecraft.world.item.Item,Integer> owned=new HashMap<>();
    private int inventoryVersion=-1;
    boolean collapsed;
    int sortMode;
    boolean upgrades;
    private int cityScroll;
    private double cityX,cityY,cityZ,cityZoom;
    private List<Survey.Building> buildings=List.of();
    private final UnitOutline outlines=new UnitOutline();
    int tab, rail, style, scroll, rows, total, ticks, responseTick, serial, catalogId, noticeUntil;
    int level, rotation, mx, my, startX, startY;
    BlockPos anchor;
    int lift;
    String siteError="";
    void siteFailure(String reason) {
        siteError=reason; confirm=false;placed=false;held.clear();hits.clear();noticeUntil=0;
    }
    void fitSite() {
        if(!placed||plan==null||preview==null||pending)return;
        checked=null;checkSite();
        if(conflicts.overlaps().isEmpty())return;
        confirm=false;
        var free=Conflicts.nearest(minecraft.level,preview,anchor,data,hall);
        if(free==null) {
            siteFailure("В радиусе "+Conflicts.RANGE+" блоков на этой высоте нет свободного участка. Выберите другое место.");
            return;
        }
        anchor=free;checkSite();
        say("Макет сдвинут за границу здания • "+coords(anchor));
        if(!overMap(px(anchor),py(anchor)))center(anchor);
    }
    boolean waterSurface;
    int placementLift(int offset) {
        return waterSurface ? Math.max(0,offset) : offset;
    }
    void pickSurface(BlockPos surface) {
        // Some blueprints put the hut below grade. Keep it dry on open water.
        waterSurface=minecraft.level.getBlockState(surface.below()).is(net.minecraft.world.level.block.Blocks.WATER);
        anchor=surface.above(placementLift(lift));
    }
    BlockPos checked;
    Conflicts conflicts=Conflicts.NONE;
    boolean highlight=true;
    private boolean upgradeHighlight;
    private final Set<KeyMapping> held=new HashSet<>();
    private long rotatedAt;
    private double prevX,prevY;
    private boolean rightClick;
    private double pressX,pressY;
    UUID focusEnemy;
    BlockPos waypoint;
    int commandTick;
    final BuildingBadges badges=new BuildingBadges();
    final Portraits portraits=new Portraits();
    record Pin(Survey.Enemy enemy,Survey.Guard guard,BlockPos pos,int entityId,String role,String hint,int x,int y,boolean labels,boolean close,
               double exactX,double exactY,int baseX,int baseY) {
        boolean hit(double u,double v) {
            return close && Math.abs(baseX-u)<=10 && Math.abs(baseY-v)<=16 ||
                Math.abs(x-u)<=(close?15:10) && Math.abs(y-v)<=(close?18:10) ||
                labels && Math.abs(x-u)<=21 && v>=y-(close?28:20) && v<y-10;
        }
        int color(){return enemy!=null?0xffff6956:guard==null?0xff80caff:guard.loaded()?0xff7fe8a6:0xffc2b9ae;}
    }
    final List<Pin> pins=new ArrayList<>();
    private final Map<Integer,Survey.Resident> civilians=new HashMap<>();
    private static final class Motion {
        net.minecraft.world.phys.Vec3 position;
        double dx,dy;
        long time;
    }
    private final Map<Long,Motion> tracks=new HashMap<>();
    private long frame;
    void layoutEnemies() {
        badges.layout(this);
        pins.clear();
        civilians.clear();
        if(data==null || !guardMarkers()) {tracks.clear();return;}
        frame=System.nanoTime();
        tracks.values().removeIf(t->frame-t.time>1_000_000_000L);
        int n=data.guards().size()+data.enemies().size()+data.allies().size()+data.residents().size();
        boolean labels=cam.zoom>=4 && n<=Math.max(8,rail*(height-50)/1900);
        Set<Long> cells=new HashSet<>();
        for(var a:data.guards()) locate(cells,a.pos(),null,a,a.entityId(),a.job(),a.name(),labels);
        if(tab==GUARDS || tab==CAMPS || data.raid()) {
            var sorted=new ArrayList<>(data.enemies());
            sorted.sort(Comparator.comparing((Survey.Enemy e)->!e.id().equals(focusEnemy)).thenComparing(Survey.Enemy::id));
            for(var e:sorted) locate(cells,e.pos(),e,null,e.entityId(),e.role(),e.name()+" "+(int)Math.ceil(e.hp())+" HP / ПКМ — атака",labels);
            for(var a:data.allies()) locate(cells,a.pos(),null,null,a.entityId(),a.job(),"Союзник • "+a.colony()+" / "+a.name()+" "+(int)Math.ceil(a.hp())+" HP",labels);
        }
        for(var r:data.residents()){
            civilians.put(r.entityId(),r);
            String hint=r.name()+" • "+(int)Math.ceil(r.health())+" HP";
            if(tab==GUARDS && !group.isEmpty())hint+=" / ПКМ — сопровождать";
            locate(cells,r.pos(),null,null,r.entityId(),"resident:"+r.job(),hint,labels);
        }
    }
    void locate(Set<Long> cells,BlockPos p,Survey.Enemy enemy,Survey.Guard guard,int entity,String job,String hint,boolean labels) {
        // Server surveys identify units and supply stats. Interpolate the client entity
        // every frame, falling back to filtered snapshots outside tracking distance.
        long key=guard!=null?-(long)guard.id()-1:Integer.toUnsignedLong(entity);
        var m=tracks.computeIfAbsent(key,k->new Motion());
        double dt=Math.min(.5,(frame-m.time)*1e-9);
        var live=entity<0?null:minecraft.level.getEntity(entity);
        boolean tracked=live instanceof net.minecraft.world.entity.LivingEntity && live.isAlive()
                && (enemy==null || enemy.id().equals(live.getUUID()));
        if(enemy!=null && live!=null && !tracked)return;
        var target=tracked?live.getPosition(minecraft.getTimer().getGameTimeDeltaPartialTick(false)):
                net.minecraft.world.phys.Vec3.atBottomCenterOf(p);
        if(m.position==null || m.position.distanceToSqr(target)>144 || dt>=.5) m.position=target;
        else m.position=m.position.lerp(target,1-Math.exp(-dt*(tracked?34:5)));
        m.time=frame;
        var v=tracked && UnitModels.closeUp(cam)?target:m.position;
        double sx=cam.screenX(v.x,v.z),sy=cam.screenY(v.x,v.y+(tracked?live.getBbHeight()*.5:1),v.z);
        int x=(int)Math.round(sx),y=(int)Math.round(sy);
        if(!overMap(x,y)) return;
        boolean close=UnitModels.closeUp(cam);
        // Only portraits need a displaced pin. A model's selection and hit area
        // must stay on the interpolated entity even in a tight melee.
        if(close && tracked) {
            m.dx=m.dy=0;
            pins.add(new Pin(enemy,guard,p,entity,Portraits.role(job),hint,x,y,labels,true,sx,sy,x,y));
            return;
        }
        int w=labels?48:close?34:24,h=close?50:labels?36:24;
        // Prefer a small vertical displacement to long diagonal leader lines.
        for(int ring=0;ring<=8;ring++) for(int step=0;step<=ring*2;step++) for(int sign=-1;sign<=1;sign+=2) {
            int dx=(step%2==0?1:-1)*((step+1)/2);
            int dy=sign*(ring-Math.abs(dx));
            if(dy==0 && sign>0)continue;
            int a=Math.clamp(x+dx*w,w/2,rail-w/2),b=Math.clamp(y+dy*h,close?54:labels?46:37,height-(close?39:31));
            long cell=((long)(a/(w/2))<<32)+(b/(h/2));
            if(cells.contains(cell) || badges.occupied(a,b,labels?35:22,labels?33:22))continue;
            for(int i=-1;i<=1;i++) for(int j=-1;j<=1;j++) cells.add(cell+((long)i<<32)+j);
            double blend=1-Math.exp(-dt*13);
            m.dx+=(a-x-m.dx)*blend;
            m.dy+=(b-y-m.dy)*blend;
            double u=sx+m.dx,vv=sy+m.dy;
            // A portrait should not travel through another pin when the camera zooms.
            if(badges.occupied((int)u,(int)vv,labels?35:22,labels?33:22)
                    || Math.abs(u-a)>w*.35 || Math.abs(vv-b)>h*.35){
                m.dx=a-x;m.dy=b-y;u=a;vv=b;
            }
            pins.add(new Pin(enemy,guard,p,entity,Portraits.role(job),hint,(int)Math.round(u),(int)Math.round(vv),
                    labels,close,u,vv,x,y));return;
        }
        // A crowded label grid must never suppress the model, portrait or hit target.
        pins.add(new Pin(enemy,guard,p,entity,Portraits.role(job),hint,x,y,false,close,sx,sy,x,y));
    }
    private void segment(GuiGraphics g,double x,double y,double u,double v,int color,boolean guide) {
        double len=Math.hypot(u-x,v-y);
        if(len<.5 || Math.min(x,u)>rail || Math.max(x,u)<0 || Math.min(y,v)>height || Math.max(y,v)<0) return;
        var pose=g.pose();
        pose.pushPose();
        pose.translate(x,y,0);
        pose.mulPose(com.mojang.math.Axis.ZP.rotation((float)Math.atan2(v-y,u-x)));
        int n=(int)Math.ceil(len);
        if(guide) {
            double along=-(x*(u-x)+y*(v-y))/len;
            int range=rail+height;
            for(int i=Math.max(0,((int)along-range)/7*7);i<Math.min(n,along+range);i+=7) {
                g.fill(i,-1,Math.min(i+4,n),2,0xa8101923);
                g.fill(i,0,Math.min(i+4,n),1,color);
            }
        } else {
            g.fill(0,-1,n,2,0xb0101923);
            g.fill(0,0,n,1,color);
        }
        if(n>=22) {
            int mid=n/2;
            for(int k=0;k<4;k++) {
                g.fill(mid-k,k,mid-k+2,k+1,color);
                g.fill(mid-k,-k,mid-k+2,1-k,color);
            }
        }
        pose.popPose();
    }

    void routes(GuiGraphics g) {
        if(tab!=GUARDS && tab!=CAMPS) return;
        for(var guard:data.guards()) {
            var r=guard.route();
            if(r==null || !r.ordered() && !group.contains(guard.id())) continue;
            int color=r.enemy()!=null?0xffff6554:!r.escort().isEmpty()?0xff77e4c4:r.ordered()?0xffffd485:0xff77e4c4;
            double x=px(guard.pos()),y=py(guard.pos());
            double u=px(r.goal()),v=py(r.goal());
            for(var pin:pins) {
                if(pin.guard==guard) {x=pin.baseX;y=pin.baseY;}
                if(pin.enemy!=null && pin.enemy.id().equals(r.enemy())) {u=pin.baseX;v=pin.baseY;}
            }
            boolean contact=r.enemy()!=null && Math.hypot(x-u,y-v)<cam.zoom*2.2;
            if(contact)continue;
            for(var node:r.nodes()) {
                double nx=px(node),ny=py(node);
                segment(g,x,y,nx,ny,color,false);
                x=nx;y=ny;
            }
            segment(g,x,y,u,v,color,true);
            if(r.enemy()==null && r.escort().isEmpty() && overMap(u,v)) {
                int a=(int)u,b=(int)v;
                g.fill(a-5,b-5,a+6,b+6,0xa0101923);
                g.renderOutline(a-5,b-5,11,11,color);
                g.fill(a-2,b,a+3,b+1,color);g.fill(a,b-2,a+1,b+3,color);
            }
        }
    }
    private final Set<Integer> rendered=new HashSet<>();
    private void models(GuiGraphics g) {
        rendered.clear();
        if(UnitModels.closeUp(cam)) for(var pin:pins)
            if(UnitModels.draw(g,cam,pin.entityId)) rendered.add(pin.entityId);
    }
    void units(GuiGraphics g) {
        if(!rendered.isEmpty()) {
            Map<Integer,List<Integer>> groups=new LinkedHashMap<>();
            for(var pin:pins) if(rendered.contains(pin.entityId)) {
                boolean selected=pin.guard!=null?group.contains(pin.guard.id()):
                    pin.enemy!=null && pin.enemy.id().equals(focusEnemy);
                int color=selected?(pin.enemy!=null?0xffffd247:0xffffffff):pin.color();
                groups.computeIfAbsent(color,k->new ArrayList<>()).add(pin.entityId);
            }
            outlines.draw(g,cam,groups);
        }
        for(var pin:pins) {
            int x=pin.baseX,y=pin.baseY;
            int n=Math.max(Math.abs(x-pin.x),Math.abs(y-pin.y));
            for(int k=0;k<n;k+=2) {
                int u=x+(pin.x-x)*k/n,v=y+(pin.y-y)*k/n;
                g.fill(u,v,u+1,v+1,pin.color());
            }
        }
        var captions=new ArrayList<int[]>();
        for(var pin:pins) {
            int x=pin.x,y=pin.y;
            boolean hover=pin.hit(mx,my) && overMap(mx,my);
            boolean selected=pin.guard!=null?group.contains(pin.guard.id()):
                    pin.enemy!=null && pin.enemy.id().equals(focusEnemy);
            if(rendered.contains(pin.entityId)) {
                int color=selected?(pin.enemy!=null?0xffffd247:0xffffffff):pin.color();
                g.fill(x-8,y+15,x+8,y+17,pin.color());
                if(hover || selected && pin.enemy!=null) g.renderOutline(x-15,y-18,30,36,color);
                if(pin.labels||hover||selected) {
                    int half=(int)Math.ceil(font.width(pin.role)*.33)+3;
                    int cy=y-8;
                    for(int i=0;i<6 && cy>=45;i++,cy-=9){
                        boolean free=true;
                        for(var other:captions)if(Math.abs(other[0]-x)<half+other[2] && Math.abs(other[1]-cy)<9){free=false;break;}
                        if(free){captions.add(new int[]{x,cy,half});Portraits.label(g,pin.role,x,cy,color);break;}
                    }
                }
                y+=8;
            } else portraits.draw(g,pin.entityId,pin.role,x,y,pin.color(),selected,pin.enemy!=null,pin.labels||hover||selected,civilians.containsKey(pin.entityId));
            if(pin.guard!=null && pin.guard.loaded()) {
                var a=pin.guard;
                g.fill(x-8,y+10,x+8,y+12,BG);
                g.fill(x-8,y+10,x-8+(int)(16*Math.clamp(a.health()/Math.max(1,a.maxHealth()),0f,1f)),y+12,MINT);
            }
            var resident=civilians.get(pin.entityId);
            if(resident!=null){
                g.fill(x-8,y+10,x+8,y+12,BG);
                g.fill(x-8,y+10,x-8+(int)(16*Math.clamp(resident.health()/Math.max(1,resident.maxHealth()),0f,1f)),y+12,0xff338ab7);
            }
            if(hover) tip=pin.hint+" / "+pin.role;
        }
    }
    boolean selecting, pending, confirm, loading, indexing, showModel=true, placed;
    String notice="", tip="";
    final List<Hit> hits=new ArrayList<>();
    record Hit(int x,int y,int w,int h,Runnable act) {
        boolean has(double px,double py) {return px>=x && px<x+w && py>=y && py<y+h;}
    }
    PlannerScreen(BlockPos hall) {
        this(hall,false);
    }
    PlannerScreen(BlockPos hall,boolean locateHall) {
        super(Component.literal("Изометрия"));
        this.hall=hall;
        this.locateHall=locateHall;
        center(hall);
    }
    void center(BlockPos p) {
        cam.x=p.getX()+.5; cam.y=p.getY()+3; cam.z=p.getZ()+.5;
    }
    @Override public boolean isPauseScreen() {return false;}
    @Override protected void init() {
        resizeMap();
        if(map==null) {
            map=new IsometricMap();
            styles=Blueprints.packs();
            cam.zoom=Math.clamp(rail/95.0,2.4,6);
            poll();
        }
    }
    private void resizeMap() {
        rail=collapsed?width:width-Math.clamp(width/3,158,213);
        cam.midX=rail*.5; cam.midY=height*.5;
    }
    @Override public void removed() {
        serial++; catalogId++;
        held.clear();
        if(map!=null) map.close();
        outlines.close();
        map=null;
    }
    void poll() {
        PacketDistributor.sendToServer(new Request(session,hall,locateHall?OPEN:VIEW,hall,"","",0));
    }
    @Override public void tick() {
        if(minecraft.player==null || !minecraft.player.isAlive() || minecraft.player.isSpectator()) {
            onClose(); return;
        }
        if(++ticks%(tab==GUARDS || tab==CAMPS || data!=null && data.raid()?10:30)==0) poll();
        if(ticks%20==0 && preview!=null) checked=null;
        if(data!=null)map.update(this);
        if(ticks-responseTick>200) {
            minecraft.player.displayClientMessage(Component.literal("Нет ответа от ратуши"),false);
            onClose();
        }
    }
    void say(String s) {notice=s; noticeUntil=ticks+115;}
    Survey.Building find(BlockPos pos) {
        return data.buildings().stream().filter(b->b.pos().equals(pos)).findFirst().orElse(null);
    }
    void receive(Response a) {
        if(session!=a.session()) return;
        responseTick=ticks;
        if(a.command()) pending=false;
        if(a.command() && (a.message().startsWith("Атака невозможна") || a.message().equals("Нет доступных стражников")
                || a.message().equals("Враг больше недоступен")))focusEnemy=null;
        if(!a.message().isEmpty()) say(a.message());
        if(a.command() && plan!=null && a.message().contains("пересекается с другим зданием"))
            siteFailure(a.message()+" Выберите место заново.");
        if(a.survey()==null) {
            if(!a.command()) {
                minecraft.player.displayClientMessage(Component.literal(a.message()),false);
                onClose();
            }
            return;
        }
        if(locateHall) {hall=a.hall();locateHall=false;}
        boolean first=data==null;
        boolean recheck=placed && plan!=null && data!=null && !data.buildings().equals(a.survey().buildings());
        data=a.survey();
        if(focusEnemy!=null && data.enemies().stream().noneMatch(e->e.id().equals(focusEnemy))) focusEnemy=null;
        if(clearing.status.isEmpty()!=a.clearing().isEmpty() && cam.overhead) {
            confirm=false;clearing.start=null;clearing.focus=0;
        }
        clearing.status=a.clearing();
        sortBuildings();
        if(first) {
            var town=find(hall);
            if(town!=null) style=Math.max(0,styles.indexOf(town.pack()));
        }
        group.removeIf(id -> data.guards().stream().noneMatch(g -> g.id()==id));
        if(selected!=null) {
            var b=find(selected.pos());
            if(b==null) reset(CITY);
            else if(b.level()!=selected.level() || !b.path().equals(selected.path())) select(b);
            else selected=b;
        } else if(a.command() && plan!=null && placed && find(anchor)!=null) select(find(anchor));
        if(recheck && !a.command() && !pending)fitSite();
    }
    void clearPreview() {
        serial++; preview=null; materials=null; loading=confirm=false; showModel=true;
        checked=null; conflicts=Conflicts.NONE;
        map.preview(null);
    }
    void reset(int mode) {
        boolean back=selected!=null && mode==CITY;
        if(selected!=null && cityZoom>0){
            cam.x=cityX;cam.y=cityY;cam.z=cityZ;cam.zoom=cityZoom;
        }
        if(mode!=CITY && upgrades){upgrades=false;sortBuildings();}
        siteError="";
        cam.overhead=false;clearing.focus=0;
        clearPreview();
        if(mode!=CAMPS || tab!=GUARDS)group.clear();
        if(mode==CAMPS)camps.chosen=null;
        tab=mode; selected=null; plan=null; anchor=null;
        scroll=back?cityScroll:0; selecting=placed=false;
        if(mode==CATALOG && !styles.isEmpty() && plans.isEmpty() && !indexing) catalog(0);
    }
    void catalog(int step) {
        style=Math.floorMod(style+step,styles.size());
        plans=catalogPlans=List.of(); scroll=0; indexing=true;
        int n=++catalogId;
        Blueprints.catalog(styles.get(style)).whenComplete((list,error)->{
            if(n!=catalogId) return;
            indexing=false;
            if(error==null) {catalogPlans=list;inventoryVersion=-1; prioritize();}
            else {say("Не удалось прочитать стиль"); LogUtils.getLogger().warn("Catalog",error);}
        });
    }
    private void prioritize() {
        if(minecraft.player==null) return;
        var inv=minecraft.player.getInventory();
        if(inventoryVersion==inv.getTimesChanged()) return;
        inventoryVersion=inv.getTimesChanged();
        owned.clear();
        for(int i=0;i<inv.getContainerSize();i++) {
            var stack=inv.getItem(i);
            if(!stack.isEmpty()) owned.merge(stack.getItem(),stack.getCount(),Integer::sum);
        }
        plans=catalogPlans.stream().sorted(Comparator.comparing(p->!owned.containsKey(p.hut()))).toList();
    }
    private void sortBuildings() {
        var source=upgrades?data.buildings().stream().filter(Survey.Building::upgradeable).toList():data.buildings();
        if(sortMode==0) {buildings=source;return;}
        var byLevel=Comparator.comparingInt(Survey.Building::level);
        buildings=source.stream().sorted(sortMode==1?byLevel:byLevel.reversed()).toList();
    }
    static String tr(String s) {return s.isBlank()?"—":Component.translatable(s).getString();}
    void select(Survey.Building b) {
        if(selected==null){
            cityScroll=scroll;
            cityX=cam.x;cityY=cam.y;cityZ=cam.z;cityZoom=cam.zoom;
        }
        upgradeHighlight=false;
        reset(CITY); selected=b; anchor=b.pos(); center(anchor);
        level=Math.max(1,Math.min(b.level()+1,b.maxLevel())); rotation=b.rotation().rotation().ordinal();
        loadModel();
    }
    void choose(Blueprints.Plan p) {
        reset(CATALOG); plan=p; level=1; rotation=0;lift=0;
        anchor=map.pick(cam,cam.midX,cam.midY,true);
        if(anchor==null) anchor=hall;
        pickSurface(anchor);
        loadModel();
    }
    void loadModel() {
        clearPreview();
        int n=serial;
        loading=true;
        var future=plan!=null ? Blueprints.load(plan,level,rotation) :
                Blueprints.load(selected.pack(),selected.path(),level,rotation,selected.rotation().isMirrored());
        future.whenComplete((p,error)->{
            if(n!=serial) return;
            loading=false;
            if(error!=null) {say("Схема недоступна для этого уровня"); LogUtils.getLogger().warn("Preview",error);return;}
            preview=p;
            if(plan!=null) {
                anchor=anchor.above(placementLift(p.lift())-placementLift(lift));
                lift=p.lift();
            }
            map.preview(p);
            if(selected!=null && showModel){
                var lo=p.min();var hi=p.max();
                cam.x=anchor.getX()+(lo.getX()+hi.getX()+1)*.5;
                cam.y=anchor.getY()+(lo.getY()+hi.getY()+1)*.5;
                cam.z=anchor.getZ()+(lo.getZ()+hi.getZ()+1)*.5;
                double span=Math.hypot(hi.getX()-lo.getX()+1,hi.getZ()-lo.getZ()+1);
                double tall=span*.58+(hi.getY()-lo.getY()+1)*.82;
                cam.zoom=Math.clamp(.78*Math.min(rail/span,(height-48)/tall),1.5,14.);
            }
            fitSite();
        });
    }
    void order() {
        if(pending || !confirm || preview==null || !siteError.isEmpty()) return;
        checked=null;
        checkSite();
        if(!conflicts.overlaps().isEmpty()){fitSite();return;}
        if(blocked()) {confirm=false;return;}
        if(plan!=null && (!placed || level!=1)) return;
        if(selected!=null && (selected.ordered() || level!=selected.level()+1)) return;
        confirm=false; pending=true;
        PacketDistributor.sendToServer(new Request(session,hall,plan==null?UPGRADE:PLACE,anchor,
                plan==null?"":plan.pack(),plan==null?"":plan.path(),rotation));
        say("Проверка заказа…");
    }
    boolean blocked() {
        return conflicts.occupied() || conflicts.unloaded() || !conflicts.overlaps().isEmpty();
    }
    void checkSite() {
        if(preview==null || anchor==null || anchor.equals(checked)) return;
        var current=Conflicts.scan(minecraft.level,preview,anchor,data,plan!=null);
        if(!current.equals(conflicts)) {
            conflicts=current;
            map.conflicts((plan!=null?highlight:upgradeHighlight)?current:Conflicts.NONE);
        }
        checked=anchor;
    }
    void guards(Survey.Guard g, boolean focus) {
        if(tab!=GUARDS) reset(GUARDS);
        if(!hasShiftDown()) group.clear();
        if(!group.add(g.id())) group.remove(g.id());
        if(focus) center(g.pos());
        scroll=0;
    }
    int px(BlockPos p) {return (int)Math.round(cam.screenX(p.getX()+.5,p.getZ()+.5));}
    int py(BlockPos p) {return (int)Math.round(cam.screenY(p.getX()+.5,p.getY()+1,p.getZ()+.5));}
    static String coords(BlockPos p) {return p.getX()+"  "+p.getY()+"  "+p.getZ();}
    void text(GuiGraphics g,String s,int x,int y,int color,int limit) {
        String label=font.width(s)>limit?font.plainSubstrByWidth(s,Math.max(1,limit-8))+"…":s;
        g.drawString(font,label,x,y,color,false);
        if(!label.equals(s) && mx>=x && mx<x+limit && my>=y && my<y+10) tip=s;
    }
    void button(GuiGraphics g,int x,int y,int w,String label,boolean active,Runnable act) {
        Hit h=new Hit(x,y,w,17,act);
        boolean hover=h.has(mx,my);
        if(act!=null) hits.add(h);
        g.fill(x,y,x+w,y+17,active?BINDING:hover?0xff8a5726:0xffb99563);
        g.fillGradient(x+1,y+1,x+w-1,y+16,act==null?0xffe8ddc4:hover?0xfffff9ce:active?0xff90453b:0xfffff7dd,
            act==null?0xffd9cdb6:hover?0xffeebb6f:active?0xff662c2a:0xfff1d29a);
        if(active)g.fill(x+2,y+15,x+w-2,y+16,BRASS);
        int start=x+Math.max(3,(w-font.width(label))/2);
        text(g,label,start,y+5,act==null?MUTED:active&&!hover?BG:TEXT,w-5);
    }
    void list(GuiGraphics g,int top,int count,int step) {
        total=count; rows=Math.max(1,(height-top-24)/step);
        scroll=Math.clamp(scroll,0,Math.max(0,total-rows));
        if(count>rows) {
            int x=rail+8,w=width-x-8;
            button(g,x,height-22,24,"<",false,scroll>0?()->scroll-=rows:null);
            button(g,width-32,height-22,24,">",false,scroll+rows<count?()->scroll+=rows:null);
            String range=(scroll+1)+"–"+Math.min(count,scroll+rows)+" / "+count;
            g.drawString(font,range,x+(w-font.width(range))/2,height-17,MUTED,false);
        }
    }
    void row(GuiGraphics g,int y,String s,String right,boolean active,Runnable act) {
        int x=rail+7,w=width-x-7;
        var h=new Hit(x,y,w,18,act); hits.add(h);
        g.fill(x,y,x+w,y+17,h.has(mx,my)?0xffeed198:active?ACTIVE:(y/18%2==0?PANEL:0xfffff4d8));
        if(active)g.fill(x,y,x+2,y+17,BINDING);
        text(g,s,x+5,y+5,TEXT,w-14-font.width(right));
        g.drawString(font,right,width-12-font.width(right),y+5,active?TEXT:GOLD,false);
    }
    private String hutType(Blueprints.Plan p){
        return net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(p.hut()).getPath().replaceFirst("^blockhut","");
    }
    private void hutRow(GuiGraphics g,int y,String type,String name,String value,boolean ready,boolean ordered,Runnable act){
        int x=rail+8,w=width-x-8;
        var hit=new Hit(x,y,w,23,act);
        hits.add(hit);
        boolean hover=hit.has(mx,my);
        g.fillGradient(x,y,x+w,y+23,hover?0xffffedb8:0xfffff8e5,hover?0xffefd094:0xfff7e6c6);
        g.fill(x,y+22,x+w,y+23,0xffd5b987);
        if(hover)g.fill(x,y,x+2,y+22,0xff95422c);
        BuildingBadges.icon(g,type,x+12,y+11,ordered?0xff8dffbb:0xffe6b66e,hover);
        int r=x+w-13,n=Math.max(9,font.width(value)/2+4);
        r-=n-9;
        text(g,name,x+26,y+7,TEXT,r-n-x-(ready?39:29));
        g.fill(r-n,y+4,r+n,y+19,ordered?0xff315634:0xff653929);
        g.renderOutline(r-n,y+4,n*2,15,0xffc28f50);
        g.drawCenteredString(font,value,r,y+7,0xffffedbe);
        if(ready)BuildingBadges.arrow(g,r-n-5,y+2);
        if(hover && ordered)tip=name+" • В очереди";
    }
    void side(GuiGraphics g) {
        int x=rail+8,w=width-x-8;
        g.fill(rail,0,width,height,BINDING);
        g.fillGradient(rail+3,3,width-3,height-3,0xfffff9e9,0xfff6e4bd);
        g.renderOutline(rail+4,4,width-rail-8,height-8,BRASS);
        String[] labels={"Здания","Строить","Стража","Зачистка"};
        if(java.util.Arrays.stream(labels).mapToInt(font::width).sum()+26>w)
            labels=new String[]{"Дома","План","Бойцы","Лагеря"};
        int left=x,extra=w-6-java.util.Arrays.stream(labels).mapToInt(font::width).sum();
        for(int i=0;i<4;i++) {
            int mode=i;
            int part=i==3?x+w-left:font.width(labels[i])+extra/4;
            button(g,left,7,part,labels[i],tab==i,()->reset(mode));
            left+=part+2;
        }
        if(data==null) {text(g,"Связь с ратушей…",x,38,MUTED,w);return;}
        if(cam.overhead) {clearing.side(g,x,w);return;}
        if(tab==CAMPS){camps.side(g,x,w);return;}
        if(materials!=null) {
            button(g,x,32,w,"<  К проекту",false,()->{materials=null;scroll=0;});
            text(g,"Ресурсы  /  ур. "+level,x,58,GOLD,w);
            text(g,"Оценка по схеме",x,71,MUTED,w);
            list(g,87,materials.size(),19);
            if(materials.isEmpty()) text(g,"Нет недостающих блоков",x,90,TEXT,w);
            for(int i=scroll;i<Math.min(scroll+rows,total);i++) {
                var m=materials.get(i);
                int y=87+(i-scroll)*19;
                g.renderItem(m.stack(),x,y);
                String num="× "+m.count();
                text(g,m.stack().getHoverName().getString(),x+20,y+4,TEXT,w-26-font.width(num));
                g.drawString(font,num,x+w-font.width(num),y+4,MINT,false);
                if(mx>=x && my>=y && my<y+18) tip=m.stack().getHoverName().getString();
            }
        } else if(tab==GUARDS) guardPanel(g,x,w);
        else if(plan!=null || selected!=null) project(g,x,w);
        else if(tab==CITY) {
            String order=switch(sortMode){case 1->"Уровень ↑";case 2->"Уровень ↓";default->"Порядок";};
            int sortWidth=Math.min(78,(w-4)/2);
            button(g,x,31,w-sortWidth-4,"Улучшить",upgrades,()->{upgrades=!upgrades;scroll=0;sortBuildings();});
            if(w>=164)BuildingBadges.arrow(g,x+10,36);
            button(g,x+w-sortWidth,31,sortWidth,order,sortMode!=0,()->{sortMode=(sortMode+1)%3;scroll=0;sortBuildings();});
            if(mx>=x+w-sortWidth && my>=31 && my<48) tip="По уровню: сначала низкие, высокие, исходный порядок";
            if(mx>=x && mx<x+w-sortWidth-4 && my>=31 && my<48)tip=upgrades?"Вернуть все здания":"Показать доступные улучшения";
            g.fill(x,53,x+w,69,0xff683326);
            g.fill(x,68,x+w,69,BRASS);
            text(g,(upgrades?"Доступно":"Все здания")+"  "+buildings.size(),x+5,57,BG,w-53);
            g.drawString(font,"Ур.",x+w-21,57,0xffffd78e,false);
            list(g,70,buildings.size(),24);
            if(buildings.isEmpty())text(g,upgrades?"Нет доступных улучшений":"Пока нет зданий",x+3,81,MUTED,w-6);
            for(int i=scroll;i<Math.min(scroll+rows,total);i++) {
                var b=buildings.get(i);
                hutRow(g,70+(i-scroll)*24,b.type(),tr(b.name()),""+b.level(),b.upgradeable(),b.ordered(),()->select(b));
            }
        } else if(styles.isEmpty()) button(g,x,32,w,"Расчистка участка",false,clearing::enter);
        else {
            button(g,x,32,18,"<",false,()->catalog(-1));
            button(g,x+w-18,32,18,">",false,()->catalog(1));
            text(g,styles.get(style),x+23,37,GOLD,w-46);
            prioritize();
            button(g,x,54,w,clearing.status.isEmpty()?"Расчистка участка":"Расчистка • "+clearing.status,!clearing.status.isEmpty(),clearing::enter);
            list(g,76,plans.size(),24);
            if(plans.isEmpty()) text(g,indexing?"Чтение схем…":"Нет доступных зданий",x,81,MUTED,w);
            for(int i=scroll;i<Math.min(scroll+rows,total);i++) {
                var p=plans.get(i);
                int count=owned.getOrDefault(p.hut(),0);
                int rowY=76+(i-scroll)*24;
                hutRow(g,rowY,hutType(p),p.name(),count>0?"×"+count:">",false,count>0,()->choose(p));
                if(count>0 && mx>=rail && my>=rowY && my<rowY+23) tip="В инвентаре: "+count;
            }
        }
    }
    void project(GuiGraphics g,int x,int w) {
        boolean fresh=plan!=null;
        int max=fresh?plan.maxLevel():selected.maxLevel();
        button(g,x,31,w,fresh?"<  Каталог":upgrades?"<  К улучшениям":"<  Все здания",false,()->reset(tab));
        BuildingBadges.icon(g,fresh?hutType(plan):selected.type(),x+10,65,0xffe6b66e,false);
        text(g,fresh?plan.name():tr(selected.name()),x+24,55,GOLD,w-24);
        text(g,(fresh?plan.pack():selected.pack()+"  /  ур. "+selected.level()),x+24,68,MUTED,w-24);
        button(g,x,82,21,"−",false,level>1?()->{level--;loadModel();}:null);
        button(g,x+w-21,82,21,"+",false,level<max?()->{level++;loadModel();}:null);
        String title="Уровень "+level+" / "+max;
        g.drawString(font,title,x+(w-font.width(title))/2,87,TEXT,false);
        text(g,loading?"Чтение схемы…":preview==null?"Схема недоступна":coords(anchor),x,106,MINT,w);
        if(fresh) {
            button(g,x,120,w-73,"Поворот "+rotation*90+"°",false,()->{rotation=(rotation+1)%4;loadModel();});
            button(g,x+w-70,120,34,"Y −",false,()->moveY(-1));
            button(g,x+w-34,120,34,"Y +",false,()->moveY(1));
        } else button(g,x,120,w,showModel?"Скрыть макет":"Показать макет",showModel,()->showModel=!showModel);
        button(g,x,141,w,"Показать ресурсы",false,preview==null?null:()->{
            materials=preview.materials(fresh&&!placed?null:anchor);
            scroll=0; confirm=false;
        });
        String action;
        boolean ok=false;
        if(pending) action="Ожидание…";
        else if(!fresh && selected.ordered()) action="Уже в очереди";
        else if(!fresh && selected.level()>=max) action="Высший уровень";
        else if(!fresh && selected.level()>0 && !selected.upgradeable()) action="Улучшение недоступно";
        else if(level!=(fresh?1:selected.level()+1)) action="Для заказа ур. "+(fresh?1:selected.level()+1);
        else if(fresh && !placed) action="Выберите место";
        else if(conflicts.unloaded()) action="Чанки не загружены";
        else if(!conflicts.overlaps().isEmpty()) action="Пересечение зданий";
        else if(conflicts.occupied()) action="Блок хижины занят";
        else {
            action=fresh?"Разместить и строить":selected.level()==0?"Начать стройку":"Улучшить до ур. "+level;
            ok=preview!=null;
        }
        if(confirm && ok) {
            button(g,x,164,w-40,"Подтвердить",true,this::order);
            button(g,x+w-37,164,37,"Нет",false,()->confirm=false);
        } else button(g,x,164,w,action,ok,ok?()->confirm=true:null);
        String msg=fresh?(confirm?"Блок хижины останется на месте даже при отказе в заказе.":"ЛКМ — место. Стрелки — сдвиг. Нужен блок здания в инвентаре."):
            confirm?"Отправить заказ строителю?":selected.ordered()?"Заказ уже принят.":
            selected.level()>0 && selected.level()<max && !selected.upgradeable()?"Проверьте уровень строителя, права, исследования и доступность схемы.":
            level==selected.level()+1?"Уровень "+selected.level()+" → "+level+"   •   "+(showModel?"Макет":"Текущее здание"):
            selected.level()>=max?"Здание полностью улучшено.":"Для заказа выберите следующий уровень.";
        if(preview!=null) {
            boolean marked=fresh?highlight:upgradeHighlight;
            String label=(fresh?"Помехи  ":"Замены  ")+conflicts.blocks().size()+(marked?"  [вкл]":"  [выкл]");
            button(g,x,185,w,label,false,()->{
                if(fresh)highlight=!marked;else upgradeHighlight=!marked;
                map.conflicts(marked?Conflicts.NONE:conflicts);
            });
            g.fill(x,185,x+3,202,blocked()||!conflicts.blocks().isEmpty() && (fresh||marked)?RED:MINT);
            if(mx>=x && my>=185 && my<202) tip="Красным отмечены замены блоков и пересечения зданий";
        }
        g.drawWordWrap(font,Component.literal(msg),x,207,w,confirm?GOLD:MUTED);
    }
    void moveY(int dy) {
        anchor=anchor.offset(0,dy,0);confirm=false;
        fitSite();
    }
    void card(GuiGraphics g,int x,int top,int w,Survey.Guard guard){
            String job=Portraits.role(guard.job());
            portraits.draw(g,guard.entityId(),job,x+11,top+10,MINT,true,false,false);
            text(g,guard.name(),x+26,top,MINT,w-26);
            text(g,job+" / "+coords(guard.pos()),x+26,top+12,MUTED,w-26);
            if(guard.loaded()) {
                text(g,"HP "+(int)Math.ceil(guard.health())+" / "+(int)guard.maxHealth()+"    Броня "+guard.armor(),x,top+26,TEXT,w);
                g.fill(x,top+38,x+w,top+41,PANEL);
                g.fill(x,top+38,x+(int)(w*Math.clamp(guard.health()/Math.max(1,guard.maxHealth()),0f,1f)),top+41,MINT);
                text(g,"Оружие  "+tr(guard.weapon()),x,top+47,TEXT,w);
            } else text(g,"Вне зоны видимости",x,top+30,MUTED,w);
            text(g,"Сила "+guard.strength()+"   Проворство "+guard.agility(),x,top+60,TEXT,w);
            text(g,"Выносливость "+guard.stamina()+"   Мощь "+guard.power(),x,top+72,TEXT,w);
            text(g,"Ловкость "+guard.dexterity()+"   Атлетика "+guard.athletics(),x,top+84,TEXT,w);
            text(g,"Побег при поражении • "+Camps.escape(guard.dexterity(),guard.athletics())+"%",x,top+96,GOLD,w);
    }
    void guardPanel(GuiGraphics g,int x,int w) {
        text(g,(data.raid()?"Рейд":"Стража")+"  /  "+group.size()+" из "+data.guards().size(),x,34,data.raid()?RED:GOLD,w);
        text(g,!group.isEmpty()?"ПКМ • сбор, бой, охрана":"Shift + ЛКМ или рамка",x,48,MUTED,w);
        int top=64;
        if(!group.isEmpty()) {
            int last=group.stream().reduce((a,b)->b).orElseThrow();
            var guard=data.guards().stream().filter(a->a.id()==last).findFirst().orElseThrow();
            card(g,x,top,w,guard);
            top+=116;
            if(guard.route()!=null && !guard.route().escort().isEmpty()){
                text(g,"Охрана • "+guard.route().escort(),x,top,TEXT,w);top+=14;
            }
        }
        if(data.guards().isEmpty()) text(g,"В колонии нет стражи",x,top,MUTED,w);
        list(g,top,data.guards().size(),18);
        for(int i=scroll;i<Math.min(scroll+rows,total);i++) {
            var a=data.guards().get(i);
            row(g,top+(i-scroll)*18,a.name(),a.loaded()?(int)Math.ceil(a.health())+" HP":"—",group.contains(a.id()),()->guards(a,true));
        }
    }

    boolean overMap(double x,double y) { return x>=0 && x<rail && y>25 && y<height-17; }
    boolean guardMarkers() {return !cam.overhead && plan==null && selected==null;}
    void markers(GuiGraphics g) {
        if(data==null) return;
        if(cam.overhead) {clearing.overlay(g);return;}
        routes(g);
        units(g);
        badges.draw(this,g);
        if(tab==CAMPS)camps.markers(g);
        if(selecting) {
            int x=Math.min(startX,mx),y=Math.min(startY,my),w=Math.abs(mx-startX),h=Math.abs(my-startY);
            g.fill(x,y,x+w,y+h,0x3377e4c4);g.renderOutline(x,y,w,h,MINT);
        }
    }
    @Override public void render(GuiGraphics g,int mouseX,int mouseY,float partial) {
        long now=System.nanoTime();
        if(!minecraft.isWindowActive()) {held.clear();rightClick=false;}
        int dir=(held.contains(CameraKeys.RIGHT)?1:0)-(held.contains(CameraKeys.LEFT)?1:0);
        if(dir!=0 && !cam.overhead) cam.rotate(dir*100*Math.min(.1,(now-rotatedAt)*1e-9));
        rotatedAt=now;
        mx=mouseX;my=mouseY;tip="";hits.clear();total=rows=0;
        g.fill(0,0,width,height,BG);
        g.fill(0,24,rail,25,BINDING);
        g.fill(0,height-17,rail,height-16,BINDING);
        checkSite();
        g.enableScissor(0,25,rail,height-17);
        BlockPos hover=plan!=null && overMap(mx,my)?map.pick(cam,mx+.5,my+.5,true):null;
        map.placement(plan!=null,hover,placed);
        layoutEnemies();
        map.render(g,cam,showModel?anchor:null,rail,height,()->models(g));
        markers(g);
        g.disableScissor();
        button(g,rail-24,4,19,collapsed?"◀":"▶",collapsed,()->{collapsed=!collapsed;resizeMap();});
        if(mx>=rail-24 && my<23) tip=collapsed?"Развернуть панель":"Свернуть панель";
        int right=rail-26;
        button(g,right-18,4,18,"×",false,this::onClose);
        if(cam.overhead) button(g,right-97,4,76,"Вид сверху",true,()->reset(CATALOG));
        else {
        button(g,right-40,4,19,">",false,()->cam.rotate(90));
        button(g,right-76,4,34,(Math.round(cam.angle())%360)+"°",false,()->cam.setAngle(0));
        button(g,right-97,4,19,"<",false,()->cam.rotate(-90));
        }
        if(rail>=239) button(g,right-146,4,47,"Центр",false,()->center(hall));
        if(data!=null) text(g,(data.raid()?"РЕЙД  /  ":"")+data.name(),7,9,data.raid()?RED:GOLD,rail-(rail>=239?180:131));
        String help=CameraKeys.label(CameraKeys.LEFT)+"/"+CameraKeys.label(CameraKeys.RIGHT)+" — поворот   "+
                CameraKeys.label(CameraKeys.PAN)+" — сдвиг   Колесо — масштаб";
        if(cam.overhead) help="ЛКМ — угол и Y   Tab — X / Z   ПКМ — сдвиг";
        else if(tab==GUARDS && !group.isEmpty())help="ПКМ по жителю — охрана   По врагу — атака   По земле — сбор";
        if(!cam.overhead && mx>=right-97 && mx<right-21 && my<=22)
            tip=CameraKeys.label(CameraKeys.ORBIT)+" — вращать мышью, "+CameraKeys.label(CameraKeys.RESET)+" — сброс";
        text(g,help,6,height-12,MUTED,rail-10);
        if(!collapsed) side(g);
        if(ticks<noticeUntil && !notice.isEmpty()) {
            int lines=font.split(Component.literal(notice),rail-24).size();
            int y=height-27-10*lines;
            g.fill(5,y-5,rail-5,height-20,0xf044261c);
            g.drawWordWrap(font,Component.literal(notice),12,y,rail-24,0xffffe1a1);
        }
        if(!siteError.isEmpty()) {
            hits.clear();
            int w=Math.min(260,width-20),x=(width-w)/2,y=height/2-47;
            g.fill(0,0,width,height,0x99000000);
            g.fill(x,y,x+w,y+94,BG);g.renderOutline(x,y,w,94,RED);
            g.drawString(font,"Нет места для здания",(width-font.width("Нет места для здания"))/2,y+10,RED,false);
            g.drawWordWrap(font,Component.literal(siteError),x+12,y+27,w-24,TEXT);
            button(g,x+12,y+68,w-24,"Выбрать другое место",true,()->siteError="");
        } else if(!tip.isBlank()) g.renderTooltip(font,Component.literal(tip),mx,my);
    }
    @Override public boolean mouseScrolled(double x,double y,double dx,double dy) {
        if(!siteError.isEmpty())return true;
        if(x<rail) cam.scale(x,y,Math.pow(1.16,dy));
        else scroll=Math.clamp(scroll-(int)Math.signum(dy)*2,0,Math.max(0,total-rows));
        return true;
    }
    private Survey.Enemy enemyAt(double x,double y) {
        for(var pin:pins) if(pin.enemy!=null && pin.hit(x,y)) return pin.enemy;
        return null;
    }
    private void command(double x,double y) {
        var enemy=enemyAt(x,y);
        if(enemy==null) for(var pin:pins) if(pin.enemy==null && pin.guard==null && pin.hit(x,y)) {
            var resident=civilians.get(pin.entityId);
            if(resident!=null){
                focusEnemy=null;waypoint=null;commandTick=ticks;
                PacketDistributor.sendToServer(new Request(session,hall,ESCORT,resident.pos(),"","",0,List.copyOf(group),resident.uuid()));
                return;
            }
            say("Союзники подчиняются своей колонии");return;
        }
        BlockPos pos=enemy==null?map.pick(cam,x,y):enemy.pos();
        if(pos==null) {say("Выберите точку на загруженной карте");return;}
        focusEnemy=enemy==null?null:enemy.id();
        waypoint=enemy==null?pos:null;commandTick=ticks;
        PacketDistributor.sendToServer(new Request(session,hall,enemy==null?MOVE:ATTACK,pos,"","",0,List.copyOf(group),focusEnemy));
    }
    @Override public boolean mouseClicked(double x,double y,int button) {
        if(cam.overhead)clearing.focus=0;
        if(!siteError.isEmpty()){
            if(button==0 && Math.abs(x-width/2.0)<Math.min(260,width-20)/2-12 && y>=height/2+21 && y<height/2+38)siteError="";
            return true;
        }
        if(button==1) {
            rightClick=overMap(x,y) && tab==GUARDS && !group.isEmpty() && data!=null;
            pressX=x;pressY=y;
        }
        if(button==0) for(var h:hits) if(h.has(x,y)) {h.act().run();hits.clear();return true;}
        if(overMap(x,y) && cameraPress(InputConstants.Type.MOUSE.getOrCreate(button),x,y)) return true;
        if(button!=0) return button==1 && rightClick;
        if(!overMap(x,y) || data==null) return false;
        if(cam.overhead) {
            if(clearing.status.isEmpty() && !pending) clearing.begin(x,y);
            return true;
        }
        if(tab==CAMPS)return camps.click(x,y);
        if(tab==GUARDS) {selecting=true;startX=(int)x;startY=(int)y;return true;}
        var badge=badges.at(x,y);
        if(badge!=null){select(badge);return true;}
        for(var pin:pins) if(pin.guard!=null && pin.hit(x,y)) {
            guards(pin.guard,false);return true;
        }
        BlockPos p=map.pick(cam,Math.floor(x)+.5,Math.floor(y)+.5,plan!=null);
        if(plan!=null) {
            if(p==null) say("Местность ещё не загружена");
            else if(!pending){pickSurface(p);placed=true;confirm=false;materials=null;scroll=0;fitSite();}
            return true;
        }
        if(p!=null) for(var b:data.buildings())
            if(p.getX()>=b.min().getX() && p.getX()<=b.max().getX() &&
               p.getZ()>=b.min().getZ() && p.getZ()<=b.max().getZ()) {
                select(b);return true;
            }
        if(selected!=null) reset(CITY);
        return true;
    }
    private boolean cameraPress(InputConstants.Key input,double x,double y) {
        for(var key:new KeyMapping[]{CameraKeys.LEFT,CameraKeys.RIGHT,CameraKeys.ORBIT,CameraKeys.PAN,CameraKeys.RESET}) {
            if(cam.overhead && key!=CameraKeys.PAN) continue;
            if(!key.isActiveAndMatches(input)) continue;
            if(held.add(key)) {
                if(key==CameraKeys.RESET) cam.setAngle(0);
                if(key==CameraKeys.LEFT || key==CameraKeys.RIGHT) {
                    rotatedAt=System.nanoTime();
                    cam.rotate(key==CameraKeys.LEFT?-4:4);
                }
                prevX=x; prevY=y;
            }
            return true;
        }
        return false;
    }
    private boolean cameraRelease(InputConstants.Key input) {
        return held.removeIf(key->key.getKey().equals(input));
    }
    @Override public boolean keyReleased(int key,int scan,int mods) {
        return cameraRelease(InputConstants.getKey(key,scan)) || super.keyReleased(key,scan,mods);
    }
    @Override public void mouseMoved(double x,double y) {
        if(rightClick) {
            if(Math.hypot(x-pressX,y-pressY)<4) return;
            rightClick=false;
        }
        double dx=x-prevX,dy=y-prevY; prevX=x;prevY=y;
        if(held.contains(CameraKeys.ORBIT)) cam.rotate(dx*.55);
        if(held.contains(CameraKeys.PAN)) {
            cam.drag(dx,dy);
            double radius=tab==CAMPS?640:256;
            if(data!=null)for(long k:data.claims())radius=Math.max(radius,32+Math.max(
                    Math.abs(BlockPos.getX(k)*16-hall.getX()),Math.abs(BlockPos.getZ(k)*16-hall.getZ())));
            cam.x=Math.clamp(cam.x,hall.getX()-radius,hall.getX()+radius);
            cam.z=Math.clamp(cam.z,hall.getZ()-radius,hall.getZ()+radius);
        }
    }
    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy) {
        if(!siteError.isEmpty())return true;
        mouseMoved(x,y);
        return selecting || !held.isEmpty();
    }
    @Override public boolean mouseReleased(double x,double y,int button) {
        boolean camera=cameraRelease(InputConstants.Type.MOUSE.getOrCreate(button));
        if(button==1 && rightClick) {
            rightClick=false;
            if(overMap(x,y) && Math.hypot(x-pressX,y-pressY)<4 && tab==GUARDS && !group.isEmpty()) command(x,y);
            return true;
        }
        if(camera) return true;
        if(button!=0 || !selecting) return false;
        selecting=false;
        if(!hasShiftDown()) group.clear();
        boolean single=Math.abs(startX-x)+Math.abs(startY-y)<5;
        for(var pin:pins) {
            var a=pin.guard;
            if(a==null) continue;
            int u=pin.x,v=pin.y;
            if(single) {
                if(pin.hit(x,y)) {guards(a,false);break;}
            } else if(u>=Math.min(x,startX)&&u<=Math.max(x,startX)&&v>=Math.min(y,startY)&&v<=Math.max(y,startY))
                group.add(a.id());
        }
        return true;
    }
    @Override public boolean charTyped(char c,int mods) {
        if(cam.overhead && clearing.focus!=0){clearing.type(c);return true;}
        return super.charTyped(c,mods);
    }
    @Override public boolean keyPressed(int key,int scan,int mods) {
        if(cam.overhead && clearing.key(key))return true;
        if(!siteError.isEmpty()){if(key==256 || key==257)siteError="";return true;}
        if(key!=256 && cameraPress(InputConstants.getKey(key,scan),mx,my)) return true;
        if(plan!=null && materials==null && key>=262 && key<=265) {
            int dx=key==262?1:key==263?-1:0, dz=key==264?1:key==265?-1:0;
            for(int i=0;i<cam.quadrant();i++) { int old=dx;dx=dz;dz=-old; }
            BlockPos moved=anchor.offset(dx,0,dz);
            if(minecraft.level.getChunkSource().hasChunk(moved.getX()>>4,moved.getZ()>>4)) {
                anchor=moved; placed=true;confirm=false;fitSite();
            }
            return true;
        }
        switch(key) {
            case 256 -> {
                if(confirm) confirm=false;
                else if(materials!=null) {materials=null;scroll=0;}
                else if(plan!=null || selected!=null || cam.overhead) reset(tab);
                else onClose();
            }
            default -> {return super.keyPressed(key,scan,mods);}
        }
        return true;
    }
}
