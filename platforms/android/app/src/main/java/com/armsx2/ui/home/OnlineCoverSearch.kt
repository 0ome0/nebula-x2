// SPDX-License-Identifier: GPL-3.0+
package com.armsx2.ui.home

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Row
import com.armsx2.ui.settings.controllerFocusable
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.armsx2.CustomCovers
import com.armsx2.GameInfo
import com.armsx2.i18n.I18n
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Nebula X2: find a cover online for a game the serial-keyed cover repo has nothing for. Searches
 * by title (libretro's PS2 thumbnail set first, then a web image search) and shows the hits as a
 * grid; the one picked is saved as the game's custom cover, so it works offline from then on.
 */
object OnlineCoverSearch {
    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Safari/537.36"

    private fun get(url: String, timeout: Int = 12_000): ByteArray? = runCatching {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = timeout
        c.readTimeout = timeout
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", UA)
        c.setRequestProperty("Accept-Language", "en-US,en;q=0.8")
        try {
            if (c.responseCode !in 200..299) null else c.inputStream.use { it.readBytes() }
        } finally { c.disconnect() }
    }.getOrNull()

    /** Title cleaned for searching: no region tags, disc numbers or file noise. */
    fun cleanTitle(game: GameInfo): String =
        game.displayTitle(true).ifBlank { game.title }
            .replace(Regex("""\[[^\]]*]|\([^)]*\)"""), " ")
            .replace('_', ' ')
            .replace(Regex("""\s+"""), " ").trim()

    /** libretro-thumbnails names files after the No-Intro title with these characters swapped. */
    private fun libretroName(t: String) = t.replace(Regex("""[&*/:`<>?\\|"]"""), "_")

    fun search(game: GameInfo): List<String> {
        val title = cleanTitle(game)
        val out = LinkedHashSet<String>()
        // libretro thumbnails: exact-title guesses for the common region suffixes.
        val base = "https://raw.githubusercontent.com/libretro-thumbnails/Sony_-_PlayStation_2/master/Named_Boxarts/"
        val region = when (game.serial?.take(4)?.uppercase()) {
            "SLUS", "SCUS" -> listOf("USA")
            "SLES", "SCES" -> listOf("Europe")
            "SLPS", "SLPM", "SCPS", "SCAJ" -> listOf("Japan")
            else -> listOf("USA", "Europe", "Japan")
        }
        for (r in region) {
            val u = base + URLEncoder.encode(libretroName("$title ($r)"), "UTF-8").replace("+", "%20") + ".png"
            if (headOk(u)) out += u
        }
        // Web image search (no account or key needed).
        val q = URLEncoder.encode("$title PS2 cover", "UTF-8")
        get("https://www.bing.com/images/search?q=$q&form=HDRSC2&first=1")?.toString(Charsets.UTF_8)?.let { html ->
            Regex("""murl&quot;:&quot;(https?://[^&"]+?)&quot;""").findAll(html).forEach { m ->
                val u = m.groupValues[1]
                if (out.size < 24 && Regex("""\.(jpe?g|png|webp)(\?|$)""", RegexOption.IGNORE_CASE).containsMatchIn(u)) out += u
            }
        }
        return out.toList()
    }

    private fun headOk(url: String): Boolean = runCatching {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = "HEAD"
        c.connectTimeout = 8_000
        c.readTimeout = 8_000
        try { c.responseCode == 200 } finally { c.disconnect() }
    }.getOrDefault(false)

    /** Set from the library menu; HomeScreen runs [autoFill] over the library when it flips on. */
    val requestAuto = mutableStateOf(false)
    /** "done/total" while the auto fill runs, null otherwise. */
    val autoProgress = mutableStateOf<String?>(null)

    /**
     * For every game with no cover anywhere (no custom file, nothing in the serial-keyed repo),
     * search by title and take the first picture that downloads as a real image. Returns how many
     * covers were added. A wrong pick can be replaced from the game's menu.
     */
    fun autoFill(context: Context, games: List<GameInfo>): Int {
        val custom = CustomCovers.loadAll(context)
        var added = 0
        games.forEachIndexed { i, game ->
            autoProgress.value = "${i + 1}/${games.size}"
            if (CustomCovers.matchIn(custom, game) != null) return@forEachIndexed
            // Only real discs the game database knows: a web image search on a bare file name found
            // unrelated pictures for files that were not games at all.
            if (game.serial.isNullOrBlank()) return@forEachIndexed
            val repo = runCatching { game.coverUrlAs(false) }.getOrNull()
            if (repo != null && headOk(repo)) return@forEachIndexed
            for (u in search(game).take(5)) {
                if (apply(context, game, u)) { added++; break }
            }
        }
        autoProgress.value = null
        return added
    }

    /** Download [url] and make it [game]'s custom cover. */
    fun apply(context: Context, game: GameInfo, url: String): Boolean {
        val bytes = get(url, 20_000) ?: return false
        if (bytes.size < 2_000) return false
        // Must decode as an image, or a hotlink-protection HTML page would become the cover.
        val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return false
        val tmp = File(context.cacheDir, "online_cover.img")
        tmp.writeBytes(bytes)
        return CustomCovers.set(context, game, android.net.Uri.fromFile(tmp)).also { tmp.delete() }
    }
}

@Composable
fun OnlineCoverDialog(game: GameInfo, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var results by remember { mutableStateOf<List<String>?>(null) }
    var applying by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(game.uri) {
        results = withContext(Dispatchers.IO) { OnlineCoverSearch.search(game) }
    }
    com.armsx2.ui.common.PadModal(key = "online-cover", onDismiss = onDismiss) {
      Surface(
        modifier = Modifier.widthIn(min = 320.dp, max = 640.dp),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface,
      ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(I18n.get("covers.online.title"), style = MaterialTheme.typography.titleLarge)
                Text(OnlineCoverSearch.cleanTitle(game), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (failed) Text(I18n.get("covers.online.failed"), color = MaterialTheme.colorScheme.error)
                val list = results
                when {
                    list == null || applying -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    list.isEmpty() -> Text(I18n.get("covers.online.none"))
                    else -> LazyVerticalGrid(
                        columns = GridCells.Adaptive(110.dp),
                        modifier = Modifier.heightIn(max = 460.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(list.size) { idx ->
                            val url = list[idx]
                            val pick = {
                                applying = true
                                failed = false
                                scope.launch {
                                    val ok = withContext(Dispatchers.IO) { OnlineCoverSearch.apply(context, game, url) }
                                    applying = false
                                    if (ok) onDismiss() else failed = true
                                }
                                Unit
                            }
                            AsyncImage(
                                model = url,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .aspectRatio(0.72f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp))
                                    .controllerFocusable("online-cover.$idx", RoundedCornerShape(10.dp), onConfirm = pick)
                                    .clickable { pick() },
                            )
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.controllerFocusable("online-cover.cancel", onConfirm = onDismiss),
                    ) { Text(I18n.get("translate.cancel")) }
                }
            }
      }
    }
}
