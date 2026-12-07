package app.pixelpower;

import android.content.Context;
import android.content.res.Configuration;

/**
 * Android 16 Material You palette for the Pixel power menu, adapting cleanly to light and dark
 * themes and wallpaper dynamic colour tokens.
 */
final class Pal {
    final boolean dark;
    final int card;
    final int button;
    final int onButton;
    final int label;
    final int subLabel;
    final int emergencyBg;
    final int emergencyFg;
    final int primary;
    final int onPrimary;
    final int pillBg;
    final int pillFg;
    final int scrim;
    final int ripple;
    final int outline;

    Pal(Context c) {
        dark = (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        if (dark) {
            card = c.getColor(android.R.color.system_surface_container_dark);
            button = c.getColor(android.R.color.system_surface_container_highest_dark);
            onButton = c.getColor(android.R.color.system_on_surface_dark);
            label = c.getColor(android.R.color.system_on_surface_dark);
            subLabel = c.getColor(android.R.color.system_on_surface_variant_dark);
            // Exact AOSP global_actions_lite_emergency_background & global_actions_lite_emergency_icon
            emergencyBg = 0xFFF85D4D;
            emergencyFg = 0xFF202124;
            primary = c.getColor(android.R.color.system_primary_dark);
            onPrimary = c.getColor(android.R.color.system_on_primary_dark);
            pillBg = c.getColor(android.R.color.system_surface_container_high_dark);
            pillFg = c.getColor(android.R.color.system_on_surface_dark);
            scrim = 0x66000000;
            ripple = 0x29FFFFFF;
            outline = c.getColor(android.R.color.system_outline_variant_dark);
        } else {
            card = c.getColor(android.R.color.system_surface_container_light);
            button = c.getColor(android.R.color.system_surface_container_highest_light);
            onButton = c.getColor(android.R.color.system_on_surface_light);
            label = c.getColor(android.R.color.system_on_surface_light);
            subLabel = c.getColor(android.R.color.system_on_surface_variant_light);
            emergencyBg = 0xFFDC362E;
            emergencyFg = 0xFFFFFFFF;
            primary = c.getColor(android.R.color.system_primary_light);
            onPrimary = c.getColor(android.R.color.system_on_primary_light);
            pillBg = c.getColor(android.R.color.system_surface_container_high_light);
            pillFg = c.getColor(android.R.color.system_on_surface_light);
            scrim = 0x42000000;
            ripple = 0x1F000000;
            outline = c.getColor(android.R.color.system_outline_variant_light);
        }
    }
}
