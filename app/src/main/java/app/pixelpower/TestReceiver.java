package app.pixelpower;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** adb-only (DUMP permission) hooks for safe verification and screenshots. */
public class TestReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        if (i == null || i.getAction() == null) {
            return;
        }
        PowerService s = PowerService.instance;
        switch (i.getAction()) {
            case "app.pixelpower.TEST_SHOW":
                if (s != null) {
                    s.showMenu(i.getBooleanExtra("dry_run", false));
                }
                break;
            case "app.pixelpower.TEST_HIDE":
                if (s != null) {
                    s.hideMenu();
                }
                break;
            case "app.pixelpower.TEST_TRIGGER_COLOROS":
                if (s != null) {
                    s.triggerSystemPowerDialog();
                }
                break;
            case "app.pixelpower.TEST_SET_DRY_RUN":
                PowerService.prefs(c).edit().putBoolean("dry_run", i.getBooleanExtra("on", false)).apply();
                break;
            case "app.pixelpower.TEST_SET_CONFIRM":
                PowerService.prefs(c).edit().putBoolean("confirm", i.getBooleanExtra("on", false)).apply();
                break;
            case "app.pixelpower.TEST_SET_ENABLED":
                PowerService.prefs(c).edit().putBoolean("replace", i.getBooleanExtra("on", true)).apply();
                break;
            default:
                break;
        }
    }
}
