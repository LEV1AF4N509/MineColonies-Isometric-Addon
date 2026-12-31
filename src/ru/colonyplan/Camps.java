package ru.colonyplan;

import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.colony.permissions.Action;
import com.minecolonies.api.entity.mobs.barbarians.AbstractEntityBarbarian;
import com.minecolonies.core.entity.citizen.EntityCitizen;
import net.minecraft.core.*;
import net.minecraft.core.registries.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.*;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.*;
import com.minecolonies.api.entity.citizen.Skill;
import net.minecraft.world.item.*;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.entity.living.MobSpawnEvent;
import java.util.*;

final class Camps extends SavedData {
    static final ResourceLocation CAMP=ResourceLocation.fromNamespaceAndPath("minecolonies","barbarian_camp");
    static final TicketType<Long> MARCH=TicketType.create("colonyplan_march",Long::compare,60);
    final Map<BlockPos,Boolean> known=new HashMap<>();
    final Set<BlockPos> cleared=new HashSet<>();
    final Map<Integer,Mission> active=new HashMap<>();
    record View(BlockPos center,boolean large,boolean cleared,String status,int count,String info){}
    static Camps get(ServerLevel w){
        return w.getDataStorage().computeIfAbsent(new Factory<>(Camps::new,Camps::read),"colonyplan_camps");
    }
    static Camps read(CompoundTag n,HolderLookup.Provider provider){
        var db=new Camps();
        for(long key:n.getLongArray("small"))db.known.put(BlockPos.of(key),false);
        for(long key:n.getLongArray("large"))db.known.put(BlockPos.of(key),true);
        for(long key:n.getLongArray("cleared"))db.cleared.add(BlockPos.of(key));
        for(var t:n.getList("expeditions",10))db.add(Mission.read((CompoundTag)t));
        for(var t:n.getList("reports",10)){var r=(CompoundTag)t;db.history.put(r.getInt("colony"),r);}
        for(var t:n.getList("mail",10))db.mail.add((CompoundTag)t);
        return db;
    }
    @Override public CompoundTag save(CompoundTag n,HolderLookup.Provider provider){
        for(boolean size:new boolean[]{false,true})n.putLongArray(size?"large":"small",known.keySet().stream()
                .filter(p->known.get(p)==size).mapToLong(BlockPos::asLong).toArray());
        n.putLongArray("cleared",cleared.stream().mapToLong(BlockPos::asLong).toArray());
        var trips=new net.minecraft.nbt.ListTag();active.values().forEach(m->trips.add(m.save()));n.put("expeditions",trips);
        var reports=new net.minecraft.nbt.ListTag();history.forEach((id,r)->{var t=r.copy();t.putInt("colony",id);reports.add(t);});n.put("reports",reports);
        var queue=new net.minecraft.nbt.ListTag();mail.forEach(r->queue.add(r.copy()));n.put("mail",queue);
        return n;
    }
    static void load(ChunkEvent.Load e){
        if(e.getLevel() instanceof ServerLevel w && e.getChunk() instanceof LevelChunk chunk){
            if(w.getServer().isSameThread())discover(w,chunk);
            else w.getServer().execute(()->discover(w,chunk));
        }
    }
    static void discover(ServerLevel w,LevelChunk chunk){
        if(chunk.getAllStarts().isEmpty())return;
        var structure=w.registryAccess().registryOrThrow(Registries.STRUCTURE).get(CAMP);
        if(structure==null)return;
        var start=chunk.getStartForStructure(structure);
        if(start==null||!start.isValid())return;
        var box=start.getPieces().getFirst().getBoundingBox();
        var p=box.getCenter().atY(box.minY()+1);
        var db=get(w);
        if(db.known.putIfAbsent(p,box.getYSpan()>14 || Math.max(box.getXSpan(),box.getZSpan())>=29)==null)db.setDirty();
    }
    private static boolean defender(AbstractEntityBarbarian mob){
        var type=BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType());
        return type.getNamespace().equals("minecolonies") && switch(type.getPath()){
            case "campbarbarian","camparcherbarbarian","campchiefbarbarian" -> true;
            default -> false;
        };
    }
    static void spawn(MobSpawnEvent.PositionCheck e){
        if(e.getSpawner()==null || !(e.getEntity() instanceof AbstractEntityBarbarian mob) || !(mob.level() instanceof ServerLevel w))return;
        if(!defender(mob))return;
        var db=get(w);
        for(var p:db.cleared)if(zone(p).contains(mob.position())){
            e.setResult(MobSpawnEvent.PositionCheck.Result.FAIL);return;
        }
    }
    private static AABB zone(BlockPos p){return new AABB(p).inflate(20,5,20).expandTowards(0,20,0);}
    static final String HIDDEN="colonyplan_expedition";
    static final int DAY=24000;
    record Member(int id,UUID uuid,String name,int escape,String meta,boolean lost){}
    record Mission(int colony,UUID leader,BlockPos camp,BlockPos hall,long day,long start,int chance,boolean victory,List<Member> squad){
        long left(ServerLevel w){
            return Math.max(0,DAY-Math.max(w.getDayTime()-day,w.getGameTime()-start));
        }
        CompoundTag save(){
            var tag=new CompoundTag();
            tag.putInt("colony",colony);tag.putUUID("leader",leader);tag.putLong("camp",camp.asLong());tag.putLong("hall",hall.asLong());
            tag.putLong("day",day);tag.putLong("start",start);tag.putInt("chance",chance);tag.putBoolean("won",victory);
            var team=new net.minecraft.nbt.ListTag();
            for(var a:squad){
                var row=new CompoundTag();
                row.putInt("id",a.id);row.putUUID("uuid",a.uuid);row.putString("name",a.name);
                row.putInt("escape",a.escape);row.putString("meta",a.meta);row.putBoolean("lost",a.lost);team.add(row);
            }
            tag.put("team",team);return tag;
        }
        static Mission read(CompoundTag t){
            var team=new ArrayList<Member>();
            for(var entry:t.getList("team",10)){
                var a=(CompoundTag)entry;
                team.add(new Member(a.getInt("id"),a.getUUID("uuid"),a.getString("name"),a.getInt("escape"),a.getString("meta"),a.getBoolean("lost")));
            }
            return new Mission(t.getInt("colony"),t.getUUID("leader"),BlockPos.of(t.getLong("camp")),BlockPos.of(t.getLong("hall")),
                    t.getLong("day"),t.getLong("start"),t.getInt("chance"),t.getBoolean("won"),List.copyOf(team));
        }
    }
    final Map<UUID,Member> absent=new HashMap<>();
    final Map<Integer,CompoundTag> history=new HashMap<>();
    final List<CompoundTag> mail=new ArrayList<>();
    void add(Mission m){
        active.put(m.colony,m);
        for(var a:m.squad)absent.put(a.uuid,a);
    }
    static boolean away(IColony c,int id){
        if(!(c.getWorld() instanceof ServerLevel w))return false;
        var m=get(w).active.get(c.getID());
        return m!=null && m.squad.stream().anyMatch(a->a.id==id);
    }
    static boolean absent(Entity e){
        return e instanceof EntityCitizen && e.level() instanceof ServerLevel w && get(w).absent.containsKey(e.getUUID());
    }
    // Keep the original citizen registered, so MineColonies cannot replace an absent guard.
    static void freeze(net.neoforged.neoforge.event.tick.EntityTickEvent.Pre e){
        if(e.getEntity() instanceof EntityCitizen g && absent(g) && g.getCitizenData()!=null){
            g.noPhysics=true;
            g.setRenderMetadata(HIDDEN);
            e.setCanceled(true);
        }
    }
    static void protect(net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent e){
        if(absent(e.getEntity()))e.setCanceled(true);
    }
    static void untarget(net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent e){
        if(absent(e.getNewAboutToBeSetTarget()))e.setCanceled(true);
    }
    static int escape(int dexterity,int athletics){
        return Math.clamp(25+2*(dexterity+athletics),25,95);
    }
    static int chance(int total,boolean large){
        return total<=0?0:Math.clamp((int)Math.round(100.0*total/(total+(large?155:65))),1,98);
    }
    static int power(EntityCitizen g){
        if(Orders.weaponSlot(g)<0)return 0;
        var s=g.getCitizenData().getCitizenSkillHandler();
        int combat=s.getLevel(Skill.Strength)+s.getLevel(Skill.Agility)+s.getLevel(Skill.Stamina);
        return Math.max(1,Math.round((10+combat+g.getArmorValue()*2)*g.getHealth()/Math.max(1,g.getMaxHealth())));
    }
    static List<View> list(IColony c){
        var w=(ServerLevel)c.getWorld();var db=get(w);
        var trip=db.active.get(c.getID());var prev=db.history.get(c.getID());
        return db.known.keySet().stream().filter(p->p.closerThan(c.getCenter(),512)||trip!=null&&trip.camp.equals(p))
            .sorted(Comparator.comparingDouble(p->trip!=null&&trip.camp.equals(p)?-1:p.distSqr(c.getCenter())))
            .limit(64).map(p->{
                var m=trip!=null&&trip.camp.equals(p)?trip:null;
                String status="",info="";
                if(m!=null){
                    long minutes=(m.left(w)*60+999)/1000;
                    status=String.format(Locale.ROOT,"Осталось %02d ч %02d мин",minutes/60,minutes%60);
                    info="Победа • "+m.chance+"%";
                    for(var a:m.squad)info+="\n"+a.name+" • "+a.escape+"%";
                }else if(prev!=null&&prev.getLong("camp")==p.asLong())info=prev.getString("text");
                return new View(p,db.known.get(p),db.cleared.contains(p),status,m==null?0:m.squad.size(),info);
            }).toList();
    }
    static String command(ServerPlayer p,IColony c,ColonyPlan.Request q){
        var w=p.serverLevel();var db=get(w);
        if(!c.getPermissions().hasPermission(p,Action.RALLY_GUARDS))return "Нет права на сбор стражи";
        var m=db.active.get(c.getID());
        if(q.action()==ColonyPlan.RECALL){
            if(m==null||!m.camp.equals(q.target())||m.left(w)==0)return "Отзыв недоступен";
            return db.finish(w,m,true)?"Отряд отозван":"Ожидаем загрузки ратуши";
        }
        if(m!=null)return "Отряд уже в походе";
        if(w.getDifficulty()==Difficulty.PEACEFUL)return "На мирной сложности лагеря не атакуются";
        var dest=q.target();
        if(!db.known.containsKey(dest)||!dest.closerThan(c.getCenter(),512)||db.cleared.contains(dest)
                || !w.getWorldBorder().isWithinBounds(dest))return "Лагерь недоступен";
        if(db.active.values().stream().anyMatch(a->a.camp.equals(dest)))return "Лагерь уже атакуют";
        var ids=new LinkedHashSet<>(q.guards());
        if(ids.isEmpty()||ids.size()>16)return "Выберите от 1 до 16 стражников";
        var guards=new ArrayList<EntityCitizen>();int total=0;
        for(int id:ids){
            var g=Orders.guard(c,id);
            if(g==null||g.isPassenger()||g.isVehicle()||g.isSleeping()||power(g)==0||g.isDeadOrDying())return "Проверьте доступность и оружие отряда";
            guards.add(g);total+=power(g);
        }
        int odds=chance(total,db.known.get(dest));
        if(odds!=q.rotation())return "Изменился шанс победы. Проверьте отряд";
        var spots=spots(w,q.hall(),guards.size());
        if(spots.size()<guards.size())return "Нет места для сбора у ратуши";
        boolean won=w.random.nextInt(100)<odds;
        var members=new ArrayList<Member>();
        for(var g:guards){
            var d=g.getCitizenData();var s=d.getCitizenSkillHandler();
            int escape=escape(s.getLevel(Skill.Dexterity),s.getLevel(Skill.Athletics));
            var name=d.getName().replace('\n',' ');
            members.add(new Member(d.getId(),g.getUUID(),name.substring(0,Math.min(80,name.length())),escape,g.getRenderMetadata(),!won&&w.random.nextInt(100)>=escape));
        }
        db.add(new Mission(c.getID(),p.getUUID(),dest,q.hall(),w.getDayTime(),w.getGameTime(),odds,won,List.copyOf(members)));
        db.setDirty();
        for(int i=0;i<guards.size();i++){
            var g=guards.get(i);Orders.detach(g);
            place(g,spots.get(i));g.noPhysics=true;g.setRenderMetadata(HIDDEN);
        }
        return "Отряд ушёл на сутки • "+guards.size();
    }
    static void place(EntityCitizen g,BlockPos p){
        g.teleportTo(p.getX()+.5,p.getY(),p.getZ()+.5);
        g.setDeltaMovement(0,0,0);g.fallDistance=0;
        g.getCitizenData().setLastPosition(p);
    }
    static List<BlockPos> spots(ServerLevel w,BlockPos hall,int count){
        var result=new ArrayList<BlockPos>();
        for(int r=1;r<=8;r++)for(int x=-r;x<=r;x++)for(int z=-r;z<=r;z++){
            if(Math.max(Math.abs(x),Math.abs(z))!=r)continue;
            for(int dy:new int[]{0,1,-1,2,-2,3,-3}){
                var p=hall.offset(x,dy,z);
                if(!w.isLoaded(p)||!w.getBlockState(p).isAir()||!w.getBlockState(p.above()).isAir())continue;
                var floor=w.getBlockState(p.below());
                if(!floor.isFaceSturdy(w,p.below(),Direction.UP)||floor.is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK))continue;
                result.add(p);if(result.size()==count)return result;
                break;
            }
        }
        return result;
    }
    static void tick(net.neoforged.neoforge.event.tick.LevelTickEvent.Post e){
        if(!(e.getLevel() instanceof ServerLevel w)||w.getGameTime()%20!=0)return;
        var db=get(w);
        for(var m:List.copyOf(db.active.values()))if(m.left(w)==0)db.finish(w,m,false);
        db.deliver(w);
    }
    void deliver(ServerLevel w){
        for(var it=mail.iterator();it.hasNext();){
            var n=it.next();
            var player=w.getServer().getPlayerList().getPlayer(n.getUUID("leader"));
            if(player==null||!player.isAlive())continue;
            it.remove();setDirty();
            if(n.getBoolean("reward")){
                var wheat=new ItemStack(Items.WHEAT);
                if(!player.addItem(wheat))player.drop(wheat,false);
            }
            player.sendSystemMessage(Component.literal(n.getString("text")));
        }
    }
    boolean finish(ServerLevel w,Mission m,boolean recall){
        w.getChunkSource().addRegionTicket(MARCH,new ChunkPos(m.hall),3,m.hall.asLong());
        var c=com.minecolonies.api.colony.IColonyManager.getInstance().getColonyByWorld(m.colony,w);
        if(c==null||!w.isLoaded(m.hall))return false;
        var spots=spots(w,m.hall,m.squad.size());
        if(spots.isEmpty())return false;
        var guards=new ArrayList<EntityCitizen>();
        for(var a:m.squad){
            var citizen=c.getCitizenManager().getCivilian(a.id);
            var g=w.getEntity(a.uuid);
            if(citizen!=null && (g==null || g instanceof EntityCitizen e && e.getCitizenData()==null)){
                var pos=citizen.getLastPosition();
                if(pos!=null)w.getChunkSource().addRegionTicket(MARCH,new ChunkPos(pos),3,m.hall.asLong());
                if(citizen.getEntity().isEmpty())return false;
                g=citizen.getEntity().get();
            }
            guards.add(g instanceof EntityCitizen e && e.isAlive() && e.getCitizenData()==citizen && citizen!=null ? e:null);
        }
        active.remove(m.colony);setDirty();
        boolean won=!recall&&m.victory;
        if(won)cleared.add(m.camp);
        var saved=new ArrayList<String>();var dead=new ArrayList<String>();
        for(int i=0;i<guards.size();i++){
            var a=m.squad.get(i);absent.remove(a.uuid);
            var g=guards.get(i);
            if(g==null){dead.add(a.name);continue;}
            g.noPhysics=false;g.setRenderMetadata(a.meta);place(g,spots.get(i%spots.size()));
            if(!recall&&!won&&a.lost && g.getUUID().equals(a.uuid)){
                // Expedition losses are resolved once, independently of local combat modifiers.
                g.setHealth(0);
                g.die(w.damageSources().genericKill());
            }
            if(g.isAlive())saved.add(a.name);else dead.add(a.name);
        }
        String text=(recall?"Отзыв":won?"Победа • пшеница ×1":"Поражение")+" • "+m.chance+"%";
        text+="\n"+(won||recall?"Вернулись":"Сбежали")+" • "+saved.size()+"   Погибли • "+dead.size();
        for(String name:saved)text+="\n+ "+name;
        for(String name:dead)text+="\n− "+name;
        var report=new CompoundTag();report.putString("text",text);report.putLong("camp",m.camp.asLong());
        report.putUUID("leader",m.leader);report.putBoolean("reward",won);
        history.put(m.colony,report);mail.add(report);deliver(w);
        return true;
    }
}
