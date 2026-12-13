package com.meshchat.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.meshchat.ui.state.ChatMessageUiModel
import com.meshchat.ui.state.MediaKindUi
import com.meshchat.ui.state.MessageDeliveryState
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class LoadedChatHistory(
    val messages: List<ChatMessageUiModel>,
    val unreadCounts: Map<String, Int>,
    val knownPeerNames: Map<String, String>,
)

/**
 * Hardware-backed Android Keystore (AES-256-GCM) encrypted local persistence for chat messages,
 * photos, voice notes, delivery ticks, unread counts, and known peer names.
 * Survives app minimize, force-close, and phone reboot while keeping plaintext off disk.
 */
class ChatHistoryStore(context: Context) {

    companion object {
        private const val KEY_ALIAS = "meshchat_history_master_key_v1"
        private const val MAX_PERSISTED_MESSAGES = 400
    }

    private val rootDir = File(context.filesDir, "mesh_history").apply { mkdirs() }
    private val mediaDir = File(rootDir, "media").apply { mkdirs() }
    private val indexFile = File(rootDir, "chats.enc")

    fun saveMedia(messageIdHex: String, bytes: ByteArray) {
        if (bytes.isEmpty()) return
        runCatching {
            val target = File(mediaDir, "${safeId(messageIdHex)}.enc")
            if (target.exists()) return
            val encrypted = encryptBytes(bytes)
            val tmp = File(mediaDir, "${safeId(messageIdHex)}.tmp")
            tmp.writeBytes(encrypted)
            if (!tmp.renameTo(target)) {
                target.writeBytes(encrypted)
                tmp.delete()
            }
        }
    }

    fun loadMedia(messageIdHex: String): ByteArray? = runCatching {
        val file = File(mediaDir, "${safeId(messageIdHex)}.enc")
        if (!file.exists()) return@runCatching null
        decryptBytes(file.readBytes())
    }.getOrNull()

    fun saveIndex(
        messages: List<ChatMessageUiModel>,
        unreadCounts: Map<String, Int>,
        knownPeerNames: Map<String, String>,
    ) {
        runCatching {
            val trimmed = if (messages.size > MAX_PERSISTED_MESSAGES) {
                messages.takeLast(MAX_PERSISTED_MESSAGES)
            } else {
                messages
            }
            val retainedIds = trimmed.map { safeId(it.messageIdHex) }.toSet()

            val msgArr = JSONArray()
            for (m in trimmed) {
                msgArr.put(
                    JSONObject().apply {
                        put("id", m.messageIdHex)
                        put("chatId", m.chatId)
                        put("sender", m.senderName)
                        put("kind", m.kind.name)
                        put("text", m.text)
                        put("hasMedia", m.mediaBytes != null)
                        put("durMs", m.mediaDurationMs)
                        put("out", m.isOutgoing)
                        put("grp", m.isGroup)
                        put("ts", m.timestampMs)
                        put("status", m.status.name)
                        put("hops", m.hops)
                    }
                )
            }

            val unreadObj = JSONObject()
            for ((k, v) in unreadCounts) {
                if (v > 0) unreadObj.put(k, v)
            }

            val peersObj = JSONObject()
            for ((k, v) in knownPeerNames) {
                if (v.isNotBlank()) peersObj.put(k, v)
            }

            val root = JSONObject().apply {
                put("v", 1)
                put("messages", msgArr)
                put("unread", unreadObj)
                put("peers", peersObj)
            }

            val encrypted = encryptBytes(root.toString().toByteArray(Charsets.UTF_8))
            val tmp = File(rootDir, "chats.tmp")
            tmp.writeBytes(encrypted)
            if (!tmp.renameTo(indexFile)) {
                indexFile.writeBytes(encrypted)
                tmp.delete()
            }

            // Prune orphaned media files from evicted old messages
            mediaDir.listFiles()?.forEach { f ->
                val base = f.name.removeSuffix(".enc")
                if (f.name.endsWith(".enc") && base !in retainedIds) {
                    f.delete()
                }
            }
        }
    }

    fun load(): LoadedChatHistory {
        if (!indexFile.exists()) {
            return LoadedChatHistory(emptyList(), emptyMap(), emptyMap())
        }
        return runCatching {
            val plain = decryptBytes(indexFile.readBytes())
            val root = JSONObject(String(plain, Charsets.UTF_8))

            val messages = ArrayList<ChatMessageUiModel>()
            val msgArr = root.optJSONArray("messages") ?: JSONArray()
            for (i in 0 until msgArr.length()) {
                val o = msgArr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                val chatId = o.optString("chatId")
                if (id.isEmpty() || chatId.isEmpty()) continue
                val kind = runCatching { MediaKindUi.valueOf(o.optString("kind")) }.getOrDefault(MediaKindUi.TEXT)
                val status = runCatching { MessageDeliveryState.valueOf(o.optString("status")) }
                    .getOrDefault(MessageDeliveryState.RECEIVED)
                val hasMedia = o.optBoolean("hasMedia", false)
                val mediaBytes = if (hasMedia && kind != MediaKindUi.TEXT) loadMedia(id) else null
                messages.add(
                    ChatMessageUiModel(
                        messageIdHex = id,
                        chatId = chatId,
                        senderName = o.optString("sender", "Mesh User"),
                        kind = kind,
                        text = o.optString("text", ""),
                        mediaBytes = mediaBytes,
                        mediaDurationMs = o.optLong("durMs", 0L),
                        isOutgoing = o.optBoolean("out", false),
                        isGroup = o.optBoolean("grp", false),
                        timestampMs = o.optLong("ts", 0L),
                        status = status,
                        hops = o.optInt("hops", 0),
                    )
                )
            }

            val unread = HashMap<String, Int>()
            root.optJSONObject("unread")?.let { uObj ->
                val keys = uObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = uObj.optInt(k, 0)
                    if (v > 0) unread[k] = v
                }
            }

            val peers = HashMap<String, String>()
            root.optJSONObject("peers")?.let { pObj ->
                val keys = pObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = pObj.optString(k, "")
                    if (v.isNotBlank()) peers[k] = v
                }
            }

            LoadedChatHistory(messages, unread, peers)
        }.getOrDefault(LoadedChatHistory(emptyList(), emptyMap(), emptyMap()))
    }

    fun clearAll() {
        runCatching {
            mediaDir.listFiles()?.forEach { it.delete() }
            indexFile.delete()
            File(rootDir, "chats.tmp").delete()
        }
    }

    private fun safeId(raw: String): String =
        raw.filter { it.isLetterOrDigit() || it == '_' || it == '-' }.ifEmpty { "m" }

    private fun encryptBytes(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateMasterKey())
        val iv = cipher.iv // 12 bytes
        val ct = cipher.doFinal(plain)
        return ByteArray(1 + iv.size + ct.size).apply {
            this[0] = iv.size.toByte()
            System.arraycopy(iv, 0, this, 1, iv.size)
            System.arraycopy(ct, 0, this, 1 + iv.size, ct.size)
        }
    }

    private fun decryptBytes(blob: ByteArray): ByteArray {
        require(blob.size > 14) { "Corrupt encrypted blob" }
        val ivLen = blob[0].toInt() and 0xFF
        require(ivLen in 12..16 && blob.size > 1 + ivLen) { "Invalid IV length" }
        val iv = blob.copyOfRange(1, 1 + ivLen)
        val ct = blob.copyOfRange(1 + ivLen, blob.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateMasterKey(), GCMParameterSpec(128, iv))
        return cipher.doFinal(ct)
    }

    private fun getOrCreateMasterKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGen.init(spec)
        return keyGen.generateKey()
    }
}
