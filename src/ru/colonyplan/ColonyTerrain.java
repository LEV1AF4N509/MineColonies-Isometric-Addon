package ru.colonyplan;

import com.minecolonies.api.colony.*;
import com.minecolonies.api.colony.permissions.Action;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.network.PacketDistributor;
import java.util.*;

final class ColonyTerrain {
    private static final Map<IColony,Claims> cache=new WeakHashMap<>();
    private record Claims(long tick,Set<Long> keys){}
    static Set<Long> claims(IColony colony){
        long now=colony.getWorld().getGameTime();
        var last=cache.get(colony);
        if(last!=null && now-last.tick<40)return last.keys;
        Set<Long> keys=new HashSet<>();
        IColonyManager.getInstance().getClaimData(colony.getDimension()).forEach((p,c)->{
            if(c.getOwningColony()==colony.getID())keys.add(BlockPos.asLong(p.x,0,p.z));
        });
        var result=Set.copyOf(keys);
        cache.put(colony,new Claims(now,result));
        return result;
    }

    // Only the surface and its light channels; no inventories, entities or block NBT.
    static final int DEPTH=32;
    record Patch(int session,long key,int[] pixels) implements CustomPacketPayload{
        static final Type<Patch> ID=new Type<>(ResourceLocation.fromNamespaceAndPath("colonyplan","land"));
        public Type<Patch> type(){return ID;}
        static final StreamCodec<RegistryFriendlyByteBuf,Patch> CODEC=StreamCodec.of((b,p)->{
            b.writeInt(p.session);b.writeLong(p.key);
            for(int i=0;i<p.pixels.length;){
                int j=i+1;
                while(j<p.pixels.length && p.pixels[j]==p.pixels[i])j++;
                b.writeVarInt(j-i);b.writeVarInt(p.pixels[i]);i=j;
            }
        },b->{
            int session=b.readInt();long key=b.readLong();
            int[] p=new int[256*(DEPTH+2)];
            for(int i=0;i<p.length;){
                int n=b.readVarInt();
                if(n<1||n>p.length-i)throw new io.netty.handler.codec.DecoderException("land run");
                Arrays.fill(p,i,i+n,b.readVarInt());i+=n;
            }
            return new Patch(session,key,p);
        });
        int index(int x,int z){return ((x&15)*16+(z&15))*(DEPTH+2);}
        int height(int x,int z,Heightmap.Types type){return pixels[index(x,z)+(type==Heightmap.Types.WORLD_SURFACE?0:1)];}
        int sample(BlockPos p){
            int i=index(p.getX(),p.getZ()),d=pixels[i]-p.getY();
            return d<0?240:d>=DEPTH?0:pixels[i+2+d];
        }
        BlockState state(BlockPos p){return Block.stateById(sample(p)>>>8);}
    }
    private static final Map<ServerPlayer,Integer> pending=new WeakHashMap<>();
    static void send(ServerPlayer p,IColony colony,ColonyPlan.Request q){
        var w=p.serverLevel();
        var cp=new ChunkPos(q.target());
        long key=BlockPos.asLong(cp.x,0,cp.z);
        if(!claims(colony).contains(key)||pending.getOrDefault(p,0)>=4)return;
        pending.merge(p,1,Integer::sum);
        w.getChunkSource().getChunkFuture(cp.x,cp.z,ChunkStatus.FULL,true).whenCompleteAsync((result,error)->{
            pending.merge(p,-1,Integer::sum);
            if(error!=null || !(result.orElse(null) instanceof LevelChunk chunk) || p.isRemoved() || p.level()!=w ||
               !colony.getPermissions().isColonyMember(p) || !colony.getPermissions().hasPermission(p,Action.ACCESS_HUTS)
               || !colony.isCoordInColony(w,p.blockPosition()) || !colony.isCoordInColony(w,cp.getMiddleBlockPosition(q.hall().getY())))return;
            int[] data=new int[256*(DEPTH+2)];
            var pos=new BlockPos.MutableBlockPos();
            int i=0;
            for(int x=cp.getMinBlockX();x<=cp.getMaxBlockX();x++)for(int z=cp.getMinBlockZ();z<=cp.getMaxBlockZ();z++){
                int h=chunk.getHeight(Heightmap.Types.WORLD_SURFACE,x,z);
                data[i++]=h;data[i++]=chunk.getHeight(Heightmap.Types.MOTION_BLOCKING,x,z);
                int sealed=0;
                for(int d=0;d<DEPTH;d++){
                    if(sealed>=4){i++;continue;}
                    pos.set(x,h-d,z);var state=chunk.getBlockState(pos);
                    sealed=state.isSolidRender(w,pos)?sealed+1:0;
                    data[i++]=(Block.getId(state)<<8)|(w.getBrightness(LightLayer.SKY,pos)<<4)|w.getBrightness(LightLayer.BLOCK,pos);
                }
            }
            PacketDistributor.sendToPlayer(p,new Patch(q.session(),key,data));
        },w.getServer());
    }
}
