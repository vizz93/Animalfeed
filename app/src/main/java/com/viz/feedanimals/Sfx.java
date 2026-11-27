package com.viz.feedanimals;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.MediaMetadataRetriever;
import android.media.AudioAttributes;
import android.media.SoundPool;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Random;

/** All sound effects are synthesised on the phone, so no audio files are needed. */
class Sfx {
    private static final int SR = 44100;
    private final SoundPool pool;
    private final Random rnd = new Random(7);
    final int pop, comeIn, goOut, happy;
    private final int[] crunches = new int[3];
    private int custom = 0;      // your own sound: app/src/main/res/raw/crunch.mp3
    float customLen = 0f;        // its length in seconds

    Sfx(Context c) {
        pool = new SoundPool.Builder()
                .setMaxStreams(6)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build())
                .build();
        pop = load(c, "pop", sweep(480, 1100, 0.09f, 0.6f, false));
        comeIn = load(c, "comein", sweep(330, 950, 0.35f, 0.45f, true));
        goOut = load(c, "goout", sweep(900, 300, 0.35f, 0.4f, true));
        for (int i = 0; i < crunches.length; i++) crunches[i] = load(c, "crunch" + i, buildCrunch(11 + i * 17));
        int raw = c.getResources().getIdentifier("crunch", "raw", c.getPackageName());
        if (raw != 0) {
            custom = pool.load(c, raw, 1);
            customLen = durationOf(c, raw);
        }
        happy = load(c, "happy", buildHappy());
    }

    /** A slightly different crunch each bite. */
    int crunch() {
        return custom != 0 ? custom : crunches[rnd.nextInt(crunches.length)];
    }

    /** True when your own sound is long enough to cover the whole meal by itself. */
    boolean longCustom() {
        return custom != 0 && customLen > 0.7f;
    }

    private static float durationOf(Context c, int raw) {
        try (AssetFileDescriptor fd = c.getResources().openRawResourceFd(raw)) {
            MediaMetadataRetriever m = new MediaMetadataRetriever();
            m.setDataSource(fd.getFileDescriptor(), fd.getStartOffset(), fd.getLength());
            String d = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            m.release();
            return d == null ? 0.5f : Integer.parseInt(d) / 1000f;
        } catch (Exception e) {
            return 0.5f;
        }
    }

    void play(int id) {
        if (id != 0) pool.play(id, 1f, 1f, 1, 0, 1f);
    }

    void release() {
        pool.release();
    }

    private float[] sweep(float f0, float f1, float dur, float vol, boolean triangle) {
        int n = (int) (SR * dur);
        float[] out = new float[n];
        double ph = 0;
        for (int i = 0; i < n; i++) {
            double t = (double) i / SR;
            double f = f0 * Math.pow(f1 / f0, t / dur);
            ph += 2 * Math.PI * f / SR;
            double s = triangle ? (2 / Math.PI) * Math.asin(Math.sin(ph)) : Math.sin(ph);
            out[i] = (float) (s * vol * env(t, dur));
        }
        return out;
    }

    private static double env(double t, double dur) {
        double a = 0.012;
        if (t < a) return t / a;
        double k = 1 - (t - a) / (dur - a);
        return k * k;
    }

    /**
     * A crunchy bite: hundreds of tiny random crackles (like biting a biscuit or apple)
     * on top of a soft, low "munch". No ringing filters, so it never sounds metallic.
     */
    private float[] buildCrunch(long seed) {
        Random r = new Random(seed);
        float dur = 0.26f;
        int n = (int) (SR * dur);
        float[] out = new float[n];

        // 1) crackle grains at random (Poisson) moments
        double t = 0;
        while (t < dur * 0.85) {
            double env = shape(t / dur);
            double rate = 180 + 260 * env;                 // grains per second
            t += -Math.log(1 - r.nextDouble()) / rate;
            int start = (int) (t * SR);
            double amp = (0.25 + 0.75 * r.nextDouble()) * env;
            int len = (int) ((0.0008 + r.nextDouble() * 0.004) * SR);
            double decay = 1.0 / (len * 0.35 + 1);
            for (int i = 0; i < len && start + i < n; i++) {
                out[start + i] += (float) ((r.nextDouble() * 2 - 1) * amp * Math.exp(-i * decay));
            }
        }
        // 2) soft noise bed and 3) low munch body
        double lp = 0, k = 1 - Math.exp(-2 * Math.PI * 350.0 / SR);
        for (int i = 0; i < n; i++) {
            double x = (double) i / n, ts = (double) i / SR;
            out[i] += (float) ((r.nextDouble() * 2 - 1) * 0.12 * shape(x));
            lp += k * ((r.nextDouble() * 2 - 1) - lp);
            double body = ts < 0.005 ? ts / 0.005 : Math.exp(-(ts - 0.005) * 18);
            out[i] += (float) (lp * 2.2 * body);
        }
        // 4) gentle tone shaping: cut rumble below ~200 Hz and harsh hiss above ~5.5 kHz
        double hpA = Math.exp(-2 * Math.PI * 200.0 / SR), hpY = 0, hpX = 0;
        double lpK = 1 - Math.exp(-2 * Math.PI * 5500.0 / SR), lpY = 0, peak = 1e-6;
        for (int i = 0; i < n; i++) {
            double x = out[i];
            hpY = hpA * (hpY + x - hpX);
            hpX = x;
            lpY += lpK * (hpY - lpY);
            out[i] = (float) lpY;
            peak = Math.max(peak, Math.abs(lpY));
        }
        // 5) normalise
        float g = (float) (0.9 / peak);
        for (int i = 0; i < n; i++) out[i] *= g;
        return out;
    }

    private static double shape(double x) {
        if (x < 0.06) return x / 0.06;
        double d = Math.pow(Math.max(0, 1 - (x - 0.06) / 0.94), 1.5);
        return d * (0.8 + 0.2 * Math.sin(x * 40));
    }

    private float[] buildHappy() {
        float[] out = new float[(int) (SR * 0.5f)];
        float[] notes = {523, 659, 784, 1047};
        for (int i = 0; i < notes.length; i++) {
            mix(out, sweep(notes[i], notes[i] * 1.01f, 0.18f, 0.35f, true), i * 0.09f);
        }
        return out;
    }

    private static void mix(float[] dst, float[] src, float at) {
        int s = (int) (at * SR);
        for (int i = 0; i < src.length && s + i < dst.length; i++) dst[s + i] += src[i];
    }

    private int load(Context c, String name, float[] data) {
        File f = new File(c.getCacheDir(), name + ".wav");
        try (FileOutputStream os = new FileOutputStream(f)) {
            int n = data.length;
            byte[] buf = new byte[44 + n * 2];
            writeHeader(buf, n);
            for (int i = 0; i < n; i++) {
                float v = Math.max(-1f, Math.min(1f, data[i]));
                short s = (short) (v * 32000);
                buf[44 + 2 * i] = (byte) (s & 0xff);
                buf[45 + 2 * i] = (byte) ((s >> 8) & 0xff);
            }
            os.write(buf);
        } catch (Exception e) {
            return 0;
        }
        return pool.load(f.getAbsolutePath(), 1);
    }

    private static void writeHeader(byte[] b, int samples) {
        int dataLen = samples * 2;
        put(b, 0, "RIFF"); le32(b, 4, 36 + dataLen); put(b, 8, "WAVE");
        put(b, 12, "fmt "); le32(b, 16, 16); le16(b, 20, 1); le16(b, 22, 1);
        le32(b, 24, SR); le32(b, 28, SR * 2); le16(b, 32, 2); le16(b, 34, 16);
        put(b, 36, "data"); le32(b, 40, dataLen);
    }

    private static void put(byte[] b, int o, String s) {
        for (int i = 0; i < s.length(); i++) b[o + i] = (byte) s.charAt(i);
    }

    private static void le32(byte[] b, int o, int v) {
        b[o] = (byte) v; b[o + 1] = (byte) (v >> 8); b[o + 2] = (byte) (v >> 16); b[o + 3] = (byte) (v >> 24);
    }

    private static void le16(byte[] b, int o, int v) {
        b[o] = (byte) v; b[o + 1] = (byte) (v >> 8);
    }
}
