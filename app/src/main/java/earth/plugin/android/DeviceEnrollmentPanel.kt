package earth.plugin.android

import android.view.View
import earth.plugin.portal.databinding.DeviceEnrollmentBinding

/** A capability owns its platform check, request and optional deferral. */
internal class EnrollmentStep(
    val description: Int,
    val actionLabel: Int,
    val granted: () -> Boolean,
    val request: () -> Unit,
    val deferLabel: Int? = null,
    val deferred: () -> Boolean = { false },
    val defer: () -> Unit = {},
)

internal fun List<EnrollmentStep>.nextOutstanding(reviewDeferred: Boolean): EnrollmentStep? =
    firstOrNull { !it.granted() && (reviewDeferred || !it.deferred()) }

internal class DeviceEnrollmentPanel(
    root: View,
    private val steps: List<EnrollmentStep>,
    private val changed: Runnable,
) {
    private val view = DeviceEnrollmentBinding.bind(root)

    var reviewDeferred = false

    /** Re-reading current authority never launches a platform prompt. */
    fun refresh(): Boolean {
        val step = steps.nextOutstanding(reviewDeferred)
        view.root.visibility = if (step == null) View.GONE else View.VISIBLE
        if (step == null) return false
        view.setupDescription.setText(step.description)
        view.setupAction.setText(step.actionLabel)
        view.setupAction.setOnClickListener {
            if (steps.nextOutstanding(reviewDeferred) === step) step.request() else changed.run()
        }
        view.setupTypeOnly.visibility = if (step.deferLabel == null) View.GONE else View.VISIBLE
        step.deferLabel?.let { label ->
            view.setupTypeOnly.setText(label)
            view.setupTypeOnly.setOnClickListener {
                step.defer()
                reviewDeferred = false
                changed.run()
            }
        }
        return true
    }
}
