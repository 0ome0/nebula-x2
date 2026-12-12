// SPDX-License-Identifier: GPL-3.0+
package com.armsx2.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AssistChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.armsx2.chd.ChdConverter
import com.armsx2.i18n.str

/**
 * MatePad fork: "Convert ISO to CHD" (App tab). Pick an ISO, pick where the CHD goes (the same
 * folder by default name), watch progress, then optionally delete the ISO.
 */
@Composable
fun ChdConvertSection() {
    RegularUiOnly {
        CollapsibleSection(str("chd.section")) {
            HelpText(str("chd.help"))
            val context = LocalContext.current
            val source = remember { mutableStateOf<Uri?>(null) }
            val confirmDelete = remember { mutableStateOf(false) }

            val createTarget = rememberLauncherForActivityResult(
                ActivityResultContracts.CreateDocument("application/octet-stream"),
            ) { target ->
                val src = source.value
                if (target != null && src != null) ChdConverter.start(context, src, target)
            }
            val pickIso = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri != null) {
                    source.value = uri
                    val name = ChdConverter.displayName(context, uri).substringBeforeLast('.') + ".chd"
                    createTarget.launch(name)
                }
            }

            // Nebula X2: check a CHD (one copied from another tablet, say) the way the emulator reads it.
            val checkResult = remember { mutableStateOf<String?>(null) }
            val pickChd = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri != null) {
                    checkResult.value = com.armsx2.i18n.I18n.get("chd.verifying")
                    kotlin.concurrent.thread(name = "chd-check") {
                        checkResult.value = runCatching {
                            context.contentResolver.openFileDescriptor(uri, "r")!!.use { pfd ->
                                java.io.FileInputStream(pfd.fileDescriptor).channel.use { ch ->
                                    val r = com.armsx2.chd.ChdCheck.full(ch)
                                    val verdict = if (r == com.armsx2.chd.ChdCheck.Result.Ok) com.armsx2.i18n.I18n.get("chd.check.ok")
                                        else com.armsx2.i18n.I18n.get("chd.check.bad") + " (" + r + ")"
                                    verdict + "\n" + com.armsx2.i18n.I18n.get("chd.check.id") + " " + com.armsx2.chd.ChdCheck.fingerprint(ch)
                                }
                            }
                        }.getOrElse { "✗ " + (it.message ?: it.javaClass.simpleName) }
                    }
                }
            }

            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (ChdConverter.state.value != ChdConverter.State.RUNNING) {
                    AssistChip(onClick = { pickChd.launch(arrayOf("*/*")) }, label = { Text(str("chd.check")) })
                    checkResult.value?.let { Text(it, color = Color.White) }
                }
                val st = ChdConverter.state.value
                if (st == ChdConverter.State.RUNNING) {
                    Text(str("chd.running"), color = Color.White)
                    LinearProgressIndicator(progress = { ChdConverter.progress.floatValue }, modifier = Modifier.fillMaxWidth())
                    Text("%.0f%%".format(ChdConverter.progress.floatValue * 100), color = Color(0xFFBBBBCC))
                    AssistChip(onClick = { ChdConverter.cancel() }, label = { Text(str("chd.cancel")) })
                } else {
                    AssistChip(
                        onClick = { pickIso.launch(arrayOf("application/octet-stream", "application/x-iso9660-image", "*/*")) },
                        label = { Text(str("chd.pick")) },
                    )
                    when (st) {
                        ChdConverter.State.DONE -> {
                            Text(str("chd.done").replace("{info}", ChdConverter.message.value), color = Color(0xFF8BE28B))
                            if (ChdConverter.lastSource.value != null) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (!confirmDelete.value) {
                                        AssistChip(onClick = { confirmDelete.value = true }, label = { Text(str("chd.deleteIso")) })
                                    } else {
                                        Text(str("chd.deleteIso.confirm"), color = Color.White)
                                        AssistChip(
                                            onClick = { ChdConverter.deleteSource(context); confirmDelete.value = false },
                                            label = { Text(str("chd.deleteIso.yes")) },
                                        )
                                        AssistChip(onClick = { confirmDelete.value = false }, label = { Text(str("chd.deleteIso.no")) })
                                    }
                                }
                            }
                        }
                        ChdConverter.State.FAILED ->
                            Text(str("chd.failed").replace("{error}", ChdConverter.message.value), color = Color(0xFFFF8080))
                        ChdConverter.State.CANCELLED -> Text(str("chd.cancelled"), color = Color(0xFFBBBBCC))
                        else -> {}
                    }
                }
            }
        }
    }
}
