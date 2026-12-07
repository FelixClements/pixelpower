package app.pixelpower;

import android.service.voice.VoiceInteractionService;
import android.service.voice.VoiceInteractionSession;
import android.util.Log;

/**
 * Lightweight VoiceInteractionService so Pixel Power can hold Android's ASSISTANT role.
 * When ColorOS's power button long-press is set to Voice Assistant, holding the power key
 * invokes our session directly — ColorOS's OplusGlobalActionsDialog never opens (0ms flash).
 */
public class PowerAssistService extends VoiceInteractionService {
    @Override
    public void onReady() {
        super.onReady();
        // We don't need screen content or screenshots; disabling them skips AssistDisclosure edge flash
        // and avoids flattening the foreground view hierarchy on every power-button press.
        setDisabledShowContext(VoiceInteractionSession.SHOW_WITH_ASSIST
                | VoiceInteractionSession.SHOW_WITH_SCREENSHOT);
        Log.i(Shell.TAG, "PowerAssistService ready");
    }
}
