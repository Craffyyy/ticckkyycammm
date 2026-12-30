package tickcam;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.sound.SoundInstance;
import net.minecraft.client.sound.TickableSoundInstance;
import net.minecraft.sound.SoundCategory;
import net.minecraft.util.Identifier;

/** Logs every game sound with its GAME time, then mixes them at normal speed. */
public final class Audio {
    private static final int RATE = 48000;
    private static final List<Event> events = new ArrayList<>();

    private static final Map<Identifier, byte[]> files = new HashMap<>();

    record Key(double time, float left, float right, float pitch) { }

    static final class Event {
        SoundInstance sound;
        byte[] ogg;
        Identifier id;
        boolean loop;
        double end = -1;
        final List<Key> keys = new ArrayList<>();
    }

    static void clear() { events.clear(); files.clear(); }

    static List<Event> take() {
        List<Event> copy = new ArrayList<>(events);
        events.clear();
        return copy;
    }

    public static void played(SoundInstance sound) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (!Recorder.isRecording() || client.isPaused() || client.currentScreen instanceof TickCamScreen
                || sound.getSound() == null) return;
        Event e = new Event();
        e.sound = sound;
        e.id = sound.getSound().getLocation();
        e.loop = sound.isRepeatable();
        e.ogg = files.get(e.id);
        if (e.ogg == null) {
            try (InputStream in = client.getResourceManager().getResource(e.id).orElseThrow().getInputStream()) {
                files.put(e.id, e.ogg = in.readAllBytes()); // read now so resource pack sounds are kept
            } catch (IOException | NoSuchElementException ex) {
                return;
            }
        }
        e.keys.add(key(client, sound, Recorder.seconds()));
        events.add(e);
    }

    public static void stopped(SoundInstance sound) {
        for (Event e : events) if (e.sound == sound && e.end < 0) e.end = Recorder.seconds();
    }

    // Looping and changing sounds (elytra, minecart) keep their volume over time.
    static void update(MinecraftClient client, double now) {
        for (Event e : events) {
            if (e.end >= 0 || !(e.loop || e.sound instanceof TickableSoundInstance)) continue;
            if (e.sound instanceof TickableSoundInstance t && t.isDone()) { e.end = now; continue; }
            Key k = key(client, e.sound, now), last = e.keys.get(e.keys.size() - 1);
            if (Math.abs(k.left - last.left) + Math.abs(k.right - last.right) + Math.abs(k.pitch - last.pitch) > 0.02f) e.keys.add(k);
        }
    }

    private static Key key(MinecraftClient client, SoundInstance s, double time) {
        SoundCategory category = s.getCategory();
        double volume = client.options.getSoundVolumeOption(category).getValue();
        if (category != SoundCategory.MASTER) volume *= client.options.getSoundVolumeOption(SoundCategory.MASTER).getValue();
        float raw = s.getVolume();
        double gain = Math.min(1, raw) * volume, pan = 0;
        if (!s.isRelative() && s.getAttenuationType() != SoundInstance.AttenuationType.NONE && client.player != null) {
            double dx = s.getX() - client.player.getX(), dy = s.getY() - client.player.getEyeY(), dz = s.getZ() - client.player.getZ();
            double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
            gain *= Math.max(0, 1 - distance / (Math.max(raw, 1) * s.getSound().getAttenuation()));
            double yaw = Math.toRadians(client.player.getYaw());
            if (distance > 0.5) pan = (-dx * Math.cos(yaw) - dz * Math.sin(yaw)) / distance * 0.7;
        }
        float pitch = Math.max(0.5f, Math.min(2f, s.getPitch()));
        return new Key(time, (float) (gain * Math.min(1, 1 - pan)), (float) (gain * Math.min(1, 1 + pan)), pitch);
    }

    private static float[] decode(Event e) throws IOException, InterruptedException {
        Path in = Files.createTempFile("tickcam", ".ogg"), out = Files.createTempFile("tickcam", ".raw");
        Files.write(in, e.ogg);
        Recorder.run(List.of(Recorder.ffmpeg(), "-y", "-i", in.toString(), "-f", "f32le", "-ac", "1", "-ar", "" + RATE, out.toString()));
        FloatBuffer data = ByteBuffer.wrap(Files.readAllBytes(out)).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
        float[] samples = new float[data.remaining()];
        data.get(samples);
        Files.delete(in);
        Files.delete(out);
        return samples;
    }

    static void mix(List<Event> list, double length, Path wav) throws IOException, InterruptedException {
        int frames = Math.max(1, (int) (length * RATE));
        float[] mix = new float[frames * 2];
        Map<Identifier, float[]> cache = new HashMap<>();
        for (Event e : list) {
            float[] data = cache.get(e.id);
            if (data == null) cache.put(e.id, data = decode(e));
            if (data.length == 0) continue;
            int from = (int) (e.keys.get(0).time * RATE);
            int to = e.end < 0 ? frames : Math.min(frames, (int) (e.end * RATE));
            double position = 0;
            int k = 0;
            for (int i = from; i < to; i++) {
                while (k + 1 < e.keys.size() && e.keys.get(k + 1).time * RATE <= i) k++;
                if (position >= data.length) {
                    if (!e.loop) break;
                    position %= data.length;
                }
                Key key = e.keys.get(k);
                float v = data[(int) position];
                mix[i * 2] += v * key.left;
                mix[i * 2 + 1] += v * key.right;
                position += key.pitch;
            }
        }
        ByteBuffer out = ByteBuffer.allocate(44 + mix.length * 2).order(ByteOrder.LITTLE_ENDIAN);
        out.put("RIFF".getBytes()).putInt(36 + mix.length * 2).put("WAVEfmt ".getBytes()).putInt(16)
                .putShort((short) 1).putShort((short) 2).putInt(RATE).putInt(RATE * 4)
                .putShort((short) 4).putShort((short) 16).put("data".getBytes()).putInt(mix.length * 2);
        for (float v : mix) out.putShort((short) (Math.max(-1, Math.min(1, v)) * 32767));
        Files.write(wav, out.array());
    }
}
