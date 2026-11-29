package testmods.foreign;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/**
 * Issue #19 test probe (-Dsleep.test.densityFields): stand-in for mods such as Bons and Furious (byte) and
 * FastChunkGen (int) adding cache fields to the DensityFunctions$Ap2 record.
 */
@Mixin(targets = "net.minecraft.world.level.levelgen.DensityFunctions$Ap2")
public abstract class ForeignDensityFieldMixin {
    @Unique private byte sleep$testByte;
    @Unique private int sleep$testInt;
}
