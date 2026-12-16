package earth.plugin.portal.ui

import com.mobilerun.portal.ui.MainActivity

import android.os.Bundle
import android.text.format.DateUtils
import earth.plugin.portal.databinding.ItemPhoneAgentBinding
import java.text.BreakIterator
import java.time.Instant
import java.time.format.DateTimeParseException
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import earth.plugin.portal.R
import earth.plugin.portal.databinding.ActivityMainBinding
import earth.plugin.android.AgentSummary
import earth.plugin.android.ConversationMessage
import earth.plugin.android.PluginJobClient

/** Presents the signed-in account's catalog and selected thread on the existing Portal activity. */
internal class PhoneHome(
    private val activity: MainActivity,
    private val views: ActivityMainBinding,
    private val jobs: PluginJobClient,
    private val cancelDictation: () -> Unit,
    private val signIn: () -> Unit,
) {
    var agentId: String? = null
        private set
    private var threadLoaded = false
    private var interaction: earth.plugin.android.ConversationInteraction? = null
    private var sending: earth.plugin.android.ConversationInteraction? = null
    private var threadTitle: String? = null
    private var scope: String? = null
    private var toolsOpen = false
    private var resumed = false
    private var epoch = 0
    private var nextPage: String? = null
    private var previousPage: String? = null
    private var lastTaskState: String? = null
    private var listPosition = 0
    private var listOffset = 0
    private var threadY = 0
    private val agents = linkedMapOf<String, AgentSummary>()
    private val messages = linkedMapOf<String, ConversationMessage>()
    private val drafts = mutableMapOf<String, String>()
    private val input get() = views.homeComposer.taskPromptInput
    private val regular = ResourcesCompat.getFont(activity, R.font.plugin_poppins)
    private val semibold = ResourcesCompat.getFont(activity, R.font.plugin_poppins_semibold)
    private val gap = (activity.resources.displayMetrics.density * 8).toInt()
    private val footer = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val rows = object : BaseAdapter() {
        var items = emptyList<AgentSummary>()
        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
            val item = recycled?.let(ItemPhoneAgentBinding::bind)
                ?: ItemPhoneAgentBinding.inflate(activity.layoutInflater, parent, false)
            val agent = getItem(position)
            val title = agent.title.ifBlank { activity.getString(R.string.home_thread_default) }
            item.title.text = title
            val trimmed = title.trim()
            val character = BreakIterator.getCharacterInstance().apply { setText(trimmed) }
            item.avatar.text = trimmed.substring(0, character.next())
            val attention = when (agent.jobStatus) {
                "AUTHORIZATION_BLOCKED" -> R.string.home_needs_access
                "WAITING_FOR_USER", "NEEDS_INPUT" -> R.string.home_needs_reply
                else -> null
            }
            val date = agent.lastVisibleAt?.let { value ->
                try {
                    val millis = Instant.parse(value).toEpochMilli()
                    val format = if (DateUtils.isToday(millis)) DateUtils.FORMAT_SHOW_TIME else DateUtils.FORMAT_SHOW_DATE
                    DateUtils.formatDateTime(activity, millis, format or DateUtils.FORMAT_ABBREV_MONTH)
                } catch (_: DateTimeParseException) { null }
            }
            item.detail.text = listOfNotNull(attention?.let(activity::getString), date).joinToString(" · ")
            item.detail.visibility = if (item.detail.text.isEmpty()) View.GONE else View.VISIBLE
            return item.root
        }
    }

    init {
        views.agentList.addFooterView(footer, null, false)
        views.agentList.adapter = rows
        views.agentList.setOnItemClickListener { _, _, position, _ ->
            rows.items.getOrNull(position)?.let { select(it.agentId, it.title) }
        }
        views.homeBack.setOnClickListener { back() }
        views.homeTools.setOnClickListener {
            rememberPosition()
            toolsOpen = true
            cancelDictation()
            showDestination()
        }
        input.isSaveEnabled = false
    }

    fun restore(state: Bundle?) {
        val current = PluginJobClient.accountScope(activity)
        scope = current
        if (state == null || state.getString("homeScope") != current) return
        agentId = state.getString("homeAgent")
        threadTitle = state.getString("homeThreadTitle")
        listPosition = state.getInt("homeListPosition")
        listOffset = state.getInt("homeListOffset")
        threadY = state.getInt("homeThreadScroll")
        toolsOpen = state.getBoolean("homeToolsOpen")
        state.getBundle("homeDrafts")?.let { saved ->
            for (key in saved.keySet()) drafts[key] = saved.getString(key).orEmpty()
        }
        restoreDraft()
    }

    fun save(out: Bundle) {
        rememberPosition()
        storeDraft()
        out.putString("homeScope", scope)
        out.putString("homeAgent", agentId)
        out.putString("homeThreadTitle", threadTitle)
        out.putInt("homeListPosition", listPosition)
        out.putInt("homeListOffset", listOffset)
        out.putInt("homeThreadScroll", threadY)
        out.putBoolean("homeToolsOpen", toolsOpen)
        out.putBundle("homeDrafts", Bundle().apply { drafts.forEach { (k, v) -> putString(k, v) } })
    }

    fun resume() {
        val current = PluginJobClient.accountScope(activity)
        if (current != scope) {
            // A signed-out draft may cross the sign-in it initiated. An account's drafts may not.
            val unsignedDraft = if (scope == null && agentId == null) input.text.toString() else ""
            scope = current
            drafts.clear()
            agents.clear()
            rows.items = emptyList()
            rows.notifyDataSetChanged()
            messages.clear()
            views.homeMessages.removeAllViews()
            footer.removeAllViews()
            agentId = null
            threadTitle = null
            listPosition = 0
            listOffset = 0
            threadY = 0
            input.setText(unsignedDraft)
        }
        resumed = true
        showDestination()
    }

    fun pause() {
        rememberPosition()
        resumed = false
        epoch++
    }

    /** A pending decision belongs to its original job, including after the activity is reopened. */
    fun interceptReply(text: String): Boolean {
        val id = agentId ?: return false
        if (!threadLoaded) {
            input.error = activity.getString(R.string.home_loading)
            return true
        }
        val target = interaction ?: return false
        if (!target.acceptsText) {
            input.error = activity.getString(R.string.home_requires_choice)
            return true
        }
        if (sending == target) return true
        val account = scope
        sending = target
        jobs.reply(target, text) { result -> activity.runOnUiThread {
            if (sending == target) sending = null
            if (activity.isDestroyed || PluginJobClient.accountScope(activity) != account) return@runOnUiThread
            if (result.isSuccess && drafts[id]?.trim() == text) drafts.remove(id)
            if (id != agentId) return@runOnUiThread
            result.onSuccess {
                if (input.text.toString().trim() == text) input.setText("")
                if (resumed) loadThread(null)
            }.onFailure { error -> input.error = error.localizedMessage }
        } }
        return true
    }

    fun accepted(target: String?, acceptedAgent: String) {
        drafts.remove(target.orEmpty())
        if (agentId != target) return
        input.setText("")
        select(acceptedAgent, if (target == null) null else threadTitle)
    }

    fun taskChanged(state: String?) {
        if (lastTaskState == state) return
        lastTaskState = state
        if (resumed && !toolsOpen) {
            rememberPosition()
            refresh()
        }
    }

    fun back(): Boolean {
        if (toolsOpen) {
            toolsOpen = false
            showDestination()
        } else if (agentId != null) {
            select(null, null, reuseCatalog = true)
        } else return false
        return true
    }

    private fun select(id: String?, title: String?, reuseCatalog: Boolean = false) {
        rememberPosition()
        cancelDictation()
        storeDraft()
        agentId = id
        threadTitle = title
        messages.clear()
        previousPage = null
        threadY = 0
        restoreDraft()
        showDestination(reuseCatalog)
    }

    private fun storeDraft() {
        val key = agentId.orEmpty()
        val text = input.text.toString()
        if (text.isEmpty()) drafts.remove(key) else drafts[key] = text
    }

    private fun restoreDraft() {
        input.setText(drafts[agentId.orEmpty()].orEmpty())
        input.setSelection(input.length())
    }

    private fun rememberPosition() {
        if (toolsOpen) return
        if (agentId == null) {
            listPosition = views.agentList.firstVisiblePosition
            listOffset = views.agentList.getChildAt(0)?.top ?: 0
        } else {
            threadY = views.homeConversation.scrollY
        }
    }

    private fun showDestination(reuseCatalog: Boolean = false) {
        epoch++
        val inThread = agentId != null
        views.homeCatalog.visibility = if (!toolsOpen && !inThread) View.VISIBLE else View.GONE
        views.homeConversation.visibility = if (!toolsOpen && inThread) View.VISIBLE else View.GONE
        views.portalTools.visibility = if (toolsOpen) View.VISIBLE else View.GONE
        views.homeComposer.root.visibility = if (toolsOpen) View.GONE else View.VISIBLE
        views.homeBack.visibility = if (toolsOpen || inThread) View.VISIBLE else View.GONE
        views.homeTools.visibility = if (toolsOpen) View.GONE else View.VISIBLE
        views.homeTitle.text = when {
            toolsOpen -> activity.getString(R.string.home_tools)
            inThread -> threadTitle?.takeIf { it.isNotBlank() } ?: activity.getString(R.string.home_thread_default)
            else -> activity.getText(R.string.home_brand)
        }
        views.homeTitle.letterSpacing = if (inThread || toolsOpen) 0f else -0.06f
        input.setHint(if (inThread) R.string.home_reply else R.string.home_new_prompt)
        if (!toolsOpen && resumed) {
            if (reuseCatalog && agents.isNotEmpty() && scope == PluginJobClient.accountScope(activity)) {
                views.agentList.setSelectionFromTop(listPosition, listOffset)
            } else refresh()
        }
    }

    private fun current(generation: Int) = resumed && epoch == generation &&
        !activity.isFinishing && !activity.isDestroyed && scope == PluginJobClient.accountScope(activity)

    private fun refresh() {
        if (scope == null) {
            notice(footer, activity.getString(R.string.home_sign_in), R.string.sign_in, signIn)
            footer.addView(action(R.string.personal_model_entry) {
                activity.startActivity(android.content.Intent(activity, earth.plugin.android.PersonalModelActivity::class.java))
            })
        } else if (agentId == null) loadAgents(null) else loadThread(null)
    }

    private fun loadAgents(cursor: String?) {
        val generation = ++epoch
        notice(footer, activity.getString(R.string.home_loading))
        jobs.listAgents(cursor) { result ->
            activity.runOnUiThread {
                if (!current(generation)) return@runOnUiThread
                result.onSuccess { page ->
                    if (cursor == null) agents.clear()
                    page.agents.forEach { agents[it.agentId] = it }
                    nextPage = page.nextCursor
                    rows.items = agents.values.toList()
                    rows.notifyDataSetChanged()
                    views.agentList.setSelectionFromTop(listPosition, listOffset)
                    notice(footer, if (agents.isEmpty()) activity.getString(R.string.home_empty) else "",
                        if (nextPage != null) R.string.home_older else null) {
                        rememberPosition()
                        loadAgents(nextPage)
                    }
                }.onFailure { error ->
                    failure(footer, error) { loadAgents(cursor) }
                }
            }
        }
    }

    private fun loadThread(before: String?) {
        val id = agentId ?: return
        val generation = ++epoch
        if (before == null) threadLoaded = false
        if (messages.isEmpty()) notice(views.homeMessages, activity.getString(R.string.home_loading))
        val done: (Result<earth.plugin.android.Conversation>) -> Unit = { result ->
            activity.runOnUiThread {
                if (!current(generation)) return@runOnUiThread
                result.onSuccess { conversation ->
                    if (conversation.agentId != id) return@onSuccess
                    if (before == null) {
                        interaction = conversation.interaction
                        threadLoaded = true
                    }
                    val old = messages.values.toList()
                    val oldHeight = views.homeMessages.height
                    val oldScroll = views.homeConversation.scrollY
                    messages.clear()
                    conversation.messages.forEach { messages[it.id] = it }
                    if (before != null) old.forEach { messages[it.id] = it }
                    previousPage = conversation.previousCursor
                    drawMessages()
                    views.homeConversation.post {
                        if (current(generation)) views.homeConversation.scrollTo(0, if (before == null) threadY
                            else oldScroll + views.homeMessages.height - oldHeight)
                    }
                }.onFailure { error ->
                    drawMessages()
                    val errorPanel = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                    failure(errorPanel, error) { loadThread(before) }
                    views.homeMessages.addView(errorPanel, 0)
                }
            }
        }
        if (before == null) jobs.conversation(id, done) else jobs.conversation(id, before, done)
    }

    private fun drawMessages() {
        views.homeMessages.removeAllViews()
        previousPage?.let { previous -> views.homeMessages.addView(action(R.string.home_earlier) { loadThread(previous) }) }
        if (messages.isEmpty()) views.homeMessages.addView(label(activity.getString(R.string.home_thread_empty), false))
        for (message in messages.values) {
            val sent = message.role.equals("user", true)
            val speaker = if (sent) R.string.home_user else R.string.home_assistant
            val alignment = if (sent) Gravity.END else Gravity.START
            val caption = label(activity.getString(speaker), true).apply {
                textSize = 13f
                setPaddingRelative(0, gap * 2, 0, gap / 2)
            }
            views.homeMessages.addView(caption, LinearLayout.LayoutParams(-2, -2).apply { gravity = alignment })
            val body = label(message.text, false).apply {
                setTextIsSelectable(true)
                setTextColor(ContextCompat.getColor(activity, R.color.ink))
                setLineSpacing(gap / 3f, 1f)
                if (sent) {
                    setBackgroundResource(R.drawable.phone_sent_message)
                    setPaddingRelative(gap * 2, gap, gap * 2, gap)
                }
            }
            views.homeMessages.addView(body, LinearLayout.LayoutParams(-2, -2).apply {
                gravity = alignment
                if (sent) marginStart = gap * 3 else marginEnd = gap
            })
        }
    }

    private fun label(value: String, heading: Boolean) = TextView(activity).apply {
        text = value
        typeface = if (heading) semibold else regular
        textSize = if (heading) 16f else 15f
        setTextColor(ContextCompat.getColor(activity, if (heading) R.color.ink else R.color.home_quiet))
    }

    private fun failure(panel: LinearLayout, error: Throwable, retry: () -> Unit) {
        if (PluginJobClient.requiresSignIn(error)) {
            notice(panel, activity.getString(R.string.home_sign_in_again), R.string.sign_in, signIn)
        } else {
            notice(panel, error.localizedMessage.orEmpty(), R.string.home_retry, retry)
        }
    }

    private fun notice(panel: LinearLayout, text: String, actionId: Int? = null, onClick: () -> Unit = {}) {
        panel.removeAllViews()
        if (text.isNotBlank()) panel.addView(label(text, false).apply { setPadding(gap, gap * 2, gap, gap) })
        if (actionId != null) panel.addView(action(actionId, onClick))
    }

    private fun action(textId: Int, onClick: () -> Unit) = Button(activity, null, android.R.attr.borderlessButtonStyle).apply {
        setText(textId)
        isAllCaps = false
        setTextColor(ContextCompat.getColor(activity, R.color.ink))
        setOnClickListener { onClick() }
    }
}
