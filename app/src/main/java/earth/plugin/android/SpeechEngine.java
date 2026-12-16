package earth.plugin.android;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.provider.Settings;
import android.speech.RecognitionService;
import android.speech.SpeechRecognizer;
import java.util.function.Predicate;

final class SpeechEngine {
    static boolean local(Context context) {
        return Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context);
    }

    private static ComponentName systemProvider(Context context) {
        String value = Settings.Secure.getString(context.getContentResolver(), "voice_recognition_service");
        return value == null ? null : ComponentName.unflattenFromString(value);
    }

    static void rememberSystemProvider(Context context) {
        ComponentName component = systemProvider(context);
        if (component != null && !component.getPackageName().equals(context.getPackageName())) {
            context.getSharedPreferences("speech", 0).edit().putString("provider", component.flattenToString()).apply();
        }
    }

    static ComponentName chooseProvider(String ownPackage, ComponentName configured, ComponentName remembered,
                                        Predicate<ComponentName> available) {
        for (ComponentName candidate : new ComponentName[] {configured, remembered}) {
            if (candidate != null && !candidate.getPackageName().equals(ownPackage) && available.test(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    static SpeechRecognizer create(Context context) {
        String saved = context.getSharedPreferences("speech", 0).getString("provider", null);
        ComponentName component = chooseProvider(context.getPackageName(), systemProvider(context),
                saved == null ? null : ComponentName.unflattenFromString(saved), candidate -> {
                    Intent service = new Intent(RecognitionService.SERVICE_INTERFACE).setComponent(candidate);
                    ResolveInfo info = context.getPackageManager().resolveService(service, 0);
                    return info != null && info.serviceInfo != null && info.serviceInfo.exported;
                });
        if (component != null) return SpeechRecognizer.createSpeechRecognizer(context, component);
        if (local(context)) return SpeechRecognizer.createOnDeviceSpeechRecognizer(context);
        throw new IllegalStateException("No independent Android speech provider is available.");
    }
}
