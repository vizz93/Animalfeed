package com.viz.feedanimals;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;

/**
 * Keeps food bubbles floating over the home screen and other apps.
 * Each bubble is its own small window, so taps elsewhere still reach the phone.
 * While an animal is on screen, a full-screen drawing layer shows the animal,
 * the food being dragged, crumbs and hearts.
 */
public class OverlayService extends Service implements Choreographer.FrameCallback {

    static volatile boolean running = false;
    static final String ACTION_STOP = "com.viz.feedanimals.STOP";
    private static final String CHANNEL = "treats";

    static final String[] FOODS = {
            // fruits
            "🍎", "🍏", "🍐", "🍊", "🍋", "🍌", "🍉", "🍇", "🍓", "🫐", "🍈", "🍒", "🍑", "🥭", "🍍", "🥥", "🥝",
            // vegetables
            "🍅", "🍆", "🥑", "🥦", "🥬", "🥒", "🫑", "🌽", "🥕", "🥔", "🍠", "🧅", "🧄", "🫛", "🥜", "🍄",
            // meat
            "🍖", "🍗", "🥩", "🐟", "🦴", "🥚", "🧀",
            // treats
            "🍪", "🍩", "🧁", "🍰", "🍦", "🍭", "🍬", "🥛", "🍯", "🥨"};
    static final String[][] ANIMALS = {
            {"🐶", "Woof woof!"}, {"🐱", "Meow!"}, {"🐰", "Hello bunny!"}, {"🐻", "Grrr!"},
            {"🐼", "Hello panda!"}, {"🐨", "Hello koala!"}, {"🐯", "Roar!"}, {"🦁", "Roar!"},
            {"🐮", "Moo!"}, {"🐷", "Oink oink!"}, {"🐸", "Ribbit!"}, {"🐵", "Ooh ooh aah aah!"},
            {"🐔", "Cluck cluck!"}, {"🐧", "Hello penguin!"}, {"🐹", "Squeak!"}, {"🦊", "Hello fox!"},
            {"🐴", "Neigh!"}, {"🦄", "Hello unicorn!"}, {"🐭", "Squeak squeak!"}, {"🐘", "Hello elephant!"}};
    static final String[] HEARTS = {"❤️", "💖", "⭐", "✨", "💛", "💕"};

    private static final int ENTER = 0, IDLE = 1, EAT = 2, HAPPY = 3, LEAVE = 4;
    private static final float[] BITES = {0.2f, 0.6f, 1.0f};
    private static final int WANTED_BUBBLES = 1; // one treat at a time

    private WindowManager wm;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Random rnd = new Random();
    private SharedPreferences prefs;
    private Sfx sfx;

    private int W, H;
    private float BS, AS, dp;
    private float now = 0f, lastSpawn = -10f;
    private long lastNanos = 0;
    private boolean alive = false;

    private final ArrayList<Bubble> bubbles = new ArrayList<>();
    private final ArrayList<Animal> animals = new ArrayList<>();
    private final ArrayList<Part> parts = new ArrayList<>();
    private Bubble dragging = null;
    private boolean dragFromLayer = false;
    private boolean paused = false; // true while the lock-screen play screen is showing
    private boolean receiverOn = false;

    /** When the screen turns off, get the lock-screen play screen ready for the next wake-up. */
    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (!Intent.ACTION_SCREEN_OFF.equals(i.getAction())) return;
            if (prefs == null || !prefs.getBoolean("lock", true)) return;
            Intent play = new Intent(c, LockPlayActivity.class);
            play.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            try {
                startActivity(play);
            } catch (Exception ignored) {
            }
        }
    };
    private Layer layer;
    private boolean layerShown = false;
    private float scrim = 0f; // 0..1, darkens the background while playing
    private String lastAnimal = null;

    /* ------------------------------------------------------------------ data */

    private class Bubble {
        String food;
        float x, y, vx, vy, born, phase;
        boolean drag;
        int size;
        BubbleView view;
        WindowManager.LayoutParams lp;
    }

    private static class Animal {
        Visitors.Visitor kind;
        int state = ENTER, bites;
        float t, wait, hx, hy, ox, oy, x, y, fx, fy, sx = 1f, sy = 1f, tilt;
        String foodCh;
        float foodFromX, foodFromY, foodX, foodY, foodScale = 1f;
    }

    private static class Part {
        String ch;
        float x, y, vx, vy, g, life, max, rot, vr, size;
    }

    /* ------------------------------------------------------------ lifecycle */

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        startAsForeground();
        if (!Settings.canDrawOverlays(this)) {
            stopSelf();
            return;
        }
        wm = getSystemService(WindowManager.class);
        prefs = getSharedPreferences("settings", MODE_PRIVATE);
        dp = getResources().getDisplayMetrics().density;
        measure();
        sfx = new Sfx(this);
        layer = new Layer(this);
        alive = true;
        IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenReceiver, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(screenReceiver, f);
        receiverOn = true;
        Choreographer.getInstance().postFrameCallback(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        return alive ? START_STICKY : START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        alive = false;
        running = false;
        if (receiverOn) {
            try {
                unregisterReceiver(screenReceiver);
            } catch (Exception ignored) {
            }
            receiverOn = false;
        }
        Choreographer.getInstance().removeFrameCallback(this);
        handler.removeCallbacksAndMessages(null);
        if (wm != null) {
            for (Bubble b : bubbles) safeRemove(b.view);
            if (layerShown) safeRemove(layer);
        }
        layerShown = false;
        bubbles.clear();
        animals.clear();
        parts.clear();
        if (sfx != null) sfx.release();
        super.onDestroy();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (wm == null) return;
        measure();
        for (Bubble b : bubbles) {
            b.size = (int) (BS * 1.5f);
            b.lp.width = b.size;
            b.lp.height = b.size;
            b.x = clamp(b.x, BS / 2f, W - BS / 2f);
            b.y = clamp(b.y, BS / 2f, H - BS / 2f);
        }
    }

    private void startAsForeground() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Floating treats",
                NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, OverlayService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_paw)
                .setContentTitle("Treats are floating 🍪")
                .setContentText("Tap Stop to put them away")
                .setContentIntent(open)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, R.drawable.ic_paw), "Stop", stop).build())
                .build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(7, n);
        }
    }

    private void measure() {
        Rect r = wm.getCurrentWindowMetrics().getBounds();
        W = r.width();
        H = r.height();
        float m = Math.min(W, H);
        BS = clamp(m * 0.15f, 52 * dp, 100 * dp);   // bubble size
        AS = clamp(m * 0.36f, 110 * dp, 230 * dp);  // animal size
    }

    /* ------------------------------------------------------------- windows */

    private WindowManager.LayoutParams overlayParams(int w, int h, boolean touchable) {
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED;
        if (!touchable) flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(w, h,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.setFitInsetsTypes(0);
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        return lp;
    }

    private void safeRemove(View v) {
        try {
            wm.removeView(v);
        } catch (Exception ignored) {
        }
    }

    private void showLayer() {
        if (layerShown) return;
        try {
            wm.addView(layer, overlayParams(WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT, true));
            layerShown = true;
        } catch (Exception ignored) {
        }
    }

    private void hideLayer() {
        if (!layerShown) return;
        safeRemove(layer);
        layerShown = false;
    }

    /* ------------------------------------------------------------- bubbles */

    private void makeBubble() {
        HashSet<String> onScreen = new HashSet<>();
        for (Bubble o : bubbles) onScreen.add(o.food);
        String food;
        int guard = 0;
        do {
            food = FOODS[rnd.nextInt(FOODS.length)];
        } while (onScreen.contains(food) && ++guard < 50);

        final Bubble b = new Bubble();
        b.food = food;
        float x = W / 2f, y = H / 2f;
        for (int tries = 0; tries < 25; tries++) {
            x = rand(BS / 2f + 6 * dp, W - BS / 2f - 6 * dp);
            y = rand(BS / 2f + 6 * dp, H - BS / 2f - 6 * dp);
            boolean ok = true;
            for (Bubble o : bubbles) {
                if (Math.hypot(o.x - x, o.y - y) < BS * 1.4f) { ok = false; break; }
            }
            if (ok) break;
        }
        b.x = x;
        b.y = y;
        double ang = rnd.nextDouble() * Math.PI * 2;
        float sp = rand(18, 40) * dp;
        b.vx = (float) Math.cos(ang) * sp;
        b.vy = (float) Math.sin(ang) * sp;
        b.born = now;
        b.phase = rand(0, 6.28f);
        b.size = (int) (BS * 1.5f);
        b.view = new BubbleView(this, b);
        b.lp = overlayParams(b.size, b.size, true);
        placeBubble(b);
        b.view.setOnTouchListener((v, e) -> onBubbleTouch(b, e));
        try {
            wm.addView(b.view, b.lp);
            bubbles.add(b);
        } catch (Exception ignored) {
        }
    }

    private void placeBubble(Bubble b) {
        b.lp.x = Math.round(b.x - b.size / 2f);
        b.lp.y = Math.round(b.y - b.size / 2f);
    }

    /** Touches that land on a treat's own window (no animal on screen). */
    private boolean onBubbleTouch(Bubble b, MotionEvent e) {
        int act = e.getActionMasked();
        if (act == MotionEvent.ACTION_DOWN) {
            if (dragging != null) return false; // one food at a time
            beginDrag(b, e);
            return true;
        }
        if (dragging != b || dragFromLayer) return false;
        continueDrag(b, e, act);
        return true;
    }

    /** Touches on the dark layer while an animal is visiting: only the treat can be grabbed. */
    private boolean onLayerTouch(MotionEvent e) {
        int act = e.getActionMasked();
        if (act == MotionEvent.ACTION_DOWN) {
            if (dragging != null) return true;
            Bubble best = null;
            float bd = BS * 0.9f;
            for (Bubble b : bubbles) {
                float d = (float) Math.hypot(b.x - e.getRawX(), b.y - (e.getRawY() - BS * 0.3f));
                float d2 = (float) Math.hypot(b.x - e.getRawX(), b.y - e.getRawY());
                d = Math.min(d, d2);
                if (d < bd) { bd = d; best = b; }
            }
            if (best != null) {
                beginDrag(best, e);
                dragFromLayer = true;
            }
            return true; // taps on the dark area do nothing
        }
        if (dragging != null && dragFromLayer) continueDrag(dragging, e, act);
        return true;
    }

    private void beginDrag(Bubble b, MotionEvent e) {
        dragging = b;
        dragFromLayer = false;
        b.drag = true;
        b.x = e.getRawX();
        b.y = e.getRawY() - BS * 0.3f;
        b.view.invalidate();
        if (busyAnimal() == null) spawnAnimal(b.x, b.y, b.food);
        showLayer();
    }

    private void continueDrag(Bubble b, MotionEvent e, int act) {
        if (act == MotionEvent.ACTION_MOVE) {
            b.x = clamp(e.getRawX(), 0, W);
            b.y = clamp(e.getRawY() - BS * 0.3f, 0, H);
            return;
        }
        if (act != MotionEvent.ACTION_UP && act != MotionEvent.ACTION_CANCEL) return;
        dragging = null;
        dragFromLayer = false;
        b.drag = false;
        Animal a = activeAnimal();
        if (act == MotionEvent.ACTION_UP && a != null && Math.hypot(b.x - a.x, b.y - a.y) < AS * 0.95f) {
            feed(a, b);
            return;
        }
        // not fed: the treat floats again and the animal goes away until the treat is touched again
        double ang = rnd.nextDouble() * Math.PI * 2;
        b.vx = (float) Math.cos(ang) * 25 * dp;
        b.vy = (float) Math.sin(ang) * 25 * dp;
        b.x = clamp(b.x, BS / 2f, W - BS / 2f);
        b.y = clamp(b.y, BS / 2f, H - BS / 2f);
        b.view.invalidate();
        if (a != null) leave(a);
    }

    private void updateBubbles(float dt) {
        float r = BS / 2f + 4 * dp;
        for (Bubble b : bubbles) {
            if (b.drag) continue;
            b.x += b.vx * dt;
            b.y += b.vy * dt;
            if (b.x < r) { b.x = r; b.vx = Math.abs(b.vx); }
            if (b.x > W - r) { b.x = W - r; b.vx = -Math.abs(b.vx); }
            if (b.y < r) { b.y = r; b.vy = Math.abs(b.vy); }
            if (b.y > H - r) { b.y = H - r; b.vy = -Math.abs(b.vy); }
        }
        // gentle push apart so bubbles don't stack
        float min = BS * 1.15f;
        for (int i = 0; i < bubbles.size(); i++) {
            for (int j = i + 1; j < bubbles.size(); j++) {
                Bubble a = bubbles.get(i), c = bubbles.get(j);
                float dx = c.x - a.x, dy = c.y - a.y;
                float d = (float) Math.hypot(dx, dy);
                if (d > 0.01f && d < min) {
                    float f = (min - d) * 60f * dt, nx = dx / d, ny = dy / d;
                    if (!a.drag) { a.vx -= nx * f; a.vy -= ny * f; }
                    if (!c.drag) { c.vx += nx * f; c.vy += ny * f; }
                }
            }
        }
        // calm, steady float speed
        for (Bubble b : bubbles) {
            if (b.drag) continue;
            float sp = (float) Math.hypot(b.vx, b.vy);
            if (sp < 1f) {
                double a = rnd.nextDouble() * Math.PI * 2;
                b.vx = (float) Math.cos(a) * 20 * dp;
                b.vy = (float) Math.sin(a) * 20 * dp;
                sp = 20 * dp;
            }
            float target = clamp(sp, 16 * dp, 45 * dp);
            b.vx *= target / sp;
            b.vy *= target / sp;
        }
    }

    /* ------------------------------------------------------------- animals */

    private Animal activeAnimal() {
        for (Animal a : animals) if (a.state == ENTER || a.state == IDLE) return a;
        return null;
    }

    private Animal busyAnimal() {
        for (Animal a : animals) if (a.state != LEAVE) return a;
        return null;
    }

    private void spawnAnimal(float fx, float fy, String food) {
        Visitors.Visitor kind = Visitors.pick(this, food, lastAnimal, rnd);
        lastAnimal = kind.key;

        // random side, but never the edge right under the child's finger
        float[] d = {fx, W - fx, fy, H - fy};
        int nearest = 0;
        for (int i = 1; i < 4; i++) if (d[i] < d[nearest]) nearest = i;
        int side;
        do {
            side = rnd.nextInt(4);
        } while (side == nearest);

        final Animal a = new Animal();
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

    private void feed(Animal a, Bubble b) {
        bubbles.remove(b);
        final View v = b.view;
        handler.post(() -> safeRemove(v));
        a.foodCh = b.food;
        a.foodFromX = b.x;
        a.foodFromY = b.y;
        a.foodX = b.x;
        a.foodY = b.y;
        a.foodScale = 1f;
        a.state = EAT;
        a.t = 0;
        a.bites = 0;
        lastSpawn = now + 0.6f; // new food appears a moment later
    }

    private void updateAnimals(float dt) {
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
                    boolean near = dragging != null
                            && Math.hypot(dragging.x - a.x, dragging.y - a.y) < AS * 1.7f;
                    a.x = a.hx;
                    a.y = a.hy + (float) Math.sin(now * 3.2f) * AS * 0.03f;
                    if (near) {
                        float s = 1.12f + (float) Math.sin(now * 14) * 0.04f;
                        a.sx = s;
                        a.sy = s;
                        a.tilt = (float) Math.sin(now * 10) * 9;
                    } else {
                        a.tilt = (float) Math.sin(now * 1.6f) * 4;
                    }
                    if (dragging == null) leave(a);
                    break;
                }
                case EAT: {
                    a.x = a.hx;
                    a.y = a.hy;
                    float mx = a.x, my = a.y + AS * 0.2f;
                    // a long custom sound plays once and the animal keeps munching until it ends
                    float eatLen = sfx.longCustom() ? Math.max(1.35f, sfx.customLen + 0.25f) : 1.35f;
                    float k = eatLen / 1.35f;
                    float p = Math.min(1f, a.t / 0.18f);
                    a.foodX = lerp(a.foodFromX, mx, p);
                    a.foodY = lerp(a.foodFromY, my, p);
                    if (a.bites < BITES.length && a.t >= BITES[a.bites] * k) {
                        a.bites++;
                        a.foodScale = 1f - (float) a.bites / BITES.length;
                        if (!sfx.longCustom() || a.bites == 1) playSfx(sfx.crunch());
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
                        burst(a.x, a.y - AS * 0.3f, HEARTS, 8, AS * 0.17f,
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
                default: { // LEAVE
                    float p = Math.min(1f, a.t / 0.6f), e = easeInBack(p);
                    a.x = lerp(a.fx, a.ox, e);
                    a.y = lerp(a.fy, a.oy, e);
                    a.tilt = (float) Math.sin(a.t * 20) * 8;
                    if (p >= 1f) animals.remove(i);
                    break;
                }
            }
        }
        // a food is held but nobody is around to eat it: call a new animal
        if (dragging != null && busyAnimal() == null) spawnAnimal(dragging.x, dragging.y, dragging.food);
    }

    /* ----------------------------------------------------------- particles */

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

    private void updateParts(float dt) {
        for (int i = parts.size() - 1; i >= 0; i--) {
            Part p = parts.get(i);
            p.vy += p.g * dt;
            p.x += p.vx * dt;
            p.y += p.vy * dt;
            p.rot += p.vr * dt;
            p.life -= dt;
            if (p.life <= 0) parts.remove(i);
        }
    }

    /* ---------------------------------------------------------- main loop */

    @Override
    public void doFrame(long nanos) {
        if (!alive) return;
        float dt = lastNanos == 0 ? 0.016f : Math.min(0.05f, (nanos - lastNanos) / 1e9f);
        lastNanos = nanos;
        now += dt;

        // hide the floating treat while the lock-screen play screen is up
        setPaused(LockPlayActivity.visible);
        if (paused) {
            Choreographer.getInstance().postFrameCallback(this);
            return;
        }

        if (bubbles.size() < WANTED_BUBBLES && now - lastSpawn > 0.35f) {
            makeBubble();
            lastSpawn = now;
        }
        updateBubbles(dt);
        updateAnimals(dt);
        updateParts(dt);

        for (Bubble b : bubbles) {
            placeBubble(b);
            try {
                wm.updateViewLayout(b.view, b.lp);
            } catch (Exception ignored) {
            }
            b.view.invalidate();
        }
        boolean playing = dragging != null || !animals.isEmpty();
        float target = layerShown && playing ? 1f : 0f;
        scrim += (target - scrim) * Math.min(1f, dt * 8f);
        if (layerShown) {
            if (!playing && parts.isEmpty() && scrim < 0.02f) { scrim = 0f; hideLayer(); }
            else layer.invalidate();
        }
        Choreographer.getInstance().postFrameCallback(this);
    }

    private void setPaused(boolean p) {
        if (p == paused) return;
        paused = p;
        if (p) {
            if (dragging != null) {
                dragging.drag = false;
                dragging = null;
                dragFromLayer = false;
            }
            animals.clear();
            parts.clear();
            scrim = 0f;
            hideLayer();
            for (Bubble b : bubbles) safeRemove(b.view);
        } else {
            for (Bubble b : bubbles) {
                try {
                    wm.addView(b.view, b.lp);
                } catch (Exception ignored) {
                }
            }
        }
    }

    /* -------------------------------------------------------------- sound */

    private boolean soundOn() {
        return prefs.getBoolean("sound", true);
    }

    private void playSfx(int id) {
        if (sfx != null && soundOn()) sfx.play(id);
    }

    /* -------------------------------------------------------------- views */

    // Emojis are pre-drawn into bitmaps (no shadows), so they always show fully solid.
    private final Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final LinkedHashMap<String, Bitmap> emojiCache = new LinkedHashMap<String, Bitmap>(32, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Bitmap> e) {
            return size() > 24;
        }
    };

    private Bitmap emojiBitmap(String ch, int size) {
        String key = ch + "@" + size;
        Bitmap b = emojiCache.get(key);
        if (b == null) {
            int dim = Math.round(size * 1.3f);
            b = Bitmap.createBitmap(dim, dim, Bitmap.Config.ARGB_8888);
            Canvas bc = new Canvas(b);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(size);
            Paint.FontMetrics fm = p.getFontMetrics();
            bc.drawText(ch, dim / 2f, dim / 2f - (fm.ascent + fm.descent) / 2f, p);
            emojiCache.put(key, b);
        }
        return b;
    }

    /** Draws an emoji centred at (cx, cy), scaled, with the given alpha (255 = fully solid). */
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

    private void drawTreat(Canvas c, Bubble b, float cx, float cy) {
        float s = b.drag ? 1.3f : easeOutBack(Math.min(1f, (now - b.born) / 0.45f));
        float rot = b.drag ? (float) Math.sin(now * 20) * 7f : (float) Math.sin(now * 1.3f + b.phase) * 5f;
        c.save();
        c.translate(cx, cy);
        c.rotate(rot);
        drawEmoji(c, b.food, BS * 0.85f, 0, 0, s, 255);
        c.restore();
    }

    /** One floating treat in its own small window (used when no animal is visiting). */
    private class BubbleView extends View {
        private final Bubble b;

        BubbleView(Context c, Bubble b) {
            super(c);
            this.b = b;
        }

        @Override
        protected void onDraw(Canvas c) {
            // while the dark background is up, the layer draws the treat on top of it instead
            if (b.drag || layerShown) return;
            drawTreat(c, b, getWidth() / 2f, getHeight() / 2f);
        }
    }

    /** Full-screen, non-touchable layer shown while an animal is visiting. */
    private class Layer extends View {
        Layer(Context c) {
            super(c);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            return onLayerTouch(e);
        }

        @Override
        protected void onDraw(Canvas c) {
            // dim the home screen so only ~20% of it shows through
            c.drawColor(Color.argb(Math.round(204 * scrim), 10, 12, 28));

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

            // treats (held or floating) always stay bright, above the dark background
            for (Bubble b : bubbles) drawTreat(c, b, b.x, b.y);

            for (Part p : parts) {
                c.save();
                c.translate(p.x, p.y);
                c.rotate(p.rot);
                drawEmoji(c, p.ch, p.size, 0, 0, 1f, Math.round(255 * Math.min(1f, p.life / p.max * 1.6f)));
                c.restore();
            }
        }
    }

    /* ------------------------------------------------------------ helpers */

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
