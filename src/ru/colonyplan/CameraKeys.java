package ru.colonyplan;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.IKeyConflictContext;
import org.lwjgl.glfw.GLFW;

// Only OPEN runs in the world. The other bindings are scoped to the planner.
final class CameraKeys {
    private static final IKeyConflictContext CONTEXT = new IKeyConflictContext() {
        public boolean isActive() {return Minecraft.getInstance().screen instanceof PlannerScreen;}
        public boolean conflicts(IKeyConflictContext other) {return this==other;}
    };
    private static KeyMapping binding(String id, InputConstants.Type kind, int key) {
        return new KeyMapping("key.colonyplan."+id, CONTEXT, kind, key, "key.categories.colonyplan");
    }
    static final KeyMapping LEFT=binding("left",InputConstants.Type.KEYSYM,GLFW.GLFW_KEY_Q);
    static final KeyMapping OPEN=new KeyMapping("key.colonyplan.open",
            net.neoforged.neoforge.client.settings.KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM,GLFW.GLFW_KEY_I,"key.categories.colonyplan");
    static final KeyMapping RIGHT=binding("right",InputConstants.Type.KEYSYM,GLFW.GLFW_KEY_E);
    static final KeyMapping RESET=binding("reset",InputConstants.Type.KEYSYM,GLFW.GLFW_KEY_HOME);
    static final KeyMapping ORBIT=binding("orbit",InputConstants.Type.MOUSE,GLFW.GLFW_MOUSE_BUTTON_MIDDLE);
    static final KeyMapping PAN=binding("pan",InputConstants.Type.MOUSE,GLFW.GLFW_MOUSE_BUTTON_RIGHT);
    static void register(RegisterKeyMappingsEvent e) {
        for(var key:new KeyMapping[]{OPEN,LEFT,RIGHT,RESET,ORBIT,PAN}) e.register(key);
    }
    static String label(KeyMapping key) {return key.getTranslatedKeyMessage().getString();}
}
