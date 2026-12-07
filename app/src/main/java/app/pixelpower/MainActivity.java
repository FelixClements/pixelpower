package app.pixelpower;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Bundle;
import android.provider.Settings;
import android.view.WindowInsetsController;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import rikka.shizuku.Shizuku;

/** Setup screen: service/Shizuku status, on/off switch, options, and preview button. */
public class MainActivity extends Activity {
    private TextView info;
    private Switch assistSwitch;
    private Switch replaceSwitch;
    private Switch confirmSwitch;
    private Switch dryRunSwitch;

    private final Shizuku.OnRequestPermissionResultListener permListener =
            (code, result) -> runOnUiThread(this::refresh);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        super.onCreate(savedInstanceState);
        Ui.init(this);
        int pad = Ui.dp(24);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad * 3, pad, pad * 4);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars());
            v.setPadding(pad, Math.max(pad * 2, bars.top + pad), pad, bars.bottom + pad * 2);
            return insets;
        });

        TextView title = new TextView(this);
        title.setText("Pixel Power");
        title.setTextSize(28);
        title.setTypeface(Ui.font(500));
        root.addView(title);

        info = new TextView(this);
        info.setTextSize(15);
        info.setPadding(0, pad, 0, pad);
        root.addView(info);

        assistSwitch = new Switch(this);
        assistSwitch.setText("Long-press Power via Digital Assistant (0ms ColorOS)");
        assistSwitch.setTextSize(16);
        assistSwitch.setPadding(0, Ui.dp(8), 0, Ui.dp(8));
        root.addView(assistSwitch);

        replaceSwitch = new Switch(this);
        replaceSwitch.setText("Replace ColorOS power menu");
        replaceSwitch.setTextSize(16);
        replaceSwitch.setPadding(0, Ui.dp(8), 0, Ui.dp(8));
        root.addView(replaceSwitch);

        confirmSwitch = new Switch(this);
        confirmSwitch.setText("Confirm before Power off / Restart");
        confirmSwitch.setTextSize(16);
        confirmSwitch.setPadding(0, Ui.dp(8), 0, Ui.dp(8));
        root.addView(confirmSwitch);

        dryRunSwitch = new Switch(this);
        dryRunSwitch.setText("Dry-run mode (log actions instead of running)");
        dryRunSwitch.setTextSize(16);
        dryRunSwitch.setPadding(0, Ui.dp(8), 0, Ui.dp(16));
        root.addView(dryRunSwitch);

        Button preview = new Button(this);
        preview.setText("Show power menu");
        preview.setOnClickListener(v -> {
            PowerService s = PowerService.instance;
            if (s != null) {
                s.showMenu(false);
            } else {
                Toast.makeText(this, "Enable Pixel Power accessibility service first", Toast.LENGTH_SHORT).show();
            }
        });
        root.addView(preview);

        Button shizuku = new Button(this);
        shizuku.setText("Grant Shizuku access");
        shizuku.setOnClickListener(v -> {
            try {
                Shizuku.requestPermission(1);
            } catch (Throwable t) {
                Toast.makeText(this, "Shizuku is not running", Toast.LENGTH_SHORT).show();
            }
        });
        root.addView(shizuku);

        Button setup = new Button(this);
        setup.setText("Finish setup with Shizuku");
        setup.setOnClickListener(v -> Shell.background(() -> {
            if (Shell.ready()) {
                String me = getPackageName() + "/" + PowerService.class.getName();
                String cur = Shell.exec("settings get secure enabled_accessibility_services");
                cur = cur == null ? "" : cur.trim();
                if (!cur.contains(me)) {
                    // Append, never overwrite: other accessibility services must stay enabled.
                    String next = cur.isEmpty() || cur.equals("null") ? me : cur + ":" + me;
                    Shell.exec("settings put secure enabled_accessibility_services '" + next + "'");
                    Shell.exec("settings put secure accessibility_enabled 1");
                }
                Shell.grantAll(getPackageName());
            }
            runOnUiThread(this::refresh);
            info.postDelayed(this::refresh, 1500);
        }));
        root.addView(setup);

        Button a11y = new Button(this);
        a11y.setText("Accessibility settings");
        a11y.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        root.addView(a11y);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);

        boolean night = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        if (!night && getWindow().getInsetsController() != null) {
            int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            getWindow().getInsetsController().setSystemBarsAppearance(light, light);
        }
        Shizuku.addRequestPermissionResultListener(permListener);
    }

    @Override
    protected void onDestroy() {
        Shizuku.removeRequestPermissionResultListener(permListener);
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        boolean running;
        boolean granted = false;
        try {
            running = Shizuku.pingBinder();
            granted = running && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            running = false;
        }
        String list = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        String me = new ComponentName(this, PowerService.class).flattenToString();
        boolean serviceEnabled = list != null && list.contains(me);
        boolean bound = PowerService.instance != null;
        String curAssist = Settings.Secure.getString(getContentResolver(), "assistant");
        boolean assistActive = curAssist != null && curAssist.startsWith(getPackageName() + "/")
                && Settings.System.getInt(getContentResolver(), "quick_turn_on_voice_assistant", 0) == 1;

        info.setText("Accessibility service: " + yes(serviceEnabled) + (bound ? " (running)" : "")
                + "\nShizuku running: " + yes(running) + ", access: " + yes(granted)
                + "\n0ms Digital Assistant trigger: " + yes(assistActive)
                + "\n\nHow to open:"
                + "\n• Long-press Power (0ms via Digital Assistant, or via Power menu interception)."
                + "\n• Press Power + Volume Up, Quick Settings tile (“Power menu”), or launcher shortcut."
                + "\n• External trigger intent: app.pixelpower.SHOW"
                + "\n\nLong-press Power off or Restart for Safe mode."
                + "\n\nFail-safe: nothing in ColorOS is disabled. Turn off the switches below or stop this app, and ColorOS's power menu works as normal.");

        assistSwitch.setOnCheckedChangeListener(null);
        assistSwitch.setChecked(assistActive);
        assistSwitch.setOnCheckedChangeListener((b, on) -> {
            if (!Shell.ready()) {
                Toast.makeText(this, "Grant Shizuku access first", Toast.LENGTH_SHORT).show();
                refresh();
                return;
            }
            Shell.background(() -> {
                Shell.setAssistantTrigger(this, on);
                runOnUiThread(this::refresh);
                info.postDelayed(this::refresh, 800);
            });
        });

        replaceSwitch.setOnCheckedChangeListener(null);
        replaceSwitch.setChecked(PowerService.replaceEnabled(this));
        replaceSwitch.setOnCheckedChangeListener((b, on) ->
                PowerService.prefs(this).edit().putBoolean("replace", on).apply());

        confirmSwitch.setOnCheckedChangeListener(null);
        confirmSwitch.setChecked(PowerService.confirmTap(this));
        confirmSwitch.setOnCheckedChangeListener((b, on) ->
                PowerService.prefs(this).edit().putBoolean("confirm", on).apply());

        dryRunSwitch.setOnCheckedChangeListener(null);
        dryRunSwitch.setChecked(PowerService.dryRun(this));
        dryRunSwitch.setOnCheckedChangeListener((b, on) ->
                PowerService.prefs(this).edit().putBoolean("dry_run", on).apply());
    }

    private static String yes(boolean b) {
        return b ? "yes" : "no";
    }
}
