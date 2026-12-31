package com.frmln.camera.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.SystemClock
import com.frmln.camera.R
import com.frmln.camera.ui.FramelineRatio
import java.util.concurrent.ConcurrentHashMap

enum class MechanicalCue {
    SHUTTER,
    MODULE_CLICK,
    DIAL_TICK,
    DISCARD,
    DRAWER_LATCH,
    RATIO_1_1,
    RATIO_7_6,
    RATIO_4_3,
    RATIO_3_2,
    RATIO_16_9,
    RATIO_2_1,
}

object MechanicalAudioMapper {
    fun cueForRatio(ratio: FramelineRatio): MechanicalCue =
        when (ratio) {
            FramelineRatio.ONE_ONE -> MechanicalCue.RATIO_1_1
            FramelineRatio.SEVEN_SIX -> MechanicalCue.RATIO_7_6
            FramelineRatio.FOUR_THREE -> MechanicalCue.RATIO_4_3
            FramelineRatio.THREE_TWO -> MechanicalCue.RATIO_3_2
            FramelineRatio.SIXTEEN_NINE -> MechanicalCue.RATIO_16_9
            FramelineRatio.TWO_ONE -> MechanicalCue.RATIO_2_1
        }

    fun volumeFor(
        cue: MechanicalCue,
        boundary: Boolean = false,
    ): Float =
        when {
            cue == MechanicalCue.DIAL_TICK && !boundary -> DIAL_TICK_VOLUME
            else -> FULL_VOLUME
        }

    private const val DIAL_TICK_VOLUME = 0.55f
    private const val FULL_VOLUME = 1.0f
}

/**
 * Low-latency SoundPool engine playing synthesized FRMLN mechanical impulses.
 * Non-blocking on main thread after preload; tracks loaded IDs and throttles rapid dial ticks.
 */
class MechanicalAudioEngine(context: Context) : AutoCloseable {
    private val preferences = context.getSharedPreferences("audio", Context.MODE_PRIVATE)
    private val pool: SoundPool =
        SoundPool.Builder()
            .setMaxStreams(MAX_STREAMS)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .build()

    private val soundIds = HashMap<MechanicalCue, Int>(MechanicalCue.entries.size)
    private val loaded = ConcurrentHashMap.newKeySet<Int>()
    private val lastStream = ConcurrentHashMap<MechanicalCue, Int>()

    @Volatile private var lastDialTickMs = 0L

    @Volatile private var closed = false

    init {
        pool.setOnLoadCompleteListener { _, sampleId, status ->
            if (status == 0) {
                loaded.add(sampleId)
            }
        }
        val app = context.applicationContext
        val mapping =
            mapOf(
                MechanicalCue.SHUTTER to R.raw.frmln_shutter,
                MechanicalCue.MODULE_CLICK to R.raw.frmln_module_click,
                MechanicalCue.DIAL_TICK to R.raw.frmln_dial_tick,
                MechanicalCue.DISCARD to R.raw.frmln_discard,
                MechanicalCue.DRAWER_LATCH to R.raw.frmln_drawer_latch,
                MechanicalCue.RATIO_1_1 to R.raw.frmln_ratio_1_1,
                MechanicalCue.RATIO_7_6 to R.raw.frmln_ratio_7_6,
                MechanicalCue.RATIO_4_3 to R.raw.frmln_ratio_4_3,
                MechanicalCue.RATIO_3_2 to R.raw.frmln_ratio_3_2,
                MechanicalCue.RATIO_16_9 to R.raw.frmln_ratio_16_9,
                MechanicalCue.RATIO_2_1 to R.raw.frmln_ratio_2_1,
            )
        mapping.forEach { (cue, resId) ->
            soundIds[cue] = pool.load(app, resId, 1)
        }
    }

    fun play(
        cue: MechanicalCue,
        boundary: Boolean = false,
    ) {
        if (!preferences.getBoolean("effects", true)) return
        val soundId = soundIds[cue]
        if (soundId == null || !isReadyToPlay(soundId, cue, boundary)) return
        lastStream[cue]?.let { pool.stop(it) }
        val vol = MechanicalAudioMapper.volumeFor(cue, boundary)
        val streamId = pool.play(soundId, vol, vol, 1, 0, 1.0f)
        if (streamId != 0) {
            lastStream[cue] = streamId
        }
    }

    private fun isReadyToPlay(
        soundId: Int,
        cue: MechanicalCue,
        boundary: Boolean,
    ): Boolean = !closed && loaded.contains(soundId) && !isThrottled(cue, boundary)

    private fun isThrottled(
        cue: MechanicalCue,
        boundary: Boolean,
    ): Boolean {
        if (cue != MechanicalCue.DIAL_TICK || boundary) return false
        val now = SystemClock.elapsedRealtime()
        val throttled = now - lastDialTickMs < DIAL_THROTTLE_MS
        if (!throttled) {
            lastDialTickMs = now
        }
        return throttled
    }

    fun playRatio(ratio: FramelineRatio) {
        play(MechanicalAudioMapper.cueForRatio(ratio))
    }

    override fun close() {
        if (closed) return
        closed = true
        loaded.clear()
        lastStream.clear()
        pool.release()
    }

    private companion object {
        const val MAX_STREAMS = 6
        const val DIAL_THROTTLE_MS = 25L
    }
}
