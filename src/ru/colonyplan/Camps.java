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
    record View(BlockPos center,boolean large,boolean cleared,String status,int count){}
    static Camps get(ServerLevel w){
        return w.getDataStorage().computeIfAbsent(new Factory<>(Camps::new,Camps::read),"colonyplan_camps");
    }
    static Camps read(CompoundTag n,HolderLookup.Provider provider){
        var db=new Camps();
        for(long key:n.getLongArray("small"))db.known.put(BlockPos.of(key),false);
        for(long key:n.getLongArray("large"))db.known.put(BlockPos.of(key),true);
        for(long key:n.getLongArray("cleared"))db.cleared.add(BlockPos.of(key));
        return db;
    }
    @Override public CompoundTag save(CompoundTag n,HolderLookup.Provider provider){
        for(boolean size:new boolean[]{false,true})n.putLongArray(size?"large":"small",known.keySet().stream()
                .filter(p->known.get(p)==size).mapToLong(BlockPos::asLong).toArray());
        n.putLongArray("cleared",cleared.stream().mapToLong(BlockPos::asLong).toArray());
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
        for(var m:db.active.values())if(m.engaged && !m.back && zone(m.camp).contains(mob.position())){
            e.setResult(MobSpawnEvent.PositionCheck.Result.FAIL);return;
        }
        for(var p:db.cleared)if(zone(p).contains(mob.position())){
            e.setResult(MobSpawnEvent.PositionCheck.Result.FAIL);return;
        }
    }
    private static AABB zone(BlockPos p){return new AABB(p).inflate(20,5,20).expandTowards(0,20,0);}
    static List<View> list(IColony c){
        var w=(ServerLevel)c.getWorld();var db=get(w);
        var trip=db.active.get(c.getID());
        return db.known.keySet().stream().filter(p->p.closerThan(c.getCenter(),512))
            .sorted(Comparator.comparingDouble(p->trip!=null&&trip.camp.equals(p)?-1:p.distSqr(c.getCenter())))
            .limit(64).map(p->{
                var m=trip!=null&&trip.camp.equals(p)?trip:null;
                return new View(p,db.known.get(p),db.cleared.contains(p),m==null?"":m.stage,m==null?0:m.team.size());
            }).toList();
    }
    static String command(ServerPlayer p,IColony c,ColonyPlan.Request q){
        var w=p.serverLevel();var db=get(w);
        if(!c.getPermissions().hasPermission(p,Action.RALLY_GUARDS))return "Нет права на сбор стражи";
        var m=db.active.get(c.getID());
        if(q.action()==ColonyPlan.RECALL){
            if(m==null)return "Отряд уже вернулся";
            if(!m.back)m.returnHome(false,w);
            return "Отряд возвращается";
        }
        if(m!=null)return "Отряд уже в походе";
        if(w.getDifficulty()==Difficulty.PEACEFUL)return "На мирной сложности лагеря не атакуются";
        var dest=q.target();
        if(!db.known.containsKey(dest)||!dest.closerThan(c.getCenter(),512)||db.cleared.contains(dest)
                || !w.getWorldBorder().isWithinBounds(dest))return "Лагерь недоступен";
        if(db.active.values().stream().anyMatch(a->a.camp.equals(dest)))return "Лагерь уже атакуют";
        var trip=new Mission(c,p.getUUID(),dest,db.known.get(dest),w.getGameTime());
        for(int id:new LinkedHashSet<>(q.guards())){
            var g=Orders.guard(c,id);
            if(g==null||!Orders.equipped(g)||!g.blockPosition().closerThan(dest,800))continue;
            trip.team.put(g.getUUID(),id);
            if(trip.team.size()==16)break;
        }
        if(trip.team.isEmpty())return "Выберите доступных вооружённых стражников";
        db.active.put(c.getID(),trip);
        for(int id:trip.team.values())Orders.deploy(Orders.guard(c,id),trip);
        return "Отряд в пути • "+trip.team.size();
    }
    static final class Mission{
        final IColony colony;
        final UUID leader;
        final BlockPos camp;
        final boolean large;
        final Map<UUID,Integer> team=new LinkedHashMap<>();
        long until,quiet;
        String stage="В пути";
        boolean back,won,engaged,credited,paid;
        final Set<UUID> defenders=new HashSet<>();
        Mission(IColony c,UUID player,BlockPos pos,boolean big,long now){
            colony=c;leader=player;camp=pos;large=big;until=now+12000;
        }
        void returnHome(boolean success,ServerLevel w){
            back=true;won=success;stage=won?"Возврат • пшеница ×1":"Возврат без добычи";until=w.getGameTime()+12000;
            if(won){var db=get(w);db.cleared.add(camp);db.setDirty();}
        }
        void leave(UUID id){
            team.remove(id);
            if(team.isEmpty() && colony.getWorld() instanceof ServerLevel w)get(w).active.remove(colony.getID(),this);
        }
        void arrive(ServerPlayer p,EntityCitizen g){
            if(won && !paid){
                paid=true;var wheat=new ItemStack(Items.WHEAT);
                if(!p.addItem(wheat))g.spawnAtLocation(wheat);
                p.sendSystemMessage(Component.literal("Отряд доставил пшеницу ×1"));
            }
            leave(g.getUUID());
        }
        List<AbstractEntityBarbarian> foes(ServerLevel w){
            return w.getEntitiesOfClass(AbstractEntityBarbarian.class,zone(camp).inflate(8),mob->mob.isAlive() && defender(mob));
        }
        private void wave(ServerLevel w,BlockPos approach){
            // Native spawners require a player. Only mobilise a garrison on an actual assault.
            // Meet the squad outside the palisade, even when the template has no open gate.
            var side=Direction.getNearest(approach.getX()-camp.getX(),0,approach.getZ()-camp.getZ());
            if(side.getAxis().isVertical())side=Direction.NORTH;
            var gate=camp.relative(side,16);
            for(int i=0;i<(large?4:2);i++){
                String name=i==0&&large?"campchiefbarbarian":i%2==1?"camparcherbarbarian":"campbarbarian";
                var type=BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.fromNamespaceAndPath("minecolonies",name));
                if(type==null)continue;
                var pos=stand(w,gate.relative(side.getClockWise(),i*2-(large?3:1)));
                if(pos==null)pos=stand(w,camp.offset(i*2-3,0,3));
                if(pos!=null && type.spawn(w,pos,MobSpawnType.EVENT) instanceof AbstractEntityBarbarian mob){
                    mob.setPersistenceRequired();defenders.add(mob.getUUID());
                }
            }
        }
        void advance(ServerLevel w){
            if(back)return;
            long now=w.getGameTime();
            if(now>until || w.getDifficulty()==Difficulty.PEACEFUL){returnHome(false,w);return;}
            var center=new ChunkPos(camp);
            w.getChunkSource().addRegionTicket(MARCH,center,4,camp.asLong());
            if(!w.isLoaded(camp))return;
            BlockPos approach=null;
            for(var id:team.keySet())if(w.getEntity(id) instanceof EntityCitizen g && g.blockPosition().closerThan(camp,engaged?32:23)){approach=g.blockPosition();break;}
            if(approach==null){quiet=0;return;}
            var enemies=foes(w);
            if(!engaged){
                engaged=true;
                if(enemies.isEmpty() && !credited){wave(w,approach);enemies=foes(w);}
                if(enemies.isEmpty() && !credited){returnHome(false,w);return;}
            }
            for(var mob:enemies)defenders.add(mob.getUUID());
            defenders.removeIf(id->w.getEntity(id) instanceof LivingEntity entity && entity.isDeadOrDying());
            if(!enemies.isEmpty()){stage="Бой • "+enemies.size();quiet=0;return;}
            if(!credited || !defenders.isEmpty()){stage="Поиск защитников";return;}
            stage="Проверка лагеря";
            if(quiet==0)quiet=now;
            if(now-quiet>=60)returnHome(true,w);
        }
    }
    static BlockPos stand(ServerLevel w,BlockPos base){
        for(int r=0;r<=7;r++)for(int x=-r;x<=r;x++)for(int z=-r;z<=r;z++){
            if(Math.max(Math.abs(x),Math.abs(z))!=r)continue;
            for(int dy:new int[]{0,1,-1,2,-2,3}){
                var p=base.offset(x,dy,z);
                if(w.isLoaded(p)&&w.getBlockState(p).isAir()&&w.getBlockState(p.above()).isAir()
                        &&w.getBlockState(p.below()).isFaceSturdy(w,p.below(),Direction.UP))return p;
            }
        }
        return null;
    }
    static void death(net.neoforged.neoforge.event.entity.living.LivingDeathEvent e){
        if(!(e.getEntity() instanceof AbstractEntityBarbarian mob)||!(mob.level() instanceof ServerLevel w))return;
        for(var m:get(w).active.values())if(m.defenders.remove(mob.getUUID())){
            if(e.getSource().getEntity() instanceof EntityCitizen g && m.team.containsKey(g.getUUID()))m.credited=true;
        }
    }
}
