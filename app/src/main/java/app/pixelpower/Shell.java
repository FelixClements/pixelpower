package app.pixelpower;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.IBinder;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuBinderWrapper;
import rikka.shizuku.SystemServiceHelper;

/** Privileged system calls run as the shell user (UID 2000) through Shizuku. */
final class Shell {
    static final String TAG = "PixelPower";
    /** LockPatternUtils.StrongAuthTracker.STRONG_AUTH_REQUIRED_AFTER_USER_LOCKDOWN */
    private static final int STRONG_AUTH_AFTER_USER_LOCKDOWN = 0x20;

    private static final ExecutorService EX = Executors.newSingleThreadExecutor();
    private static final ExecutorService FAST = Executors.newSingleThreadExecutor();
    private static Process sh;
    private static OutputStream shIn;
    private static Object activityManager;
    private static Method broadcast;

    static boolean ready() {
        try {
            return Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    private static Process newProcess(String... cmd) throws ReflectiveOperationException {
        Method m = Shizuku.class.getDeclaredMethod("newProcess", String[].class, String[].class, String.class);
        m.setAccessible(true);
        return (Process) m.invoke(null, cmd, null, null);
    }

    private static Object service(String name, String stub) throws ReflectiveOperationException {
        IBinder raw = SystemServiceHelper.getSystemService(name);
        if (raw == null) {
            throw new IllegalStateException("no service " + name);
        }
        return Class.forName(stub + "$Stub")
                .getMethod("asInterface", IBinder.class)
                .invoke(null, new ShizukuBinderWrapper(raw));
    }

    /** Fire-and-forget command on a long-lived shell. */
    static void run(String cmd) {
        EX.execute(() -> {
            for (int attempt = 0; attempt < 2; attempt++) {
                try {
                    if (sh == null) {
                        sh = newProcess("sh");
                        shIn = sh.getOutputStream();
                        drain(sh.getInputStream());
                        drain(sh.getErrorStream());
                    }
                    shIn.write((cmd + "\n").getBytes(StandardCharsets.UTF_8));
                    shIn.flush();
                    return;
                } catch (Throwable t) {
                    Log.w(TAG, "shell run failed: " + cmd, t);
                    sh = null;
                }
            }
        });
    }

    private static void drain(InputStream in) {
        Thread t = new Thread(() -> {
            byte[] buf = new byte[4096];
            try {
                int n;
                while ((n = in.read(buf)) > 0) {
                    Log.d(TAG, "sh: " + new String(buf, 0, n, StandardCharsets.UTF_8).trim());
                }
            } catch (Throwable ignored) {
            }
        });
        t.setDaemon(true);
        t.start();
    }

    /** Blocking command with output. Call off the main thread. */
    static String exec(String cmd) {
        try {
            Process p = newProcess("sh", "-c", cmd);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            InputStream in = p.getInputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            p.waitFor();
            return out.toString(StandardCharsets.UTF_8.name());
        } catch (Throwable t) {
            Log.w(TAG, "exec failed: " + cmd, t);
            return null;
        }
    }

    static void background(Runnable r) {
        EX.execute(r);
    }

    /** Pre-resolves IActivityManager via Shizuku so closeSystemDialogs has zero reflection lag. */
    static void warmUp() {
        FAST.execute(() -> {
            if (!ready()) {
                return;
            }
            try {
                ensureActivityManager();
            } catch (Throwable t) {
                Log.w(TAG, "warmUp failed", t);
            }
        });
    }

    private static void ensureActivityManager() throws ReflectiveOperationException {
        if (broadcast != null && activityManager != null) {
            return;
        }
        activityManager = service("activity", "android.app.IActivityManager");
        for (Method m : activityManager.getClass().getMethods()) {
            if (m.getName().equals("broadcastIntentWithFeature")) {
                broadcast = m;
                break;
            }
        }
    }

    /**
     * Sends ACTION_CLOSE_SYSTEM_DIALOGS via Shizuku's binder to dismiss ColorOS's
     * OplusGlobalActionsDialog in a few milliseconds. Using reason="dream" hits
     * OplusGlobalActionsDialog's completeDismiss() fast path, skipping its ~150ms fade-out animation.
     */
    static void closeSystemDialogs(String reason) {
        FAST.execute(() -> {
            Intent i = new Intent(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)
                    .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                    .putExtra("reason", reason);
            try {
                ensureActivityManager();
                Class<?>[] types = broadcast.getParameterTypes();
                Object[] args = new Object[types.length];
                int[] ints = {0, -1, android.os.Process.myUid() / 100000};
                int n = 0;
                for (int k = 0; k < types.length; k++) {
                    Class<?> t = types[k];
                    if (t == Intent.class) {
                        args[k] = i;
                    } else if (t == int.class) {
                        args[k] = n < ints.length ? ints[n++] : 0;
                    } else if (t == boolean.class) {
                        args[k] = false;
                    }
                }
                broadcast.invoke(activityManager, args);
            } catch (Throwable t) {
                Log.w(TAG, "binder closeSystemDialogs failed, using am", t);
                broadcast = null;
                activityManager = null;
                run("am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS --es reason " + reason + " >/dev/null");
            }
        });
    }

    /** Shuts down the device via IPowerManager (falling back to svc power shutdown). */
    static void shutdown() {
        EX.execute(() -> {
            try {
                Object pm = service("power", "android.os.IPowerManager");
                pm.getClass().getMethod("shutdown", boolean.class, String.class, boolean.class)
                        .invoke(pm, false, "userrequested", false);
                Log.i(TAG, "IPowerManager.shutdown invoked");
                return;
            } catch (Throwable t) {
                Log.w(TAG, "IPowerManager.shutdown failed, falling back to svc", t);
            }
            exec("svc power shutdown");
        });
    }

    /** Reboots the device via IPowerManager (falling back to svc power reboot). */
    static void reboot(String reason) {
        EX.execute(() -> {
            try {
                Object pm = service("power", "android.os.IPowerManager");
                pm.getClass().getMethod("reboot", boolean.class, String.class, boolean.class)
                        .invoke(pm, false, reason, false);
                Log.i(TAG, "IPowerManager.reboot invoked: " + reason);
                return;
            } catch (Throwable t) {
                Log.w(TAG, "IPowerManager.reboot failed, falling back to svc", t);
            }
            exec(reason == null ? "svc power reboot" : "svc power reboot " + reason);
        });
    }

    /** Reboots into Safe Mode via IPowerManager.rebootSafeMode. */
    static void rebootSafeMode() {
        EX.execute(() -> {
            try {
                Object pm = service("power", "android.os.IPowerManager");
                pm.getClass().getMethod("rebootSafeMode", boolean.class, boolean.class)
                        .invoke(pm, false, false);
                Log.i(TAG, "IPowerManager.rebootSafeMode invoked");
            } catch (Throwable t) {
                Log.w(TAG, "IPowerManager.rebootSafeMode failed", t);
            }
        });
    }

    /**
     * Activates Android Lockdown mode: requires strong auth (PIN/password, disables biometrics and
     * hides lock-screen notifications), then locks the screen immediately.
     */
    static void lockdown(Runnable lockScreenFallback) {
        EX.execute(() -> {
            int userId = android.os.Process.myUid() / 100000;
            boolean authSet = false;
            try {
                Object ls = service("lock_settings", "com.android.internal.widget.ILockSettings");
                ls.getClass().getMethod("requireStrongAuth", int.class, int.class)
                        .invoke(ls, STRONG_AUTH_AFTER_USER_LOCKDOWN, userId);
                authSet = true;
                Log.i(TAG, "ILockSettings.requireStrongAuth(LOCKDOWN) invoked for user " + userId);
            } catch (Throwable t) {
                Log.w(TAG, "ILockSettings.requireStrongAuth failed, trying cmd lock_settings", t);
            }
            if (!authSet) {
                exec("cmd lock_settings require-strong-auth --user " + userId
                        + " STRONG_AUTH_REQUIRED_AFTER_USER_LOCKDOWN");
            }

            try {
                Object wm = service("window", "android.view.IWindowManager");
                wm.getClass().getMethod("lockNow", Bundle.class).invoke(wm, (Object) null);
                Log.i(TAG, "IWindowManager.lockNow invoked");
                return;
            } catch (Throwable t) {
                Log.w(TAG, "IWindowManager.lockNow failed, using accessibility lock", t);
            }
            if (lockScreenFallback != null) {
                lockScreenFallback.run();
            }
        });
    }

    /** Whitelists the app from battery optimization so ColorOS keeps the service alive. */
    static void grantAll(String pkg) {
        exec("cmd deviceidle whitelist +" + pkg);
    }

    /**
     * Switches long-press Power between Digital Assistant (0ms ColorOS flash, using Pixel Power as
     * the ASSISTANT role holder) and Power menu (restoring the previous assistant cleanly).
     * Blocking; call off the main thread.
     */
    static boolean setAssistantTrigger(android.content.Context c, boolean enable) {
        if (!ready()) {
            return false;
        }
        String pkg = c.getPackageName();
        android.content.SharedPreferences prefs = PowerService.prefs(c);
        if (enable) {
            String cur = exec("cmd role get-role-holders android.app.role.ASSISTANT");
            cur = cur == null ? "" : cur.trim();
            if (!cur.isEmpty() && !cur.equals(pkg)) {
                prefs.edit().putString("prev_assistant", cur).apply();
            }
            exec("cmd role add-role-holder android.app.role.ASSISTANT " + pkg);
            exec("settings put system quick_turn_on_voice_assistant 1");
            Log.i(TAG, "enabled 0ms Digital Assistant trigger (prev=" + prefs.getString("prev_assistant", "") + ")");
            return true;
        } else {
            String prev = prefs.getString("prev_assistant", "com.google.android.googlequicksearchbox");
            if (prev != null && !prev.isEmpty() && !prev.equals(pkg)) {
                exec("cmd role add-role-holder android.app.role.ASSISTANT " + prev);
            } else {
                exec("cmd role remove-role-holder android.app.role.ASSISTANT " + pkg);
            }
            exec("settings put system quick_turn_on_voice_assistant 0");
            Log.i(TAG, "disabled 0ms Digital Assistant trigger (restored=" + prev + ")");
            return true;
        }
    }
}
