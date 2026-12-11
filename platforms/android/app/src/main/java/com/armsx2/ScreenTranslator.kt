// SPDX-License-Identifier: GPL-3.0+
package com.armsx2

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.TypedValue
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.edit
import com.armsx2.i18n.I18n
import com.armsx2.runtime.MainActivityRuntime
import com.armsx2.ui.WelcomeBanner
import kr.co.iefriends.pcsx2.NativeApp
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * MatePad fork: translate the Japanese or English text on the game screen into Thai with an AI vision model.
 *
 * On demand only (a hotkey or the quick-menu button), never continuously, so it costs nothing while
 * playing. One press: capture the emulated frame (the core's own screenshot, no touch overlay),
 * pause, send it to an OpenAI-compatible chat/completions endpoint with a vision model, and show the
 * Thai text in a dialog. Closing the dialog resumes the game.
 *
 * The endpoint is configurable (base URL, API key, model), so any OpenAI-compatible router works:
 * OmniRoute, OpenRouter, a local server. Nothing depends on Google services.
 */
object ScreenTranslator {
    private const val PREF_URL = "translate.baseUrl"
    private const val PREF_KEY = "translate.apiKey"
    private const val PREF_MODEL = "translate.model"
    private const val PREF_ENGINE = "translate.engine"

    /** Where the translation runs: on the tablet (downloaded Qwen-VL) or a hosted endpoint. */
    const val ENGINE_LOCAL = "local"
    const val ENGINE_CLOUD = "cloud"

    /** No server is built in: the player types their own OpenAI-compatible address (e.g. OmniRoute). */
    const val DEFAULT_URL = ""
    const val DEFAULT_MODEL = "cx/gpt-6-luna"

    private const val CAPTURE_TIMEOUT_MS = 20000
    private const val MAX_WIDTH = 960
    private const val AUTO_SAMPLE_MS = 1200L
    private const val AUTO_MIN_GAP_MS = 2500L

    /** Nebula X2: the floating 文 button on the game screen. */
    val floatButton = androidx.compose.runtime.mutableStateOf(
        runCatching { com.armsx2.runtime.MainActivityRuntime.prefs.getBoolean("translate.floatButton", true) }.getOrDefault(true),
    )
    fun setFloatButton(on: Boolean) {
        floatButton.value = on
        runCatching { com.armsx2.runtime.MainActivityRuntime.prefs.edit().putBoolean("translate.floatButton", on).apply() }
    }

    private val SYSTEM_PROMPT = """
        You translate video game screens for a Thai player.
        Read ALL foreign-language text visible in the screenshot (dialogue, menus, item names, signs).
        It is usually Japanese or English; translate whichever language is on screen.
        Translate it into natural, easy-to-read Thai. Keep the order it appears on screen, one line per
        text box or menu item. Keep character names consistent and write them in Thai script.
        For menus, put the Thai first and the original text in brackets, e.g. "เริ่มเกม (ゲームスタート)" or "เริ่มเกม (New Game)".
        Reply with the Thai translation only, no explanations.
        If there is no Japanese or English text, reply exactly: -
    """.trimIndent()

    /** What the captured screen is used for. */
    enum class Mode(val titleKey: String, val workingKey: String) {
        TRANSLATE("translate.title", "translate.working"),
        GUIDE("guide.title", "guide.working"),
        VOCAB("vocab.title", "vocab.working"),
    }

    private fun gameName(): String {
        val g = MainActivityRuntime.currentGame.value ?: return "an unknown PlayStation 2 game"
        val t = g.displayTitle(true).ifBlank { g.title }
        return if (g.serial.isNullOrBlank()) t else "$t (${g.serial})"
    }

    private fun guidePrompt() = """
        You are a friendly expert game guide helping a Thai player who is stuck.
        The game is: ${gameName()}. Use what you know about this game and its walkthroughs.
        Look at the screenshot: work out where the player is and what is happening (menu, map, dialogue, battle, puzzle).
        Then answer in Thai, short and practical:
        1. ตอนนี้อยู่ตรงไหน / เกิดอะไรขึ้น (one line)
        2. ต้องทำอะไรต่อ (2 to 4 bullet steps, concrete: where to go, who to talk to, which button)
        3. เคล็ดลับ (one tip, e.g. boss weakness, item to use), only if you are fairly sure.
        If you are not sure about this exact spot, say so honestly and give the best general advice.
        Do not invent item or place names you are not sure of.
    """.trimIndent()

    private val VOCAB_PROMPT = """
        You help a Thai player learn Japanese from a game screen.
        List up to 8 useful Japanese words or short phrases visible in the screenshot (skip ones that are obvious or English).
        One per line, exactly this format:
        日本語 | reading in hiragana | Thai meaning
        Reply with the list only. If there is no Japanese text, reply exactly: -
    """.trimIndent()

    private fun systemFor(mode: Mode) = when (mode) {
        Mode.TRANSLATE -> SYSTEM_PROMPT
        Mode.GUIDE -> guidePrompt()
        Mode.VOCAB -> VOCAB_PROMPT
    }

    private fun userFor(mode: Mode) = when (mode) {
        Mode.TRANSLATE -> "Translate this game screen into Thai."
        Mode.GUIDE -> "I'm stuck here. What should I do next?"
        Mode.VOCAB -> "List the Japanese vocabulary on this screen."
    }

    @Volatile private var busy = false

    // ---- settings ----------------------------------------------------------------------------

    var baseUrl: String
        get() = MainActivityRuntime.prefs.getString(PREF_URL, null)?.takeIf { it.isNotBlank() } ?: DEFAULT_URL
        set(v) = MainActivityRuntime.prefs.edit { putString(PREF_URL, v.trim()) }

    var apiKey: String
        get() = MainActivityRuntime.prefs.getString(PREF_KEY, "") ?: ""
        set(v) = MainActivityRuntime.prefs.edit { putString(PREF_KEY, v.trim()) }

    var model: String
        get() = MainActivityRuntime.prefs.getString(PREF_MODEL, null)?.takeIf { it.isNotBlank() } ?: DEFAULT_MODEL
        set(v) = MainActivityRuntime.prefs.edit { putString(PREF_MODEL, v.trim()) }

    /** Nebula X2: online only. The on-device Qwen-VL took 30 s or more per screen on a tablet. */
    var engine: String
        get() = ENGINE_CLOUD
        set(@Suppress("UNUSED_PARAMETER") v) {}

    /** Delete on-device models left by older versions (gigabytes nothing uses any more). */
    fun removeLocalModels(context: android.content.Context) {
        kotlin.concurrent.thread(isDaemon = true, name = "rm-models") {
            runCatching { File(context.filesDir, "models").deleteRecursively() }
        }
    }

    // ---- auto mode ---------------------------------------------------------------------------

    /** Translate by itself when the screen settles on something new. Off by default (tokens). */
    val auto = androidx.compose.runtime.mutableStateOf(
        runCatching { MainActivityRuntime.prefs.getBoolean("translate.auto", false) }.getOrDefault(false),
    )
    /** The latest automatic translation, shown as a subtitle bar over the game. */
    val subtitle = androidx.compose.runtime.mutableStateOf<String?>(null)
    @Volatile private var autoThread: Thread? = null

    fun setAuto(on: Boolean) {
        auto.value = on
        runCatching { MainActivityRuntime.prefs.edit().putBoolean("translate.auto", on).apply() }
        if (!on) subtitle.value = null
        startAutoIfNeeded()
    }

    fun startAutoIfNeeded() {
        if (!auto.value || autoThread?.isAlive == true) return
        autoThread = kotlin.concurrent.thread(isDaemon = true, name = "translate-auto") { autoLoop() }
    }

    private fun autoLoop() {
        var prev: ByteArray? = null      // last sample
        var handled: ByteArray? = null   // last screen sent (or answered from the cache)
        var lastCall = 0L
        while (auto.value) {
            Thread.sleep(AUTO_SAMPLE_MS)
            val act = MainActivityRuntime.instance ?: continue
            val running = MainActivityRuntime.eState.value == EmuState.RUNNING &&
                !com.armsx2.ui.WindowImpl.overlayVisible.value && !com.armsx2.ui.WindowImpl.showLibrary.value
            if (!running || busy || apiKey.isBlank() || baseUrl.isBlank()) { prev = null; continue }
            val bmp = pixelCopy() ?: continue
            val thumb = TranslationCache.thumbnail(bmp)
            val p = prev
            prev = thumb
            val h = handled
            // The screen moved on from what the subtitle describes: take it down.
            if (h != null && subtitle.value != null && !TranslationCache.same(thumb, h)) subtitle.value = null
            // Only a screen that has held still for one sample and is new. Moving gameplay never settles.
            if (p == null || !TranslationCache.same(thumb, p)) continue
            if (h != null && TranslationCache.same(thumb, h)) continue
            handled = thumb
            val cached = TranslationCache.find(act, thumb)
            if (cached != null) { show(cached); continue }
            val wait = AUTO_MIN_GAP_MS - (System.currentTimeMillis() - lastCall)
            if (wait > 0) Thread.sleep(wait)
            lastCall = System.currentTimeMillis()
            runCatching { requestTranslation(bmp) }
                .onSuccess { text ->
                    TranslationCache.put(act, thumb, text)
                    if (text != I18n.get("translate.noText")) com.armsx2.assist.StoryLog.add(act, text)
                    show(text)
                }
        }
        subtitle.value = null
    }

    private fun show(text: String) {
        subtitle.value = text.takeIf { it.isNotBlank() && it != I18n.get("translate.noText") }
    }

    private fun endpoint(path: String) = baseUrl.trimEnd('/') + path

    // ---- translate ---------------------------------------------------------------------------

    /** The hotkey / menu entry point. Safe to call from any thread. */
    fun translate(activity: Activity, skipCache: Boolean = false, mode: Mode = Mode.TRANSLATE) {
        if (busy) return
        val local = false
        if (!local && (apiKey.isBlank() || baseUrl.isBlank())) {
            WelcomeBanner.show(I18n.get("translate.needKey"))
            return
        }
        if (MainActivityRuntime.eState.value == EmuState.STOPPED) return
        busy = true
        WelcomeBanner.show(I18n.get(if (local) "translate.workingLocal" else mode.workingKey))
        kotlin.concurrent.thread(isDaemon = true, name = "screen-translate") {
            var paused = false
            try {
                val bmp = captureBitmap(activity) ?: throw IllegalStateException(I18n.get("translate.captureFailed"))
                // Freeze the game while the player reads. userHeldPause keeps the stuck-pause
                // backstop from resuming it under the dialog.
                MainActivityRuntime.userHeldPause.value = true
                MainActivityRuntime.pause()
                paused = true
                // Same screen as before: reuse the stored translation, no API call.
                val text = if (mode == Mode.TRANSLATE) {
                    val thumb = TranslationCache.thumbnail(bmp)
                    val cached = if (skipCache) null else TranslationCache.find(activity, thumb)
                    (cached ?: (if (local) translateOnDevice(activity, bmp, mode) else requestTranslation(bmp, mode))
                        .also { TranslationCache.put(activity, thumb, it) })
                        .also { if (cached == null) com.armsx2.assist.StoryLog.add(activity, it) }
                } else {
                    (if (local) translateOnDevice(activity, bmp, mode) else requestTranslation(bmp, mode))
                        .also { if (mode == Mode.VOCAB) com.armsx2.assist.VocabBook.addFrom(activity, it) }
                }
                activity.runOnUiThread { showResult(activity, text, mode) }
            } catch (t: Throwable) {
                if (paused) MainActivityRuntime.resume()
                val msg = I18n.get("translate.failed").replace("{error}", t.message ?: t.javaClass.simpleName)
                activity.runOnUiThread { WelcomeBanner.show(msg) }
                busy = false
            }
        }
    }

    /** No model yet: offer the download right here instead of sending the player to Settings. */
    private fun offerModelDownload(activity: Activity) {
        val m = com.armsx2.translate.LocalModel.current(activity)
        if (com.armsx2.translate.LocalModel.downloading.value != null) {
            WelcomeBanner.show(I18n.get("translate.local.downloading").replace("{pct}", (com.armsx2.translate.LocalModel.progress.value * 100).toInt().toString()))
            return
        }
        activity.runOnUiThread {
            AlertDialog.Builder(activity)
                .setTitle(I18n.get("model.ask.title"))
                .setMessage(I18n.get("model.ask.body").replace("{name}", m.label).replace("{mb}", m.approxMb.toString()))
                .setPositiveButton(I18n.get("translate.local.download")) { _, _ ->
                    com.armsx2.translate.LocalModel.download(activity, m)
                    WelcomeBanner.show(I18n.get("model.ask.started"))
                }
                .setNegativeButton(I18n.get("translate.cancel"), null)
                .show()
        }
    }

    /**
     * The current game frame. First a copy of the game surface (PixelCopy: instant, and no touch
     * controls, which live in other views). If that fails, the core's own PNG screenshot, which on
     * an upscaled frame can take several seconds to compress.
     */
    private fun captureBitmap(activity: Activity): Bitmap? {
        pixelCopy()?.let { return it }
        val png = capture(activity) ?: return null
        return BitmapFactory.decodeFile(png.absolutePath).also { png.delete() }
    }

    private fun pixelCopy(): Bitmap? {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.N) return null
        val view = MainActivityRuntime.surface.value as? android.view.SurfaceView ?: return null
        val surface = view.holder?.surface?.takeIf { it.isValid } ?: return null
        val w = view.width
        val h = view.height
        if (w <= 0 || h <= 0) return null
        return runCatching {
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val done = java.util.concurrent.CountDownLatch(1)
            var result = android.view.PixelCopy.ERROR_UNKNOWN
            val thread = android.os.HandlerThread("translate-copy").apply { start() }
            try {
                android.view.PixelCopy.request(surface, bmp, { code -> result = code; done.countDown() }, android.os.Handler(thread.looper))
                done.await(3, java.util.concurrent.TimeUnit.SECONDS)
            } finally { thread.quitSafely() }
            bmp.takeIf { result == android.view.PixelCopy.SUCCESS && !isBlank(it) }
        }.getOrNull()
    }

    /** An all-black copy (some drivers hand back nothing): treat as failed and use the core instead. */
    private fun isBlank(b: Bitmap): Boolean {
        val stepX = maxOf(1, b.width / 16)
        val stepY = maxOf(1, b.height / 16)
        var y = stepY / 2
        while (y < b.height) {
            var x = stepX / 2
            while (x < b.width) {
                if (b.getPixel(x, y) and 0x00FFFFFF != 0) return false
                x += stepX
            }
            y += stepY
        }
        return true
    }

    /** Ask the core for a PNG of the current frame and wait until it is fully written. */
    private fun capture(activity: Activity): File? {
        val dir = File(activity.cacheDir, "translate").apply { mkdirs() }
        // Only old leftovers: a save from a press a moment ago may still be compressing.
        dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 120_000 }?.forEach { it.delete() }
        val target = File(dir, "frame_${System.currentTimeMillis()}.png")
        runCatching { NativeApp.saveScreenshot(target.absolutePath) }.onFailure { return null }
        var waited = 0
        while (waited < CAPTURE_TIMEOUT_MS) {
            Thread.sleep(50)
            waited += 50
            if (Screenshots.isCompletePng(target)) return target
        }
        return null
    }

    /** JPEG, at most [MAX_WIDTH] wide: plenty for reading text, and far smaller than the PNG. */
    private fun encodeImage(src: Bitmap): String {
        val bmp = if (src.width > MAX_WIDTH) {
            Bitmap.createScaledBitmap(src, MAX_WIDTH, src.height * MAX_WIDTH / src.width, true)
        } else src
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 75, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    /** On the tablet's CPU this takes from about half a minute to a couple of minutes, so it gets a
     *  waiting dialog with a cancel button rather than a banner. */
    private fun translateOnDevice(activity: Activity, bmp: Bitmap, mode: Mode = Mode.TRANSLATE): String {
        var waiting: AlertDialog? = null
        activity.runOnUiThread {
            waiting = AlertDialog.Builder(activity)
                .setTitle(I18n.get(mode.titleKey))
                .setMessage(I18n.get("translate.workingLocal"))
                .setCancelable(false)
                .setNegativeButton(I18n.get("translate.cancel")) { _, _ -> com.armsx2.translate.LocalVlm.cancel() }
                .show()
        }
        try {
            // Small models sometimes add the "no text" dash after a real answer: drop lone dashes.
            val text = com.armsx2.translate.LocalVlm.translate(activity, bmp, systemFor(mode), userFor(mode), if (mode == Mode.GUIDE) 700 else 512)
                .lines().filter { it.trim() != "-" }.joinToString("\n").trim()
            return if (text.isEmpty() || text == "-") I18n.get("translate.noText") else text
        } finally {
            activity.runOnUiThread { runCatching { waiting?.dismiss() } }
        }
    }

    private fun requestTranslation(png: Bitmap, mode: Mode = Mode.TRANSLATE): String {
        val body = JSONObject()
            .put("model", model)
            .put("temperature", 0.2)
            .put("max_tokens", 600)
            .put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", systemFor(mode)))
                    .put(
                        JSONObject().put("role", "user").put(
                            "content",
                            JSONArray()
                                .put(JSONObject().put("type", "text").put("text", userFor(mode)))
                                .put(
                                    JSONObject().put("type", "image_url").put(
                                        "image_url",
                                        JSONObject().put("url", "data:image/jpeg;base64," + encodeImage(png)),
                                    ),
                                ),
                        ),
                    ),
            )
        val json = JSONObject(post(endpoint("/chat/completions"), body.toString()))
        val content = json.getJSONArray("choices").getJSONObject(0).getJSONObject("message").opt("content")
        val text = when (content) {
            is String -> content
            // Some routers return content as an array of parts.
            is JSONArray -> (0 until content.length()).joinToString("") { content.optJSONObject(it)?.optString("text").orEmpty() }
            else -> ""
        }.trim()
        return if (text.isEmpty() || text == "-") I18n.get("translate.noText") else text
    }

    /** Text-only request (no picture) on whichever engine is chosen. Blocking. */
    fun complete(context: android.content.Context, system: String, user: String): String {
        if (engine == ENGINE_LOCAL) return com.armsx2.translate.LocalVlm.complete(context, system, user)
        if (apiKey.isBlank() || baseUrl.isBlank()) throw IllegalStateException(I18n.get("translate.needKey"))
        val body = JSONObject().put("model", model).put("temperature", 0.3).put(
            "messages",
            JSONArray()
                .put(JSONObject().put("role", "system").put("content", system))
                .put(JSONObject().put("role", "user").put("content", user)),
        )
        val json = JSONObject(post(endpoint("/chat/completions"), body.toString()))
        val content = json.getJSONArray("choices").getJSONObject(0).getJSONObject("message").opt("content")
        return when (content) {
            is String -> content
            is JSONArray -> (0 until content.length()).joinToString("") { content.optJSONObject(it)?.optString("text").orEmpty() }
            else -> ""
        }.trim()
    }

    private fun post(url: String, payload: String): String = http(url, "POST", payload)

    private fun http(url: String, method: String, payload: String?): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 15_000
            conn.readTimeout = 90_000
            conn.setRequestProperty("Authorization", "Bearer $apiKey")
            conn.setRequestProperty("Accept", "application/json")
            if (payload != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val detail = runCatching { JSONObject(text).getJSONObject("error").getString("message") }.getOrNull()
                    ?: text.take(200)
                throw IllegalStateException("HTTP $code $detail")
            }
            return text
        } finally {
            conn.disconnect()
        }
    }

    /** Model ids from the endpoint's /models list (blocking; call off the main thread). */
    fun fetchModels(): List<String> {
        val json = JSONObject(http(endpoint("/models"), "GET", null))
        val data = json.optJSONArray("data") ?: return emptyList()
        return (0 until data.length()).mapNotNull { data.optJSONObject(it)?.optString("id")?.takeIf(String::isNotBlank) }.sorted()
    }

    private fun showResult(activity: Activity, text: String, mode: Mode = Mode.TRANSLATE) {
        val pad = (16 * activity.resources.displayMetrics.density).toInt()
        val view = TextView(activity).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setLineSpacing(0f, 1.2f)
            setTextIsSelectable(true)
            setPadding(pad, pad, pad, pad)
        }
        val done = {
            busy = false
            MainActivityRuntime.resume()
        }
        AlertDialog.Builder(activity)
            .setTitle(I18n.get(mode.titleKey))
            .setView(ScrollView(activity).apply { addView(view) })
            .setPositiveButton(I18n.get("translate.continue")) { _, _ -> }
            .setNeutralButton(I18n.get("translate.again")) { _, _ ->
                // Resume first so the next capture sees a moving game, then translate again.
                activity.window.decorView.postDelayed({ translate(activity, skipCache = true, mode = mode) }, 300)
            }
            .setOnDismissListener { done() }
            .show()
    }
}
