package tickcam;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Util;

public class TickCamScreen extends Screen {
    private static final int[] FPS = {30, 60, 90, 120, 144, 165, 200, 240};

    public TickCamScreen() { super(Text.literal("TickCam")); }

    @Override
    protected void init() {
        int x = width / 2 - 120, y = height / 2 - 68;
        addDrawableChild(new FlatWidget(x, y, 240,
                () -> Recorder.isRecording() ? "\u25A0  STOP AND SAVE" : "\u25CF  START RECORDING", () -> "F9",
                null, v -> { Recorder.toggle(client); close(); }, 0xFFE5484D));
        addDrawableChild(new FlatWidget(x, y + 27, 240, () -> "Video FPS", () -> "" + Recorder.fps,
                () -> index() / (FPS.length - 1.0),
                v -> { if (!Recorder.isRecording()) Recorder.fps = FPS[(int) Math.round(v * (FPS.length - 1))]; }, 0xFF5B8CFF));
        addDrawableChild(new FlatWidget(x, y + 53, 240, () -> "Camera smoothing", () -> LookFilter.smoothing + "%",
                () -> LookFilter.smoothing / 100.0, v -> LookFilter.smoothing = (int) Math.round(v * 100), 0xFF5B8CFF));
        addDrawableChild(new FlatWidget(x, y + 79, 240, () -> "Match my sensitivity", () -> LookFilter.match + "%",
                () -> LookFilter.match / 100.0, v -> LookFilter.match = (int) Math.round(v * 100), 0xFF5B8CFF));
        addDrawableChild(new FlatWidget(x, y + 105, 240, () -> "Watch recordings", () -> "\u25B6", null,
                v -> { if (!Recorder.isRecording()) client.setScreen(new PlayerScreen()); }, 0xFF6FCF7C));
        addDrawableChild(new FlatWidget(x, y + 131, 240, () -> "Open videos folder", () -> "\u203A", null,
                v -> Util.getOperatingSystem().open(Recorder.folder()), 0xFF8A8F98));
    }

    private static int index() {
        for (int i = 0; i < FPS.length; i++) if (FPS[i] == Recorder.fps) return i;
        return 1;
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        int x = width / 2 - 130, y = height / 2 - 104;
        context.fill(x, y, x + 260, y + 208, 0xF0111319);
        context.fill(x, y, x + 260, y + 2, 0xFFE5484D);
        context.drawTextWithShadow(textRenderer, "TickCam", x + 12, y + 14, 0xFFFFFFFF);
        int s = (int) Recorder.seconds();
        String status = Recorder.isRecording() ? String.format("\u25CF REC %02d:%02d", s / 60, s % 60) : "Ready";
        context.drawTextWithShadow(textRenderer, status, x + 248 - textRenderer.getWidth(status), y + 14,
                Recorder.isRecording() ? 0xFFE5484D : 0xFF6FCF7C);
        String credit = "made by Craffy";
        context.drawTextWithShadow(textRenderer, credit, x + 254 - textRenderer.getWidth(credit), y + 195, 0xFF8A8F98);
        super.render(context, mouseX, mouseY, delta);
    }

    @Override
    public void removed() { LookFilter.save(); }

    @Override
    public boolean shouldPause() { return false; }
}
