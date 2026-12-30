package tickcam.mixin;

import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import tickcam.Recorder;

@Mixin(MinecraftClient.class)
public class MinecraftClientMixin {
    // Runs after the whole frame (world, HUD, inventory, chests) is drawn.
    @Inject(method = "render", at = @At("TAIL"))
    private void tickcam$capture(boolean tick, CallbackInfo ci) {
        Recorder.onFrame((MinecraftClient) (Object) this);
    }
}
