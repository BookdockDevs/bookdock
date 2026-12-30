package app.bookdock.android.data.device

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt
import org.json.JSONObject

data class LocalProfile(
    val displayName: String = "",
    val bio: String = "",
)

/**
 * Standalone profile used only while signed out, strictly matching iOS `LocalProfile.swift`.
 * Signing in clears this profile; signing out resets to the default standalone state.
 */
class LocalProfileStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("bookdock_local_profile", Context.MODE_PRIVATE)
    private val avatarFile = File(File(appContext.filesDir, "LocalProfile"), "avatar.jpg")

    fun load(): LocalProfile {
        val raw = prefs.getString(KEY_PROFILE, null) ?: return LocalProfile()
        return runCatching {
            val obj = JSONObject(raw)
            LocalProfile(
                displayName = obj.optString("displayName", ""),
                bio = obj.optString("bio", ""),
            )
        }.getOrDefault(LocalProfile())
    }

    fun save(profile: LocalProfile) {
        val json = JSONObject()
            .put("displayName", profile.displayName)
            .put("bio", profile.bio)
            .toString()
        prefs.edit().putString(KEY_PROFILE, json).apply()
    }

    fun loadAvatarBytes(): ByteArray? =
        if (avatarFile.isFile) runCatching { avatarFile.readBytes() }.getOrNull() else null

    fun saveAvatarBytes(rawData: ByteArray): ByteArray {
        val compressed = compressToMaxSide(rawData, MAX_AVATAR_SIDE_PX)
            ?: throw IllegalArgumentException("Invalid image data")
        avatarFile.parentFile?.mkdirs()
        val temp = File(avatarFile.parentFile, "avatar.tmp")
        temp.writeBytes(compressed)
        if (avatarFile.exists()) avatarFile.delete()
        if (!temp.renameTo(avatarFile)) {
            avatarFile.writeBytes(compressed)
            temp.delete()
        }
        return compressed
    }

    fun removeAvatar() {
        runCatching { avatarFile.delete() }
    }

    fun reset() {
        prefs.edit().remove(KEY_PROFILE).apply()
        removeAvatar()
    }

    companion object {
        private const val KEY_PROFILE = "bookdock.local.profile"
        const val MAX_AVATAR_SIDE_PX = 512

        fun compressToMaxSide(rawData: ByteArray, maxSide: Int = MAX_AVATAR_SIDE_PX): ByteArray? {
            if (rawData.isEmpty()) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawData, 0, rawData.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            val longest = max(bounds.outWidth, bounds.outHeight)
            while (longest / sample > maxSide * 2) sample *= 2
            val decoded = BitmapFactory.decodeByteArray(
                rawData,
                0,
                rawData.size,
                BitmapFactory.Options().apply { inSampleSize = sample },
            ) ?: return null
            val scaled = try {
                val curLongest = max(decoded.width, decoded.height)
                if (curLongest > maxSide) {
                    val ratio = maxSide.toFloat() / curLongest.toFloat()
                    val targetW = max(1, (decoded.width * ratio).roundToInt())
                    val targetH = max(1, (decoded.height * ratio).roundToInt())
                    Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also {
                        if (it !== decoded) decoded.recycle()
                    }
                } else {
                    decoded
                }
            } catch (t: Throwable) {
                decoded.recycle()
                throw t
            }
            return try {
                val out = ByteArrayOutputStream()
                if (!scaled.compress(Bitmap.CompressFormat.JPEG, 88, out)) null
                else out.toByteArray()
            } finally {
                scaled.recycle()
            }
        }
    }
}
