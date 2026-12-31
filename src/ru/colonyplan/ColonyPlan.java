package ru.colonyplan;

import com.minecolonies.api.colony.IColonyManager;
import com.minecolonies.api.colony.permissions.Action;
import com.minecolonies.core.blocks.huts.BlockHutTownHall;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.HandlerThread;
import java.util.WeakHashMap;
import java.util.List;
import java.util.UUID;
import net.neoforged.neoforge.common.NeoForge;

@Mod("colonyplan")
public final class ColonyPlan {
    public ColonyPlan(IEventBus bus, Dist dist) {
        bus.addListener(ColonyPlan::network);
        NeoForge.EVENT_BUS.addListener(Camps::load);
        NeoForge.EVENT_BUS.addListener(Camps::spawn);
        NeoForge.EVENT_BUS.addListener(Camps::tick);
        NeoForge.EVENT_BUS.addListener(Camps::freeze);
        NeoForge.EVENT_BUS.addListener(Camps::protect);
        NeoForge.EVENT_BUS.addListener(Camps::untarget);
        NeoForge.EVENT_BUS.addListener(Orders::tick);
        NeoForge.EVENT_BUS.addListener(Orders::stop);
        NeoForge.EVENT_BUS.addListener(Clearing::tick);
        NeoForge.EVENT_BUS.addListener(Clearing::stop);
        if (dist == Dist.CLIENT) ClientHooks.install(bus);
    }

    static final int VIEW = 0, PLACE = 1, UPGRADE = 2, MOVE = 3, ATTACK = 4, OPEN=5;
    static final int DIG=6,CANCEL_DIG=7,ESCORT=8,LAND=9,SORTIE=10,RECALL=11;
    record Request(int session, BlockPos hall, int action, BlockPos target, String pack,
                   String path, int rotation, List<Integer> guards, UUID enemy,Clearing.Spec area) implements CustomPacketPayload {
        Request(int session,BlockPos hall,int action,BlockPos target,String pack,String path,int rotation,List<Integer> guards,UUID enemy) {
            this(session,hall,action,target,pack,path,rotation,guards,enemy,null);
        }
        Request(int session,BlockPos hall,int action,BlockPos target,String pack,String path,int rotation) {
            this(session,hall,action,target,pack,path,rotation,List.of(),null);
        }
        static final Type<Request> ID = new Type<>(ResourceLocation.fromNamespaceAndPath("colonyplan", "request"));
        public Type<Request> type() { return ID; }
        static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of((b, q) -> {
            b.writeInt(q.session);
            b.writeBlockPos(q.hall);
            b.writeByte(q.action);
            b.writeBlockPos(q.target);
            b.writeUtf(q.pack, 128);
            b.writeUtf(q.path, 384);
            b.writeByte(q.rotation);
            b.writeVarInt(q.guards.size());
            for(int id:q.guards) b.writeVarInt(id);
            if(q.action==ATTACK || q.action==ESCORT) b.writeUUID(q.enemy);
            if(q.action==DIG) q.area.write(b);
        }, b -> new Request(b.readInt(), b.readBlockPos(), b.readByte(),
                b.readBlockPos(), b.readUtf(128), b.readUtf(384), b.readByte(),b));
        private Request(int session,BlockPos hall,int action,BlockPos target,String pack,String path,int rotation,RegistryFriendlyByteBuf b) {
            this(session,hall,action,target,pack,path,rotation,readIds(b),action==ATTACK||action==ESCORT?b.readUUID():null,action==DIG?Clearing.Spec.read(b):null);
        }
        static List<Integer> readIds(RegistryFriendlyByteBuf b) {
            int n=b.readVarInt();
            if(n<0 || n>256) throw new io.netty.handler.codec.DecoderException("guard count");
            var ids=new java.util.ArrayList<Integer>(n);
            for(int i=0;i<n;i++) ids.add(b.readVarInt());
            return ids;
        }
    }
    record Response(int session, Survey survey, String message, boolean command,BlockPos hall,String clearing) implements CustomPacketPayload {
        Response(int session,Survey survey,String message,boolean command) {
            this(session,survey,message,command,BlockPos.ZERO,"");
        }
        static final Type<Response> ID = new Type<>(ResourceLocation.fromNamespaceAndPath("colonyplan", "response"));
        public Type<Response> type() { return ID; }
        static final StreamCodec<RegistryFriendlyByteBuf, Response> CODEC = StreamCodec.of((b, a) -> {
            b.writeInt(a.session);
            b.writeBoolean(a.survey != null);
            if (a.survey != null) a.survey.write(b);
            b.writeUtf(a.message);
            b.writeBoolean(a.command);
            b.writeBlockPos(a.hall);
            b.writeUtf(a.clearing,128);
        }, b -> new Response(b.readInt(), b.readBoolean() ? Survey.read(b) : null, b.readUtf(), b.readBoolean(),b.readBlockPos(),b.readUtf(128)));
    }

    private static void network(RegisterPayloadHandlersEvent e) {
        var registrar = e.registrar("12").executesOn(HandlerThread.MAIN);
        registrar.playToClient(ColonyTerrain.Patch.ID,ColonyTerrain.Patch.CODEC,(a,ctx)->ClientHooks.land(a));
        registrar.playToServer(Request.ID, Request.CODEC, ColonyPlan::handle);
        registrar.playToClient(Response.ID, Response.CODEC, (a, ctx) -> ClientHooks.receive(a));
    }

    // Only the server thread accesses this state. New player instances have fresh limits.
    private static final WeakHashMap<ServerPlayer, long[]> limits = new WeakHashMap<>();
    private static void handle(Request q, IPayloadContext ctx) {
        if (!(ctx.player() instanceof ServerPlayer p)) return;
        boolean command = q.action!=LAND && q.action != VIEW && q.action!=OPEN;
        long[] next = limits.computeIfAbsent(p, ignored -> new long[4]);
        long now = p.serverLevel().getGameTime();
        int slot = q.action==LAND ? 3 : q.action==MOVE || q.action==ATTACK || q.action==ESCORT ? 2 : command ? 1 : 0;
        if (now < next[slot]) {
            if (command) ctx.reply(new Response(q.session, null, "Подождите секунду перед следующим заказом", true));
            return;
        }
        next[slot] = now + (slot==3 ? 1 : slot==1 ? 15 : 5);
        var world = p.serverLevel();
        try {
            if (p.isAlive() && !p.isSpectator()) {
                var colony = IColonyManager.getInstance().getColonyByPosFromWorld(world,p.blockPosition());
                var town=colony==null?null:colony.getServerBuildingManager().getTownHall();
                if (town!=null && colony.isCoordInColony(world,p.blockPosition())
                        && (q.action==OPEN || q.hall.equals(town.getPosition()))
                        && (!world.isLoaded(town.getPosition()) ||
                            world.getBlockState(town.getPosition()).getBlock() instanceof BlockHutTownHall)
                        && colony.getPermissions().hasPermission(p, Action.ACCESS_HUTS)
                        && colony.getPermissions().isColonyMember(p)) {
                    if(q.action==LAND){ColonyTerrain.send(p,colony,q);return;}
                    String result = switch (q.action) {
                        case VIEW,OPEN -> "";
                        case DIG -> Clearing.start(p,colony,q.area);
                        case CANCEL_DIG -> Clearing.cancel(p,colony);
                        case SORTIE,RECALL -> Camps.command(p,colony,q);
                        case MOVE,ATTACK,ESCORT -> Orders.give(p,colony,q);
                        case PLACE -> Construction.place(p, colony, q.target, q.pack, q.path, q.rotation);
                        case UPGRADE -> Construction.upgrade(p, colony, q.target);
                        default -> "Неизвестная команда";
                    };
                    ctx.reply(new Response(q.session, Survey.capture(colony,p), result, command,town.getPosition(),Clearing.status(colony)));
                    return;
                }
            }
            ctx.reply(new Response(q.session, null, "Войдите на территорию своей колонии с доступом к ратуше", command));
        } catch (RuntimeException ex) {
            LogUtils.getLogger().error("Colony Plan could not process request {}", q.action, ex);
            ctx.reply(new Response(q.session, null, "Ошибка обзора. Проверьте журнал сервера", command));
        }
    }
}
