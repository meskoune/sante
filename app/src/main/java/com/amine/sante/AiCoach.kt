package com.amine.sante

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Coach IA : L'utilisateur ajoute SA propre clé API (Gemini, OpenAI, Claude, NVIDIA ou Meta).
 *
 * Sécurité :
 * - La clé est chiffrée avec Android Keystore (AES/GCM) et stockée dans un
 *   fichier de préférences séparé ("amine_sante_ai"), jamais dans les
 *   préférences principales : elle n'est donc JAMAIS incluse dans les
 *   sauvegardes locale ou Google Drive (Prefs.exportJson ne lit que le
 *   fichier principal, et exclut en plus toute clé "ai_" par sécurité).
 * - La clé n'est envoyée qu'au fournisseur choisi, dans l'en-tête HTTPS de
 *   la requête. Aucun serveur intermédiaire.
 * - L'historique de conversation est local, dans le même fichier séparé,
 *   effaçable à tout moment.
 */
object AiCoach {

    private const val PREFS_NAME = "amine_sante_ai"
    private const val KEYSTORE_ALIAS = "amine_sante_ai_key"

    val PROVIDERS = listOf("gemini", "openai", "claude", "nvidia", "meta")

    fun providerLabel(provider: String): String = when (provider) {
        "openai" -> "OpenAI"
        "claude" -> "Anthropic Claude"
        "nvidia" -> "NVIDIA"
        "meta" -> "Meta Llama"
        else -> "Google Gemini"
    }

    fun defaultModel(provider: String): String = when (provider) {
        "openai" -> "gpt-4o-mini"
        "claude" -> "claude-sonnet-4-5"
        "nvidia" -> "nvidia/nemotron-3.5-lightning-30b-a3b"
        "meta" -> "llama-3.3-70b-instruct"
        else -> "gemini-3.5-flash-lite"
    }

    private fun prefs(c: Context): SharedPreferences =
        c.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun provider(c: Context): String =
        prefs(c).getString("provider", "gemini")?: "gemini"

    fun setProvider(c: Context, v: String) =
        prefs(c).edit().putString("provider", v).apply()

    /** Anciens modèles par défaut retirés par les fournisseurs (v2.9.2). */
    private val OUTDATED_MODELS = mapOf(
        "gemini" to ("gemini-2.5-flash" to "gemini-3.5-flash-lite"),
        "nvidia" to ("meta/llama-3.3-70b-instruct" to
            "nvidia/nemotron-3.5-lightning-30b-a3b")
    )

    fun model(c: Context, provider: String = provider(c)): String {
        val stored = prefs(c).getString("model_$provider", null)
           ?.trim()?.takeIf { it.isNotBlank() }?: return defaultModel(provider)
        val outdated = OUTDATED_MODELS[provider]
        return if (outdated!= null && stored == outdated.first) outdated.second
        else stored
    }

    /**
     * Remplace en place les anciens modèles par défaut périmés, sans toucher
     * aux clés. Retourne les remplacements faits, pour les signaler dans la
     * carte Coach IA. Un modèle personnalisé différent n'est jamais modifié.
     */
    fun migrateOutdatedModels(c: Context): List<Triple<String, String, String>> {
        val done = mutableListOf<Triple<String, String, String>>()
        val editor = prefs(c).edit()
        for ((provider, pair) in OUTDATED_MODELS) {
            val stored = prefs(c).getString("model_$provider", null)?.trim()
            if (stored == pair.first) {
                editor.putString("model_$provider", pair.second)
                done += Triple(provider, pair.first, pair.second)
            }
        }
        if (done.isNotEmpty()) editor.apply()
        return done
    }

    fun setModel(c: Context, provider: String, v: String) =
        prefs(c).edit().putString("model_$provider", v.trim()).apply()

    fun sendHealthData(c: Context): Boolean =
        prefs(c).getBoolean("send_health_data", true)

    fun setSendHealthData(c: Context, v: Boolean) =
        prefs(c).edit().putBoolean("send_health_data", v).apply()

    // --- Clé API chiffrée (Android Keystore AES/GCM) ---

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getEntry(KEYSTORE_ALIAS, null) as? KeyStore.SecretKeyEntry)
           ?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore"
        )
        generator.init(
            KeyGenParameterSpec.Builder(
                KEYSTORE_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
               .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
               .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
               .setKeySize(256)
               .build()
        )
        return generator.generateKey()
    }

    /** Enregistre la clé du fournisseur, chiffrée. Retourne false si échec. */
    fun saveApiKey(c: Context, provider: String, key: String): Boolean {
        val clean = key.trim()
        if (clean.isEmpty()) return false
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey())
            val encrypted = cipher.doFinal(clean.toByteArray(Charsets.UTF_8))
            val stored = "enc:" +
                Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
                Base64.encodeToString(encrypted, Base64.NO_WRAP)
            prefs(c).edit().putString("key_$provider", stored).apply()
            true
        } catch (e: Exception) {
            // Repli honnête : préférences privées de l'app (toujours hors
            // sauvegarde), si le Keystore est indisponible sur l'appareil.
            try {
                val stored = "plain:" + Base64.encodeToString(
                    clean.toByteArray(Charsets.UTF_8), Base64.NO_WRAP
                )
                prefs(c).edit().putString("key_$provider", stored).apply()
                true
            } catch (e2: Exception) {
                false
            }
        }
    }

    fun apiKey(c: Context, provider: String = provider(c)): String? {
        val stored = prefs(c).getString("key_$provider", null)?: return null
        return try {
            when {
                stored.startsWith("enc:") -> {
                    val parts = stored.split(":")
                    val iv = Base64.decode(parts[1], Base64.NO_WRAP)
                    val data = Base64.decode(parts[2], Base64.NO_WRAP)
                    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                    cipher.init(
                        Cipher.DECRYPT_MODE, secretKey(),
                        GCMParameterSpec(128, iv)
                    )
                    String(cipher.doFinal(data), Charsets.UTF_8)
                }
                stored.startsWith("plain:") -> String(
                    Base64.decode(stored.removePrefix("plain:"), Base64.NO_WRAP),
                    Charsets.UTF_8
                )
                else -> null
            }?.takeIf { it.isNotBlank() }
        } catch (e: Exception) {
            null
        }
    }

    fun hasApiKey(c: Context, provider: String = provider(c)): Boolean =
       !prefs(c).getString("key_$provider", null).isNullOrBlank()

    fun removeApiKey(c: Context, provider: String = provider(c)) =
        prefs(c).edit().remove("key_$provider").apply()

    // --- Historique de conversation local (effaçable) ---

    /** Messages (rôle "user"/"assistant", texte), du plus ancien au récent. */
    fun history(c: Context): List<Pair<String, String>> {
        val raw = prefs(c).getString("history", null)?: return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).map { i ->
                val item = array.getJSONObject(i)
                item.optString("role", "user") to item.optString("text", "")
            }.filter { it.second.isNotBlank() }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun appendExchange(c: Context, question: String, answer: String) {
        val messages = (history(c) + ("user" to question) +
            ("assistant" to answer)).takeLast(40)
        val array = JSONArray()
        for ((role, text) in messages) {
            array.put(JSONObject().put("role", role).put("text", text))
        }
        prefs(c).edit().putString("history", array.toString()).apply()
    }

    fun clearHistory(c: Context) =
        prefs(c).edit().remove("history").apply()

    // --- Appels aux fournisseurs ---

    sealed class Result {
        data class Ok(val text: String) : Result()
        /** kind : no_key / network / http ; detail : message fournisseur résumé. */
        data class Error(val kind: String, val httpCode: Int, val detail: String) :
            Result()
    }

    private fun systemPrompt(
        c: Context, arabic: Boolean, healthSummary: String?
    ): String {
        val start = Prefs.startWeightKg(c)
        val target = Prefs.targetWeightKg(c)
        val goalAr = if (start != null && target != null)
            "هدفه إنقاص وزنه من ${ProfileLogic.formatKg(start)} كلغ " +
                "إلى ${ProfileLogic.formatKg(target)} كلغ. "
        else "هدفه تحسين صحته خطوة بعد خطوة. "
        val goalFr = if (start != null && target != null)
            "Son objectif est de passer de ${ProfileLogic.formatKg(start)} kg " +
                "à ${ProfileLogic.formatKg(target)} kg. "
        else "Son objectif est d'améliorer sa santé, un pas à la fois. "
        val base = if (arabic) {
            "أنت مدرب صحي ودود داخل تطبيق «صحة». " + goalAr +
                "أجب بالعربية البسيطة " +
                "والواضحة، بنصائح عملية وقصيرة وقابلة للتطبيق اليوم. شجّعه دون " +
                "مبالغة. لا تقدّم أي تشخيص طبي ولا تصف أدوية؛ إذا كان السؤال " +
                "طبيا جديا (ألم، مرض، دواء) انصحه بمراجعة الطبيب. لا تخترع أرقاما " +
                "غير موجودة في ملخص بياناته."
        } else {
            "Tu es un coach santé bienveillant dans l'application « Santé ». " +
                goalFr +
                "Réponds en français simple et concret, avec des " +
                "conseils courts et applicables aujourd'hui. Encourage-le sans " +
                "exagérer. Ne pose aucun diagnostic médical et ne prescris aucun " +
                "médicament ; si la question est médicale sérieuse (douleur, " +
                "maladie, médicament), conseille-lui de voir un médecin. " +
                "N'invente aucun chiffre absent de son résumé de données."
        }
        return if (healthSummary.isNullOrBlank()) base
        else base + "\n\n" + (if (arabic) "ملخص بياناته الصحية اليوم:\n"
        else "Résumé de ses données santé du jour :\n") + healthSummary
    }

    /**
     * Pose une question au fournisseur choisi, avec SA clé.
     * [healthSummary] n'est envoyé que s'il est non null (interrupteur activé).
     */
    suspend fun ask(
        c: Context,
        question: String,
        healthSummary: String?,
        arabic: Boolean,
        maxTokens: Int = 1024,
        imageBase64: String? = null,
        includeHistory: Boolean = true
    ): Result = withContext(Dispatchers.IO) {
        val provider = provider(c)
        val key = apiKey(c, provider)
        if (key.isNullOrBlank()) {
            return@withContext Result.Error("no_key", 0, "")
        }
        val model = model(c, provider)
        val system = systemPrompt(c, arabic, healthSummary)
        // Contexte : les 10 derniers messages, puis la nouvelle question.
        val context = if (includeHistory) history(c).takeLast(10)
            else emptyList()
        try {
            when (provider) {
                "openai" -> askOpenAi(
                    "https://api.openai.com/v1/chat/completions",
                    key, model, system, context, question, maxTokens, imageBase64
                )
                // NVIDIA : API compatible OpenAI (clé Bearer nvapi-…)
                "nvidia" -> askOpenAi(
                    "https://integrate.api.nvidia.com/v1/chat/completions",
                    key, model, system, context, question, maxTokens
                )
                // Meta Llama : API officielle compatible OpenAI, clé Bearer.
                "meta" -> askOpenAi(
                    "https://api.llama.com/v1/chat/completions",
                    key, model, system, context, question, maxTokens
                )
                "claude" -> askClaude(
                    key, model, system, context, question, maxTokens, imageBase64
                )
                else -> askGemini(
                    key, model, system, context, question, maxTokens, imageBase64
                )
            }
        } catch (e: java.net.UnknownHostException) {
            Result.Error("network", 0, e.message?: "")
        } catch (e: java.net.SocketTimeoutException) {
            Result.Error("network", 0, e.message?: "")
        } catch (e: Exception) {
            Result.Error("network", 0, e.message?: e.javaClass.simpleName)
        }
    }

    /** Test clé + modèle : une toute petite question, sans données santé. */
    suspend fun testKey(c: Context, arabic: Boolean): Result =
        ask(c, if (arabic) "أجب بكلمة واحدة: جاهز" else "Réponds en un mot : prêt",
            healthSummary = null, arabic = arabic, maxTokens = 16)

    private class HttpReply(val code: Int, val body: String)

    private fun postJson(
        url: String,
        headers: Map<String, String>,
        body: JSONObject
    ): HttpReply {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 30_000
            connection.readTimeout = 60_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            for ((name, value) in headers) {
                connection.setRequestProperty(name, value)
            }
            connection.outputStream.use {
                it.write(body.toString().toByteArray(Charsets.UTF_8))
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream
            else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
               ?: ""
            return HttpReply(code, text)
        } finally {
            connection.disconnect()
        }
    }

    /** Message d'erreur du fournisseur, résumé simplement (tronqué). */
    private fun providerErrorDetail(body: String): String {
        return try {
            val root = JSONObject(body)
            val err = root.optJSONObject("error")
            val message = err?.optString("message")?.takeIf { it.isNotBlank() }
               ?: err?.optString("detail")?.takeIf { it.isNotBlank() }
               ?: root.optString("message").takeIf { it.isNotBlank() }
               ?: root.optString("detail").takeIf { it.isNotBlank() }
               ?: root.optString("title").takeIf { it.isNotBlank() }
               ?: body
            message.replace(Regex("\\s+"), " ").trim().take(300)
        } catch (e: Exception) {
            body.replace(Regex("\\s+"), " ").trim().take(300)
        }
    }

    private fun askGemini(
        key: String, model: String, system: String,
        context: List<Pair<String, String>>, question: String, maxTokens: Int,
        imageBase64: String? = null
    ): Result {
        val contents = JSONArray()
        for ((role, text) in context) {
            contents.put(
                JSONObject()
                   .put("role", if (role == "assistant") "model" else "user")
                   .put("parts", JSONArray().put(JSONObject().put("text", text)))
            )
        }
        val userParts = JSONArray().put(JSONObject().put("text", question))
        if (!imageBase64.isNullOrBlank()) {
            userParts.put(
                JSONObject().put(
                    "inline_data",
                    JSONObject().put("mime_type", "image/jpeg")
                       .put("data", imageBase64)
                )
            )
        }
        contents.put(
            JSONObject().put("role", "user").put("parts", userParts)
        )
        val body = JSONObject()
           .put(
                "systemInstruction",
                JSONObject().put(
                    "parts", JSONArray().put(JSONObject().put("text", system))
                )
            )
           .put("contents", contents)
           .put(
                "generationConfig",
                JSONObject().put("maxOutputTokens", maxTokens)
                   .put("temperature", 0.7)
            )
        val reply = postJson(
            "https://generativelanguage.googleapis.com/v1beta/models/" +
                "$model:generateContent",
            mapOf("x-goog-api-key" to key),
            body
        )
        if (reply.code!in 200..299) {
            return Result.Error("http", reply.code, providerErrorDetail(reply.body))
        }
        val root = JSONObject(reply.body)
        val blockReason = root.optJSONObject("promptFeedback")
           ?.optString("blockReason")?.takeIf { it.isNotBlank() }
        if (blockReason!= null) {
            return Result.Error("http", reply.code, "blocked: $blockReason")
        }
        val parts = root.optJSONArray("candidates")?.optJSONObject(0)
           ?.optJSONObject("content")?.optJSONArray("parts")
        val text = StringBuilder()
        if (parts!= null) {
            for (i in 0 until parts.length()) {
                text.append(parts.optJSONObject(i)?.optString("text")?: "")
            }
        }
        val answer = text.toString().trim()
        return if (answer.isNotEmpty()) Result.Ok(answer)
        else Result.Error("http", reply.code, providerErrorDetail(reply.body))
    }

    private fun askOpenAi(
        url: String,
        key: String, model: String, system: String,
        context: List<Pair<String, String>>, question: String, maxTokens: Int,
        imageBase64: String? = null
    ): Result {
        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", system))
        for ((role, text) in context) {
            messages.put(JSONObject().put("role", role).put("content", text))
        }
        if (!imageBase64.isNullOrBlank()) {
            val content = JSONArray()
               .put(JSONObject().put("type", "text").put("text", question))
               .put(
                    JSONObject().put("type", "image_url").put(
                        "image_url",
                        JSONObject().put(
                            "url", "data:image/jpeg;base64,$imageBase64"
                        )
                    )
                )
            messages.put(JSONObject().put("role", "user").put("content", content))
        } else {
            messages.put(JSONObject().put("role", "user").put("content", question))
        }
        val body = JSONObject()
           .put("model", model)
           .put("messages", messages)
           .put("max_tokens", maxTokens)
           .put("temperature", 0.7)
        val reply = postJson(
            url,
            mapOf("Authorization" to "Bearer $key"),
            body
        )
        if (reply.code!in 200..299) {
            return Result.Error("http", reply.code, providerErrorDetail(reply.body))
        }
        val answer = JSONObject(reply.body)
           .optJSONArray("choices")?.optJSONObject(0)
           ?.optJSONObject("message")?.optString("content")?.trim()?: ""
        return if (answer.isNotEmpty()) Result.Ok(answer)
        else Result.Error("http", reply.code, providerErrorDetail(reply.body))
    }

    private fun askClaude(
        key: String, model: String, system: String,
        context: List<Pair<String, String>>, question: String, maxTokens: Int,
        imageBase64: String? = null
    ): Result {
        // Claude exige une alternance user/assistant commençant par user.
        val merged = mutableListOf<Pair<String, String>>()
        for (message in context + ("user" to question)) {
            if (merged.isNotEmpty() && merged.last().first == message.first) {
                val last = merged.removeAt(merged.lastIndex)
                merged.add(last.first to (last.second + "\n" + message.second))
            } else {
                merged.add(message)
            }
        }
        while (merged.isNotEmpty() && merged.first().first!= "user") {
            merged.removeAt(0)
        }
        val messages = JSONArray()
        merged.forEachIndexed { index, (role, text) ->
            if (index == merged.lastIndex && role == "user" &&
               !imageBase64.isNullOrBlank()
            ) {
                val content = JSONArray()
                   .put(
                        JSONObject().put("type", "image").put(
                            "source",
                            JSONObject().put("type", "base64")
                               .put("media_type", "image/jpeg")
                               .put("data", imageBase64)
                        )
                    )
                   .put(JSONObject().put("type", "text").put("text", text))
                messages.put(JSONObject().put("role", role).put("content", content))
            } else {
                messages.put(JSONObject().put("role", role).put("content", text))
            }
        }
        val body = JSONObject()
           .put("model", model)
           .put("max_tokens", maxTokens)
           .put("system", system)
           .put("messages", messages)
        val reply = postJson(
            "https://api.anthropic.com/v1/messages",
            mapOf(
                "x-api-key" to key,
                "anthropic-version" to "2023-06-01"
            ),
            body
        )
        if (reply.code!in 200..299) {
            return Result.Error("http", reply.code, providerErrorDetail(reply.body))
        }
        val content = JSONObject(reply.body).optJSONArray("content")
        val text = StringBuilder()
        if (content!= null) {
            for (i in 0 until content.length()) {
                val block = content.optJSONObject(i)?: continue
                if (block.optString("type") == "text") {
                    text.append(block.optString("text"))
                }
            }
        }
        val answer = text.toString().trim()
        return if (answer.isNotEmpty()) Result.Ok(answer)
        else Result.Error("http", reply.code, providerErrorDetail(reply.body))
    }
}
