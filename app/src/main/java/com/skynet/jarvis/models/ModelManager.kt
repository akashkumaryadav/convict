/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.models

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import com.skynet.jarvis.brain.LlmBrain
import com.skynet.jarvis.core.Prefs
import com.skynet.jarvis.net.Net
import com.skynet.jarvis.voice.JarvisService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.zip.ZipInputStream

enum class ModelKind { WAKE, LLM }

data class ModelOption(
    val id: String,
    val kind: ModelKind,
    val label: String,
    val url: String,
    val approxBytes: Long,
    val gated: Boolean,       // needs Hugging Face login + license acceptance
    val pageUrl: String? = null,
) {
    /** Consent key: the download only runs while you've allowed exactly this purpose. */
    val purpose get() = "download: $label"
}

object ModelCatalog {
    private const val GB = 1_000_000_000L

    val wake = ModelOption(
        "vosk-en-in", ModelKind.WAKE, "Wake word · Vosk small Indian English",
        "https://alphacephei.com/vosk/models/vosk-model-small-en-in-0.4.zip", 36_000_000, gated = false,
    )

    /** Model URLs change over time — if one 404s, paste a newer .task URL into "custom URL". */
    val llms = listOf(
        ModelOption(
            "gemma3n-e4b", ModelKind.LLM, "Gemma 3n E4B int4 · best Hindi/Hinglish",
            "https://huggingface.co/google/gemma-3n-E4B-it-litert-preview/resolve/main/gemma-3n-E4B-it-int4.task",
            (4.4 * GB).toLong(), gated = true, pageUrl = "https://huggingface.co/google/gemma-3n-E4B-it-litert-preview",
        ),
        ModelOption(
            "gemma3n-e2b", ModelKind.LLM, "Gemma 3n E2B int4 · faster",
            "https://huggingface.co/google/gemma-3n-E2B-it-litert-preview/resolve/main/gemma-3n-E2B-it-int4.task",
            (3.1 * GB).toLong(), gated = true, pageUrl = "https://huggingface.co/google/gemma-3n-E2B-it-litert-preview",
        ),
        ModelOption(
            "gemma3-1b", ModelKind.LLM, "Gemma 3 1B int4 · smallest, weakest",
            "https://huggingface.co/litert-community/Gemma3-1B-IT/resolve/main/gemma3-1b-it-int4.task",
            (0.6 * GB).toLong(), gated = true, pageUrl = "https://huggingface.co/litert-community/Gemma3-1B-IT",
        ),
    )

    fun byId(id: String) = (llms + wake).firstOrNull { it.id == id }

    fun custom(url: String) = ModelOption(
        "custom", ModelKind.LLM, "Custom model", url.trim(), 0, gated = url.contains("huggingface.co"),
    )
}

sealed interface ModelState {
    data object Missing : ModelState
    data class Installed(val bytes: Long, val name: String) : ModelState
    data class Downloading(val label: String, val done: Long, val total: Long) : ModelState
    data class Installing(val label: String) : ModelState
    data class Failed(val message: String) : ModelState
}

/** Downloads / imports / installs the on-device models. The hand model is bundled in the APK. */
class ModelManager(
    private val ctx: Context,
    private val net: Net,
    private val prefs: Prefs,
    private val llm: LlmBrain,
) {
    private val dir: File get() = ctx.getExternalFilesDir("models")!!.also { it.mkdirs() }
    private val llmFile get() = File(dir, "llm.task")
    private val voskDir get() = File(dir, "vosk")

    private val _state = MutableStateFlow(mapOf(ModelKind.WAKE to current(ModelKind.WAKE), ModelKind.LLM to current(ModelKind.LLM)))
    val state: StateFlow<Map<ModelKind, ModelState>> = _state.asStateFlow()

    private fun set(kind: ModelKind, s: ModelState) = _state.update { it + (kind to s) }

    private fun current(kind: ModelKind): ModelState = when (kind) {
        ModelKind.LLM -> if (llmFile.exists()) ModelState.Installed(llmFile.length(), prefs.llmName.ifBlank { "llm.task" }) else ModelState.Missing
        ModelKind.WAKE -> if (File(voskDir, "am").exists() || File(voskDir, "conf").exists())
            ModelState.Installed(voskDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }, "Vosk en-IN") else ModelState.Missing
    }

    fun refresh() {
        ModelKind.entries.forEach { k ->
            val s = _state.value[k]
            if (s !is ModelState.Downloading && s !is ModelState.Installing) set(k, current(k))
        }
    }

    /** Runs inside [ModelDownloadService] so it survives leaving the app. */
    suspend fun download(opt: ModelOption) {
        try {
            if (opt.gated && prefs.hfToken.isBlank()) {
                throw IOException("This model needs a Hugging Face token. Accept the license on the model page, create a Read token, and paste it above.")
            }
            val part = File(dir, "${opt.id}.part")
            val free = StatFs(dir.path).availableBytes
            val needed = (opt.approxBytes - (if (part.exists()) part.length() else 0L)) * 11 / 10
            if (opt.approxBytes > 0 && free < needed) {
                throw IOException("Not enough space: need ~${needed / 1_000_000} MB, have ${free / 1_000_000} MB free.")
            }
            set(opt.kind, ModelState.Downloading(opt.label, part.takeIf { it.exists() }?.length() ?: 0, opt.approxBytes))
            net.download(opt.url, part, opt.purpose, prefs.hfToken.ifBlank { null }) { done, total ->
                set(opt.kind, ModelState.Downloading(opt.label, done, if (total > 0) total else opt.approxBytes))
            }
            install(opt.kind, part, opt.label)
        } catch (e: kotlinx.coroutines.CancellationException) {
            set(opt.kind, current(opt.kind)) // partial file is kept; downloading again resumes
            throw e
        } catch (e: Exception) {
            set(opt.kind, ModelState.Failed(e.message ?: e.javaClass.simpleName))
        }
    }

    /** Import a file you downloaded in the browser: .task/.bin → LLM, .zip → wake-word model. */
    suspend fun import(uri: Uri) {
        val name = displayName(uri) ?: "model"
        val kind = if (name.endsWith(".zip", ignoreCase = true)) ModelKind.WAKE else ModelKind.LLM
        try {
            if (kind == ModelKind.LLM && !(name.endsWith(".task", true) || name.endsWith(".bin", true))) {
                throw IOException("Pick a .task file (LLM) or a Vosk .zip (wake word). Got: $name")
            }
            val tmp = File(dir, "import.tmp")
            val total = size(uri)
            withContext(Dispatchers.IO) {
                ctx.contentResolver.openInputStream(uri)!!.use { input ->
                    tmp.outputStream().use { out ->
                        val buf = ByteArray(256 * 1024)
                        var done = 0L
                        var last = 0L
                        while (true) {
                            ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            if (System.currentTimeMillis() - last > 300) {
                                set(kind, ModelState.Downloading("Importing $name", done, total))
                                last = System.currentTimeMillis()
                            }
                        }
                    }
                }
            }
            install(kind, tmp, name)
        } catch (e: Exception) {
            set(kind, ModelState.Failed(e.message ?: e.javaClass.simpleName))
        }
    }

    private suspend fun install(kind: ModelKind, file: File, label: String) = withContext(Dispatchers.IO) {
        set(kind, ModelState.Installing(label))
        when (kind) {
            ModelKind.LLM -> {
                if (file.length() < 50_000_000) {
                    val head = file.readBytes().take(300).toByteArray().toString(Charsets.UTF_8)
                    file.delete()
                    throw IOException("That doesn't look like a model (${file.length()} bytes). Server said: ${head.take(120)}")
                }
                llm.unload()
                llmFile.delete()
                if (!file.renameTo(llmFile)) { file.copyTo(llmFile, overwrite = true); file.delete() }
                prefs.llmName = label
            }
            ModelKind.WAKE -> {
                val staging = File(dir, "vosk.staging").apply { deleteRecursively(); mkdirs() }
                unzip(file, staging)
                file.delete()
                // The zip contains one top folder (vosk-model-small-en-in-0.4/) — find the real model root.
                val root = staging.walkTopDown().firstOrNull { File(it, "am").isDirectory || File(it, "conf").isDirectory }
                    ?: throw IOException("Zip doesn't contain a Vosk model")
                voskDir.deleteRecursively()
                if (!root.renameTo(voskDir)) root.copyRecursively(voskDir, overwrite = true)
                staging.deleteRecursively()
                // Tell a running Skynet to reload the wake word.
                if (JarvisService.running) runCatching {
                    ctx.startService(Intent(ctx, JarvisService::class.java).setAction(JarvisService.ACTION_RELOAD))
                }
            }
        }
        set(kind, current(kind))
    }

    private fun unzip(zip: File, into: File) {
        val base = into.canonicalPath + File.separator
        ZipInputStream(zip.inputStream().buffered()).use { zin ->
            while (true) {
                val e = zin.nextEntry ?: break
                val out = File(into, e.name)
                if (!out.canonicalPath.startsWith(base)) throw IOException("Unsafe zip entry: ${e.name}") // zip-slip guard
                if (e.isDirectory) out.mkdirs() else {
                    out.parentFile?.mkdirs()
                    out.outputStream().use { zin.copyTo(it) }
                }
            }
        }
    }

    private fun displayName(uri: Uri): String? =
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }

    private fun size(uri: Uri): Long =
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else -1L
        } ?: -1L
}
