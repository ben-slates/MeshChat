package com.meshchat.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Safely decodes (including HEIC/WebP/large 50MP camera photos with EXIF rotation) and
 * compresses selected images to compact JPEG bytes (<= 32 KB) for reliable multi-hop BLE mesh delivery.
 */
object ImageCompressor {
    fun compressUriToJpeg(context: Context, uri: Uri, maxDim: Int = 640, maxBytes: Int = 32_000): ByteArray? {
        val decoded = decodeSampledBitmap(context, uri, maxDim) ?: return null

        var working = scaleToMaxDim(decoded, maxDim)
        if (working !== decoded) decoded.recycle()

        val out = ByteArrayOutputStream()
        // First pass: quality step-down
        for (pass in 0..1) {
            var quality = 80
            do {
                out.reset()
                working.compress(Bitmap.CompressFormat.JPEG, quality, out)
                quality -= 12
            } while (out.size() > maxBytes && quality >= 22)

            if (out.size() <= maxBytes || pass == 1) break

            // Second pass if still too large: downscale dimensions cleanly
            val smaller = scaleToMaxDim(working, (maxOf(working.width, working.height) * 0.7f).toInt().coerceAtLeast(240))
            if (smaller !== working) working.recycle()
            working = smaller
        }

        working.recycle()
        return out.toByteArray().takeIf { it.isNotEmpty() }
    }

    private fun decodeSampledBitmap(context: Context, uri: Uri, targetMaxDim: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val api28 = runCatching {
                val src = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = true
                    val maxSide = maxOf(info.size.width, info.size.height)
                    if (maxSide > targetMaxDim * 2) {
                        val sample = (maxSide / (targetMaxDim * 2)).coerceAtLeast(1)
                        decoder.setTargetSampleSize(sample)
                    }
                }
            }.getOrNull()
            if (api28 != null) return api28
        }

        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            var inSample = 1
            val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
            if (maxSide > targetMaxDim * 2) {
                while ((maxSide / (inSample * 2)) >= targetMaxDim) {
                    inSample *= 2
                }
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = inSample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            }
        }.getOrNull()
    }

    private fun scaleToMaxDim(src: Bitmap, maxDim: Int): Bitmap {
        val largest = maxOf(src.width, src.height)
        if (largest <= maxDim) return src
        val scale = maxDim.toFloat() / largest.toFloat()
        return Bitmap.createScaledBitmap(
            src,
            (src.width * scale).toInt().coerceAtLeast(1),
            (src.height * scale).toInt().coerceAtLeast(1),
            true,
        )
    }

    /** Creates a compact JPEG thumbnail (<= 10 KB) suitable for E2E encrypted BLE profile sync. */
    fun compressBytesToThumbnailJpeg(bytes: ByteArray, maxDim: Int = 180, maxBytes: Int = 10_000): ByteArray? = runCatching {
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@runCatching null
        var scaled = scaleToMaxDim(bmp, maxDim)
        if (scaled !== bmp) bmp.recycle()
        val out = ByteArrayOutputStream()
        var quality = 74
        do {
            out.reset()
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
            quality -= 12
        } while (out.size() > maxBytes && quality >= 22)
        if (out.size() > maxBytes) {
            val tiny = scaleToMaxDim(scaled, 112)
            if (tiny !== scaled) scaled.recycle()
            scaled = tiny
            out.reset()
            scaled.compress(Bitmap.CompressFormat.JPEG, 55, out)
        }
        scaled.recycle()
        out.toByteArray().takeIf { it.isNotEmpty() }
    }.getOrNull()
}

data class RecordedVoiceResult(
    val bytes: ByteArray,
    val durationMs: Long,
)

data class VoicePlaybackSnapshot(
    val playingMessageId: String? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
)

/**
 * Records compact AAC/M4A voice notes with live mic amplitude/duration telemetry,
 * and plays/pauses received/sent voice notes with live progress tracking.
 */
class VoiceNoteManager(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var currentFile: File? = null
    private var recordingStartMs: Long = 0L

    private var player: MediaPlayer? = null
    private var playingFile: File? = null
    private var activeMessageId: String? = null

    fun startRecording(): Boolean {
        cancelRecording()
        val file = File(context.cacheDir, "vn_${System.currentTimeMillis()}.m4a")
        val rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        return runCatching {
            rec.setAudioSource(MediaRecorder.AudioSource.MIC)
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            rec.setAudioSamplingRate(16_000)
            rec.setAudioEncodingBitRate(24_000)
            rec.setOutputFile(file.absolutePath)
            rec.prepare()
            rec.start()
            recorder = rec
            currentFile = file
            recordingStartMs = System.currentTimeMillis()
            true
        }.getOrElse {
            runCatching { rec.release() }
            runCatching { file.delete() }
            false
        }
    }

    fun currentAmplitudeNormalized(): Float {
        val amp = runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0)
        return (amp / 14_000f).coerceIn(0.08f, 1.0f)
    }

    fun recordingElapsedMs(): Long =
        if (recorder != null && recordingStartMs > 0L) (System.currentTimeMillis() - recordingStartMs).coerceAtLeast(0L) else 0L

    fun cancelRecording() {
        val rec = recorder
        recorder = null
        val file = currentFile
        currentFile = null
        recordingStartMs = 0L
        if (rec != null) {
            runCatching { rec.stop() }
            runCatching { rec.release() }
        }
        if (file != null) runCatching { file.delete() }
    }

    fun stopRecordingAndRead(): RecordedVoiceResult? {
        val rec = recorder ?: return null
        val elapsed = (System.currentTimeMillis() - recordingStartMs).coerceAtLeast(0L)
        recorder = null
        val file = currentFile
        currentFile = null
        recordingStartMs = 0L
        runCatching { rec.stop() }
        runCatching { rec.release() }
        if (file == null || !file.exists()) return null
        val bytes = runCatching { file.readBytes() }.getOrNull()
        val duration = measureDurationMs(bytes) ?: elapsed
        runCatching { file.delete() }
        val valid = bytes?.takeIf { it.size in 128..450_000 } ?: return null
        return RecordedVoiceResult(bytes = valid, durationMs = duration.coerceAtLeast(500L))
    }

    fun measureDurationMs(bytes: ByteArray?): Long? {
        if (bytes == null || bytes.size < 128) return null
        val tmp = File(context.cacheDir, "dur_${System.nanoTime()}.m4a")
        return runCatching {
            tmp.writeBytes(bytes)
            val mmr = MediaMetadataRetriever()
            mmr.setDataSource(tmp.absolutePath)
            val raw = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            mmr.release()
            raw?.toLongOrNull()
        }.getOrNull().also {
            runCatching { tmp.delete() }
        }
    }

    fun togglePlay(messageId: String, bytes: ByteArray, onFinished: () -> Unit) {
        val currentMp = player
        if (currentMp != null && activeMessageId == messageId) {
            runCatching {
                if (currentMp.isPlaying) {
                    currentMp.pause()
                } else {
                    currentMp.start()
                }
            }
            return
        }

        stopPlayback()
        val tmp = File(context.cacheDir, "play_${System.currentTimeMillis()}.m4a")
        runCatching {
            tmp.writeBytes(bytes)
            val mp = MediaPlayer().apply {
                setDataSource(tmp.absolutePath)
                setOnCompletionListener {
                    stopPlayback()
                    onFinished()
                }
                prepare()
                start()
            }
            player = mp
            playingFile = tmp
            activeMessageId = messageId
        }.onFailure {
            runCatching { tmp.delete() }
            stopPlayback()
        }
    }

    fun currentPlaybackSnapshot(): VoicePlaybackSnapshot {
        val mp = player ?: return VoicePlaybackSnapshot()
        return runCatching {
            VoicePlaybackSnapshot(
                playingMessageId = activeMessageId,
                isPlaying = mp.isPlaying,
                positionMs = mp.currentPosition.toLong().coerceAtLeast(0L),
                durationMs = mp.duration.toLong().coerceAtLeast(1L),
            )
        }.getOrDefault(VoicePlaybackSnapshot())
    }

    fun stopPlayback() {
        player?.let {
            runCatching { it.stop() }
            runCatching { it.release() }
        }
        player = null
        activeMessageId = null
        playingFile?.let { runCatching { it.delete() } }
        playingFile = null
    }
}
