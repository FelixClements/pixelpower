package app.pixelpower;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

/**
 * Exported trigger activity for opening the Pixel power menu from other apps (e.g. Pixel Shade's
 * footer power button), launcher shortcuts, or adb:
 *
 *   am start -a app.pixelpower.SHOW
 *
 * Optional boolean extra `dry_run` (default false) forces dry-run mode for that session.
 */
public class ShowPowerMenuActivity extends Activity {
    public static final String ACTION_SHOW = "app.pixelpower.SHOW";
    public static final String EXTRA_DRY_RUN = "dry_run";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        PowerService s = PowerService.instance;
        if (s != null) {
            boolean dry = getIntent() != null && getIntent().getBooleanExtra(EXTRA_DRY_RUN, false);
            s.showMenu(dry);
        } else {
            Toast.makeText(this, "Enable Pixel Power in Accessibility settings first", Toast.LENGTH_SHORT).show();
            startActivity(new Intent(this, MainActivity.class));
        }
        finish();
        overridePendingTransition(0, 0);
    }
}
