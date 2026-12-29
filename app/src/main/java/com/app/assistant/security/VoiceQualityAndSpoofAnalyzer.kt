package com.app.assistant.security

import com.app.assistant.domain.AudioQualityReport
import com.app.assistant.domain.SpoofCheckReport
import java.security.MessageDigest
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure Kotlin audio quality validator and acoustic anti-replay / basic liveness analyzer.
 *
 * Honesty note: [analyzeSpoofAndReplay] performs deterministic signal-level heuristics
 * (exact waveform hash replay, near-duplicate embedding replay, zero-crossing variance,
 * frame-energy modulation, and spectral flatness). It is NOT a certified neural deepfake /
 * ASVspoof Presentation Attack Detection (PAD) model.
 */
object VoiceQualityAndSpoofAnalyzer {

    private const val MIN_DURATION_MS = 1200L
    private const val MAX_DURATION_MS = 12_000L
    private const val MIN_RMS_ENERGY = 0.015f
    private const val MAX_CLIPPING_RATIO = 0.05f
    private const val MIN_ESTIMATED_SNR_DB = 8.0f
    private const val MIN_ACTIVE_FRAME_RATIO = 0.20f
    private const val CLIPPING_THRESHOLD = 0.985f

    const val DUPLICATE_EMBEDDING_REPLAY_THRESHOLD = 0.992f

    private val PROBE_FREQUENCIES_HZ = floatArrayOf(
        180f, 300f, 450f, 650f, 900f, 1250f, 1700f, 2300f, 3100f, 4200f, 5600f, 6800f
    )

    fun analyzeQuality(
        samples: FloatArray,
        sampleRate: Int = 16000
    ): AudioQualityReport {
        if (samples.isEmpty() || sampleRate <= 0) {
            return AudioQualityReport(
                isAcceptable = false,
                durationMs = 0L,
                rmsEnergy = 0f,
                peakAmplitude = 0f,
                estimatedSnrDb = 0f,
                clippingRatio = 0f,
                rejectionReason = "No audio captured."
            )
        }

        val durationMs = (samples.size.toLong() * 1000L) / sampleRate.toLong()
        var sumSq = 0.0
        var peak = 0f
        var clippedCount = 0

        for (s in samples) {
            if (!s.isFinite()) {
                return AudioQualityReport(
                    isAcceptable = false,
                    durationMs = durationMs,
                    rmsEnergy = 0f,
                    peakAmplitude = 0f,
                    estimatedSnrDb = 0f,
                    clippingRatio = 0f,
                    rejectionReason = "Invalid audio samples detected."
                )
            }
            val a = abs(s)
            if (a > peak) peak = a
            if (a >= CLIPPING_THRESHOLD) clippedCount++
            sumSq += s.toDouble() * s.toDouble()
        }

        val rms = sqrt(sumSq / samples.size).toFloat()
        val clippingRatio = clippedCount.toFloat() / samples.size.toFloat()

        val frameSize = (sampleRate * 0.025f).toInt().coerceAtLeast(160) // 25 ms frames
        val frameRmsList = mutableListOf<Float>()
        var offset = 0
        while (offset + frameSize <= samples.size) {
            var frameSumSq = 0.0
            for (i in offset until offset + frameSize) {
                val v = samples[i].toDouble()
                frameSumSq += v * v
            }
            frameRmsList.add(sqrt(frameSumSq / frameSize).toFloat())
            offset += frameSize
        }

        val sortedRms = frameRmsList.sorted()
        val estimatedSnrDb = if (sortedRms.size >= 4) {
            val p10 = sortedRms[(sortedRms.size * 0.10f).toInt().coerceIn(0, sortedRms.lastIndex)].coerceAtLeast(1e-5f)
            val p90 = sortedRms[(sortedRms.size * 0.90f).toInt().coerceIn(0, sortedRms.lastIndex)].coerceAtLeast(1e-5f)
            (20.0 * log10((p90 / p10).toDouble())).toFloat().coerceIn(0f, 60f)
        } else {
            0f
        }

        val peakFrameRms = sortedRms.lastOrNull() ?: 0f
        val activeThreshold = maxOf(0.012f, peakFrameRms * 0.12f)
        val activeFrameCount = frameRmsList.count { it >= activeThreshold }
        val activeRatio = if (frameRmsList.isNotEmpty()) activeFrameCount.toFloat() / frameRmsList.size else 0f

        val rejectionReason = when {
            durationMs < MIN_DURATION_MS -> "Recording is too short (${durationMs} ms). Speak for at least 1.5 seconds."
            durationMs > MAX_DURATION_MS -> "Recording is too long (${durationMs / 1000} s). Keep phrases under 12 seconds."
            rms < MIN_RMS_ENERGY -> "Audio is too quiet. Speak closer to the microphone."
            clippingRatio > MAX_CLIPPING_RATIO -> "Audio is clipping/distorted. Speak slightly farther from the mic."
            activeRatio < MIN_ACTIVE_FRAME_RATIO -> "Not enough clear speech detected. Please speak the full phrase."
            estimatedSnrDb < MIN_ESTIMATED_SNR_DB -> "Background noise is too high (est. SNR ${estimatedSnrDb.toInt()} dB). Move to a quieter spot."
            else -> null
        }

        return AudioQualityReport(
            isAcceptable = rejectionReason == null,
            durationMs = durationMs,
            rmsEnergy = rms,
            peakAmplitude = peak,
            estimatedSnrDb = estimatedSnrDb,
            clippingRatio = clippingRatio,
            rejectionReason = rejectionReason
        )
    }

    /**
     * Computes a SHA-256 digest over quantized 16-bit PCM samples for exact-replay blocking.
     */
    fun computeWaveformSha256(samples: FloatArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val chunk = ByteArray(2)
        for (s in samples) {
            val pcm = (s * 32767f).toInt().coerceIn(-32768, 32767)
            chunk[0] = (pcm and 0xff).toByte()
            chunk[1] = ((pcm shr 8) and 0xff).toByte()
            digest.update(chunk)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun analyzeSpoofAndReplay(
        samples: FloatArray,
        sampleRate: Int = 16000,
        sensitivity: Float = 0.55f,
        recentWaveformHashes: Set<String> = emptySet(),
        waveformHash: String = computeWaveformSha256(samples)
    ): SpoofCheckReport {
        if (samples.isEmpty() || sampleRate <= 0) {
            return SpoofCheckReport(
                passed = false,
                livenessScore = 0f,
                zeroCrossingVariance = 0f,
                spectralFlatness = 1f,
                isDuplicateReplay = false,
                reason = "No audio available for liveness check."
            )
        }

        if (waveformHash in recentWaveformHashes) {
            return SpoofCheckReport(
                passed = false,
                livenessScore = 0f,
                zeroCrossingVariance = 0f,
                spectralFlatness = 0f,
                isDuplicateReplay = true,
                reason = "Exact audio replay detected. Please speak live."
            )
        }

        val frameSize = (sampleRate * 0.025f).toInt().coerceAtLeast(160) // 25 ms
        val frameRms = mutableListOf<Float>()
        val zcrValues = mutableListOf<Float>()
        val activeFrameStarts = mutableListOf<Int>()

        var offset = 0
        while (offset + frameSize <= samples.size) {
            var sumSq = 0.0
            var crossings = 0
            for (i in offset until offset + frameSize) {
                val cur = samples[i]
                sumSq += cur.toDouble() * cur.toDouble()
                if (i > offset) {
                    val prev = samples[i - 1]
                    if ((cur >= 0f && prev < 0f) || (cur < 0f && prev >= 0f)) {
                        crossings++
                    }
                }
            }
            val rms = sqrt(sumSq / frameSize).toFloat()
            frameRms.add(rms)
            if (rms >= 0.015f) {
                zcrValues.add(crossings.toFloat() / frameSize.toFloat())
                activeFrameStarts.add(offset)
            }
            offset += frameSize
        }

        if (zcrValues.size < 4) {
            return SpoofCheckReport(
                passed = false,
                livenessScore = 0.1f,
                zeroCrossingVariance = 0f,
                spectralFlatness = 1f,
                isDuplicateReplay = false,
                reason = "Insufficient active speech frames for liveness verification."
            )
        }

        val zcrMean = zcrValues.average().toFloat()
        val zcrVariance = zcrValues.map { (it - zcrMean) * (it - zcrMean) }.average().toFloat()

        val activeRms = activeFrameStarts.mapIndexed { idx, start ->
            var s = 0.0
            for (i in start until start + frameSize) s += samples[i].toDouble() * samples[i].toDouble()
            sqrt(s / frameSize).toFloat()
        }
        val rmsMean = activeRms.average().toFloat().coerceAtLeast(1e-6f)
        val rmsStd = sqrt(activeRms.map { (it - rmsMean) * (it - rmsMean) }.average()).toFloat()
        val energyCv = rmsStd / rmsMean

        // Estimate spectral flatness on up to 12 evenly spaced active frames using Goertzel-like band energy.
        // Measure full-band flatness (catches white noise) and core voice-band flatness (avoids false
        // rejections on warm vowels or band-limited headset microphones with little energy above 3.1 kHz).
        val fullFlatnessSamples = mutableListOf<Float>()
        val voiceFlatnessSamples = mutableListOf<Float>()
        val stride = (activeFrameStarts.size / 12).coerceAtLeast(1)
        var fi = 0
        while (fi < activeFrameStarts.size && fullFlatnessSamples.size < 12) {
            fullFlatnessSamples.add(
                computeBandFlatness(samples, activeFrameStarts[fi], frameSize, sampleRate, maxProbeHz = 7000f)
            )
            voiceFlatnessSamples.add(
                computeBandFlatness(samples, activeFrameStarts[fi], frameSize, sampleRate, maxProbeHz = 3200f)
            )
            fi += stride
        }
        val spectralFlatness = if (fullFlatnessSamples.isNotEmpty()) fullFlatnessSamples.average().toFloat() else 1f
        val voiceBandFlatness = if (voiceFlatnessSamples.isNotEmpty()) voiceFlatnessSamples.average().toFloat() else 1f

        val clampedSensitivity = sensitivity.coerceIn(0.20f, 0.90f)
        val minZcrVariance = 0.00025f + clampedSensitivity * 0.0008f
        val minEnergyCv = 0.08f + clampedSensitivity * 0.10f
        val maxFlatness = 0.78f - clampedSensitivity * 0.16f
        val minFlatness = 0.015f

        val zcrScore = ((zcrVariance / 0.004f).coerceIn(0f, 1f))
        val modulationScore = ((energyCv / 0.45f).coerceIn(0f, 1f))
        val spectralScore = when {
            voiceBandFlatness < minFlatness -> 0.05f
            spectralFlatness > maxFlatness -> 0.10f
            else -> 1f - (abs(voiceBandFlatness - 0.25f) / 0.55f).coerceIn(0f, 0.7f)
        }
        val livenessScore = (0.35f * zcrScore + 0.30f * modulationScore + 0.35f * spectralScore).coerceIn(0f, 1f)

        val reason = when {
            zcrVariance < minZcrVariance -> "Synthetic or flat tone detected (low zero-crossing variance)."
            energyCv < minEnergyCv -> "Unnaturally flat audio envelope detected (possible static playback or tone)."
            voiceBandFlatness < minFlatness -> "Narrow-band tone detected; expected natural voice spectrum."
            spectralFlatness > maxFlatness -> "Noise-like flat spectrum detected; rejected by anti-spoof filter."
            livenessScore < (0.28f + clampedSensitivity * 0.22f) -> "Audio failed acoustic liveness check. Please speak naturally."
            else -> null
        }

        return SpoofCheckReport(
            passed = reason == null,
            livenessScore = livenessScore,
            zeroCrossingVariance = zcrVariance,
            spectralFlatness = spectralFlatness,
            isDuplicateReplay = false,
            reason = reason
        )
    }

    private fun computeBandFlatness(
        samples: FloatArray,
        start: Int,
        length: Int,
        sampleRate: Int,
        maxProbeHz: Float
    ): Float {
        val usableLimit = minOf(maxProbeHz, sampleRate * 0.45f)
        val freqs = PROBE_FREQUENCIES_HZ.filter { it <= usableLimit }
        if (freqs.isEmpty()) return 0f
        val bandPowers = DoubleArray(freqs.size)
        for (b in freqs.indices) {
            val freq = freqs[b].toDouble()
            val omega = 2.0 * PI * freq / sampleRate.toDouble()
            val coeff = 2.0 * cos(omega)
            var s1 = 0.0
            var s2 = 0.0
            for (i in 0 until length) {
                // Hann window reduces spectral leakage
                val win = 0.5 * (1.0 - cos(2.0 * PI * i / (length - 1).coerceAtLeast(1)))
                val x = samples[start + i].toDouble() * win
                val s0 = x + coeff * s1 - s2
                s2 = s1
                s1 = s0
            }
            val power = s1 * s1 + s2 * s2 - coeff * s1 * s2
            bandPowers[b] = power.coerceAtLeast(1e-12)
        }
        val arithmeticMean = bandPowers.average().coerceAtLeast(1e-12)
        val floor = arithmeticMean * 1e-4
        val logSum = bandPowers.sumOf { ln(maxOf(it, floor)) }
        val geometricMean = exp(logSum / bandPowers.size)
        return (geometricMean / arithmeticMean).toFloat().coerceIn(0f, 1f)
    }
}
