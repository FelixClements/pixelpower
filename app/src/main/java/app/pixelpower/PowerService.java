package app.pixelpower;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.Locale;

import rikka.shizuku.Shizuku;

/**
 * Hosts the Pixel power menu overlay and (when switched on) detects ColorOS's OplusGlobalActionsDialog,
 * closes it immediately via Shizuku, and shows our Pixel menu instead.
 *
 * Fail-safe: nothing in ColorOS is disabled or altered. Turn off the switch or stop this service,
 * and ColorOS's native slide-to-power-off screen works again immediately.
 */
public class PowerService extends AccessibilityService {
    static final String TAG = Shell.TAG;
    /**
     * OplusGlobalActionsDialog$13 calls completeDismiss() (instant window removal, zero fade-out)
     * when ACTION_CLOSE_SYSTEM_DIALOGS has reason="dream", vs. a ~150ms fade animation otherwise.
     */
    static final String CLOSE_REASON = "dream";
    static PowerService instance;

    private final Handler h = new Handler(Looper.getMainLooper());
    private PowerMenu menu;
    private String systemGlobalActionsTitle;
    private long lastInterceptMs;
    private long lastCloseMs;
    private long lastSelfCloseMs;
    private long lastAssistShowMs;

    private final Shizuku.OnBinderReceivedListener onShizuku = () -> {
        Shell.warmUp();
        Shell.background(() -> {
            if (Shell.ready()) {
                Shell.grantAll(getPackageName());
            }
        });
    };

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("power", Context.MODE_PRIVATE);
    }

    static boolean replaceEnabled(Context c) {
        return prefs(c).getBoolean("replace", true);
    }

    static boolean confirmTap(Context c) {
        return prefs(c).getBoolean("confirm", false);
    }

    static boolean dryRun(Context c) {
        return prefs(c).getBoolean("dry_run", false);
    }

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (menu == null) {
                return;
            }
            String a = i.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(a)) {
                menu.hideNow();
            } else if (Intent.ACTION_CLOSE_SYSTEM_DIALOGS.equals(a)) {
                String reason = i.getStringExtra("reason");
                long now = SystemClock.uptimeMillis();
                if (CLOSE_REASON.equals(reason) && now - lastSelfCloseMs < 800) {
                    return; // our own instant-dismiss broadcast for ColorOS's power dialog
                }
                if ((reason == null || "assist".equals(reason) || "voiceinteraction".equals(reason))
                        && now - lastAssistShowMs < 2000) {
                    Log.i(TAG, "ignoring delayed assist CLOSE_SYSTEM_DIALOGS reason=" + reason
                            + " (" + (now - lastAssistShowMs) + "ms)");
                    return; // PhoneWindowManager's assist broadcast can arrive ~500ms after onShow()
                }
                if (menu.isShowing()) {
                    Log.i(TAG, "hiding menu on CLOSE_SYSTEM_DIALOGS reason=" + reason);
                    menu.hide();
                }
            }
        }
    };

    @Override
    protected void onServiceConnected() {
        instance = this;
        Ui.init(this);
        menu = new PowerMenu(this);
        menu.warmUp();
        systemGlobalActionsTitle = resolveGlobalActionsTitle();

        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_CLOSE_SYSTEM_DIALOGS);
        registerReceiver(receiver, f, Context.RECEIVER_EXPORTED);

        try {
            Shizuku.addBinderReceivedListenerSticky(onShizuku);
        } catch (Throwable t) {
            Log.w(TAG, "shizuku listener", t);
        }
        Log.i(TAG, "service connected, replace=" + replaceEnabled(this)
                + ", title=" + systemGlobalActionsTitle);
    }

    private static String resolveGlobalActionsTitle() {
        try {
            Resources r = Resources.getSystem();
            int id = r.getIdentifier("global_actions", "string", "android");
            if (id != 0) {
                return r.getString(id);
            }
        } catch (Throwable ignored) {
        }
        return "Phone options";
    }

    PowerMenu menu() {
        return menu;
    }

    /** Shows the Pixel power menu from VoiceInteractionSession (ignores delayed "assist" close broadcast). */
    void showMenuFromAssist() {
        lastAssistShowMs = SystemClock.uptimeMillis();
        showMenu(false);
    }

    /** Shows the Pixel power menu (called by ShowPowerMenuActivity, PowerTileService, or interceptor). */
    void showMenu(boolean forceDryRun) {
        h.post(() -> {
            if (menu != null) {
                menu.show(forceDryRun);
            }
        });
    }

    void hideMenu() {
        h.post(() -> {
            if (menu != null) {
                menu.hide();
            }
        });
    }

    /** Triggers the system's GLOBAL_ACTION_POWER_DIALOG (used by adb test hook). */
    void triggerSystemPowerDialog() {
        h.post(() -> {
            boolean ok = performGlobalAction(GLOBAL_ACTION_POWER_DIALOG);
            Log.i(TAG, "GLOBAL_ACTION_POWER_DIALOG -> " + ok);
        });
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (menu == null) {
            return;
        }
        int type = e.getEventType();

        // Dismiss our overlay if the user taps Home or Recents on the 3-button nav bar.
        if (type == AccessibilityEvent.TYPE_VIEW_CLICKED) {
            if (menu.isShowing() && isSystemUi(e.getPackageName())) {
                AccessibilityNodeInfo src = e.getSource();
                String id = src != null ? src.getViewIdResourceName() : null;
                if (id != null && (id.endsWith(":id/home") || id.endsWith(":id/recent_apps"))) {
                    menu.hide();
                }
            }
            return;
        }

        if (!replaceEnabled(this)) {
            return;
        }

        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (isSystemUi(e.getPackageName()) && isPowerMenuEvent(e)) {
                Log.i(TAG, "ColorOS power menu via WINDOW_STATE_CHANGED: cls=" + e.getClassName()
                        + " text=" + e.getText());
                interceptColorOsPowerMenu();
            }
        } else if (type == AccessibilityEvent.TYPE_WINDOWS_CHANGED
                && (e.getWindowChanges() & AccessibilityEvent.WINDOWS_CHANGE_ADDED) != 0) {
            if (isColorOsPowerWindow(e.getWindowId())) {
                Log.i(TAG, "ColorOS power menu via WINDOWS_CHANGED windowId=" + e.getWindowId());
                interceptColorOsPowerMenu();
            }
        }
    }

    private static boolean isSystemUi(CharSequence pkg) {
        return pkg != null && "com.android.systemui".contentEquals(pkg);
    }

    private boolean isPowerMenuEvent(AccessibilityEvent e) {
        CharSequence cls = e.getClassName();
        if (cls != null) {
            String s = cls.toString();
            if (s.contains("OplusGlobalActionsDialog")
                    || s.contains("OplusShutdown")
                    || s.contains("GlobalActionsDialog")
                    || s.endsWith("$ActionsDialog")) {
                return true;
            }
        }
        AccessibilityNodeInfo src = e.getSource();
        if (src != null && hasShutdownNode(src, 0)) {
            return true;
        }
        return false;
    }

    private boolean isColorOsPowerWindow(int windowId) {
        try {
            for (AccessibilityWindowInfo w : getWindows()) {
                if (w.getId() != windowId || w.getType() != AccessibilityWindowInfo.TYPE_SYSTEM) {
                    continue;
                }
                AccessibilityNodeInfo root = w.getRoot();
                CharSequence pkg = root != null ? root.getPackageName() : null;
                if (!isSystemUi(pkg)) {
                    return false;
                }
                CharSequence title = w.getTitle();
                if (title != null) {
                    String t = title.toString();
                    String tl = t.toLowerCase(Locale.ROOT);
                    if ((systemGlobalActionsTitle != null && systemGlobalActionsTitle.equalsIgnoreCase(t))
                            || tl.equals("phone options")
                            || tl.contains("globalactions")
                            || tl.contains("power off")
                            || tl.contains("shutdown")) {
                        return true;
                    }
                }
                if (root != null && hasShutdownNode(root, 0)) {
                    return true;
                }
                return false;
            }
        } catch (Throwable t) {
            Log.w(TAG, "isColorOsPowerWindow failed", t);
        }
        return false;
    }

    private static boolean hasShutdownNode(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 5) {
            return false;
        }
        String id = node.getViewIdResourceName();
        if (id != null && (id.endsWith(":id/oplus_shutdown_view")
                || id.endsWith(":id/shutdown_window_view")
                || id.endsWith(":id/shutdown_animation_view")
                || id.endsWith(":id/global_actions_view")
                || id.endsWith(":id/global_actions_container"))) {
            return true;
        }
        CharSequence cls = node.getClassName();
        if (cls != null && cls.toString().contains("OplusShutdown")) {
            return true;
        }
        int count = Math.min(node.getChildCount(), 12);
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null && hasShutdownNode(child, depth + 1)) {
                return true;
            }
        }
        return false;
    }

    private void interceptColorOsPowerMenu() {
        long now = SystemClock.uptimeMillis();
        boolean shizuku = Shell.ready();
        if (now - lastInterceptMs < 600) {
            // If Shizuku is ready and ColorOS sent a follow-up window event, reinforce dismissal safely.
            if (shizuku && now - lastCloseMs >= 120) {
                lastCloseMs = now;
                lastSelfCloseMs = now;
                Shell.closeSystemDialogs(CLOSE_REASON);
            }
            return;
        }
        lastInterceptMs = now;
        lastCloseMs = now;
        Log.i(TAG, "dismissing ColorOS power dialog (shizuku=" + shizuku + ")");
        if (shizuku) {
            lastSelfCloseMs = now;
            Shell.closeSystemDialogs(CLOSE_REASON);
            if (!menu.isShowing()) {
                menu.show(false);
            }
        } else {
            // Without Shizuku, dismiss ColorOS via Back first, then open our menu after Back lands.
            performGlobalAction(GLOBAL_ACTION_BACK);
            h.postDelayed(() -> {
                if (menu != null && !menu.isShowing()) {
                    menu.show(false);
                }
            }, 140);
        }
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (menu != null && menu.isShowing()) {
            menu.recreateForConfig();
        }
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public boolean onUnbind(Intent intent) {
        teardown();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        teardown();
        super.onDestroy();
    }

    private void teardown() {
        try {
            Shizuku.removeBinderReceivedListener(onShizuku);
        } catch (Throwable ignored) {
        }
        try {
            unregisterReceiver(receiver);
        } catch (Throwable ignored) {
        }
        if (menu != null) {
            menu.destroy();
            menu = null;
        }
        instance = null;
    }
}
