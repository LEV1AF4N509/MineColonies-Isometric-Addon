package ru.colonyplan;

import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.colony.colonyEvents.IColonyRaidEvent;
import com.minecolonies.api.colony.permissions.Action;
import com.minecolonies.api.entity.ai.combat.CombatAIStates;
import com.minecolonies.api.entity.ai.statemachine.AIOneTimeEventTarget;
import com.minecolonies.api.entity.ai.statemachine.states.AIWorkerState;
import com.minecolonies.api.entity.mobs.AbstractEntityMinecoloniesRaider;
import com.minecolonies.core.entity.citizen.EntityCitizen;
import com.minecolonies.core.entity.ai.workers.guard.AbstractEntityAIGuard;
import net.minecraft.core.BlockPos;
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
    private record Order(IColony colony, int citizen, UUID player, BlockPos pos, UUID enemy, long expires) {}
    static Survey.Route route(EntityCitizen g) {
        var order=active.get(g.getUUID());
        var path=g.getNavigation().getPath();
        boolean moving=path!=null && !path.isDone() && path.getNodeCount()>0;
        if(order==null && !moving) return null;
        var goal=order==null?path.getEndNode().asBlockPos():order.pos;
        UUID enemy=order==null?null:order.enemy;
        if(enemy!=null && g.level() instanceof ServerLevel level) {
            var target=level.getEntity(enemy);
            if(target==null || !target.isAlive()) return null;
            goal=target.blockPosition();
        }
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
        return new Survey.Route(goal,enemy,order!=null,List.copyOf(nodes));
    }
    private static final Map<UUID,Order> active=new HashMap<>();

    private static final int RANGE=256;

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
        if (mob instanceof Spider spider && !hunting && brightForSpider(spider)) return false;
        if (mob instanceof Slime slime && !(mob instanceof MagmaCube) && slime.getSize()<=1) return false;
        // Don't fill the surface map with unrelated cave spawns. Keep active attacks visible.
        return hunting || pos.getY()+8>=level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,pos.getX(),pos.getZ());
    }

    static Map<UUID,LivingEntity> attackers(IColony c) {
        var result=raiders(c);
        if(c.getWorld() instanceof ServerLevel level && result.size()<256) {
            var box=new AABB(c.getCenter()).inflate(RANGE);
            var mobs=level.getEntitiesOfClass(Mob.class,box,mob->hostile(c,level,mob));
            mobs.sort(Comparator.comparingDouble(m->m.blockPosition().distSqr(c.getCenter())));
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
    static String give(ServerPlayer p,IColony c,ColonyPlan.Request q) {
        if(!c.getPermissions().hasPermission(p,Action.RALLY_GUARDS)) return "Нет права на сбор стражи";
        var world=p.serverLevel();
        var pos=q.target();
        LivingEntity enemy=null;
        if(q.action()==ColonyPlan.ATTACK) {
            enemy=attackers(c).get(q.enemy());
            if(enemy==null) return "Враг больше недоступен";
            pos=enemy.blockPosition();
        } else if(q.action()==ColonyPlan.MOVE) {
            if(!world.isInWorldBounds(pos) || !world.isLoaded(pos) || !c.isCoordInColony(world,pos)
                    || !world.getWorldBorder().isWithinBounds(pos)) return "Выберите точку внутри колонии";
            if(!world.getBlockState(pos).getCollisionShape(world,pos).isEmpty()
                    || !world.getBlockState(pos.above()).getCollisionShape(world,pos.above()).isEmpty()
                    || world.getBlockState(pos.below()).getCollisionShape(world,pos.below()).isEmpty()
                    || !world.getFluidState(pos).isEmpty()) return "Выберите свободную точку на суше";
        } else return "Неизвестный приказ";
        int count=0;
        for(int id:new LinkedHashSet<>(q.guards())) {
            var g=guard(c,id);
            if(g==null || enemy!=null && !canAttack(g,enemy)) continue;
            var order=new Order(c,id,p.getUUID(),pos,enemy==null?null:enemy.getUUID(),world.getGameTime()+1200);
            var previous=active.put(g.getUUID(),order);
            if(previous!=null && !Objects.equals(previous.enemy,order.enemy)) release(g,previous);
            direct(g,pos,enemy,true);
            count++;
        }
        if(count==0) return "Нет доступных стражников";
        return (enemy==null?"Сбор  "+pos.getX()+" "+pos.getY()+" "+pos.getZ():"Атака  "+enemy.getName().getString())
                +"   •   "+count+" / "+q.guards().size();
    }
    private static boolean canAttack(EntityCitizen g, LivingEntity target) {
        return !g.isAlliedTo(target) && !target.isAlliedTo(g) && g.canAttack(target);
    }
    private static void release(EntityCitizen guard,Order order) {
        if(order.enemy==null) return;
        var old=guard.getThreatTable().getTargetMob();
        if(old!=null && order.enemy.equals(old.getUUID())) guard.getThreatTable().removeCurrentTarget();
    }
    private static void direct(EntityCitizen g, BlockPos pos, LivingEntity target,boolean first) {
        var worker=g.getCitizenData().getJob().getWorkerAI();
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
            if(g.distanceToSqr(target)<100) return;
        }
        if(g.blockPosition().closerThan(pos,2.5)) {
            if(first) g.getNavigation().stop();
            return;
        }
        g.getNavigation().moveTo(pos.getX()+.5,pos.getY(),pos.getZ()+.5,1.15);
    }
    static void tick(LevelTickEvent.Post e) {
        if(active.isEmpty() || !(e.getLevel() instanceof ServerLevel level) || level.getGameTime()%10!=0) return;
        Map<IColony,Map<UUID,LivingEntity>> targets=new IdentityHashMap<>();
        active.entrySet().removeIf(entry->{
            var o=entry.getValue();
            var c=o.colony;
            if(c.getWorld()!=level) return false;
            var p=level.getServer().getPlayerList().getPlayer(o.player);
            var g=guard(c,o.citizen);
            if(g==null || !g.getUUID().equals(entry.getKey())) return true;
            if(p==null || p.level()!=level || !p.isAlive() || p.isSpectator() || level.getGameTime()>=o.expires
                    || !c.getPermissions().isColonyMember(p) || !c.getPermissions().hasPermission(p,Action.RALLY_GUARDS)) {
                release(g,o);
                return true;
            }
            LivingEntity target=null;
            if(o.enemy!=null) {
                // Recheck the chosen UUID without scanning the entire colony for every active order.
                target=targets.computeIfAbsent(c,Orders::raiders).get(o.enemy);
                if(target==null && level.getEntity(o.enemy) instanceof Mob mob && hostile(c,level,mob)) target=mob;
                if(target==null || !canAttack(g,target)) {
                    release(g,o);
                    return true;
                }
            } else if(!level.isLoaded(o.pos) || !c.isCoordInColony(level,o.pos)
                    || g.blockPosition().closerThan(o.pos,2.5)) return true;
            direct(g,target==null?o.pos:target.blockPosition(),target,false);
            return false;
        });
    }
    static void stop(net.neoforged.neoforge.event.server.ServerStoppedEvent e) {active.clear();}
}
