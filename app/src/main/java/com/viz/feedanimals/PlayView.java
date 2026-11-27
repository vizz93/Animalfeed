package com.viz.feedanimals;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;

/** The same game drawn inside one full-screen view, used on the lock screen. */
class PlayView extends View {

    interface Host {
        void onTouched();
        void requestUnlock();
    }

    private static final int ENTER = 0, IDLE = 1, EAT = 2, HAPPY = 3, LEAVE = 4;
    private static final float[] BITES = {0.2f, 0.6f, 1.0f};
    private static final String[] FLOWERS = {"🌼", "🌷", "🌻", "🌸", "🌼"};

    private final Host host;
    private final Sfx sfx;
    private final SharedPreferences prefs;
    private final Random rnd = new Random();
    private final float dp;
    private int W = 1, H = 1;
    private float BS = 100, AS = 300;
    private float now = 0f;
    private long lastNanos = 0;

    private static class Treat {
        String food;
        float x, y, vx, vy, born, phase;
        boolean drag;
    }

    private static class Animal {
        Visitors.Visitor kind;
        int state = ENTER, bites;
        float t, hx, hy, ox, oy, x, y, fx, fy, sx = 1f, sy = 1f, tilt;
        String foodCh;
        float foodFromX, foodFromY, foodX, foodY, foodScale = 1f;
    }

    private static class Part {
        String ch;
        float x, y, vx, vy, g, life, max, rot, vr, size;
    }

    private Treat treat;              // the one treat on screen (null while the next one is coming)
    private String lastFood;
    private float nextTreatAt = 0.3f;
    private final ArrayList<Animal> animals = new ArrayList<>();
    private final ArrayList<Part> parts = new ArrayList<>();
    private String lastAnimal;
    private float scrim = 0f;

    private final Paint sky = new Paint(), grass = new Paint();
    private final float[] cloudX = new float[3];

    // parent unlock: hold the lock icon for 1.5 seconds
    private boolean lockHeld = false;
    private float lockHoldStart;
    private String hint;
    private float hintUntil;

    private final Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final LinkedHashMap<String, Bitmap> cache = new LinkedHashMap<String, Bitmap>(32, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Bitmap> e) {
            return size() > 30;
        }
    };

    PlayView(Context c, Host host, Sfx sfx) {
        super(c);
        this.host = host;
        this.sfx = sfx;
        prefs = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
        dp = getResources().getDisplayMetrics().density;
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(4 * dp);
        ringPaint.setColor(Color.WHITE);
        hintPaint.setColor(Color.WHITE);
        hintPaint.setTextAlign(Paint.Align.CENTER);
        hintPaint.setTextSize(17 * dp);
        hintPaint.setShadowLayer(4 * dp, 0, 1 * dp, Color.argb(160, 0, 0, 0));
    }

    void showHint(String text) {
        hint = text;
        hintUntil = now + 2f;
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        W = Math.max(1, w);
        H = Math.max(1, h);
        float m = Math.min(W, H);
        BS = clamp(m * 0.15f, 52 * dp, 100 * dp);
        AS = clamp(m * 0.36f, 110 * dp, 230 * dp);
        sky.setShader(new LinearGradient(0, 0, 0, H * 0.62f,
                Color.rgb(124, 200, 255), Color.rgb(191, 230, 255), Shader.TileMode.CLAMP));
        grass.setShader(new LinearGradient(0, H * 0.62f, 0, H,
                Color.rgb(166, 220, 124), Color.rgb(124, 195, 90), Shader.TileMode.CLAMP));
        for (int i = 0; i < cloudX.length; i++) cloudX[i] = rnd.nextFloat() * W;
        if (treat != null) {
            treat.x = clamp(treat.x, BS / 2f, W - BS / 2f);
            treat.y = clamp(treat.y, BS / 2f, H - BS / 2f);
        }
    }

    private float lockX() { return W - 44 * dp; }
    private float lockY() { return 52 * dp; }

    /* ------------------------------------------------------------------ touch */

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        host.onTouched();
        int act = e.getActionMasked();
        float x = e.getX(), y = e.getY();
        if (act == MotionEvent.ACTION_DOWN) {
            if (Math.hypot(x - lockX(), y - lockY()) < 34 * dp) {
                lockHeld = true;
                lockHoldStart = now;
                return true;
            }
            if (treat != null && !treat.drag
                    && (Math.hypot(treat.x - x, treat.y - y) < BS * 0.9f
                    || Math.hypot(treat.x - x, treat.y - (y - BS * 0.3f)) < BS * 0.9f)) {
                treat.drag = true;
                treat.x = x;
                treat.y = y - BS * 0.3f;
                if (busyAnimal() == null) spawnAnimal(treat.x, treat.y, treat.food);
            }
            return true;
        }
        if (act == MotionEvent.ACTION_MOVE) {
            if (treat != null && treat.drag) {
                treat.x = clamp(x, 0, W);
                treat.y = clamp(y - BS * 0.3f, 0, H);
            }
            if (lockHeld && Math.hypot(x - lockX(), y - lockY()) > 50 * dp) lockHeld = false;
            return true;
        }
        if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
            if (lockHeld && now - lockHoldStart < 1.5f) showHint("Hold the lock to unlock");
            lockHeld = false;
            if (treat != null && treat.drag) {
                treat.drag = false;
                Animal a = activeAnimal();
                if (act == MotionEvent.ACTION_UP && a != null
                        && Math.hypot(treat.x - a.x, treat.y - a.y) < AS * 0.95f) {
                    feed(a);
                } else {
                    double ang = rnd.nextDouble() * Math.PI * 2;
                    treat.vx = (float) Math.cos(ang) * 25 * dp;
                    treat.vy = (float) Math.sin(ang) * 25 * dp;
                    treat.x = clamp(treat.x, BS / 2f, W - BS / 2f);
                    treat.y = clamp(treat.y, BS / 2f, H - BS / 2f);
                    if (a != null) leave(a);
                }
            }
        }
        return true;
    }

    /* ------------------------------------------------------------------ game */

    private void spawnTreat() {
        String food;
        do {
            food = OverlayService.FOODS[rnd.nextInt(OverlayService.FOODS.length)];
        } while (food.equals(lastFood));
        lastFood = food;
        Treat t = new Treat();
        t.food = food;
        t.x = rand(BS, W - BS);
        t.y = rand(H * 0.2f, H * 0.8f);
        double ang = rnd.nextDouble() * Math.PI * 2;
        float sp = rand(18, 40) * dp;
        t.vx = (float) Math.cos(ang) * sp;
        t.vy = (float) Math.sin(ang) * sp;
        t.born = now;
        t.phase = rand(0, 6.28f);
        treat = t;
    }

    private Animal activeAnimal() {
        for (Animal a : animals) if (a.state == ENTER || a.state == IDLE) return a;
        return null;
    }

    private Animal busyAnimal() {
        for (Animal a : animals) if (a.state != LEAVE) return a;
        return null;
    }

    private void spawnAnimal(float fx, float fy, String food) {
        Visitors.Visitor kind = Visitors.pick(getContext(), food, lastAnimal, rnd);
        lastAnimal = kind.key;
        float[] d = {fx, W - fx, fy, H - fy};
        int nearest = 0;
        for (int i = 1; i < 4; i++) if (d[i] < d[nearest]) nearest = i;
        int side;
        do {
            side = rnd.nextInt(4);
        } while (side == nearest);
        Animal a = new Animal();
        a.kind = kind;
        float m = AS * 0.62f;
        switch (side) {
            case 0: a.hx = m; a.hy = rand(H * 0.3f, H * 0.72f); a.ox = -AS; a.oy = a.hy; break;
            case 1: a.hx = W - m; a.hy = rand(H * 0.3f, H * 0.72f); a.ox = W + AS; a.oy = a.hy; break;
            case 2: a.hy = m + 24 * dp; a.hx = rand(W * 0.25f, W * 0.75f); a.oy = -AS; a.ox = a.hx; break;
            default: a.hy = H - m - 24 * dp; a.hx = rand(W * 0.25f, W * 0.75f); a.oy = H + AS; a.ox = a.hx; break;
        }
        a.x = a.ox;
        a.y = a.oy;
        animals.add(a);
    }

    private void leave(Animal a) {
        a.state = LEAVE;
        a.t = 0;
        a.fx = a.x;
        a.fy = a.y;
    }

    private void feed(Animal a) {
        a.foodCh = treat.food;
        a.foodFromX = treat.x;
        a.foodFromY = treat.y;
        a.foodX = treat.x;
        a.foodY = treat.y;
        a.foodScale = 1f;
        a.state = EAT;
        a.t = 0;
        a.bites = 0;
        treat = null;
        nextTreatAt = now + 0.9f;
    }

    private void crunch() {
        if (prefs.getBoolean("sound", true)) sfx.play(sfx.crunch());
    }

    private void update(float dt) {
        if (treat == null && now >= nextTreatAt && animals.isEmpty()) spawnTreat();
        if (treat != null && !treat.drag) {
            Treat t = treat;
            float r = BS / 2f + 4 * dp;
            t.x += t.vx * dt;
            t.y += t.vy * dt;
            if (t.x < r) { t.x = r; t.vx = Math.abs(t.vx); }
            if (t.x > W - r) { t.x = W - r; t.vx = -Math.abs(t.vx); }
            if (t.y < r) { t.y = r; t.vy = Math.abs(t.vy); }
            if (t.y > H - r) { t.y = H - r; t.vy = -Math.abs(t.vy); }
        }

        boolean holding = treat != null && treat.drag;
        for (int i = animals.size() - 1; i >= 0; i--) {
            Animal a = animals.get(i);
            a.t += dt;
            a.sx = 1f;
            a.sy = 1f;
            switch (a.state) {
                case ENTER: {
                    float p = Math.min(1f, a.t / 0.65f), e = easeOutBack(p);
                    a.x = lerp(a.ox, a.hx, e);
                    a.y = lerp(a.oy, a.hy, e);
                    a.tilt = (float) Math.sin(a.t * 25) * (1 - p) * 14;
                    if (p >= 1f) { a.state = IDLE; a.t = 0; }
                    break;
                }
                case IDLE: {
                    a.x = a.hx;
                    a.y = a.hy + (float) Math.sin(now * 3.2f) * AS * 0.03f;
                    boolean near = holding && Math.hypot(treat.x - a.x, treat.y - a.y) < AS * 1.7f;
                    if (near) {
                        float s = 1.12f + (float) Math.sin(now * 14) * 0.04f;
                        a.sx = s;
                        a.sy = s;
                        a.tilt = (float) Math.sin(now * 10) * 9;
                    } else {
                        a.tilt = (float) Math.sin(now * 1.6f) * 4;
                    }
                    if (!holding) leave(a);
                    break;
                }
                case EAT: {
                    a.x = a.hx;
                    a.y = a.hy;
                    float mx = a.x, my = a.y + AS * 0.2f;
                    float eatLen = sfx.longCustom() ? Math.max(1.35f, sfx.customLen + 0.25f) : 1.35f;
                    float k = eatLen / 1.35f;
                    float p = Math.min(1f, a.t / 0.18f);
                    a.foodX = lerp(a.foodFromX, mx, p);
                    a.foodY = lerp(a.foodFromY, my, p);
                    if (a.bites < BITES.length && a.t >= BITES[a.bites] * k) {
                        a.bites++;
                        a.foodScale = 1f - (float) a.bites / BITES.length;
                        if (!sfx.longCustom() || a.bites == 1) crunch();
                        burst(mx, my, new String[]{a.foodCh}, 7, AS * 0.09f,
                                260 * dp, -380 * dp, -150 * dp, 1100 * dp, 0.7f);
                    }
                    for (float bt : BITES) {
                        float u = (a.t - bt * k) / 0.3f;
                        if (u >= 0 && u <= 1) {
                            float sq = (float) Math.sin(u * Math.PI);
                            a.sy = 1 - 0.2f * sq;
                            a.sx = 1 + 0.13f * sq;
                        }
                    }
                    a.tilt = (float) Math.sin(a.t * 9) * 5;
                    if (a.t >= eatLen) {
                        a.foodCh = null;
                        burst(a.x, a.y - AS * 0.3f, OverlayService.HEARTS, 8, AS * 0.17f,
                                110 * dp, -280 * dp, -150 * dp, -30 * dp, 1.5f);
                        a.state = HAPPY;
                        a.t = 0;
                    }
                    break;
                }
                case HAPPY: {
                    a.x = a.hx;
                    a.y = a.hy - (float) Math.abs(Math.sin(a.t * Math.PI * 2.6)) * AS * 0.16f;
                    a.tilt = (float) Math.sin(a.t * 12) * 10;
                    if (a.t > 1.3f) leave(a);
                    break;
                }
                default: {
                    float p = Math.min(1f, a.t / 0.6f), e = easeInBack(p);
                    a.x = lerp(a.fx, a.ox, e);
                    a.y = lerp(a.fy, a.oy, e);
                    a.tilt = (float) Math.sin(a.t * 20) * 8;
                    if (p >= 1f) animals.remove(i);
                    break;
                }
            }
        }

        for (int i = parts.size() - 1; i >= 0; i--) {
            Part p = parts.get(i);
            p.vy += p.g * dt;
            p.x += p.vx * dt;
            p.y += p.vy * dt;
            p.rot += p.vr * dt;
            p.life -= dt;
            if (p.life <= 0) parts.remove(i);
        }

        boolean playing = holding || !animals.isEmpty();
        scrim += ((playing ? 1f : 0f) - scrim) * Math.min(1f, dt * 8f);

        for (int i = 0; i < cloudX.length; i++) {
            cloudX[i] += (12 + i * 6) * dp * dt;
            if (cloudX[i] > W + AS) cloudX[i] = -AS;
        }
    }

    private void burst(float x, float y, String[] chars, int n, float size,
                       float vx, float vy0, float vy1, float g, float life) {
        for (int i = 0; i < n; i++) {
            Part p = new Part();
            p.ch = chars[rnd.nextInt(chars.length)];
            p.x = x;
            p.y = y;
            p.vx = rand(-vx, vx);
            p.vy = rand(vy0, vy1);
            p.g = g;
            p.life = life;
            p.max = life;
            p.rot = rand(-30, 30);
            p.vr = rand(-300, 300);
            p.size = size;
            parts.add(p);
        }
    }

    /* ------------------------------------------------------------------ draw */

    @Override
    protected void onDraw(Canvas c) {
        long t = System.nanoTime();
        float dt = lastNanos == 0 ? 0.016f : Math.min(0.05f, (t - lastNanos) / 1e9f);
        lastNanos = t;
        now += dt;
        update(dt);

        // sunny scene
        c.drawRect(0, 0, W, H * 0.62f + 1, sky);
        c.drawRect(0, H * 0.62f, W, H, grass);
        drawEmoji(c, "☀️", AS * 0.45f, 24 * dp + AS * 0.22f, 40 * dp + AS * 0.22f, 1f, 255);
        for (int i = 0; i < cloudX.length; i++) {
            drawEmoji(c, "☁️", AS * 0.5f, cloudX[i], H * (0.10f + i * 0.12f), 1f, 230);
        }
        for (int i = 0; i < FLOWERS.length; i++) {
            drawEmoji(c, FLOWERS[i], BS * 0.45f, W * (0.08f + i * 0.21f), H - 34 * dp - (i % 2) * 22 * dp, 1f, 255);
        }

        // dark background while an animal is visiting
        if (scrim > 0.01f) c.drawColor(Color.argb(Math.round(204 * scrim), 10, 12, 28));

        for (Animal a : animals) {
            c.save();
            c.translate(a.x, a.y);
            c.rotate(a.tilt, 0, AS * 0.3f);
            c.scale(a.sx, a.sy, 0, AS * 0.3f);
            drawVisitor(c, a.kind);
            c.restore();
            if (a.foodCh != null && a.foodScale > 0.01f) {
                float wob = 0.9f + 0.1f * (float) Math.sin(a.t * 30);
                drawEmoji(c, a.foodCh, AS * 0.36f, a.foodX, a.foodY, a.foodScale * wob, 255);
            }
        }

        if (treat != null) {
            float s = treat.drag ? 1.3f : easeOutBack(Math.min(1f, (now - treat.born) / 0.45f));
            float rot = treat.drag ? (float) Math.sin(now * 20) * 7f : (float) Math.sin(now * 1.3f + treat.phase) * 5f;
            c.save();
            c.translate(treat.x, treat.y);
            c.rotate(rot);
            drawEmoji(c, treat.food, BS * 0.85f, 0, 0, s, 255);
            c.restore();
        }

        for (Part p : parts) {
            c.save();
            c.translate(p.x, p.y);
            c.rotate(p.rot);
            drawEmoji(c, p.ch, p.size, 0, 0, 1f, Math.round(255 * Math.min(1f, p.life / p.max * 1.6f)));
            c.restore();
        }

        // parent unlock button
        drawEmoji(c, "🔒", 26 * dp, lockX(), lockY(), 1f, 190);
        if (lockHeld) {
            float p = Math.min(1f, (now - lockHoldStart) / 1.5f);
            float r = 26 * dp;
            c.drawArc(lockX() - r, lockY() - r, lockX() + r, lockY() + r, -90, 360 * p, false, ringPaint);
            if (p >= 1f) {
                lockHeld = false;
                host.requestUnlock();
            }
        }
        if (hint != null && now < hintUntil) c.drawText(hint, W / 2f, H - 90 * dp, hintPaint);

        postInvalidateOnAnimation();
    }

    private final android.graphics.RectF faceRect = new android.graphics.RectF();

    /** An animal emoji, or a round family photo, centred at the current origin. */
    private void drawVisitor(Canvas c, Visitors.Visitor v) {
        if (v.face != null) {
            float r = AS * 0.47f;
            faceRect.set(-r, -r, r, r);
            bmpPaint.setAlpha(255);
            c.drawBitmap(v.face, null, faceRect, bmpPaint);
        } else {
            drawEmoji(c, v.emoji, AS, 0, 0, 1f, 255);
        }
    }

    private Bitmap emojiBitmap(String ch, int size) {
        String key = ch + "@" + size;
        Bitmap b = cache.get(key);
        if (b == null) {
            int dim = Math.round(size * 1.3f);
            b = Bitmap.createBitmap(dim, dim, Bitmap.Config.ARGB_8888);
            Canvas bc = new Canvas(b);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(size);
            Paint.FontMetrics fm = p.getFontMetrics();
            bc.drawText(ch, dim / 2f, dim / 2f - (fm.ascent + fm.descent) / 2f, p);
            cache.put(key, b);
        }
        return b;
    }

    private void drawEmoji(Canvas c, String ch, float size, float cx, float cy, float scale, int alpha) {
        if (scale <= 0.001f) return;
        Bitmap b = emojiBitmap(ch, Math.max(8, Math.round(size)));
        bmpPaint.setAlpha(alpha);
        c.save();
        c.translate(cx, cy);
        c.scale(scale, scale);
        c.drawBitmap(b, -b.getWidth() / 2f, -b.getHeight() / 2f, bmpPaint);
        c.restore();
        bmpPaint.setAlpha(255);
    }

    /* --------------------------------------------------------------- helpers */

    private float rand(float a, float b) {
        return a + rnd.nextFloat() * (b - a);
    }

    private static float clamp(float v, float a, float b) {
        return Math.max(a, Math.min(b, v));
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    private static float easeOutBack(float t) {
        float c = 1.70158f;
        return 1 + (c + 1) * (float) Math.pow(t - 1, 3) + c * (float) Math.pow(t - 1, 2);
    }

    private static float easeInBack(float t) {
        float c = 1.70158f;
        return (c + 1) * t * t * t - c * t * t;
    }
}
