package ru.colonyplan;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.phys.AABB;
import java.util.ArrayList;
import java.util.List;

record Conflicts(List<BlockPos> blocks, List<AABB> overlaps, boolean unloaded, boolean occupied) {
    static final Conflicts NONE = new Conflicts(List.of(),List.of(),false,false);

    static Conflicts scan(ClientLevel world, Blueprints.Preview model, BlockPos anchor,
                          Survey data, boolean fresh) {
        BlockPos min=anchor.offset(model.min()),max=anchor.offset(model.max());
        var box=AABB.encapsulatingFullBlocks(min,max);
        var overlaps=new ArrayList<AABB>();
        if(fresh) for(var b:data.buildings()) {
            var other=AABB.encapsulatingFullBlocks(b.min(),b.max());
            if(box.intersects(other)) overlaps.add(box.intersect(other).move(-anchor.getX(),-anchor.getY(),-anchor.getZ()));
        }
        boolean missing=false;
        for(int x=min.getX()>>4;x<=max.getX()>>4;x++)
            for(int z=min.getZ()>>4;z<=max.getZ()>>4;z++)
                if(!world.getChunkSource().hasChunk(x,z)) missing=true;
        var target=world.getBlockState(anchor);
        boolean occupied=fresh && (!target.canBeReplaced() && !target.is(BlockTags.LEAVES) ||
                !world.getFluidState(anchor).isEmpty() || world.getBlockEntity(anchor)!=null);
        var blocks=new ArrayList<BlockPos>();
        for(var v:model.blocks()) {
            var pos=anchor.offset(v.offset());
            if(missing && !world.getChunkSource().hasChunk(pos.getX()>>4,pos.getZ()>>4)) continue;
            var state=world.getBlockState(pos);
            if(v.offset().equals(BlockPos.ZERO) && occupied) {blocks.add(v.offset());continue;}
            if(state.is(BlockTags.LEAVES)) continue;
            if(state.isAir() || state.canBeReplaced() && state.getFluidState().isEmpty()) continue;
            if(state.is(v.state().getBlock())) continue;
            blocks.add(v.offset());
        }
        return new Conflicts(List.copyOf(blocks),List.copyOf(overlaps),missing,occupied);
    }
}
