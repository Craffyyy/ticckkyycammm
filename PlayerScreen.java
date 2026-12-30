package tickcam;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.SourceDataLine;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

/** Plays saved recordings in game: FFmpeg decodes, we draw the frames and play the sound. */
public class PlayerScreen extends Screen {
    private static final int W = 640, H = 360, RATE = 30;
    private static final Identifier ID = Identifier.of("tickcam", "player");
    private final List<Path> videos = new ArrayList<>();
    private NativeImageBackedTexture texture;
    private int index;
    private double duration, offset;
    private long startNanos, lastSeek;
    private boolean playing, seeking;
    private volatile int generation;
    private volatile byte[] latest;
    private Process video, audio;

    public PlayerScreen() { super(Text.literal("TickCam player")); }

    @Override
    protected void init() {
        if (texture == null) {
            texture = new NativeImageBackedTexture(() -> "tickcam player", W, H, true);
            client.getTextureManager().registerTexture(ID, texture);
            try (Stream<Path> files = Files.list(Recorder.folder())) {
                files.filter(p -> p.toString().endsWith(".mp4") && !p.toString().endsWith(".video.mp4"))
                        .sorted(Comparator.reverseOrder()).forEach(videos::add);
            } catch (IOException ignored) { }
            select(0);
        }
        int x = width / 2 - 150, y = height - 56;
        addDrawableChild(new FlatWidget(x, y, 300, () -> time(position()), () -> time(duration),
                () -> duration == 0 ? 0 : position() / duration, v -> {
                    stop();
                    offset = v * duration;
                    playing = false;
                    seeking = true;
                }, 0xFFE5484D));
        button(x, "Older", () -> select(index + 1));
        button(x + 76, "Play / Pause", this::toggle);
        button(x + 152, "Newer", () -> select(index - 1));
        button(x + 228, "Back", () -> client.setScreen(new TickCamScreen()));
    }

    private void button(int x, String label, Runnable action) {
        addDrawableChild(new FlatWidget(x, height - 30, 72, () -> label, () -> "", null, v -> action.run(), 0xFF5B8CFF));
    }

    private static String time(double seconds) {
        return String.format("%02d:%02d", (int) seconds / 60, (int) seconds % 60);
    }

    private double position() {
        return playing ? Math.min(duration, offset + (System.nanoTime() - startNanos) / 1e9) : offset;
    }

    private void select(int i) {
        if (videos.isEmpty()) return;
        stop();
        index = Math.max(0, Math.min(videos.size() - 1, i));
        offset = 0;
        playing = false;
        duration = 0;
        try {
            Process p = new ProcessBuilder(Recorder.ffmpeg(), "-i", videos.get(index).toString())
                    .redirectErrorStream(true).start();
            Matcher m = Pattern.compile("Duration: (\\d+):(\\d+):([\\d.]+)")
                    .matcher(new String(p.getInputStream().readAllBytes()));
            if (m.find()) duration = Integer.parseInt(m.group(1)) * 3600 + Integer.parseInt(m.group(2)) * 60
                    + Double.parseDouble(m.group(3));
        } catch (IOException ignored) { }
        start(false);
    }

    private void toggle() {
        boolean wasPlaying = playing;
        offset = position();
        stop();
        playing = !wasPlaying;
        if (playing && offset >= duration - 0.1) offset = 0;
        if (playing) start(true);
        else start(false);
    }

    private void start(boolean run) {
        if (videos.isEmpty()) return;
        String file = videos.get(index).toString();
        String at = Double.toString(offset);
        int g = ++generation;
        startNanos = System.nanoTime();
        long begin = startNanos;

        try {
            Process videoProcess = new ProcessBuilder(Recorder.ffmpeg(), "-v", "quiet", "-ss", at, "-i", file,
                    "-an", "-vf", "fps=" + RATE + ",scale=640:360:force_original_aspect_ratio=decrease,pad=640:360:-1:-1",
                    "-f", "rawvideo", "-pix_fmt", "rgba", "-").start();
            video = videoProcess;
            InputStream frames = videoProcess.getInputStream();
            thread(() -> {
                try (InputStream frameStream = frames) {
                    for (int n = 0; g == generation; n++) {
                        byte[] frame = frameStream.readNBytes(W * H * 4);
                        if (frame.length < W * H * 4) break;
                        long wait = begin + n * 1_000_000_000L / RATE - System.nanoTime();
                        if (wait > 0) Thread.sleep(wait / 1_000_000);
                        if (g != generation) break;
                        latest = frame;
                        // When paused/seeking, decode just one frame and close FFmpeg immediately.
                        if (!run) break;
                    }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } catch (IOException ignored) {
                    // The stream can close normally when FFmpeg reaches the end of the recording.
                } finally {
                    if (videoProcess.isAlive()) videoProcess.destroy();
                }
            });

            if (!run) return;

            Process audioProcess = new ProcessBuilder(Recorder.ffmpeg(), "-v", "quiet", "-ss", at, "-i", file,
                    "-vn", "-f", "s16le", "-ar", "48000", "-ac", "2", "-").start();
            audio = audioProcess;
            thread(() -> {
                AudioFormat format = new AudioFormat(48000, 16, 2, true, false);
                try (InputStream sound = audioProcess.getInputStream();
                     SourceDataLine line = AudioSystem.getSourceDataLine(format)) {
                    line.open(format, 19200);
                    line.start();
                    byte[] buffer = new byte[4096];
                    int n;
                    while (g == generation && (n = sound.read(buffer)) > 0) {
                        int aligned = n - n % 4;
                        if (aligned > 0) line.write(buffer, 0, aligned);
                    }
                    if (g == generation) line.drain();
                } catch (Exception ignored) {
                    // Audio playback is optional; video playback should keep working without an audio device.
                } finally {
                    if (audioProcess.isAlive()) audioProcess.destroy();
                }
            });
        } catch (IOException ignored) {
            if (video != null) video.destroyForcibly();
            if (audio != null) audio.destroyForcibly();
            video = null;
            audio = null;
            playing = false;
        }
    }

    private static void thread(Runnable task) {
        Thread t = new Thread(task, "tickcam-player");
        t.setDaemon(true);
        t.start();
    }

    private void stop() {
        generation++;
        latest = null;
        if (video != null) video.destroy();
        if (audio != null) audio.destroy();
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        if (seeking && System.currentTimeMillis() - lastSeek > 200) {
            seeking = false;
            lastSeek = System.currentTimeMillis();
            start(false);
        }
        if (playing && position() >= duration) {
            playing = false;
            offset = duration;
        }
        byte[] f = latest;
        if (f != null) {
            latest = null;
            NativeImage image = texture.getImage();
            for (int i = 0; i < W * H; i++) {
                image.setColorArgb(i % W, i / W, 0xFF000000 | (f[i * 4] & 255) << 16
                        | (f[i * 4 + 1] & 255) << 8 | (f[i * 4 + 2] & 255));
            }
            texture.upload();
        }
        int pw = Math.min(width - 40, (height - 88) * 16 / 9), ph = pw * 9 / 16;
        context.drawTexture(RenderPipelines.GUI_TEXTURED, ID, (width - pw) / 2, 24, 0f, 0f, pw, ph, W, H, W, H);
        String title = videos.isEmpty() ? "No recordings yet" : videos.get(index).getFileName().toString();
        context.drawCenteredTextWithShadow(textRenderer, title, width / 2, 9, 0xFFFFFFFF);
        super.render(context, mouseX, mouseY, delta);
    }

    @Override
    public void removed() {
        stop();
        if (texture != null) client.getTextureManager().destroyTexture(ID);
        texture = null;
    }

    @Override
    public boolean shouldPause() { return false; }
}
