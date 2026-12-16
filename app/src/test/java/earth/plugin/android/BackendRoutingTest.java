package earth.plugin.android;

import earth.plugin.portal.BuildConfig;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URL;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.security.cert.Certificate;
import java.util.ArrayList;
import java.util.List;
import javax.net.ssl.HttpsURLConnection;
import org.junit.Test;
import static org.junit.Assert.*;

public class BackendRoutingTest {
    private static final class Exchange extends HttpsURLConnection {
        final ByteArrayOutputStream body = new ByteArrayOutputStream();
        String location;
        Exchange(URL url) { super(url); }
        @Override public int getResponseCode() { return location == null ? 200 : 302; }
        @Override public String getHeaderField(String name) { return "Location".equals(name) ? location : null; }
        @Override public ByteArrayInputStream getInputStream() {
            String response = "{\"success\":true,\"nameComplete\":true,\"token\":\"test-session\"}";
            return new ByteArrayInputStream(response.getBytes(StandardCharsets.UTF_8));
        }
        @Override public ByteArrayOutputStream getOutputStream() { return body; }
        @Override public void connect() {}
        @Override public boolean usingProxy() { return false; }
        @Override public void disconnect() {}
        @Override public String getCipherSuite() { return null; }
        @Override public Certificate[] getLocalCertificates() { return null; }
        @Override public Certificate[] getServerCertificates() { return null; }
    }

    @Test public void chosenPairOwnsGoogleExchangeProfileAndJobs() throws Exception {
        List<Exchange> requests = new ArrayList<>();
        PluginApi client = new PluginApi(url -> {
            Exchange exchange = new Exchange(url);
            requests.add(exchange);
            return exchange;
        });
        assertEquals("test-session", client.exchangeGoogle("fixture-id-token"));
        Exchange login = requests.get(0);
        assertEquals(BuildConfig.PLUGIN_IDENTITY + "/login/google", login.getURL().toString());
        assertEquals("POST", login.getRequestMethod());
        JSONObject body = new JSONObject(login.body.toString("UTF-8"));
        assertEquals(1, body.length());
        assertEquals("fixture-id-token", body.getString("idToken"));
        assertNull(login.getRequestProperty("Authorization"));
        assertTrue(client.nameComplete("test-session"));
        client.agents("test-session", null);
        client.admit("test-session", "fixture", "fixture-id", "fixture-key", 4, "conversation");
        assertEquals(BuildConfig.PLUGIN_IDENTITY + "/profile/onboarding", requests.get(1).getURL().toString());
        assertEquals(BuildConfig.PLUGIN_RUNTIME + "/agents", requests.get(2).getURL().toString());
        assertEquals(BuildConfig.PLUGIN_RUNTIME + "/agents/conversation/messages", requests.get(3).getURL().toString());
        assertEquals("fixture-key", requests.get(3).getRequestProperty("X-Plugin-Portal-Key"));
        for (Exchange request : requests) assertFalse(request.getInstanceFollowRedirects());
    }

    @Test public void freshAndReturningAccountsRequireTypedControlPlaneSessions() throws Exception {
        for (boolean complete : new boolean[]{false, true}) {
            assertEquals("fixture-session", PluginApi.verifiedGoogleSession(
                    PluginApi.object("success", true, "nameComplete", complete, "token", "fixture-session")));
        }
        for (org.json.JSONObject malformed : new org.json.JSONObject[]{
                PluginApi.object("success", false, "nameComplete", true, "token", "ignored"),
                PluginApi.object("success", true, "nameComplete", "false", "token", "ignored"),
                PluginApi.object("success", true, "nameComplete", true, "token", 42),
                PluginApi.object("success", true, "nameComplete", true, "token", " "),
                PluginApi.object("success", true, "token", "ignored")}) {
            assertThrows(IOException.class, () -> PluginApi.verifiedGoogleSession(malformed));
        }
    }
}
