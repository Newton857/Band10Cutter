package com.band10.cutter

import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.band10.cutter.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var previewAdapter: SlicePreviewAdapter

    private var selectedUris: List<Uri> = emptyList()
    private var currentResult: ProcessBatchResult? = null
    private var processJob: Job? = null

    private val pickMultipleImages = registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(20)
    ) { uris ->
        if (uris.isNotEmpty()) {
            selectedUris = uris
            triggerReprocess()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applySystemBarInsets()

        setupRecyclerView()
        setupListeners()
        refreshSavedCount()
        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onDestroy() {
        processJob?.cancel()
        releaseCurrentBitmaps()
        super.onDestroy()
    }

    private fun applySystemBarInsets() {
        val headerBaseTop = binding.layoutHeader.paddingTop
        val bottomBaseBottom = binding.layoutBottomBar.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.layoutHeader.setPadding(
                binding.layoutHeader.paddingLeft,
                headerBaseTop + bars.top,
                binding.layoutHeader.paddingRight,
                binding.layoutHeader.paddingBottom,
            )
            binding.layoutBottomBar.setPadding(
                binding.layoutBottomBar.paddingLeft,
                binding.layoutBottomBar.paddingTop,
                binding.layoutBottomBar.paddingRight,
                bottomBaseBottom + bars.bottom,
            )
            insets
        }
    }

    private fun setupRecyclerView() {
        previewAdapter = SlicePreviewAdapter { index, slice ->
            showFullScreenPreview(index, slice)
        }
        binding.recyclerPreviews.apply {
            layoutManager = LinearLayoutManager(this@MainActivity, LinearLayoutManager.HORIZONTAL, false)
            adapter = previewAdapter
        }
    }

    private fun setupListeners() {
        binding.btnPickImages.setOnClickListener {
            pickMultipleImages.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }

        binding.togglePreset.addOnButtonCheckedListener { _, _, isChecked ->
            if (isChecked && selectedUris.isNotEmpty()) {
                triggerReprocess()
            }
        }

        binding.toggleOrientation.addOnButtonCheckedListener { _, _, isChecked ->
            if (isChecked && selectedUris.isNotEmpty()) {
                triggerReprocess()
            }
        }

        binding.switchTrimMargins.setOnCheckedChangeListener { _, _ ->
            if (selectedUris.isNotEmpty()) triggerReprocess()
        }
        binding.switchEnhanceText.setOnCheckedChangeListener { _, _ ->
            if (selectedUris.isNotEmpty()) triggerReprocess()
        }
        binding.switchInvertOled.setOnCheckedChangeListener { _, _ ->
            if (selectedUris.isNotEmpty()) triggerReprocess()
        }

        binding.btnSaveGallery.setOnClickListener {
            saveSlicesToGallery()
        }

        binding.btnClearSaved.setOnClickListener {
            confirmAndClearSaved()
        }
    }

    private fun currentOptions(): ProcessOptions {
        val preset = if (binding.togglePreset.checkedButtonId == R.id.btnPresetSafe) {
            QualityPreset.SAFE_212
        } else {
            QualityPreset.HD_424
        }
        val orientation = if (binding.toggleOrientation.checkedButtonId == R.id.btnOrientPortrait) {
            BandOrientation.PORTRAIT
        } else {
            BandOrientation.LANDSCAPE_90
        }
        return ProcessOptions(
            orientation = orientation,
            preset = preset,
            trimMargins = binding.switchTrimMargins.isChecked,
            enhanceText = binding.switchEnhanceText.isChecked,
            invertForOled = binding.switchInvertOled.isChecked,
        )
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val incoming = when (intent.action) {
            Intent.ACTION_SEND -> {
                val uri = getParcelableUri(intent, Intent.EXTRA_STREAM)
                if (uri != null) listOf(uri) else emptyList()
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                getParcelableUriList(intent, Intent.EXTRA_STREAM)
            }
            else -> emptyList()
        }
        if (incoming.isNotEmpty()) {
            selectedUris = incoming
            triggerReprocess()
        }
    }

    @Suppress("DEPRECATION")
    private fun getParcelableUri(intent: Intent, key: String): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(key, Uri::class.java)
        } else {
            intent.getParcelableExtra(key)
        }
    }

    @Suppress("DEPRECATION")
    private fun getParcelableUriList(intent: Intent, key: String): List<Uri> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(key, Uri::class.java) ?: emptyList()
        } else {
            intent.getParcelableArrayListExtra(key) ?: emptyList()
        }
    }

    private fun triggerReprocess() {
        val uris = selectedUris
        if (uris.isEmpty()) return
        val options = currentOptions()

        processJob?.cancel()
        processJob = lifecycleScope.launch {
            setBusy(true, getString(R.string.processing_hint))
            try {
                val result = withContext(Dispatchers.Default) {
                    ImageProcessor.processImages(applicationContext, uris, options)
                }
                previewAdapter.submitList(emptyList())
                releaseCurrentBitmaps()
                currentResult = result
                previewAdapter.submitList(result.slices)
                updateSummaryCard(result, options)
                binding.layoutPreviewSection.visibility =
                    if (result.slices.isNotEmpty()) View.VISIBLE else View.GONE
                binding.btnSaveGallery.isEnabled = result.slices.isNotEmpty()
            } catch (e: Exception) {
                Toast.makeText(
                    this@MainActivity,
                    "处理失败：${e.message ?: "未知错误"}",
                    Toast.LENGTH_LONG
                ).show()
            } finally {
                setBusy(false)
            }
        }
    }

    private fun updateSummaryCard(result: ProcessBatchResult, options: ProcessOptions) {
        val srcCount = result.sources.size
        val totalSrcBytes = result.sources.sumOf { it.sizeBytes }
        val first = result.sources.firstOrNull()
        val srcDesc = if (srcCount == 1 && first != null) {
            String.format(
                Locale.US,
                "原图：%d×%d · %.2f MB",
                first.width,
                first.height,
                totalSrcBytes / (1024f * 1024f)
            )
        } else {
            String.format(
                Locale.US,
                "已选 %d 张截图 · 共 %.2f MB",
                srcCount,
                totalSrcBytes / (1024f * 1024f)
            )
        }

        val sliceCount = result.slices.size
        val maxKb = (result.slices.maxOfOrNull { it.jpegBytes.size } ?: 0).let { (it + 1023) / 1024 }
        val totalKb = result.slices.sumOf { it.jpegBytes.size }.let { (it + 1023) / 1024 }

        binding.txtSummaryTitle.text = String.format(
            Locale.US,
            "已切好 %d 张（%d×%d）",
            sliceCount,
            options.preset.shortSide,
            options.preset.longSide
        )
        binding.txtSummaryDesc.text = String.format(
            Locale.US,
            "%s\n切图后最大单张 %d KB（共 %d KB），可直接存相册导入手环。",
            srcDesc,
            maxKb,
            totalKb
        )
        binding.txtSafetyBadge.visibility = View.VISIBLE
        binding.txtSafetyBadge.text = if (options.preset == QualityPreset.SAFE_212) {
            "✓ 极速最稳规格：212×520 原生分辨率"
        } else {
            "✓ 高清安全规格：424×1040（手环流畅不爆内存）"
        }
    }

    private fun saveSlicesToGallery() {
        val result = currentResult ?: return
        if (result.slices.isEmpty()) return

        lifecycleScope.launch {
            setBusy(true, getString(R.string.saving_hint))
            try {
                val count = withContext(Dispatchers.IO) {
                    GalleryRepository.saveSlices(applicationContext, result.slices)
                }
                refreshSavedCount()
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("已存入「手环切图」相册")
                    .setMessage("成功保存 $count 张清晰切图。\n\n接下来请打开手环相册同步工具，从「手环切图」相册里按顺序勾选导入即可。")
                    .setPositiveButton("知道了", null)
                    .show()
            } catch (e: Exception) {
                Toast.makeText(
                    this@MainActivity,
                    "保存失败：${e.message ?: "请检查存储空间"}",
                    Toast.LENGTH_LONG
                ).show()
            } finally {
                setBusy(false)
            }
        }
    }

    private fun confirmAndClearSaved() {
        lifecycleScope.launch {
            val count = withContext(Dispatchers.IO) {
                GalleryRepository.countSavedImages(applicationContext)
            }
            if (count == 0) {
                Toast.makeText(this@MainActivity, "「手环切图」相册里目前没有旧图", Toast.LENGTH_SHORT).show()
                return@launch
            }
            AlertDialog.Builder(this@MainActivity)
                .setTitle("清空已存切图")
                .setMessage("确定删除「手环切图」相册里的 $count 张旧切图吗？不会影响手机里的原截图。")
                .setPositiveButton("确定清空") { _, _ ->
                    lifecycleScope.launch {
                        val deleted = withContext(Dispatchers.IO) {
                            GalleryRepository.clearSavedImages(applicationContext)
                        }
                        refreshSavedCount()
                        Toast.makeText(
                            this@MainActivity,
                            "已清空 $deleted 张旧切图",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                .setNegativeButton("取消", null)
                .show()
        }
    }

    private fun refreshSavedCount() {
        lifecycleScope.launch {
            val count = withContext(Dispatchers.IO) {
                GalleryRepository.countSavedImages(applicationContext)
            }
            binding.btnClearSaved.text = getString(R.string.btn_clear_saved, count)
        }
    }

    private fun showFullScreenPreview(index: Int, slice: ProcessedSlice) {
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(24, 36, 24, 24)
        }
        val kb = (slice.jpegBytes.size + 1023) / 1024
        val title = TextView(this).apply {
            text = String.format(
                Locale.US,
                "第 %d 张 · %d×%d · %d KB（点击图片关闭）",
                index + 1,
                slice.width,
                slice.height,
                kb
            )
            setTextColor(Color.WHITE)
            textSize = 15f
            setPadding(0, 0, 0, 16)
        }
        val imageView = ImageView(this).apply {
            setImageBitmap(slice.bitmap)
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            setOnClickListener { dialog.dismiss() }
        }
        container.addView(title)
        container.addView(imageView)
        dialog.setContentView(container)
        dialog.show()
    }

    private fun setBusy(busy: Boolean, message: String = "") {
        binding.layoutProgress.visibility = if (busy) View.VISIBLE else View.GONE
        if (message.isNotEmpty()) {
            binding.txtProgress.text = message
        }
        binding.btnPickImages.isEnabled = !busy
        binding.btnSaveGallery.isEnabled = !busy && (currentResult?.slices?.isNotEmpty() == true)
    }

    private fun releaseCurrentBitmaps() {
        currentResult?.slices?.forEach { slice ->
            if (!slice.bitmap.isRecycled) {
                slice.bitmap.recycle()
            }
        }
        currentResult = null
    }
}
