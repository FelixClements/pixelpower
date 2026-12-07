package app.pixelpower;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Quick Settings tile that collapses the shade and opens the Pixel power menu. */
public class PowerTileService extends TileService {
    @Override
    public void onStartListening() {
        Tile tile = getQsTile();
        if (tile != null) {
            tile.setState(PowerService.instance != null ? Tile.STATE_INACTIVE : Tile.STATE_UNAVAILABLE);
            tile.updateTile();
        }
    }

    @Override
    public void onClick() {
        Intent i = new Intent(this, ShowPowerMenuActivity.class)
                .setAction(ShowPowerMenuActivity.ACTION_SHOW)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (Build.VERSION.SDK_INT >= 34) {
            PendingIntent pi = PendingIntent.getActivity(
                    this, 0, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            startActivityAndCollapse(pi);
        } else {
            //noinspection deprecation
            startActivityAndCollapse(i);
        }
    }
}
