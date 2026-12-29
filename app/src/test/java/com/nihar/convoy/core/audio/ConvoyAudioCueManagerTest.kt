package com.nihar.convoy.core.audio

import android.media.AudioAttributes
import android.media.AudioManager
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConvoyAudioCueManagerTest {

    private class FakeFocusController(var grantFocus: Boolean = true) : AudioFocusController {
        val requests = mutableListOf<AudioFocusConfig>()
        var abandonCalls = 0

        override fun requestFocus(config: AudioFocusConfig): Boolean {
            requests.add(config)
            return grantFocus
        }

        override fun abandonFocus() {
            abandonCalls += 1
        }
    }

    private class FakeTonePlayer : CueTonePlayer {
        val playedCues = mutableListOf<ConvoyCueType>()
        val callbacks = mutableListOf<() -> Unit>()
        var stopCalls = 0

        override fun play(cueType: ConvoyCueType, config: AudioFocusConfig, onComplete: () -> Unit) {
            playedCues.add(cueType)
            callbacks.add(onComplete)
        }

        override fun stop() {
            stopCalls += 1
        }
    }

    @Test
    fun usesTransientMayDuckAndNavigationGuidanceUsageWithoutSco() = runTest {
        val focus = FakeFocusController()
        val player = FakeTonePlayer()
        val manager = ConvoyAudioCueManager(focus, player, backgroundScope)

        val started = manager.playCue(ConvoyCueType.SIGNAL_HAZARD)
        assertTrue(started)
        assertEquals(1, focus.requests.size)
        val cfg = focus.requests.first()
        assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, cfg.focusGain)
        assertEquals(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE, cfg.usage)
        assertEquals(AudioAttributes.CONTENT_TYPE_SONIFICATION, cfg.contentType)
        assertNotEquals(AudioAttributes.USAGE_VOICE_COMMUNICATION, cfg.usage)
    }

    @Test
    fun watchdogReleasesFocusAndStopsPlayerAfter2000ms() = runTest {
        val focus = FakeFocusController()
        val player = FakeTonePlayer()
        val manager = ConvoyAudioCueManager(focus, player, backgroundScope)

        assertTrue(manager.playCue(ConvoyCueType.SIGNAL_FUEL))
        assertTrue(manager.isPlaying.value)

        advanceTimeBy(1_999L)
        runCurrent()
        assertEquals(0, focus.abandonCalls)
        assertEquals(0, player.stopCalls)

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(1, focus.abandonCalls)
        assertEquals(1, player.stopCalls)
        assertFalse(manager.isPlaying.value)
    }

    @Test
    fun normalCompletionReleasesFocusEarlyAndCancelsWatchdog() = runTest {
        val focus = FakeFocusController()
        val player = FakeTonePlayer()
        val manager = ConvoyAudioCueManager(focus, player, backgroundScope)

        assertTrue(manager.playCue(ConvoyCueType.SIGNAL_WAIT))
        advanceTimeBy(250L)
        runCurrent()

        player.callbacks.first().invoke()
        assertEquals(1, focus.abandonCalls)
        assertFalse(manager.isPlaying.value)

        // Advancing past 2000ms must not double-abandon focus
        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(1, focus.abandonCalls)
    }

    @Test
    fun staleCompletionDoesNotAbandonNewerCueFocus() = runTest {
        val focus = FakeFocusController()
        val player = FakeTonePlayer()
        val manager = ConvoyAudioCueManager(focus, player, backgroundScope)

        assertTrue(manager.playCue(ConvoyCueType.SIGNAL_FUEL))
        assertTrue(manager.playCue(ConvoyCueType.SIGNAL_STOP))
        assertEquals(1, focus.abandonCalls) // abandoning first cue when replaced

        // First cue's stale callback fires late — must NOT touch second cue's focus
        player.callbacks[0].invoke()
        assertEquals(1, focus.abandonCalls)
        assertTrue(manager.isPlaying.value)

        // Second cue finishes cleanly
        player.callbacks[1].invoke()
        assertEquals(2, focus.abandonCalls)
        assertFalse(manager.isPlaying.value)
    }

    @Test
    fun muteToggleSuppressesNewCuesAndStopsActiveCue() = runTest {
        val focus = FakeFocusController()
        val player = FakeTonePlayer()
        val manager = ConvoyAudioCueManager(focus, player, backgroundScope)

        assertTrue(manager.playCue(ConvoyCueType.CONNECTED))
        assertTrue(manager.toggleMute())
        assertTrue(manager.isMuted.value)
        assertEquals(1, focus.abandonCalls)
        assertEquals(1, player.stopCalls)
        assertFalse(manager.isPlaying.value)

        assertFalse(manager.playCue(ConvoyCueType.SIGNAL_HAZARD))
        assertEquals(1, focus.requests.size) // no new focus request while muted
    }
}
