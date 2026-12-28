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
import com.skynet.jarvis.voice.NeuralVoice
import com.skynet.jarvis.voice.SpeakerVerifier
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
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

enum class ModelKind {
    WAKE, LLM,
    /** Neural voices (Piper via sherpa-onnx), one per reply language, and the engine that runs them. */
    VOICE_EN, VOICE_HI, VOICE_ENGINE,
    /** FR-41: the speaker-embedding model for Voice ID (run by the same sherpa-onnx engine). */
    VOICE_ID;

    /** "en" / "hi" for voice kinds. */
    val voiceLang: String? get() = when (this) { VOICE_EN -> "en"; VOICE_HI -> "hi"; else -> null }
}

data class ModelOption(
    val id: String,
    val kind: ModelKind,
    val label: String,
    val url: String,
    val approxBytes: Long,
    val gated: Boolean,       // needs Hugging Face login + license acceptance
    val pageUrl: String? = null,
    /** If set, the download must have exactly this SHA-256 (native code is pinned). */
    val sha256: String? = null,
    /** Fail closed: this download is refused until [sha256] is set. */
    val pinRequired: Boolean = false,
) {
    /** Consent key: the download only runs while you've allowed exactly this purpose. */
    val purpose get() = "download: $label"

    /** Why this may not be downloaded (an unpinned model that must be pinned), or null. */
    val integrityProblem: String? get() =
        if (pinRequired && sha256.isNullOrBlank()) "$label isn't available yet: its checksum hasn't been pinned in this build." else null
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

    private const val PIPER = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models"

    /**
     * Neural voices: Piper (VITS) int8 models packaged for sherpa-onnx (each ~21 MB, includes espeak-ng data).
     * Voice licenses are the datasets': see each archive's MODEL_CARD (the Hindi voices are CC BY-NC-SA 4.0).
     */
    val voices = listOf(
        ModelOption("voice-en-amy", ModelKind.VOICE_EN, "Neural voice · English · Amy (US, female)",
            "$PIPER/vits-piper-en_US-amy-medium-int8.tar.bz2", 21_028_122, gated = false),
        ModelOption("voice-en-ryan", ModelKind.VOICE_EN, "Neural voice · English · Ryan (US, male)",
            "$PIPER/vits-piper-en_US-ryan-medium-int8.tar.bz2", 21_083_446, gated = false),
        ModelOption("voice-en-jenny", ModelKind.VOICE_EN, "Neural voice · English · Jenny (UK, female)",
            "$PIPER/vits-piper-en_GB-jenny_dioco-medium-int8.tar.bz2", 20_950_036, gated = false),
        ModelOption("voice-hi-priyamvada", ModelKind.VOICE_HI, "Neural voice · Hindi · Priyamvada (female)",
            "$PIPER/vits-piper-hi_IN-priyamvada-medium-int8.tar.bz2", 21_097_319, gated = false),
        ModelOption("voice-hi-pratham", ModelKind.VOICE_HI, "Neural voice · Hindi · Pratham (male)",
            "$PIPER/vits-piper-hi_IN-pratham-medium-int8.tar.bz2", 20_987_965, gated = false),
    )

    /**
     * The neural voice engine: sherpa-onnx 1.13.8 (Apache-2.0) with its bundled espeak-ng phonemizer
     * (GPL-3.0) — the last release that still includes it. Only the arm64 library is unpacked.
     */
    val voiceEngine = ModelOption(
        "voice-engine", ModelKind.VOICE_ENGINE, "Neural voice engine · sherpa-onnx 1.13.8",
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/v1.13.8/sherpa-onnx-static-link-onnxruntime-1.13.8.aar",
        38_691_998, gated = false, pageUrl = "https://github.com/k2-fsa/sherpa-onnx",
        sha256 = "b22c3fc1b6a45666d28892bb2f7694beeb77a8362d7ebd77c1a5431ec9435471",
    )

    /**
     * FR-41 Voice ID: 3D-Speaker CAM++ (VoxCeleb, 16 kHz; Apache-2.0), packaged for sherpa-onnx's
     * speaker-embedding extractor. Runs on the neural voice engine above.
     *
     * PIN BEFORE USE: [VOICE_ID_SHA256] must be the SHA-256 of exactly this file (download it once on a
     * trusted machine and run `shasum -a 256`). Until then the download is refused (fail closed).
     */
    const val VOICE_ID_SHA256 = "98daf9bcf1c8abf3db374fec4c27a5eda7c58705bb3f180d057b085a72a88bb5" // pinned 2026-12-28, 29,596,979 bytes

    val voiceId = ModelOption(
        "voice-id-campplus", ModelKind.VOICE_ID, "Voice ID · CAM++ speaker model",
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx",
        29_596_979, gated = false, pageUrl = "https://github.com/modelscope/3D-Speaker",
        sha256 = VOICE_ID_SHA256.ifBlank { null }, pinRequired = true,
    )

    fun byId(id: String) = (llms + wake + voices + voiceEngine + voiceId).firstOrNull { it.id == id }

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
    /** Called with "en"/"hi" after a neural voice is installed (Speaker reloads it). */
    private val onVoiceInstalled: (String) -> Unit = {},
    /** The Voice ID model was installed or replaced (the verifier drops a loaded copy). */
    private val onVoiceIdInstalled: () -> Unit = {},
) {
    private val dir: File get() = ctx.getExternalFilesDir("models")!!.also { it.mkdirs() }
    private val llmFile get() = File(dir, "llm.task")
    private val voskDir get() = File(dir, "vosk")

    private fun voiceDir(lang: String) = NeuralVoice.dir(ctx, lang)

    private val _state = MutableStateFlow(ModelKind.entries.associateWith { current(it) })
    val state: StateFlow<Map<ModelKind, ModelState>> = _state.asStateFlow()

    private fun set(kind: ModelKind, s: ModelState) = _state.update { it + (kind to s) }

    private fun current(kind: ModelKind): ModelState = when (kind) {
        ModelKind.LLM -> if (llmFile.exists()) ModelState.Installed(llmFile.length(), prefs.llmName.ifBlank { "llm.task" }) else ModelState.Missing
        ModelKind.WAKE -> if (File(voskDir, "am").exists() || File(voskDir, "conf").exists())
            ModelState.Installed(voskDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }, "Vosk en-IN") else ModelState.Missing
        ModelKind.VOICE_EN, ModelKind.VOICE_HI -> {
            val d = voiceDir(kind.voiceLang!!)
            val ok = File(d, "tokens.txt").exists() && d.listFiles()?.any { it.name.endsWith(".onnx") } == true
            if (ok) ModelState.Installed(d.walkTopDown().filter { it.isFile }.sumOf { it.length() },
                File(d, NeuralVoice.NAME_FILE).takeIf { it.exists() }?.readText()?.trim() ?: "Neural voice")
            else ModelState.Missing
        }
        ModelKind.VOICE_ENGINE -> NeuralVoice.engineFile(ctx).let { f ->
            if (f.isFile) ModelState.Installed(f.length(), "sherpa-onnx 1.13.8 · arm64") else ModelState.Missing
        }
        ModelKind.VOICE_ID -> SpeakerVerifier.modelFile(ctx).let { f ->
            if (f.isFile) ModelState.Installed(f.length(), "CAM++ speaker model") else ModelState.Missing
        }
    }

    fun refresh() {
        llm.status.installed(llmFile.exists())
        ModelKind.entries.forEach { k ->
            val s = _state.value[k]
            if (s !is ModelState.Downloading && s !is ModelState.Installing) set(k, current(k))
        }
    }

    /** Runs inside [ModelDownloadService] so it survives leaving the app. */
    suspend fun download(opt: ModelOption) {
        try {
            opt.integrityProblem?.let { throw IOException(it) } // fail closed, before any network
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
            opt.sha256?.let { expected ->
                val got = sha256(part)
                if (!got.equals(expected, ignoreCase = true)) {
                    part.delete()
                    throw IOException("Checksum mismatch — download discarded (got ${got.take(12)}…, expected ${expected.take(12)}…)")
                }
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
                llm.status.installed(false) // FR-12: a new model starts from a clean state
                if (!file.renameTo(llmFile)) { file.copyTo(llmFile, overwrite = true); file.delete() }
                prefs.llmName = label
                llm.status.installed(llmFile.exists())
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
            ModelKind.VOICE_EN, ModelKind.VOICE_HI -> installVoice(kind.voiceLang!!, file, label)
            ModelKind.VOICE_ENGINE -> installEngine(file)
            ModelKind.VOICE_ID -> installVoiceId(file)
        }
        set(kind, current(kind))
    }

    /** Unpacks a sherpa-onnx Piper archive (.tar.bz2: model .onnx + tokens.txt + espeak-ng-data/). */
    private fun installVoice(lang: String, file: File, label: String) {
        if (file.length() < 1_000_000) {
            val head = file.readBytes().take(200).toByteArray().toString(Charsets.UTF_8)
            file.delete()
            throw IOException("That doesn't look like a voice (${file.length()} bytes). Server said: ${head.take(120)}")
        }
        val staging = File(dir, "voice-$lang.staging").apply { deleteRecursively(); mkdirs() }
        try {
            untarBz2(file, staging)
            val root = staging.walkTopDown().firstOrNull { d ->
                d.isDirectory && File(d, "tokens.txt").isFile && File(d, "espeak-ng-data").isDirectory &&
                    d.listFiles()?.any { it.name.endsWith(".onnx") } == true
            } ?: throw IOException("Archive doesn't contain a Piper voice (model .onnx, tokens.txt, espeak-ng-data)")
            File(root, NeuralVoice.NAME_FILE).writeText(label)
            val target = voiceDir(lang)
            target.deleteRecursively()
            target.parentFile?.mkdirs()
            if (!root.renameTo(target)) root.copyRecursively(target, overwrite = true)
        } finally {
            staging.deleteRecursively()
            file.delete()
        }
        onVoiceInstalled(lang)
    }

    /** Takes only jni/arm64-v8a/libsherpa-onnx-jni.so out of the (checksum-verified) AAR. */
    private fun installEngine(aar: File) {
        val target = NeuralVoice.engineFile(ctx)
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "engine.tmp")
        try {
            var found = false
            ZipInputStream(aar.inputStream().buffered()).use { zin ->
                while (true) {
                    val e = zin.nextEntry ?: break
                    if (e.name == "jni/arm64-v8a/libsherpa-onnx-jni.so") {
                        tmp.outputStream().use { zin.copyTo(it) }
                        found = true
                        break
                    }
                }
            }
            if (!found) throw IOException("The engine package has no arm64 library")
            target.delete()
            if (!tmp.renameTo(target)) throw IOException("Couldn't install the engine")
        } finally {
            tmp.delete()
            aar.delete()
        }
        NeuralVoice.LANGS.forEach(onVoiceInstalled)
    }

    /** The (checksum-verified) .onnx goes to internal storage, next to nothing else. */
    private fun installVoiceId(file: File) {
        val target = SpeakerVerifier.modelFile(ctx)
        try {
            if (file.length() < 1_000_000) throw IOException("That doesn't look like a speaker model (${file.length()} bytes)")
            target.parentFile?.mkdirs()
            target.delete()
            if (!file.renameTo(target)) file.copyTo(target, overwrite = true)
        } finally {
            file.delete()
        }
        onVoiceIdInstalled()
    }

    private fun sha256(f: File): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        f.inputStream().buffered(1 shl 16).use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun untarBz2(archive: File, into: File) {
        val base = into.canonicalPath + File.separator
        TarArchiveInputStream(BZip2CompressorInputStream(archive.inputStream().buffered(1 shl 16))).use { tin ->
            while (true) {
                val e = tin.nextEntry ?: break
                val out = File(into, e.name)
                if (!out.canonicalPath.startsWith(base)) throw IOException("Unsafe archive entry: ${e.name}") // path traversal guard
                when {
                    e.isDirectory -> out.mkdirs()
                    e.isFile -> { out.parentFile?.mkdirs(); out.outputStream().use { tin.copyTo(it) } }
                    else -> Unit // links/devices: not needed, never followed
                }
            }
        }
    }

    /** Deletes an installed neural voice (Speaker falls back to the system voice). */
    fun deleteVoice(kind: ModelKind) {
        val lang = kind.voiceLang ?: return
        voiceDir(lang).deleteRecursively()
        onVoiceInstalled(lang)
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
