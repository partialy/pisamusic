package cn.partialy.pm.ui.imageeditor

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContract

/**
 * 通用图片预览与编辑组件调用参数（支持单图/多图、裁剪、旋转、涂鸦、马赛克与可选原图开关）。
 * 业务方只需通过 [PmImageEditorContract] 即可复用，与 IM 或任意模块零耦合。
 */
data class PmImageEditorRequest(
    val uris: List<Uri>,
    val initialIndex: Int = 0,
    val allowOriginalToggle: Boolean = false,
    val initialSendOriginal: Boolean = false,
    val confirmButtonText: String = "",
    val enableCrop: Boolean = true,
    val enableDoodle: Boolean = true,
    val enableMosaic: Boolean = true,
    /** 保留既有调用参数；编辑器现统一执行原图字节、尺寸和解码校验。 */
    val validateUploadSources: Boolean = false,
    val cropAspectRatio: Float? = null,
    val initialTool: PmEditorToolMode = PmEditorToolMode.NONE,
)

data class PmEditedImageItem(
    val sourceUri: Uri,
    val outputUri: Uri,
    val edited: Boolean,
    val width: Int? = null,
    val height: Int? = null,
)

data class PmImageEditorResult(
    val items: List<PmEditedImageItem>,
    val sendOriginal: Boolean,
)

class PmImageEditorContract : ActivityResultContract<PmImageEditorRequest, PmImageEditorResult?>() {
    override fun createIntent(context: Context, input: PmImageEditorRequest): Intent {
        return Intent(context, PmImageEditorActivity::class.java).apply {
            putStringArrayListExtra(EXTRA_URIS, ArrayList(input.uris.map(Uri::toString)))
            putExtra(EXTRA_INITIAL_INDEX, input.initialIndex)
            putExtra(EXTRA_ALLOW_ORIGINAL_TOGGLE, input.allowOriginalToggle)
            putExtra(EXTRA_INITIAL_SEND_ORIGINAL, input.initialSendOriginal)
            putExtra(EXTRA_CONFIRM_BUTTON_TEXT, input.confirmButtonText)
            putExtra(EXTRA_ENABLE_CROP, input.enableCrop)
            putExtra(EXTRA_ENABLE_DOODLE, input.enableDoodle)
            putExtra(EXTRA_ENABLE_MOSAIC, input.enableMosaic)
            putExtra(EXTRA_VALIDATE_UPLOAD_SOURCES, input.validateUploadSources)
            input.cropAspectRatio?.takeIf { it > 0f }?.let { putExtra(EXTRA_CROP_ASPECT_RATIO, it) }
            putExtra(EXTRA_INITIAL_TOOL, input.initialTool.name)
            if (input.uris.isNotEmpty()) {
                val clip = ClipData.newRawUri("pm_editor_uris", input.uris.first())
                for (i in 1 until input.uris.size) {
                    clip.addItem(ClipData.Item(input.uris[i]))
                }
                clipData = clip
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    override fun parseResult(resultCode: Int, intent: Intent?): PmImageEditorResult? {
        if (resultCode != Activity.RESULT_OK || intent == null) return null
        val sourceList = intent.getStringArrayListExtra(RESULT_SOURCE_URIS).orEmpty()
        val outputList = intent.getStringArrayListExtra(RESULT_OUTPUT_URIS).orEmpty()
        val editedFlags = intent.getBooleanArrayExtra(RESULT_EDITED_FLAGS) ?: BooleanArray(outputList.size)
        val widths = intent.getIntArrayExtra(RESULT_WIDTHS) ?: IntArray(outputList.size)
        val heights = intent.getIntArrayExtra(RESULT_HEIGHTS) ?: IntArray(outputList.size)
        if (outputList.isEmpty()) return null
        val items = outputList.indices.map { i ->
            val outUri = Uri.parse(outputList[i])
            val srcUri = sourceList.getOrNull(i)?.takeIf { it.isNotBlank() }?.let(Uri::parse) ?: outUri
            PmEditedImageItem(
                sourceUri = srcUri,
                outputUri = outUri,
                edited = editedFlags.getOrNull(i) == true,
                width = widths.getOrNull(i)?.takeIf { it > 0 },
                height = heights.getOrNull(i)?.takeIf { it > 0 },
            )
        }
        val sendOriginal = intent.getBooleanExtra(RESULT_SEND_ORIGINAL, false)
        return PmImageEditorResult(items = items, sendOriginal = sendOriginal)
    }

    companion object {
        const val EXTRA_URIS = "pm_editor_uris"
        const val EXTRA_INITIAL_INDEX = "pm_editor_initial_index"
        const val EXTRA_ALLOW_ORIGINAL_TOGGLE = "pm_editor_allow_original"
        const val EXTRA_INITIAL_SEND_ORIGINAL = "pm_editor_initial_send_original"
        const val EXTRA_CONFIRM_BUTTON_TEXT = "pm_editor_confirm_text"
        const val EXTRA_ENABLE_CROP = "pm_editor_enable_crop"
        const val EXTRA_ENABLE_DOODLE = "pm_editor_enable_doodle"
        const val EXTRA_ENABLE_MOSAIC = "pm_editor_enable_mosaic"
        const val EXTRA_VALIDATE_UPLOAD_SOURCES = "pm_editor_validate_upload_sources"
        const val EXTRA_CROP_ASPECT_RATIO = "pm_editor_crop_aspect_ratio"
        const val EXTRA_INITIAL_TOOL = "pm_editor_initial_tool"

        const val RESULT_SOURCE_URIS = "pm_editor_result_source_uris"
        const val RESULT_OUTPUT_URIS = "pm_editor_result_output_uris"
        const val RESULT_EDITED_FLAGS = "pm_editor_result_edited_flags"
        const val RESULT_WIDTHS = "pm_editor_result_widths"
        const val RESULT_HEIGHTS = "pm_editor_result_heights"
        const val RESULT_SEND_ORIGINAL = "pm_editor_result_send_original"
    }
}
