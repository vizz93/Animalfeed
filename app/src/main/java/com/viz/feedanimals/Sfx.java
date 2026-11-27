package com.viz.feedanimals;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.SoundPool;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Random;

/** All sound effects are synthesised on the phone, so no audio files are needed. */
class Sfx {
    private static final int SR = 22050;
    private final SoundPool pool;
    private final Random rnd = new Random(7);
    final int pop, comeIn, goOut, chomp, happy;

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
        chomp = load(c, "chomp", buildChomp());
        happy = load(c, "happy", buildHappy());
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

    private float[] buildChomp() {
        float[] out = new float[(int) (SR * 0.24f)];
        addCrunch(out, 0f, 0.9f, 1300);
        addCrunch(out, 0.06f, 0.5f, 1700);
        mix(out, sweep(170, 70, 0.12f, 0.6f, false), 0f);
        return out;
    }

    /** Band-passed noise burst = a crunchy bite. */
    private void addCrunch(float[] out, float at, float vol, double fc) {
        double w0 = 2 * Math.PI * fc / SR, q = 0.9;
        double alpha = Math.sin(w0) / (2 * q), cs = Math.cos(w0);
        double a0 = 1 + alpha;
        double b0 = alpha / a0, b2 = -alpha / a0, a1 = -2 * cs / a0, a2 = (1 - alpha) / a0;
        double x1 = 0, x2 = 0, y1 = 0, y2 = 0;
        int start = (int) (at * SR), n = (int) (0.11 * SR);
        for (int i = 0; i < n && start + i < out.length; i++) {
            double x = rnd.nextDouble() * 2 - 1;
            double y = b0 * x + b2 * x2 - a1 * y1 - a2 * y2;
            x2 = x1; x1 = x; y2 = y1; y1 = y;
            double t = (double) i / SR;
            double e = t < 0.004 ? t / 0.004 : Math.exp(-(t - 0.004) * 38);
            out[start + i] += (float) (y * vol * e * 2.2);
        }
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
