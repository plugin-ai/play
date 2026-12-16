package earth.plugin.android;

import android.content.Intent;
import android.service.voice.VoiceInteractionService;

public final class PluginAssistant extends VoiceInteractionService {
    @Override public void onLaunchVoiceAssistFromKeyguard() {
        VoiceSessionService.begin(this);
    }
}
