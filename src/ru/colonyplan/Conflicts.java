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
            var other=AABB.encapsulatingFullBlocks(b.min().atY(min.getY()),b.max().atY(max.getY()));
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

    static final int RANGE=32;
    static BlockPos nearest(ClientLevel world,Blueprints.Preview model,BlockPos origin,Survey data,BlockPos hall) {
        var view=com.minecolonies.api.colony.IColonyManager.getInstance().getColonyView(world,hall);
        BlockPos best=null;
        int limit=RANGE*RANGE+1;
        // Search square rings, retaining the shortest Euclidean offset. No per-voxel scans here.
        for(int r=1;r*r<limit;r++) for(int dx=-r;dx<=r;dx++) {
            candidate: for(int dz=-r;dz<=r;dz+=Math.abs(dx)==r?1:2*r) {
                int dist=dx*dx+dz*dz;
                if(dist>=limit)continue;
                var p=origin.offset(dx,0,dz);
                var min=p.offset(model.min());var max=p.offset(model.max());
                if(!world.isInWorldBounds(min)||!world.isInWorldBounds(max)
                    || !world.getWorldBorder().isWithinBounds(min)||!world.getWorldBorder().isWithinBounds(max))continue;
                for(var b:data.buildings())
                    if(Construction.intersects(min,max,b.min(),b.max()))continue candidate;
                for(int x=min.getX()>>4;x<=max.getX()>>4;x++)
                    for(int z=min.getZ()>>4;z<=max.getZ()>>4;z++)
                        if(!world.getChunkSource().hasChunk(x,z) || view!=null &&
                            !view.isCoordInColony(world,new BlockPos(x<<4,p.getY(),z<<4)))continue candidate;
                var state=world.getBlockState(p);
                if(!state.canBeReplaced()&&!state.is(BlockTags.LEAVES) || !state.getFluidState().isEmpty()
                    || world.getBlockEntity(p)!=null)continue;
                best=p;limit=dist;
            }
        }
        return best;
    }
}
