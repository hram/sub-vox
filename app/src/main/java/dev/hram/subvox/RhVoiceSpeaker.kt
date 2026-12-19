package dev.hram.subvox

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.github.olga_yakovleva.rhvoice.SynthesisParameters
import com.github.olga_yakovleva.rhvoice.TTSClient
import com.github.olga_yakovleva.rhvoice.TTSEngine
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipInputStream

internal class RhVoiceSpeaker(
    context: Context,
    private val onState: (State) -> Unit,
    private val onPlaybackError: (String) -> Unit,
) {
    enum class State(val message: String?) {
        LOADING("Загружаем встроенный голос RHVoice…"),
        UNAVAILABLE("Не удалось загрузить встроенный голос RHVoice"),
        READY(null)
    }

    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val worker = ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, LinkedBlockingQueue())
    private val request = AtomicLong()
    private var engine: TTSEngine? = null
    private lateinit var voice: String
    private var closed = false

    var state = State.LOADING
        private set

    fun connect() {
        worker.execute {
            val result = try {
                val resources = loadResources(app)
                val config = File(app.noBackupFilesDir, "rhvoice-config")
                check(config.isDirectory || config.mkdirs())
                // The JNI logger wrapper requires a non-null Java callback.
                val native = TTSEngine("", config.absolutePath, resources, config.absolutePath) { _, _, _ -> }
                engine = native
                voice = native.voices.first { it.language.alpha3Code == "rus" }.name
                State.READY
            } catch (failure: Exception) {
                Log.e("SubVox", "Cannot start bundled RHVoice", failure)
                State.UNAVAILABLE
            } catch (failure: LinkageError) {
                Log.e("SubVox", "Cannot load RHVoice JNI", failure)
                State.UNAVAILABLE
            }
            main.post {
                if (!closed) {
                    state = result
                    onState(result)
                }
            }
        }
    }

    fun speak(text: String): Boolean {
        if (state != State.READY || closed) return false
        val id = request.incrementAndGet()
        worker.queue.clear()
        worker.execute {
            val active = { request.get() == id }
            if (!active()) return@execute
            val params = SynthesisParameters().apply { voiceProfile = voice }
            try {
                StreamingAudio(active).use { audio ->
                    checkNotNull(engine).speak(text, params, audio)
                    audio.drain()
                }
            } catch (failure: Exception) {
                Log.w("SubVox", "RHVoice playback failed", failure)
                main.post { if (active()) onPlaybackError("RHVoice не смог озвучить реплику") }
            }
        }
        return true
    }

    fun stop() {
        request.incrementAndGet()
        if (state == State.READY && !closed) worker.queue.clear()
    }

    fun close() {
        stop()
        closed = true
        worker.execute { engine?.shutdown() }
        worker.shutdown()
    }

    private class StreamingAudio(private val active: () -> Boolean) : TTSClient, AutoCloseable {
        private var track: AudioTrack? = null
        private var frames = 0L
        private var rate = 0

        override fun setSampleRate(sampleRate: Int): Boolean {
            if (!active()) return false
            check(track == null && sampleRate > 0) { "Unexpected RHVoice sample rate" }
            rate = sampleRate
            val minBytes = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            check(minBytes > 0) { "Unsupported output sample rate: $rate" }
            track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(minBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            check(track!!.state == AudioTrack.STATE_INITIALIZED)
            track!!.play()
            return true
        }

        override fun playSpeech(samples: ShortArray): Boolean {
            if (!active()) return false
            val output = checkNotNull(track)
            var offset = 0
            var lastWrite = SystemClock.elapsedRealtime()
            while (offset < samples.size && active()) {
                val written = output.write(samples, offset, samples.size - offset, AudioTrack.WRITE_NON_BLOCKING)
                check(written >= 0) { "PCM write failed: $written" }
                if (written == 0) {
                    check(SystemClock.elapsedRealtime() - lastWrite < 2_000) { "PCM output stalled" }
                    Thread.sleep(5)
                } else {
                    offset += written
                    frames += written
                    lastWrite = SystemClock.elapsedRealtime()
                }
            }
            return active()
        }

        override fun rangeStart(start: Int, end: Int) = active()

        fun drain() {
            if (!active()) return
            val output = checkNotNull(track) { "RHVoice returned no audio" }
            check(frames > 0) { "RHVoice returned empty audio" }
            // Some devices wait for the output buffer to fill before playing a short reply.
            val missing = output.bufferSizeInFrames - frames
            if (missing > 0) playSpeech(ShortArray(missing.toInt()))
            val until = SystemClock.elapsedRealtime() + 2_000
            while (active() && (output.playbackHeadPosition.toLong() and 0xffffffffL) < frames) {
                check(SystemClock.elapsedRealtime() < until) { "PCM output did not finish" }
                Thread.sleep(10)
            }
        }

        override fun close() {
            track?.let {
                if (it.state == AudioTrack.STATE_INITIALIZED) {
                    it.pause()
                    it.flush()
                }
                it.release()
            }
        }
    }

    private companion object {
        @Synchronized
        fun loadResources(context: Context): List<String> {
            val root = File(context.noBackupFilesDir, "rhvoice-1.18.5-aleksandr-4.0")
            return listOf("russian", "aleksandr-hq").map { name ->
                val directory = File(root, name)
                val ready = File(directory, ".ready")
                if (!ready.isFile) {
                    ZipInputStream(context.assets.open("rhvoice/$name.zip")).use { archive ->
                        val base = directory.canonicalPath + File.separator
                        while (true) {
                            val entry = archive.nextEntry ?: break
                            val file = File(directory, entry.name)
                            check(file.canonicalPath.startsWith(base)) { "Invalid RHVoice asset path" }
                            if (entry.isDirectory) {
                                file.mkdirs()
                            } else {
                                file.parentFile?.mkdirs()
                                file.outputStream().use { archive.copyTo(it) }
                            }
                        }
                    }
                    check(ready.createNewFile())
                }
                directory.absolutePath
            }
        }
    }
}
