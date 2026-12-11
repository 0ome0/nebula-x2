// SPDX-License-Identifier: GPL-3.0+
package com.armsx2.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AssistChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.armsx2.ScreenTranslator
import com.armsx2.i18n.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * MatePad fork: settings for the Japanese → Thai screen translator (App tab). An OpenAI-compatible
 * endpoint: base URL, API key and model. "Load models" lists the endpoint's /models so the model can
 * be picked instead of typed.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TranslatorSection() {
    RegularUiOnly {
        CollapsibleSection(str("translate.section")) {
            TranslatorBody()
        }
    }
}

private const val str_loading = "…"

/** Download / pick / delete the on-device Qwen-VL models. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LocalModelControls() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val downloading = com.armsx2.translate.LocalModel.downloading.value
    val progress = com.armsx2.translate.LocalModel.progress.value
    val error = com.armsx2.translate.LocalModel.error.value
    // Re-read the files whenever a download finishes or a model is deleted.
    val refresh = remember { mutableStateOf(0) }
    val selected = remember(downloading, refresh.value) { mutableStateOf(com.armsx2.translate.LocalModel.current(ctx)) }
    HelpText(str("translate.local.help"))
    if (!com.armsx2.translate.LocalVlm.available()) {
        Text(str("translate.local.unavailable"), color = Color(0xFFFF8888))
        return
    }
    com.armsx2.translate.LocalModel.entries.forEach { m ->
        val have = remember(downloading, refresh.value) { m.isDownloaded(ctx) }
        val sizeText = str("translate.local.size").replace("{mb}", m.approxMb.toString())
        Text((if (have && selected.value == m) "✓ " else "") + m.label + " · " + sizeText, color = Color.White)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                downloading == m -> {
                    Text(str("translate.local.downloading").replace("{pct}", (progress * 100).toInt().toString()), color = Color(0xFFBBBBCC))
                    AssistChip(onClick = { com.armsx2.translate.LocalModel.cancelDownload() }, label = { Text(str("translate.cancel")) })
                }
                have -> {
                    if (selected.value != m) AssistChip(onClick = { com.armsx2.translate.LocalModel.select(m); selected.value = m }, label = { Text(str("translate.local.use")) })
                    AssistChip(onClick = { m.delete(ctx); refresh.value++ }, label = { Text(str("translate.local.delete")) })
                }
                else -> AssistChip(
                    enabled = downloading == null,
                    onClick = { com.armsx2.translate.LocalModel.download(ctx, m) },
                    label = { Text(str("translate.local.download")) },
                )
            }
        }
        if (downloading == m) androidx.compose.material3.LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
    }
    if (error.isNotEmpty()) Text(str("translate.local.failed").replace("{error}", error), color = Color(0xFFFF8888))
}

@Composable
private fun Field(label: String, value: String, secret: Boolean = false, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        label = { Text(label) },
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Color.White,
            unfocusedTextColor = Color.White,
            focusedLabelColor = Color(0xFFBBBBCC),
            unfocusedLabelColor = Color(0xFF888899),
            unfocusedBorderColor = Color(0xFF444455),
        ),
        modifier = Modifier.fillMaxWidth(),
    )
}

/** The translator settings themselves, shared by App settings and the library's AI button. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TranslatorBody() {
    ToggleRow(
        label = str("translate.float"),
        value = ScreenTranslator.floatButton.value,
        description = str("translate.float.desc"),
        onChange = { ScreenTranslator.setFloatButton(it) },
    )
        HelpText(str("translate.help"))
        val url = remember { mutableStateOf(ScreenTranslator.baseUrl) }
        val key = remember { mutableStateOf(ScreenTranslator.apiKey) }
        val model = remember { mutableStateOf(ScreenTranslator.model) }
        val models = remember { mutableStateOf<List<String>>(emptyList()) }
        val status = remember { mutableStateOf("") }
        val scope = rememberCoroutineScope()

        val engine = remember { mutableStateOf(ScreenTranslator.engine) }
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(ScreenTranslator.ENGINE_LOCAL to str("translate.engine.local"), ScreenTranslator.ENGINE_CLOUD to str("translate.engine.cloud")).forEach { (id, label) ->
                    AssistChip(
                        onClick = { engine.value = id; ScreenTranslator.engine = id },
                        label = { Text(if (engine.value == id) "✓ $label" else label) },
                    )
                }
            }
            if (engine.value == ScreenTranslator.ENGINE_LOCAL) {
                LocalModelControls()
                return@Column
            }
            Field(str("translate.url"), url.value) { url.value = it; ScreenTranslator.baseUrl = it }
            Field(str("translate.key"), key.value, secret = true) { key.value = it; ScreenTranslator.apiKey = it }
            Field(str("translate.model"), model.value) { model.value = it; ScreenTranslator.model = it }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(
                    onClick = {
                        status.value = str_loading
                        scope.launch {
                            val result = withContext(Dispatchers.IO) { runCatching { ScreenTranslator.fetchModels() } }
                            result.onSuccess { models.value = it; status.value = "" }
                                .onFailure { status.value = it.message ?: "error" }
                        }
                    },
                    label = { Text(str("translate.loadModels")) },
                )
                val ctx = androidx.compose.ui.platform.LocalContext.current
                val cacheSize = remember { mutableStateOf(com.armsx2.TranslationCache.size(ctx)) }
                AssistChip(
                    onClick = { com.armsx2.TranslationCache.clear(ctx); cacheSize.value = 0 },
                    label = { Text(str("translate.clearCache").replace("{n}", cacheSize.value.toString())) },
                )
                models.value.forEach { id ->
                    AssistChip(
                        onClick = { model.value = id; ScreenTranslator.model = id },
                        label = { Text(if (id == model.value) "✓ $id" else id) },
                    )
                }
            }
            if (status.value.isNotEmpty()) Text(status.value, color = Color(0xFFBBBBCC))
        }
    }
