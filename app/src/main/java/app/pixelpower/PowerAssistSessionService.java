package app.pixelpower;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.service.voice.VoiceInteractionSession;
import android.service.voice.VoiceInteractionSessionService;
import android.util.Log;

/**
 * Handles system assist invocations directly (0ms ColorOS power menu flash on long-press Power).
 * Forwards long-press Home (invocation_type=5) to Google / Gemini if installed.
 */
public class PowerAssistSessionService extends VoiceInteractionSessionService {
    private static final int INVOCATION_HOME_LONG_PRESS = 5;

    @Override
    public VoiceInteractionSession onNewSession(Bundle args) {
        return new Session(this);
    }

    private static final class Session extends VoiceInteractionSession {
        Session(Context context) {
            super(context);
        }

        @Override
        public void onCreate() {
            super.onCreate();
            // No session window needed — we draw our own TYPE_ACCESSIBILITY_OVERLAY PowerMenu.
            setUiEnabled(false);
        }

        @Override
        public void onShow(Bundle args, int showFlags) {
            super.onShow(args, showFlags);
            int invType = args != null ? args.getInt("invocation_type", 0) : 0;
            Log.i(Shell.TAG, "assist onShow: flags=" + showFlags + " invocation_type=" + invType
                    + " keys=" + (args != null ? args.keySet() : "null"));

            if (invType == INVOCATION_HOME_LONG_PRESS) {
                launchGoogleAssistant();
                hide();
                return;
            }

            PowerService s = PowerService.instance;
            if (s != null) {
                s.showMenuFromAssist();
            } else {
                try {
                    Intent i = new Intent(getContext(), ShowPowerMenuActivity.class)
                            .setAction(ShowPowerMenuActivity.ACTION_SHOW)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    getContext().startActivity(i);
                } catch (Throwable t) {
                    Log.w(Shell.TAG, "assist fallback startActivity failed", t);
                }
            }
            hide();
        }

        private void launchGoogleAssistant() {
            try {
                Intent i = new Intent(Intent.ACTION_VOICE_COMMAND)
                        .setPackage("com.google.android.googlequicksearchbox")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                getContext().startActivity(i);
            } catch (Throwable t) {
                Log.w(Shell.TAG, "forward to Google Assistant failed", t);
            }
        }
    }
}
