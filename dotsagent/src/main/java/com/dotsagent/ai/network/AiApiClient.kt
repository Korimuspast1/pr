package com.dotsagent.ai.network

import com.dotsagent.ai.model.AgentActionDecision
import com.dotsagent.ai.model.ModelInfo
import com.dotsagent.ai.model.ProviderConfig
import com.dotsagent.ai.model.ProviderProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

object AiApiClient {

    data class HttpResult(
        val code: Int,
        val body: String,
    )

    fun resolveEffectiveProtocol(
        configured: ProviderProtocol,
        baseUrl: String,
        apiKey: String,
    ): ProviderProtocol {
        val lower = baseUrl.trim().lowercase()
        if (lower.contains("generativelanguage.googleapis.com") && !lower.contains("/openai")) {
            return ProviderProtocol.GEMINI_NATIVE
        }
        if (lower.contains("api.anthropic.com") && !lower.contains("/v1/chat")) {
            return ProviderProtocol.ANTHROPIC_NATIVE
        }
        if (configured == ProviderProtocol.OPENAI_COMPATIBLE &&
            apiKey.trim().startsWith("AIza") &&
            (lower.isBlank() || lower == "https://")
        ) {
            return ProviderProtocol.GEMINI_NATIVE
        }
        return configured
    }

    fun normalizeBaseUrl(rawUrl: String, protocol: ProviderProtocol): String {
        var u = rawUrl.trim().trimEnd('/')
        if (u.isBlank() || u == "https:" || u == "http:") {
            return when (protocol) {
                ProviderProtocol.GEMINI_NATIVE -> "https://generativelanguage.googleapis.com/v1beta"
                ProviderProtocol.ANTHROPIC_NATIVE -> "https://api.anthropic.com/v1"
                ProviderProtocol.OPENAI_COMPATIBLE -> "https://api.openai.com/v1"
            }
        }
        if (!u.startsWith("http://") && !u.startsWith("https://")) {
            u = "https://$u"
        }
        val suffixesToStrip = listOf(
            "/chat/completions",
            "/completions",
            "/messages",
            "/models",
        )
        for (suffix in suffixesToStrip) {
            if (u.lowercase().endsWith(suffix)) {
                u = u.dropLast(suffix.length).trimEnd('/')
            }
        }
        return u
    }

    suspend fun fetchModels(
        protocol: ProviderProtocol,
        baseUrl: String,
        apiKey: String,
    ): Result<List<ModelInfo>> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmedKey = apiKey.trim()
            val effectiveProto = resolveEffectiveProtocol(protocol, baseUrl, trimmedKey)
            val cleanBase = normalizeBaseUrl(baseUrl, effectiveProto)

            when (effectiveProto) {
                ProviderProtocol.GEMINI_NATIVE -> fetchGeminiModels(cleanBase, trimmedKey)
                ProviderProtocol.ANTHROPIC_NATIVE -> fetchAnthropicModels(cleanBase, trimmedKey)
                ProviderProtocol.OPENAI_COMPATIBLE -> fetchOpenAiCompatibleModels(cleanBase, trimmedKey)
            }
        }
    }

    private fun fetchGeminiModels(baseUrl: String, apiKey: String): List<ModelInfo> {
        require(apiKey.isNotBlank()) { "Введите API-ключ Google AI Studio" }
        val base = if (baseUrl.contains("/v1beta") || baseUrl.contains("/v1")) {
            baseUrl
        } else {
            "$baseUrl/v1beta"
        }
        val url = "$base/models?pageSize=100&key=$apiKey"
        val res = executeHttp(url = url, method = "GET", headers = emptyMap(), body = null)
        if (res.code !in 200..299) {
            throw IllegalStateException("Ошибка Gemini API (${res.code}): ${extractErrorMessage(res.body)}")
        }
        return parseGeminiModelsJson(res.body)
    }

    private fun fetchAnthropicModels(baseUrl: String, apiKey: String): List<ModelInfo> {
        require(apiKey.isNotBlank()) { "Введите API-ключ Anthropic" }
        val base = if (baseUrl.endsWith("/v1")) baseUrl else "$baseUrl/v1"
        val res = executeHttp(
            url = "$base/models?limit=100",
            method = "GET",
            headers = mapOf(
                "x-api-key" to apiKey,
                "anthropic-version" to "2023-06-01",
            ),
            body = null,
        )
        if (res.code !in 200..299) {
            throw IllegalStateException("Ошибка Anthropic API (${res.code}): ${extractErrorMessage(res.body)}")
        }
        return parseOpenAiOrAnthropicModelsJson(res.body, forceVisionForClaude = true)
    }

    private fun fetchOpenAiCompatibleModels(baseUrl: String, apiKey: String): List<ModelInfo> {
        val headers = buildMap {
            if (apiKey.isNotBlank()) {
                put("Authorization", "Bearer $apiKey")
            }
            put("HTTP-Referer", "https://dotsagent.ai")
            put("X-Title", "Dots AI Android Agent")
        }

        val primaryUrl = "$baseUrl/models"
        var res = executeHttp(url = primaryUrl, method = "GET", headers = headers, body = null)

        if (res.code !in 200..299 && !baseUrl.endsWith("/v1") && !baseUrl.contains("/v1/")) {
            val fallbackRes = executeHttp(
                url = "$baseUrl/v1/models",
                method = "GET",
                headers = headers,
                body = null,
            )
            if (fallbackRes.code in 200..299) {
                res = fallbackRes
            }
        }

        if (res.code !in 200..299) {
            throw IllegalStateException("Ошибка сервера (${res.code}): ${extractErrorMessage(res.body)}")
        }
        return parseOpenAiOrAnthropicModelsJson(res.body, forceVisionForClaude = false)
    }

    fun parseGeminiModelsJson(rawJson: String): List<ModelInfo> {
        val root = JSONObject(rawJson)
        val arr = root.optJSONArray("models") ?: JSONArray()
        val list = mutableListOf<ModelInfo>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val rawName = item.optString("name").removePrefix("models/").trim()
            if (rawName.isBlank()) continue
            if (!isEligibleChatModel(rawName)) continue

            val methods = item.optJSONArray("supportedGenerationMethods")
            if (methods != null && methods.length() > 0) {
                var supportsGenerate = false
                for (m in 0 until methods.length()) {
                    if (methods.optString(m) == "generateContent") {
                        supportsGenerate = true
                        break
                    }
                }
                if (!supportsGenerate) continue
            }

            val displayName = item.optString("displayName").ifBlank { rawName }
            val inputLimit = item.optInt("inputTokenLimit", 0)
            list.add(
                ModelInfo(
                    id = rawName,
                    displayName = displayName,
                    supportsVision = inferVisionSupport(rawName, item),
                    contextLength = inputLimit,
                )
            )
        }
        return sortModelsSmart(list.distinctBy { it.id })
    }

    fun parseOpenAiOrAnthropicModelsJson(
        rawJson: String,
        forceVisionForClaude: Boolean = false,
    ): List<ModelInfo> {
        val trimmed = rawJson.trim()
        val arr: JSONArray = when {
            trimmed.startsWith("[") -> JSONArray(trimmed)
            else -> {
                val obj = JSONObject(trimmed)
                obj.optJSONArray("data")
                    ?: obj.optJSONArray("models")
                    ?: JSONArray()
            }
        }
        val list = mutableListOf<ModelInfo>()
        for (i in 0 until arr.length()) {
            val entry = arr.opt(i)
            when (entry) {
                is JSONObject -> {
                    val id = entry.optString("id")
                        .ifBlank { entry.optString("name") }
                        .removePrefix("models/")
                        .trim()
                    if (id.isBlank() || !isEligibleChatModel(id)) continue
                    val display = entry.optString("display_name")
                        .ifBlank { entry.optString("name") }
                        .ifBlank { id }
                    val ctx = entry.optInt("context_length", entry.optInt("context_window", 0))
                    val vision = (forceVisionForClaude && id.contains("claude")) ||
                        inferVisionSupport(id, entry)
                    list.add(
                        ModelInfo(
                            id = id,
                            displayName = display,
                            supportsVision = vision,
                            contextLength = ctx,
                        )
                    )
                }
                is String -> {
                    val id = entry.trim()
                    if (id.isNotBlank() && isEligibleChatModel(id)) {
                        list.add(
                            ModelInfo(
                                id = id,
                                displayName = id,
                                supportsVision = inferVisionSupport(id, null),
                            )
                        )
                    }
                }
            }
        }
        return sortModelsSmart(list.distinctBy { it.id })
    }

    fun isEligibleChatModel(modelId: String): Boolean {
        val lower = modelId.lowercase()
        val excludedTokens = listOf(
            "embedding",
            "text-embedding",
            "whisper",
            "tts-",
            "-tts",
            "dall-e",
            "imagen",
            "moderation",
            "babbage-002",
            "davinci-002",
            "rerank",
            "transcribe",
            "veo-",
            "lyria",
            "aqa",
        )
        return excludedTokens.none { lower.contains(it) }
    }

    fun inferVisionSupport(modelId: String, json: JSONObject?): Boolean {
        if (json != null) {
            val arch = json.optJSONObject("architecture")
            if (arch != null) {
                val modality = arch.optString("modality").lowercase()
                if (modality.contains("image")) return true
                val inputs = arch.optJSONArray("input_modalities")
                if (inputs != null) {
                    for (i in 0 until inputs.length()) {
                        if (inputs.optString(i).lowercase() == "image") return true
                    }
                }
            }
            if (json.optBoolean("vision", false) || json.optBoolean("supports_vision", false)) {
                return true
            }
        }
        val lower = modelId.lowercase()
        val visionPatterns = listOf(
            "gemini-1.5",
            "gemini-2",
            "gemini-3",
            "gemini-flash",
            "gemini-pro",
            "gemini-exp",
            "gpt-4o",
            "gpt-4.1",
            "gpt-4.5",
            "gpt-5",
            "chatgpt-4o",
            "o1",
            "o3",
            "o4-mini",
            "claude-3",
            "claude-sonnet-4",
            "claude-opus-4",
            "claude-haiku-4",
            "claude-4",
            "pixtral",
            "mistral-small-3",
            "mistral-medium-3",
            "qwen-vl",
            "qwen2-vl",
            "qwen2.5-vl",
            "qwen3-vl",
            "qvq",
            "vl-",
            "-vl",
            "vision",
            "llama-3.2-11b",
            "llama-3.2-90b",
            "llama-4",
            "grok-2-vision",
            "grok-3",
            "grok-4",
            "kimi-vl",
            "kimi-k2.5",
            "gemma-3",
            "gemma-4",
            "internvl",
            "minicpm-v",
            "glm-4v",
            "glm-4.5v",
        )
        return visionPatterns.any { lower.contains(it) }
    }

    fun pickRecommendedModel(models: List<ModelInfo>): String {
        if (models.isEmpty()) return ""
        val preferredSubstrings = listOf(
            "gemini-2.5-flash",
            "gemini-2.0-flash",
            "gemini-flash",
            "gpt-4.1",
            "gpt-4o",
            "claude-sonnet-4",
            "claude-3-7-sonnet",
            "claude-3-5-sonnet",
            "deepseek-chat",
            "qwen2.5-vl",
            "llama-4",
        )
        for (pref in preferredSubstrings) {
            val hit = models.firstOrNull { it.id.lowercase().contains(pref) }
            if (hit != null) return hit.id
        }
        return models.firstOrNull { it.supportsVision }?.id ?: models.first().id
    }

    private fun sortModelsSmart(models: List<ModelInfo>): List<ModelInfo> {
        return models.sortedWith(
            compareByDescending<ModelInfo> { scoreModelPriority(it) }
                .thenBy { it.id.lowercase() }
        )
    }

    private fun scoreModelPriority(m: ModelInfo): Int {
        val l = m.id.lowercase()
        var score = if (m.supportsVision) 20 else 0
        if (l.contains("gemini-2.5") || l.contains("gemini-3")) score += 50
        else if (l.contains("gpt-5") || l.contains("gpt-4.1") || l.contains("gpt-4o")) score += 48
        else if (l.contains("claude-sonnet-4") || l.contains("claude-opus-4") || l.contains("claude-3-7")) score += 46
        else if (l.contains("deepseek-chat") || l.contains("deepseek-v3")) score += 42
        else if (l.contains("qwen") && l.contains("vl")) score += 40
        else if (l.contains("llama-4") || l.contains("grok-4") || l.contains("grok-3")) score += 38
        if (l.contains("preview") || l.contains("free")) score += 3
        return score
    }

    suspend fun requestNextAction(
        provider: ProviderConfig,
        systemPrompt: String,
        userPrompt: String,
        screenshotBase64Jpeg: String?,
    ): Result<AgentActionDecision> = withContext(Dispatchers.IO) {
        runCatching {
            val modelId = provider.selectedModel.trim()
            require(modelId.isNotBlank()) {
                "Модель не выбрана. Откройте Настройки → Провайдеры ИИ и выберите модель."
            }
            val effectiveProto = resolveEffectiveProtocol(
                provider.protocol,
                provider.baseUrl,
                provider.apiKey,
            )
            val cleanBase = normalizeBaseUrl(provider.baseUrl, effectiveProto)

            val rawReply = try {
                callChatCompletion(
                    protocol = effectiveProto,
                    baseUrl = cleanBase,
                    apiKey = provider.apiKey.trim(),
                    modelId = modelId,
                    systemPrompt = systemPrompt,
                    userPrompt = userPrompt,
                    screenshotBase64Jpeg = screenshotBase64Jpeg,
                )
            } catch (e: VisionUnsupportedException) {
                // Graceful fallback: retry without screenshot if provider rejects image input
                callChatCompletion(
                    protocol = effectiveProto,
                    baseUrl = cleanBase,
                    apiKey = provider.apiKey.trim(),
                    modelId = modelId,
                    systemPrompt = systemPrompt,
                    userPrompt = userPrompt,
                    screenshotBase64Jpeg = null,
                )
            }

            parseDecisionFromLlmOutput(rawReply)
        }
    }

    private class VisionUnsupportedException(message: String) : RuntimeException(message)

    private fun callChatCompletion(
        protocol: ProviderProtocol,
        baseUrl: String,
        apiKey: String,
        modelId: String,
        systemPrompt: String,
        userPrompt: String,
        screenshotBase64Jpeg: String?,
    ): String {
        return when (protocol) {
            ProviderProtocol.GEMINI_NATIVE -> callGeminiGenerate(
                baseUrl = baseUrl,
                apiKey = apiKey,
                modelId = modelId,
                systemPrompt = systemPrompt,
                userPrompt = userPrompt,
                screenshotBase64Jpeg = screenshotBase64Jpeg,
            )
            ProviderProtocol.ANTHROPIC_NATIVE -> callAnthropicMessages(
                baseUrl = baseUrl,
                apiKey = apiKey,
                modelId = modelId,
                systemPrompt = systemPrompt,
                userPrompt = userPrompt,
                screenshotBase64Jpeg = screenshotBase64Jpeg,
            )
            ProviderProtocol.OPENAI_COMPATIBLE -> callOpenAiChat(
                baseUrl = baseUrl,
                apiKey = apiKey,
                modelId = modelId,
                systemPrompt = systemPrompt,
                userPrompt = userPrompt,
                screenshotBase64Jpeg = screenshotBase64Jpeg,
            )
        }
    }

    private fun callOpenAiChat(
        baseUrl: String,
        apiKey: String,
        modelId: String,
        systemPrompt: String,
        userPrompt: String,
        screenshotBase64Jpeg: String?,
    ): String {
        val messages = JSONArray()
        messages.put(
            JSONObject().apply {
                put("role", "system")
                put("content", systemPrompt)
            }
        )

        if (!screenshotBase64Jpeg.isNullOrBlank()) {
            val contentArr = JSONArray().apply {
                put(
                    JSONObject().apply {
                        put("type", "text")
                        put("text", userPrompt)
                    }
                )
                put(
                    JSONObject().apply {
                        put("type", "image_url")
                        put(
                            "image_url",
                            JSONObject().apply {
                                put("url", "data:image/jpeg;base64,$screenshotBase64Jpeg")
                            }
                        )
                    }
                )
            }
            messages.put(
                JSONObject().apply {
                    put("role", "user")
                    put("content", contentArr)
                }
            )
        } else {
            messages.put(
                JSONObject().apply {
                    put("role", "user")
                    put("content", userPrompt)
                }
            )
        }

        val payload = JSONObject().apply {
            put("model", modelId)
            put("messages", messages)
            put("temperature", 0.15)
            put("max_tokens", 900)
        }

        val headers = buildMap {
            if (apiKey.isNotBlank()) put("Authorization", "Bearer $apiKey")
            put("HTTP-Referer", "https://dotsagent.ai")
            put("X-Title", "Dots AI Android Agent")
        }

        val endpoint = "$baseUrl/chat/completions"
        var res = executeHttp(endpoint, "POST", headers, payload.toString())
        if (res.code == 404 && !baseUrl.endsWith("/v1") && !baseUrl.contains("/v1/")) {
            res = executeHttp("$baseUrl/v1/chat/completions", "POST", headers, payload.toString())
        }

        if (res.code !in 200..299) {
            val errText = extractErrorMessage(res.body)
            if (screenshotBase64Jpeg != null && res.code in listOf(400, 415, 422) &&
                (errText.lowercase().contains("image") || errText.lowercase().contains("vision") ||
                    errText.lowercase().contains("multimodal") || errText.lowercase().contains("content"))
            ) {
                throw VisionUnsupportedException(errText)
            }
            throw IllegalStateException("Ошибка ИИ (${res.code}): $errText")
        }

        val root = JSONObject(res.body)
        val choice = root.optJSONArray("choices")?.optJSONObject(0)
            ?: throw IllegalStateException("Пустой ответ choices от провайдера")
        val msg = choice.optJSONObject("message")
        val content = msg?.opt("content")
        return when (content) {
            is String -> content
            is JSONArray -> buildString {
                for (i in 0 until content.length()) {
                    val part = content.optJSONObject(i)
                    if (part?.optString("type") == "text") {
                        append(part.optString("text"))
                    }
                }
            }
            else -> choice.optString("text")
        }
    }

    private fun callGeminiGenerate(
        baseUrl: String,
        apiKey: String,
        modelId: String,
        systemPrompt: String,
        userPrompt: String,
        screenshotBase64Jpeg: String?,
    ): String {
        val base = if (baseUrl.contains("/v1beta") || baseUrl.contains("/v1")) {
            baseUrl
        } else {
            "$baseUrl/v1beta"
        }
        val cleanModel = modelId.removePrefix("models/")
        val url = "$base/models/$cleanModel:generateContent?key=$apiKey"

        val parts = JSONArray().apply {
            put(JSONObject().put("text", userPrompt))
            if (!screenshotBase64Jpeg.isNullOrBlank()) {
                put(
                    JSONObject().put(
                        "inline_data",
                        JSONObject()
                            .put("mime_type", "image/jpeg")
                            .put("data", screenshotBase64Jpeg)
                    )
                )
            }
        }

        val payload = JSONObject().apply {
            put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
            )
            put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", parts)
                )
            )
            put(
                "generationConfig",
                JSONObject()
                    .put("temperature", 0.15)
                    .put("maxOutputTokens", 900)
                    .put("responseMimeType", "application/json")
            )
        }

        val res = executeHttp(url, "POST", emptyMap(), payload.toString())
        if (res.code !in 200..299) {
            val errText = extractErrorMessage(res.body)
            if (screenshotBase64Jpeg != null && res.code == 400 && errText.lowercase().contains("image")) {
                throw VisionUnsupportedException(errText)
            }
            throw IllegalStateException("Ошибка Gemini (${res.code}): $errText")
        }

        val root = JSONObject(res.body)
        val candParts = root.optJSONArray("candidates")
            ?.optJSONObject(0)
            ?.optJSONObject("content")
            ?.optJSONArray("parts")
            ?: throw IllegalStateException("Gemini не вернул ответ")

        return buildString {
            for (i in 0 until candParts.length()) {
                val p = candParts.optJSONObject(i) ?: continue
                if (!p.optBoolean("thought", false)) {
                    append(p.optString("text"))
                }
            }
        }
    }

    private fun callAnthropicMessages(
        baseUrl: String,
        apiKey: String,
        modelId: String,
        systemPrompt: String,
        userPrompt: String,
        screenshotBase64Jpeg: String?,
    ): String {
        val base = if (baseUrl.endsWith("/v1")) baseUrl else "$baseUrl/v1"
        val contentArr = JSONArray().apply {
            if (!screenshotBase64Jpeg.isNullOrBlank()) {
                put(
                    JSONObject().apply {
                        put("type", "image")
                        put(
                            "source",
                            JSONObject()
                                .put("type", "base64")
                                .put("media_type", "image/jpeg")
                                .put("data", screenshotBase64Jpeg)
                        )
                    }
                )
            }
            put(
                JSONObject()
                    .put("type", "text")
                    .put("text", userPrompt)
            )
        }

        val payload = JSONObject().apply {
            put("model", modelId)
            put("max_tokens", 900)
            put("temperature", 0.15)
            put("system", systemPrompt)
            put(
                "messages",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("content", contentArr)
                )
            )
        }

        val res = executeHttp(
            url = "$base/messages",
            method = "POST",
            headers = mapOf(
                "x-api-key" to apiKey,
                "anthropic-version" to "2023-06-01",
            ),
            body = payload.toString(),
        )
        if (res.code !in 200..299) {
            val errText = extractErrorMessage(res.body)
            if (screenshotBase64Jpeg != null && res.code == 400 && errText.lowercase().contains("image")) {
                throw VisionUnsupportedException(errText)
            }
            throw IllegalStateException("Ошибка Anthropic (${res.code}): $errText")
        }

        val root = JSONObject(res.body)
        val content = root.optJSONArray("content") ?: JSONArray()
        return buildString {
            for (i in 0 until content.length()) {
                val block = content.optJSONObject(i) ?: continue
                if (block.optString("type") == "text") {
                    append(block.optString("text"))
                }
            }
        }
    }

    fun parseDecisionFromLlmOutput(rawOutput: String): AgentActionDecision {
        val withoutThink = rawOutput.replace(Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE), "")
            .trim()

        val jsonCandidate = extractFirstJsonObject(withoutThink)
            ?: throw IllegalStateException("Модель вернула некорректный формат ответа: ${withoutThink.take(140)}")

        val obj = JSONObject(jsonCandidate)
        val action = obj.optString("action", "wait").trim().lowercase()
        val thought = obj.optString("thought", "").trim()
        val status = obj.optString("status_text")
            .ifBlank { thought.take(65) }
            .ifBlank { "Выполняю: $action" }

        return AgentActionDecision(
            thought = thought,
            statusText = status,
            action = action,
            elementId = obj.optInt("element_id", -1),
            x = obj.optInt("x", -1),
            y = obj.optInt("y", -1),
            x2 = obj.optInt("x2", -1),
            y2 = obj.optInt("y2", -1),
            text = obj.optString("text", ""),
            clearFirst = obj.optBoolean("clear_first", true),
            pressEnter = obj.optBoolean("press_enter", false),
            direction = obj.optString("direction", "down").lowercase(),
            appName = obj.optString("app_name", ""),
            waitMs = obj.optLong("wait_ms", 1500L).coerceIn(300L, 8000L),
            summary = obj.optString("summary", "").ifBlank { obj.optString("question", "") },
        )
    }

    private fun extractFirstJsonObject(input: String): String? {
        val start = input.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escape = false
        for (i in start until input.length) {
            val ch = input[i]
            if (escape) {
                escape = false
                continue
            }
            if (ch == '\\' && inString) {
                escape = true
                continue
            }
            if (ch == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (ch == '{') depth++
                else if (ch == '}') {
                    depth--
                    if (depth == 0) {
                        return input.substring(start, i + 1)
                    }
                }
            }
        }
        return null
    }

    private fun extractErrorMessage(body: String): String {
        if (body.isBlank()) return "Пустой ответ сервера"
        return runCatching {
            val obj = JSONObject(body)
            val err = obj.opt("error")
            when (err) {
                is JSONObject -> err.optString("message").ifBlank { body.take(180) }
                is String -> err
                else -> obj.optString("message").ifBlank { body.take(180) }
            }
        }.getOrDefault(body.take(180))
    }

    private fun executeHttp(
        url: String,
        method: String,
        headers: Map<String, String>,
        body: String?,
    ): HttpResult {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20_000
            readTimeout = 65_000
            doInput = true
            setRequestProperty("Accept", "application/json")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        return try {
            if (body != null) {
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(body)
                    writer.flush()
                }
            }
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val text = if (stream != null) {
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
            } else {
                ""
            }
            HttpResult(status, text)
        } finally {
            conn.disconnect()
        }
    }
}
