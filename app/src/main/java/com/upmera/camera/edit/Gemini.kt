package com.upmera.camera.edit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** A problem to show to the user as it is. */
class GeminiException(message: String, val code: Int = 0) : IOException(message)

/** The user's own Gemini API key and the image model in use. Private to the app, never backed up. */
class GeminiSettings(context: Context) {
    private val file = File(context.noBackupFilesDir, "gemini.json")
    private var json = runCatching { JSONObject(file.readText()) }.getOrElse { JSONObject() }

    var apiKey: String?
        get() = json.optString("key").ifEmpty { null }
        set(v) = put("key", v)

    var model: String?
        get() = json.optString("model").ifEmpty { null }
        set(v) = put("model", v)

    @Synchronized
    private fun put(name: String, value: String?) {
        json = JSONObject(json.toString()).apply { if (value == null) remove(name) else put(name, value) }
        file.writeText(json.toString())
    }
}

/** Picks the image model from what the key can use, as model names come and go. */
object GeminiModels {
    /** Best first: fast editing models, newest first; "pro" (expensive) and previews last. */
    fun rank(names: List<String>): List<String> = names
        .map { it.removePrefix("models/") }
        .filter { it.startsWith("gemini") && ("image" in it || "nano-banana" in it) }
        .distinct()
        .sortedWith(
            compareBy<String> {
                when {
                    "preview" in it || "exp" in it -> 4
                    "pro" in it -> 3
                    "lite" in it -> 2
                    "flash-image" in it -> 0
                    else -> 1
                }
            }.thenByDescending { version(it) },
        )

    private fun version(name: String): Float =
        Regex("""\d+(\.\d+)?""").find(name)?.value?.toFloatOrNull() ?: 0f
}

/** Something that returns an edited version of the first picture. */
fun interface PictureEditor {
    fun edit(prompt: String, images: List<Bitmap>, ratio: String?): Bitmap
}

/** Minimal client for the Gemini API. All calls block: use them off the main thread. */
class GeminiClient(private val settings: GeminiSettings) : PictureEditor {

    /** Checks [key] and remembers it together with the best image model it can use. */
    fun connect(key: String) {
        val model = findModel(key)
        settings.apiKey = key
        settings.model = model
    }

    private fun findModel(key: String): String {
        val names = mutableListOf<String>()
        var page = ""
        do {
            val r = JSONObject(request("GET", "models?pageSize=1000$page", key, null))
            val models = r.optJSONArray("models") ?: JSONArray()
            for (i in 0 until models.length()) {
                val m = models.getJSONObject(i)
                val methods = m.optJSONArray("supportedGenerationMethods")?.toString() ?: ""
                if ("\"generateContent\"" in methods) names += m.getString("name")
            }
            val next = r.optString("nextPageToken")
            page = "&pageToken=$next"
        } while (next.isNotEmpty())
        return GeminiModels.rank(names).firstOrNull()
            ?: throw GeminiException("이 API 키로 쓸 수 있는 이미지 편집 모델이 없어요")
    }

    /** Sends the prompt and pictures, returns the edited picture. */
    override fun edit(prompt: String, images: List<Bitmap>, ratio: String?): Bitmap {
        val key = settings.apiKey ?: throw GeminiException("Gemini API 키를 먼저 넣어 주세요")
        val model = settings.model ?: findModel(key).also { settings.model = it }
        val parts = JSONArray().put(JSONObject().put("text", prompt))
        images.forEach { image ->
            val bytes = ByteArrayOutputStream().also { image.compress(Bitmap.CompressFormat.JPEG, 93, it) }.toByteArray()
            parts.put(
                JSONObject().put(
                    "inlineData",
                    JSONObject().put("mimeType", "image/jpeg").put("data", Base64.encodeToString(bytes, Base64.NO_WRAP)),
                ),
            )
        }
        val config = JSONObject().put("responseModalities", JSONArray().put("TEXT").put("IMAGE"))
        if (ratio != null) config.put("imageConfig", JSONObject().put("aspectRatio", ratio))
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            .put("generationConfig", config)
            .toString()

        val response = try {
            request("POST", "models/$model:generateContent", key, body)
        } catch (e: GeminiException) {
            // The model was retired: pick a current one and try once more.
            if (e.code != 404) throw e
            val current = findModel(key)
            if (current == model) throw e
            settings.model = current
            request("POST", "models/$current:generateContent", key, body)
        }
        return readImage(JSONObject(response))
    }

    private fun readImage(response: JSONObject): Bitmap {
        val candidate = response.optJSONArray("candidates")?.optJSONObject(0)
        val parts = candidate?.optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
        for (i in parts.length() - 1 downTo 0) {
            val part = parts.getJSONObject(i)
            if (part.optBoolean("thought")) continue // drafts of thinking models
            val data = part.optJSONObject("inlineData")?.optString("data") ?: continue
            val bytes = Base64.decode(data, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { return it }
        }
        val reason = response.optJSONObject("promptFeedback")?.optString("blockReason")?.ifEmpty { null }
            ?: candidate?.optString("finishReason")?.ifEmpty { null }
        throw GeminiException(
            when {
                reason == null || reason == "STOP" || reason == "NO_IMAGE" -> "Gemini가 사진을 돌려주지 않았어요. 다시 시도해 주세요"
                else -> "Gemini가 이 사진의 편집을 거절했어요 ($reason)"
            },
        )
    }

    private fun request(method: String, path: String, key: String, body: String?): String {
        val c = URL("https://generativelanguage.googleapis.com/v1beta/$path").openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 20_000
            c.readTimeout = 150_000
            c.setRequestProperty("x-goog-api-key", key)
            if (body != null) {
                val bytes = body.toByteArray()
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.setFixedLengthStreamingMode(bytes.size)
                c.outputStream.use { it.write(bytes) }
            }
            val code = c.responseCode
            if (code in 200..299) return c.inputStream.use { it.readBytes().decodeToString() }
            throw describe(code, c.errorStream?.use { it.readBytes().decodeToString() } ?: "")
        } finally {
            c.disconnect()
        }
    }

    private fun describe(code: Int, body: String): GeminiException {
        val detail = runCatching { JSONObject(body).getJSONObject("error").getString("message") }.getOrNull()?.take(160)
        val text = when {
            "API_KEY_INVALID" in body || code == 401 -> "API 키가 맞지 않아요. 다시 확인해 주세요"
            code == 403 -> "이 API 키로는 Gemini를 쓸 수 없어요 (403)"
            code == 404 -> "Gemini 이미지 모델을 찾지 못했어요 (404)"
            code == 429 -> "사용 한도를 넘었어요. 이미지 편집은 결제 등록이 필요할 수 있어요 (Google AI Studio → 결제)"
            code >= 500 -> "Gemini가 지금 바빠요. 잠시 뒤 다시 시도해 주세요 ($code)"
            else -> "Gemini 오류 ($code)"
        }
        val known = code in listOf(401, 429) || code >= 500 || "API_KEY_INVALID" in body
        return GeminiException(if (known || detail == null) text else "$text: $detail", code)
    }
}
