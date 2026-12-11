// SPDX-License-Identifier: GPL-3.0+
package com.armsx2.assist

import com.armsx2.GameInfo

/**
 * Nebula X2: PS2 games known to have a Thai fan translation, so the library can tell the player.
 * Names and credits only. The app never links to or downloads patches; players find them
 * themselves. Gathered from Thai fan-translation sites, 2026-12.
 */
object ThaiPatches {
    /** The library menu's list is open. */
    val showList = androidx.compose.runtime.mutableStateOf(false)

    data class Entry(val title: String, val team: String, val version: String, val match: List<String>, val serial: String = "", val url: String = "") {
        val cover: String get() = if (serial.isBlank()) "" else "https://raw.githubusercontent.com/xlenore/ps2-covers/main/covers/default/$serial.jpg"
    }

    private val bundled = listOf(
        Entry("God of War", "แมแปว", "USA", listOf("god of war"), "SCUS-97399", "https://maepaew.com/patch?game=17"),
        Entry("God of War II", "แมแปว", "USA", listOf("god of war ii", "god of war 2"), "SCUS-97481", "https://maepaew.com/patch?game=18"),
        Entry("Resident Evil 4", "แมแปว", "USA", listOf("resident evil 4", "biohazard 4"), "SLUS-21134", "https://maepaew.com/patch?game=11"),
        Entry("Onimusha: Warlords", "แมแปว", "USA", listOf("onimusha warlords", "onimusha 1"), "SLUS-20018", "https://maepaew.com/patch?game=15"),
        Entry("Tenchu: Wrath of Heaven", "แมแปว", "", listOf("tenchu wrath of heaven", "tenchu san"), "SLUS-20397", "https://maepaew.com/patch?game=12"),
        Entry("Captain Tsubasa", "ตลับเกมภาษาไทย", "", listOf("captain tsubasa"), "SLPS-25691", "https://talub-game-thai.pages.dev/game.html?game=captain-tsubasa-ps2"),
        Entry("Dragon Quest Characters: Torneko no Daibouken 3", "ตลับเกมภาษาไทย", "Japan", listOf("torneko"), "SLPM-62199", "https://talub-game-thai.pages.dev/game.html?game=torneko-no-daibouken-3"),
        Entry("Front Mission 5: Scars of the War", "ตลับเกมภาษาไทย", "Japan", listOf("front mission 5"), "SLPM-66205", "https://talub-game-thai.pages.dev/game.html?game=front-mission-5"),
        Entry("Harvest Moon: A Wonderful Life Special Edition", "ตลับเกมภาษาไทย", "", listOf("harvest moon a wonderful life", "bokujou monogatari oh wonderful life"), "SLUS-21171", "https://talub-game-thai.pages.dev/game.html?game=harvest-moon-a-wonderful-life"),
        Entry("Mana Khemia: Alchemists of Al-Revis", "ตลับเกมภาษาไทย", "", listOf("mana khemia"), "SLUS-21735", "https://talub-game-thai.pages.dev/game.html?game=mana-khemia"),
        Entry("Shadow Hearts: Covenant", "ตลับเกมภาษาไทย", "", listOf("shadow hearts covenant", "shadow hearts ii"), "SLUS-21041", "https://talub-game-thai.pages.dev/game.html?game=shadow-hearts-covenant"),
        Entry("Tales of the Abyss", "ตลับเกมภาษาไทย", "", listOf("tales of the abyss"), "SLUS-21386", "https://talub-game-thai.pages.dev/game.html?game=tales-of-the-abyss-ps2"),
        Entry("Wild Arms: The Vth Vanguard", "ตลับเกมภาษาไทย", "", listOf("wild arms the vth vanguard", "wild arms 5", "wild arms the 5th vanguard"), "SLUS-21615", "https://talub-game-thai.pages.dev/game.html?game=wild-arms-5"),
        Entry("Dragon Quest V: Hand of the Heavenly Bride", "Monster แปล", "Japan", listOf("dragon quest v", "dragon quest 5"), "SLPM-65555"),
        Entry("Dokapon DX: Wataru Sekai wa Oni Darake", "Memory Card TH", "Japan", listOf("dokapon dx"), "SLPM-65615"),
    )

    /** The list in use: the online copy once fetched (or its saved copy), else the bundled one. */
    val list = androidx.compose.runtime.mutableStateOf<List<Entry>>(bundled)
    val all: List<Entry> get() = list.value

    private const val URL = "https://raw.githubusercontent.com/0ome0/nebula-x2-data/main/thai_patches.json"
    private const val PREF_CHECKED = "thaiPatch.checkedAt"
    private const val DAY_MS = 24L * 60 * 60 * 1000

    private fun parse(json: String): List<Entry> {
        val a = org.json.JSONObject(json).getJSONArray("games")
        return List(a.length()) { i ->
            val o = a.getJSONObject(i)
            val m = o.getJSONArray("match")
            val title = o.getString("title")
            // An older saved copy may lack serial/url: fill them from the bundled list.
            val b = bundled.firstOrNull { it.title == title }
            Entry(
                title, o.optString("team"), o.optString("version"), List(m.length()) { m.getString(it) },
                o.optString("serial").ifBlank { b?.serial ?: "" },
                o.optString("url").takeIf { it.startsWith("https://") } ?: b?.url ?: "",
            )
        }.filter { it.title.isNotBlank() && it.match.isNotEmpty() }
    }

    private fun cacheFile(context: android.content.Context) = java.io.File(context.filesDir, "thai_patches.json")

    /**
     * On library open: use the saved online copy at once, and fetch a fresh one at most once a
     * day. Any failure (offline, bad file) leaves the current list alone.
     */
    fun refresh(context: android.content.Context) {
        val app = context.applicationContext
        kotlin.concurrent.thread(isDaemon = true, name = "thai-patches") {
            runCatching { cacheFile(app).takeIf { it.isFile }?.readText()?.let(::parse)?.takeIf { it.isNotEmpty() }?.let { list.value = it } }
            val prefs = com.armsx2.runtime.MainActivityRuntime.prefs
            val last = runCatching { prefs.getLong(PREF_CHECKED, 0L) }.getOrDefault(0L)
            // A new app version always re-fetches, so fields it learned to read show up at once.
            val ver = com.armsx2.BuildConfig.VERSION_CODE
            val lastVer = runCatching { prefs.getInt("thaiPatch.checkedVer", 0) }.getOrDefault(0)
            if (lastVer == ver && System.currentTimeMillis() - last < DAY_MS) return@thread
            runCatching {
                val c = java.net.URL(URL).openConnection() as java.net.HttpURLConnection
                c.connectTimeout = 10_000
                c.readTimeout = 10_000
                val text = try {
                    if (c.responseCode == 200) c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() } else null
                } finally { c.disconnect() }
                val fresh = text?.let(::parse)?.takeIf { it.isNotEmpty() } ?: return@runCatching
                cacheFile(app).writeText(text)
                list.value = fresh
                prefs.edit().putLong(PREF_CHECKED, System.currentTimeMillis()).putInt("thaiPatch.checkedVer", ver).apply()
            }
        }
    }

    private fun norm(s: String) = s.lowercase().replace(Regex("""[^a-z0-9 ]"""), " ").replace(Regex("""\s+"""), " ").trim()

    /** The entry for [game], matching its English and own titles. Longest alias wins, so
     *  "God of War II" is never taken for "God of War". */
    fun find(game: GameInfo): Entry? {
        val names = listOf(game.titleEn, game.title, game.displayTitle(true)).filter { it.isNotBlank() }.map(::norm)
        var best: Entry? = null
        var bestLen = 0
        for (e in all) for (m in e.match) {
            val nm = norm(m)
            val hit = names.any { n -> n == nm || n.startsWith("$nm ") || (nm.length >= 10 && n.contains(nm)) }
            if (hit && nm.length > bestLen) { best = e; bestLen = nm.length }
        }
        return best
    }

    /** Open a team page in the browser; if no app takes it, copy the link and say so. */
    fun openLink(context: android.content.Context, url: String) {
        if (url.isBlank()) return
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
            .addCategory(android.content.Intent.CATEGORY_BROWSABLE)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        val ok = runCatching { context.startActivity(intent); true }.getOrDefault(false) ||
            runCatching { context.startActivity(android.content.Intent.createChooser(intent, null).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); true }.getOrDefault(false)
        if (!ok) {
            val cm = context.getSystemService(android.content.ClipboardManager::class.java)
            cm?.setPrimaryClip(android.content.ClipData.newPlainText("link", url))
            android.widget.Toast.makeText(context, com.armsx2.i18n.I18n.get("thaiPatch.copied"), android.widget.Toast.LENGTH_LONG).show()
        }
    }
}
