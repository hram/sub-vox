package dev.hram.subvox

import android.Manifest
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections

class MainActivity : ComponentActivity() {
    private lateinit var camera: CameraSession
    private lateinit var preview: RegionView
    private lateinit var status: TextView
    private lateinit var lastLine: TextView
    private lateinit var play: Button
    private lateinit var focusButton: Button
    private lateinit var remoteButton: Button
    private lateinit var speaker: RhVoiceSpeaker
    private lateinit var profile: AlgorithmProfile
    private var readerReady = false
    private var started = false
    private var cameraMessage = ""
    private var readerError: String? = null
    private var speechError: String? = null
    private var region: Region? = null
    private var lens = Lens.BACK
    private var currentLine = ""
    private var remote: PhoneServer? = null
    private val prefs by lazy { getSharedPreferences("settings", MODE_PRIVATE) }

    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed && started) bind()
        if (!allowed) {
            cameraMessage = "Разрешите доступ к камере в настройках Android"
            refresh()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        buildScreen()
        profile = AlgorithmProfile.load(this, prefs.getString("profile", null) ?: AlgorithmProfile.DEFAULT_ID)
        lens = Lens.parse(prefs.getString("lens", null)) ?: Lens.BACK
        loadRegion()
        camera = CameraSession(this, profile, { cameraMessage = it; refresh() }, {
            val first = preview.frame == null
            preview.frame = it
            if (first) refresh()
        }, { _, line -> speak(line) }, { ready, error ->
            readerReady = ready
            readerError = error
            if (!ready) setReading(false)
            refresh()
        })
        speaker = RhVoiceSpeaker(this, { refresh() }, ::speechFailed)
        speaker.connect()
        refresh()
    }

    override fun onStart() {
        super.onStart()
        started = true
        speechError = null
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) bind()
        else if (!prefs.getBoolean("askedCamera", false)) {
            prefs.edit().putBoolean("askedCamera", true).apply()
            permission.launch(Manifest.permission.CAMERA)
        } else {
            cameraMessage = "Разрешите доступ к камере в настройках Android"
            refresh()
        }
    }

    override fun onStop() {
        started = false
        closeRemote()
        setReading(false)
        camera.stop()
        preview.frame = null
        super.onStop()
    }

    override fun onDestroy() {
        camera.close()
        speaker.close()
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun bind() = camera.bind(lens, windowManager.defaultDisplay.rotation)

    private fun loadRegion() {
        region = prefs.getString("region-${lens.id}", null)?.let {
            runCatching { Region.parse(JSONObject(it)) }.getOrNull()
        }
        preview.region = region
    }

    internal fun setRegion(value: Region) {
        val active = camera.run != null
        if (active) setReading(false)
        region = value
        preview.region = value
        prefs.edit().putString("region-${lens.id}", value.json().toString()).apply()
        if (active) setReading(true)
        refresh()
    }

    internal fun setLens(value: Lens) {
        require(value in camera.lenses) { "Эта камера недоступна" }
        if (value == lens) return
        setReading(false)
        preview.frame = null
        lens = value
        prefs.edit().putString("lens", lens.id).apply()
        loadRegion()
        bind()
    }

    internal fun focus(lock: Boolean = false) = camera.focus(region, lock)
    internal fun setTorch(enabled: Boolean) = camera.torch(enabled)

    internal fun setReading(active: Boolean) {
        if (active) {
            check(canStart()) { speaker.state.message ?: "Для запуска нужны кадр камеры и область субтитров" }
            if (camera.run == null) {
                speechError = null
                camera.run = CameraSession.Run(checkNotNull(region), SubtitleGate(profile))
            }
        } else {
            camera.run = null
            speaker.stop()
            currentLine = ""
        }
        refresh()
    }

    private fun canStart() = region != null && camera.frameReady && readerReady &&
        speaker.state == RhVoiceSpeaker.State.READY

    private fun speak(line: String) {
        if (speaker.speak(line)) {
            currentLine = line
            refresh()
        } else {
            speechFailed("RHVoice не смог запустить озвучку")
        }
    }

    private fun speechFailed(message: String) {
        speechError = message
        setReading(false)
    }

    internal fun state() = JSONObject()
        .put("cameraReady", camera.frameReady)
        .put("readerReady", readerReady).put("speechReady", speaker.state == RhVoiceSpeaker.State.READY)
        .put("speechEngine", "RHVoice").put("speechMessage", speechError ?: speaker.state.message ?: JSONObject.NULL)
        .put("canStart", canStart()).put("reading", camera.run != null)
        .put("lens", lens.id).put("lenses", org.json.JSONArray(camera.lenses.map { it.id }))
        .put("hasTorch", camera.hasTorch).put("torch", camera.torchEnabled).put("focus", camera.focusStatus)
        .put("region", region?.json() ?: JSONObject.NULL)
        .put("profile", profile.json())
        .put("message", status.text.toString())

    internal fun jpeg() = camera.jpeg()

    private fun remoteSettings() {
        val server = remote ?: run {
            val addresses = Collections.list(NetworkInterface.getNetworkInterfaces()).flatMap { iface ->
                Collections.list(iface.inetAddresses).filterIsInstance<Inet4Address>()
                    .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress }.mapNotNull { it.hostAddress }
            }
            if (addresses.isEmpty()) {
                Toast.makeText(this, "Подключите телефон к локальной сети", Toast.LENGTH_LONG).show()
                return
            }
            val candidate = PhoneServer(this, addresses)
            try {
                candidate.start()
                remote = candidate
                remoteButton.text = "Веб-доступ включён"
                candidate
            } catch (_: Exception) {
                candidate.stop()
                Toast.makeText(this, "Не удалось открыть порт 8088", Toast.LENGTH_LONG).show()
                return
            }
        }
        val link = TextView(this).apply {
            text = server.links.joinToString("\n\n")
            setTextIsSelectable(true)
            setPadding(dp(20), dp(12), dp(20), dp(12))
        }
        AlertDialog.Builder(this).setTitle("Откройте ссылку на компьютере в вашей сети")
            .setView(link).setPositiveButton("Готово", null)
            .setNeutralButton("Выключить доступ") { _, _ -> closeRemote() }.show()
    }

    private fun closeRemote() {
        val server = remote
        remote = null
        server?.stop()
        remoteButton.text = "Настройка с ПК"
    }

    private fun refresh() {
        val active = camera.run != null
        play.isEnabled = active || canStart()
        play.text = if (active) "Остановить" else "Начать озвучку"
        focusButton.isEnabled = camera.frameReady
        status.text = when {
            cameraMessage.isNotEmpty() -> cameraMessage
            active -> "Субтитры озвучиваются"
            readerError != null -> readerError
            speechError != null -> speechError
            speaker.state != RhVoiceSpeaker.State.READY -> speaker.state.message
            region == null -> "Обведите субтитры на кадре"
            !readerReady -> "Подготовка русского распознавания…"
            else -> "Область сохранена. Можно начать озвучку"
        }
        lastLine.text = currentLine
    }

    private fun buildScreen() {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(0xff11151b.toInt())
        }
        preview = RegionView(this, ::setRegion)
        panel.addView(preview, LinearLayout.LayoutParams(0, -1, 1f))
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        panel.addView(controls, LinearLayout.LayoutParams(dp(248), -1))
        controls.addView(TextView(this).apply {
            text = "SubVox"
            textSize = 25f
            setTextColor(Color.WHITE)
        })
        status = TextView(this).apply {
            textSize = 15f
            setTextColor(0xffcfdae3.toInt())
            setPadding(0, dp(4), 0, dp(6))
        }
        controls.addView(status)
        play = Button(this).apply {
            isAllCaps = false
            val disabled = intArrayOf(-android.R.attr.state_enabled)
            val states = arrayOf(disabled, intArrayOf())
            backgroundTintList = ColorStateList(states, intArrayOf(0xff2e383d.toInt(), 0xffc7fa67.toInt()))
            setTextColor(ColorStateList(states, intArrayOf(0xffa9b5bd.toInt(), 0xff152109.toInt())))
            setOnClickListener { setReading(camera.run == null) }
        }
        controls.addView(play)
        focusButton = Button(this).apply {
            text = "Навести фокус"
            isAllCaps = false
            setOnClickListener {
                val (code, response) = focus()
                val message = if (code == 202) "Наводим фокус…" else
                    response.optJSONObject("focus")?.optString("message") ?: "Фокус пока недоступен"
                Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
            }
        }
        controls.addView(focusButton)
        remoteButton = Button(this).apply {
            text = "Настройка с ПК"
            isAllCaps = false
            setOnClickListener { remoteSettings() }
        }
        controls.addView(remoteButton)
        lastLine = TextView(this).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(0xffc7fa67.toInt())
        }
        controls.addView(lastLine)
        setContentView(panel)
        ViewCompat.setOnApplyWindowInsetsListener(panel) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + .5f).toInt()
}

