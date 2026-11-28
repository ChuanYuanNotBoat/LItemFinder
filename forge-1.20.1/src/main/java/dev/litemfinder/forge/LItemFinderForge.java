package dev.litemfinder.forge;

import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;

@Mod(LItemFinderForge.ID)
public final class LItemFinderForge {
    public static final String ID = "litemfinder";

    public LItemFinderForge() {
        DistExecutor.safeRunWhenOn(Dist.CLIENT, () -> ForgeClient::register);
    }
}
