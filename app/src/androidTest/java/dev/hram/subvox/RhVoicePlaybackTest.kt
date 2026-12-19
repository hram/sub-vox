package dev.hram.subvox

import android.media.AudioManager
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class RhVoicePlaybackTest {
    @Test
    fun sendsRussianTextToRhVoiceAndStartsPlayback() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val initialized = CountDownLatch(1)
        val state = AtomicReference<RhVoiceSpeaker.State>()
        val error = AtomicReference<String>()
        lateinit var speaker: RhVoiceSpeaker
        instrumentation.runOnMainSync {
            speaker = RhVoiceSpeaker(context, {
                if (it != RhVoiceSpeaker.State.LOADING) {
                    state.set(it)
                    initialized.countDown()
                }
            }, error::set)
            speaker.connect()
        }
        try {
            assertTrue("RHVoice did not complete initialization", initialized.await(12, TimeUnit.SECONDS))
            assertEquals(RhVoiceSpeaker.State.READY, state.get())

            val audio = context.getSystemService(AudioManager::class.java)
            assumeTrue("Pause other audio before running the playback test", !audio.isMusicActive)
            instrumentation.runOnMainSync {
                assertTrue(speaker.speak("Проверка озвучки. Мы уже почти дома. Ключи лежат в верхнем ящике."))
            }
            val until = SystemClock.elapsedRealtime() + 8_000
            while (!audio.isMusicActive && error.get() == null && SystemClock.elapsedRealtime() < until) {
                Thread.sleep(25)
            }
            assertNull(error.get())
            assertTrue("RHVoice did not start playing audio", audio.isMusicActive)
        } finally {
            instrumentation.runOnMainSync { speaker.close() }
        }
    }
}
