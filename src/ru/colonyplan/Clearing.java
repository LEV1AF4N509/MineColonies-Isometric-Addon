package ru.colonyplan;

import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.colony.permissions.Action;
import com.minecolonies.core.colony.buildings.workerbuildings.BuildingBuilder;
import com.minecolonies.core.colony.jobs.JobBuilder;
import com.minecolonies.core.entity.ai.workers.builder.EntityAIStructureBuilder;
import com.minecolonies.core.entity.citizen.EntityCitizen;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import java.util.*;

final class Clearing {
    static final int SIDE=16, DEPTH=8;
    static final Set<Block> EARTH=Set.of(Blocks.DIRT,Blocks.GRASS_BLOCK,Blocks.COARSE_DIRT,Blocks.PODZOL,
        Blocks.ROOTED_DIRT,Blocks.MYCELIUM,Blocks.MUD,Blocks.SAND,Blocks.RED_SAND,Blocks.GRAVEL,Blocks.CLAY,
        Blocks.STONE,Blocks.GRANITE,Blocks.ANDESITE,Blocks.DIORITE,Blocks.TUFF,Blocks.SANDSTONE,Blocks.RED_SANDSTONE,
        Blocks.CALCITE,Blocks.DEEPSLATE,Blocks.SNOW_BLOCK,Blocks.COBBLESTONE);
    static boolean allowed(BlockState s) {
        return !s.hasBlockEntity() && s.getFluidState().isEmpty() && (EARTH.contains(s.getBlock()) ||
            s.is(BlockTags.LEAVES) || s.is(BlockTags.LOGS) || s.is(BlockTags.DIRT) || s.is(BlockTags.BASE_STONE_OVERWORLD)
            || s.is(Blocks.SHORT_GRASS) || s.is(Blocks.TALL_GRASS) || s.is(Blocks.SNOW));
    }
    static int surface(Level w,int x,int z) {return w.getHeight(Heightmap.Types.WORLD_SURFACE,x,z)-1;}
    record Spec(BlockPos corner,int width,int length,int depth,List<ResourceLocation> types) {
        void write(RegistryFriendlyByteBuf b) {
            b.writeBlockPos(corner);b.writeByte(width);b.writeByte(length);b.writeByte(depth);
            b.writeCollection(types,(buf,id)->buf.writeResourceLocation(id));
        }
        static Spec read(RegistryFriendlyByteBuf b) {
            var p=b.readBlockPos();int w=b.readUnsignedByte(),l=b.readUnsignedByte(),d=b.readUnsignedByte();
            int n=b.readVarInt();
            if(n<1||n>64) throw new io.netty.handler.codec.DecoderException("clear types");
            var list=new ArrayList<ResourceLocation>();
            while(n-->0) list.add(b.readResourceLocation());
            return new Spec(p,w,l,d,List.copyOf(list));
        }
        boolean valid() {return width>=1 && width<=SIDE && length>=1 && length<=SIDE && depth>=1 && depth<=DEPTH;}
        int bottom() {return corner.getY()-depth+1;}
    }
    static int top(Level w,int x,int z) {
        int y=w.getHeight(Heightmap.Types.MOTION_BLOCKING,x,z)-1;
        var cursor=new BlockPos.MutableBlockPos();
        while(y>w.getMinBuildHeight()) {
            var state=w.getBlockState(cursor.set(x,y,z));
            if(!state.is(BlockTags.LEAVES) && !state.isAir()) break;
            y--;
        }
        return y;
    }
    static boolean exposed(Level w,BlockPos p) {
        var above=w.getBlockState(p.above());
        return above.isAir() || above.is(BlockTags.LEAVES) || above.is(Blocks.SHORT_GRASS)
            || above.is(Blocks.TALL_GRASS) || above.is(Blocks.SNOW);
    }
    private static boolean rights(ServerPlayer p,IColony c) {
        var perms=c.getPermissions();
        return p.isAlive() && !p.isSpectator() && p.mayBuild() && p.level()==c.getWorld()
            && perms.isColonyMember(p) && perms.hasPermission(p,Action.ACCESS_HUTS)
            && perms.hasPermission(p,Action.MANAGE_HUTS) && perms.hasPermission(p,Action.BREAK_BLOCKS);
    }
    private static boolean protectedSite(IColony c,Spec s,int highest) {
        var min=s.corner.atY(s.bottom());
        var max=s.corner.offset(s.width-1,0,s.length-1).atY(highest);
        var box=AABB.encapsulatingFullBlocks(min,max);
        for(var b:c.getServerBuildingManager().getBuildings().values()) {
            if(box.contains(Vec3.atCenterOf(b.getPosition()))) return true;
            var bounds=b.getCorners();
            if(bounds!=null && box.intersects(AABB.encapsulatingFullBlocks(
                    BlockPos.min(bounds.getA(),bounds.getB()),BlockPos.max(bounds.getA(),bounds.getB())))) return true;
        }
        return false;
    }
    private record Target(BlockPos pos,BlockState state) {}
    private static final Map<IColony,Job> active=new IdentityHashMap<>();
    static String status(IColony c) {
        var j=active.get(c);
        return j==null?"":j.done+"/"+j.total+" • "+j.state;
    }
    static String cancel(ServerPlayer p,IColony c) {
        var j=active.get(c);
        if(j==null) return "Нет активной расчистки";
        if(!j.owner.equals(p.getUUID()) && !rights(p,c)) return "Нет прав для отмены";
        active.remove(c); j.stop();return "Расчистка отменена";
    }
    static String start(ServerPlayer p,IColony c,Spec s) {
        if(!rights(p,c)) return "Нужны права на постройки и разрушение блоков";
        if(active.containsKey(c)) return "Уже есть задание на расчистку";
        if(s==null || !s.valid() || s.types.isEmpty()) return "Выберите блоки в пределах 16×16×8";
        var w=p.serverLevel();
        if(s.bottom()<Math.max(w.getMinBuildHeight()+32,c.getCenter().getY()-12)
                || s.corner.getY()>=w.getMaxBuildHeight()) return "Слишком глубоко относительно центра колонии";
        var blocks=new ArrayList<Target>();
        int highest=s.corner.getY();
        for(int i=0;i<s.width;i++) for(int k=0;k<s.length;k++) {
            var a=s.corner.offset(i,0,k);
            if(!w.isInWorldBounds(a) || !w.isLoaded(a) || !c.isCoordInColony(w,a) ||
                !w.getWorldBorder().isWithinBounds(a)) return "Участок должен быть внутри загруженной колонии";
            if(i==0 && k==0 && top(w,a.getX(),a.getZ())!=s.corner.getY()) return "Высота изменилась. Выберите опору заново";
            int y=surface(w,a.getX(),a.getZ());
            highest=Math.max(highest,y);
            for(;y>=s.bottom();y--) {
                var q=a.atY(y);var state=w.getBlockState(q);
                if(state.isAir()) continue;
                if(!allowed(state)||!s.types.contains(BuiltInRegistries.BLOCK.getKey(state.getBlock()))) break;
                if(!w.mayInteract(p,q)) return "На участке есть защищённые блоки";
                blocks.add(new Target(q,state));
            }
        }
        if(protectedSite(c,s,highest)) return "Участок пересекает здание колонии";
        if(blocks.isEmpty()) return "Нет выбранных блоков на поверхности";
        blocks.sort(Comparator.comparingInt((Target t)->t.pos.getY()).reversed());
        var job=new Job(c,p.getUUID(),s,blocks);
        active.put(c,job);
        return "Расчистка принята • "+blocks.size()+" бл.";
    }
    static void stop(net.neoforged.neoforge.event.server.ServerStoppedEvent e) {active.clear();}
    static void tick(LevelTickEvent.Post e) {
        if(active.isEmpty() || !(e.getLevel() instanceof ServerLevel w) || w.getGameTime()%5!=0) return;
        active.values().removeIf(job->{
            if(job.colony.getWorld()!=w) return job.colony.getWorld()==null;
            var p=w.getServer().getPlayerList().getPlayer(job.owner);
            String end;
            try {end=p==null || !rights(p,job.colony)?"Нет доступа к расчистке":job.step(w,p);}
            catch(RuntimeException ex) {LogUtils.getLogger().error("Clearing stopped",ex);end="Ошибка расчистки";}
            if(end==null) return false;
            job.stop();
            if(p!=null) p.sendSystemMessage(Component.literal(end+" • "+job.done+"/"+job.total));
            return true;
        });
    }
    private static final class Job {
        final IColony colony;
        final UUID owner;
        final Spec area;
        final List<Target> todo;
        final int total,highest;
        EntityCitizen worker;
        Target target;
        long nextWalk,nextCheck,stuckSince;
        int progress,done;
        String state="Ждём строителя";
        Object path;
        Job(IColony c,UUID id,Spec s,List<Target> blocks) {
            colony=c;owner=id;area=s;todo=blocks;total=blocks.size();
            highest=Math.max(s.corner.getY(),blocks.getFirst().pos.getY());
        }
        void stop() {
            if(worker!=null && path!=null && path==worker.getNavigation().getPathResult()) worker.getNavigation().stop();
            path=null;
        }
        boolean available(EntityCitizen g) {
            if(g==null || !g.isAlive() || g.isRemoved() || g.getCitizenData()==null || g.getCitizenData().isAsleep()) return false;
            var d=g.getCitizenData();
            return d.getColony()==colony && d.getJob() instanceof JobBuilder job &&
                job.getWorkerAI() instanceof EntityAIStructureBuilder && d.getWorkBuilding() instanceof BuildingBuilder b
                && !b.hasWorkOrder() && b.getBuildingLevel()>0 && g.getThreatTable().getTargetMob()==null;
        }
        String step(ServerLevel w,ServerPlayer p) {
            if(todo.isEmpty()) return done==total?"Расчистка завершена":"Расчистка завершена, часть блоков пропущена";
            long now=w.getGameTime();
            if(now<nextCheck) return null;
            if(!available(worker)) {
                stop();worker=null;progress=0;
                for(var citizen:colony.getCitizenManager().getCitizens())
                    if(citizen.getEntity().orElse(null) instanceof EntityCitizen g && available(g)
                        && (worker==null || g.blockPosition().distSqr(area.corner)<worker.blockPosition().distSqr(area.corner))) worker=g;
                if(worker==null) {state="Ждём строителя";nextCheck=now+40;return null;}
                stuckSince=0;
            }
            if(target==null) {
                int y=todo.getFirst().pos.getY();
                target=todo.stream().takeWhile(t->t.pos.getY()==y)
                    .min(Comparator.comparingDouble(t->worker.distanceToSqr(Vec3.atCenterOf(t.pos)))).orElseThrow();
                progress=0;stuckSince=0;
            }
            BlockPos pos=target.pos;
            if(!w.isLoaded(pos)) {state="Чанк выгружен";nextCheck=now+40;return null;}
            var live=w.getBlockState(pos);
            if(live.getBlock()!=target.state.getBlock() || !allowed(live) || !exposed(w,pos)) {
                todo.remove(target);target=null;return null;
            }
            if(live!=target.state) {
                // Leaf distance changes as neighbouring logs disappear.
                int index=todo.indexOf(target);
                target=new Target(pos,live);todo.set(index,target);
            }
            if(!w.mayInteract(p,pos) || !w.getWorldBorder().isWithinBounds(pos) || !colony.isCoordInColony(w,pos))
                return "Участок больше недоступен";
            var ai=(EntityAIStructureBuilder)worker.getCitizenData().getJob().getWorkerAI();
            var material=live.is(BlockTags.LEAVES)?Blocks.OAK_LOG.defaultBlockState():
                    live.is(Blocks.SHORT_GRASS)||live.is(Blocks.TALL_GRASS)?Blocks.DIRT.defaultBlockState():live;
            if(!ai.holdEfficientTool(material,pos)) {
                state="Ждём инструмент";nextCheck=now+60;stuckSince=0;progress=0;return null;
            }
            var tool=worker.getMainHandItem();
            if(tool.isEmpty() || !tool.isDamageableItem() || tool.getDestroySpeed(material)<=1
                    || target.state.requiresCorrectToolForDrops() && !tool.isCorrectToolForDrops(target.state)) {
                state="Нет подходящего инструмента";nextCheck=now+60;return null;
            }
            var center=Vec3.atCenterOf(pos);
            // Work high exposed columns from nearby open ground, never from underground.
            var feet=worker.blockPosition();
            boolean outside=feet.getY()>top(w,feet.getX(),feet.getZ());
            var reach=outside && center.y>worker.getEyeY()?new Vec3(center.x,worker.getEyeY(),center.z):center;
            if(worker.getEyePosition().distanceToSqr(reach)>16 || pos.equals(worker.blockPosition().below())) {
                state="Строитель в пути";
                if(stuckSince==0) stuckSince=now;
                if(now-stuckSince>600) return "Строитель не нашёл проход";
                if(now>=nextWalk) {
                    var dest=pos;
                    double best=Double.MAX_VALUE;
                    for(int dx=-3;dx<=3;dx++) for(int dz=-3;dz<=3;dz++) {
                        if(dx*dx+dz*dz>10 || dx==0&&dz==0)continue;
                        var q=pos.offset(dx,0,dz);
                        if(!w.isLoaded(q))continue;
                        q=q.atY(top(w,q.getX(),q.getZ())+1);
                        if(q.getY()>pos.getY()+1 || !w.getBlockState(q).isAir() || !w.getBlockState(q.above()).isAir()
                           || !w.getBlockState(q.below()).isFaceSturdy(w,q.below(),Direction.UP)) continue;
                        var distance=worker.blockPosition().distSqr(q);
                        if(distance<best) {dest=q;best=distance;}
                    }
                    var nav=worker.getNavigation();
                    if(path==null || path!=nav.getPathResult() || nav.isDone()) {
                        nav.moveTo(dest.getX()+.5,dest.getY(),dest.getZ()+.5,1.0);path=nav.getPathResult();
                    }
                    nextWalk=now+40;
                }
                return null;
            }
            stop();
            if(!worker.getNavigation().isDone())worker.getNavigation().stop();
            if(!w.getEntitiesOfClass(LivingEntity.class,new AABB(pos.above())).isEmpty()) {
                state="Уберите юнитов";nextCheck=now+20;return null;
            }
            state="Копает";worker.getLookControl().setLookAt(center.x,center.y,center.z);
            worker.swing(InteractionHand.MAIN_HAND);
            progress+=5;
            if(progress<Math.max(10,ai.getBlockMiningTime(target.state,pos))) return null;
            if(protectedSite(colony,area,highest) || w.getBlockEntity(pos)!=null ||
                    NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(w,pos,target.state,p)).isCanceled())
                return "Расчистка остановлена защитой";
            if(w.getBlockState(pos)!=target.state) return "Блок изменился";
            var drops=Block.getDrops(target.state,w,pos,null,worker,tool);
            if(!w.destroyBlock(pos,false,worker)) return "Блок не удалось убрать";
            tool.hurtAndBreak(1,worker,EquipmentSlot.MAINHAND);
            for(var stack:drops) {
                var left=ItemHandlerHelper.insertItemStacked(worker.getInventoryCitizen(),stack,false);
                if(!left.isEmpty()) Block.popResource(w,pos,left);
            }
            ai.incrementActionsDoneAndDecSaturation();
            todo.remove(target);target=null;done++;
            return null;
        }
    }
}
