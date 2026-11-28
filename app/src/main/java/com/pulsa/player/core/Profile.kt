package com.pulsa.player.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream

object Profile {
    private const val FILE = "pulsa_profile"
    private const val MAX_DIM = 320
    private const val MAX_STATUS = 80

    data class Backup(val nick: String?, val status: String?, val photoB64: String?)

    private fun prefs(context: Context) =
        DataStorePreferences.preferences(context, FILE)

    fun nick(context: Context): String =
        prefs(context).getString("nick", "") ?: ""

    fun setNick(context: Context, value: String) {
        prefs(context).edit().putString("nick", value.trim()).apply()
    }

    fun status(context: Context): String =
        prefs(context).getString("status", "") ?: ""

    fun setStatus(context: Context, value: String) {
        val status = value.trim().take(MAX_STATUS)
        prefs(context).edit().apply {
            if (status.isEmpty()) remove("status") else putString("status", status)
        }.apply()
    }

    fun hasPhoto(context: Context): Boolean =
        prefs(context).getString("photo_b64", null) != null

    fun setPhoto(context: Context, bitmap: Bitmap) {
        val scaled = scaleDown(bitmap)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.PNG, 90, out)
        val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        prefs(context).edit().putString("photo_b64", b64).apply()
    }

    fun clearPhoto(context: Context) {
        prefs(context).edit().remove("photo_b64").apply()
    }

    fun getPhoto(context: Context): Bitmap? {
        val b64 = photoBase64(context) ?: return null
        return runCatching {
            val bytes = Base64.decode(b64, Base64.NO_WRAP)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }.getOrNull()
    }

    fun photoBase64(context: Context): String? =
        prefs(context).getString("photo_b64", null)

    fun exportBackup(nick: String, status: String, photoB64: String?): JSONObject =
        JSONObject().put("nick", nick.trim()).apply {
            val cleanStatus = status.trim().take(MAX_STATUS)
            if (cleanStatus.isNotEmpty()) put("status", cleanStatus)
            if (!photoB64.isNullOrBlank()) put("photo_b64", photoB64)
        }

    fun importBackup(root: JSONObject): Backup? {
        val block = root.optJSONObject("profile") ?: return null
        val nick = if (block.has("nick")) block.optString("nick", "").trim() else null
        val status = if (block.has("status")) {
            block.optString("status", "").trim().take(MAX_STATUS).ifEmpty { null }
        } else null
        val photo = block.optString("photo_b64", "").ifBlank { null }
        if (nick == null && status == null && photo == null) return null
        return Backup(nick, status, photo)
    }

    fun applyBackup(context: Context, backup: Backup) {
        prefs(context).edit().apply {
            backup.nick?.let { putString("nick", it) }
            backup.status?.let { putString("status", it) }
            backup.photoB64?.let { putString("photo_b64", it) }
        }.apply()
    }

    private fun scaleDown(source: Bitmap): Bitmap {
        val maxDim = MAX_DIM
        val maxOfBoth = maxOf(source.width, source.height)
        if (maxOfBoth <= maxDim) return source
        val scale = maxDim.toFloat() / maxOfBoth
        val newW = (source.width * scale).toInt().coerceAtLeast(1)
        val newH = (source.height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, newW, newH, true)
    }
}
