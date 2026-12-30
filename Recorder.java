package tickcam;

import static org.lwjgl.opengl.GL32C.*;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.WritableByteChannel;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.client.texture.GlTexture;
import net.minecraft.text.Text;

/** Frames are read back with PBOs (no waiting on the GPU) and encoded off the game thread. */
public final class Recorder {
    public static long ticks;
    public static int fps = 60;
    private static Session active;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    private static Boolean nvenc;

    private static boolean useGpu() throws IOException, InterruptedException {
        if (nvenc == null) nvenc = run(List.of(ffmpeg(), "-y", "-f", "lavfi", "-i", "color=s=640x360",
                "-frames:v", "1", "-c:v", "h264_nvenc", "-f", "null", "-")) == 0;
        return nvenc;
    }

    static void warmUp() {
        IO.execute(() -> {
            try { useGpu(); } catch (IOException | InterruptedException ignored) { }
        });
    }

    public static boolean isRecording() { return active != null; }
    static double seconds() { return active == null ? 0 : active.gameTicks / 20.0; }

    public static Path folder() {
        Path dir = FabricLoader.getInstance().getGameDir().resolve("tickcam");
        try { Files.createDirectories(dir); } catch (IOException ignored) { }
        return dir;
    }

    static String ffmpeg() {
        Path local = folder().resolve("ffmpeg.exe");
        return Files.exists(local) ? local.toString() : "ffmpeg";
    }

    static int run(List<String> command) throws IOException, InterruptedException {
        ProcessBuilder b = new ProcessBuilder(command).redirectErrorStream(true);
        b.redirectOutput(folder().resolve("ffmpeg.log").toFile());
        return b.start().waitFor();
    }

    public static void toggle(MinecraftClient client) {
        if (active != null) {
            stop();
        } else if (client.world != null) {
            ClickableWidget.playClickSound(client.getSoundManager());
            Audio.clear();
            LookFilter.reset();
            active = new Session(fps, LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")));
        }
    }

    private static void stop() {
        Session s = active;
        if (s == null) return;
        s.drain(true);
        active = null;
        s.release();
        List<Audio.Event> sounds = Audio.take();
        double length = s.written / (double) s.fps;
        IO.execute(() -> s.finish(sounds, length));
    }

    public static void shutdown() {
        stop();
        IO.shutdown();
        try { IO.awaitTermination(120, TimeUnit.SECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private static void say(String message) {
        MinecraftClient client = MinecraftClient.getInstance();
        client.execute(() -> {
            if (client.player != null) client.player.sendMessage(Text.literal(message), false);
        });
    }

    public static void onFrame(MinecraftClient client) {
        Session s = active;
        if (s == null) return;
        if (client.world == null || s.error != null) { stop(); return; }
        s.drain(false);
        if (client.isPaused() || client.currentScreen instanceof TickCamScreen) {
            s.lastTime = -1;
            LookFilter.reset();
            return;
        }
        if (client.currentScreen != null) LookFilter.reset();
        double now = ticks + client.getRenderTickCounter().getTickProgress(false);
        if (s.lastTime >= 0) {
            double passed = Math.max(0, now - s.lastTime);
            s.gameTicks += passed;
            LookFilter.frame(passed);
        }
        s.lastTime = now;
        Audio.update(client, seconds());
        long due = (long) (s.gameTicks * s.fps / 20.0) + 1;
        int copies = (int) Math.min(due - s.frames, s.fps);
        if (copies <= 0) return;
        s.frames = due;
        s.capture(client.getFramebuffer(), copies);
    }

    private static final class Session {
        final int fps;
        final String name;
        final int[] pbo = new int[3], copies = new int[3];
        final long[] fence = new long[3];
        final BlockingQueue<ByteBuffer> free = new ArrayBlockingQueue<>(12);
        int fbo, tail, count, width, height, owed;
        double lastTime = -1, gameTicks;
        long frames, written;
        volatile String error;
        String encoder;
        Process process;
        WritableByteChannel pipe;

        Session(int fps, String name) { this.fps = fps; this.name = name; }

        void capture(Framebuffer target, int n) {
            if (width == 0) start(target.textureWidth, target.textureHeight);
            if (target.textureWidth != width || target.textureHeight != height) { error = "Window size changed"; return; }
            if (count == 3) { owed += n; return; } // behind: repeat a later frame instead of stalling the game
            int i = (tail + count) % 3;
            int oldFbo = glGetInteger(GL_READ_FRAMEBUFFER_BINDING);
            int oldPbo = glGetInteger(GL_PIXEL_PACK_BUFFER_BINDING);
            glBindFramebuffer(GL_READ_FRAMEBUFFER, fbo);
            glFramebufferTexture2D(GL_READ_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D,
                    ((GlTexture) target.getColorAttachment()).getGlId(), 0);
            glBindBuffer(GL_PIXEL_PACK_BUFFER, pbo[i]);
            glPixelStorei(GL_PACK_ROW_LENGTH, 0);
            glPixelStorei(GL_PACK_SKIP_ROWS, 0);
            glPixelStorei(GL_PACK_SKIP_PIXELS, 0);
            glReadPixels(0, 0, width, height, GL_BGRA, GL_UNSIGNED_BYTE, 0L);
            fence[i] = glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
            glBindBuffer(GL_PIXEL_PACK_BUFFER, oldPbo);
            glBindFramebuffer(GL_READ_FRAMEBUFFER, oldFbo);
            copies[i] = n;
            count++;
        }

        void start(int w, int h) {
            width = w;
            height = h;
            fbo = glGenFramebuffers();
            int oldPbo = glGetInteger(GL_PIXEL_PACK_BUFFER_BINDING);
            for (int i = 0; i < 3; i++) {
                pbo[i] = glGenBuffers();
                glBindBuffer(GL_PIXEL_PACK_BUFFER, pbo[i]);
                glBufferData(GL_PIXEL_PACK_BUFFER, w * h * 4L, GL_STREAM_READ);
            }
            glBindBuffer(GL_PIXEL_PACK_BUFFER, oldPbo);
            for (int i = 0; i < 12; i++) free.add(ByteBuffer.allocateDirect(w * h * 4));
            IO.execute(this::open);
        }

        void drain(boolean wait) {
            while (count > 0) {
                int i = tail;
                int state = glClientWaitSync(fence[i], GL_SYNC_FLUSH_COMMANDS_BIT,
                        wait ? 1_000_000_000L : 0L);
                if (state == GL_TIMEOUT_EXPIRED) {
                    if (wait) error = "GPU timed out while reading a frame";
                    return;
                }
                if (state == GL_WAIT_FAILED) {
                    error = "GPU failed while reading a frame";
                    glDeleteSync(fence[i]);
                    fence[i] = 0;
                    tail = (tail + 1) % 3;
                    count--;
                    continue;
                }

                glDeleteSync(fence[i]);
                fence[i] = 0;
                ByteBuffer buffer = free.poll();
                if (buffer == null) {
                    owed += copies[i];
                } else {
                    int oldPbo = glGetInteger(GL_PIXEL_PACK_BUFFER_BINDING);
                    boolean queued = false;
                    try {
                        glBindBuffer(GL_PIXEL_PACK_BUFFER, pbo[i]);
                        ByteBuffer mapped = glMapBufferRange(GL_PIXEL_PACK_BUFFER, 0,
                                width * height * 4L, GL_MAP_READ_BIT);
                        if (mapped == null) {
                            error = "Could not map a GPU frame for reading";
                        } else {
                            buffer.clear();
                            buffer.put(mapped);
                            if (glUnmapBuffer(GL_PIXEL_PACK_BUFFER)) {
                                buffer.flip();
                                int n = copies[i] + owed;
                                owed = 0;
                                written += n;
                                IO.execute(() -> write(buffer, n));
                                queued = true;
                            } else {
                                error = "GPU frame data became invalid";
                            }
                        }
                    } finally {
                        glBindBuffer(GL_PIXEL_PACK_BUFFER, oldPbo);
                        if (!queued) free.offer(buffer);
                    }
                }
                tail = (tail + 1) % 3;
                count--;
            }
        }

        void release() {
            if (width == 0) return;
            for (int i = 0; i < fence.length; i++) {
                if (fence[i] != 0L) {
                    glDeleteSync(fence[i]);
                    fence[i] = 0L;
                }
            }
            for (int id : pbo) glDeleteBuffers(id);
            glDeleteFramebuffers(fbo);
        }

        void open() {
            try {
                boolean gpu = useGpu();
                encoder = gpu ? "GPU (NVENC)" : "CPU";
                List<String> c = new ArrayList<>(List.of(ffmpeg(), "-y", "-f", "rawvideo", "-pix_fmt", "bgra",
                        "-s", width + "x" + height, "-r", "" + fps, "-i", "-",
                        "-vf", "vflip,crop=trunc(iw/2)*2:trunc(ih/2)*2"));
                c.addAll(gpu ? List.of("-c:v", "h264_nvenc", "-preset", "p4", "-cq", "19", "-b:v", "0")
                        : List.of("-c:v", "libx264", "-preset", "ultrafast", "-crf", "18", "-pix_fmt", "yuv420p"));
                c.add(folder().resolve(name + ".video.mp4").toString());
                ProcessBuilder b = new ProcessBuilder(c).redirectErrorStream(true);
                b.redirectOutput(folder().resolve("ffmpeg.log").toFile());
                process = b.start();
                pipe = Channels.newChannel(process.getOutputStream());
            } catch (IOException e) {
                error = "FFmpeg not found";
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        void write(ByteBuffer buffer, int n) {
            try {
                for (int i = 0; pipe != null && i < n; i++) {
                    buffer.rewind();
                    while (buffer.hasRemaining()) pipe.write(buffer);
                }
            } catch (IOException e) {
                error = "FFmpeg stopped, check tickcam/ffmpeg.log";
            } finally {
                free.add(buffer);
            }
        }

        void finish(List<Audio.Event> sounds, double length) {
            try {
                if (process == null) { say("TickCam: " + (error != null ? error : "nothing recorded")); return; }
                pipe.close();
                if (process.waitFor() != 0) { say("TickCam: export failed, check tickcam/ffmpeg.log"); return; }
                say("TickCam: adding sound...");
                Path video = folder().resolve(name + ".video.mp4");
                Path wav = folder().resolve(name + ".wav");
                Path out = folder().resolve(name + ".mp4");
                Audio.mix(sounds, length, wav);
                if (run(List.of(ffmpeg(), "-y", "-i", video.toString(), "-i", wav.toString(), "-c:v", "copy",
                        "-c:a", "aac", "-b:a", "192k", out.toString())) == 0) {
                    Files.delete(video);
                    Files.delete(wav);
                    say("TickCam: saved " + out.getFileName() + " using " + encoder + ", " + sounds.size() + " sounds");
                } else {
                    say("TickCam: could not add sound, the silent video is kept");
                }
            } catch (IOException e) {
                say("TickCam: export error " + e.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
