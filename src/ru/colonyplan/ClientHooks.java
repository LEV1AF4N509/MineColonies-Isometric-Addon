package ru.colonyplan;

import com.ldtteam.blockui.BOScreen;
import com.minecolonies.core.blocks.huts.BlockHutTownHall;
import com.minecolonies.core.client.gui.townhall.AbstractWindowTownHall;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

final class ClientHooks {
    private static BlockPos hall;
    static void install(net.neoforged.bus.api.IEventBus bus) {
        bus.addListener(CameraKeys::register);
        bus.addListener(IsometricMap::register);
        bus.addListener(UnitOutline::register);
        NeoForge.EVENT_BUS.addListener(ClientHooks::interact);
        NeoForge.EVENT_BUS.addListener(ClientHooks::hideExpedition);
        NeoForge.EVENT_BUS.addListener(ClientHooks::shortcut);
        NeoForge.EVENT_BUS.addListener(ClientHooks::render);
        NeoForge.EVENT_BUS.addListener(ClientHooks::click);
        NeoForge.EVENT_BUS.addListener(IsometricMap::remember);
    }
    private static void hideExpedition(net.neoforged.neoforge.client.event.RenderLivingEvent.Pre<?,?> event){
        if(event.getEntity() instanceof com.minecolonies.core.entity.citizen.EntityCitizen g &&
                Camps.HIDDEN.equals(g.getEntityData().get(g.DATA_RENDER_METADATA)))event.setCanceled(true);
    }
    private static void shortcut(net.neoforged.neoforge.client.event.ClientTickEvent.Post event) {
        var mc=Minecraft.getInstance();
        while(CameraKeys.OPEN.consumeClick()) {
            if(mc.screen==null && mc.getOverlay()==null && mc.player!=null && mc.player.isAlive()
                    && !mc.player.isSpectator() && mc.level!=null)
                mc.setScreen(new PlannerScreen(mc.player.blockPosition(),true));
        }
    }
    private static void interact(PlayerInteractEvent.RightClickBlock e) {
        if (e.getLevel().isClientSide() && e.getLevel().getBlockState(e.getPos()).getBlock() instanceof BlockHutTownHall)
            hall = e.getPos().immutable();
    }
    private static boolean visible(Screen s) {
        return hall != null && s instanceof BOScreen bo && bo.getWindow() instanceof AbstractWindowTownHall;
    }
    private static boolean inside(double x, double y) {
        return x >= 4 && x < 97 && y >= 4 && y < 22;
    }
    private static void render(ScreenEvent.Render.Post e) {
        if (!visible(e.getScreen())) return;
        var g = e.getGuiGraphics();
        g.pose().pushPose();
        g.pose().translate(0,0,500);
        g.fill(4,4,97,22,inside(e.getMouseX(),e.getMouseY()) ? 0xff934631 : PlannerScreen.BINDING);
        g.renderOutline(4,4,93,18,0xffeac38a);
        g.drawCenteredString(Minecraft.getInstance().font, "Изометрия", 50,9,0xffedfff5);
        g.pose().popPose();
    }
    private static void click(ScreenEvent.MouseButtonPressed.Pre e) {
        if (visible(e.getScreen()) && e.getButton() == 0 && inside(e.getMouseX(), e.getMouseY())) {
            e.setCanceled(true);
            Minecraft.getInstance().setScreen(new PlannerScreen(hall));
        }
    }
    static void land(ColonyTerrain.Patch patch){
        if(Minecraft.getInstance().screen instanceof PlannerScreen s && s.session==patch.session() && s.map!=null)s.map.accept(patch);
    }
    static void receive(ColonyPlan.Response a) {
        if (Minecraft.getInstance().screen instanceof PlannerScreen s) s.receive(a);
    }
}
