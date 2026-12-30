package ru.colonyplan;

import com.ldtteam.structurize.api.RotationMirror;
import com.ldtteam.structurize.blocks.schematic.BlockFluidSubstitution;
import com.ldtteam.structurize.blocks.schematic.BlockSolidSubstitution;
import com.ldtteam.structurize.blocks.schematic.BlockSubstitution;
import com.ldtteam.structurize.blocks.schematic.BlockTagSubstitution;
import com.ldtteam.structurize.blueprints.v1.Blueprint;
import com.ldtteam.structurize.placement.SimplePlacementContext;
import com.ldtteam.structurize.placement.handlers.placement.PlacementHandlers;
import com.ldtteam.structurize.storage.StructurePackMeta;
import com.ldtteam.structurize.storage.StructurePacks;
import com.minecolonies.api.blocks.AbstractBlockHut;
import com.minecolonies.api.blocks.ModBlocks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Tuple;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** Client only. Does not change the player's active Structurize pack or Build Tool preview. */
final class Blueprints {
    record Plan(String pack, String path, String name, int maxLevel, net.minecraft.world.item.Item hut) {
        String path(int level) { return BlueprintIndex.atLevel(path, level); }
    }

    record Material(ItemStack stack, int count) {}
    record Voxel(BlockPos offset, BlockState state) {}

    static List<String> packs() {
        return StructurePacks.getPackMetas().stream()
                .filter(p -> !p.isDisabled() && p.getName().length() <= 96 && p.getModList().contains("minecolonies"))
                .map(StructurePackMeta::getName).sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    static CompletableFuture<List<Plan>> catalog(String pack) {
        var meta = StructurePacks.getStructurePack(pack);
        if (meta == null || meta.isDisabled()) return CompletableFuture.completedFuture(List.of());
        return CompletableFuture.supplyAsync(() -> BlueprintIndex.scan(meta.getPath()))
                .thenApplyAsync(entries -> plans(pack, entries), Minecraft.getInstance());
    }

    private static List<Plan> plans(String pack, List<BlueprintIndex.Entry> entries) {
        List<Plan> list = new ArrayList<>();
        Map<String, Integer> variants = new HashMap<>();
        entries.sort(Comparator.comparingInt((BlueprintIndex.Entry e) -> e.path().length())
                .thenComparing(BlueprintIndex.Entry::path));
        for (var entry : entries) {
            var key = ResourceLocation.tryParse(entry.id());
            if (key == null || !(BuiltInRegistries.BLOCK.get(key) instanceof AbstractBlockHut<?> hut)
                    || hut == ModBlocks.blockHutTownHall || hut == ModBlocks.blockHutBarracksTower
                    || entry.tile().isEmpty() || !hut.isVisible(entry.tile())
                    || hut.asItem() == net.minecraft.world.item.Items.AIR) continue;
            String name = hut.getName().getString();
            int variant = variants.merge(name, 1, Integer::sum);
            if (variant > 1) name += " (" + variant + ")";
            list.add(new Plan(pack, entry.path(), name, entry.maxLevel(),hut.asItem()));
        }
        list.sort(Comparator.comparing(Plan::name, String.CASE_INSENSITIVE_ORDER));
        return List.copyOf(list);
    }

    static CompletableFuture<Preview> load(Plan plan, int level, int rotation) {
        return load(plan.pack(), plan.path(), level, rotation, false);
    }

    static CompletableFuture<Preview> load(String pack, String path, int level, int rotation, boolean mirror) {
        var client = Minecraft.getInstance();
        var world = client.level;
        String file = BlueprintIndex.atLevel(path, level);
        if (world == null || level < 1 || !BlueprintIndex.safe(file) || !StructurePacks.hasPack(pack))
            return CompletableFuture.failedFuture(new IllegalArgumentException("Схема недоступна"));
        var transform = (mirror ? RotationMirror.MIRRORED : RotationMirror.NOT_MIRRORED)[rotation & 3];
        return StructurePacks.getBlueprintFuture(pack, file, world.registryAccess()).thenApplyAsync(bp -> {
            if (world != client.level || bp == null) throw new IllegalStateException("Нет схемы " + file);
            if (transform != RotationMirror.NONE) bp.setRotationMirror(transform, world);
            return preview(bp);
        }, client);
    }

    private static Preview preview(Blueprint bp) {
        var anchor = bp.getPrimaryBlockOffset();
        var min = BlockPos.ZERO.subtract(anchor);
        var max = min.offset(bp.getSizeX() - 1, bp.getSizeY() - 1, bp.getSizeZ() - 1);
        var palette = bp.getPalette();
        var structure = bp.getStructure();
        var tiles = bp.getTileEntities();
        var hut = palette[structure[anchor.getY()][anchor.getZ()][anchor.getX()]].getBlock();
        if (!(hut instanceof AbstractBlockHut<?>)) throw new IllegalStateException("В схеме нет хижины");
        List<Voxel> blocks = new ArrayList<>();
        Map<BlockPos, CompoundTag> tags = new HashMap<>();
        for (int y = 0; y < bp.getSizeY(); y++) {
            for (int z = 0; z < bp.getSizeZ(); z++) {
                for (int x = 0; x < bp.getSizeX(); x++) {
                    var state = palette[structure[y][z][x]];
                    var block = state.getBlock();
                    if (state.isAir() || block == Blocks.STRUCTURE_VOID || block instanceof BlockSubstitution
                            || block instanceof BlockSolidSubstitution || block instanceof BlockFluidSubstitution
                            || block instanceof BlockTagSubstitution) continue;
                    BlockPos offset = min.offset(x, y, z);
                    blocks.add(new Voxel(offset, state));
                    if (tiles[y][z][x] != null) tags.put(offset, tiles[y][z][x]);
                }
            }
        }
        int lift=com.ldtteam.structurize.blueprints.v1.BlueprintTagUtils.getGroundAnchorOffset(bp,1)-1;
        return new Preview(List.copyOf(blocks), min, max, hut.getName().getString(), tags, bp.getRotationMirror(),lift);
    }

    record Preview(List<Voxel> blocks, BlockPos min, BlockPos max, String hutName,
                   Map<BlockPos, CompoundTag> tags, RotationMirror transform,int lift) {
        /**
         * Estimate on demand. A null anchor means the entire design. An actual position discounts
         * matching blocks in loaded chunks. The builder remains authoritative for terrain and entities.
         */
        List<Material> materials(BlockPos anchor) {
            ClientLevel world = Minecraft.getInstance().level;
            if (world == null) return List.of();
            var context = new SimplePlacementContext(true, transform) {
                @Override public BlockPos getCenterPos() { return anchor == null ? BlockPos.ZERO : anchor; }
            };
            List<Material> result = new ArrayList<>();
            for (var voxel : blocks) {
                var pos = context.getCenterPos().offset(voxel.offset());
                var state = voxel.state();
                var tag = tags.get(voxel.offset());
                try {
                    var handler = PlacementHandlers.getHandler(world, pos, state);
                    if (anchor != null && world.getChunkSource().hasChunk(pos.getX()>>4,pos.getZ()>>4)) {
                        var current = world.getBlockState(pos);
                        if (current.is(state.getBlock()) && state.getBlock() instanceof AbstractBlockHut<?>) continue;
                        var tile = tag == null ? null : world.getBlockEntity(pos);
                        if ((tag == null || tile != null) && handler.doesWorldStateMatchBlueprintState(
                                current, state, tag == null ? null : new Tuple<>(tile, tag), context)) continue;
                    }
                    for (var stack : handler.getRequiredItems(world, pos, state, tag, context)) add(result, stack);
                } catch (RuntimeException incompatibleHandler) {
                    // Some third-party placement handlers require a server-side builder.
                    add(result, new ItemStack(state.getBlock()));
                }
            }
            result.sort(Comparator.comparingInt(Material::count).reversed());
            return List.copyOf(result);
        }
    }

    private static void add(List<Material> result, ItemStack stack) {
        if (stack == null || stack.isEmpty()) return;
        for (int i = 0; i < result.size(); i++) {
            var old = result.get(i);
            if (ItemStack.isSameItemSameComponents(old.stack(), stack)) {
                result.set(i, new Material(old.stack(), old.count() + stack.getCount()));
                return;
            }
        }
        result.add(new Material(stack.copyWithCount(1), stack.getCount()));
    }
}
