package com.mobilerun.portal

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.util.Log
import earth.plugin.portal.config.ConfigManager
import earth.plugin.portal.keepalive.KeepAliveController
import earth.plugin.portal.sms.SmsBridgeReporter
import earth.plugin.portal.sms.SmsStore
import earth.plugin.portal.state.AppForegroundTransitionTracker
import earth.plugin.portal.state.AppVisibilityTracker

class PortalApplication : Application() {
    private val foregroundTransitionTracker =
        AppForegroundTransitionTracker(
            onForeground = ::onAppForegrounded,
            onBackground = ::onAppBackgrounded,
        )

    override fun onCreate() {
        super.onCreate()
        earth.plugin.android.PortalJobTransport.kick(this)
        val configManager = ConfigManager.getInstance(this)
        configManager.onSmsReset = { SmsStore.getInstance(this).resetKeepingRecentAsync() }
        SmsBridgeReporter.install(this)
        registerActivityLifecycleCallbacks(
            object : ActivityLifecycleCallbacks {
                override fun onActivityCreated(
                    activity: Activity,
                    savedInstanceState: Bundle?,
                ) = Unit

                override fun onActivityStarted(activity: Activity) {
                    foregroundTransitionTracker.onActivityStarted()
                }

                override fun onActivityResumed(activity: Activity) = Unit

                override fun onActivityPaused(activity: Activity) = Unit

                override fun onActivityStopped(activity: Activity) {
                    foregroundTransitionTracker.onActivityStopped()
                }

                override fun onActivitySaveInstanceState(
                    activity: Activity,
                    outState: Bundle,
                ) = Unit

                override fun onActivityDestroyed(activity: Activity) = Unit
            },
        )
    }

    private fun onAppForegrounded() {
        AppVisibilityTracker.setForeground(true)
        KeepAliveController.retryStartupIfEnabledAndInactive(this)?.let { reason ->
            Log.w(
                TAG,
                "Deferred keep-awake startup still blocked after app entered foreground: $reason",
            )
        }
    }

    private fun onAppBackgrounded() {
        AppVisibilityTracker.setForeground(false)
    }

    companion object {
        private const val TAG = "PortalApplication"
    }
}
