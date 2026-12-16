package earth.plugin.android

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import earth.plugin.portal.R
import com.mobilerun.portal.service.MobilerunAccessibilityService

internal object DeviceEnrollment {
    fun accessibilityEnabled(context: Context): Boolean {
        val component = ComponentName(context, MobilerunAccessibilityService::class.java)
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        return enabled.orEmpty().split(':').any { ComponentName.unflattenFromString(it) == component }
    }

    const val REQUEST_PERMISSION = 23

    @JvmStatic fun openAccessibility(activity: Activity) {
        try {
            activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (error: android.content.ActivityNotFoundException) {
            android.util.Log.w("DeviceEnrollment", "Accessibility settings unavailable", error)
            Toast.makeText(activity, R.string.main_accessibility_settings_error, Toast.LENGTH_LONG).show()
        }
    }

    @JvmStatic fun steps(activity: Activity): List<EnrollmentStep> {
        val preferences = activity.getSharedPreferences("device_enrollment", Context.MODE_PRIVATE)
        val microphone = Manifest.permission.RECORD_AUDIO
        return listOf(
            EnrollmentStep(
                R.string.setup_screen_description, R.string.setup_screen_action,
                granted = { accessibilityEnabled(activity) },
                request = { openAccessibility(activity) },
            ),
            EnrollmentStep(
                R.string.setup_voice_description, R.string.setup_voice_action,
                granted = { activity.checkSelfPermission(microphone) == PackageManager.PERMISSION_GRANTED },
                request = { requestMicrophone(activity, preferences) },
                deferLabel = R.string.setup_type_only,
                deferred = { preferences.getBoolean("typingOnly", false) },
                defer = { preferences.edit().putBoolean("typingOnly", true).apply() },
            ),
        )
    }

    private fun requestMicrophone(activity: Activity, preferences: SharedPreferences) {
        val microphone = Manifest.permission.RECORD_AUDIO
        preferences.edit().putBoolean("typingOnly", false).apply()
        if (preferences.getBoolean("microphoneRequested", false) &&
            !activity.shouldShowRequestPermissionRationale(microphone)) {
            val uri = Uri.fromParts("package", activity.packageName, null)
            activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))
        } else {
            preferences.edit().putBoolean("microphoneRequested", true).apply()
            activity.requestPermissions(arrayOf(microphone), REQUEST_PERMISSION)
        }
    }
}
