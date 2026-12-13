package cn.partialy.pm.ui.credentialcontribution

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import cn.partialy.pm.share.ShareQrBitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object ContributionQrAlbumSaver {
    fun decode(value: String): Bitmap {
        require(value.length <= 350000 && Regex("^data:image/(png|jpeg|gif);base64,[A-Za-z0-9+/=]+$").matches(value)) { "二维码格式无效" }
        val bytes = Base64.decode(value.substringAfter(','), Base64.DEFAULT)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        require(bounds.outWidth in 1..2048 && bounds.outHeight in 1..2048) { "二维码尺寸无效" }
        return requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size)) { "二维码解析失败" }
    }

    fun decodeOrGenerate(qrImage: String?, qrUrl: String?): Bitmap = when {
        !qrImage.isNullOrBlank() -> decode(qrImage)
        !qrUrl.isNullOrBlank() -> ShareQrBitmapFactory.create(qrUrl, 640)
        else -> error("二维码内容为空")
    }

    suspend fun save(
        context: Context,
        image: String?,
        source: String,
        expiresAt: Long,
        qrUrl: String? = null,
    ) = withContext(Dispatchers.IO) {
        require(source in setOf("kg", "kg-lite", "wy", "qq") && expiresAt > System.currentTimeMillis()) { "二维码已过期" }
        val bitmap = decodeOrGenerate(image, qrUrl)
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "PM_Contribution_${source}_${System.currentTimeMillis()}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Pisa Music")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: error("无法创建相册图片")
        try {
            resolver.openOutputStream(uri)?.use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) } ?: error("无法写入相册")
            check(expiresAt > System.currentTimeMillis()) { "二维码已过期" }
            check(resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null) > 0)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        } finally {
            bitmap.recycle()
        }
    }
}
