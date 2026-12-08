package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.gsm.features.general.ClientTweaks;
import net.minecraft.core.Holder;
import net.minecraft.world.clock.ClockManager;
import net.minecraft.world.clock.WorldClock;
import net.minecraft.world.timeline.Timeline;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Timeline.class)
abstract class TimeChangerMixin {
    @Shadow
    @Final
    private Holder<WorldClock> clock;

    @ModifyReturnValue(method = "getCurrentTicks(Lnet/minecraft/world/clock/ClockManager;)J", at = @At("RETURN"))
    private long gsm$overrideTime(long original, ClockManager manager) {
        return ClientTweaks.overrideTicks(clock, original);
    }
}
