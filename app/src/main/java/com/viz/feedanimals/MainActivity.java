package com.viz.feedanimals;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.graphics.BitmapFactory;
import android.provider.MediaStore;
import android.view.View;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;

/** Simple control screen: Start / Stop the floating treats and a sound switch. */
public class MainActivity extends Activity {

    private TextView status;
    private SharedPreferences prefs;
    private float dp;
    private TextView facesInfo;
    private LinearLayout facesRow;
    private static final int PICK_PHOTOS = 42;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        dp = getResources().getDisplayMetrics().density;
        prefs = getSharedPreferences("settings", MODE_PRIVATE);

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        }

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = (int) (24 * dp);
        col.setPadding(pad, (int) (64 * dp), pad, pad);

        col.addView(text("🐶 🐱 🐰 🐻", 44, Color.BLACK, false));
        col.addView(text("Feed the Animals", 30, Color.rgb(91, 59, 140), true));
        col.addView(text("Treats float on your home screen. Drag one and an animal comes to eat it!",
                16, Color.rgb(70, 70, 90), false));

        status = text("", 15, Color.rgb(40, 40, 60), true);
        col.addView(status);

        Button start = button("▶  Start floating treats", Color.rgb(255, 122, 168));
        start.setOnClickListener(v -> startTreats());
        col.addView(start);

        Button stop = button("■  Stop", Color.rgb(130, 136, 160));
        stop.setOnClickListener(v -> {
            stopService(new Intent(this, OverlayService.class));
            status.postDelayed(this::updateStatus, 300);
        });
        col.addView(stop);

        CheckBox sound = new CheckBox(this);
        sound.setText("Sounds and voice");
        sound.setTextSize(17);
        sound.setChecked(prefs.getBoolean("sound", true));
        sound.setOnCheckedChangeListener((b, on) -> prefs.edit().putBoolean("sound", on).apply());
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.topMargin = (int) (20 * dp);
        slp.bottomMargin = (int) (12 * dp);
        col.addView(sound, slp);

        // ---- who comes to eat ----
        col.addView(text("Who comes to eat?", 18, Color.rgb(91, 59, 140), true));
        RadioGroup who = new RadioGroup(this);
        who.setOrientation(RadioGroup.VERTICAL);
        String[] labels = {"Animals only", "Family faces only", "Animals and family"};
        int mode = prefs.getInt("visitors", Visitors.MODE_BOTH);
        for (int i = 0; i < labels.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setText(labels[i]);
            rb.setTextSize(17);
            rb.setId(1000 + i);
            who.addView(rb);
        }
        who.check(1000 + mode);
        who.setOnCheckedChangeListener((g, id) -> prefs.edit().putInt("visitors", id - 1000).apply());
        col.addView(who);

        Button addPhotos = button("📷  Add family photos", Color.rgb(108, 160, 230));
        addPhotos.setOnClickListener(v -> pickPhotos());
        col.addView(addPhotos);

        facesInfo = text("", 14, Color.rgb(70, 70, 90), false);
        col.addView(facesInfo);
        HorizontalScrollView hs = new HorizontalScrollView(this);
        facesRow = new LinearLayout(this);
        facesRow.setOrientation(LinearLayout.HORIZONTAL);
        hs.addView(facesRow);
        col.addView(hs);

        Button clear = button("Remove all photos", Color.rgb(170, 170, 185));
        clear.setOnClickListener(v -> {
            Visitors.clear(this);
            refreshFaces();
        });
        col.addView(clear);
        refreshFaces();

        CheckBox lock = new CheckBox(this);
        lock.setText("Also play on the lock screen");
        lock.setTextSize(17);
        lock.setChecked(prefs.getBoolean("lock", true));
        lock.setOnCheckedChangeListener((b, on) -> prefs.edit().putBoolean("lock", on).apply());
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        llp.bottomMargin = (int) (12 * dp);
        col.addView(lock, llp);

        col.addView(text("Lock screen: swipe back twice to close, or hold the 🔒 to unlock.", 13, Color.rgb(110, 110, 130), false));
        col.addView(text("You can also stop it from the notification.", 13, Color.rgb(110, 110, 130), false));

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.rgb(255, 214, 236), Color.rgb(201, 232, 255)}));
        sv.addView(col);
        setContentView(sv);
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateStatus();
    }

    private void pickPhotos() {
        int room = Visitors.MAX_FACES - Visitors.count(this);
        if (room <= 0) {
            Toast.makeText(this, "You already have " + Visitors.MAX_FACES + " photos. Remove some first.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        Intent i;
        if (Build.VERSION.SDK_INT >= 33) {
            i = new Intent(MediaStore.ACTION_PICK_IMAGES);
            int max = Math.min(room, MediaStore.getPickImagesMaxLimit());
            if (max > 1) i.putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, max);
        } else {
            i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("image/*");
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        }
        startActivityForResult(i, PICK_PHOTOS);
    }

    @SuppressWarnings("deprecation")
    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK_PHOTOS || result != RESULT_OK || data == null) return;
        final ArrayList<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) {
            for (int k = 0; k < data.getClipData().getItemCount(); k++) {
                uris.add(data.getClipData().getItemAt(k).getUri());
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        if (uris.isEmpty()) return;
        facesInfo.setText("Adding photos…");
        new Thread(() -> {
            int ok = 0;
            for (Uri u : uris) if (Visitors.add(this, u)) ok++;
            final int added = ok;
            runOnUiThread(() -> {
                refreshFaces();
                if (added < uris.size()) {
                    Toast.makeText(this, "Added " + added + " of " + uris.size() + " photos",
                            Toast.LENGTH_SHORT).show();
                }
            });
        }).start();
    }

    private void refreshFaces() {
        File[] files = Visitors.files(this);
        facesInfo.setText(files.length == 0
                ? "No family photos yet. Tip: crop each photo close to the face first."
                : files.length + " family photo" + (files.length == 1 ? "" : "s") + " (max " + Visitors.MAX_FACES + ")");
        facesRow.removeAllViews();
        int size = (int) (64 * dp);
        for (File f : files) {
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(BitmapFactory.decodeFile(f.getAbsolutePath()));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
            lp.rightMargin = (int) (8 * dp);
            facesRow.addView(iv, lp);
        }
        facesRow.setVisibility(files.length == 0 ? View.GONE : View.VISIBLE);
    }

    private void startTreats() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this,
                    "Turn on \"Allow display over other apps\" for Feed the Animals, then come back and tap Start",
                    Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
            return;
        }
        startForegroundService(new Intent(this, OverlayService.class));
        // Jump to the home screen so the treats appear there
        Intent home = new Intent(Intent.ACTION_MAIN);
        home.addCategory(Intent.CATEGORY_HOME);
        home.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(home);
    }

    private void updateStatus() {
        String perm = Settings.canDrawOverlays(this)
                ? "✅ Display over other apps: allowed"
                : "⚠️ Needs \"Display over other apps\" permission";
        String run = OverlayService.running ? "🟢 Treats are floating" : "⚪ Stopped";
        status.setText(perm + "\n" + run);
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        tv.setGravity(Gravity.CENTER);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = (int) (14 * dp);
        tv.setLayoutParams(lp);
        return tv;
    }

    private Button button(String s, int color) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(19);
        b.setTextColor(Color.WHITE);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(30 * dp);
        bg.setColor(color);
        b.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, (int) (62 * dp));
        lp.topMargin = (int) (12 * dp);
        b.setLayoutParams(lp);
        return b;
    }
}
