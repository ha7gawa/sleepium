package testmods.foreign;

import net.minecraft.world.level.levelgen.NoiseChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ByePregen DFC test probe (-Dsleep.test.byepregenDfc): stand-in for ByePregen's DensityNoiseChunkMixin binding
 * pre-compiled ColumnTemplates on NoiseChunk.<init>.
 */
@Mixin(NoiseChunk.class)
public abstract class ForeignDensityNoiseChunkMixin {
    @Inject(method = "<init>", at = @At("TAIL"))
    private void sleep$testDfcBind(CallbackInfo ci) {}
}
