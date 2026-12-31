package ru.colonyplan;

import com.ldtteam.structurize.api.RotationMirror;
import com.ldtteam.structurize.blueprints.v1.Blueprint;
import com.ldtteam.structurize.storage.StructurePacks;
import com.minecolonies.api.blocks.AbstractBlockHut;
import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.colony.buildings.IBuilding;
import com.minecolonies.api.colony.permissions.Action;
import com.minecolonies.api.items.component.ColonyId;
import com.minecolonies.api.items.component.HutBlockData;
import com.minecolonies.api.util.InventoryUtils;
import com.minecolonies.core.blocks.huts.BlockHutTownHall;
import com.minecolonies.core.placementhandlers.main.SurvivalHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.neoforged.neoforge.items.wrapper.InvWrapper;

import java.util.regex.Pattern;

/** Server thread only. The caller verifies territory, membership and town hall access. */
final class Construction {
    private Construction() {}

    // No drive names, dot segments, hidden files, scans, or empty path components.
    private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{N}_-][\\p{L}\\p{N}_ -]*");

    static boolean validPath(String path) {
        if (path == null || path.length() > 256 || !path.endsWith(".blueprint")) return false;
        String base = path.substring(0, path.length() - ".blueprint".length());
        // MineColonies replaces exactly one trailing level digit when creating a work order.
        if (base.length() < 2 || !Character.isDigit(base.charAt(base.length() - 1))
                || Character.isDigit(base.charAt(base.length() - 2)) || base.charAt(base.length() - 2) == '/') return false;
        String[] parts = base.split("/", -1);
        for (String part : parts) {
            if (!NAME.matcher(part).matches() || part.endsWith(" ") || part.equalsIgnoreCase("scans")) return false;
        }
        return true;
    }

    private static Blueprint read(ServerLevel world, String pack, String path) {
        // getStructurePack alone also resolves packs uploaded by clients.
        if (!validPath(path) || pack == null || pack.length() > 96 || !StructurePacks.hasPack(pack)
                || StructurePacks.getStructurePack(pack).isDisabled()) return null;
        return StructurePacks.getBlueprint(pack, path, true, world.registryAccess());
    }

    private static String checkTarget(ServerPlayer player, IColony colony, BlockPos pos) {
        ServerLevel world = player.serverLevel();
        if (!player.isAlive() || player.isSpectator() || !player.mayBuild() || colony.getWorld() != world
                || !colony.getPermissions().hasPermission(player, Action.MANAGE_HUTS))
            return "Нет прав на управление зданиями.";
        if (!world.isInWorldBounds(pos) || !world.isLoaded(pos)) return "Место вне загруженной области.";
        if (!world.mayInteract(player, pos) || !colony.isCoordInColony(world, pos))
            return "Место защищено или вне колонии.";
        return null;
    }

    static String place(ServerPlayer player, IColony colony, BlockPos pos, String pack, String path, int rotation) {
        String error = checkTarget(player, colony, pos);
        if (error != null) return error;
        if (!colony.getPermissions().hasPermission(player, Action.PLACE_HUTS))
            return "Нет прав на размещение зданий.";
        if (rotation < 0 || rotation > 3 || !validPath(path) || !path.endsWith("1.blueprint"))
            return "Выберите проект первого уровня.";
        ServerLevel world = player.serverLevel();
        var manager = colony.getServerBuildingManager();
        // SurvivalHandler destroys whatever is at the anchor before installing the hut.
        if (manager.getBuilding(pos) != null || (!world.getBlockState(pos).canBeReplaced()
                && !world.getBlockState(pos).is(net.minecraft.tags.BlockTags.LEAVES))
                || world.getBlockEntity(pos) != null || !world.getFluidState(pos).isEmpty())
            return "Место блока хижины занято. Сдвиньте проект.";

        Blueprint plan = read(world, pack, path);
        if (plan == null) return "На сервере нет этой схемы.";
        var turn = RotationMirror.NOT_MIRRORED[rotation];
        plan.setRotationMirror(turn, world);
        var anchor = plan.getPrimaryBlockOffset();
        var state = plan.getBlockState(anchor);
        if (state == null || !(state.getBlock() instanceof AbstractBlockHut<?> hut) || hut instanceof BlockHutTownHall
                || hut == com.minecolonies.api.blocks.ModBlocks.blockHutBarracksTower)
            return "Нужен проект самостоятельного здания.";
        var data = plan.getTileEntityData(BlockPos.ZERO, anchor);
        if (data == null || !hut.isVisible(data)) return "Эта постройка недоступна отдельно.";
        if (!world.isUnobstructed(state, pos, CollisionContext.empty())) return "На месте хижины кто-то стоит.";
        error = checkItem(player, colony, hut);
        if (error != null) return error;
        error = checkArea(world, colony, pos, plan, true);
        if (error != null) return error;

        // Same survival handler as Structurize. It handles placement rules, inventory,
        // block entity registration, construction tape and advancement triggers.
        new SurvivalHandler().handle(plan, pack, path, false, world, player, pos, turn);
        IBuilding placed = manager.getBuilding(pos);
        if (!world.getBlockState(pos).is(hut)) return "MineColonies отклонил размещение. Проверьте чат.";
        if (placed == null || placed.getColony() != colony || !placed.isMatchingBlock(hut)
                || !path.equals(placed.getBlueprintPath()) || !pack.equals(placed.getStructurePack()))
            return "Блок установлен, но колония не подтвердила проект.";
        if (placed.isPendingConstruction()) return "Хижина установлена. Строительство в очереди.";
        return order(player, placed, true);
    }

    private static String checkItem(ServerPlayer player, IColony colony, AbstractBlockHut<?> hut) {
        // Use the very slot that SurvivalHandler will consume.
        int slot = InventoryUtils.findFirstSlotInItemHandlerWith(new InvWrapper(player.getInventory()), hut);
        if (slot < 0) return player.isCreative() ? null : "Нужен блок этого здания в инвентаре.";
        var stack = player.getInventory().getItem(slot);
        var owner = ColonyId.readFromItemStack(stack);
        if (owner.hasColonyId() && (owner.id() != colony.getID() || owner.dimension() != colony.getDimension()))
            return "Блок привязан к другой колонии.";
        var data = HutBlockData.readFromItemStack(stack);
        if (data != null && (data.pastable() || data.level() > 0))
            return "Для переноса готового здания используйте билдтул.";
        return null;
    }

    private static String checkArea(ServerLevel world, IColony colony, BlockPos pos, Blueprint plan, boolean fresh) {
        var min = pos.subtract(plan.getPrimaryBlockOffset());
        var max = min.offset(plan.getSizeX() - 1, plan.getSizeY() - 1, plan.getSizeZ() - 1);
        if (!world.isInWorldBounds(min) || !world.isInWorldBounds(max)
                || !world.getWorldBorder().isWithinBounds(min) || !world.getWorldBorder().isWithinBounds(max))
            return "Часть проекта выходит за границы мира.";
        for (int cx = min.getX() >> 4; cx <= max.getX() >> 4; cx++) {
            for (int cz = min.getZ() >> 4; cz <= max.getZ() >> 4; cz++) {
                var sample = new BlockPos(cx << 4, pos.getY(), cz << 4);
                if (!world.isLoaded(sample)) return "Часть стройплощадки ещё не загружена.";
                if (!colony.isCoordInColony(world, sample)) return "Часть проекта выходит за границы колонии.";
            }
        }
        if (fresh) {
            for (var other : colony.getServerBuildingManager().getBuildings().values()) {
                net.minecraft.util.Tuple<BlockPos,BlockPos> corners;
                try {
                    corners=other.getCorners();
                } catch(NullPointerException unavailable) {
                    // MineColonies can try to derive missing corners from an unloaded hut.
                    return "Не удалось проверить границы здания. Загрузите участок у "+other.getPosition().toShortString();
                }
                if(corners==null) return "Не удалось проверить границы здания.";
                var lo=BlockPos.min(corners.getA(),corners.getB());
                var hi=BlockPos.max(corners.getA(),corners.getB());
                if(intersects(min,max,lo,hi) || intersects(min,max,other.getPosition(),other.getPosition()))
                    return "Проект пересекается с другим зданием.";
            }
        }
        return null;
    }

    // Both endpoints are occupied blocks. Changing height must not bypass a reserved plot.
    static boolean intersects(BlockPos min,BlockPos max,BlockPos lo,BlockPos hi) {
        return min.getX()<=hi.getX() && max.getX()>=lo.getX()
            && min.getZ()<=hi.getZ() && max.getZ()>=lo.getZ();
    }

    private record Availability(long checked,boolean present){}
    private static final java.util.Map<java.nio.file.Path,Availability> availability=new java.util.LinkedHashMap<>(){
        @Override protected boolean removeEldestEntry(java.util.Map.Entry<java.nio.file.Path,Availability> e){return size()>2048;}
    };
    private static boolean nextBlueprint(String pack,String path,int level){
        var file=StructurePacks.getStructurePack(pack).getPath().resolve(BlueprintIndex.atLevel(path,level));
        long now=System.nanoTime();
        var entry=availability.get(file);
        if(entry==null || now-entry.checked>10_000_000_000L){
            entry=new Availability(now,java.nio.file.Files.isRegularFile(file));
            availability.put(file,entry);
        }
        return entry.present;
    }

    // Read-only checks for the list. Never create a work order while polling the map.
    static boolean upgradeCandidate(ServerPlayer player,IColony colony,IBuilding b,java.util.List<IBuilding> builders) {
        int level=b.getBuildingLevel();
        if(level<1 || level>=b.getMaxBuildingLevel() || b.isDeconstructed() || b.isPendingConstruction()
                || b.getBuildingType()==null || checkTarget(player,colony,b.getPosition())!=null)return false;
        var path=b.getBlueprintPath();
        var pack=b.getStructurePack();
        if(path==null || pack==null || !validPath(path.replace('\\','/')) || !StructurePacks.hasPack(pack)
                || StructurePacks.getStructurePack(pack).isDisabled())return false;
        var research=colony.getResearchManager();
        var id=research.getResearchEffectIdFrom(b.getBuildingType().getBuildingBlock());
        if(com.minecolonies.api.MinecoloniesAPIProxy.getInstance().getGlobalResearchTree().hasResearchEffect(id)
                && research.getResearchEffects().getEffectStrength(id)<=level)return false;
        var parent=colony.getServerBuildingManager().getBuilding(b.getParent());
        if(parent!=null && parent.getBuildingLevel()<=level && parent.getBuildingLevel()<parent.getMaxBuildingLevel())return false;
        boolean capable=b.canBeBuiltByBuilder(level+1),near=false;
        for(var hut:builders){
            capable|=hut.getBuildingLevel()>level;
            near|=hut.getPosition().distSqr(b.getPosition())<=10000;
        }
        return capable && near && nextBlueprint(pack,path,level+1);
    }

    static String upgrade(ServerPlayer player, IColony colony, BlockPos pos) {
        String error = checkTarget(player, colony, pos);
        if (error != null) return error;
        var world = player.serverLevel();
        var building = colony.getServerBuildingManager().getBuilding(pos);
        if (building == null || building.getColony() != colony || !pos.equals(building.getPosition())
                || !building.isMatchingBlock(world.getBlockState(pos).getBlock()) || building.getTileEntity() == null)
            return "Здание не найдено. Обновите обзор.";
        if (building.isPendingConstruction()) return "У здания уже есть заказ.";
        if (building.isDeconstructed()) return "Сначала восстановите разобранное здание.";
        int next = building.getBuildingLevel() + 1;
        if (next > building.getMaxBuildingLevel()) return "Достигнут максимальный уровень.";
        // WorkOrderBuilding.create replaces the last level digit of the registered path.
        String path = building.getBlueprintPath();
        if (path == null || path.isBlank()) return "Для здания не выбрана схема.";
        path = path.replace('\\', '/').replace(".blueprint", "");
        if (path.isEmpty() || !Character.isDigit(path.charAt(path.length() - 1))) return "Неизвестный уровень схемы.";
        var plan = read(world, building.getStructurePack(), path.substring(0, path.length() - 1) + next + ".blueprint");
        if (plan == null) return "На сервере нет схемы следующего уровня.";
        plan.setRotationMirror(building.getRotationMirror(), world);
        var state = plan.getBlockState(plan.getPrimaryBlockOffset());
        if (state == null || !building.isMatchingBlock(state.getBlock())) return "Схема не подходит этому зданию.";
        error = checkArea(world, colony, pos, plan, false);
        return error == null ? order(player, building, false) : error;
    }

    private static String order(ServerPlayer player, IBuilding building, boolean fresh) {
        // ZERO selects a builder automatically. MineColonies checks research, parents,
        // builder levels and distance. Never toggle/cancel a pre-existing work order.
        building.requestUpgrade(player, BlockPos.ZERO);
        if (!building.isPendingConstruction())
            return (fresh ? "Блок установлен. " : "") + "Заказ не принят. Проверьте чат MineColonies.";
        return building.getBuildingLevel() == 0 ? "Строительство в очереди." : "Улучшение в очереди.";
    }
}
