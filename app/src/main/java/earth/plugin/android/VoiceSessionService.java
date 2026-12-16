package earth.plugin.android;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;
import android.service.voice.VoiceInteractionService;

/** An assistant invocation owns one conversation; its window may disappear under keyguard. */
public final class VoiceSessionService extends Service {
    static final String STOP="earth.plugin.android.END_VOICE";
    private static final String CHANNEL="voice";
    private static final int ID=11;
    private VoiceConversation conversation;
    private NotificationManager notifications;
    static void begin(Context context){
        context.startForegroundService(new Intent(context,VoiceSessionService.class));
    }
    @Override public void onCreate(){
        super.onCreate();
        notifications=getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(CHANNEL,"Voice conversation",NotificationManager.IMPORTANCE_LOW));
    }
    private Notification notification(String state){
        Intent end=new Intent(this,VoiceSessionService.class).setAction(STOP);
        PendingIntent stop=PendingIntent.getService(this,0,end,PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Plugin voice").setContentText(state).setOnlyAlertOnce(true)
            .setOngoing(true).setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(new Notification.Action.Builder(null,"End conversation",stop).build()).build();
    }
    @Override public int onStartCommand(Intent intent,int flags,int id){
        if(intent==null || STOP.equals(intent.getAction()) || !VoiceInteractionService.isActiveService(this,new ComponentName(this,PluginAssistant.class))){
            stopSelf();return START_NOT_STICKY;
        }
        if(conversation!=null)return START_NOT_STICKY;
        Notification n=notification("Starting…");
        if(Build.VERSION.SDK_INT>=30)startForeground(ID,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        else startForeground(ID,n);
        conversation=new VoiceConversation(this,state->notifications.notify(ID,notification(state)),this::stopSelf);
        conversation.start();
        return START_NOT_STICKY;
    }
    @Override public void onDestroy(){
        if(conversation!=null)conversation.shutdown();
        stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent){return null;}
}
