package app.pixelpower;

import android.accessibilityservice.AccessibilityService;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.telecom.TelecomManager;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Android 16 Pixel-style power menu overlay (GlobalActionsDialogLite + Material 3 Expressive blur
 * and spring press morphing). Drawn in a TYPE_ACCESSIBILITY_OVERLAY window so it works anywhere,
 * including over the lock screen and above ColorOS's own power screen while it dismisses.
 */
final class PowerMenu {
    private static final String TAG = Shell.TAG;
    private static final PathInterpolator DECEL = new PathInterpolator(0.05f, 0.7f, 0.1f, 1f);
    private static final PathInterpolator ACCEL = new PathInterpolator(0.3f, 0f, 0.8f, 0.15f);
    private static final long CONFIRM_TIMEOUT_MS = 3500;

    enum ActionId {
        EMERGENCY, LOCKDOWN, POWER_OFF, RESTART
    }

    private static final int BASE_FLAGS = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
            | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
            | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED;
    private static final int HIDDEN_FLAGS = BASE_FLAGS
            | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;

    private final PowerService svc;
    private final WindowManager wm;
    private final Vibrator vibrator;
    private final Handler h = new Handler(Looper.getMainLooper());

    private RootView root;
    private WindowManager.LayoutParams lp;
    private LinearLayout card;
    private LinearLayout safeModeCard;
    private TextView banner;
    private Pal pal;
    private boolean showing;
    private boolean dismissing;
    private boolean currentDryRun;
    private ValueAnimator anim;
    private ActionTile armedTile;
    private final List<ActionTile> tiles = new ArrayList<>();
    private final Runnable clearArm = this::disarm;

    PowerMenu(PowerService svc) {
        this.svc = svc;
        wm = svc.getSystemService(WindowManager.class);
        vibrator = svc.getSystemService(Vibrator.class);
    }

    boolean isShowing() {
        return showing;
    }

    void warmUp() {
        ensureWindow();
    }

    private void ensureWindow() {
        if (root != null) {
            return;
        }
        Ui.init(svc);
        pal = new Pal(svc);
        root = new RootView(svc);
        root.setVisibility(View.GONE);
        root.setOnClickListener(v -> hide());

        lp = new WindowManager.LayoutParams(
                Ui.MATCH, Ui.MATCH,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                HIDDEN_FLAGS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.CENTER;
        lp.setTitle("PixelPowerMenu");
        lp.setFitInsetsTypes(0);
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        lp.windowAnimations = 0;

        try {
            wm.addView(root, lp);
        } catch (Throwable t) {
            Log.w(TAG, "addView failed", t);
            root = null;
            lp = null;
        }
    }

    void show() {
        show(false);
    }

    void show(boolean forceDryRun) {
        if (showing && !dismissing) {
            return;
        }
        h.removeCallbacks(clearArm);
        if (anim != null) {
            anim.cancel();
            anim = null;
        }
        Ui.init(svc);
        pal = new Pal(svc);
        ensureWindow();
        if (root == null) {
            return;
        }
        showing = true;
        dismissing = false;
        armedTile = null;
        safeModeCard = null;
        tiles.clear();
        root.removeAllViews();
        root.applyPalette(pal);

        boolean dryRun = forceDryRun || PowerService.dryRun(svc);
        currentDryRun = dryRun;
        boolean locked = isLocked();
        boolean secure = isKeyguardSecure();
        boolean landscape = svc.getResources().getDisplayMetrics().widthPixels
                > svc.getResources().getDisplayMetrics().heightPixels;
        Log.i(TAG, "show menu: dark=" + pal.dark + " locked=" + locked + " secure=" + secure
                + " landscape=" + landscape + " dryRun=" + dryRun + " shizuku=" + Shell.ready());

        LinearLayout centerStack = Ui.column(svc);
        centerStack.setGravity(Gravity.CENTER_HORIZONTAL);
        centerStack.setClipChildren(false);
        centerStack.setClipToPadding(false);

        // Main 2x2 (or 1x4 landscape) Pixel card
        card = Ui.column(svc);
        card.setGravity(Gravity.CENTER);
        card.setClickable(true); // prevent taps on card padding from dismissing
        card.setClipChildren(false);
        card.setClipToPadding(false);
        int pad = Ui.dp(landscape ? 20 : 24);
        card.setPadding(pad, pad, pad, pad);
        GradientDrawable cardBg = Ui.rect(pal.card, 28);
        cardBg.setStroke(Ui.dp(1), Ui.alpha(pal.outline, pal.dark ? 0.28f : 0.22f));
        card.setBackground(cardBg);
        card.setElevation(Ui.dpf(10));

        List<ActionTile> list = new ArrayList<>();
        list.add(makeTile(ActionId.EMERGENCY, "Emergency", R.drawable.ic_emergency_star, true, dryRun, landscape));
        // Match Pixel: show Lockdown when device has a secure lock screen and is not already locked
        if (secure && !locked) {
            list.add(makeTile(ActionId.LOCKDOWN, "Lockdown", R.drawable.ic_lock, false, dryRun, landscape));
        }
        list.add(makeTile(ActionId.POWER_OFF, "Power off", R.drawable.ic_power, false, dryRun, landscape));
        list.add(makeTile(ActionId.RESTART, "Restart", R.drawable.ic_restart, false, dryRun, landscape));
        tiles.addAll(list);

        int gap = Ui.dp(landscape ? 20 : 24);
        if (landscape) {
            LinearLayout r = Ui.row(svc);
            r.setClipChildren(false);
            for (int i = 0; i < list.size(); i++) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP);
                if (i > 0) {
                    lp.leftMargin = gap;
                }
                r.addView(list.get(i).view, lp);
            }
            card.addView(r);
        } else {
            // 2 columns (AOSP power_menu_lite_max_columns = 2), rows centered cleanly
            for (int i = 0; i < list.size(); i += 2) {
                LinearLayout r = Ui.row(svc);
                r.setClipChildren(false);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP);
                if (i > 0) {
                    rlp.topMargin = gap;
                }
                r.addView(list.get(i).view);
                if (i + 1 < list.size()) {
                    LinearLayout.LayoutParams second = new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP);
                    second.leftMargin = gap;
                    r.addView(list.get(i + 1).view, second);
                }
                card.addView(r, rlp);
            }
        }
        centerStack.addView(card, new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP));

        // Optional status / dry-run pill below the card
        banner = Ui.text(svc, 13, pal.pillFg, 500);
        banner.setPadding(Ui.dp(18), Ui.dp(10), Ui.dp(18), Ui.dp(10));
        GradientDrawable pillBg = Ui.rect(pal.pillBg, 20);
        pillBg.setStroke(Ui.dp(1), Ui.alpha(pal.outline, 0.25f));
        banner.setBackground(pillBg);
        banner.setElevation(Ui.dpf(6));
        banner.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP);
        blp.topMargin = Ui.dp(16);
        if (dryRun) {
            banner.setText("Dry-run mode — taps log actions only");
            banner.setVisibility(View.VISIBLE);
        } else {
            banner.setVisibility(View.GONE);
        }
        centerStack.addView(banner, blp);

        FrameLayout.LayoutParams stackLp = new FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER);
        root.addView(centerStack, stackLp);

        lp.flags = BASE_FLAGS;
        try {
            wm.updateViewLayout(root, lp);
        } catch (Throwable t) {
            Log.w(TAG, "updateViewLayout(show) failed", t);
        }
        root.setVisibility(View.VISIBLE);
        root.requestFocus();

        // Prepare initial animation state before first draw, and kick off the animator on the
        // first pre-draw frame so surface/GPU allocation never eats the enter animation.
        root.setBackdropProgress(0f);
        card.setAlpha(0f);
        card.setScaleX(0.90f);
        card.setScaleY(0.90f);
        card.setTranslationY(Ui.dpf(14));
        if (banner.getVisibility() == View.VISIBLE) {
            banner.setAlpha(0f);
            banner.setTranslationY(Ui.dpf(10));
        }

        hapticClick();
        final RootView rView = root;
        rView.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                rView.getViewTreeObserver().removeOnPreDrawListener(this);
                if (showing && !dismissing && root == rView) {
                    animate(true, null);
                }
                return true;
            }
        });
        rView.post(() -> {
            if (tiles.isEmpty()) {
                return;
            }
            StringBuilder sb = new StringBuilder("tiles:");
            int[] loc = new int[2];
            for (ActionTile t : tiles) {
                t.circle.getLocationOnScreen(loc);
                int cx = loc[0] + t.circle.getWidth() / 2;
                int cy = loc[1] + t.circle.getHeight() / 2;
                sb.append(' ').append(t.id.name()).append('=').append(cx).append(',').append(cy);
            }
            Log.i(TAG, sb.toString());
        });
    }

    void recreateForConfig() {
        if (!showing || dismissing) {
            return;
        }
        boolean dry = currentDryRun;
        hideNow();
        show(dry);
    }

    void hide() {
        if (!showing || dismissing || root == null) {
            return;
        }
        dismissing = true;
        disarm();
        animate(false, this::finishHide);
    }

    void hideNow() {
        h.removeCallbacks(clearArm);
        if (anim != null) {
            anim.cancel();
            anim = null;
        }
        disarm();
        finishHide();
    }

    private void finishHide() {
        showing = false;
        dismissing = false;
        safeModeCard = null;
        if (root != null) {
            root.setBackdropProgress(0f);
            root.setVisibility(View.GONE);
            root.removeAllViews();
            if (lp != null) {
                lp.flags = HIDDEN_FLAGS;
                try {
                    wm.updateViewLayout(root, lp);
                } catch (Throwable ignored) {
                }
            }
        }
        card = null;
        banner = null;
        tiles.clear();
    }

    void destroy() {
        hideNow();
        if (root != null) {
            try {
                wm.removeViewImmediate(root);
            } catch (Throwable ignored) {
            }
            root = null;
            lp = null;
        }
    }

    private void animate(boolean enter, Runnable onEnd) {
        if (anim != null) {
            anim.cancel();
        }
        float from = enter ? 0f : 1f;
        float to = enter ? 1f : 0f;
        if (enter && card != null) {
            card.setAlpha(0f);
            card.setScaleX(0.90f);
            card.setScaleY(0.90f);
            card.setTranslationY(Ui.dpf(14));
        }
        anim = ValueAnimator.ofFloat(from, to);
        anim.setDuration(enter ? 220 : 140);
        anim.setInterpolator(enter ? DECEL : ACCEL);
        anim.addUpdateListener(a -> {
            float f = (float) a.getAnimatedValue();
            if (root != null) {
                root.setBackdropProgress(f);
            }
            View activeCard = safeModeCard != null ? safeModeCard : card;
            if (activeCard != null) {
                activeCard.setAlpha(f);
                float s = 0.90f + 0.10f * f;
                activeCard.setScaleX(s);
                activeCard.setScaleY(s);
                activeCard.setTranslationY(Ui.dpf(14) * (1f - f));
            }
            if (banner != null && banner.getVisibility() == View.VISIBLE) {
                banner.setAlpha(f);
                banner.setTranslationY(Ui.dpf(10) * (1f - f));
            }
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                anim = null;
                if (onEnd != null) {
                    onEnd.run();
                }
            }
        });
        anim.start();
    }

    // ---- action tiles -------------------------------------------------------------------------

    private ActionTile makeTile(ActionId id, String label, int iconRes, boolean emergency,
                                boolean dryRun, boolean landscape) {
        int sizeDp = landscape ? 72 : 96;
        int iconDp = landscape ? 22 : 26;
        int bgColor = emergency ? pal.emergencyBg : pal.button;
        int fgColor = emergency ? pal.emergencyFg : pal.onButton;
        return new ActionTile(id, label, iconRes, sizeDp, iconDp, bgColor, fgColor, dryRun);
    }

    private void onTileTapped(ActionTile tile) {
        hapticClick();
        boolean confirmMode = PowerService.confirmTap(svc);

        switch (tile.id) {
            case EMERGENCY:
                disarm();
                if (tile.dryRun) {
                    logAndShowDryRun("Emergency dialer (TelecomManager.createLaunchEmergencyDialerIntent)");
                } else {
                    hide();
                    openEmergencyDialer();
                }
                return;

            case LOCKDOWN:
                disarm();
                if (tile.dryRun) {
                    logAndShowDryRun("Lockdown (ILockSettings.requireStrongAuth + lockNow)");
                    return;
                }
                if (!Shell.ready()) {
                    showBanner("Shizuku required for Lockdown — open Pixel Power");
                    return;
                }
                hide();
                Shell.lockdown(() -> h.post(() ->
                        svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)));
                return;

            case POWER_OFF:
                if (confirmMode && armedTile != tile) {
                    armTile(tile, pal.emergencyBg, pal.emergencyFg);
                    return;
                }
                disarm();
                if (tile.dryRun) {
                    logAndShowDryRun("Power off (svc power shutdown)");
                    return;
                }
                if (!Shell.ready()) {
                    showBanner("Shizuku required for Power off — open Pixel Power");
                    return;
                }
                hide();
                Shell.shutdown();
                return;

            case RESTART:
                if (confirmMode && armedTile != tile) {
                    armTile(tile, pal.primary, pal.onPrimary);
                    return;
                }
                disarm();
                if (tile.dryRun) {
                    logAndShowDryRun("Restart (svc power reboot)");
                    return;
                }
                if (!Shell.ready()) {
                    showBanner("Shizuku required for Restart — open Pixel Power");
                    return;
                }
                hide();
                Shell.reboot("userrequested");
                return;
        }
    }

    private boolean onTileLongPressed(ActionTile tile) {
        if (tile.id != ActionId.POWER_OFF && tile.id != ActionId.RESTART) {
            return false;
        }
        hapticDoubleClick();
        disarm();
        showSafeModeConfirm(tile.dryRun);
        return true;
    }

    private void armTile(ActionTile tile, int bg, int fg) {
        disarm();
        armedTile = tile;
        tile.setArmed(true, bg, fg);
        h.removeCallbacks(clearArm);
        h.postDelayed(clearArm, CONFIRM_TIMEOUT_MS);
    }

    private void disarm() {
        h.removeCallbacks(clearArm);
        if (armedTile != null) {
            armedTile.setArmed(false, armedTile.baseBg, armedTile.baseFg);
            armedTile = null;
        }
    }

    private void logAndShowDryRun(String what) {
        Log.i(TAG, "DRY_RUN: " + what);
        showBanner("Dry run: " + what);
    }

    private void showBanner(String msg) {
        if (banner == null) {
            return;
        }
        banner.setText(msg);
        banner.setVisibility(View.VISIBLE);
        banner.setAlpha(0f);
        banner.animate().alpha(1f).setDuration(160).start();
    }

    // ---- safe mode confirmation (Pixel long-press Power off / Restart) ------------------------

    private void showSafeModeConfirm(boolean dryRun) {
        if (root == null || card == null || safeModeCard != null) {
            return;
        }
        card.setVisibility(View.GONE);

        safeModeCard = Ui.column(svc);
        safeModeCard.setClickable(true);
        safeModeCard.setPadding(Ui.dp(24), Ui.dp(24), Ui.dp(24), Ui.dp(20));
        GradientDrawable bg = Ui.rect(pal.card, 28);
        bg.setStroke(Ui.dp(1), Ui.alpha(pal.outline, pal.dark ? 0.28f : 0.22f));
        safeModeCard.setBackground(bg);
        safeModeCard.setElevation(Ui.dpf(10));

        TextView title = Ui.text(svc, 20, pal.label, 500);
        title.setText("Reboot to safe mode");
        safeModeCard.addView(title);

        TextView body = Ui.text(svc, 14, pal.subLabel, 400);
        body.setText("Do you want to reboot into safe mode? This will disable all third-party apps until you restart again.");
        body.setLineSpacing(Ui.dpf(3), 1f);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(Ui.dp(264), Ui.WRAP);
        blp.topMargin = Ui.dp(12);
        safeModeCard.addView(body, blp);

        LinearLayout actions = Ui.row(svc);
        actions.setGravity(Gravity.END);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP);
        alp.topMargin = Ui.dp(20);

        TextView cancel = pillButton("Cancel", Color.TRANSPARENT, pal.primary);
        cancel.setOnClickListener(v -> closeSafeModeConfirm());
        actions.addView(cancel);

        TextView ok = pillButton("OK", pal.primary, pal.onPrimary);
        LinearLayout.LayoutParams okLp = new LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP);
        okLp.leftMargin = Ui.dp(8);
        ok.setOnClickListener(v -> {
            hapticClick();
            if (dryRun) {
                closeSafeModeConfirm();
                logAndShowDryRun("Reboot to safe mode (IPowerManager.rebootSafeMode)");
            } else if (!Shell.ready()) {
                closeSafeModeConfirm();
                showBanner("Shizuku required for Safe mode — open Pixel Power");
            } else {
                hide();
                Shell.rebootSafeMode();
            }
        });
        actions.addView(ok, okLp);

        safeModeCard.addView(actions, alp);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER);
        root.addView(safeModeCard, lp);
        safeModeCard.setAlpha(0f);
        safeModeCard.setScaleX(0.92f);
        safeModeCard.setScaleY(0.92f);
        safeModeCard.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).setInterpolator(DECEL).start();
    }

    private void closeSafeModeConfirm() {
        if (root != null && safeModeCard != null) {
            root.removeView(safeModeCard);
            safeModeCard = null;
        }
        if (card != null) {
            card.setVisibility(View.VISIBLE);
        }
    }

    private TextView pillButton(String label, int bg, int fg) {
        TextView t = Ui.text(svc, 14, fg, 500);
        t.setText(label);
        t.setPadding(Ui.dp(18), Ui.dp(10), Ui.dp(18), Ui.dp(10));
        t.setBackground(Ui.ripple(Ui.rect(bg, 20), pal.ripple));
        t.setClickable(true);
        return t;
    }

    // ---- emergency dialer ---------------------------------------------------------------------

    /** Opens the emergency dialer UI (never places a call). Matches AOSP EmergencyDialerAction. */
    void openEmergencyDialer() {
        Intent intent = null;
        try {
            TelecomManager tm = svc.getSystemService(TelecomManager.class);
            if (tm != null) {
                Method m = TelecomManager.class.getMethod("createLaunchEmergencyDialerIntent", String.class);
                intent = (Intent) m.invoke(tm, (Object) null);
            }
        } catch (Throwable t) {
            Log.w(TAG, "createLaunchEmergencyDialerIntent failed", t);
        }
        if (intent == null) {
            intent = new Intent("com.android.phone.EmergencyDialer.DIAL");
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        intent.putExtra("com.android.phone.EmergencyDialer.extra.ENTRY_TYPE", 2);
        try {
            svc.startActivity(intent);
            Log.i(TAG, "launched emergency dialer: " + intent);
        } catch (Throwable t) {
            Log.w(TAG, "startActivity emergency dialer failed", t);
        }
    }

    // ---- helpers ------------------------------------------------------------------------------

    private boolean isLocked() {
        KeyguardManager km = svc.getSystemService(KeyguardManager.class);
        return km != null && km.isKeyguardLocked();
    }

    private boolean isKeyguardSecure() {
        KeyguardManager km = svc.getSystemService(KeyguardManager.class);
        return km != null && km.isKeyguardSecure();
    }

    private void hapticClick() {
        if (vibrator != null) {
            try {
                vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK));
            } catch (Throwable ignored) {
            }
        }
    }

    private void hapticDoubleClick() {
        if (vibrator != null) {
            try {
                vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK));
            } catch (Throwable ignored) {
            }
        }
    }

    // ---- tile view with Material 3 Expressive spring press morph ------------------------------

    private final class ActionTile {
        final ActionId id;
        final String baseLabel;
        final int baseBg;
        final int baseFg;
        final boolean dryRun;
        final float restRadiusPx;
        final float pressedRadiusPx;

        final LinearLayout view;
        final FrameLayout circle;
        final ImageView icon;
        final TextView label;
        final GradientDrawable shape;
        final Spring pressSpring;
        boolean armed;

        ActionTile(ActionId id, String text, int iconRes, int sizeDp, int iconDp,
                   int bg, int fg, boolean dryRun) {
            this.id = id;
            this.baseLabel = text;
            this.baseBg = bg;
            this.baseFg = fg;
            this.dryRun = dryRun;
            this.restRadiusPx = Ui.dpf(sizeDp / 2f);
            this.pressedRadiusPx = Ui.dpf(sizeDp * 0.30f);

            view = Ui.column(svc);
            view.setGravity(Gravity.CENTER_HORIZONTAL);
            view.setClipChildren(false);
            view.setClipToPadding(false);

            shape = new GradientDrawable();
            shape.setColor(bg);
            shape.setCornerRadius(restRadiusPx);

            circle = new FrameLayout(svc);
            circle.setBackground(Ui.ripple(shape, pal.ripple));
            circle.setClickable(true);
            circle.setFocusable(true);
            circle.setContentDescription(text);

            icon = Ui.icon(svc, iconRes, fg);
            int iconPx = Ui.dp(iconDp);
            circle.addView(icon, new FrameLayout.LayoutParams(iconPx, iconPx, Gravity.CENTER));

            int sizePx = Ui.dp(sizeDp);
            view.addView(circle, new LinearLayout.LayoutParams(sizePx, sizePx));

            label = Ui.text(svc, 14, pal.label, 500);
            label.setText(text);
            label.setSingleLine(true);
            label.setEllipsize(TextUtils.TruncateAt.END);
            label.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(Ui.dp(sizeDp + 8), Ui.WRAP);
            llp.topMargin = Ui.dp(8);
            view.addView(label, llp);

            pressSpring = new Spring(720f, 0.72f, 0.002f, p -> {
                float scale = 1f - 0.065f * p;
                circle.setScaleX(scale);
                circle.setScaleY(scale);
                float targetR = armed ? pressedRadiusPx : restRadiusPx + (pressedRadiusPx - restRadiusPx) * p;
                shape.setCornerRadius(targetR);
            });

            circle.setOnTouchListener((v, e) -> {
                int a = e.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) {
                    pressSpring.animateTo(1f);
                } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                    pressSpring.animateTo(0f);
                }
                return false;
            });
            circle.setOnClickListener(v -> onTileTapped(this));
            circle.setOnLongClickListener(v -> onTileLongPressed(this));
        }

        void setArmed(boolean on, int bg, int fg) {
            armed = on;
            shape.setColor(bg);
            shape.setCornerRadius(on ? pressedRadiusPx : restRadiusPx);
            icon.setImageTintList(ColorStateList.valueOf(fg));
            label.setText(on ? "Tap again" : baseLabel);
        }
    }

    // ---- full-screen root with frosted blur + Back key handling -------------------------------

    private final class RootView extends FrameLayout {
        private final ColorDrawable scrim = new ColorDrawable(0);
        private int maxScrimAlpha;
        private Drawable blurDrawable;
        private Method setBlurRadius;
        private float backdropF;

        RootView(Context c) {
            super(c);
            applyPalette(pal);
            setBackground(scrim);
            setFocusable(true);
            setFocusableInTouchMode(true);
        }

        void applyPalette(Pal p) {
            boolean blurEnabled = wm != null && wm.isCrossWindowBlurEnabled();
            int scrimColor = blurEnabled ? p.scrim : (p.dark ? 0xA8000000 : 0x6E000000);
            maxScrimAlpha = Color.alpha(scrimColor);
            scrim.setColor(scrimColor);
            scrim.setAlpha(Math.round(maxScrimAlpha * backdropF));
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            setupBlur();
        }

        private void setupBlur() {
            if (blurDrawable != null || wm == null || !wm.isCrossWindowBlurEnabled()) {
                return;
            }
            try {
                Object vri = View.class.getMethod("getViewRootImpl").invoke(this);
                if (vri == null) {
                    return;
                }
                blurDrawable = (Drawable) vri.getClass().getMethod("createBackgroundBlurDrawable").invoke(vri);
                setBlurRadius = blurDrawable.getClass().getMethod("setBlurRadius", int.class);
                setBackground(new LayerDrawable(new Drawable[]{blurDrawable, scrim}));
                setBackdropProgress(backdropF);
            } catch (Throwable t) {
                Log.w(TAG, "blur unavailable", t);
                blurDrawable = null;
            }
        }

        void setBackdropProgress(float f) {
            backdropF = f;
            scrim.setAlpha(Math.round(maxScrimAlpha * f));
            if (blurDrawable != null && setBlurRadius != null) {
                try {
                    setBlurRadius.invoke(blurDrawable, Math.round(f * Ui.dp(28)));
                } catch (Throwable ignored) {
                }
            }
        }

        @Override
        public boolean dispatchKeyEvent(KeyEvent e) {
            if (e.getKeyCode() == KeyEvent.KEYCODE_BACK) {
                if (e.getAction() == KeyEvent.ACTION_UP) {
                    if (safeModeCard != null) {
                        closeSafeModeConfirm();
                    } else {
                        hide();
                    }
                }
                return true;
            }
            return super.dispatchKeyEvent(e);
        }
    }
}
