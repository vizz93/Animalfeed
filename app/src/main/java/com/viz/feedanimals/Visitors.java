package com.viz.feedanimals;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Decides who comes to eat: the right animal for each food, or a family face.
 * Family photos are stored privately inside the app (never uploaded anywhere).
 */
final class Visitors {

    static final int MAX_FACES = 20;
    static final int MODE_ANIMALS = 0, MODE_FAMILY = 1, MODE_BOTH = 2;

    static final class Visitor {
        String key;     // used to avoid the same visitor twice in a row
        String emoji;   // animal emoji, or null for a face
        Bitmap face;    // round family photo, or null for an animal
    }

    /* ------------------------------------------------------ who likes what */

    private static final Map<String, String[]> LIKES = new HashMap<>();

    private static void likes(String foods, String animals) {
        String[] a = split(animals);
        for (String f : split(foods)) LIKES.put(f, a);
    }

    static {
        // fruits
        likes("🍎 🍏 🍐", "🐴 🐷 🐵 🐻 🦄 🐘 🐮 🐰");
        likes("🍌", "🐵 🐘 🐨 🐹");
        likes("🍉 🍈", "🐷 🐘 🐵 🐔 🐢");
        likes("🍇", "🦊 🐵 🐻 🐭");
        likes("🍓 🫐 🍒", "🐻 🐵 🐭 🐹 🐸 🐔");
        likes("🍊 🍋", "🐵 🐷 🐘 🐴");
        likes("🍑 🥭 🍍 🥥 🥝", "🐵 🐘 🐷 🐨 🐻");
        // vegetables
        likes("🥕", "🐰 🐴 🐹 🦄 🐮");
        likes("🥬 🥦 🫛 🥒", "🐰 🐮 🐹 🐨 🐼 🐔 🐸");
        likes("🌽", "🐔 🐷 🐮 🐴 🐹");
        likes("🥔 🍠", "🐷 🐭 🐮 🐴");
        likes("🍅 🍆 🫑 🧅 🧄 🍄", "🐷 🐭 🐵 🐰 🐔");
        likes("🥜", "🐘 🐹 🐭 🐵 🐔");
        likes("🥑", "🐵 🐻 🐨 🐼");
        // meat
        likes("🍖 🍗 🥩", "🦁 🐯 🐶 🦊 🐻 🐱");
        likes("🦴", "🐶 🦁 🐯 🦊");
        likes("🐟", "🐱 🐧 🐻 🐯 🐸");
        likes("🥚", "🦊 🐶 🐸 🐱 🐯");
        likes("🧀", "🐭 🐹 🐱 🐶");
        // treats
        likes("🍯", "🐻 🐼 🐨 🐵");
        likes("🥛", "🐱 🐶 🐼 🐧 🐮");
        likes("🍦 🍰 🧁 🍭 🍬", "🦄 🐼 🐨 🐵 🐷 🐧 🐰 🐸");
        likes("🍪 🍩 🥨", "🐶 🐵 🐻 🐷 🐱 🦁 🐯 🐮");
    }

    private static String[] split(String s) {
        return s.trim().split("\\s+");
    }

    /** Who came recently (newest last), shared by the home screen and the lock screen. */
    private static final ArrayList<String> history = new ArrayList<>();

    /** Choose the option that has not come for the longest time (random among ties). */
    private static synchronized String leastRecent(String[] options, Random rnd) {
        int best = Integer.MAX_VALUE;
        ArrayList<String> ties = new ArrayList<>();
        for (String o : options) {
            int seen = history.lastIndexOf(o); // -1 = not seen lately: best
            if (seen < best) { best = seen; ties.clear(); }
            if (seen == best) ties.add(o);
        }
        String pick = ties.get(rnd.nextInt(ties.size()));
        history.add(pick);
        while (history.size() > 60) history.remove(0);
        return pick;
    }

    /** Pick who comes for this food. */
    static Visitor pick(Context c, String food, String lastKey, Random rnd) {
        SharedPreferences prefs = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
        int mode = prefs.getInt("visitors", MODE_BOTH);
        List<Bitmap> faces = faces(c);

        boolean useFace = !faces.isEmpty()
                && (mode == MODE_FAMILY || (mode == MODE_BOTH && rnd.nextBoolean()));
        Visitor v = new Visitor();
        if (useFace) {
            String[] keys = new String[faces.size()];
            for (int i = 0; i < keys.length; i++) keys[i] = "face" + i;
            v.key = leastRecent(keys, rnd);  // every face comes once before any repeats
            v.face = faces.get(Integer.parseInt(v.key.substring(4)));
            return v;
        }

        String[] options = LIKES.get(food);
        if (options == null || options.length == 0) {
            options = new String[OverlayService.ANIMALS.length];
            for (int i = 0; i < options.length; i++) options[i] = OverlayService.ANIMALS[i][0];
        }
        String e = leastRecent(options, rnd);
        v.key = e;
        v.emoji = e;
        return v;
    }

    /* ------------------------------------------------------ family photos */

    private static List<Bitmap> cached = new ArrayList<>();
    private static int cachedVersion = -1;

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "faces");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    static File[] files(Context c) {
        File[] f = dir(c).listFiles((d, name) -> name.endsWith(".png"));
        if (f == null) return new File[0];
        Arrays.sort(f);
        return f;
    }

    static int count(Context c) {
        return files(c).length;
    }

    private static void changed(Context c) {
        SharedPreferences p = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
        p.edit().putInt("facesVersion", p.getInt("facesVersion", 0) + 1).apply();
    }

    /** All round family photos, loaded once and reloaded only when they change. */
    static synchronized List<Bitmap> faces(Context c) {
        int v = c.getSharedPreferences("settings", Context.MODE_PRIVATE).getInt("facesVersion", 0);
        if (v != cachedVersion) {
            List<Bitmap> list = new ArrayList<>();
            for (File f : files(c)) {
                Bitmap b = android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath());
                if (b != null) list.add(b);
            }
            cached = list;
            cachedVersion = v;
        }
        return cached;
    }

    static synchronized void clear(Context c) {
        for (File f : files(c)) f.delete();
        changed(c);
    }

    /** Turns a photo into a round sticker with a white border. Returns false if it failed. */
    static synchronized boolean add(Context c, Uri uri) {
        if (count(c) >= MAX_FACES) return false;
        try {
            final int target = 512;
            ImageDecoder.Source src = ImageDecoder.createSource(c.getContentResolver(), uri);
            Bitmap photo = ImageDecoder.decodeBitmap(src, (decoder, info, s) -> {
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                int min = Math.min(info.getSize().getWidth(), info.getSize().getHeight());
                int sample = 1;
                while (min / (sample * 2) >= target) sample *= 2;
                decoder.setTargetSampleSize(sample);
            });

            Bitmap out;
            if (hasTransparency(photo)) {
                // already a cut-out sticker (PNG with a see-through background): keep its shape
                out = Bitmap.createBitmap(target, target, Bitmap.Config.ARGB_8888);
                Canvas sc = new Canvas(out);
                float fit = (float) target / Math.max(photo.getWidth(), photo.getHeight());
                float dw = photo.getWidth() * fit, dh = photo.getHeight() * fit;
                sc.drawBitmap(photo, null, new android.graphics.RectF((target - dw) / 2f, (target - dh) / 2f,
                        (target + dw) / 2f, (target + dh) / 2f), new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG));
                save(c, out);
                return true;
            }

            // square crop: centred, a little higher on tall photos where faces usually are
            int w = photo.getWidth(), h = photo.getHeight(), side = Math.min(w, h);
            int left = (w - side) / 2;
            int top = h > w ? (int) ((h - side) * 0.25f) : 0;

            out = Bitmap.createBitmap(target, target, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(out);
            float border = target * 0.035f;
            float r = target / 2f;

            Paint white = new Paint(Paint.ANTI_ALIAS_FLAG);
            white.setColor(Color.WHITE);
            cv.drawCircle(r, r, r, white);

            BitmapShader shader = new BitmapShader(photo, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            Matrix m = new Matrix();
            float scale = (target - 2 * border) / side;
            m.setScale(scale, scale);
            m.postTranslate(-left * scale + border, -top * scale + border);
            shader.setLocalMatrix(m);
            Paint pic = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            pic.setShader(shader);
            cv.drawCircle(r, r, r - border, pic);

            save(c, out);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static void save(Context c, Bitmap out) throws java.io.IOException {
        File f = new File(dir(c), "face_" + System.currentTimeMillis() + "_" + (int) (Math.random() * 1000) + ".png");
        try (FileOutputStream os = new FileOutputStream(f)) {
            out.compress(Bitmap.CompressFormat.PNG, 100, os);
        }
        changed(c);
    }

    /** True if the picture has see-through pixels (checks the corners and edges). */
    private static boolean hasTransparency(Bitmap b) {
        if (!b.hasAlpha()) return false;
        int w = b.getWidth(), h = b.getHeight();
        int[][] pts = {{0, 0}, {w - 1, 0}, {0, h - 1}, {w - 1, h - 1}, {w / 2, 0}, {0, h / 2}, {w - 1, h / 2}, {w / 2, h - 1}};
        for (int[] p : pts) if (android.graphics.Color.alpha(b.getPixel(p[0], p[1])) < 20) return true;
        return false;
    }

    private Visitors() {
    }
}
