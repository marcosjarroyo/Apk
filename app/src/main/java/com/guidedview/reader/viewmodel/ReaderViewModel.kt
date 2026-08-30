package com.guidedview.reader.viewmodel

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.guidedview.reader.data.ComicLoader
import com.guidedview.reader.data.LoadResult
import com.guidedview.reader.data.db.AppDatabase
import com.guidedview.reader.data.db.RecentComicEntity
import com.guidedview.reader.detection.Panel
import com.guidedview.reader.detection.PanelDetector
import com.guidedview.reader.detection.ReadingOrder
import com.guidedview.reader.model.ComicPage
import com.guidedview.reader.model.ReaderMode
import com.guidedview.reader.model.VirtualPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class DecodedPage(val bitmap: Bitmap, val width: Int, val height: Int)

data class ReaderUiState(
    val loading: Boolean = false,
    val loadingMessage: String = "",
    val errorMessage: String? = null,
    val pages: List<ComicPage> = emptyList(),
    val virtualIndex: List<VirtualPage> = emptyList(),
    val currentIndex: Int = 0,
    val mode: ReaderMode = ReaderMode.GUIDED,
    val readingOrder: ReadingOrder = ReadingOrder.LTR,
    val currentBitmap: Bitmap? = null,
    val currentBox: Panel? = null,
    val immersive: Boolean = false,
    val currentFileName: String = "",
    val resumeCandidate: RecentComicEntity? = null
)

private const val MAX_RESIDENT_PAGES = 6
private const val THUMB_WIDTH = 140

class ReaderViewModel(application: Application) : AndroidViewModel(application) {

    private val _state = MutableStateFlow(ReaderUiState())
    val state: StateFlow<ReaderUiState> = _state

    private val db by lazy { AppDatabase.get(getApplication()) }

    private val decodedCache = LinkedHashMap<Int, DecodedPage>(MAX_RESIDENT_PAGES, 0.75f, true)
    private val panelsCache = HashMap<Int, List<Panel>>()
    private val thumbCache = HashMap<Int, Bitmap>()
    private val forcedSinglePages = HashSet<Int>()
    private var sensitivity = 26
    private var currentUri: Uri? = null

    init {
        viewModelScope.launch {
            val recent = withContext(Dispatchers.IO) { db.recentComicDao().mostRecent() }
            if (recent != null) {
                _state.value = _state.value.copy(resumeCandidate = recent)
                tryAutoResume(recent)
            }
        }
    }

    private suspend fun tryAutoResume(recent: RecentComicEntity) {
        val uri = try { recent.uri.toUri() } catch (e: Exception) { return }
        val hasPermission = getApplication<Application>().contentResolver
            .persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
        if (!hasPermission) return
        openComic(
            uri, recent.displayName,
            resumeMode = ReaderMode.valueOf(recent.mode),
            resumeOrder = ReadingOrder.valueOf(recent.readingOrder),
            resumePageIndex = recent.lastPageIndex,
            resumePanelIndex = recent.lastPanelIndex
        )
    }

    fun openComic(
        uri: Uri,
        fileName: String,
        resumeMode: ReaderMode = ReaderMode.GUIDED,
        resumeOrder: ReadingOrder = ReadingOrder.LTR,
        resumePageIndex: Int? = null,
        resumePanelIndex: Int? = null
    ) {
        currentUri = uri
        _state.value = _state.value.copy(
            loading = true, loadingMessage = "Leyendo archivo…", errorMessage = null,
            currentFileName = fileName, mode = resumeMode, readingOrder = resumeOrder,
            resumeCandidate = null
        )
        decodedCache.values.forEach { it.bitmap.recycle() }
        decodedCache.clear()
        thumbCache.values.forEach { it.recycle() }
        thumbCache.clear()
        panelsCache.clear()
        forcedSinglePages.clear()

        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                ComicLoader.list(getApplication(), uri, fileName)
            }
            when (result) {
                is LoadResult.Failure -> {
                    _state.value = _state.value.copy(loading = false, errorMessage = result.detail ?: result.reason)
                }
                is LoadResult.Success -> {
                    _state.value = _state.value.copy(pages = result.pages)
                    buildFullOrGuidedIndex()
                    val vi = _state.value.virtualIndex
                    val startIdx = if (resumePageIndex != null) {
                        vi.indexOfFirst { it.pageIndex == resumePageIndex && it.panelIndex == (resumePanelIndex ?: -1) }
                            .let { if (it >= 0) it else 0 }
                    } else 0
                    _state.value = _state.value.copy(loading = false, currentIndex = startIdx)
                    renderCurrent()
                    savePositionToDb()
                }
            }
        }
    }

    private suspend fun buildVirtualIndex() {
        val pages = _state.value.pages
        val order = _state.value.readingOrder
        val flat = mutableListOf<VirtualPage>()
        withContext(Dispatchers.IO) {
            for (page in pages) {
                if (panelsCache[page.index] == null) {
                    _state.value = _state.value.copy(
                        loadingMessage = "Analizando viñetas — página ${page.index + 1} / ${pages.size}"
                    )
                }
                flat.add(VirtualPage(page.index, -1))
                val panels = getOrDetectPanels(page, order)
                if (panels.size > 1) panels.indices.forEach { pk -> flat.add(VirtualPage(page.index, pk)) }
            }
        }
        _state.value = _state.value.copy(virtualIndex = flat)
    }

    private suspend fun buildFullOrGuidedIndex() {
        if (_state.value.mode == ReaderMode.FULL_PAGE) {
            val flat = _state.value.pages.map { VirtualPage(it.index, -1) }
            _state.value = _state.value.copy(virtualIndex = flat)
        } else {
            buildVirtualIndex()
        }
    }

    private fun getOrDetectPanels(page: ComicPage, order: ReadingOrder): List<Panel> {
        panelsCache[page.index]?.let { return it }
        val decoded = ensureDecoded(page) ?: return listOf(Panel(0, 0, page.width, page.height, 0.5f))
        val gray = toGrayscale(decoded.bitmap)
        val forced = page.index in forcedSinglePages
        val panels = PanelDetector.detect(
            decoded.width, decoded.height, gray, order,
            PanelDetector.Config(sensitivity = sensitivity),
            forcedSingle = forced
        )
        panelsCache[page.index] = panels
        ensureThumb(page.index, decoded)
        return panels
    }

    private fun ensureThumb(pageIndex: Int, decoded: DecodedPage) {
        if (thumbCache.containsKey(pageIndex)) return
        val th = maxOf(1, Math.round(THUMB_WIDTH * decoded.height.toFloat() / decoded.width))
        thumbCache[pageIndex] = Bitmap.createScaledBitmap(decoded.bitmap, THUMB_WIDTH, th, true)
    }

    private fun ensureDecoded(page: ComicPage): DecodedPage? {
        decodedCache[page.index]?.let { return it }
        val bitmap = ComicLoader.decodePage(getApplication(), page.source) ?: return null
        page.width = bitmap.width
        page.height = bitmap.height
        val decoded = DecodedPage(bitmap, bitmap.width, bitmap.height)
        decodedCache[page.index] = decoded
        ensureThumb(page.index, decoded)
        while (decodedCache.size > MAX_RESIDENT_PAGES) {
            val oldestKey = decodedCache.keys.first()
            decodedCache.remove(oldestKey)?.bitmap?.recycle()
        }
        return decoded
    }

    private fun toGrayscale(bitmap: Bitmap): ByteArray {
        val w = bitmap.width; val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val out = ByteArray(w * h)
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF; val g = (p shr 8) and 0xFF; val b = p and 0xFF
            out[i] = ((0.299 * r + 0.587 * g + 0.114 * b).toInt() and 0xFF).toByte()
        }
        return out
    }

    fun go(delta: Int) {
        val vi = _state.value.virtualIndex
        val next = _state.value.currentIndex + delta
        if (next !in vi.indices) return
        _state.value = _state.value.copy(currentIndex = next)
        renderCurrent()
        savePositionToDb()
    }

    fun goToPage(pageIndex: Int) {
        val vi = _state.value.virtualIndex
        val idx = vi.indexOfFirst { it.pageIndex == pageIndex && it.panelIndex == -1 }
        if (idx >= 0) {
            _state.value = _state.value.copy(currentIndex = idx)
            renderCurrent()
            savePositionToDb()
        }
    }

    fun setMode(mode: ReaderMode) {
        _state.value = _state.value.copy(mode = mode)
        viewModelScope.launch {
            buildFullOrGuidedIndex()
            val maxIdx = (_state.value.virtualIndex.size - 1).coerceAtLeast(0)
            _state.value = _state.value.copy(currentIndex = _state.value.currentIndex.coerceIn(0, maxIdx))
            renderCurrent()
            savePositionToDb()
        }
    }

    fun setReadingOrder(order: ReadingOrder) {
        panelsCache.clear()
        _state.value = _state.value.copy(readingOrder = order)
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, loadingMessage = "Reanalizando…")
            buildVirtualIndex()
            _state.value = _state.value.copy(loading = false, currentIndex = 0)
            renderCurrent()
            savePositionToDb()
        }
    }

    fun setSensitivity(value: Int) {
        sensitivity = value
        panelsCache.clear()
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, loadingMessage = "Reanalizando…")
            buildVirtualIndex()
            _state.value = _state.value.copy(loading = false)
            renderCurrent()
        }
    }

    fun forceSinglePanel(pageIndex: Int, single: Boolean) {
        if (single) forcedSinglePages.add(pageIndex) else forcedSinglePages.remove(pageIndex)
        panelsCache.remove(pageIndex)
        viewModelScope.launch {
            buildVirtualIndex()
            renderCurrent()
        }
    }

    /**
     * "Reescanear todo el libro" -- forgets every cached detection result
     * (in-memory and, for the current file, whatever got persisted) and
     * re-runs the detector on the whole book from page 1, with whatever
     * sensitivity/method is set right now. Mirrors the web demo's
     * btnRescanAll exactly, including clearing manual "page = 1 panel"
     * overrides -- this is meant as a genuine "start over" button.
     */
    fun rescanAll() {
        if (_state.value.pages.isEmpty()) return
        panelsCache.clear()
        forcedSinglePages.clear()
        viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, loadingMessage = "Reescaneando el libro entero desde cero…")
            buildVirtualIndex()
            _state.value = _state.value.copy(loading = false, currentIndex = 0)
            renderCurrent()
            savePositionToDb()
        }
    }

    fun setImmersive(on: Boolean) {
        _state.value = _state.value.copy(immersive = on)
    }

    fun resetToUploadScreen() {
        decodedCache.values.forEach { it.bitmap.recycle() }
        decodedCache.clear()
        thumbCache.values.forEach { it.recycle() }
        thumbCache.clear()
        panelsCache.clear()
        currentUri = null
        _state.value = ReaderUiState(resumeCandidate = _state.value.resumeCandidate)
    }

    private fun renderCurrent() {
        val vi = _state.value.virtualIndex
        val idx = _state.value.currentIndex
        if (idx !in vi.indices) return
        val vp = vi[idx]
        val page = _state.value.pages.getOrNull(vp.pageIndex) ?: return

        viewModelScope.launch {
            val decoded = withContext(Dispatchers.IO) { ensureDecoded(page) } ?: return@launch
            val box = if (_state.value.mode == ReaderMode.FULL_PAGE || vp.panelIndex == -1) {
                Panel(0, 0, decoded.width, decoded.height, 1.0f)
            } else {
                val panels = withContext(Dispatchers.IO) { getOrDetectPanels(page, _state.value.readingOrder) }
                panels.getOrNull(vp.panelIndex) ?: Panel(0, 0, decoded.width, decoded.height, 1.0f)
            }
            _state.value = _state.value.copy(currentBitmap = decoded.bitmap, currentBox = box)
        }
    }

    private fun savePositionToDb() {
        val uri = currentUri ?: return
        val vi = _state.value.virtualIndex
        val idx = _state.value.currentIndex
        if (idx !in vi.indices) return
        val vp = vi[idx]
        viewModelScope.launch(Dispatchers.IO) {
            db.recentComicDao().upsert(
                RecentComicEntity(
                    uri = uri.toString(),
                    displayName = _state.value.currentFileName,
                    lastPageIndex = vp.pageIndex,
                    lastPanelIndex = vp.panelIndex,
                    mode = _state.value.mode.name,
                    readingOrder = _state.value.readingOrder.name,
                    lastOpenedAt = System.currentTimeMillis()
                )
            )
        }
    }

    fun currentPanelCount(): Int {
        val vi = _state.value.virtualIndex
        val idx = _state.value.currentIndex
        if (idx !in vi.indices) return 0
        return panelsCache[vi[idx].pageIndex]?.size ?: 0
    }

    fun panelsForDebug(pageIndex: Int): List<Panel> = panelsCache[pageIndex] ?: emptyList()

    fun thumbnailFor(pageIndex: Int): Bitmap? = thumbCache[pageIndex]

    suspend fun bitmapForDebug(pageIndex: Int): Bitmap? {
        val page = _state.value.pages.getOrNull(pageIndex) ?: return null
        return withContext(Dispatchers.IO) { ensureDecoded(page)?.bitmap }
    }

    override fun onCleared() {
        super.onCleared()
        decodedCache.values.forEach { it.bitmap.recycle() }
        thumbCache.values.forEach { it.recycle() }
    }
}
