package tickcam;

import java.io.IOException;
import java.nio.file.Files;
import net.minecraft.client.MinecraftClient;

/** Changes ONLY mouse look while recording. Movement, jumping and animations stay vanilla. */
public final class LookFilter {
    public static int smoothing = 25; // percent
    public static int match = 100; // percent
    private static double alpha = 1;
    private static double pendingX, pendingY;

    static void frame(double ticksPassed) {
        alpha = smoothing == 0 ? 1 : 1 - Math.exp(-(ticksPassed / 20.0) / (smoothing * 0.0014)); // 25% = 0.035 s of video
    }

    static void reset() {
        pendingX = 0;
        pendingY = 0;
    }

    private static boolean applies(Object entity) {
        MinecraftClient client = MinecraftClient.getInstance();
        return Recorder.isRecording() && client.world != null && entity == client.player && client.currentScreen == null;
    }

    // 100% match turns 4x less at tickrate 5 so the video looks natural; 0% is your normal sensitivity.
    private static double scale() {
        double rate = Math.min(1.0, MinecraftClient.getInstance().world.getTickManager().getTickRate() / 20.0);
        return 1 - match / 100.0 * (1 - rate);
    }

    static void save() {
        try {
            Files.writeString(Recorder.folder().resolve("sliders.txt"), smoothing + " " + match + " " + Recorder.fps);
        } catch (IOException ignored) { }
    }

    static void load() {
        try {
            String[] p = Files.readString(Recorder.folder().resolve("sliders.txt")).trim().split(" ");
            smoothing = Math.max(0, Math.min(100, Integer.parseInt(p[0])));
            match = Math.max(0, Math.min(100, Integer.parseInt(p[1])));
            Recorder.fps = Math.max(30, Math.min(240, Integer.parseInt(p[2])));
        } catch (IOException | RuntimeException ignored) { } // no saved settings yet
    }

    public static double x(Object entity, double delta) {
        if (!applies(entity)) return delta;
        pendingX += delta * scale();
        double out = pendingX * alpha;
        pendingX -= out;
        return out;
    }

    public static double y(Object entity, double delta) {
        if (!applies(entity)) return delta;
        pendingY += delta * scale();
        double out = pendingY * alpha;
        pendingY -= out;
        return out;
    }
}
