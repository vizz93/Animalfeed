package com.viz.feedanimals;

import android.app.Activity;
import android.app.KeyguardManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;

/**
 * The game on top of the lock screen. The phone stays locked:
 * swipe back twice to close, or hold the 🔒 for 1.5 s to unlock with your PIN.
 */
public class LockPlayActivity extends Activity implements PlayView.Host {

    static volatile boolean visible = false;

    private Sfx sfx;
    private PlayView view;
    private long lastBack = 0;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable letScreenSleep = () ->
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setShowWhenLocked(true);
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        getWindow().setAttributes(lp);

        sfx = new Sfx(this);
        view = new PlayView(this, this, sfx);
        setContentView(view);
        hideBars();
    }

    private void hideBars() {
        getWindow().setDecorFitsSystemWindows(false);
        WindowInsetsController ic = getWindow().getInsetsController();
        if (ic != null) {
            ic.hide(WindowInsets.Type.systemBars());
            ic.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideBars();
    }

    @Override
    protected void onStart() {
        super.onStart();
        visible = true;
        onTouched();
    }

    @Override
    protected void onStop() {
        super.onStop();
        visible = false;
        handler.removeCallbacks(letScreenSleep);
        // Left with home/back while the screen is on: close. Screen just turned off: stay ready.
        PowerManager pm = getSystemService(PowerManager.class);
        if (pm != null && pm.isInteractive()) finish();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(letScreenSleep);
        if (sfx != null) sfx.release();
        super.onDestroy();
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        long t = SystemClock.uptimeMillis();
        if (t - lastBack < 2000) {
            finish();
        } else {
            lastBack = t;
            view.showHint("Swipe back again to close");
        }
    }

    /** Keep the screen awake while she is playing; let it sleep after 1 minute of no touches. */
    @Override
    public void onTouched() {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        handler.removeCallbacks(letScreenSleep);
        handler.postDelayed(letScreenSleep, 60_000);
    }

    @Override
    public void requestUnlock() {
        KeyguardManager km = getSystemService(KeyguardManager.class);
        if (km != null && km.isKeyguardLocked()) {
            km.requestDismissKeyguard(this, new KeyguardManager.KeyguardDismissCallback() {
                @Override
                public void onDismissSucceeded() {
                    finish();
                }
            });
        } else {
            finish();
        }
    }
}
