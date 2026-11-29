package dev.lull.ui;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.client.settings.KeyConflictContext;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import org.lwjgl.glfw.GLFW;

/**
 * OptiFine-style zoom (physical client only, zero mixins): hold C (rebindable in Controls -> Sleepium) to zoom 4x
 * with smooth camera and mouse-wheel zoom level adjustment (1.5x to 16x).
 */
public final class Zoom {
    private Zoom() {}

    static final double DEFAULT_DIV = 4.0, MIN_DIV = 1.5, MAX_DIV = 16.0;
    public static boolean enabled = true;
    public static boolean smoothCamera = true;
    public static boolean smoothTransition = true;

    public static final KeyMapping KEY = new KeyMapping("key.sleepium.zoom", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_C, "key.categories.sleepium");

    private static double divisor = DEFAULT_DIV;
    private static double factor = 1.0;
    private static long lastNs;
    private static boolean holding, cameraTaken, savedSmooth;
    private static boolean testHold = Boolean.getBoolean("sleep.test.zoom");

    static void register(IEventBus gameBus) {
        FMLJavaModLoadingContext.get().getModEventBus().addListener(EventPriority.NORMAL, false, RegisterKeyMappingsEvent.class, e -> e.register(KEY));
        gameBus.addListener(EventPriority.LOW, false, ViewportEvent.ComputeFov.class, Zoom::onFov);
        gameBus.addListener(EventPriority.NORMAL, false, InputEvent.MouseScrollingEvent.class, Zoom::onScroll);
    }

    static String keyName() {
        return KEY.getTranslatedKeyMessage().getString();
    }

    static void tick() {
        Hud.load();
        Minecraft mc = Minecraft.getInstance();
        boolean active = enabled && mc.player != null && mc.screen == null && (KEY.isDown() || testHold);
        if (active && !holding) {
            divisor = DEFAULT_DIV;
        }
        holding = active;
        if (active && smoothCamera) {
            if (!cameraTaken) {
                savedSmooth = mc.options.smoothCamera;
                cameraTaken = true;
            }
            mc.options.smoothCamera = true;
        } else if (cameraTaken) {
            mc.options.smoothCamera = savedSmooth;
            cameraTaken = false;
        }
    }

    private static void onFov(ViewportEvent.ComputeFov e) {
        if (!e.usedConfiguredFov()) return;
        Hud.load();
        Minecraft mc = Minecraft.getInstance();
        boolean active = enabled && mc.player != null && mc.screen == null && (KEY.isDown() || testHold);
        if (!active && holding) tick();   // release camera immediately if a screen opened mid-frame
        double target = active ? 1.0 / divisor : 1.0;
        long now = System.nanoTime();
        double dt = lastNs == 0 ? 0.016 : Math.min(0.1, (now - lastNs) / 1e9);
        lastNs = now;
        if (smoothTransition) {
            factor += (target - factor) * (1.0 - Math.exp(-dt * 18.0));
            if (Math.abs(target - factor) < 1e-4) factor = target;
        } else {
            factor = target;
        }
        if (factor < 0.9999) e.setFOV(e.getFOV() * factor);
    }

    private static void onScroll(InputEvent.MouseScrollingEvent e) {
        if (!enabled || !holding) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.screen != null) return;
        double delta = e.getScrollDelta();
        if (delta == 0) return;
        divisor = Math.max(MIN_DIV, Math.min(MAX_DIV, divisor * (delta > 0 ? 1.25 : 0.8)));
        e.setCanceled(true);
    }

    /** dev probe helper */
    static double currentFactor() {
        return factor;
    }

    static void setTestHold(boolean on) {
        testHold = on;
        tick();
    }
}
