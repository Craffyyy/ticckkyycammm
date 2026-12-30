package tickcam;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

public class TickCam implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        LookFilter.load();
        Recorder.warmUp();
        KeyBinding.Category category = KeyBinding.Category.create(Identifier.of("tickcam", "main"));
        KeyBinding menu = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.tickcam.menu", GLFW.GLFW_KEY_F8, category));
        KeyBinding record = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.tickcam.record", GLFW.GLFW_KEY_F9, category));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            Recorder.ticks++;
            while (menu.wasPressed()) client.setScreen(new TickCamScreen());
            while (record.wasPressed()) Recorder.toggle(client);
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> Recorder.shutdown());
    }
}
