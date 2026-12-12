package com.armsx2.remoteplay

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.armsx2.i18n.I18n
import com.armsx2.i18n.str
import com.armsx2.ui.common.QrCodes
import com.armsx2.ui.common.QrImage
import com.armsx2.ui.settings.controllerFocusable
import com.armsx2.ui.common.rememberQrScanner

/**
 * Nebula X2 "Play together": one place for multiplayer, in plain words. Two choices only:
 *  - Invite a friend (this tablet has the game): pick a game, it opens a room by itself and shows a QR.
 *  - Join a friend: scan their QR. No game file is needed on the joining side.
 * Remote play works with every game, so it is the default; the game's own LAN mode stays in Network
 * settings for the few games that have one.
 */
object PlayTogether {
    val sheet = mutableStateOf(false)
    /** Open a room as soon as the next game is running. */
    val hostNext = mutableStateOf(false)
    /** Hosting was started from Play together: the friend who scans the QR is let in without asking. */
    @Volatile var autoAccept = false
    /** The host card on top of the game, folded away by the player. */
    val cardHidden = mutableStateOf(false)

    /** Act on any Nebula X2 QR: a Wi-Fi room, an online code, or a plain code typed into one. */
    fun handleScan(context: Context, text: String): Boolean {
        val t = text.trim()
        QrCodes.parseWifi(t)?.let { addr ->
            val (host, port) = remotePlayAddress(addr) ?: return false
            RemotePlayViewerActivity.start(context, host, port ?: RemotePlayProtocol.PORT, host)
            return true
        }
        if (QrCodes.parseLan(t) != null) {
            Toast.makeText(context, I18n.get("together.lanQr"), Toast.LENGTH_LONG).show()
            return false
        }
        val code = RemotePlayLobby.normalize(QrCodes.remotePlayCode(t)) ?: run {
            Toast.makeText(context, I18n.get("together.badQr"), Toast.LENGTH_LONG).show()
            return false
        }
        RemotePlayViewerActivity.startWithLobby(context, code)
        return true
    }
}

@Composable
private fun BigChoice(glyph: String, title: String, body: String, id: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().controllerFocusable(id, RoundedCornerShape(20.dp), onConfirm = onClick),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
    ) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(glyph, fontSize = 34.sp)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** The library's "Play together" sheet. */
@Composable
fun PlayTogetherSheet() {
    // The scanner's result comes back after the sheet has closed, so its launcher must outlive the
    // sheet: registered here, before the early return (inside it, the scan result went nowhere).
    val context = LocalContext.current
    val localNetwork = rememberLocalNetworkAccess()
    val scan = rememberQrScanner { text -> localNetwork { PlayTogether.handleScan(context, text) } }
    if (!PlayTogether.sheet.value) return
    val close = { PlayTogether.sheet.value = false }
    com.armsx2.ui.common.PadModal(key = "play-together", onDismiss = close, initialFocusId = "together.host") {
        Surface(
            modifier = Modifier.widthIn(min = 320.dp, max = 620.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(Modifier.padding(22.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(str("together.title"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(str("together.intro"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                BigChoice("🎮", str("together.host"), str("together.host.body"), "together.host") {
                    PlayTogether.hostNext.value = true
                    PlayTogether.cardHidden.value = false
                    close()
                    Toast.makeText(context, I18n.get("together.pickGame"), Toast.LENGTH_LONG).show()
                }
                BigChoice("📷", str("together.join"), str("together.join.body"), "together.join") {
                    close()
                    scan()
                }
                Text(str("together.tips"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val more = { close(); com.armsx2.navigation.UiNavigator.navigate(com.armsx2.navigation.AppRoute.RemotePlay) }
                    TextButton(onClick = more, modifier = Modifier.controllerFocusable("together.more", onConfirm = more)) {
                        Text(str("together.noCamera"))
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = close, modifier = Modifier.controllerFocusable("together.close", onConfirm = close)) {
                        Text(str("translate.continue"))
                    }
                }
            }
        }
    }
}

/** On top of the running game: opens the room when asked from the library, then shows its QR. */
@Composable
fun PlayTogetherHostCard() {
    val context = LocalContext.current
    val localNetwork = rememberLocalNetworkAccess()
    val status by RemotePlayHost.status
    LaunchedEffect(PlayTogether.hostNext.value) {
        if (!PlayTogether.hostNext.value) return@LaunchedEffect
        // Wait until the core reports the game as running (it can take a few seconds after boot):
        // hosting before that fails with "no game".
        var tries = 0
        while (RemotePlayCore.runningGame().isNullOrBlank() && tries++ < 30) kotlinx.coroutines.delay(1000)
        kotlinx.coroutines.delay(1000)
        PlayTogether.hostNext.value = false
        PlayTogether.autoAccept = true
        localNetwork { allowed ->
            if (allowed) RemotePlayHost.startWifi(context) else RemotePlayHost.refuseLocalNetwork()
        }
    }
    val s = status
    LaunchedEffect(s) { if (s is RemotePlayHost.Status.Off) PlayTogether.autoAccept = false }
    // Not on Wi-Fi (no address to show): go online by itself, the player never picks a "mode".
    LaunchedEffect(s) {
        if (s is RemotePlayHost.Status.Waiting && s.address == null) RemotePlayHost.createInvite(context)
    }
    if (s is RemotePlayHost.Status.Off || s is RemotePlayHost.Status.Playing) return
    if (PlayTogether.cardHidden.value) {
        // Folded: a small chip brings it back.
        Box(Modifier.fillMaxSize()) {
            Surface(
                onClick = { PlayTogether.cardHidden.value = false },
                modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
                shape = RoundedCornerShape(50),
                color = Color.Black.copy(alpha = 0.55f),
            ) { Text("🎮 QR", color = Color.White, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) }
        }
        return
    }
    Box(Modifier.fillMaxSize()) {
        Surface(
            modifier = Modifier.align(Alignment.TopEnd).padding(12.dp).widthIn(max = 300.dp),
            shape = RoundedCornerShape(20.dp),
            color = Color(0xEE15123A),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                when (s) {
                    is RemotePlayHost.Status.Waiting -> {
                        Text(str("together.card.title"), color = Color.White, fontWeight = FontWeight.Bold)
                        val addr = s.address
                        if (addr != null) {
                            QrImage(QrCodes.wifi(addr), size = 190.dp)
                            Text(str("together.card.scan"), color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodySmall)
                        } else {
                            Text(str("together.card.noWifi"), color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodySmall)
                        }
                        OutlinedButton(onClick = { localNetwork { RemotePlayHost.createInvite(context) } }) {
                            Text(str("together.card.online"), color = Color.White)
                        }
                    }
                    is RemotePlayHost.Status.Inviting -> {
                        val code = s.lobbyCode
                        if (code != null) {
                            Text(str("together.card.onlineTitle"), color = Color.White, fontWeight = FontWeight.Bold)
                            QrImage(QrCodes.remotePlay(code), size = 190.dp)
                            Text(RemotePlayLobby.display(code), color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        } else {
                            Text(str("remoteplay.invite.preparing"), color = Color.White)
                        }
                    }
                    is RemotePlayHost.Status.Asking -> {
                        Text(str("together.card.asking").format(s.viewer), color = Color.White, fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { RemotePlayHost.accept() }) { Text(str("together.card.accept")) }
                            OutlinedButton(onClick = { RemotePlayHost.decline() }) { Text(str("together.card.decline"), color = Color.White) }
                        }
                    }
                    is RemotePlayHost.Status.Connecting ->
                        Text(str("remoteplay.host.connecting").format(s.viewer), color = Color.White)
                    is RemotePlayHost.Status.Failed ->
                        Text(s.message, color = Color(0xFFFF9A9A))
                    else -> {}
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { PlayTogether.cardHidden.value = true }) { Text(str("together.card.hide"), color = Color.White.copy(alpha = 0.8f)) }
                    TextButton(onClick = { RemotePlayHost.stop() }) { Text(str("together.card.stop"), color = Color(0xFFFF9A9A)) }
                }
            }
        }
    }
}
