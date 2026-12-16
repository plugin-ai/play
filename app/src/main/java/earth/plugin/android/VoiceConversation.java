package earth.plugin.android;

import android.Manifest;
import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.media.*;
import android.os.*;
import android.speech.*;
import android.speech.tts.*;
import android.view.WindowManager;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;

final class VoiceConversation {
    private final VoiceTurns turns=new VoiceTurns();
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Locale language=Locale.getDefault();
    private final MoonshineSpeech moonshine=new MoonshineSpeech();
    private final ExecutorService worker=new ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,new LinkedBlockingQueue<>()){
        @Override protected void terminated(){moonshine.release();}
    };
    private SpeechRecognizer recognizer;
    private TextToSpeech speaker;
    private PortalVoiceTask exchange;
    private boolean personal;
    private ToneGenerator cue;
    private AudioManager audio;
    private AudioFocusRequest focus;
    private volatile boolean ended;
    private boolean finishAfterPlayback;
    private String hostedToken;
    private enum Capture { SYSTEM, DEVICE, HOSTED }
    private Capture capture=Capture.SYSTEM;
    private final PluginApi api=new PluginApi();
    private boolean hostedAllowed(){
        if (ended || hostedToken == null || hostedToken.isEmpty()
                || !context.getSharedPreferences("speech",0).getBoolean("hosted",false)) return false;
        try { return hostedToken.equals(new SessionStore(context).read().optString("token")); }
        catch (Exception unavailable) { return false; }
    }
    private final Runnable timeout=()->end("Voice session timed out.");
    private final BroadcastReceiver unplugged=new BroadcastReceiver(){
        @Override public void onReceive(Context c,Intent intent){end("Audio disconnected.");}
    };
    private boolean registered;
    private final Context context;
    private final java.util.function.Consumer<String> display;
    private final Runnable close;
    private PowerManager.WakeLock wake;
    VoiceConversation(Context context, java.util.function.Consumer<String> display, Runnable close) {
        this.context=context;this.display=display;this.close=close;
    }
    private void status(String value) {
        android.util.Log.i("PluginVoice",value);
        display.accept(value);
    }
    void start() {
        if (!context.getSharedPreferences("speech",0).getBoolean("enabled",false)
                || context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED) {
            end("Unlock and set up locked-phone voice in Plugin.");
            return;
        }
        try { personal = PersonalTasks.INSTANCE.enabled(context); if (!personal) exchange = new PortalVoiceTask(context); }
        catch(Exception unavailable) { end("Open Plugin to sign in and try again."); return; }
        if (!personal && context.getSharedPreferences("speech",0).getBoolean("hosted",false)) {
            try { hostedToken = new SessionStore(context).read().optString("token"); }
            catch (Exception unavailable) { android.util.Log.i("PluginVoice","Hosted speech unavailable."); }
        }
        try { cue=new ToneGenerator(AudioManager.STREAM_MUSIC,40); }
        catch(RuntimeException unavailable){ android.util.Log.w("PluginVoice","Listening cue unavailable."); }
        wake=context.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"Plugin:voice");
        wake.setReferenceCounted(false);
        audio=context.getSystemService(AudioManager.class);
        AudioAttributes attributes=new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
        focus=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener(change->{if(change<0)end("Audio interrupted.");}).build();

        context.registerReceiver(unplugged,new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));registered=true;
        holdAudioWindow(15_000);
        speaker=new TextToSpeech(context,result->main.post(()->{
            if(ended)return;
            if(result!=TextToSpeech.SUCCESS || speaker.setLanguage(Locale.getDefault())<0){end("Voice playback is unavailable.");return;}
            speaker.setAudioAttributes(attributes);
            speaker.setOnUtteranceProgressListener(new UtteranceProgressListener(){
                public void onStart(String id){ main.post(()->{
                    if (!ended && id != null && turns.playing(playbackTurn(id))) holdAudioWindow(300_000);
                }); }
                public void onError(String id){ main.post(()->end("Voice playback failed.")); }
                public void onDone(String id){ main.post(()->{
                    if(!ended && id!=null && id.indexOf('/')<0 && turns.playbackDone(playbackTurn(id))){
                        audio.abandonAudioFocusRequest(focus);
                        if (finishAfterPlayback) end("Conversation ended."); else listen();
                    }
                }); }
            });
            listen();
        }));
    }
    private void listen(){
        if(ended)return;
        holdAudioWindow(30_000);
        long id=turns.listen();
        if(capture==Capture.SYSTEM)listen(id);else record(id,capture);
    }
    private void listen(final long id){
        if(ended || !turns.listening(id))return;
        int mode = audio.getMode();
        if (mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION
                || (Build.VERSION.SDK_INT >= 30 && mode == AudioManager.MODE_CALL_SCREENING)) {
            end("Microphone in use by a call. Try again after the call.");
            return;
        }
        try{
            recognizer=SpeechEngine.create(context);
            recognizer.setRecognitionListener(new RecognitionListener(){
                public void onReadyForSpeech(Bundle b){if(turns.listening(id)){status("Listening…");if(cue!=null)cue.startTone(ToneGenerator.TONE_PROP_BEEP,90);}}
                public void onBeginningOfSpeech(){}
                public void onRmsChanged(float v){}
                public void onBufferReceived(byte[] bytes){}
                public void onEndOfSpeech(){if(turns.listening(id))status("Recognizing…");}
                public void onPartialResults(Bundle b){}
                public void onEvent(int e,Bundle b){}
                public void onError(int e){
                    if(!turns.listening(id))return;
                    if(e==SpeechRecognizer.ERROR_NO_MATCH || e==SpeechRecognizer.ERROR_SPEECH_TIMEOUT){
                        repeatUnheard(id);
                    }else if(e==SpeechRecognizer.ERROR_TOO_MANY_REQUESTS){
                        retry(id,true);
                    }else if(e==SpeechRecognizer.ERROR_NETWORK || e==SpeechRecognizer.ERROR_NETWORK_TIMEOUT ||
                             e==SpeechRecognizer.ERROR_SERVER || e==SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
                             e==SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED || e==SpeechRecognizer.ERROR_SERVER_DISCONNECTED){
                        retry(id,true);
                    }else{
                        end("Voice input ended ("+e+").");
                    }
                }
                public void onResults(Bundle b){
                    if(!turns.listening(id))return;
                    ArrayList<String> words=b==null?null:b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    String finalText=words==null||words.isEmpty()?"":words.get(0);
                    if(!turns.finalResult(id,finalText)){repeatUnheard(id);return;}
                    releaseMic();waitForAnswer(id,finalText);
                }
            });
            Intent input=new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            input.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            input.putExtra(RecognizerIntent.EXTRA_LANGUAGE,language.toLanguageTag());
            recognizer.startListening(input);
        }catch(SecurityException e){end("Microphone permission is unavailable.");}
        catch(IllegalStateException e){retry(id,true);}
        catch(RuntimeException e){end("Voice input is unavailable.");}
    }
    private void repeatUnheard(long id){
        retry(id,false);
    }
    private void retry(long id,boolean providerUnavailable){
        long next=turns.retryListening(id);
        if(next==0){end("No speech recognized.");return;}
        releaseMic();
        if(MoonshineSpeech.supports(language)){
            capture=Capture.DEVICE;
            record(next,capture);
            return;
        }
        if(!hostedAllowed()){
            if(providerUnavailable){end("Speech service unavailable.");return;}
            status("Please repeat after the beep.");
            main.post(()->listen(next));
            return;
        }
        status("Checking hosted speech…");
        worker.execute(()->{
            boolean available=false;
            try{available=api.hostedSpeechReady(hostedToken);}catch(Exception e){
                android.util.Log.i("PluginVoice","Hosted speech unavailable.");
            }
            final boolean useHosted=available;
            main.post(()->{
                if(ended || !turns.listening(next))return;
                if(useHosted && hostedAllowed()){
                    capture=Capture.HOSTED;
                    record(next,capture);
                }else if(providerUnavailable){end("Speech service unavailable.");}
                else{status("Please repeat after the beep.");listen(next);}
            });
        });
    }
    private void record(long id,Capture route){
        boolean hosted=route==Capture.HOSTED;
        if(!turns.listening(id))return;
        if(hosted && !hostedAllowed()){end("Hosted speech is off.");return;}
        int mode=audio.getMode();
        if(mode!=AudioManager.MODE_NORMAL){end("Audio is busy.");return;}
        holdAudioWindow(30_000);
        worker.execute(()->{
            try{
                SpeechAudio clip=SpeechAudio.record(()->main.post(()->{
                    if(!ended && turns.listening(id)){
                        status(hosted?"Listening with Ollama…":"Listening on device…");
                        if(cue!=null)cue.startTone(ToneGenerator.TONE_PROP_BEEP,90);
                    }
                }));
                if(Thread.currentThread().isInterrupted() || ended || (hosted && !hostedAllowed()))return;
                String text=hosted?api.transcribe(hostedToken,clip.wav()):moonshine.transcribe(context.getAssets(),clip);
                if(ended || (hosted && !hostedAllowed()))return;
                main.post(()->{
                    if(ended || !turns.listening(id))return;
                    if(!turns.finalResult(id,text)){end("No speech recognized.");return;}
                    waitForAnswer(id,text);
                });
            }catch(Exception | LinkageError e){
                android.util.Log.w("PluginVoice","Speech capture "+route+" failed: "+e.getClass().getSimpleName());
                main.post(()->{if(!ended && turns.listening(id))end("Speech recognition ended.");});
            }
        });
    }
    private void waitForAnswer(long id,String text){
        releaseAudioWindow();
        status("Waiting for agent…");
        worker.execute(()->{
            try{String reply = personal ? PersonalTasks.INSTANCE.submit(context,text,false).get() : exchange.answer(text);main.post(()->play(id,reply));}
            catch(VoiceAdmissionNotice notice){main.post(()->{
                finishAfterPlayback=true;
                play(id,notice.getMessage());
            });}
            catch(java.io.IOException e){main.post(()->end(e.getMessage()));}
            catch(Exception e){main.post(()->end("Open Plugin to review this task."));}
        });
    }
    private void play(long id,String reply){
        if(ended || !turns.speak(id))return;
        if(audio.requestAudioFocus(focus)!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED){end("Audio is busy.");return;}
        status(finishAfterPlayback ? "Speaking task status…" : "Speaking…");
        holdAudioWindow(300_000);
        int limit=TextToSpeech.getMaxSpeechInputLength();
        for(int from=0;from<reply.length();){
            int to=Math.min(from+limit,reply.length());
            if(to<reply.length() && Character.isHighSurrogate(reply.charAt(to-1)))to--;
            String key=to==reply.length()?Long.toString(id):id+"/"+from;
            if(speaker.speak(reply.substring(from,to),TextToSpeech.QUEUE_ADD,null,key)==TextToSpeech.ERROR){
                end("Voice playback failed.");return;
            }
            from=to;
        }
    }
    private static long playbackTurn(String key) {
        int chunk = key.indexOf('/');
        return Long.parseLong(chunk < 0 ? key : key.substring(0, chunk));
    }

    private void holdAudioWindow(long millis) {
        main.removeCallbacks(timeout);
        wake.acquire(millis);
        main.postDelayed(timeout, millis);
    }

    private void releaseAudioWindow() {
        main.removeCallbacks(timeout);
        if (wake != null && wake.isHeld()) wake.release();
    }

    private void releaseMic(){if(recognizer!=null){recognizer.destroy();recognizer=null;}}
    private void end(String message){
        if(ended)return;
        ended=true;turns.stop();main.removeCallbacksAndMessages(null);releaseMic();worker.shutdownNow();
        if(speaker!=null){speaker.stop();speaker.shutdown();speaker=null;}
        if(focus!=null){audio.abandonAudioFocusRequest(focus);focus=null;}
        if(registered){context.unregisterReceiver(unplugged);registered=false;}
        if(cue!=null){cue.release();cue=null;}
        releaseAudioWindow();
        status(message);
        main.postDelayed(close,3500);
    }
    void shutdown(){
        end("Conversation ended.");
        main.removeCallbacksAndMessages(null);
    }
}
