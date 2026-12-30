package tickcam.mixin;

import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import tickcam.LookFilter;

@Mixin(Entity.class)
public class EntityLookMixin {
    @ModifyVariable(method = "changeLookDirection", at = @At("HEAD"), ordinal = 0, argsOnly = true)
    private double tickcam$yaw(double delta) {
        return LookFilter.x(this, delta);
    }

    @ModifyVariable(method = "changeLookDirection", at = @At("HEAD"), ordinal = 1, argsOnly = true)
    private double tickcam$pitch(double delta) {
        return LookFilter.y(this, delta);
    }
}
