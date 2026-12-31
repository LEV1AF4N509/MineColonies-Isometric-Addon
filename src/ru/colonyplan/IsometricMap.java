package ru.colonyplan;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import org.joml.Matrix4f;
import java.util.*;

final class IsometricMap implements AutoCloseable {
    private static final Minecraft MC = Minecraft.getInstance();
    private static final Direction[] SIDES = Direction.values();
    private final ClientLevel world = MC.level;
    private final Map<Long, Terrain> tiles = new HashMap<>();
    private final RandomSource random = RandomSource.create(42);
    private final Set<BlockState> broken = new HashSet<>();
    private Mesh ghost, red;
    private boolean placing, locked;
    private BlockPos hover, support, lastTarget;
    private BlockPos planMin=BlockPos.ZERO, planMax=BlockPos.ZERO;
    private final BlockPos.MutableBlockPos lightPos = new BlockPos.MutableBlockPos();
    private static net.minecraft.client.renderer.ShaderInstance terrainShader;
    private final net.minecraft.client.renderer.texture.DynamicTexture heights=
            new net.minecraft.client.renderer.texture.DynamicTexture(512,512,true);
    private boolean dirty;
    // Surface data only. No chunk, entity or GPU references survive unloading.
    private static final Map<ClientLevel,Map<Long,int[]>> history=new WeakHashMap<>();
    private final Map<Long,int[]> surveyed=memory(world);
    int remembered(){return (int)tiles.values().stream().filter(t->t.ground==null).count();}
    private static Map<Long,int[]> memory(ClientLevel w) {
        return history.computeIfAbsent(w,k->new LinkedHashMap<>(256,.75f,true){
            @Override protected boolean removeEldestEntry(Map.Entry<Long,int[]> e){return size()>8192;}
        });
    }
    static void remember(net.neoforged.neoforge.event.level.ChunkEvent.Unload e) {
        if(!(e.getLevel() instanceof ClientLevel w) || !MC.isSameThread() || w!=MC.level
                || !(e.getChunk() instanceof net.minecraft.world.level.chunk.LevelChunk chunk) || chunk.isEmpty())return;
        snapshot(w,chunk);
    }
    private static int[] snapshot(ClientLevel w,net.minecraft.world.level.chunk.LevelChunk chunk) {
        var pos=chunk.getPos();
        int[] pixels=new int[256];
        var cursor=new BlockPos.MutableBlockPos();
        int min=w.getMinBuildHeight();
        for(int i=0;i<256;i++){
            int x=pos.getMinBlockX()+(i>>4),z=pos.getMinBlockZ()+(i&15);
            int y=chunk.getHeight(Heightmap.Types.MOTION_BLOCKING,x,z);
            var top=chunk.getBlockState(cursor.set(x,y,z));
            int kind=top.is(BlockTags.LEAVES)?2:top.is(Blocks.WATER)?3:top.is(BlockTags.SAND)?4:
                    top.is(BlockTags.DIRT)?1:top.is(Blocks.SNOW_BLOCK)?5:6;
            if(kind==2)while(y>min){
                var b=chunk.getBlockState(cursor.set(x,y,z));
                if(!b.isAir()&&!b.is(BlockTags.LEAVES)&&!b.is(BlockTags.LOGS))break;
                y--;
            }
            pixels[i]=(kind<<24)|(1025+y);
        }
        memory(w).put(BlockPos.asLong(pos.x,0,pos.z),pixels);
        return pixels;
    }

    static void register(net.neoforged.neoforge.client.event.RegisterShadersEvent event) {
        try {
            event.registerShader(new net.minecraft.client.renderer.ShaderInstance(event.getResourceProvider(),
                    ResourceLocation.fromNamespaceAndPath("colonyplan","terrain"),
                    DefaultVertexFormat.POSITION_TEX_COLOR),shader->terrainShader=shader);
        } catch(java.io.IOException e) {throw new java.io.UncheckedIOException(e);}
    }

    private void updateSun() {
        if(dirty) {heights.upload();dirty=false;}
        float partial=MC.getTimer().getGameTimeDeltaPartialTick(false);
        double angle=world.getSunAngle(partial);
        float dx=-(float)Math.sin(angle),up=(float)Math.cos(angle);
        float day=Math.clamp((up+.22f)*2.1f,0f,1f);
        day=day*day*(3-2*day);
        float weather=1f-.28f*world.getRainLevel(partial)-.22f*world.getThunderLevel(partial);
        float dusk=Math.max(0,1-Math.abs(up)*2.4f)*weather;
        day*=weather;
        terrainShader.setSampler("HeightMap",heights.getId());
        terrainShader.safeGetUniform("Sun").set(dx,up,day,dusk);
    }

    // Only the visible 25x25 chunks share this 32x32 chunk ring. Clear slots
    // when evicting tiles so distant terrain cannot cast phantom shadows.
    private void eraseHeights(int x0,int z0) {
        var image=heights.getPixels();
        for(int x=x0;x<x0+16;x++) for(int z=z0;z<z0+16;z++) {
            image.setPixelRGBA(x&511,z&511,0);
        }
        dirty=true;
    }
    // Canopy quadrants have independent GPU buffers. Moving the cursor costs no remeshing
    // and clearing a plan immediately restores all trees. Terrain never includes the foliage.
    private record Canopy(int x,int z,int low,int high,Mesh mesh) {}
    private record Terrain(Mesh ground,Mesh chart,List<Canopy> trees,int elevation,int symbol) implements AutoCloseable {
        public void close() {
            if(ground!=null)ground.close();
            if(chart!=null)chart.close();
            for(var layer:trees) layer.mesh.close();
        }
    }

    void placement(boolean fresh, BlockPos hover, boolean placed) {
        this.placing=fresh;
        this.hover=fresh?hover:null;
        this.locked=fresh && placed;
    }

    private boolean hide(Canopy tree, IsoCamera c, BlockPos anchor) {
        if (!placing) return false;
        int x=tree.x, z=tree.z;
        if (anchor!=null && x+8>=anchor.getX()+planMin.getX()-1 && x<=anchor.getX()+planMax.getX()+2 &&
                z+8>=anchor.getZ()+planMin.getZ()-1 && z<=anchor.getZ()+planMax.getZ()+2) return true;
        if(hover==null) return false;
        double hx=hover.getX()+.5, hz=hover.getZ()+.5;
        if(hx>=x-3 && hx<=x+11 && hz>=z-3 && hz<=z+11) return true;
        // A tall tree can obscure the selected block from well outside the footprint.
        double sx=c.screenX(hx,hz), sy=c.screenY(hx,hover.getY(),hz);
        double tx=c.screenX(x+4,z+4);
        return Math.abs(tx-sx)<=c.zoom*8 && sy>=c.screenY(x+4,tree.high+1,z+4)-c.zoom*6 &&
                sy<=c.screenY(x+4,tree.low,z+4)+c.zoom*6;
    }

    private record Mesh(VertexBuffer buffer, long stamp) implements AutoCloseable {
        public void close() { if (buffer != null) buffer.close(); }
        void draw(Matrix4f model,net.minecraft.client.renderer.ShaderInstance program) {
            if (buffer == null) return;
            buffer.bind();
            buffer.drawWithShader(model,RenderSystem.getProjectionMatrix(),program);
        }
    }

    private Mesh upload(BufferBuilder writer) {
        MeshData mesh = writer.build();
        if (mesh == null) return new Mesh(null,world.getGameTime());
        VertexBuffer vb = new VertexBuffer(VertexBuffer.Usage.STATIC);
        vb.bind();
        vb.upload(mesh);
        VertexBuffer.unbind();
        return new Mesh(vb,world.getGameTime());
    }

    private static float sunlight(Direction d) {
        return switch(d) {
            case UP -> 1f; case EAST -> .88f; case WEST -> .79f;
            case NORTH -> .70f; case SOUTH -> .81f; case DOWN -> .54f;
        };
    }

    // The alpha byte holds the two vanilla light channels for the terrain shader.
    private Set<Long> claims=Set.of();
    private final Map<Long,ColonyTerrain.Patch> remote=new HashMap<>();
    private final Map<Long,Integer> requested=new HashMap<>();
    private final Set<Long> distant=new HashSet<>();
    void update(PlannerScreen s){
        claims=s.data.claims();
        remote.keySet().retainAll(claims);
        requested.keySet().retainAll(claims);
        remote.keySet().removeIf(k->Math.abs(BlockPos.getX(k)*16+8-s.cam.x)>256 ||
            Math.abs(BlockPos.getZ(k)*16+8-s.cam.z)>256);
        long best=0;double score=Double.MAX_VALUE;
        for(long key:claims){
            int x=BlockPos.getX(key),z=BlockPos.getZ(key);
            if(world.getChunkSource().hasChunk(x,z)){remote.remove(key);requested.remove(key);continue;}
            double dx=x*16+8-s.cam.x,dz=z*16+8-s.cam.z;
            if(Math.abs(dx)>208||Math.abs(dz)>208)continue;
            int age=s.ticks-requested.getOrDefault(key,-10000);
            if(age<(remote.containsKey(key)?600:50))continue;
            double cost=dx*dx+dz*dz+(remote.containsKey(key)?100000:0);
            if(cost<score){score=cost;best=key;}
        }
        if(score<Double.MAX_VALUE){
            requested.put(best,s.ticks);
            net.neoforged.neoforge.network.PacketDistributor.sendToServer(new ColonyPlan.Request(s.session,s.hall,ColonyPlan.LAND,
                new BlockPos(BlockPos.getX(best)*16,0,BlockPos.getZ(best)*16),"","",0));
        }
    }
    void accept(ColonyTerrain.Patch p){
        if(!claims.contains(p.key()))return;
        var prior=remote.put(p.key(),p);
        if(prior!=null && java.util.Arrays.equals(prior.pixels(),p.pixels()))return;
        var old=tiles.remove(p.key());if(old!=null)old.close();
    }
    private ColonyTerrain.Patch patch(int x,int z){return remote.get(BlockPos.asLong(x>>4,0,z>>4));}
    private BlockState stateAt(BlockPos p){
        var field=patch(p.getX(),p.getZ());
        return field==null?world.getBlockState(p):field.state(p);
    }
    private int brightness(LightLayer layer,BlockPos p){
        var field=patch(p.getX(),p.getZ());
        return field==null?world.getBrightness(layer,p):(field.sample(p)>>(layer==LightLayer.SKY?4:0))&15;
    }
    private int surface(int x,int z){
        var field=patch(x,z);
        return field==null?world.getHeight(Heightmap.Types.MOTION_BLOCKING,x,z):field.height(x,z,Heightmap.Types.MOTION_BLOCKING)+1;
    }

    private int lighting(BlockPos p,Direction side) {
        lightPos.setWithOffset(p,side);
        int sky=brightness(LightLayer.SKY,lightPos);
        int block=Math.max(brightness(LightLayer.BLOCK,lightPos),brightness(LightLayer.BLOCK,p));
        return ((sky<<4)|block)<<24;
    }

    private int cornerLight(BlockPos p,Direction side,float x,float y,float z,int packed) {
        int base=(packed>>>24)&15;
        if(base==15) return packed;
        int total=base,sky=packed>>>28,n=1;
        int dx=x<.5f?-1:1, dy=y<.5f?-1:1, dz=z<.5f?-1:1;
        int blocked=0;
        for(int i=1;i<=3;i++) {
            if(i==3 && blocked==2)break;
            boolean a=(i&1)!=0,b=(i&2)!=0;
            lightPos.setWithOffset(p,side);
            switch(side.getAxis()){
                case X -> lightPos.move(0,a?dy:0,b?dz:0);
                case Y -> lightPos.move(a?dx:0,0,b?dz:0);
                case Z -> lightPos.move(a?dx:0,b?dy:0,0);
            }
            if(stateAt(lightPos).isSolidRender(world,lightPos)){blocked++;continue;}
            total+=brightness(LightLayer.BLOCK,lightPos);
            sky+=brightness(LightLayer.SKY,lightPos);
            n++;
        }
        return (((sky+n/2)/n)<<28)|(((total+n/2)/n)<<24);
    }
    private static int shade(int rgb,float light) {
        return 0xff000000 | (int)((rgb>>16&255)*light)<<16 | (int)((rgb>>8&255)*light)<<8 | (int)((rgb&255)*light);
    }

    private void face(BufferBuilder w, BakedQuad q, BlockState state, BlockPos p, int x, int y, int z, boolean terrain) {
        int rgb=q.isTinted() ? MC.getBlockColors().getColor(state,world,p,q.getTintIndex()) : 0xffffff;
        var side=q.getDirection();
        float light=sunlight(side);
        int lights=terrain?lighting(p,side):0xff000000;
        int[] data=q.getVertices();
        boolean shadow=terrain && side==Direction.UP && state.isSolidRender(world,p);
        for(int i=0;i<4;i++) {
            int k=i*(data.length/4);
            float a=Float.intBitsToFloat(data[k]), b=Float.intBitsToFloat(data[k+1]), d=Float.intBitsToFloat(data[k+2]);
            float ao=1;
            int vertexLight=terrain && (shadow || side.getAxis().isHorizontal())?cornerLight(p,side,a,b,d,lights):lights;
            if(shadow) {
                // Darken the corner of each top face where a raised neighbour meets it.
                int ox=a<.5f?-1:1, oz=d<.5f?-1:1;
                lightPos.set(p.getX()+ox,y+1,p.getZ());
                if(stateAt(lightPos).canOcclude()) ao-=.115f;
                lightPos.set(p.getX(),y+1,p.getZ()+oz);
                if(stateAt(lightPos).canOcclude()) ao-=.115f;
            }
            w.addVertex(x+a,y+b,z+d).setUv(Float.intBitsToFloat(data[k+4]),Float.intBitsToFloat(data[k+5]))
                    .setColor((shade(rgb,light*ao)&0xffffff)|vertexLight);
        }
    }

    private static final ResourceLocation WATER=ResourceLocation.withDefaultNamespace("block/water_still"),
            LAVA=ResourceLocation.withDefaultNamespace("block/lava_still");

    private void liquid(BufferBuilder w,BlockState state,BlockPos p,int x,int y,int z,int mask,boolean terrain) {
        boolean water=state.is(Blocks.WATER);
        var sprite=MC.getTextureAtlas(InventoryMenu.BLOCK_ATLAS).apply(water?WATER:LAVA);
        int rgb=water?BiomeColors.getAverageWaterColor(world,p):0xffffff;
        float height=terrain?state.getFluidState().getHeight(world,p):.89f;
        for(var dir:SIDES) {
            if(dir==Direction.DOWN || (mask & 1<<dir.ordinal())==0) continue;
                int color=(shade(rgb,sunlight(dir))&0xffffff)|(terrain?lighting(p,dir):0xff000000);
            for(int i=0;i<4;i++) {
                int a=i==1||i==2?1:0, b=i>=2?1:0;
                float px=dir.getStepX()!=0?(dir==Direction.EAST?1:0):a;
                float py=dir==Direction.UP?height:(1-b)*height;
                float pz=dir.getStepZ()!=0?(dir==Direction.SOUTH?1:0):(dir==Direction.UP?b:a);
                w.addVertex(x+px,y+py,z+pz).setUv(a==0?sprite.getU0():sprite.getU1(),
                        b==0?sprite.getV0():sprite.getV1()).setColor(color);
            }
        }
    }

    private void block(BufferBuilder w, BlockState state, BlockPos p, int x, int y, int z, int mask, boolean terrain) {
        if (mask==0 || broken.contains(state)) return;
        try {
            if (state.is(Blocks.WATER) || state.is(Blocks.LAVA)) {
                liquid(w,state,p,x,y,z,mask,terrain);
                return;
            }
            var model=MC.getBlockRenderer().getBlockModel(state);
            ModelData data=ModelData.EMPTY;
            if(terrain && state.hasBlockEntity() && patch(p.getX(),p.getZ())==null) {
                var supplied=world.getModelData(p);
                data=model.getModelData(world,p,state,supplied==null?ModelData.EMPTY:supplied);
            }
            long seed=state.getSeed(p);
            for (int d=0;d<=6;d++) {
                if (d<6 && (mask & 1<<d)==0) continue;
                random.setSeed(seed);
                for (var q : model.getQuads(state,d<6 ? SIDES[d] : null,random,data,null))
                    face(w,q,state,p,x,y,z,terrain);
            }
        } catch (RuntimeException badModel) {
            if (broken.add(state)) com.mojang.logging.LogUtils.getLogger().warn("No static model for {}",state,badModel);
        }
    }

    private record Leaf(BlockPos pos,BlockState state,int mask) {}

    // Shared samples across chunk seams keep the small-scale relief continuous.
    private Mesh relief(ByteBufferBuilder bytes,int[][] ground,int min) {
        var w=new BufferBuilder(bytes,VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_TEX_COLOR);
        float[][] h=new float[9][9];
        int[] sample=new int[16];
        for(int i=0;i<9;i++)for(int j=0;j<9;j++){
            int count=0;
            for(int x=i*2;x<i*2+4;x++)for(int z=j*2;z<j*2+4;z++)
                if(ground[x][z]>min)sample[count++]=ground[x][z];
            Arrays.sort(sample,0,count);
            h[i][j]=count==0?min:1+(sample[count/4]+sample[count/2]*2+sample[count*3/4])*.25f;
        }
        for(int i=0;i<8;i++)for(int j=0;j<8;j++){
            int x=i*2,z=j*2;
            w.addVertex(x,h[i][j],z).setUv(0,0).setColor(-1);
            w.addVertex(x,h[i][j+1],z+2).setUv(0,0).setColor(-1);
            w.addVertex(x+2,h[i+1][j+1],z+2).setUv(0,0).setColor(-1);
            w.addVertex(x+2,h[i+1][j],z).setUv(0,0).setColor(-1);
        }
        return upload(w);
    }

    private Terrain oldTile(int cx,int cz,int[] pixels) {
        int[][] ground=new int[20][20];
        int min=world.getMinBuildHeight(),low=world.getMaxBuildHeight(),high=min,trees=0;
        for(int i=0;i<20;i++)for(int j=0;j<20;j++){
            int x=cx*16+i-2,z=cz*16+j-2;
            boolean local=i>=2 && i<18 && j>=2 && j<18;
            int[] source=local?pixels:surveyed.get(BlockPos.asLong(x>>4,0,z>>4));
            if(source==null){ground[i][j]=min;continue;}
            int code=source[(x&15)*16+(z&15)];
            int floor=(code&65535)-1025;
            ground[i][j]=floor;
            if(local){
                if((code>>>24)==2)trees++;
                low=Math.min(low,floor);high=Math.max(high,floor);
                heights.getPixels().setPixelRGBA(x&511,z&511,code|0x80000000);
            }
        }
        dirty=true;
        try(var bytes=new ByteBufferBuilder(16384)){
            return new Terrain(null,relief(bytes,ground,min),List.of(),ground[10][10]+1,
                    high-low>15?2:trees>88?1:high-low>10?2:0);
        }
    }
    private Terrain tile(int cx, int cz) {
        var here=new BlockPos.MutableBlockPos();
        var near=new BlockPos.MutableBlockPos();
        var field=patch(cx*16,cz*16);
        var chunk=field==null?world.getChunk(cx,cz):null;
        // A render distance change may evict a client chunk without firing Unload.
        int[] snapshot=new int[256];
        int startX=cx*16, startZ=cz*16, min=world.getMinBuildHeight();
        var trees=new ArrayList<Canopy>(4);
        var leaves=new ArrayList<Leaf>();
        // Heightmap#getHeight returns the first air cell via Level, the last block via Chunk.
        // Include a two-column rim so a steep wall is filled even across a chunk boundary.
        int[][] ground=new int[20][20];
        for(int i=0;i<20;i++) for(int j=0;j<20;j++) {
            int x=startX+i-2, z=startZ+j-2;
            if(patch(x,z)==null && !world.getChunkSource().hasChunk(x>>4,z>>4)) {ground[i][j]=min;continue;}
            // MOTION_BLOCKING_NO_LEAVES is not synchronised to clients. Walk down from
            // the supplied height without creating an additional world heightmap.
            int floor=surface(x,z)-1;
            here.set(x,floor,z);
            if(floor>min && stateAt(here).is(BlockTags.LEAVES)) {
                while(--floor>min) {
                    var state=stateAt(here.set(x,floor,z));
                    if(!state.isAir() && !state.is(BlockTags.LEAVES)) break;
                }
            }
            ground[i][j]=floor;
            if(i>=2 && i<18 && j>=2 && j<18) {
                int h=surface(x,z);
                var topState=stateAt(here.set(x,h-1,z));
                int kind=topState.is(BlockTags.LEAVES)?2:topState.is(Blocks.WATER)?3:topState.is(BlockTags.SAND)?4:
                        topState.is(BlockTags.DIRT)?1:topState.is(Blocks.SNOW_BLOCK)?5:6;
                snapshot[(i-2)*16+j-2]=(kind<<24)|(1025+floor);
                heights.getPixels().setPixelRGBA(x&511,z&511,(kind<<24)|(Math.clamp(h-floor-1,0,255)<<16)|(1024+h));
            }
        }
        surveyed.put(BlockPos.asLong(cx,0,cz),snapshot);
        dirty=true;
        try (var bytes=new ByteBufferBuilder(262144)) {
            var w=new BufferBuilder(bytes,VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_TEX_COLOR);
            for (int dx=0;dx<16;dx++) for (int dz=0;dz<16;dz++) {
                int x=startX+dx, z=startZ+dz;
                int top=field!=null?field.height(x,z,Heightmap.Types.WORLD_SURFACE):chunk.getHeight(Heightmap.Types.WORLD_SURFACE,x,z);
                int bottom=top-8;
                for(int i=dx;i<=dx+4;i++) for(int j=dz;j<=dz+4;j++) {
                    int floor=ground[i][j];
                    if(floor>min) bottom=Math.min(bottom,floor-3);
                }
                // Do not stop at the first sealed voxel. Roof ridges, arches and cliffs can
                // hide a second exposed layer below a thin roof or an overhang.
                int sealed=0, limit=Math.max(min,Math.min(top-48,bottom-5));
                for(int y=top;y>=limit;y--) {
                    here.set(x,y,z);
                    var state=field!=null?field.state(here):chunk.getBlockState(here);
                    if (state.isAir()) {sealed=0;continue;}
                    boolean leaf=state.is(BlockTags.LEAVES), fluid=state.is(Blocks.WATER)||state.is(Blocks.LAVA);
                    boolean solid=!leaf && state.isSolidRender(world,here);
                    int mask=0;
                    for(var dir:SIDES) {
                        if (dir==Direction.DOWN && solid) continue;
                        near.setWithOffset(here,dir);
                        var n=field==null && (near.getX()>>4)==cx && (near.getZ()>>4)==cz ?
                                chunk.getBlockState(near):stateAt(near);
                        if (n.is(BlockTags.LEAVES)) {
                            if(leaf && (x>>3)==(near.getX()>>3) && (z>>3)==(near.getZ()>>3)) continue;
                        } else if(n.isSolidRender(world,near) || fluid && state.is(n.getBlock())) continue;
                        mask |= 1<<dir.ordinal();
                    }
                    if(solid && mask==0) {
                        if(++sealed>=3 && y<=bottom) break;
                        continue;
                    }
                    sealed=0;
                    if(leaf) {
                        if(mask!=0) leaves.add(new Leaf(here.immutable(),state,mask));
                    } else {
                        block(w,state,here,dx,y,dz,mask,true);
                    }
                    if(fluid && y<=bottom) break;
                }
            }
            Mesh surface=upload(w);
            if(!leaves.isEmpty()) for(int x=startX;x<startX+16;x+=8) for(int z=startZ;z<startZ+16;z+=8) {
                int low=Integer.MAX_VALUE, high=Integer.MIN_VALUE;
                var layer=new BufferBuilder(bytes,VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_TEX_COLOR);
                for(var leaf:leaves) {
                    var p=leaf.pos;
                    if((p.getX()&~7)!=x || (p.getZ()&~7)!=z) continue;
                    low=Math.min(low,p.getY()); high=Math.max(high,p.getY());
                    block(layer,leaf.state,p,p.getX()-startX,p.getY(),p.getZ()-startZ,leaf.mask,true);
                }
                var mesh=upload(layer);
                if(mesh.buffer!=null) trees.add(new Canopy(x,z,low,high,mesh));
            }
            return new Terrain(surface,relief(bytes,ground,min),trees,0,0);
        }
    }

    void preview(Blueprints.Preview plan) {
        conflicts(Conflicts.NONE);
        if (ghost!=null) ghost.close();
        ghost=null;
        planMin=plan==null?BlockPos.ZERO:plan.min();
        planMax=plan==null?BlockPos.ZERO:plan.max();
        if(plan==null) return;
        var states=new HashMap<BlockPos,BlockState>();
        for(var v:plan.blocks()) states.put(v.offset(),v.state());
        try(var bytes=new ByteBufferBuilder(262144)) {
            var w=new BufferBuilder(bytes,VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_TEX_COLOR);
            for(var v:plan.blocks()) {
                var p=v.offset();
                int mask=0;
                for(var dir:SIDES) {
                    var n=states.get(p.relative(dir));
                    if(n==null || !n.canOcclude()) mask |= 1<<dir.ordinal();
                }
                block(w,v.state(),MC.player.blockPosition(),p.getX(),p.getY(),p.getZ(),mask,false);
            }
            ghost=upload(w);
        }
    }

    private static void box(BufferBuilder w,float x,float y,float z,float x1,float y1,float z1,int alpha) {
        // RGB shading keeps the three visible faces distinct at any camera angle.
        for(int i=0;i<6;i++) {
            int axis=i/2, side=i%2;
            for(int j=0;j<4;j++) {
                int a=(j==1||j==2)?1:0, b=j>=2?1:0;
                int u=axis==0?side:a, v=axis==1?side:axis==0?a:b, t=axis==2?side:b;
                w.addVertex(u==0?x:x1,v==0?y:y1,t==0?z:z1)
                    .setColor(axis==2?210:255,axis==1?59:18,axis==1?58:32,alpha);
            }
        }
    }

    void conflicts(Conflicts hit) {
        if(red!=null) red.close();
        red=null;
        if(hit.blocks().isEmpty() && hit.overlaps().isEmpty()) return;
        try(var bytes=new ByteBufferBuilder(32768)) {
            var w=new BufferBuilder(bytes,VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_COLOR);
            for(var p:hit.blocks()) {
                int x=p.getX(),y=p.getY(),z=p.getZ();
                box(w,x+.045f,y+.045f,z+.045f,x+.955f,y+.955f,z+.955f,120);
            }
            for(var a:hit.overlaps())
                box(w,(float)a.minX,(float)a.minY,(float)a.minZ,(float)a.maxX,(float)a.maxY,(float)a.maxZ,65);
            red=upload(w);
        }
    }

    BlockPos pick(IsoCamera c, double sx, double sy) {
        return pick(c,sx,sy,placing);
    }

    // Walk the exact isometric ray in camera order, then clip against the actual shape
    // of each candidate. The preview has no world blocks and cannot intercept the ray.
    BlockPos pick(IsoCamera c, double sx, double sy, boolean fresh) {
        double top=world.getMaxBuildHeight()+.5, bottom=world.getMinBuildHeight()-.5;
        var from=new Vec3(c.worldX(sx,sy,top),top,c.worldZ(sx,sy,top));
        var to=new Vec3(c.worldX(sx,sy,bottom),bottom,c.worldZ(sx,sy,bottom));
        BlockHitResult hit=BlockGetter.traverseBlocks(from,to,world,(level,p)->{
            if(!level.getChunkSource().hasChunk(p.getX()>>4,p.getZ()>>4)) return null;
            var state=level.getBlockState(p);
            if(state.isAir() || fresh && state.is(BlockTags.LEAVES)) return null;
            var fluid=state.getFluidState();
            if(state.canBeReplaced() && fluid.isEmpty()) return null;
            var shape=state.getShape(level,p);
            if(shape.isEmpty() && !fluid.isEmpty()) shape=fluid.getShape(level,p);
            return shape.clip(from,to,p);
        },ignored -> null);
        support=hit==null?null:hit.getBlockPos().immutable();
        if(support==null) return lastTarget=null;
        // A vertical cliff face can have solid blocks above it. In this case keep
        // the cursor against the visible face, instead of jumping to the cliff top.
        var target=support.above();
        if(fresh && hit.getDirection().getAxis().isHorizontal()) {
            var upper=world.getBlockState(target);
            if(!upper.canBeReplaced() && !upper.is(BlockTags.LEAVES))
                target=support.relative(hit.getDirection());
        }
        return lastTarget=target;
    }

    private static final int[][] FACES={
        {0,2,6,4},{1,3,7,5},{0,2,3,1},{4,6,7,5},{2,3,7,6}
    };

    // Project the highlighted voxel with the same camera as the terrain. Pixel-width
    // outlines stay legible at distant zooms and remain visible through the preview.
    private void marker(BufferBuilder w,Matrix4f pose,IsoCamera c,BlockPos p,boolean pinned) {
        float[] x=new float[8], y=new float[8];
        var bounds=Shapes.block().bounds();
        if(!pinned) {
            var state=world.getBlockState(p);
            var shape=state.getShape(world,p);
            if(shape.isEmpty()) shape=state.getFluidState().getShape(world,p);
            if(!shape.isEmpty()) bounds=shape.bounds();
        }
        for(int i=0;i<8;i++) {
            double px=p.getX()+((i&1)==0?bounds.minX:bounds.maxX);
            double py=p.getY()+((i&2)==0?bounds.minY:bounds.maxY);
            double pz=p.getZ()+((i&4)==0?bounds.minZ:bounds.maxZ);
            x[i]=(float)c.screenX(px,pz);
            y[i]=(float)c.screenY(px,py,pz);
        }
        int sideX=c.worldX(c.midX,c.midY,c.y+1)>c.x?1:0;
        int sideZ=c.worldZ(c.midX,c.midY,c.y+1)>c.z?3:2;
        int[] sides={sideX,sideZ,4};
        int[] tones=pinned?new int[]{0xc600a28e,0xc620cec0,0xd358f5d0}:new int[]{0xceec7718,0xcefcb823,0xd6ffed77};
        for(int k=0;k<3;k++) for(int i:FACES[sides[k]]) w.addVertex(pose,x[i],y[i],0).setColor(tones[k]);
        for(int pass=0;pass<2;pass++) {
            float width=pass==0?1.12f:.52f;
            int color=pass==0?0xff122132:(pinned?0xffc7fff6:0xfffffada);
            for(int side:sides) {
                int[] face=FACES[side];
                for(int i=0;i<4;i++) {
                    int a=face[i], b=face[(i+1)%4];
                    float dx=x[b]-x[a],dy=y[b]-y[a];
                    float length=(float)Math.hypot(dx,dy);
                    if(length<.01f) continue;
                    float u=dy*width/length,v=-dx*width/length;
                    w.addVertex(pose,x[a]-u,y[a]-v,0).setColor(color);
                    w.addVertex(pose,x[a]+u,y[a]+v,0).setColor(color);
                    w.addVertex(pose,x[b]+u,y[b]+v,0).setColor(color);
                    w.addVertex(pose,x[b]-u,y[b]-v,0).setColor(color);
                }
            }
        }
    }

    private void markers(GuiGraphics g,IsoCamera c,BlockPos anchor) {
        if(!placing || hover==null && (!locked || anchor==null)) return;
        RenderSystem.clear(256,Minecraft.ON_OSX);
        RenderSystem.setShaderColor(1,1,1,1);
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        var w=Tesselator.getInstance().begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_COLOR);
        var pose=g.pose().last().pose();
        if(hover!=null) marker(w,pose,c,hover.equals(lastTarget)&&support!=null?support:hover.below(),false);
        if(locked && anchor!=null) marker(w,pose,c,anchor,true);
        RenderSystem.disableDepthTest();
        try {
            BufferUploader.drawWithShader(w.buildOrThrow());
        } finally {
            RenderSystem.enableDepthTest();
        }
    }

    private record Tile(int x,int z,int distance,boolean detail,boolean loaded) {}
    private static final ResourceLocation PAPER=art("vellum"),GROVE=art("grove"),RANGE=art("range");
    private static ResourceLocation art(String file){
        return ResourceLocation.fromNamespaceAndPath("colonyplan","textures/map/"+file+".png");
    }
    private boolean connected(int x,int z,boolean old) {
        var adjacent=tiles.get(BlockPos.asLong(x,0,z));
        return adjacent!=null && (old || adjacent.ground!=null);
    }
    private boolean remembered(int x,int z) {
        var tile=tiles.get(BlockPos.asLong(x,0,z));
        return tile!=null && tile.ground==null;
    }
    // Bits 4..11 distinguish remembered neighbours from blank parchment.
    private int atlasEdges(int x,int z) {
        return (remembered(x-1,z)?16:0)|(remembered(x+1,z)?32:0)
            | (remembered(x,z-1)?64:0)|(remembered(x,z+1)?128:0)
            | (remembered(x-1,z-1)?256:0)|(remembered(x+1,z-1)?512:0)
            | (remembered(x-1,z+1)?1024:0)|(remembered(x+1,z+1)?2048:0);
    }
    private int edge(int x,int z,boolean old) {
        return (connected(x-1,z,old)?0:1) | (connected(x+1,z,old)?0:2)
            | (connected(x,z-1,old)?0:4) | (connected(x,z+1,old)?0:8);
    }
    void render(GuiGraphics g, IsoCamera c, BlockPos anchor, int width, int height,Runnable units) {
        g.blit(PAPER,0,25,width,height-42,0f,0f,1024,768,1024,768);
        g.flush();
        boolean hasHistory=false;
        int cx=(int)Math.floor(c.x/16), cz=(int)Math.floor(c.z/16);
        int radius=Math.clamp((int)Math.ceil((width+height*1.7)/(32*c.zoom))+2,3,12);
        // Keep the editable area exact. Far terrain uses the chart even on high render distances.
        int detailRadius=c.overhead || anchor!=null || c.zoom>=6 ? radius : c.zoom<=3.5?3:4;
        var visible=new ArrayList<Tile>();
        var keep=new HashSet<Long>();
        for(int x=cx-radius;x<=cx+radius;x++) for(int z=cz-radius;z<=cz+radius;z++) {
            long key=BlockPos.asLong(x,0,z);
            boolean loaded=world.getChunkSource().hasChunk(x,z);
            boolean owned=claims.contains(key),outside=!loaded && owned && remote.containsKey(key);
            if(!loaded && !outside && (!surveyed.containsKey(key) || owned))continue;
            boolean detail=outside || loaded && (owned || Math.max(Math.abs(x-cx),Math.abs(z-cz))<=detailRadius);
            boolean changed=outside?distant.add(key):distant.remove(key);
            if(!detail)hasHistory=true;
            var previous=tiles.get(key);
            if(previous!=null && (changed || detail!=(previous.ground!=null))){
                tiles.remove(key).close();
                eraseHeights(x*16,z*16);
            }
            // Fill missing terrain before refreshing existing meshes. Otherwise slow
            // systems can keep rebuilding the centre without ever reaching the rim.
            int priority=tiles.containsKey(BlockPos.asLong(x,0,z))?1024:0;
            visible.add(new Tile(x,z,priority+(x-cx)*(x-cx)+(z-cz)*(z-cz),detail,loaded));
            keep.add(BlockPos.asLong(x,0,z));
        }
        tiles.entrySet().removeIf(e -> {
            if(keep.contains(e.getKey())) return false;
            eraseHeights(BlockPos.getX(e.getKey())*16,BlockPos.getZ(e.getKey())*16);
            e.getValue().close();
            return true;
        });
        visible.sort(Comparator.comparingInt(Tile::distance));
        long until=System.nanoTime()+5_000_000;
        for(var t:visible) {
            long key=BlockPos.asLong(t.x,0,t.z);
            var prior=tiles.get(key);
            if(prior!=null && (prior.ground==null || distant.contains(key) || world.getGameTime()-prior.ground.stamp<100)) continue;
            if(prior!=null) prior.close();
            if(t.detail)tiles.put(key,tile(t.x,t.z));
            else {
                var pixels=t.loaded?snapshot(world,world.getChunk(t.x,t.z)):surveyed.get(key);
                if(pixels!=null)tiles.put(key,oldTile(t.x,t.z,pixels));
            }
            if(System.nanoTime()>until) break;
        }
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
        RenderSystem.clear(256,Minecraft.ON_OSX);
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        updateSun();
        RenderSystem.setShaderTexture(0,InventoryMenu.BLOCK_ATLAS);
        var base=new Matrix4f(RenderSystem.getModelViewMatrix()).mul(g.pose().last().pose());
        try {
            float tint=anchor!=null && ghost!=null ? .78f : 1f;
            RenderSystem.setShaderColor(tint,tint,tint,1);
            // A depth-independent backing hides holes beneath overhangs without
            // obscuring the actual models, caves or units drawn in the next pass.
            terrainShader.safeGetUniform("Tile").set(0f,0f,-1f,0f);
            for(var t:visible){
                var land=tiles.get(BlockPos.asLong(t.x,0,t.z));
                if(land!=null && land.ground!=null)
                    land.chart.draw(new Matrix4f(base).mul(c.matrix(t.x*16,-1,t.z*16)),terrainShader);
            }
            RenderSystem.clear(256,Minecraft.ON_OSX);
            for(var t:visible) {
                Terrain tile=tiles.get(BlockPos.asLong(t.x,0,t.z));
                if(tile==null) continue;
                var model=new Matrix4f(base).mul(c.matrix(t.x*16,0,t.z*16));
                boolean old=tile.ground==null;
                int sides=edge(t.x,t.z,old)|(old?0:atlasEdges(t.x,t.z));
                terrainShader.safeGetUniform("Tile").set((float)((t.x*16)&511),(float)((t.z*16)&511),old?1f:0f,(float)sides);
                (old?tile.chart:tile.ground).draw(model,terrainShader);
                if(old || c.overhead || tile.trees.isEmpty())continue;
                terrainShader.safeGetUniform("Tile").set((float)((t.x*16)&511),(float)((t.z*16)&511),0f,(float)(sides|4096));
                for(var layer:tile.trees) if(!c.overhead && !hide(layer,c,anchor)) layer.mesh.draw(model,terrainShader);
            }
            VertexBuffer.unbind();
            RenderSystem.setShaderColor(1,1,1,1);
            RenderSystem.enableCull();
            units.run();
            RenderSystem.disableCull();
            if(anchor!=null && ghost!=null) {
                RenderSystem.clear(256,Minecraft.ON_OSX);
                RenderSystem.setShaderColor(.85f,1f,.96f,1);
                var model=new Matrix4f(base).mul(c.matrix(anchor.getX(),anchor.getY(),anchor.getZ()));
                ghost.draw(model,GameRenderer.getPositionTexColorShader());
                if(red!=null && red.buffer!=null) {
                    RenderSystem.clear(256,Minecraft.ON_OSX);
                    RenderSystem.setShaderColor(1,1,1,1);
                    red.buffer.bind();
                    // Resolve the nearest surface first so stacked conflicts stay translucent.
                    RenderSystem.colorMask(false,false,false,false);
                    try {
                        red.buffer.drawWithShader(model,RenderSystem.getProjectionMatrix(),GameRenderer.getPositionColorShader());
                    } finally {
                        RenderSystem.colorMask(true,true,true,true);
                    }
                    RenderSystem.depthFunc(org.lwjgl.opengl.GL11.GL_LEQUAL);
                    red.buffer.drawWithShader(model,RenderSystem.getProjectionMatrix(),GameRenderer.getPositionColorShader());
                }
            }
            VertexBuffer.unbind();
            markers(g,c,anchor);
        } finally {
            VertexBuffer.unbind();
            RenderSystem.setShaderColor(1,1,1,1);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
            RenderSystem.clear(256,Minecraft.ON_OSX);
        }
        if(hasHistory) {
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShaderColor(1,1,1,.92f);
            for(var t:visible) {
                var land=tiles.get(BlockPos.asLong(t.x,0,t.z));
                if(land==null || land.symbol==0 || edge(t.x,t.z,true)!=0)continue;
                long hash=net.minecraft.util.Mth.getSeed(t.x,19,t.z);
                if((hash&7)>3)continue;
                int x=t.x*16+8,z=t.z*16+8;
                int u=(int)c.screenX(x,z),v=(int)c.screenY(x,land.elevation,z);
                u+=((hash>>4)&7)-3;
                v+=((hash>>8)&7)-3;
                int w=(int)(Math.min(4,c.zoom)*((land.symbol==1?13:21)+((hash>>12)&7))),h=w*5/8;
                g.blit(land.symbol==1?GROVE:RANGE,u-w/2,v-h*2/3,w,h,0f,0f,256,160,256,160);
            }
            RenderSystem.setShaderColor(1,1,1,1);
            RenderSystem.disableBlend();
        }
    }
    public void close() {
        tiles.values().forEach(Terrain::close);
        heights.close();
        tiles.clear();
        preview(null);
    }
}

