package com.armsx2.ui.common

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.armsx2.i18n.I18n

/**
 * Nebula X2: invites as QR codes, so the other tablet scans instead of typing.
 *   NX2:RP:<lobby code>                 Remote play, online lobby
 *   NX2:LAN:<address>:<port>:<room>     Local link, the host's details
 * Scanning uses ZXing's own camera screen: no Google Play services needed.
 */
object QrCodes {
    fun remotePlay(code: String) = "NX2:RP:$code"
    /** Remote play on the same Wi-Fi: the host's address ("192.168.1.20" or with ":port"). */
    fun wifi(address: String) = "NX2:RPW:$address"
    fun parseWifi(text: String): String? = text.trim().takeIf { it.startsWith("NX2:RPW:") }?.removePrefix("NX2:RPW:")
    fun lan(address: String, port: Int, room: String) = "NX2:LAN:$address:$port:$room"

    /** The lobby code in a scanned Remote play QR, or the text as it is (a plain code works too). */
    fun remotePlayCode(text: String): String = text.trim().removePrefix("NX2:RP:")

    data class Lan(val address: String, val port: Int, val room: String)

    fun parseLan(text: String): Lan? {
        val p = text.trim().removePrefix("NX2:LAN:").takeIf { it != text.trim() }?.split(':') ?: return null
        if (p.size != 3) return null
        return Lan(p[0], p[1].toIntOrNull() ?: return null, p[2])
    }

    fun bitmap(text: String, px: Int = 512): ImageBitmap {
        val m = com.google.zxing.qrcode.QRCodeWriter().encode(
            text, com.google.zxing.BarcodeFormat.QR_CODE, px, px,
            mapOf(com.google.zxing.EncodeHintType.MARGIN to 1),
        )
        val pixels = IntArray(m.width * m.height) { i -> if (m.get(i % m.width, i / m.width)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        return android.graphics.Bitmap.createBitmap(pixels, m.width, m.height, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
    }
}

@Composable
fun QrImage(text: String, size: Dp = 200.dp, modifier: Modifier = Modifier) {
    val bmp = remember(text) { runCatching { QrCodes.bitmap(text) }.getOrNull() } ?: return
    Image(
        bmp,
        contentDescription = "QR",
        filterQuality = FilterQuality.None,
        modifier = modifier.size(size).clip(RoundedCornerShape(12.dp)).background(Color.White).padding(6.dp),
    )
}

/** Opens the camera scanner; [onResult] gets the QR's text. */
@Composable
fun rememberQrScanner(onResult: (String) -> Unit): () -> Unit {
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(com.journeyapps.barcodescanner.ScanContract()) { r ->
        r.contents?.takeIf { it.isNotBlank() }?.let(onResult)
    }
    return {
        launcher.launch(
            com.journeyapps.barcodescanner.ScanOptions()
                .setDesiredBarcodeFormats(com.journeyapps.barcodescanner.ScanOptions.QR_CODE)
                .setPrompt(I18n.get("qr.prompt"))
                .setBeepEnabled(false)
                .setOrientationLocked(false),
        )
    }
}
