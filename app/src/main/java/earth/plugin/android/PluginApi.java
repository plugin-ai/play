package earth.plugin.android;

import earth.plugin.portal.BuildConfig;

import android.net.Uri;
import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;
import okhttp3.HttpUrl;

final class PluginApi implements GoogleSignInFlow.Identity {
    interface Connections { HttpsURLConnection open(URL url) throws IOException; }
    private final Connections connections;

    PluginApi() { this(url -> (HttpsURLConnection) url.openConnection()); }
    PluginApi(Connections connections) { this.connections = connections; }

    private static final String IDENTITY = BuildConfig.PLUGIN_IDENTITY;
    static final String RUNTIME = BuildConfig.PLUGIN_RUNTIME;
    static final class Failure extends IOException {
        final String code;
        final int status;
        Failure(int status, String code, String message) { super(message); this.code = code; this.status = status; }
    }

    static final class MissingSession extends IOException {
        MissingSession() { super("Sign in to Plugin to submit or review a task."); }
    }

    static boolean requiresSignIn(Throwable error) {
        return error instanceof MissingSession || (error instanceof Failure && ((Failure) error).status == 401);
    }

    static JSONObject object(Object... pairs) throws JSONException {
        JSONObject value = new JSONObject();
        for (int i=0; i<pairs.length; i+=2) value.put((String)pairs[i], pairs[i+1]);
        return value;
    }

    private JSONObject request(String url, String method, String token, JSONObject body) throws Exception {
        return request(url,method,token,body==null?null:body.toString().getBytes(StandardCharsets.UTF_8),"application/json");
    }
    private JSONObject request(String url,String method,String token,byte[] data,String contentType) throws Exception {
        return request(url, method, token, data, contentType, null, null);
    }
    private JSONObject request(String url,String method,String token,byte[] data,String contentType,String portalKey,Integer maxSteps) throws Exception {
        HttpsURLConnection c = connections.open(new URL(url));
        try {
            c.setConnectTimeout(12000);
            c.setReadTimeout(20000);
            c.setInstanceFollowRedirects(false);
            c.setRequestMethod(method);
            c.setRequestProperty("Accept","application/json");
            c.setRequestProperty("X-Plugin-Client","mobile");
            c.setRequestProperty("X-Plugin-Platform","android");
            if (portalKey != null) c.setRequestProperty("X-Plugin-Portal-Key",portalKey);
            if (maxSteps != null) c.setRequestProperty("X-Plugin-Portal-Max-Steps",maxSteps.toString());
            if (!token.isEmpty()) c.setRequestProperty("Authorization","Bearer " + token);
            if (data != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type",contentType);
                try (OutputStream out = c.getOutputStream()) { out.write(data); }
            }
            int status = c.getResponseCode();
            InputStream input = status >= 400 ? c.getErrorStream() : c.getInputStream();
            StringBuilder text = new StringBuilder();
            if (input != null) try (Reader reader = new InputStreamReader(input, StandardCharsets.UTF_8)) {
                char[] chars = new char[4096]; int count;
                while ((count=reader.read(chars)) != -1) {
                    text.append(chars,0,count);
                    if (text.length()>4_000_000) throw new IOException("Response is too large.");
                }
            }
            if (status < 200 || status >= 300) {
                JSONObject problem;
                try { problem = new JSONObject(text.toString()); } catch(JSONException e) { problem = new JSONObject(); }
                JSONObject nested = problem.optJSONObject("error");
                String code = problem.optString("code", nested == null ? problem.optString("error") : nested.optString("code"));
                throw new Failure(status,code,problem.optString("message",nested == null ? "Request failed ("+status+")." : nested.optString("message","Request failed.")));
            }
            return text.length()==0 ? new JSONObject() : new JSONObject(text.toString());
        } finally { c.disconnect(); }
    }

    JSONObject portalExchange(String jobId, String operation, String token, String portalKey, JSONObject body) throws Exception {
        if (!"claim".equals(operation) && !"result".equals(operation)) throw new IllegalArgumentException("Unknown Portal operation.");
        return request(RUNTIME+"/jobs/"+Uri.encode(jobId)+"/portal/"+operation,"POST",token,
            body.toString().getBytes(StandardCharsets.UTF_8),"application/json",portalKey,null);
    }
    static String admissionUrl(String agentId) {
        if (agentId == null) return RUNTIME + "/agents";
        if (agentId.trim().isEmpty()) throw new IllegalArgumentException("Conversation ID is empty.");
        return HttpUrl.get(RUNTIME).newBuilder().addPathSegment("agents").addPathSegment(agentId)
                .addPathSegment("messages").build().toString();
    }

    static JSONObject admissionBody(String agentId, String sentence, String requestId) throws JSONException {
        JSONObject target = agentId == null ? object("type", "NEW_AGENT")
                : object("type", "EXISTING_AGENT", "agentId", agentId);
        return object("target", target, "sentence", sentence, "clientRequestId", requestId);
    }

    JSONObject admit(String token, String sentence, String requestId, String portalKey, int maxSteps, String agentId) throws Exception {
        JSONObject body = admissionBody(agentId, sentence, requestId);
        return request(admissionUrl(agentId), "POST", token, body.toString().getBytes(StandardCharsets.UTF_8),
                "application/json", portalKey, maxSteps);
    }

    JSONObject agents(String token, String cursor) throws Exception {
        HttpUrl.Builder url = HttpUrl.get(RUNTIME).newBuilder().addPathSegment("agents");
        if (cursor != null) url.addQueryParameter("cursor", cursor);
        return request(url.build().toString(), "GET", token, null);
    }

    JSONObject messages(String token, String agentId, String before) throws Exception {
        HttpUrl.Builder url = HttpUrl.get(admissionUrl(agentId)).newBuilder();
        if (before != null) url.addQueryParameter("before", before);
        return request(url.build().toString(), "GET", token, null);
    }
    void respond(String token, String interactionId, JSONObject body) throws Exception {
        String url = HttpUrl.get(RUNTIME).newBuilder().addPathSegment("interactions")
                .addPathSegment(interactionId).addPathSegment("respond").build().toString();
        JSONObject receipt = request(url, "POST", token, body);
        if (!interactionId.equals(receipt.getString("interactionId"))) {
            throw new java.io.IOException("The server returned a different question.");
        }
    }

    JSONObject thread(String token,String agentId) throws Exception {
        return request(RUNTIME+"/agents/"+Uri.encode(agentId)+"/thread","GET",token,null);
    }
    JSONObject job(String token, String jobId) throws Exception {
        return request(RUNTIME+"/jobs/"+Uri.encode(jobId), "GET", token, null);
    }
    void cancel(String token,String jobId) throws Exception {
        request(RUNTIME+"/jobs/"+Uri.encode(jobId)+"/cancel","POST",token,null);
    }

    boolean hostedSpeechReady(String token) throws Exception {
        JSONObject health=request(RUNTIME+"/transcription","GET",token,null);
        return health.optBoolean("available") && "ollama".equals(health.optString("provider"));
    }
    String transcribe(String token,byte[] wav) throws Exception {
        return request(RUNTIME+"/transcription","POST",token,wav,"audio/wav").getString("text").trim();
    }
    String requestCode(String dial, String phone) throws Exception {
        if (!dial.matches("\\+[0-9]{1,3}") || !phone.matches("[0-9]{6,15}")) throw new IOException("Enter a country code and phone number.");
        Uri.Builder query = new Uri.Builder().appendQueryParameter("countryCode",dial).appendQueryParameter("phoneNumber",phone)
            .appendQueryParameter("country_code",dial).appendQueryParameter("phone_number",phone);
        JSONArray channels=request(IDENTITY+"/auth-channels?countryCode="+Uri.encode(dial),"GET","",null).getJSONArray("channels");
        if(channels.length()==0) throw new IOException("Code delivery is unavailable for this country.");
        Object first=channels.get(0);
        query.appendQueryParameter("channel",first instanceof JSONObject ? ((JSONObject)first).getString("id") : first.toString());
        String mode="signup";
        try { request(IDENTITY+"/signup-otp"+query.build(),"GET","",null); }
        catch(Failure ex) {
            if ("OTP_ALREADY_SENT".equals(ex.code)) return mode;
            if (!"PHONENUMBER_ALREADY_REGISTERED".equals(ex.code)) throw ex;
            mode="login";
            try { request(IDENTITY+"/login-otp"+query.build(),"GET","",null); }
            catch(Failure second) { if (!"OTP_ALREADY_SENT".equals(second.code)) throw second; }
        }
        return mode;
    }

    @Override public String exchangeGoogle(String idToken) throws Exception {
        return verifiedGoogleSession(request(IDENTITY + "/login/google", "POST", "", object("idToken", idToken)));
    }

    static String verifiedGoogleSession(JSONObject session) throws IOException, JSONException {
        if (!Boolean.TRUE.equals(session.opt("success")) || !(session.opt("nameComplete") instanceof Boolean)
                || !(session.opt("token") instanceof String) || session.getString("token").trim().isEmpty()) {
            throw new IOException("Google sign-in returned an incomplete session.");
        }
        return session.getString("token");
    }

    String verify(String mode, String dial, String phone, String code) throws Exception {
        if (!code.matches("[0-9]{6}")) throw new IOException("Enter the six-digit code.");
        JSONObject number=object("countryCode",dial,"phoneNumber",phone,"country_code",dial,"phone_number",phone);
        JSONObject body;
        if ("signup".equals(mode)) body=object("phone",number,"appId","CONSUMER_APP_WEB");
        else {
            body=number;
            body.put("mode","PHONENUMBER_OTP").put("user_type","B2C_CUSTOMER").put("userType","B2C_CUSTOMER");
        }
        body.put("otp",Integer.parseInt(code));
        return request(IDENTITY+"/"+mode,"POST","",body).getString("token");
    }
    boolean nameComplete(String token) throws Exception {return request(IDENTITY+"/profile/onboarding","GET",token,null).getBoolean("nameComplete");}
    void saveName(String token,String first,String last) throws Exception {request(IDENTITY+"/profile/name","PUT",token,object("firstName",first,"lastName",last));}
}
