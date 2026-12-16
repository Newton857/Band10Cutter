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

    private val loadedSources = mutableListOf<LoadedSourceImage>()
    private var currentSourceIndex = 0
    private val lastRegionPerSource = mutableMapOf<Int, CropRegion>()

    private val capturedSpecs = mutableListOf<CapturedSliceSpec>()
    private val renderedSlices = mutableListOf<ProcessedSlice>()
    private var nextSliceId = 1L

    private var activeJob: Job? = null

    private val pickMultipleImages = registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(20)
    ) { uris ->
        if (uris.isNotEmpty()) {
            loadNewImages(uris)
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
        activeJob?.cancel()
        releaseAllBitmaps()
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
        previewAdapter = SlicePreviewAdapter(
            onItemClick = { index, slice -> showFullScreenPreview(index, slice) },
            onDeleteClick = { index, slice -> removeSliceAt(index, slice) },
        )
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

        binding.cropView.onZoomChanged = { zoom ->
            binding.txtZoomBadge.text = String.format(Locale.US, "%.1f×", zoom)
        }

        binding.btnPrevSource.setOnClickListener {
            if (currentSourceIndex > 0) {
                switchToSource(currentSourceIndex - 1)
            }
        }

        binding.btnNextSource.setOnClickListener {
            if (currentSourceIndex < loadedSources.lastIndex) {
                switchToSource(currentSourceIndex + 1)
            }
        }

        binding.btnCaptureSlice.setOnClickListener {
            captureCurrentFrame()
        }

        binding.btnStepDown.setOnClickListener {
            stepCropWindowDown()
        }

        binding.btnResetWidth.setOnClickListener {
            binding.cropView.resetToFitWidth()
        }

        binding.btnAutoSliceCurrent.setOnClickListener {
            autoSliceCurrentSource()
        }

        binding.btnClearQueue.setOnClickListener {
            clearCapturedQueue()
        }

        binding.togglePreset.addOnButtonCheckedListener { _, _, isChecked ->
            if (isChecked && capturedSpecs.isNotEmpty()) {
                rerenderCapturedQueue()
            }
        }

        binding.toggleDisplayMode.addOnButtonCheckedListener { _, _, isChecked ->
            if (isChecked && capturedSpecs.isNotEmpty()) {
                rerenderCapturedQueue()
            }
        }

        binding.switchEnhanceText.setOnCheckedChangeListener { _, _ ->
            if (capturedSpecs.isNotEmpty()) rerenderCapturedQueue()
        }

        binding.switchInvertOled.setOnCheckedChangeListener { _, _ ->
            if (capturedSpecs.isNotEmpty()) rerenderCapturedQueue()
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
        val displayMode = if (binding.toggleDisplayMode.checkedButtonId == R.id.btnDisplayPortrait) {
            BandDisplayMode.BAND_PORTRAIT_UNROTATED
        } else {
            BandDisplayMode.BAND_LANDSCAPE_ROTATED_90
        }
        return ProcessOptions(
            displayMode = displayMode,
            preset = preset,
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
            loadNewImages(incoming)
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

    private fun loadNewImages(uris: List<Uri>) {
        activeJob?.cancel()
        activeJob = lifecycleScope.launch {
            setBusy(true, getString(R.string.loading_hint))
            try {
                val loaded = withContext(Dispatchers.IO) {
                    uris.map { uri -> ImageProcessor.loadSourceImage(applicationContext, uri) }
                }
                releaseAllBitmaps()
                loadedSources.addAll(loaded)
                currentSourceIndex = 0
                lastRegionPerSource.clear()

                binding.cardEmptySummary.visibility = View.GONE
                binding.cardCropper.visibility = View.VISIBLE
                showCurrentSourceInCropper()
                refreshQueueUi()
            } catch (e: Exception) {
                Toast.makeText(
                    this@MainActivity,
                    "载入失败：${e.message ?: "未知错误"}",
                    Toast.LENGTH_LONG,
                ).show()
            } finally {
                setBusy(false)
            }
        }
    }

    private fun switchToSource(newIndex: Int) {
        if (newIndex !in loadedSources.indices || newIndex == currentSourceIndex) return
        binding.cropView.getCurrentCropRegion()?.let {
            lastRegionPerSource[currentSourceIndex] = it
        }
        currentSourceIndex = newIndex
        showCurrentSourceInCropper()
    }

    private fun showCurrentSourceInCropper() {
        val src = loadedSources.getOrNull(currentSourceIndex) ?: return
        val savedRegion = lastRegionPerSource[currentSourceIndex]
        binding.cropView.setImageBitmap(src.previewBitmap, savedRegion)
        updateCapturedBandsForCurrentSource()

        binding.txtSourceIndicator.text = String.format(
            Locale.US,
            "第 %d/%d 张 · %d×%d",
            currentSourceIndex + 1,
            loadedSources.size,
            src.info.width,
            src.info.height,
        )
        binding.btnPrevSource.isEnabled = currentSourceIndex > 0
        binding.btnNextSource.isEnabled = currentSourceIndex < loadedSources.lastIndex
    }

    private fun updateCapturedBandsForCurrentSource() {
        val bands = capturedSpecs
            .filter { it.sourceIndex == currentSourceIndex }
            .map { it.cropRegion.top to it.cropRegion.bottom }
        binding.cropView.setCapturedBands(bands)
    }

    private fun captureCurrentFrame() {
        val source = loadedSources.getOrNull(currentSourceIndex) ?: return
        val region = binding.cropView.getCurrentCropRegion() ?: return
        val options = currentOptions()
        val spec = CapturedSliceSpec(
            id = nextSliceId++,
            sourceIndex = currentSourceIndex,
            uri = source.info.uri,
            cropRegion = region,
        )

        activeJob?.cancel()
        activeJob = lifecycleScope.launch {
            setBusy(true, getString(R.string.processing_hint))
            try {
                val slice = withContext(Dispatchers.Default) {
                    ImageProcessor.renderCropSlice(applicationContext, spec, source, options)
                }
                capturedSpecs.add(spec)
                renderedSlices.add(slice)
                refreshQueueUi(scrollToEnd = true)
                updateCapturedBandsForCurrentSource()

                val advance = SlicePlanner.advanceRegion(region, options.overlapRatio)
                if (!advance.reachedBottom || advance.nextRegion != region) {
                    binding.cropView.setCropRegion(advance.nextRegion)
                    lastRegionPerSource[currentSourceIndex] = advance.nextRegion
                }
                if (advance.reachedBottom) {
                    val hint = if (currentSourceIndex < loadedSources.lastIndex) {
                        "已切到这张底部，可点「下一张」继续"
                    } else {
                        "已切到这张底部"
                    }
                    Toast.makeText(this@MainActivity, hint, Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(
                    this@MainActivity,
                    "切图失败：${e.message ?: "未知错误"}",
                    Toast.LENGTH_LONG,
                ).show()
            } finally {
                setBusy(false)
            }
        }
    }

    private fun stepCropWindowDown() {
        val region = binding.cropView.getCurrentCropRegion() ?: return
        val advance = SlicePlanner.advanceRegion(region, currentOptions().overlapRatio)
        binding.cropView.setCropRegion(advance.nextRegion)
        lastRegionPerSource[currentSourceIndex] = advance.nextRegion
        if (advance.reachedBottom) {
            Toast.makeText(this, "已经到图片底部了", Toast.LENGTH_SHORT).show()
        }
    }

    private fun autoSliceCurrentSource() {
        val sourceIdx = currentSourceIndex
        val source = loadedSources.getOrNull(sourceIdx) ?: return
        val region = binding.cropView.getCurrentCropRegion() ?: return
        val options = currentOptions()
        val regions = SlicePlanner.planVerticalSlicesFromRegion(region, options.overlapRatio)

        activeJob?.cancel()
        activeJob = lifecycleScope.launch {
            setBusy(true, getString(R.string.processing_hint))
            try {
                val newSpecs = regions.map { r ->
                    CapturedSliceSpec(
                        id = nextSliceId++,
                        sourceIndex = sourceIdx,
                        uri = source.info.uri,
                        cropRegion = r,
                    )
                }
                val newRendered = withContext(Dispatchers.Default) {
                    newSpecs.map { spec ->
                        ImageProcessor.renderCropSlice(applicationContext, spec, source, options)
                    }
                }

                // Replace previous slices of this source to keep order clean
                previewAdapter.submitList(emptyList(), loadedSources.size > 1)
                val removedIds = capturedSpecs.filter { it.sourceIndex == sourceIdx }.map { it.id }.toSet()
                capturedSpecs.removeAll { it.id in removedIds }
                val iter = renderedSlices.iterator()
                while (iter.hasNext()) {
                    val s = iter.next()
                    if (s.id in removedIds) {
                        if (!s.bitmap.isRecycled) s.bitmap.recycle()
                        iter.remove()
                    }
                }

                capturedSpecs.addAll(newSpecs)
                renderedSlices.addAll(newRendered)
                refreshQueueUi(scrollToEnd = true)
                updateCapturedBandsForCurrentSource()
                Toast.makeText(
                    this@MainActivity,
                    "已按当前缩放自动切出 ${newRendered.size} 张",
                    Toast.LENGTH_SHORT,
                ).show()
            } catch (e: Exception) {
                Toast.makeText(
                    this@MainActivity,
                    "自动切图失败：${e.message ?: "未知错误"}",
                    Toast.LENGTH_LONG,
                ).show()
            } finally {
                setBusy(false)
            }
        }
    }

    private fun rerenderCapturedQueue() {
        if (capturedSpecs.isEmpty()) return
        val options = currentOptions()
        val specsSnapshot = capturedSpecs.toList()
        val sourcesSnapshot = loadedSources.toList()

        activeJob?.cancel()
        activeJob = lifecycleScope.launch {
            setBusy(true, getString(R.string.processing_hint))
            try {
                val updated = withContext(Dispatchers.Default) {
                    ImageProcessor.rerenderSpecs(applicationContext, specsSnapshot, sourcesSnapshot, options)
                }
                previewAdapter.submitList(emptyList(), loadedSources.size > 1)
                releaseRenderedBitmapsOnly()
                renderedSlices.addAll(updated)
                refreshQueueUi()
            } catch (e: Exception) {
                Toast.makeText(
                    this@MainActivity,
                    "重渲染失败：${e.message ?: "未知错误"}",
                    Toast.LENGTH_LONG,
                ).show()
            } finally {
                setBusy(false)
            }
        }
    }

    private fun removeSliceAt(position: Int, slice: ProcessedSlice) {
        if (position !in renderedSlices.indices) return
        previewAdapter.submitList(emptyList(), loadedSources.size > 1)
        val removed = renderedSlices.removeAt(position)
        capturedSpecs.removeAll { it.id == slice.id }
        if (!removed.bitmap.isRecycled) {
            removed.bitmap.recycle()
        }
        refreshQueueUi()
        updateCapturedBandsForCurrentSource()
    }

    private fun clearCapturedQueue() {
        if (renderedSlices.isEmpty()) return
        previewAdapter.submitList(emptyList(), loadedSources.size > 1)
        capturedSpecs.clear()
        releaseRenderedBitmapsOnly()
        refreshQueueUi()
        updateCapturedBandsForCurrentSource()
    }

    private fun refreshQueueUi(scrollToEnd: Boolean = false) {
        val hasItems = renderedSlices.isNotEmpty()
        binding.layoutPreviewSection.visibility = if (hasItems) View.VISIBLE else View.GONE
        binding.btnSaveGallery.isEnabled = hasItems

        if (!hasItems) {
            previewAdapter.submitList(emptyList(), loadedSources.size > 1)
            binding.btnSaveGallery.text = getString(R.string.btn_save_gallery)
            return
        }

        previewAdapter.submitList(renderedSlices.toList(), loadedSources.size > 1)
        if (scrollToEnd) {
            binding.recyclerPreviews.post {
                if (renderedSlices.isNotEmpty()) {
                    binding.recyclerPreviews.smoothScrollToPosition(renderedSlices.lastIndex)
                }
            }
        }

        val options = currentOptions()
        val maxKb = (renderedSlices.maxOfOrNull { it.jpegBytes.size } ?: 0).let { (it + 1023) / 1024 }
        val totalKb = renderedSlices.sumOf { it.jpegBytes.size }.let { (it + 1023) / 1024 }
        val modeDesc = if (options.displayMode == BandDisplayMode.BAND_LANDSCAPE_ROTATED_90) {
            "手环横屏看（旋转90°）"
        } else {
            "手环竖屏看（不旋转可滑看）"
        }

        binding.txtPreviewTitle.text = String.format(
            Locale.US,
            "待存切图 %d 张（%d×%d）",
            renderedSlices.size,
            options.outputWidth,
            options.outputHeight,
        )
        binding.txtQueueStats.text = String.format(
            Locale.US,
            "%s · 单张最大 %d KB（共 %d KB）",
            modeDesc,
            maxKb,
            totalKb,
        )
        binding.txtSafetyBadge.text = if (options.preset == QualityPreset.SAFE_212) {
            String.format(Locale.US, "✓ 极速最稳 %d×%d（≤45 KB 防爆内存）", options.outputWidth, options.outputHeight)
        } else {
            String.format(Locale.US, "✓ 高清安全 %d×%d（≤110 KB 清晰防卡）", options.outputWidth, options.outputHeight)
        }
        binding.btnSaveGallery.text = String.format(
            Locale.US,
            "一键存入「手环切图」相册 (%d 张)",
            renderedSlices.size,
        )
    }

    private fun saveSlicesToGallery() {
        if (renderedSlices.isEmpty()) return
        val snapshot = renderedSlices.toList()

        lifecycleScope.launch {
            setBusy(true, getString(R.string.saving_hint))
            try {
                val count = withContext(Dispatchers.IO) {
                    GalleryRepository.saveSlices(applicationContext, snapshot)
                }
                refreshSavedCount()
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("已存入「手环切图」相册")
                    .setMessage("成功保存 $count 张切图。\n\n接下来请打开手环相册同步工具，从「手环切图」相册里按顺序勾选导入即可。")
                    .setPositiveButton("知道了", null)
                    .show()
            } catch (e: Exception) {
                Toast.makeText(
                    this@MainActivity,
                    "保存失败：${e.message ?: "请检查存储空间"}",
                    Toast.LENGTH_LONG,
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
                            Toast.LENGTH_SHORT,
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
                "第 %d 张 · %d×%d · %d KB（点图片关闭）",
                index + 1,
                slice.width,
                slice.height,
                kb,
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
                1f,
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
        binding.btnCaptureSlice.isEnabled = !busy && loadedSources.isNotEmpty()
        binding.btnAutoSliceCurrent.isEnabled = !busy && loadedSources.isNotEmpty()
        binding.btnSaveGallery.isEnabled = !busy && renderedSlices.isNotEmpty()
    }

    private fun releaseRenderedBitmapsOnly() {
        renderedSlices.forEach { slice ->
            if (!slice.bitmap.isRecycled) {
                slice.bitmap.recycle()
            }
        }
        renderedSlices.clear()
    }

    private fun releaseAllBitmaps() {
        previewAdapter.submitList(emptyList(), false)
        binding.cropView.setImageBitmap(null)
        capturedSpecs.clear()
        releaseRenderedBitmapsOnly()
        loadedSources.forEach { src ->
            if (!src.previewBitmap.isRecycled) {
                src.previewBitmap.recycle()
            }
        }
        loadedSources.clear()
    }
}
