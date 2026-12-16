package earth.plugin.android;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.*;
import android.speech.*;
import android.widget.EditText;
import java.util.ArrayList;
import java.util.Locale;

public final class Dictation {
    public interface Presentation { void state(boolean active, boolean recording, String message); }
    private final android.app.Activity activity;
    private final Presentation ui;
    private final VoiceDraft draft = new VoiceDraft();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private SpeechRecognizer recognition;
    private Thread bundledCapture;
    private java.util.concurrent.atomic.AtomicBoolean finishCapture;
    private DictationSource source;
    private EditText editor;
    private long attempt;
    private boolean permissionPending;
    private final Runnable deadline = () -> fail("Voice input timed out. Try again.");

    public Dictation(android.app.Activity activity, Presentation ui) { this.activity=activity; this.ui=ui; }
    public void start(EditText input) {
        if (permissionPending || editor!=null) return;
        source = DictationSource.available(SpeechEngine.local(activity), MoonshineSpeech.supports(Locale.getDefault()));
        if (source == DictationSource.UNAVAILABLE) {
            ui.state(false,false,"On-device dictation is unavailable on this phone. You can type your command.");
            return;
        }
        editor=input;
        attempt=draft.start(input.getText().toString(),input.getSelectionStart(),input.getSelectionEnd());
        input.setEnabled(false);
        if(activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED) {
            permissionPending=true;
            ui.state(true,false,"Waiting for microphone permission…");
            activity.requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},21);
        } else listen();
    }
    public void permission(boolean granted) {
        permissionPending=false;
        if(editor==null) return;
        if(granted) listen(); else fail("Microphone access was declined. You can still type.");
    }
    private void listen() {
        final long id=attempt;
        if (source == DictationSource.BUNDLED) {
            listenBundled(id);
            return;
        }
        try {
            recognition=SpeechRecognizer.createOnDeviceSpeechRecognizer(activity);
            recognition.setRecognitionListener(new RecognitionListener(){
                public void onReadyForSpeech(Bundle b){if(draft.current(id)) ui.state(true,true,"Listening…");}
                public void onBeginningOfSpeech(){}
                public void onRmsChanged(float level){}
                public void onBufferReceived(byte[] b){}
                public void onEndOfSpeech(){if(draft.current(id)) transcribing();}
                public void onPartialResults(Bundle b){}
                public void onEvent(int n, Bundle b){}
                public void onError(int error) {
                    if(draft.current(id)) fail(error==SpeechRecognizer.ERROR_NO_MATCH || error==SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                        ? "No speech recognized. Try again." : "Speech recognition is unavailable. You can type or retry.");
                }
                public void onResults(Bundle data) {
                    if(!draft.current(id)) return;
                    ArrayList<String> words=data==null?null:data.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    finish(id, words == null || words.isEmpty() ? "" : words.get(0));
                }
            });
            Intent intent=new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE,Locale.getDefault().toLanguageTag());
            intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS,false);
            ui.state(true,false,"Starting microphone…");
            handler.postDelayed(deadline,60000);
            recognition.startListening(intent);
        } catch(RuntimeException e) { fail("Could not start dictation. You can type or retry."); }
    }
    private void finish(long id, String words) {
        if (!draft.current(id)) return;
        EditText target = editor;
        VoiceDraft.Edit edit = draft.finish(id, words);
        release();
        if (edit == null) {
            ui.state(false, false, "No speech recognized. Try again.");
            return;
        }
        target.setText(edit.text);
        target.requestFocus();
        target.setSelection(edit.caret);
        ui.state(false, false, "Review your draft, then send.");
    }

    private void listenBundled(long id) {
        java.util.concurrent.atomic.AtomicBoolean stop = new java.util.concurrent.atomic.AtomicBoolean();
        finishCapture = stop;
        ui.state(true, false, "Starting microphone…");
        handler.postDelayed(deadline, 60000);
        bundledCapture = new Thread(() -> {
            MoonshineSpeech recognizer = new MoonshineSpeech();
            try {
                SpeechAudio clip = SpeechAudio.record(() -> handler.post(() -> {
                    if (draft.current(id)) ui.state(true, true, "Listening…");
                }), stop::get);
                if (Thread.currentThread().isInterrupted()) return;
                handler.post(() -> {
                    if (draft.current(id)) ui.state(true, false, "Transcribing…");
                });
                String text = recognizer.transcribe(activity.getAssets(), clip);
                handler.post(() -> finish(id, text));
            } catch (Exception | LinkageError failure) {
                handler.post(() -> {
                    if (draft.current(id)) fail("No transcript available. You can type or retry.");
                });
            } finally {
                recognizer.release();
            }
        }, "plugin-draft-dictation");
        bundledCapture.start();
    }

    private void transcribing() {
        handler.removeCallbacks(deadline);
        handler.postDelayed(deadline,12000);
        ui.state(true,false,"Transcribing…");
    }
    public void stop() {
        if (finishCapture != null) {
            finishCapture.set(true);
            ui.state(true, false, "Transcribing…");
        } else if (recognition != null) {
            transcribing();
            recognition.stopListening();
        }
    }
    public void cancel() { if(editor!=null) fail("Dictation cancelled."); }
    private void fail(String message) { draft.cancel(); release(); ui.state(false,false,message); }
    private void release() {
        handler.removeCallbacks(deadline);
        if (bundledCapture != null) { bundledCapture.interrupt(); bundledCapture = null; }
        finishCapture = null;
        if(recognition!=null){recognition.cancel(); recognition.destroy(); recognition=null;}
        if(editor!=null) editor.setEnabled(true);
        editor=null;
    }
}
