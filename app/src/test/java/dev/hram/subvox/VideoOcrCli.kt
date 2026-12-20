package dev.hram.subvox

import java.io.File
import java.io.InputStream
import java.util.Collections
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONObject

private data class Sample(val time: Double, val text: String, val confidence: Int)

private data class FrameJob(val time: Double, val pixels: IntArray)

private data class VideoInfo(val width: Int, val height: Int, val duration: Double)

private class CroppedPixelSource(
    override val width: Int,
    override val height: Int,
    private val rect: PixelRect,
    private val pixels: IntArray,
) : PixelSource {
    override fun regionPixels(left: Int, top: Int, width: Int, height: Int): IntArray {
        require(left >= rect.left && top >= rect.top && left + width <= rect.right && top + height <= rect.bottom) {
            "Запрошенная область выходит за пределы вырезки"
        }
        if (width == rect.width && height == rect.height) return pixels
        val crop = IntArray(width * height)
        for (row in 0 until height) {
            val start = (top - rect.top + row) * rect.width + left - rect.left
            pixels.copyInto(crop, row * width, start, start + width)
        }
        return crop
    }
}

fun main(args: Array<String>) {
    val env = System.getenv()
    val video = File(requireNotNull(env["SUBVOX_VIDEO"] ?: args.getOrNull(0)) { "Не задан SUBVOX_VIDEO" })
    val output = File(requireNotNull(env["SUBVOX_RAW_OUT"] ?: args.getOrNull(1)) { "Не задан SUBVOX_RAW_OUT" })
    val ffmpeg = env["SUBVOX_FFMPEG"] ?: args.getOrNull(2) ?: "ffmpeg"
    val projectDir = File(System.getProperty("subvox.projectDir") ?: env["SUBVOX_PROJECT_DIR"] ?: ".")
    val fps = (env["SUBVOX_FPS"]?.toDoubleOrNull() ?: 1.0).coerceAtLeast(0.01)
    val workers = (env["SUBVOX_WORKERS"]?.toIntOrNull() ?: 4).coerceAtLeast(1)
    val ffmpegThreads = env["SUBVOX_FFMPEG_THREADS"]?.toIntOrNull() ?: 2
    val region = parseRegion(env["SUBVOX_REGION"] ?: "0.16,0.80,0.70,0.16")
    val info = videoInfo(ffmpeg, video)
    val rect = region.pixels(info.width, info.height)
    val clipFrom = (env["SUBVOX_VIDEO_START"]?.toDoubleOrNull() ?: 0.0).coerceIn(0.0, info.duration)
    val clipTo = (env["SUBVOX_VIDEO_END"]?.toDoubleOrNull() ?: info.duration).coerceIn(clipFrom, info.duration)
    val span = clipTo - clipFrom

    val profile = AlgorithmProfile.parse(JSONObject(File(projectDir, "src/main/assets/profiles/gta6.json").readText()))
    if (env["SUBVOX_LAYOUT_ONLY"] == "1") {
        val tracker = SubtitleRegionTracker(profile, region)
        val search = tracker.searchRect(info.width, info.height)
        output.parentFile?.mkdirs()
        output.bufferedWriter(Charsets.UTF_8).use { writer ->
            readChunk(ffmpeg, video, clipFrom, span, fps, ffmpegThreads, search) { frame ->
                val started = System.nanoTime()
                val detection = tracker.update(CroppedPixelSource(info.width, info.height, search, frame.pixels))
                val elapsedMs = (System.nanoTime() - started) / 1_000_000.0
                val bounds = detection.region
                val lines = detection.layout.lines.map { line ->
                    JSONObject().put("x", line.left).put("y", line.top)
                        .put("w", line.width).put("h", line.height).put("confidence", line.confidence)
                        .put("objective", line.objective)
                }
                writer.appendLine(JSONObject().put("time", frame.time).put("lineCount", detection.layout.lineCount)
                    .put("detectMs", elapsedMs)
                    .put("region", JSONObject().put("x", bounds.left).put("y", bounds.top)
                        .put("w", bounds.width).put("h", bounds.height))
                    .put("lines", JSONArray(lines)).toString())
            }
        }
        return
    }
    val tessdata = File(projectDir, "src/main/assets/tessdata").absolutePath
    val ocrWorkers = (env["SUBVOX_OCR_THREADS"]?.toIntOrNull() ?: workers).coerceAtLeast(1)
    if (env["SUBVOX_ADAPTIVE_OCR"] == "1") {
        val tracker = SubtitleRegionTracker(profile, region)
        val search = tracker.searchRect(info.width, info.height)
        val pool = Executors.newFixedThreadPool(ocrWorkers)
        val jobs = ArrayDeque<Future<String>>()
        try {
            SubtitleLineOcr(profile, TesseractCliEngine(tessdata, ompThreadLimit = 1)).use { lineOcr ->
                lineOcr.prepare()
                output.parentFile?.mkdirs()
                output.bufferedWriter(Charsets.UTF_8).use { writer ->
                    var processed = 0
                    readChunk(ffmpeg, video, clipFrom, span, fps, ffmpegThreads, search) { frame ->
                        val source = CroppedPixelSource(info.width, info.height, search, frame.pixels)
                        val detection = tracker.update(source)
                        jobs.addLast(pool.submit<String> { adaptiveFrame(frame.time, detection, lineOcr.read(source, detection.layout.lines, search)) })
                        if (jobs.size >= ocrWorkers * 3) writer.appendLine(jobs.removeFirst().get())
                        if (++processed % 250 == 0) System.err.println("Tracked $processed frames")
                    }
                    while (jobs.isNotEmpty()) writer.appendLine(jobs.removeFirst().get())
                }
            }
        } finally {
            pool.shutdownNow()
        }
        return
    }
    val ocr = SubtitleOcr(profile, TesseractCliEngine(tessdata, ompThreadLimit = 1), allowRawFallback = false)
    ocr.prepare()

    System.err.println(
        "Video ${info.width}x${info.height}, ${info.duration}s; crop x=${rect.left} y=${rect.top} " +
            "w=${rect.width} h=${rect.height}; clip=$clipFrom..$clipTo, fps=$fps, workers=$workers"
    )

    val results = Collections.synchronizedList(ArrayList<Sample>())
    val processed = AtomicInteger()
    val failure = AtomicReference<Throwable?>()
    val queue = LinkedBlockingQueue<FrameJob>(workers * 4)
    val ocrThreads = (0 until ocrWorkers).map { index ->
        thread(start = false, name = "ocr-$index") {
            try {
                while (true) {
                    val job = queue.take()
                    if (job.time < 0.0) break
                    val source = CroppedPixelSource(info.width, info.height, rect, job.pixels)
                    val reading = ocr.readDetailed(source, region)
                    results.add(Sample(job.time, reading?.text.orEmpty(), reading?.confidence ?: 0))
                    val total = processed.incrementAndGet()
                    if (total % 250 == 0) System.err.println("Processed $total frames")
                }
            } catch (error: Throwable) {
                failure.compareAndSet(null, error)
            }
        }
    }
    val readers = (0 until workers).map { index ->
        val start = clipFrom + span * index / workers
        val end = clipFrom + span * (index + 1) / workers
        thread(start = false, name = "ffmpeg-$index") {
            try {
                readChunk(
                    ffmpeg, video, start, end - start, fps, ffmpegThreads,
                    rect,
                ) { queue.put(it) }
            } catch (error: Throwable) {
                failure.compareAndSet(null, error)
            }
        }
    }
    ocrThreads.forEach { it.start() }
    readers.forEach { it.start() }
    readers.forEach { it.join() }
    repeat(ocrWorkers) { queue.put(FrameJob(-1.0, IntArray(0))) }
    ocrThreads.forEach { it.join() }
    failure.get()?.let { throw it }
    ocr.close()

    val sorted = results.sortedBy { it.time }
    output.parentFile?.mkdirs()
    output.bufferedWriter(Charsets.UTF_8).use { writer ->
        for (sample in sorted) {
            writer.appendLine(JSONObject().put("time", sample.time).put("text", sample.text).put("confidence", sample.confidence).toString())
        }
    }
    System.err.println("Written ${sorted.size} samples to ${output.absolutePath}")
}

private fun adaptiveFrame(time: Double, detection: SubtitleRegionDetection, readings: List<OcrText?>): String {
    val bounds = detection.region
    val rows = detection.layout.lines.zip(readings).map { (line, reading) ->
        JSONObject().put("x", line.left).put("y", line.top).put("w", line.width).put("h", line.height)
            .put("objective", line.objective).put("layoutConfidence", line.confidence)
            .put("text", reading?.text.orEmpty()).put("confidence", reading?.confidence ?: 0)
    }
    return JSONObject().put("time", time).put("lineCount", detection.layout.lineCount)
        .put("region", JSONObject().put("x", bounds.left).put("y", bounds.top)
            .put("w", bounds.width).put("h", bounds.height))
        .put("lines", JSONArray(rows)).toString()
}

private fun readChunk(
    ffmpeg: String,
    video: File,
    start: Double,
    length: Double,
    fps: Double,
    ffmpegThreads: Int,
    rect: PixelRect,
    accept: (FrameJob) -> Unit,
) {
    if (length <= 0.0) return
    val filter = "fps=${format(fps)},format=rgb24,crop=${rect.width}:${rect.height}:${rect.left}:${rect.top}"
    val command = listOf(
        ffmpeg, "-hide_banner", "-loglevel", "error",
        "-threads", ffmpegThreads.toString(),
        "-skip_frame", "bidir", "-skip_loop_filter", "all",
        "-ss", format(start), "-t", format(length), "-i", video.absolutePath,
        "-an", "-sn", "-vf", filter, "-f", "rawvideo", "-pix_fmt", "rgb24", "pipe:1",
    )
    val process = ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.INHERIT).start()
    val input = process.inputStream
    val frameBytes = rect.width * rect.height * 3
    val bytes = ByteArray(frameBytes)
    var index = 0
    try {
        while (true) {
            if (readFully(input, bytes) < frameBytes) break
            val pixels = IntArray(rect.width * rect.height)
            var offset = 0
            for (i in pixels.indices) {
                val red = bytes[offset].toInt() and 255
                val green = bytes[offset + 1].toInt() and 255
                val blue = bytes[offset + 2].toInt() and 255
                offset += 3
                pixels[i] = (0xff shl 24) or (red shl 16) or (green shl 8) or blue
            }
            accept(FrameJob(start + index / fps, pixels))
            index++
        }
        val exitCode = process.waitFor()
        check(exitCode == 0) { "ffmpeg завершился с кодом $exitCode" }
    } finally {
        input.close()
        if (process.isAlive) process.destroy()
    }
}

private fun readFully(input: InputStream, buffer: ByteArray): Int {
    var offset = 0
    while (offset < buffer.size) {
        val read = input.read(buffer, offset, buffer.size - offset)
        if (read < 0) break
        offset += read
    }
    return offset
}

private fun parseRegion(text: String): Region {
    val parts = text.split(',').map { it.trim().toDouble() }
    require(parts.size == 4) { "Регион задаётся как x,y,w,h в долях кадра" }
    return Region(parts[0], parts[1], parts[2], parts[3])
}

private fun videoInfo(ffmpeg: String, video: File): VideoInfo {
    val process = ProcessBuilder(ffmpeg, "-hide_banner", "-i", video.absolutePath)
        .redirectErrorStream(true).start()
    val output = process.inputStream.bufferedReader().use { it.readText() }
    process.waitFor()
    val durationMatch = Regex("""Duration:\s*(\d+):(\d+):(\d+(?:\.\d+)?)""").find(output)
        ?: error("Не удалось определить длительность видео")
    val duration = durationMatch.groupValues[1].toInt() * 3600.0 +
        durationMatch.groupValues[2].toInt() * 60.0 + durationMatch.groupValues[3].toDouble()
    val sizeMatch = Regex("""Video:.*?(\d{2,5})x(\d{2,5})""").find(output)
        ?: error("Не удалось определить размер видео")
    return VideoInfo(sizeMatch.groupValues[1].toInt(), sizeMatch.groupValues[2].toInt(), duration)
}

private fun format(value: Double): String = String.format(Locale.US, "%.3f", value)
