package earth.plugin.android

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.*
import androidx.core.content.res.ResourcesCompat
import earth.plugin.portal.R

/** A single-device workspace. It has no hosted catalog, account or enrollment dependency. */
class PersonalModelActivity : Activity() {
    private lateinit var body: LinearLayout
    private lateinit var notice: TextView
    private lateinit var prompt: EditText
    private lateinit var transcript: TextView
    private lateinit var send: Button
    private lateinit var resumeTask: Button
    private lateinit var stop: Button
    private lateinit var settings: Button
    private var setup = false
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var dictation: Dictation
    private val refresh = object : Runnable {
        override fun run() {
            if (!setup && !isFinishing) {
                renderTask()
                if (PersonalTasks.running()) handler.postDelayed(this, 500)
            }
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dictation = Dictation(this) { _, _, message -> notice.text = message }
        if (PersonalTasks.enabled(this)) workspace() else connection()
    }
    override fun onResume() { super.onResume(); if (!setup) refresh.run() }
    override fun onPause() { handler.removeCallbacks(refresh); super.onPause() }
    override fun onDestroy() { dictation.cancel(); handler.removeCallbacks(refresh); super.onDestroy() }
    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code == 21) dictation.permission(results.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED)
    }
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun page(title: String) {
        handler.removeCallbacks(refresh)
        val scroll = ScrollView(this)
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(24))
            isFocusableInTouchMode = true
        }
        scroll.addView(body)
        setContentView(scroll)
        label(title).apply { textSize = 26f; setTypeface(typeface, Typeface.BOLD) }
    }
    private fun label(value: String) = TextView(this).also {
        it.text = value
        it.textSize = 16f
        it.typeface = ResourcesCompat.getFont(this,R.font.plugin_poppins)
        it.setTextColor(getColor(R.color.ink))
        it.setPadding(0, dp(6), 0, dp(6))
        body.addView(it)
    }
    private fun field(hintText: String, type: Int) = EditText(this).also {
        it.hint = hintText
        it.inputType = type
        it.isSaveEnabled = false
        body.addView(it)
    }
    private fun button(title: String, primary: Boolean = false, action: () -> Unit) = Button(this).also {
        it.text = title; it.isAllCaps = false
        it.backgroundTintList = null
        it.setTextColor(getColor(if (primary) R.color.account_on_primary else R.color.ink))
        it.setBackgroundResource(if (primary) R.drawable.account_button_primary else R.drawable.account_button)
        it.setOnClickListener { action() }
        body.addView(it, LinearLayout.LayoutParams(-1,-2).apply { topMargin = dp(6) })
    }
    private fun connection() {
        setup = true
        page("Use your own model")
        label("Your provider receives your prompt and the device information it requests. The key and latest task are stored encrypted on this phone.")
        val base = field("HTTPS API base, including /v1", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val model = field("Model ID", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        val key = field("Provider API key", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        key.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        key.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        notice = label("")
        button("Use this model", true) {
            try {
                PersonalTasks.configure(this,base.text.toString(),model.text.toString(),key.text.toString().trim())
                key.text.clear()
                (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(key.windowToken,0)
                workspace()
            } catch (_: IllegalArgumentException) { notice.text = "Enter an HTTPS address, model ID and API key." }
            catch (_: Exception) { notice.text = "Could not save this connection securely." }
        }
        if (PersonalTasks.enabled(this)) button("Cancel") { workspace() }
    }
    private fun workspace() {
        setup = false
        page(PersonalTasks.model(this))
        transcript = label("").apply { setTextIsSelectable(true) }
        prompt = field("Give your phone a task", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        notice = label("")
        send = button("Send", true) { submit(false) }
        button("Dictate") { dictation.start(prompt) }
        resumeTask = button("Continue task") { submit(true) }
        stop = button("Stop task") { PersonalTasks.stop(); notice.text = "Stopping the task…" }
        settings = button("Connection and device access") {
            android.app.AlertDialog.Builder(this).setItems(arrayOf("Android Accessibility settings","Change provider and clear task","Remove key and leave personal mode")) { _, choice ->
                when (choice) {
                    0 -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    1 -> connection()
                    2 -> {
                        PersonalTasks.disconnect(this)
                        startActivity(packageManager.getLaunchIntentForPackage(packageName)!!.apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                        })
                        finish()
                    }
                }
            }.show()
        }
        refresh.run()
    }
    private fun submit(resume: Boolean) {
        if (!resume && prompt.text.isBlank()) { prompt.requestFocus(); return }
        try {
            PersonalTasks.submit(this,prompt.text.toString(),resume)
            prompt.text.clear()
            notice.text = ""
            handler.removeCallbacks(refresh)
            refresh.run()
        } catch (_: Exception) { notice.text = "Could not start the task. Check the connection." }
    }
    private fun renderTask() {
        val job = PersonalTasks.snapshot(this)
        val busy = PersonalTasks.running()
        val phase = job.optString("phase")
        val state = when {
            busy -> "Working…"
            phase == "dispatching" -> "The last action may have run. Check the phone before starting another task."
            phase == "planning" -> "Task interrupted. Continue from the last saved step."
            else -> job.optString("notice")
        }
        transcript.text = listOf(job.optString("prompt"),job.optString("answer"),state).filter { it.isNotBlank() }.joinToString("\n\n")
        send.isEnabled = !busy
        settings.isEnabled = !busy
        stop.visibility = if (busy) View.VISIBLE else View.GONE
        resumeTask.visibility = if (!busy && phase in setOf("paused","planning")) View.VISIBLE else View.GONE
    }
}
