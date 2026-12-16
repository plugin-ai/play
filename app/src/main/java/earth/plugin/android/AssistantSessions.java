package earth.plugin.android;

import android.os.Bundle;
import android.service.voice.*;

public final class AssistantSessions extends VoiceInteractionSessionService {
    @Override public VoiceInteractionSession onNewSession(Bundle args) {
        return new VoiceInteractionSession(this) {
            @Override public void onShow(Bundle args,int flags){
                setUiEnabled(false);
                super.onShow(args,flags);
                VoiceSessionService.begin(getContext());
                finish();
            }
        };
    }
}
