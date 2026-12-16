package earth.plugin.android

import org.json.JSONObject
import java.io.IOException

data class AgentSummary(val agentId: String, val title: String, val jobStatus: String?, val lastVisibleAt: String? = null)
data class AgentPage(val agents: List<AgentSummary>, val nextCursor: String?)
data class ConversationMessage(val id: String, val role: String, val text: String)
data class Conversation(val agentId: String, val messages: List<ConversationMessage>, val previousCursor: String?)

internal object PortalConversationProjection {
    private fun JSONObject.optionalText(key: String): String? =
        if (isNull(key)) null else getString(key).takeIf { it.isNotBlank() }

    fun catalog(page: JSONObject): AgentPage {
        val rows = page.getJSONArray("agents")
        val agents = (0 until rows.length()).map { index ->
            val item = rows.getJSONObject(index)
            AgentSummary(item.getString("agentId"), item.getString("title"), item.optionalText("jobStatus"), item.optionalText("lastVisibleAt"))
        }
        return AgentPage(agents, page.optionalText("nextCursor"))
    }

    fun messages(agentId: String, page: JSONObject): Conversation {
        if (page.getString("agentId") != agentId) throw IOException("The server returned a different conversation.")
        val rows = page.getJSONArray("messages")
        val messages = (0 until rows.length()).mapNotNull { index ->
            val row = rows.getJSONObject(index)
            val role = row.getString("role")
            if (role != "user" && role != "assistant") return@mapNotNull null
            val parts = row.getJSONArray("parts")
            val text = buildString {
                for (i in 0 until parts.length()) {
                    val part = parts.getJSONObject(i)
                    if (!part.isNull("text")) append(part.getString("text"))
                }
                val attachments = row.optJSONArray("attachments")
                if (attachments != null) for (i in 0 until attachments.length()) {
                    val name = attachments.getJSONObject(i).optionalText("name") ?: continue
                    if (isNotEmpty()) append('\n')
                    append(name)
                }
            }
            if (text.isBlank()) null else ConversationMessage(row.getString("id"), role, text)
        }
        return Conversation(agentId, messages, page.optionalText("previousCursor"))
    }
}
