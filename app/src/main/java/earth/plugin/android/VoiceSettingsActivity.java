package earth.plugin.android;

import android.app.Activity;
import android.app.role.RoleManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.provider.Settings;
import android.service.voice.VoiceInteractionService;
import android.content.Intent;
import earth.plugin.portal.BuildConfig;
import android.os.*;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import earth.plugin.portal.R;
import android.text.InputType;
import android.view.*;
import android.widget.*;

import java.util.concurrent.*;
import org.json.*;

public final class VoiceSettingsActivity extends Activity implements GoogleSignInFlow.Host {
    private final PluginApi api=new PluginApi();
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private SessionStore store;
    private JSONObject account;
    private LinearLayout root;
    private TextView status;
    private boolean busy;
    private String mode="", dial="+91", phone="";
    private int screen;
    private GoogleSignInFlow googleFlow;
    private boolean phoneEntry;
    private DeviceEnrollmentPanel enrollment;
    private boolean reviewingSetup;
    private TextView lockedVoiceStatus;


    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        store=new SessionStore(this);

        try { account=store.read(); } catch(Exception e){ account=new JSONObject(); }
        if(state!=null){phoneEntry=state.getBoolean("phoneEntry");mode=state.getString("mode","");dial=state.getString("dial","+91");phone=state.getString("phone","");}
        googleFlow = (GoogleSignInFlow) getLastNonConfigurationInstance();
        if (googleFlow != null) {
            googlePage();
            googleFlow.attach(this);
        } else if (state != null && state.getInt("screen") == 4 && (!token().isEmpty() || !getIntent().getBooleanExtra("signIn", false))) {
            showEnrollment(state.getBoolean("reviewingSetup"));
        } else if (getIntent().getBooleanExtra("signIn", false)) {
            if (token().isEmpty()) login(); else profile();
        } else if (state != null && state.getInt("screen") == 1 && token().isEmpty()) login();
        else voiceSettings();
    }
    @Override protected void onSaveInstanceState(Bundle b) {
        if (screen == 4) b.putBoolean("reviewingSetup", reviewingSetup);
        super.onSaveInstanceState(b); b.putBoolean("phoneEntry",phoneEntry); b.putInt("screen",screen); b.putString("mode",mode); b.putString("dial",dial); b.putString("phone",phone);
    }
    @Override public Object onRetainNonConfigurationInstance() {
        if (googleFlow != null) googleFlow.detach();
        return googleFlow;
    }
    @Override protected void onDestroy(){
        if (googleFlow != null && isChangingConfigurations()) googleFlow.detach();
        else cancelGoogle();
        io.shutdownNow();
        super.onDestroy();
    }
    @Override protected void onResume() {
        super.onResume();
        if (screen == 4) refreshEnrollment();
        if (screen == 3) refreshLockedVoiceStatus();
    }
    @Override public void onRequestPermissionsResult(int n,String[] p,int[] r){
        super.onRequestPermissionsResult(n,p,r);
        if(n==DeviceEnrollment.REQUEST_PERMISSION && screen==4) refreshEnrollment();
        if(n==22 && r.length>0 && r[0]==PackageManager.PERMISSION_GRANTED) selectAssistant();

    }
    private String token(){return account.optString("token");}

    private int dp(int value){return Math.round(value*getResources().getDisplayMetrics().density);}
    private void page(int id,String title){
        screen=id;
        ScrollView scroll=new ScrollView(this); scroll.setFillViewport(true);scroll.setFitsSystemWindows(true);
        root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(dp(22),dp(24),dp(22),dp(24));
        scroll.setBackgroundColor(Color.WHITE);
        if (id != 3) {
            FrameLayout column = new FrameLayout(this) {
                @Override protected void onMeasure(int widthSpec, int heightSpec) {
                    getChildAt(0).getLayoutParams().width = Math.min(dp(480), MeasureSpec.getSize(widthSpec));
                    super.onMeasure(widthSpec, heightSpec);
                }
            };
            column.addView(root, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
            scroll.addView(column);
        } else scroll.addView(root);
        setContentView(scroll);
        TextView heading = text(title,26);
        if (id != 3) {
            heading.setTextAppearance(R.style.PluginAccountTitle);
            heading.setPadding(0, dp(12), 0, dp(20));
            if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        }
        status=text("",16); status.setVisibility(View.GONE); status.setTextColor(getColor(R.color.account_muted));
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    }
    private TextView text(String value,int size){
        TextView field=new TextView(this);
        if (screen != 3) field.setTextAppearance(R.style.PluginAccountBody);
        field.setTextColor(getColor(R.color.ink));field.setTextSize(size);
        field.setText(value);field.setPadding(0,dp(6),0,dp(6));root.addView(field);return field;
    }
    private EditText field(String hint,String value,int type) {
        EditText input=new EditText(this);input.setSingleLine(true);input.setInputType(type);
        input.setId(View.generateViewId());
        text(hint,14).setLabelFor(input.getId());
        input.setTextAppearance(R.style.PluginAccountBody);
        input.setText(value);input.setMinHeight(dp(48));root.addView(input);return input;
    }
    private Button button(String label, Runnable action) { return button(label, action, false); }
    private Button button(String label,Runnable action,boolean primary){
        Button b=new Button(this);b.setAllCaps(false);b.setText(label);b.setOnClickListener(v->action.run());
        if (screen != 3) {
            b.setTextAppearance(R.style.PluginAccountBody);
            b.setSingleLine(false);
            b.setMaxLines(Integer.MAX_VALUE);
            b.setEllipsize(null);
            b.setMinHeight(dp(52));
            b.setPadding(dp(16),dp(12),dp(16),dp(12));
            b.setStateListAnimator(null);
            b.setBackgroundTintList(null);
            b.setBackgroundResource(primary ? R.drawable.account_button_primary : R.drawable.account_button);
            b.setTextColor(getColor(primary ? R.color.account_on_primary : R.color.ink));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1,-2);
            params.setMargins(0,dp(5),0,dp(5));
            root.addView(b,params);
        } else root.addView(b);
        return b;
    }
    interface Result<T>{void accept(T value) throws Exception;}
    private Button primaryButton(String label,Runnable action){ return button(label,action,true); }
    private void showStatus(String message){
        status.setText(message);
        status.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
    }
    private <T> void perform(Callable<T> call,Result<T> done){
        if(busy)return;
        busy=true;
        showStatus("Working…");
        io.execute(()->{try{
            T value=call.call();
            runOnUiThread(()->{if(isDestroyed())return;busy=false;try{done.accept(value);}catch(Exception e){error(e);}});
        }catch(Exception e){runOnUiThread(()->{if(!isDestroyed()){busy=false;error(e);}});}});
    }
    private void error(Exception e){
        if(e instanceof PluginApi.Failure && ((PluginApi.Failure)e).status==401 && !token().isEmpty()){
            // An expired account credential must leave the active device receipt available after reauthentication.
            cancelGoogle(); store.clear(); account = new JSONObject(); mode = ""; phoneEntry = false;
            login(); showStatus("Your session expired. Sign in again."); return;
        }
        showStatus(e.getLocalizedMessage()==null?"Request failed. Please retry.":e.getLocalizedMessage());
    }
    private void login(){
        page(1,"Sign in to Plugin");
        if (!phoneEntry && mode.isEmpty()) {
            Button provider = button("Continue with Google", this::googleLogin);
            Drawable mark = getDrawable(R.drawable.google_identity_mark);
            int width = dp(20);
            mark.setBounds(0, 0, width, Math.round((float)width * mark.getIntrinsicHeight() / mark.getIntrinsicWidth()));
            provider.setCompoundDrawablesRelative(mark, null, null, null);
            provider.setCompoundDrawablePadding(dp(10));
            primaryButton("Continue with phone", () -> { phoneEntry = true; login(); });
            button("Use my own model", () -> { startActivity(new Intent(this, PersonalModelActivity.class)); finish(); });
            return;
        }
        if(mode.isEmpty()){
            EditText cc=field("Country code",dial,InputType.TYPE_CLASS_PHONE);
            EditText number=field("Phone number",phone,InputType.TYPE_CLASS_PHONE);
            primaryButton("Send code",()->{if(busy)return;dial=cc.getText().toString().trim();phone=number.getText().toString().trim();
                perform(()->api.requestCode(dial,phone),m->{mode=m;login();});});
            button("Use another sign-in method", () -> { if (!busy) { phoneEntry = false; login(); } });
        }else{
            showStatus("Enter the code for "+dial+" "+phone);
            EditText code=field("Six-digit code","",InputType.TYPE_CLASS_NUMBER);
            primaryButton("Verify code",()->{String value=code.getText().toString();
                perform(()->api.verify(mode,dial,phone,value),this::signedIn);});
            button("Change number",()->{if(!busy){mode="";login();}});
        }
    }
    private void signedIn(String token) throws Exception {
        JSONObject session = PluginApi.object("token", token);
        store.write(session);
        account = session;
        mode = "";
        phoneEntry = false;
        profile();
    }

    private void cancelGoogle() {
        if (googleFlow != null) googleFlow.cancel();
        googleFlow = null;
    }

    private void googlePage() {
        page(1, "Continue with Google");
        showStatus("Choose a Google account on this device.");
        button("Cancel", () -> { cancelGoogle(); login(); });
    }

    private void googleLogin() {
        if (googleFlow != null) return;
        if (BuildConfig.GOOGLE_SERVER_CLIENT_ID.isEmpty()) {
            showStatus("Google sign-in is unavailable for this backend. Continue with phone.");
            return;
        }
        googlePage();
        googleFlow = new GoogleSignInFlow(api, task -> new Thread(task, "plugin-google-signin").start(),
                new Handler(Looper.getMainLooper())::post);
        googleFlow.attach(this);
        NativeGoogleCredential.choose(this, BuildConfig.GOOGLE_SERVER_CLIENT_ID, googleFlow);
    }

    @Override public void googleFinished(String token) {
        cancelGoogle();
        try { signedIn(token); } catch (Exception failed) { login(); error(failed); }
    }

    @Override public void googleFailed(boolean cancelled) {
        cancelGoogle();
        login();
        if (!cancelled) showStatus("Google sign-in did not finish. Try again or continue with phone.");
    }
    private void profile(){
        page(2,"Plugin");
        button("Retry sign-in check",()->{if(!busy)profile();});
        button("Sign out",()->{if(!busy)logout();});
        final String jwt=token();
        perform(()->api.nameComplete(jwt),complete->{
            if (!complete) name();
            else showEnrollment(false);
        });
    }
    private void showEnrollment(boolean reviewDeferred) {
        reviewingSetup = reviewDeferred;
        page(4, getString(R.string.device_setup_title));
        View panel = getLayoutInflater().inflate(R.layout.device_enrollment, root, false);
        root.addView(panel);
        enrollment = new DeviceEnrollmentPanel(panel, DeviceEnrollment.steps(this), this::refreshEnrollment);
        enrollment.setReviewDeferred(reviewDeferred);
        button(getString(R.string.device_setup_later), this::leaveEnrollment);
        refreshEnrollment();
    }

    @Override public void onBackPressed() {
        if (screen == 4) leaveEnrollment();
        else super.onBackPressed();
    }

    private void refreshEnrollment() {
        if (enrollment == null) return;
        if (enrollment.refresh()) {
            showStatus("");
            return;
        }
        if (reviewingSetup) {
            showStatus(getString(R.string.device_setup_ready));
        } else leaveEnrollment();
    }

    private void leaveEnrollment() {
        enrollment = null;
        if (getIntent().getBooleanExtra("signIn", false)) {
            setResult(RESULT_OK);
            finish();
        } else voiceSettings();
    }

    private void name(){
        page(2,"Your name");
        EditText first=field("First name","",InputType.TYPE_CLASS_TEXT);
        EditText last=field("Last name","",InputType.TYPE_CLASS_TEXT);
        primaryButton("Continue",()->{String f=first.getText().toString().trim(),l=last.getText().toString().trim();
            perform(()->{api.saveName(token(),f,l);return true;},ignored->profile());});
    }
    private void configureVoice() {
        if (getSystemService(android.app.KeyguardManager.class).isDeviceLocked()) return;
        boolean enabled=getSharedPreferences("speech",0).getBoolean("enabled",false);
        new android.app.AlertDialog.Builder(this).setTitle("Locked-phone voice")
            .setMessage("Use the Android assistant gesture to speak while locked. Anyone nearby can give Plugin commands and hear replies. "
                + "Your speech provider may process voice online. English can retry on this phone."
                + " Stop ends listening. Unlock to handle approval requests.")
            .setNegativeButton("Cancel",null)
            .setNeutralButton(enabled?"Disable":null,(d,w)->{
                getSharedPreferences("speech",0).edit().putBoolean("enabled",false).apply();
                refreshLockedVoiceStatus();
            })
            .setPositiveButton("Set up assistant",(d,w)->{
                SpeechEngine.rememberSystemProvider(this);
                if(checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){
                    requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO},22);
                } else selectAssistant();
            }).show();
    }
    private void selectAssistant() {
        getSharedPreferences("speech",0).edit().putBoolean("enabled",true).apply();
        refreshLockedVoiceStatus();
        if (assistantSelected(this)) return;
        try {
            startActivity(assistantSelectionIntent(this));
        } catch (ActivityNotFoundException unavailable) {
            showStatus("Open Android Settings, then Default apps, to choose your assistant.");
        }
    }

    static Intent assistantSelectionIntent(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            RoleManager roles = context.getSystemService(RoleManager.class);
            if (roles != null && roles.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
                return roles.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT);
            }
        }
        return new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS);
    }

    private static boolean assistantSelected(Context context) {
        return VoiceInteractionService.isActiveService(context, new ComponentName(context, PluginAssistant.class));
    }

    private void refreshLockedVoiceStatus() {
        if (lockedVoiceStatus == null) return;
        boolean enabled = getSharedPreferences("speech",0).getBoolean("enabled",false);
        lockedVoiceStatus.setVisibility(enabled ? View.VISIBLE : View.GONE);
        if (!enabled) return;
        if (!assistantSelected(this)) {
            lockedVoiceStatus.setText("Choose Plugin as your Android assistant to use voice while locked.");
        } else if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            lockedVoiceStatus.setText("Allow microphone access to use voice while locked.");
        } else {
            lockedVoiceStatus.setText("Use your Android assistant gesture to speak while locked.");
        }
    }
    private void logout(){
        getSharedPreferences("speech",0).edit().remove("hosted").apply();
        stopService(new android.content.Intent(this, VoiceSessionService.class));
        PortalJobTransport.INSTANCE.clear(this);
        earth.plugin.portal.config.ConfigManager.Companion.getInstance(this).clearActivePortalTask();
        NativeGoogleCredential.clear(this);
        cancelGoogle();store.clear();account=new JSONObject();mode="";phone="";phoneEntry=false;voiceSettings();
    }
    private void voiceSettings(){
        page(3,"Voice settings");
        button(getString(R.string.device_setup_title), () -> showEnrollment(true));
        button("Locked-phone voice", this::configureVoice);
        lockedVoiceStatus = text("", 16);
        refreshLockedVoiceStatus();
        android.widget.CheckBox hosted=new android.widget.CheckBox(this);
        hosted.setText("Use Ollama if system speech fails. After the next beep, the new recording is sent to Ollama for transcription through Plugin.");
        hosted.setChecked(getSharedPreferences("speech",0).getBoolean("hosted",false));
        hosted.setOnCheckedChangeListener((button,checked)->getSharedPreferences("speech",0).edit().putBoolean("hosted",checked).apply());
        hosted.setEnabled(!token().isEmpty());
        root.addView(hosted);
        if (token().isEmpty()) button("Sign in to Plugin", this::login);
        button("Speak a task", () -> {
            if (!getSharedPreferences("speech",0).getBoolean("enabled",false) || !assistantSelected(this)
                    || checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                configureVoice();
            } else {
                VoiceSessionService.begin(this);
            }
        });
        if (!token().isEmpty()) button("Sign out of Plugin",this::logout);
    }
}
