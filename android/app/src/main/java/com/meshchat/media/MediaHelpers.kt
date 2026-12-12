package com.meshchat.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Compresses selected gallery images to compact JPEG bytes (<= 200 KB) for fast
 * end-to-end encrypted Bluetooth multi-hop transmission.
 */
object ImageCompressor {
    fun compressUriToJpeg(context: Context, uri: Uri, maxDim: Int = 720, maxBytes: Int = 80_000): ByteArray? {
        val raw = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
        val original = BitmapFactory.decodeByteArray(raw, 0, raw.size) ?: return null
        val scale = minOf(1f, maxDim.toFloat() / maxOf(original.width, original.height).toFloat())
        val scaled = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                original,
                (original.width * scale).toInt().coerceAtLeast(1),
                (original.height * scale).toInt().coerceAtLeast(1),
                true,
            )
        } else {
            original
        }

        var quality = 78
        val out = ByteArrayOutputStream()
        do {
            out.reset()
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
            quality -= 12
        } while (out.size() > maxBytes && quality >= 24)

        if (scaled !== original) scaled.recycle()
        original.recycle()
        return out.toByteArray()
    }
}

/**
 * Records compact AAC/M4A voice notes and plays decrypted received voice notes.
 */
class VoiceNoteManager(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var currentFile: File? = null
    private var player: MediaPlayer? = null

    fun startRecording(): Boolean {
        stopRecordingAndReadBytes()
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
            true
        }.getOrElse {
            runCatching { rec.release() }
            false
        }
    }

    fun stopRecordingAndReadBytes(): ByteArray? {
        val rec = recorder ?: return null
        recorder = null
        val file = currentFile
        currentFile = null
        runCatching { rec.stop() }
        runCatching { rec.release() }
        if (file == null || !file.exists()) return null
        val bytes = runCatching { file.readBytes() }.getOrNull()
        runCatching { file.delete() }
        return bytes?.takeIf { it.size in 128..450_000 }
    }

    fun playVoiceBytes(bytes: ByteArray) {
        stopPlayback()
        val tmp = File(context.cacheDir, "play_${System.currentTimeMillis()}.m4a")
        runCatching {
            tmp.writeBytes(bytes)
            val mp = MediaPlayer().apply {
                setDataSource(tmp.absolutePath)
                setOnCompletionListener {
                    it.release()
                    runCatching { tmp.delete() }
                }
                prepare()
                start()
            }
            player = mp
        }
    }

    fun stopPlayback() {
        player?.let {
            runCatching { it.stop() }
            runCatching { it.release() }
        }
        player = null
    }
}
