package tickcam.mixin;

import net.minecraft.client.sound.SoundInstance;
import net.minecraft.client.sound.SoundSystem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import tickcam.Audio;

@Mixin(SoundSystem.class)
public class SoundSystemMixin {
    @Inject(method = "play(Lnet/minecraft/client/sound/SoundInstance;)Lnet/minecraft/client/sound/SoundSystem$PlayResult;", at = @At("RETURN"))
    private void tickcam$play(SoundInstance sound, CallbackInfoReturnable<SoundSystem.PlayResult> cir) {
        if (!"NOT_STARTED".equals(String.valueOf(cir.getReturnValue()))) Audio.played(sound);
    }

    @Inject(method = "stop(Lnet/minecraft/client/sound/SoundInstance;)V", at = @At("HEAD"))
    private void tickcam$stop(SoundInstance sound, CallbackInfo ci) {
        Audio.stopped(sound);
    }
}
