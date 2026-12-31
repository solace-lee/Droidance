// SPDX-FileCopyrightText: 2026 YBBLab
// SPDX-License-Identifier: Apache-2.0

package com.droidance.voice

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.droidance.MainActivity
import com.droidance.R
import com.droidance.agent.ConversationTaskController
import com.droidance.core.agent.MessageSource
import com.droidance.core.agent.TurnRequest
import com.droidance.core.agent.device.ExecutionSpace
import com.droidance.core.model.llm.ModelStreamPlan
import com.droidance.settings.ProviderConfigManager
import dagger.hilt.android.AndroidEntryPoint
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.UUID
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@AndroidEntryPoint
class SharedIntakeActivity : ComponentActivity() {
    @Inject lateinit var conversationTasks: ConversationTaskController
    @Inject lateinit var providerConfigManager: ProviderConfigManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val incoming = intent
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                SharedIntakeScreen(
                    incoming = incoming,
                    load = ::prepareAttachments,
                    submit = ::submit
                )
            }
        }
    }

    private suspend fun prepareAttachments(source: Intent): PreparedShare =
        withContext(Dispatchers.IO) {
            val uris = mutableListOf<Uri>()
            val plainText = source.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim()
            if (source.action == Intent.ACTION_SEND_MULTIPLE) {
                uris += if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    source.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
                } else {
                    @Suppress("DEPRECATION")
                    source.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
                }
            } else if (source.action == Intent.ACTION_SEND) {
                val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    source.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    source.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                }
                if (uri != null) uris += uri
            }

            val attachments = mutableListOf<PreparedAttachment>()
            val images = mutableListOf<String>()
            val textSections = mutableListOf<String>()
            var budget = MAX_INLINE_CHARS
            fun addText(name: String, mime: String, raw: String) {
                if (budget <= 0) return
                val header = "--- FILE: $name${if (mime.isBlank()) "" else " ($mime)"} ---\n"
                val content = raw.take(budget)
                val suffix = if (content.length < raw.length) "\n[truncated]" else ""
                textSections += header + content + suffix
                budget -= (header + content + suffix).length
                attachments += PreparedAttachment(name, mime, kind = "text", detail = "${raw.length} chars${if (suffix.isNotEmpty()) ", truncated" else ""}")
            }

            if (!plainText.isNullOrBlank()) {
                addText("shared_text.txt", "text/plain", plainText)
            }
            uris.take(MAX_FILES).forEach { uri ->
                val name = displayName(uri) ?: "shared-${attachments.size + 1}"
                val rawMime = contentResolver.getType(uri).orEmpty()
                val mime = if (rawMime.isBlank() || rawMime == "application/octet-stream") {
                    when {
                        name.endsWith(".json", true) -> "application/json"
                        name.endsWith(".pdf", true) -> "application/pdf"
                        name.endsWith(".png", true) -> "image/png"
                        name.endsWith(".jpg", true) || name.endsWith(".jpeg", true) -> "image/jpeg"
                        name.endsWith(".csv", true) -> "text/csv"
                        name.endsWith(".txt", true) || name.endsWith(".md", true) -> "text/plain"
                        else -> rawMime.ifBlank { "application/octet-stream" }
                    }
                } else rawMime
                try {
                    when {
                        mime.startsWith("image/") -> {
                            if (images.size >= MAX_IMAGES) {
                                attachments += PreparedAttachment(name, mime, "skipped", "image limit reached")
                            } else {
                                val encoded = encodeImage(uri)
                                if (encoded == null) {
                                    attachments += PreparedAttachment(name, mime, "error", getString(R.string.shared_intake_unreadable))
                                } else {
                                    images += encoded
                                    attachments += PreparedAttachment(name, mime, "image", getString(R.string.shared_intake_image_ready))
                                }
                            }
                        }
                        mime == "application/pdf" || name.endsWith(".pdf", true) -> {
                            val pages = renderPdf(uri)
                            if (pages.isEmpty()) {
                                attachments += PreparedAttachment(name, "application/pdf", "error", getString(R.string.shared_intake_unreadable))
                            } else {
                                for (page in pages) {
                                    if (images.size < MAX_IMAGES) images += page
                                }
                                textSections += "--- FILE: $name (application/pdf) ---\n${pages.size} page(s) rendered as images."
                                attachments += PreparedAttachment(name, "application/pdf", "pdf", "${pages.size} page(s)")
                            }
                        }
                        mime.startsWith("text/") || mime == "application/json" ||
                            mime == "application/x-ndjson" -> {
                            val stream = contentResolver.openInputStream(uri)
                            val text = stream?.use { readLimitedText(it) }.orEmpty()
                            if (text.isBlank()) {
                                attachments += PreparedAttachment(name, mime, "error", getString(R.string.shared_intake_unreadable))
                            } else addText(name, mime, text)
                        }
                        else -> attachments += PreparedAttachment(
                            name, mime, "unsupported", getString(R.string.shared_intake_unsupported)
                        )
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    attachments += PreparedAttachment(name, mime, "error", getString(R.string.shared_intake_unreadable))
                }
            }
            PreparedShare(
                attachments = attachments.ifEmpty {
                    listOf(PreparedAttachment("shared", "", "error", getString(R.string.shared_intake_empty)))
                },
                images = images,
                text = textSections.joinToString("\n\n")
            )
        }

    private fun submit(instruction: String, prepared: PreparedShare): String? {
        return try {
            val provider = providerConfigManager.getDefaultConfig()
                ?: return getString(R.string.shared_intake_no_provider)
            val model = providerConfigManager.getCurrentModel(provider)
            val modelPlan = ModelStreamPlan.fromProvider(provider.copy(models = provider.models.toList()), model,
                imageIncluded = prepared.images.isNotEmpty())
            val intro = instruction.trim().ifBlank { getString(R.string.shared_intake_default_instruction) }
            val fileSummary = prepared.attachments.joinToString("\n") { "- ${it.name} (${it.mime.ifBlank { "file" }}): ${it.detail}" }
            val rawText = buildString {
                appendLine(intro)
                appendLine()
                appendLine("Shared files:")
                appendLine(fileSummary)
                if (prepared.text.isNotBlank()) {
                    appendLine()
                    append(prepared.text)
                }
            }
            val conversationId = UUID.randomUUID().toString()
            val request = TurnRequest.create(
                source = MessageSource.DIRECT,
                rawText = rawText,
                images = prepared.images,
                conversationId = conversationId,
                modelPlan = modelPlan,
                executionSpace = ExecutionSpace.VIRTUAL_SPACE
            )
            conversationTasks.submit(
                conversationId = conversationId,
                request = request,
                onStream = {},
                onCompleted = {},
                onFailure = {},
                onFinished = {}
            )
            startActivity(MainActivity.conversationIntent(this, conversationId))
            finish()
            null
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            getString(
                R.string.shared_intake_submit_failed,
                error.message?.take(160)?.takeIf(String::isNotBlank) ?: error.javaClass.simpleName
            )
        }
    }

    private fun displayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()?.takeIf(String::isNotBlank) ?: uri.lastPathSegment?.substringAfterLast('/')

    private fun readLimitedText(input: InputStream): String {
        val bytes = ByteArray(MAX_TEXT_BYTES)
        var total = 0
        while (total < bytes.size) {
            val read = input.read(bytes, total, bytes.size - total)
            if (read < 0) break
            total += read
        }
        return String(bytes, 0, total, Charsets.UTF_8)
    }

    private fun encodeImage(uri: Uri): String? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth / sample, bounds.outHeight / sample) > MAX_IMAGE_SIDE) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        } ?: return null
        return bitmap.useEncoded()
    }

    private fun renderPdf(uri: Uri): List<String> {
        val descriptor = contentResolver.openFileDescriptor(uri, "r") ?: return emptyList()
        return descriptor.use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                val pages = mutableListOf<String>()
                val count = minOf(renderer.pageCount, MAX_PDF_PAGES)
                for (index in 0 until count) {
                    renderer.openPage(index).use { page ->
                        val width = page.width.coerceAtMost(1600).coerceAtLeast(1)
                        val height = (page.height.toLong() * width / page.width.coerceAtLeast(1))
                            .toInt().coerceAtLeast(1)
                        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        android.graphics.Canvas(bitmap).drawColor(AndroidColor.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        pages += bitmap.useEncoded()
                    }
                }
                pages
            }
        }
    }

    private fun Bitmap.useEncoded(): String {
        return try {
            val out = ByteArrayOutputStream()
            compress(Bitmap.CompressFormat.JPEG, 86, out)
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        } finally {
            recycle()
        }
    }

    companion object {
        private const val MAX_FILES = 6
        private const val MAX_IMAGES = 8
        private const val MAX_PDF_PAGES = 4
        private const val MAX_IMAGE_SIDE = 2048
        private const val MAX_TEXT_BYTES = 256 * 1024
        private const val MAX_INLINE_CHARS = 60_000
    }
}

data class PreparedAttachment(
    val name: String,
    val mime: String,
    val kind: String,
    val detail: String
)

data class PreparedShare(
    val attachments: List<PreparedAttachment>,
    val images: List<String>,
    val text: String
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SharedIntakeScreen(
    incoming: Intent,
    load: suspend (Intent) -> PreparedShare,
    submit: (String, PreparedShare) -> String?
) {
    var loading by remember { mutableStateOf(true) }
    var prepared by remember { mutableStateOf<PreparedShare?>(null) }
    var instruction by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var submitting by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.LaunchedEffect(Unit) {
        prepared = runCatching { load(incoming) }
            .onFailure { error = it.message ?: context.getString(R.string.shared_intake_unreadable) }
            .getOrNull()
        loading = false
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(R.string.shared_intake_title), fontWeight = FontWeight.SemiBold)
                },
                actions = {
                    TextButton(onClick = {
                        (context as? ComponentActivity)?.finish()
                    }) { Text(stringResource(R.string.common_cancel)) }
                }
            )
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (loading) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.shared_intake_reading))
                }
            } else {
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(prepared?.attachments.orEmpty()) { attachment ->
                        Surface(color = Color(0xFF1C1D21), shape = RoundedCornerShape(10.dp)) {
                            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(attachment.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(
                                    listOf(attachment.mime, attachment.detail).filter(String::isNotBlank).joinToString(" · "),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (attachment.kind == "error" || attachment.kind == "unsupported")
                                        MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = instruction,
                    onValueChange = { instruction = it.take(4_000) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.shared_intake_instruction)) },
                    placeholder = { Text(stringResource(R.string.shared_intake_default_instruction)) },
                    minLines = 2,
                    maxLines = 4,
                    shape = RoundedCornerShape(10.dp)
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                val readyAttachments = prepared?.attachments.orEmpty()
                Button(
                    onClick = {
                        val value = prepared ?: return@Button
                        submitting = true
                        error = submit(instruction, value)
                        if (error != null) submitting = false
                    },
                    enabled = !submitting && readyAttachments.isNotEmpty() && readyAttachments.none {
                        it.kind == "error" || it.kind == "unsupported"
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.shared_intake_send))
                }
            }
        }
    }
}
