package earth.plugin.portal.taskprompt

import okhttp3.HttpUrl.Companion.toHttpUrl
import java.net.URI
import java.util.Locale

data class PortalTaskSettings(
    val llmModel: String = PortalCloudClient.DEFAULT_MODEL_ID,
    val reasoning: Boolean = PortalCloudClient.DEFAULT_REASONING,
    val vision: Boolean = PortalCloudClient.DEFAULT_VISION,
    val maxSteps: Int = PortalCloudClient.DEFAULT_MAX_STEPS,
    val temperature: Double = PortalCloudClient.DEFAULT_TEMPERATURE,
    val executionTimeout: Int = PortalCloudClient.DEFAULT_EXECUTION_TIMEOUT,
)

data class PortalTaskDraft(
    val prompt: String,
    val settings: PortalTaskSettings,
    val returnToPortalOnTerminal: Boolean = false,
    val memoryNamespace: String? = null,
    val agentId: String? = null,
)

data class PortalModelOption(
    val id: String,
    val label: String,
)

data class PortalTaskLaunchSuccess(
    val taskId: String,
    val agentId: String,
)

data class PortalTaskStatusSuccess(
    val status: String,
)

sealed class PortalTaskLaunchResult {
    data class Success(val value: PortalTaskLaunchSuccess) : PortalTaskLaunchResult()
    data class Error(val message: String, val requiresSignIn: Boolean = false) : PortalTaskLaunchResult()
}

sealed class PortalTaskStatusResult {
    data class Success(val value: PortalTaskStatusSuccess) : PortalTaskStatusResult()
    data class Error(val message: String) : PortalTaskStatusResult()
}

sealed class PortalTaskDetailsResult {
    data class Success(val value: PortalTaskDetails) : PortalTaskDetailsResult()
    data class Error(val message: String) : PortalTaskDetailsResult()
}

sealed class PortalTaskHistoryResult {
    data class Success(val value: PortalTaskHistoryPage) : PortalTaskHistoryResult()
    data class Error(val message: String) : PortalTaskHistoryResult()
}

sealed class PortalTaskCancelResult {
    object Success : PortalTaskCancelResult()
    object AlreadyFinished : PortalTaskCancelResult()
    data class Error(val message: String) : PortalTaskCancelResult()
}

/** Inherited task defaults and parsing used by Portal settings. */
object PortalCloudClient {
    const val DEFAULT_MODEL_ID = "mobilerun/mobile-agent-fast"
    const val DEFAULT_REASONING = false
    const val DEFAULT_VISION = false
    const val DEFAULT_MAX_STEPS = 100
    const val DEFAULT_TEMPERATURE = 0.5
    const val DEFAULT_EXECUTION_TIMEOUT = 1000

    private const val SUPPORTED_JOIN_PATH = "/v1/providers/personal/join"
    fun deriveRestBaseUrl(reverseConnectionUrl: String): String? {
        if (reverseConnectionUrl.isBlank()) return null

        return try {
            val normalizedUrl = reverseConnectionUrl.trim().replace("{deviceId}", "device")
            val uri = URI(normalizedUrl)
            val scheme = when (uri.scheme?.lowercase(Locale.US)) {
                "ws" -> "http"
                "wss" -> "https"
                else -> return null
            }
            val normalizedPath = uri.path?.trimEnd('/') ?: return null
            if (normalizedPath != SUPPORTED_JOIN_PATH) {
                return null
            }

            buildString {
                append(scheme)
                append("://")
                append(uri.host ?: return null)
                if (uri.port != -1) {
                    append(":")
                    append(uri.port)
                }
                append("/v1")
            }
        } catch (_: Exception) {
            null
        }
    }

    fun deriveCloudBaseUrl(reverseConnectionUrl: String): String? {
        if (reverseConnectionUrl.isBlank()) return null

        return try {
            val normalizedUrl = reverseConnectionUrl.trim().replace("{deviceId}", "device")
            val uri = URI(normalizedUrl)
            when (uri.scheme?.lowercase(Locale.US)) {
                "ws", "wss" -> Unit
                else -> return null
            }

            val normalizedPath = uri.path?.trimEnd('/') ?: return null
            if (normalizedPath != SUPPORTED_JOIN_PATH) {
                return null
            }

            val host = uri.host?.trim().orEmpty()
            if (host.isBlank()) {
                return null
            }

            val cloudHost = when {
                host.startsWith("api.", ignoreCase = true) -> "cloud.${host.removePrefix("api.")}"
                host.startsWith("cloud.", ignoreCase = true) -> host
                else -> return null
            }

            buildString {
                append("https://")
                append(cloudHost)
                if (uri.port != -1) {
                    append(":")
                    append(uri.port)
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    fun isUpstreamCloudConnection(
        reverseConnectionUrl: String,
        defaultReverseConnectionUrl: String,
    ): Boolean {
        val cloudBaseUrl = normalizeCloudBaseUrl(deriveCloudBaseUrl(reverseConnectionUrl))
        val defaultCloudBaseUrl =
            normalizeCloudBaseUrl(deriveCloudBaseUrl(defaultReverseConnectionUrl))
        return cloudBaseUrl != null && cloudBaseUrl == defaultCloudBaseUrl
    }

    private fun normalizeCloudBaseUrl(cloudBaseUrl: String?): String? {
        if (cloudBaseUrl.isNullOrBlank()) return null

        return try {
            val httpUrl = cloudBaseUrl.trim().toHttpUrl()
            if (httpUrl.scheme.lowercase(Locale.US) != "https") {
                return null
            }

            buildString {
                append("https://")
                append(httpUrl.host.lowercase(Locale.US))
                if (httpUrl.port != 443) {
                    append(":")
                    append(httpUrl.port)
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    fun selectAvailableModelId(
        preferredModelId: String?,
        availableModelIds: List<String>,
    ): String? {
        val normalizedAvailableIds = availableModelIds
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (normalizedAvailableIds.isEmpty()) return null

        val normalizedPreferred = preferredModelId?.trim().orEmpty()
        return normalizedAvailableIds.firstOrNull { it == normalizedPreferred }
            ?: normalizedAvailableIds.first()
    }

    fun formatModelLabel(modelId: String): String {
        val modelName = modelId.substringAfter('/')
        return modelName
            .split('-')
            .filter { it.isNotBlank() }
            .joinToString(" ") { segment ->
                when {
                    segment.all { it.isDigit() } -> segment
                    segment.matches(Regex("""\d+\.\d+""")) -> segment
                    segment.length <= 4 && segment.all { it.isLetter() } -> {
                        segment.uppercase(Locale.US)
                    }

                    else -> segment.replaceFirstChar {
                        if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString()
                    }
                }
            }
    }
}
