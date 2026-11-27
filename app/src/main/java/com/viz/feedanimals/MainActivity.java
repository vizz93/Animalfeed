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
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** Simple control screen: Start / Stop the floating treats and a sound switch. */
public class MainActivity extends Activity {

    private TextView status;
    private SharedPreferences prefs;
    private float dp;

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
