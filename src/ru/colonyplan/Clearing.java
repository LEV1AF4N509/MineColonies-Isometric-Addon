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
            s.is(BlockTags.LOGS) && BuiltInRegistries.BLOCK.getKey(s.getBlock()).getNamespace().equals("minecraft"));
    }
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
    private static boolean protectedSite(IColony c,Spec s) {
        var min=s.corner.atY(s.bottom());
        var max=s.corner.offset(s.width-1,0,s.length-1);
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
        int highest=Integer.MIN_VALUE;
        var blocks=new ArrayList<Target>();
        for(int i=0;i<s.width;i++) for(int k=0;k<s.length;k++) {
            var a=s.corner.offset(i,0,k);
            if(!w.isInWorldBounds(a) || !w.isLoaded(a) || !c.isCoordInColony(w,a) ||
                !w.getWorldBorder().isWithinBounds(a)) return "Участок должен быть внутри загруженной колонии";
            int y=top(w,a.getX(),a.getZ());
            highest=Math.max(highest,y);
            if(y>s.corner.getY()) return "Высота изменилась. Выделите участок заново";
            for(;y>=s.bottom();y--) {
                var q=a.atY(y);var state=w.getBlockState(q);
                if(state.isAir()) continue;
                if(!allowed(state)||!s.types.contains(BuiltInRegistries.BLOCK.getKey(state.getBlock()))) break;
                if(!w.mayInteract(p,q)) return "На участке есть защищённые блоки";
                blocks.add(new Target(q,state));
            }
        }
        if(highest!=s.corner.getY()) return "Обновите высоту выделения";
        if(protectedSite(c,s)) return "Участок пересекает здание колонии";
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
        final int total;
        EntityCitizen worker;
        Target target;
        long nextWalk,nextCheck,stuckSince;
        int progress,done;
        String state="Ждём строителя";
        Object path;
        Job(IColony c,UUID id,Spec s,List<Target> blocks) {
            colony=c;owner=id;area=s;todo=blocks;total=blocks.size();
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
            if(w.getBlockState(pos)!=target.state || !exposed(w,pos)) {
                todo.remove(target);target=null;return null;
            }
            if(!w.mayInteract(p,pos) || !w.getWorldBorder().isWithinBounds(pos) || !colony.isCoordInColony(w,pos))
                return "Участок больше недоступен";
            var ai=(EntityAIStructureBuilder)worker.getCitizenData().getJob().getWorkerAI();
            if(!ai.holdEfficientTool(target.state,pos)) {
                state="Ждём инструмент";nextCheck=now+60;stuckSince=0;progress=0;return null;
            }
            var tool=worker.getMainHandItem();
            if(tool.isEmpty() || !tool.isDamageableItem() || tool.getDestroySpeed(target.state)<=1
                    || target.state.requiresCorrectToolForDrops() && !tool.isCorrectToolForDrops(target.state)) {
                state="Нет подходящего инструмента";nextCheck=now+60;return null;
            }
            var center=Vec3.atCenterOf(pos);
            if(worker.getEyePosition().distanceToSqr(center)>16 || pos.equals(worker.blockPosition().below())) {
                state="Строитель в пути";progress=0;
                if(stuckSince==0) stuckSince=now;
                if(now-stuckSince>600) return "Строитель не нашёл проход";
                if(now>=nextWalk) {
                    var dest=pos;
                    double best=Double.MAX_VALUE;
                    for(var dir:Direction.Plane.HORIZONTAL) for(int h=-1;h<=1;h++) {
                        var q=pos.relative(dir).above(h);
                        if(!w.isLoaded(q) || !w.getBlockState(q).isAir() || !w.getBlockState(q.above()).isAir()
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
            if(!w.getEntitiesOfClass(LivingEntity.class,new AABB(pos.above())).isEmpty()) {
                state="Уберите юнитов";nextCheck=now+20;return null;
            }
            state="Копает";worker.getLookControl().setLookAt(center.x,center.y,center.z);
            worker.swing(InteractionHand.MAIN_HAND);
            progress+=5;
            if(progress<Math.max(10,ai.getBlockMiningTime(target.state,pos))) return null;
            if(protectedSite(colony,area) || w.getBlockEntity(pos)!=null ||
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
