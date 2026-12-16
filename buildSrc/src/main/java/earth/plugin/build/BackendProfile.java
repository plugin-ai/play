package earth.plugin.build;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

/** Build-time authority and Android storage sandbox for one Plugin distribution. */
public final class BackendProfile {
    private static final String DEFAULT_APP = "earth.plugin.android";
    private static final String DEFAULT_IDENTITY = "https://api.plugin.earth/v1/b2cuser";
    private static final String DEFAULT_RUNTIME = "https://live.plugin.earth/v1/plugin/runtime";

    public final String identity;
    public final String runtime;
    public final String applicationId;

    private BackendProfile(String identity, String runtime, String applicationId) {
        this.identity = identity;
        this.runtime = runtime;
        this.applicationId = applicationId;
    }

    public static BackendProfile resolve(String identityInput, String runtimeInput) {
        if (identityInput == null && runtimeInput == null) return new BackendProfile(DEFAULT_IDENTITY, DEFAULT_RUNTIME, DEFAULT_APP);
        if (identityInput == null || runtimeInput == null) {
            throw new IllegalArgumentException("Set pluginIdentityBaseUrl and pluginRuntimeBaseUrl together.");
        }
        String identity = normalize(identityInput);
        String runtime = normalize(runtimeInput);
        if (DEFAULT_IDENTITY.equals(identity) && DEFAULT_RUNTIME.equals(runtime))
            return new BackendProfile(identity, runtime, DEFAULT_APP);
        if (isManagedHost(identity) || isManagedHost(runtime))
            throw new IllegalArgumentException("Use the complete default Plugin backend pair or your own identity and runtime.");
        return new BackendProfile(identity, runtime, DEFAULT_APP + ".backend.b" + fingerprint(identity, runtime));
    }

    private static boolean isManagedHost(String base) {
        String host = URI.create(base).getHost();
        return host.equals("api.plugin.earth") || host.equals("live.plugin.earth") ||
                host.equals("preprod-control.plugin.earth") || host.equals("preprod-rank1-live.plugin.earth");
    }

    private static String normalize(String input) {
        try {
            URI uri = new URI(input).parseServerAuthority();
            String host = uri.getHost();
            int port = uri.getPort();
            if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null || uri.getRawUserInfo() != null ||
                    uri.getRawQuery() != null || uri.getRawFragment() != null || uri.getRawAuthority().endsWith(":") ||
                    port == 0 || port > 65535 || host.endsWith(".")) throw invalidBase();
            String path = uri.getRawPath();
            if (!path.isEmpty() && !path.equals("/")) {
                for (String segment : path.substring(1).split("/", -1)) {
                    if (segment.equals(".") || segment.equals("..") || !segment.matches("[A-Za-z0-9._~-]*")) throw invalidBase();
                }
                if (path.contains("//")) throw invalidBase();
            }
            if (path.endsWith("/")) path = path.substring(0, path.length() - 1);
            return "https://" + host.toLowerCase(Locale.ROOT) + (port == -1 || port == 443 ? "" : ":" + port) + path;
        } catch (URISyntaxException ignored) {
            throw invalidBase();
        }
    }

    private static IllegalArgumentException invalidBase() {
        return new IllegalArgumentException("Each backend base must be an absolute HTTPS URL with an optional port and plain path segments, without credentials, query or fragment.");
    }

    private static String fingerprint(String identity, String runtime) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest((identity + "\n" + runtime).getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder();
            for (int i = 0; i < 16; i++) result.append(String.format(Locale.ROOT, "%02x", digest[i]));
            return result.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
