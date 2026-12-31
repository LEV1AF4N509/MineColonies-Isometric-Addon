package ru.colonyplan;

import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.colony.colonyEvents.IColonyRaidEvent;
import com.minecolonies.api.colony.permissions.Action;
import com.minecolonies.api.entity.ai.combat.CombatAIStates;
import com.minecolonies.api.entity.ai.statemachine.AIEventTarget;
import com.minecolonies.api.entity.ai.statemachine.AIOneTimeEventTarget;
import com.minecolonies.api.entity.ai.statemachine.states.AIBlockingEventType;
import com.minecolonies.api.entity.ai.statemachine.states.AIWorkerState;
import com.minecolonies.api.entity.ai.statemachine.states.IAIState;
import com.minecolonies.api.entity.mobs.AbstractEntityMinecoloniesRaider;
import com.minecolonies.core.entity.citizen.EntityCitizen;
import com.minecolonies.core.entity.ai.workers.guard.AbstractEntityAIGuard;
import com.minecolonies.core.entity.ai.workers.guard.EntityAIMelee;
import com.minecolonies.core.colony.jobs.guard.JobHuscarl;
import com.minecolonies.api.equipment.ModEquipmentTypes;
import com.minecolonies.api.util.InventoryUtils;
import com.minecolonies.core.entity.pathfinding.pathjobs.IDestinationPathJob;
import com.minecolonies.core.entity.pathfinding.pathresults.PathResult;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.MagmaCube;
import net.minecraft.world.entity.monster.Slime;
import net.minecraft.world.entity.monster.Spider;
import net.minecraft.world.entity.monster.piglin.Piglin;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import java.util.*;

final class Orders {
    private record Order(IColony colony, int citizen, UUID player, BlockPos pos, UUID enemy, long expires, Movement movement) {}

    private static final class Movement {
        long patrolUntil,legUntil;
        int leg;
        BlockPos waypoint;
        UUID ward;
        Camps.Mission mission;
        UUID soldier;
        String escort="";
        BlockPos destination(BlockPos center) {return waypoint==null?center:waypoint;}

        void patrol(ServerLevel world,Order order,EntityCitizen g,long now) {
            if(patrolUntil==0) {
                if(!arrived(g,order.pos)) return;
                patrolUntil=now+1200;
                leg=order.citizen%4;
            }
            if(now<legUntil && waypoint!=null && !arrived(g,waypoint) && clear(world,waypoint)) return;
            if(g.getThreatTable().getTargetMob()!=null) return;
            // Choose a nearby point connected by a short walk on the same floor.
            for(int i=0;i<4;i++) {
                var dir=Direction.from2DDataValue((leg++)&3);
                var next=order.pos;
                for(int d=1;d<=4;d++) {
                    var q=order.pos.relative(dir,d);
                    if(!world.isLoaded(q) || !order.colony.isCoordInColony(world,q) ||
                            !world.getWorldBorder().isWithinBounds(q) || !clear(world,q)
                            || !world.getBlockState(q.below()).isFaceSturdy(world,q.below(),Direction.UP)
                            || world.getBlockState(q).getBlock() instanceof net.minecraft.world.level.block.BaseFireBlock
                            || world.getBlockState(q.below()).is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK)) break;
                    next=q;
                }
                if(!arrived(g,next)) {waypoint=next;legUntil=now+140;nextAttempt=0;return;}
            }
            waypoint=order.pos;legUntil=now+60;
        }
        private PathResult<?> requested;
        private long nextAttempt;
        private BlockPos lastStart;
        private int retryDelay=20;
        private Runnable detach;

        void deferPatrol(EntityCitizen guard) {
            if(!(guard.getCitizenData().getJob().getWorkerAI() instanceof AbstractEntityAIGuard<?,?> ai)) return;
            // MineColonies schedules patrol/follow/rally in NO_TARGET. Only defer that
            // idle state during a march. Its combat events run first and remain enabled.
            var hold=new AIEventTarget<IAIState>(AIBlockingEventType.STATE_BLOCKING,
                    ()->ai.getState()==CombatAIStates.NO_TARGET && guard.getThreatTable().getTargetMob()==null
                            && guard.getLastHurtByMob()==null && guard.getHealth()>guard.getMaxHealth()*.5,
                    CombatAIStates.NO_TARGET,1);
            ai.registerTarget(hold);
            detach=()->ai.getStateAI().removeTransition(hold);
        }

        void finish(EntityCitizen guard) {
            if(mission!=null)mission.leave(soldier);
            if(detach!=null) detach.run();
            if(guard!=null && requested!=null && guard.getNavigation().getPathResult()==requested
                    && !guard.getNavigation().isDone()) guard.getNavigation().stop();
        }

        void toward(EntityCitizen guard,BlockPos pos,boolean chase) {
            var nav=guard.getNavigation();
            var job=nav.getPathResult();
            if(job!=null && !nav.isDone()) {
                if(job.getJob() instanceof IDestinationPathJob path && path.getDestination()!=null) {
                    var destination=path.getDestination();
                    if(destination.equals(pos) || chase && destination.closerThan(pos,3)) return;
                }
                // Never cancel an in-flight calculation just because the mob moved.
                if(job==requested && job.isComputing()) return;
            }
            long now=guard.level().getGameTime();
            if(now<nextAttempt) return;
            // A partial path can finish at the same obstacle repeatedly. Back off
            // there, but resume normal cadence after making progress.
            if(!chase && requested!=null && lastStart!=null && lastStart.closerThan(guard.blockPosition(),1.5)
                    && nav.isDone() && requested.failedToReachDestination()) retryDelay=Math.min(160,retryDelay*2);
            else retryDelay=20;
            lastStart=guard.blockPosition();
            nextAttempt=now+(chase?10:retryDelay);
            // moveTo always cancels the previous path, even for an identical position.
            nav.moveTo(pos.getX()+.5,pos.getY(),pos.getZ()+.5,1.15);
            if(nav.getPathResult()!=job) requested=nav.getPathResult();
        }
    }
    static Survey.Route route(EntityCitizen g) {
        var order=active.get(g.getUUID());
        var path=g.getNavigation().getPath();
        boolean moving=path!=null && !path.isDone() && path.getNodeCount()>0;
        if(order==null && !moving) return null;
        var goal=order==null?path.getEndNode().asBlockPos():order.movement.destination(order.pos);
        UUID enemy=order==null?null:order.enemy;
        if(enemy!=null && g.level() instanceof ServerLevel level) {
            var target=level.getEntity(enemy);
            if(target==null || !target.isAlive()) return null;
            goal=target.blockPosition();
        }
        // A partial path to a fence or an unrelated AI job is not a route to the order.
        if(order!=null && moving && !path.getEndNode().asBlockPos().closerThan(goal,enemy==null?1.6:3)) moving=false;
        var nodes=new ArrayList<BlockPos>();
        if(moving) {
            int start=Math.max(0,path.getNextNodeIndex()),end=path.getNodeCount();
            // Keep turns and changes in slope. Show any unreported remainder as a dashed guide.
            for(int i=start;i<end && nodes.size()<Survey.Route.LIMIT;i++) {
                var p=path.getNodePos(i);
                if(i>start && i+1<end && p.subtract(path.getNodePos(i-1)).equals(path.getNodePos(i+1).subtract(p))) continue;
                nodes.add(p);
            }
        }
        return new Survey.Route(goal,enemy,order!=null,List.copyOf(nodes),order==null?"":order.movement.escort);
    }
    private static final Map<UUID,Order> active=new HashMap<>();

    private static final int RANGE=256;
    // MinecoloniesAdvancedPathNavigate sends the guard home for jobs longer than
    // 900 blocks. Leave room for its adjusted path start on ladders and in water.
    private static final int MAX_MARCH=890;

    // Raid membership must come from the raid itself. Rival soldiers and MineColonies
    // raiders both implement Enemy even after disengaging or when fighting another colony.
    private static Map<UUID,LivingEntity> raiders(IColony c) {
        Map<UUID,LivingEntity> result=new LinkedHashMap<>();
        if(!(c.getWorld() instanceof ServerLevel level)) return result;
        for(var event:c.getEventManager().getEvents().values()) {
            if(event instanceof IColonyRaidEvent raid && raid.isRaidActive())
                for(var e:raid.getEntities()) if(e instanceof AbstractEntityMinecoloniesRaider r && r.getColony()==c)
                    result.put(r.getUUID(),r);
        }
        if(ModList.get().isLoaded("rivalcolonies")) Rivals.add(level,c,result);
        result.values().removeIf(e->!e.isAlive() || e.level()!=level || e.isRemoved() ||
            e.isInvulnerable() || !e.blockPosition().closerThan(c.getCenter(),RANGE));
        return result;
    }
    @SuppressWarnings("deprecation") // Same light test as 1.21.1 SpiderTargetGoal.canUse().
    private static boolean brightForSpider(Spider spider) {
        return spider.getLightLevelDependentMagicValue()>=.5f;
    }

    private static boolean engaged(IColony c, Mob mob) {
        if(mob.getLastHurtByMob() instanceof EntityCitizen guard && guard.getCitizenData()!=null
                && guard.getCitizenData().getColony()==c && guard.isAlive()
                && mob.tickCount-mob.getLastHurtByMobTimestamp()<=100)return true;
        for(var order:active.values()) if(order.colony==c && mob.getUUID().equals(order.enemy))return true;
        return false;
    }

    private static boolean hostile(IColony c, ServerLevel level, Mob mob) {
        if (!(mob instanceof Enemy) || mob instanceof EntityCitizen || mob instanceof AbstractEntityMinecoloniesRaider
                || (ModList.get().isLoaded("rivalcolonies") && Rivals.soldier(mob))
                || mob instanceof OwnableEntity pet && pet.getOwnerUUID()!=null
                || mob.level()!=level || !mob.isAlive() || mob.isRemoved() || mob.isInvulnerable()
                || !mob.isAttackable() || !mob.canBeSeenAsEnemy() || mob.isNoAi()) return false;
        var pos=mob.blockPosition();
        if (!pos.closerThan(c.getCenter(),RANGE) || !level.isLoaded(pos)
                || !level.getWorldBorder().isWithinBounds(pos) || !c.isCoordInColony(level,pos)) return false;

        var victim=mob.getTarget();
        boolean hunting=victim!=null && victim.isAlive() && (victim instanceof ServerPlayer
                || victim instanceof EntityCitizen citizen && citizen.getCitizenData()!=null
                && citizen.getCitizenData().getColony()==c);
        // Enemy alone includes peaceful endermen, unprovoked piglins and harmless tiny slimes.
        if ((mob instanceof NeutralMob || mob instanceof Piglin || mob instanceof Warden) && !hunting) return false;
        if (mob instanceof Spider spider && !hunting && brightForSpider(spider) && !engaged(c,mob)) return false;
        if (mob instanceof Slime slime && !(mob instanceof MagmaCube) && slime.getSize()<=1) return false;
        // Don't fill the surface map with unrelated cave spawns. Keep active attacks visible.
        return hunting || pos.getY()+8>=level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,pos.getX(),pos.getZ())
                || engaged(c,mob);
    }

    static Map<UUID,LivingEntity> attackers(IColony c) {
        var result=raiders(c);
        if(c.getWorld() instanceof ServerLevel w){
            var m=Camps.get(w).active.get(c.getID());
            if(m!=null && !m.back)for(var mob:m.foes(w))if(result.size()<256)result.put(mob.getUUID(),mob);
        }
        if(c.getWorld() instanceof ServerLevel level && result.size()<256) {
            var box=new AABB(c.getCenter()).inflate(RANGE);
            var mobs=level.getEntitiesOfClass(Mob.class,box,mob->hostile(c,level,mob));
            mobs.sort(Comparator.comparingDouble(m->engaged(c,m)?-1:m.blockPosition().distSqr(c.getCenter())));
            for(var mob:mobs) {
                if(result.size()>=256) break;
                result.put(mob.getUUID(),mob);
            }
        }
        return result;
    }
    private static class Rivals {
        static boolean soldier(Mob mob) { return mob instanceof com.rivalcolonies.entity.AbstractRivalSoldier; }
        static void add(ServerLevel level,IColony c,Map<UUID,LivingEntity> result) {
            for(var raid:com.rivalcolonies.raid.RaidManager.getActiveRaids()) {
                if(raid.isOver() || raid.getLevel()!=level || raid.getColonyId()!=c.getID()) continue;
                var rival=com.rivalcolonies.data.RivalSavedData.get(level.getServer()).getById(raid.getRivalId());
                if(rival!=null && rival.getPact(com.rivalcolonies.diplomacy.Diplomacy.key(level,c))
                        ==com.rivalcolonies.data.PactType.ALLIANCE) continue;
                for(var id:raid.getSoldiers()) {
                    var e=level.getEntity(id);
                    if(e instanceof com.rivalcolonies.entity.AbstractRivalSoldier soldier && raid.getId().equals(soldier.getRaidId()))
                        result.put(id,soldier);
                    if(e instanceof EntityCitizen other && other.getCitizenData()!=null
                            && other.getCitizenData().getColony()!=null && other.getCitizenData().getColony()!=c
                            && !Survey.allied(c,other.getCitizenData().getColony())
                            && other.getCitizenData().getJob()!=null && other.getCitizenData().getJob().isGuard())
                        result.put(id,other);
                }
            }
        }
    }
    static EntityCitizen guard(IColony c,int id) {
        var citizen=c.getCitizenManager().getCivilian(id);
        if(citizen==null || citizen.getColony()!=c || citizen.getJob()==null || !citizen.getJob().isGuard()) return null;
        return citizen.getEntity().orElse(null) instanceof EntityCitizen g && g.getCitizenData()==citizen &&
                g.level()==c.getWorld() && g.isAlive() ? g:null;
    }
    private static boolean clear(ServerLevel level,BlockPos pos) {
        var floor=pos.below();
        var support=level.getBlockState(floor).getCollisionShape(level,floor);
        return !support.isEmpty() && support.max(Direction.Axis.Y)<=1
                && level.getBlockState(pos).getCollisionShape(level,pos).isEmpty()
                && level.getBlockState(pos.above()).getCollisionShape(level,pos.above()).isEmpty()
                && level.getFluidState(pos).isEmpty() && level.getFluidState(pos.above()).isEmpty();
    }
    // Spread a squad over adjacent walkable cells on the chosen floor, without
    // assigning the far side of a wall or a different floor as a shortcut.
    private static List<BlockPos> places(ServerLevel world,IColony colony,BlockPos pos,int size) {
        var result=new ArrayList<BlockPos>();
        result.add(pos);
        if(size>1) for(var direction:Direction.Plane.HORIZONTAL) {
            var adjacent=pos.relative(direction);
            if(world.isLoaded(adjacent) && world.getWorldBorder().isWithinBounds(adjacent)
                    && colony.isCoordInColony(world,adjacent) && clear(world,adjacent)
                    && world.getBlockState(adjacent.below()).isFaceSturdy(world,adjacent.below(),Direction.UP))
                result.add(adjacent);
        }
        return result;
    }
    private static boolean arrived(EntityCitizen g,BlockPos pos) {
        double x=g.getX()-pos.getX()-.5, z=g.getZ()-pos.getZ()-.5;
        return Math.abs(g.getY()-pos.getY())<=.75 && x*x+z*z<=1.5*1.5;
    }
    private static EntityCitizen resident(ServerLevel level,IColony c,UUID id){
        if(!(level.getEntity(id) instanceof EntityCitizen e) || !e.isAlive() || e.isRemoved()
                || !c.isCoordInColony(level,e.blockPosition()))return null;
        var d=e.getCitizenData();
        return d!=null && d.getColony()==c && d.getEntity().orElse(null)==e
                && (d.getJob()==null || !d.getJob().isGuard())?e:null;
    }
    private static void escort(ServerLevel w,Order o,EntityCitizen g,EntityCitizen ward){
        var m=o.movement;
        m.waypoint=ward.blockPosition();
        var last=ward.tickCount-ward.getLastHurtByMobTimestamp()<100?ward.getLastHurtByMob():null;
        var threat=w.getEntitiesOfClass(Mob.class,ward.getBoundingBox().inflate(12),
                mob->(mob.getTarget()==ward || mob==last) && canAttack(g,mob)
                    && (hostile(o.colony,w,mob) || mob instanceof AbstractEntityMinecoloniesRaider r && r.getColony()==o.colony && mob.isAlive()))
                .stream().min(Comparator.comparingDouble(mob->mob.distanceToSqr(ward))).orElse(null);
        if(threat!=null && equipped(g)){
            direct(g,o,threat,false);
            return;
        }
        double d=g.distanceToSqr(ward);
        if(d<=6.25){
            var nav=g.getNavigation();
            if(m.requested!=null && m.requested==nav.getPathResult() && !nav.isDone())nav.stop();
            return;
        }
        if(d<16 && g.getThreatTable().getTargetMob()!=null)return;
        if(d>=12.25)m.toward(g,m.waypoint,true);
    }
    static String give(ServerPlayer p,IColony c,ColonyPlan.Request q) {
        if(!c.getPermissions().hasPermission(p,Action.RALLY_GUARDS)) return "Нет права на сбор стражи";
        var world=p.serverLevel();
        var pos=q.target();
        LivingEntity enemy=null;
        EntityCitizen ward=null;
        if(q.action()==ColonyPlan.ESCORT){
            ward=resident(world,c,q.enemy());
            if(ward==null)return "Житель за пределами колонии или недоступен";
            pos=ward.blockPosition();
        } else if(q.action()==ColonyPlan.ATTACK) {
            enemy=attackers(c).get(q.enemy());
            if(enemy==null) return "Враг больше недоступен";
            pos=enemy.blockPosition();
        } else if(q.action()==ColonyPlan.MOVE) {
            if(!world.isInWorldBounds(pos) || !world.isLoaded(pos) || !c.isCoordInColony(world,pos)
                    || !world.getWorldBorder().isWithinBounds(pos)) return "Выберите точку внутри колонии";
            if(!clear(world,pos)) return "Выберите свободную точку на суше";
        } else return "Неизвестный приказ";
        int count=0,unarmed=0;
        var ids=new LinkedHashSet<>(q.guards());
        var available=enemy==null && ward==null?places(world,c,pos,ids.size()):List.<BlockPos>of();
        for(int id:ids) {
            var g=guard(c,id);
            if(g==null || enemy!=null && !canAttack(g,enemy)) continue;
            if(enemy!=null && !equipped(g)){unarmed++;continue;}
            BlockPos destination=pos;
            if(!available.isEmpty()) {
                destination=available.stream().min(Comparator.comparingDouble(g.blockPosition()::distSqr)).orElseThrow();
                available.remove(destination);
            }
            if(!g.blockPosition().closerThan(destination,MAX_MARCH)) continue;
            var order=new Order(c,id,p.getUUID(),destination,enemy==null?null:enemy.getUUID(),ward==null?world.getGameTime()+1200:Long.MAX_VALUE,new Movement());
            if(ward!=null){
                order.movement.ward=ward.getUUID();
                order.movement.escort=net.minecraft.util.StringUtil.truncateStringIfNecessary(ward.getCitizenData().getName(),96,false);
            }
            var previous=active.put(g.getUUID(),order);
            if(previous!=null) {
                boolean same=Objects.equals(previous.movement.ward,order.movement.ward) && Objects.equals(previous.enemy,order.enemy) && (enemy!=null || previous.pos.equals(destination));
                previous.movement.finish(same?null:g);
                if(same) order.movement.requested=previous.movement.requested;
                if(!Objects.equals(previous.enemy,order.enemy)) release(g,previous);
            }
            if(enemy==null) {
                order.movement.deferPatrol(g);
                if(order.movement.requested==null && g.getThreatTable().getTargetMob()==null)
                    g.getNavigation().stop();
            }
            else if(order.movement.requested==null)g.getNavigation().stop();
            if(ward!=null)escort(world,order,g,ward);
            else direct(g,order,enemy,true);
            count++;
        }
        if(count==0) return unarmed>0?"Атака невозможна • выдайте стражнику подходящее оружие":"Нет доступных стражников";
        return (ward!=null?"Сопровождение • "+ward.getCitizenData().getName():enemy==null?"Сбор  "+pos.getX()+" "+pos.getY()+" "+pos.getZ()+" • патруль 60 с":"Атака  "+enemy.getName().getString())
                +"   •   "+count+" / "+q.guards().size()+(unarmed>0?" • Без оружия: "+unarmed:"");
    }
    static boolean equipped(EntityCitizen g) {
        var d=g.getCitizenData();
        if(!(d.getJob().getWorkerAI() instanceof EntityAIMelee))return true;
        var type=d.getJob() instanceof JobHuscarl?ModEquipmentTypes.axe.get():ModEquipmentTypes.sword.get();
        return d.getWorkBuilding()!=null && InventoryUtils.getFirstSlotOfItemHandlerContainingEquipment(
                g.getInventoryCitizen(),type,0,d.getWorkBuilding().getMaxEquipmentLevel())>=0;
    }
    private static boolean canAttack(EntityCitizen g, LivingEntity target) {
        return !g.isAlliedTo(target) && !target.isAlliedTo(g) && g.canAttack(target);
    }
    private static void release(EntityCitizen guard,Order order) {
        if(order.enemy==null) return;
        var old=guard.getThreatTable().getTargetMob();
        if(old!=null && order.enemy.equals(old.getUUID())) guard.getThreatTable().removeCurrentTarget();
    }
    private static void direct(EntityCitizen g,Order order,LivingEntity target,boolean first) {
        var pos=target==null?order.movement.destination(order.pos):target.blockPosition();
        if(target==null && order.movement.patrolUntil!=0 && g.getThreatTable().getTargetMob()!=null) return;
        var worker=g.getCitizenData().getJob().getWorkerAI();
        if(worker instanceof AbstractEntityAIGuard<?,?> ai) {
            var state=ai.getState();
            if(state==AIWorkerState.GUARD_FLEE || state==AIWorkerState.GUARD_REGEN
                    || target==null && (state==AIWorkerState.PREPARING || state==CombatAIStates.ATTACKING)) return;
        }
        if(first && target==null && worker instanceof AbstractEntityAIGuard<?,?> ai
                && ai.getState()==AIWorkerState.GUARD_SLEEP && ai.canHelp(g.blockPosition())) {
            // canHelp performs the guard's normal wake-up, then leave the sleep state.
            ai.registerTarget(new AIOneTimeEventTarget<>(CombatAIStates.NO_TARGET));
        }
        if(target!=null) {
            var threats=g.getThreatTable();
            if(first || threats.getTargetMob()!=target) {
                if(threats.getTargetMob()!=null && threats.getTargetMob()!=target) threats.resetCurrentTargetThreat();
                if(threats.getThreatFor(target)<100) threats.addThreat(target,120);
                if(worker instanceof AbstractEntityAIGuard<?,?> ai)
                    ai.startHelpCitizen(target);
            }
            if(worker instanceof EntityAIMelee) {
                if(g.distanceToSqr(target)<=4 && g.hasLineOfSight(target)) {
                    if(!g.getNavigation().isDone())g.getNavigation().stop();
                    return;
                }
            } else if(g.distanceToSqr(target)<100 || worker instanceof AbstractEntityAIGuard<?,?> ai
                    && ai.getState()==CombatAIStates.ATTACKING && !g.getNavigation().isDone()
                    && g.getNavigation().getPathResult()!=order.movement.requested) return;
        } else if(arrived(g,pos)) {
            if(first) g.getNavigation().stop();
            return;
        }
        if(g.blockPosition().closerThan(pos,MAX_MARCH) && g.level().isLoaded(pos)) order.movement.toward(g,pos,target!=null);
    }
    static void deploy(EntityCitizen g,Camps.Mission m){
        var move=new Movement();
        move.mission=m;move.soldier=g.getUUID();move.waypoint=m.camp;
        var order=new Order(m.colony,g.getCitizenData().getId(),m.leader,g.blockPosition(),null,Long.MAX_VALUE,move);
        var prev=active.put(g.getUUID(),order);
        if(prev!=null){prev.movement.finish(g);release(g,prev);}
        g.getNavigation().stop();move.deferPatrol(g);
    }
    private static boolean march(ServerLevel w,ServerPlayer p,Order o,EntityCitizen g){
        var m=o.movement.mission;
        var here=g.blockPosition();
        if(m.back && (here.closerThan(o.pos,4) || w.getGameTime()>m.until)){
            if(here.closerThan(o.pos,4))m.arrive(p,g);
            o.movement.finish(g);return true;
        }
        w.getChunkSource().addRegionTicket(Camps.MARCH,new net.minecraft.world.level.ChunkPos(here),3,m.camp.asLong());
        var goal=m.back?o.pos:m.camp;
        LivingEntity enemy=null;
        if(!m.back && here.closerThan(goal,36)){
            enemy=m.foes(w).stream().filter(t->canAttack(g,t))
                    .min(Comparator.comparingDouble(t->t.distanceToSqr(g))).orElse(null);
            if(enemy!=null)m.defenders.add(enemy.getUUID());
        }
        if(enemy!=null){
            o.movement.waypoint=enemy.blockPosition();direct(g,o,enemy,false);
        }else{
            if(!m.back && w.isLoaded(goal)){
                var safe=Camps.stand(w,goal);
                if(safe!=null)goal=safe;
            }
            o.movement.waypoint=goal;
            if(!arrived(g,goal))o.movement.toward(g,goal,false);
        }
        return false;
    }
    static void tick(LevelTickEvent.Post e) {
        if(active.isEmpty() || !(e.getLevel() instanceof ServerLevel level) || level.getGameTime()%10!=0) return;
        for(var m:List.copyOf(Camps.get(level).active.values()))m.advance(level);
        Map<IColony,Map<UUID,LivingEntity>> targets=new IdentityHashMap<>();
        active.entrySet().removeIf(entry->{
            var o=entry.getValue();
            var c=o.colony;
            if(c.getWorld()!=level) {
                if(c.getWorld()!=null) return false;
                o.movement.finish(null);
                return true;
            }
            var p=level.getServer().getPlayerList().getPlayer(o.player);
            var g=guard(c,o.citizen);
            if(g==null || !g.getUUID().equals(entry.getKey())) {
                o.movement.finish(null);
                return true;
            }
            if(p==null || p.level()!=level || !p.isAlive() || p.isSpectator() || level.getGameTime()>=(o.movement.patrolUntil==0?o.expires:o.movement.patrolUntil)
                    || !c.getPermissions().isColonyMember(p) || !c.getPermissions().hasPermission(p,Action.RALLY_GUARDS)) {
                o.movement.finish(g);
                release(g,o);
                return true;
            }
            if(o.movement.mission!=null)return march(level,p,o,g);
            if(o.movement.ward!=null){
                var ward=resident(level,c,o.movement.ward);
                if(ward==null){o.movement.finish(g);return true;}
                escort(level,o,g,ward);
                return false;
            }
            LivingEntity target=null;
            if(o.enemy!=null) {
                // Recheck the chosen UUID without scanning the entire colony for every active order.
                target=targets.computeIfAbsent(c,Orders::raiders).get(o.enemy);
                if(target==null && level.getEntity(o.enemy) instanceof Mob mob && hostile(c,level,mob)) target=mob;
                if(target==null || !canAttack(g,target) || !equipped(g)) {
                    o.movement.finish(g);
                    release(g,o);
                    return true;
                }
            } else if(!level.isLoaded(o.pos) || !c.isCoordInColony(level,o.pos)
                    || !clear(level,o.pos)) {
                o.movement.finish(g);
                return true;
            }
            if(o.enemy==null) o.movement.patrol(level,o,g,level.getGameTime());
            direct(g,o,target,false);
            return false;
        });
    }
    static void stop(net.neoforged.neoforge.event.server.ServerStoppedEvent e) {
        active.values().forEach(order->order.movement.finish(null));
        active.clear();
    }
}
