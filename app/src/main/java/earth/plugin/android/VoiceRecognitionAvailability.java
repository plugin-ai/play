package earth.plugin.android;

import android.content.Intent;
import android.os.Bundle;
import android.os.RemoteException;
import android.speech.*;

/** Older Android assistant roles require a recognition provider in the assistant package. */
public final class VoiceRecognitionAvailability extends RecognitionService {
    private SpeechRecognizer delegate;
    interface Delivery { void run() throws RemoteException; }
    private void deliver(Delivery callback) {
        try { callback.run(); } catch (RemoteException disconnected) { release(); }
    }
    private void release() {
        if (delegate != null) { delegate.destroy(); delegate = null; }
    }
    @Override protected void onStartListening(Intent intent, Callback client) {
        try {
            delegate = SpeechEngine.create(this);
            delegate.setRecognitionListener(new RecognitionListener() {
                public void onReadyForSpeech(Bundle b){deliver(()->client.readyForSpeech(b));}
                public void onBeginningOfSpeech(){deliver(client::beginningOfSpeech);}
                public void onRmsChanged(float v){deliver(()->client.rmsChanged(v));}
                public void onBufferReceived(byte[] b){deliver(()->client.bufferReceived(b));}
                public void onEndOfSpeech(){deliver(client::endOfSpeech);}
                public void onError(int e){release();deliver(()->client.error(e));}
                public void onResults(Bundle b){release();deliver(()->client.results(b));}
                public void onPartialResults(Bundle b){deliver(()->client.partialResults(b));}
                public void onEvent(int e,Bundle b){}
            });
            delegate.startListening(intent);
        } catch (RuntimeException e) { release(); deliver(()->client.error(SpeechRecognizer.ERROR_CLIENT)); }
    }
    @Override protected void onStopListening(Callback c){if(delegate!=null)delegate.stopListening();}
    @Override protected void onCancel(Callback c){release();}
    @Override public void onDestroy(){release();super.onDestroy();}
}
