package dev.hram.subvox

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.Surface
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject

internal class CameraSession(
    private val activity: MainActivity,
    private val profile: AlgorithmProfile,
    private val onState: (String) -> Unit,
    private val onFrame: (Bitmap) -> Unit,
    private val onText: (Run, String) -> Unit,
    private val onReader: (Boolean, String?) -> Unit,
) {
    class Run(val region: Region, val gate: SubtitleGate)
    private class Frame(val generation: Int, val bitmap: Bitmap) {
        val jpeg by lazy { bitmap.toPreviewJpeg() }
    }

    private val main = Handler(Looper.getMainLooper())
    private val ui = ContextCompat.getMainExecutor(activity)
    private val captureWorker = Executors.newSingleThreadExecutor()
    private val readerWorker = Executors.newSingleThreadExecutor()
    private val framePending = AtomicBoolean()
    private val readerBusy = AtomicBoolean()
    private val reader = SubtitleReader(activity, profile)
    private val focus = FocusController(main, ui)
    private var provider: ProcessCameraProvider? = null
    private var analysis: ImageAnalysis? = null
    private var camera: Camera? = null
    private var torch = false
    @Volatile private var generation = 0
    @Volatile var run: Run? = null
    @Volatile private var lastFrame: Frame? = null
    private val currentFrame get() = lastFrame?.takeIf { it.generation == generation }
    val frameReady get() = currentFrame != null
    fun jpeg(): ByteArray? {
        val frame = currentFrame ?: return null
        val jpeg = frame.jpeg
        return jpeg.takeIf { frame.generation == generation }
    }
    var lenses = emptyList<Lens>()
        private set
    val hasTorch get() = camera?.cameraInfo?.hasFlashUnit() == true
    val torchEnabled get() = camera?.cameraInfo?.torchState?.value == androidx.camera.core.TorchState.ON
    val focusStatus get() = focus.json()

    init {
        readerWorker.execute {
            try {
                reader.prepare()
                ui.execute { onReader(true, null) }
            } catch (e: Exception) {
                Log.e("SubVox", "OCR initialization failed", e)
                ui.execute { onReader(false, "Ошибка загрузки русского OCR") }
            }
        }
    }

    fun bind(lens: Lens, rotation: Int = Surface.ROTATION_0) {
        stop()
        val epoch = generation
        onState("Камера подключается…")
        val pending = ProcessCameraProvider.getInstance(activity)
        pending.addListener({
            if (epoch != generation) return@addListener
            try {
                val p = pending.get()
                provider = p
                lenses = Lens.entries.filter { p.hasCamera(selector(it)) }
                val builder = ImageAnalysis.Builder()
                    .setTargetRotation(rotation)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setResolutionSelector(ResolutionSelector.Builder()
                        .setResolutionStrategy(ResolutionStrategy(Size(profile.camera.analysisWidth, profile.camera.analysisHeight),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                        .build())
                focus.configure(builder)
                val useCase = builder.build()
                analysis = useCase
                val bound = p.bindToLifecycle(activity, selector(lens.takeIf { it in lenses } ?: lenses.first()), useCase)
                camera = bound
                focus.attach(bound)
                if (torch && hasTorch) bound.cameraControl.enableTorch(true)
                analyze(useCase, epoch)
                onState("")
            } catch (e: Exception) {
                Log.e("SubVox", "Cannot bind camera", e)
                stop()
                onState("Камера недоступна")
            }
        }, ui)
    }

    private fun analyze(useCase: ImageAnalysis, epoch: Int) {
        var nextFrame = 0L
        var nextRead = 0L
        useCase.setAnalyzer(captureWorker) { image ->
            try {
                val now = SystemClock.elapsedRealtime()
                if (epoch != generation || now < nextFrame) return@setAnalyzer
                // Keep the cadence through normal camera jitter without scheduling catch-up frames.
                nextFrame = maxOf(nextFrame + profile.camera.frameIntervalMs, now + profile.camera.minFrameIntervalMs)
                val frame = Frame(epoch, uprightBitmap(image))
                if (epoch != generation) return@setAnalyzer
                lastFrame = frame
                if (framePending.compareAndSet(false, true)) main.post {
                    framePending.set(false)
                    currentFrame?.let { onFrame(it.bitmap) }
                }
                val current = run
                if (current != null && now >= nextRead && readerBusy.compareAndSet(false, true)) {
                    nextRead = now + profile.camera.readIntervalMs
                    readerWorker.execute { read(frame, current) }
                }
            } catch (e: Exception) {
                Log.w("SubVox", "Camera frame conversion failed", e)
            } finally {
                image.close()
            }
        }
    }

    private fun read(frame: Frame, current: Run) {
        try {
            if (frame.generation != generation || run !== current) return
            current.gate.accept(reader.read(frame.bitmap, current.region))?.let { text ->
                main.post {
                    if (frame.generation == generation && run === current) {
                        onText(current, text)
                    }
                }
            }
        } catch (e: Exception) {
            Log.e("SubVox", "OCR failed", e)
            main.post {
                if (frame.generation == generation && run === current) {
                    onReader(false, "Ошибка распознавания субтитров")
                }
            }
        } finally {
            readerBusy.set(false)
        }
    }

    fun focus(region: Region?, lock: Boolean = false): Pair<Int, JSONObject> {
        val current = analysis ?: return 503 to JSONObject().put("error", "camera_unavailable")
        val x = region?.let { it.x + it.w / 2 }?.toFloat() ?: .5f
        val y = region?.let { it.y + it.h / 2 }?.toFloat() ?: .5f
        val raw = FocusPoint.toSurface(x, y, current.resolutionInfo?.rotationDegrees ?: 0)
        val point = SurfaceOrientedMeteringPointFactory(1f, 1f, current).createPoint(raw.first, raw.second)
        return focus.request(if (lock) "lock" else "focus", point = point)
    }

    fun torch(enabled: Boolean) {
        check(hasTorch) { "Фонарик недоступен" }
        camera!!.cameraControl.enableTorch(enabled)
        torch = enabled
    }

    fun stop() {
        generation++
        run = null
        lastFrame = null
        focus.detach()
        analysis?.let {
            it.clearAnalyzer()
            provider?.unbind(it)
        }
        analysis = null
        camera = null
    }

    fun close() {
        stop()
        captureWorker.execute {
            readerWorker.execute { reader.close() }
            readerWorker.shutdown()
        }
        captureWorker.shutdown()
    }

    private fun selector(lens: Lens) =
        if (lens == Lens.FRONT) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
}

