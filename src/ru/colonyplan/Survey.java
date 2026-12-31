package ru.colonyplan;

import com.ldtteam.structurize.api.RotationMirror;
import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.entity.citizen.Skill;
import com.minecolonies.api.tileentities.AbstractTileEntityColonyBuilding;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.neoforged.fml.ModList;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;

/** Snapshot of one authorized colony. No world lookups by client-supplied citizen or building IDs. */
public record Survey(String name, boolean raid, List<Building> buildings, List<Guard> guards, List<Enemy> enemies,List<Ally> allies,List<Resident> residents,java.util.Set<Long> claims,List<Camps.View> camps) {
    record Resident(java.util.UUID uuid,int entityId,BlockPos pos,String name,String job,float health,float maxHealth) {}
    public record Enemy(java.util.UUID id,BlockPos pos,String name,float hp,int entityId,String role) {}
    public record Ally(int entityId,BlockPos pos,String name,String job,String colony,float hp) {}
    // Keep even worst-case UTF-8 below the 2 MiB clientbound custom payload limit.
    private static final int BUILDINGS = 1024, GUARDS = 256, NAME = 96, PACK = 96, PATH = 256, WEAPON = 128;

    public record Building(BlockPos pos, BlockPos min, BlockPos max, String name, int level, int maxLevel,
                           String pack, String path, RotationMirror rotation, boolean ordered,String type,boolean upgradeable) {}

    /** id is the stable colony citizen ID, not the transient Minecraft entity ID. */
    public record Guard(int id, BlockPos pos, String name, String job, float health, float maxHealth,
                        int armor, String weapon, int strength, int agility, int stamina, boolean loaded,int entityId,int power,int dexterity,int athletics,Route route) {}

    record Route(BlockPos goal,java.util.UUID enemy,boolean ordered,List<BlockPos> nodes,String escort) {
        static final int LIMIT=32;
        static void write(RegistryFriendlyByteBuf out,Route r) {
            out.writeBoolean(r!=null);
            if(r==null) return;
            out.writeBlockPos(r.goal);out.writeBoolean(r.ordered);
            out.writeUtf(r.escort,NAME);
            out.writeBoolean(r.enemy!=null);
            if(r.enemy!=null) out.writeUUID(r.enemy);
            out.writeVarInt(r.nodes.size());
            for(var p:r.nodes) out.writeBlockPos(p);
        }
        static Route read(RegistryFriendlyByteBuf in) {
            if(!in.readBoolean()) return null;
            var goal=in.readBlockPos();boolean ordered=in.readBoolean();
            var escort=in.readUtf(NAME);
            var enemy=in.readBoolean()?in.readUUID():null;
            var nodes=new ArrayList<BlockPos>();
            for(int i=count(in,LIMIT);i>0;i--) nodes.add(in.readBlockPos());
            return new Route(goal,enemy,ordered,List.copyOf(nodes),escort);
        }
    }

    private static String label(String s, int max) {
        if (s == null) return "";
        return s.length() > max ? s.substring(0, max) : s;
    }

    // Truncating a key could silently resolve a different blueprint.
    private static String key(String s, int max) {
        return s == null || s.length() > max ? "" : s;
    }

    public static Survey capture(IColony colony,net.minecraft.server.level.ServerPlayer player) {
        var orders = new HashSet<BlockPos>();
        for (var order : colony.getWorkManager().getWorkOrders().values()) orders.add(order.getLocation());

        var buildings = new ArrayList<Building>();
        var builders=colony.getServerBuildingManager().getBuildings().values().stream()
                .filter(b->b instanceof com.minecolonies.core.colony.buildings.workerbuildings.BuildingBuilder
                        && !b.getAllAssignedCitizen().isEmpty()).toList();
        for (var b : colony.getServerBuildingManager().getBuildings().values()) {
            if (buildings.size() >= BUILDINGS) break;
            if (b.getColony() != colony) continue;
            var pos = b.getPosition();
            var a = pos;
            var z = pos;
            // MineColonies can try to recalculate empty bounds from a missing hut entity.
            // Keep the marker selectable without forcing remote chunks to load.
            if (colony.getWorld().isLoaded(pos)
                    && colony.getWorld().getBlockEntity(pos) instanceof AbstractTileEntityColonyBuilding) {
                var corners = b.getCorners();
                a = corners.getA();
                z = corners.getB();
            }
            boolean ordered=orders.contains(pos);
            buildings.add(new Building(pos, BlockPos.min(a, z), BlockPos.max(a, z),
                    label(b.getBuildingDisplayName(), NAME), b.getBuildingLevel(), b.getMaxBuildingLevel(),
                    key(b.getStructurePack(), PACK), key(b.getBlueprintPath(), PATH), b.getRotationMirror(),
                    ordered,b.getBuildingType()==null?"":key(b.getBuildingType().getRegistryName().getPath(),NAME),
                    !ordered && Construction.upgradeCandidate(player,colony,b,builders)));
        }
        buildings.sort(Comparator.comparing(Building::pos));

        var guards = new ArrayList<Guard>();
        var residents=new ArrayList<Resident>();
        for (var citizen : colony.getCitizenManager().getCitizens()) {
            var job = citizen.getJob();
            if (citizen.getColony() != colony || Camps.away(colony,citizen.getId()))continue;
            var entity = citizen.getEntity().orElse(null);
            if (entity != null && (!entity.isAlive() || entity.level() != colony.getWorld()
                    || entity.getCitizenData() != citizen)) continue;
            boolean live = entity != null;
            if(job==null || !job.isGuard()){
                if(live && residents.size()<512)
                    residents.add(new Resident(entity.getUUID(),entity.getId(),entity.blockPosition(),label(citizen.getName(),NAME),
                            job==null?"":key(job.getJobRegistryEntry().getTranslationKey(),NAME),entity.getHealth(),entity.getMaxHealth()));
                continue;
            }
            if(guards.size()>=GUARDS)continue;
            var pos = live ? entity.blockPosition() : citizen.getLastPosition();
            if (pos == null || (!live && pos.equals(BlockPos.ZERO))) continue;
            var skills = citizen.getCitizenSkillHandler();
            int slot=entity instanceof com.minecolonies.core.entity.citizen.EntityCitizen fighter?Orders.weaponSlot(fighter):-1;
            var weapon=slot>=0?entity.getInventoryCitizen().getStackInSlot(slot).getDescriptionId():"";
            guards.add(new Guard(citizen.getId(), pos, label(citizen.getName(), NAME),
                    key(job.getJobRegistryEntry().getTranslationKey(), NAME),
                    live ? entity.getHealth() : 0, live ? entity.getMaxHealth() : 0,
                    live ? entity.getArmorValue() : 0, key(weapon, WEAPON), skills.getLevel(Skill.Strength),
                    skills.getLevel(Skill.Agility), skills.getLevel(Skill.Stamina), live,live?entity.getId():-1,
                    slot>=0 && entity instanceof com.minecolonies.core.entity.citizen.EntityCitizen fighter?Camps.power(fighter):0,
                    skills.getLevel(Skill.Dexterity),skills.getLevel(Skill.Athletics),
                    entity instanceof com.minecolonies.core.entity.citizen.EntityCitizen g?Orders.route(g):null));
        }
        guards.sort(Comparator.comparingInt(Guard::id));
        boolean raid=raiding(colony);
        var enemies=new ArrayList<Enemy>();
        for(var mob:Orders.attackers(colony).values()) {
            if(enemies.size()>=256) break;
            String role=mob.getType().getDescriptionId();
            if(mob instanceof com.minecolonies.core.entity.citizen.EntityCitizen fighter && fighter.getCitizenData().getJob()!=null)
                role=fighter.getCitizenData().getJob().getJobRegistryEntry().getTranslationKey();
            else if(ModList.get().isLoaded("rivalcolonies")) role=Rivals.role(mob,role);
            enemies.add(new Enemy(mob.getUUID(),mob.blockPosition(),label(mob.getName().getString(),NAME),mob.getHealth(),mob.getId(),key(role,NAME)));
        }
        var allies=new ArrayList<Ally>();
        if(colony.getWorld() instanceof net.minecraft.server.level.ServerLevel level) {
            var box=new net.minecraft.world.phys.AABB(colony.getCenter()).inflate(192,96,192);
            var known=new java.util.HashMap<Integer,Boolean>();
            for(var entity:level.getEntitiesOfClass(com.minecolonies.core.entity.citizen.EntityCitizen.class,box)) {
                if(allies.size()>=128) break;
                var citizen=entity.getCitizenData();
                if(!entity.isAlive() || citizen==null || citizen.getJob()==null || !citizen.getJob().isGuard()) continue;
                var other=citizen.getColony();
                if(other==null || Camps.away(other,citizen.getId()) || other==colony || !colony.isCoordInColony(level,entity.blockPosition())) continue;
                if(!known.computeIfAbsent(other.getID(),id->allied(colony,other))) continue;
                allies.add(new Ally(entity.getId(),entity.blockPosition(),label(citizen.getName(),NAME),
                    key(citizen.getJob().getJobRegistryEntry().getTranslationKey(),NAME),label(other.getName(),NAME),entity.getHealth()));
            }
        }
        return new Survey(label(colony.getName(), NAME), raid, List.copyOf(buildings), List.copyOf(guards),List.copyOf(enemies),List.copyOf(allies),List.copyOf(residents),ColonyTerrain.claims(colony),Camps.list(colony));
    }
    static boolean allied(IColony colony,IColony other) {
        return other!=null && (colony.getConnectionManager().getColonyDiplomacyStatus(other.getID())==
                com.minecolonies.api.colony.connections.DiplomacyStatus.ALLIES ||
                ModList.get().isLoaded("rivalcolonies") && Rivals.allied(colony,other));
    }
    static boolean raiding(IColony colony) {
        return colony.getRaiderManager().isRaided()
                || colony.getEventManager().getEvents().values().stream().anyMatch(event ->
                    event instanceof com.minecolonies.api.colony.colonyEvents.IColonyRaidEvent
                    && event.getStatus()==com.minecolonies.api.colony.colonyEvents.EventStatus.STARTING)
                || (ModList.get().isLoaded("rivalcolonies") && Rivals.active(colony));
    }

    // Isolate references to the optional integration until the mod is present.
    private static final class Rivals {
        static String role(net.minecraft.world.entity.LivingEntity mob,String fallback) {
            return mob instanceof com.rivalcolonies.entity.AbstractRivalSoldier soldier ? soldier.getRole().name():fallback;
        }
        static boolean allied(IColony home,IColony other) {
            var level=(net.minecraft.server.level.ServerLevel)home.getWorld();
            var rival=com.rivalcolonies.data.RivalSavedData.get(level.getServer()).findByMinecoloniesColony(other);
            return rival!=null && rival.getPact(com.rivalcolonies.diplomacy.Diplomacy.key(level,home))==com.rivalcolonies.data.PactType.ALLIANCE;
        }
        static boolean active(IColony colony) {
            return com.rivalcolonies.raid.RaidManager.isRaided(colony.getID(), colony.getDimension());
        }
    }

    public void write(RegistryFriendlyByteBuf out) {
        out.writeUtf(name, NAME);
        out.writeBoolean(raid);
        out.writeVarInt(buildings.size());
        for (Building b : buildings) {
            out.writeBlockPos(b.pos);
            out.writeBlockPos(b.min);
            out.writeBlockPos(b.max);
            out.writeUtf(b.name, NAME);
            out.writeVarInt(b.level);
            out.writeVarInt(b.maxLevel);
            out.writeUtf(b.pack, PACK);
            out.writeUtf(b.path, PATH);
            out.writeEnum(b.rotation);
            out.writeBoolean(b.ordered);
            out.writeUtf(b.type,NAME);
            out.writeBoolean(b.upgradeable);
        }
        out.writeVarInt(guards.size());
        for (Guard g : guards) {
            out.writeVarInt(g.id);
            out.writeBlockPos(g.pos);
            out.writeUtf(g.name, NAME);
            out.writeUtf(g.job, NAME);
            out.writeFloat(g.health);
            out.writeFloat(g.maxHealth);
            out.writeVarInt(g.armor);
            out.writeUtf(g.weapon, WEAPON);
            out.writeVarInt(g.strength);
            out.writeVarInt(g.agility);
            out.writeVarInt(g.stamina);
            out.writeBoolean(g.loaded);
            out.writeVarInt(g.entityId);
            out.writeVarInt(g.power);out.writeVarInt(g.dexterity);out.writeVarInt(g.athletics);Route.write(out,g.route);
        }
        out.writeVarInt(enemies.size());
        for(var enemy:enemies) {
            out.writeUUID(enemy.id);out.writeBlockPos(enemy.pos);out.writeUtf(enemy.name,NAME);out.writeFloat(enemy.hp);
            out.writeVarInt(enemy.entityId);out.writeUtf(enemy.role,NAME);
        }
        out.writeVarInt(allies.size());
        for(var a:allies) {
            out.writeVarInt(a.entityId);out.writeBlockPos(a.pos);out.writeUtf(a.name,NAME);
            out.writeUtf(a.job,NAME);out.writeUtf(a.colony,NAME);out.writeFloat(a.hp);
        }
        out.writeVarInt(residents.size());
        for(var r:residents){
            out.writeUUID(r.uuid);out.writeVarInt(r.entityId);out.writeBlockPos(r.pos);out.writeUtf(r.name,NAME);
            out.writeUtf(r.job,NAME);out.writeFloat(r.health);out.writeFloat(r.maxHealth);
        }
        out.writeVarInt(claims.size());for(long key:claims)out.writeLong(key);
        out.writeVarInt(camps.size());
        for(var camp:camps){
            out.writeBlockPos(camp.center());out.writeBoolean(camp.large());out.writeBoolean(camp.cleared());
            out.writeUtf(camp.status(),96);out.writeVarInt(camp.count());out.writeUtf(camp.info(),2048);
        }
    }

    private static int count(RegistryFriendlyByteBuf in, int max) {
        int n = in.readVarInt();
        if (n < 0 || n > max) throw new DecoderException("Invalid colony survey size: " + n);
        return n;
    }

    public static Survey read(RegistryFriendlyByteBuf in) {
        var name = in.readUtf(NAME);
        boolean raid = in.readBoolean();
        var buildings = new ArrayList<Building>();
        for (int i = count(in, BUILDINGS); i > 0; i--) {
            buildings.add(new Building(in.readBlockPos(), in.readBlockPos(), in.readBlockPos(), in.readUtf(NAME),
                    in.readVarInt(), in.readVarInt(), in.readUtf(PACK), in.readUtf(PATH),
                    in.readEnum(RotationMirror.class), in.readBoolean(),in.readUtf(NAME),in.readBoolean()));
        }
        var guards = new ArrayList<Guard>();
        for (int i = count(in, GUARDS); i > 0; i--) {
            guards.add(new Guard(in.readVarInt(), in.readBlockPos(), in.readUtf(NAME), in.readUtf(NAME),
                    in.readFloat(), in.readFloat(), in.readVarInt(), in.readUtf(WEAPON),
                    in.readVarInt(), in.readVarInt(), in.readVarInt(), in.readBoolean(),in.readVarInt(),in.readVarInt(),in.readVarInt(),in.readVarInt(),Route.read(in)));
        }
        var enemies=new ArrayList<Enemy>();
        for(int i=count(in,256);i>0;i--) enemies.add(new Enemy(in.readUUID(),in.readBlockPos(),in.readUtf(NAME),in.readFloat(),in.readVarInt(),in.readUtf(NAME)));
        var allies=new ArrayList<Ally>();
        for(int i=count(in,128);i>0;i--) allies.add(new Ally(in.readVarInt(),in.readBlockPos(),in.readUtf(NAME),in.readUtf(NAME),in.readUtf(NAME),in.readFloat()));
        var residents=new ArrayList<Resident>();
        for(int i=count(in,512);i>0;i--) residents.add(new Resident(in.readUUID(),in.readVarInt(),in.readBlockPos(),in.readUtf(NAME),in.readUtf(NAME),in.readFloat(),in.readFloat()));
        var claims=new HashSet<Long>();
        for(int i=count(in,65536);i>0;i--)claims.add(in.readLong());
        var camps=new ArrayList<Camps.View>();
        for(int i=count(in,64);i>0;i--)camps.add(new Camps.View(in.readBlockPos(),in.readBoolean(),in.readBoolean(),in.readUtf(96),in.readVarInt(),in.readUtf(2048)));
        return new Survey(name, raid, List.copyOf(buildings), List.copyOf(guards),List.copyOf(enemies),List.copyOf(allies),List.copyOf(residents),claims,camps);
    }
}
