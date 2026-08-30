package com.guidedview.reader.ui

import android.app.Activity
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.guidedview.reader.detection.ReadingOrder
import com.guidedview.reader.model.ReaderMode
import com.guidedview.reader.viewmodel.ReaderViewModel
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(viewModel: ReaderViewModel) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    var showSettings by remember { mutableStateOf(false) }
    var showLibrary by remember { mutableStateOf(false) }
    var showDebug by remember { mutableStateOf(false) }
    var zoom by remember { mutableStateOf(1f) }
    var offsetX by remember { mutableStateOf(0f) }
    var offsetY by remember { mutableStateOf(0f) }
    var loupeAt by remember { mutableStateOf<Offset?>(null) } // non-null while long-press-dragging in full-page mode
    var imageContainerSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }

    // Immersive mode: hides our own top/bottom bars (below) AND the system
    // status/nav bars, matching the browser demo's ⤢ fullscreen toggle.
    ImmersiveSystemBars(hide = state.immersive)

    val pickFile = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val name = queryDisplayName(context, uri) ?: "comic"
            context.contentResolver.takePersistableUriPermission(
                uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            zoom = 1f; offsetX = 0f; offsetY = 0f
            viewModel.openComic(uri, name)
        }
    }

    fun resetZoom() { zoom = 1f; offsetX = 0f; offsetY = 0f }

    Scaffold(
        topBar = {
            if (!state.immersive) {
                TopAppBar(
                    title = { Text("Guided View", style = MaterialTheme.typography.titleMedium) },
                    actions = {
                        if (state.pages.isNotEmpty()) {
                            IconButton(onClick = { viewModel.resetToUploadScreen() }) { Text("＋") }
                            IconButton(onClick = { showLibrary = true }) { Text("▤") }
                            IconButton(onClick = { showSettings = true }) { Text("⚙") }
                            IconButton(onClick = { showDebug = true }) { Text("▦") }
                            IconButton(onClick = {
                                viewModel.setMode(if (state.mode == ReaderMode.GUIDED) ReaderMode.FULL_PAGE else ReaderMode.GUIDED)
                            }) { Text(if (state.mode == ReaderMode.FULL_PAGE) "▦" else "⛶") }
                            IconButton(onClick = { viewModel.setImmersive(true) }) { Text("⤢") }
                        }
                    }
                )
            }
        },
        bottomBar = {
            if (!state.immersive && state.pages.isNotEmpty()) {
                BottomAppBar {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        IconButton(onClick = { viewModel.go(-1) }) { Text("‹") }
                        Text(
                            progressText(state, viewModel.currentPanelCount()),
                            style = MaterialTheme.typography.labelSmall,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { resetZoom() }) { Text("⤾") }
                        IconButton(onClick = { viewModel.go(1) }) { Text("›") }
                    }
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier.fillMaxSize().padding(padding).background(MaterialTheme.colorScheme.background)
        ) {
            when {
                state.pages.isEmpty() && !state.loading -> {
                    UploadScreen(
                        onPick = { pickFile.launch(arrayOf("*/*")) },
                        error = state.errorMessage,
                        resumeName = state.resumeCandidate?.displayName
                    )
                }
                state.loading -> LoadingScreen(message = state.loadingMessage)
                else -> {
                    ReaderContent(
                        bitmap = state.currentBitmap,
                        box = state.currentBox,
                        zoom = zoom, offsetX = offsetX, offsetY = offsetY,
                        readingOrder = state.readingOrder,
                        // La lupa funciona en página completa Y en viñeta (mismo arreglo
                        // que se hizo en la demo web) -- solo se bloquea con zoom manual activo.
                        allowLoupe = zoom == 1f,
                        onZoomPanChange = { z, dx, dy -> zoom = z; offsetX = dx; offsetY = dy },
                        onSwipeNext = { viewModel.go(if (state.readingOrder == ReadingOrder.RTL) -1 else 1) },
                        onSwipePrev = { viewModel.go(if (state.readingOrder == ReadingOrder.RTL) 1 else -1) },
                        onLoupeChange = { loupeAt = it },
                        onContainerSizeChange = { imageContainerSize = it }
                    )
                    if (!state.immersive) {
                        ProgressBadge(
                            text = badgeText(state, viewModel.currentPanelCount()),
                            modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp)
                        )
                    } else {
                        IconButton(
                            onClick = { viewModel.setImmersive(false) },
                            modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)
                        ) { Text("⤡") }
                    }
                    loupeAt?.let { pos ->
                        Loupe(bitmap = state.currentBitmap, box = state.currentBox, screenPos = pos, containerSize = imageContainerSize)
                    }
                }
            }

            state.errorMessage?.let { msg ->
                if (state.pages.isNotEmpty()) {
                    ErrorBanner(message = msg, modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp))
                }
            }
        }
    }

    if (showSettings) {
        SettingsSheet(
            readingOrder = state.readingOrder,
            onOrderChange = { viewModel.setReadingOrder(it) },
            onSensitivityChange = { viewModel.setSensitivity(it) },
            onForceSingle = {
                val pageIndex = state.virtualIndex.getOrNull(state.currentIndex)?.pageIndex ?: return@SettingsSheet
                viewModel.forceSinglePanel(pageIndex, true)
            },
            onReDetect = {
                val pageIndex = state.virtualIndex.getOrNull(state.currentIndex)?.pageIndex ?: return@SettingsSheet
                viewModel.forceSinglePanel(pageIndex, false)
            },
            onRescanAll = { viewModel.rescanAll(); showSettings = false },
            onDismiss = { showSettings = false }
        )
    }

    if (showLibrary) {
        LibrarySheet(
            pageCount = state.pages.size,
            currentPageIndex = state.virtualIndex.getOrNull(state.currentIndex)?.pageIndex ?: -1,
            thumbnailFor = { viewModel.thumbnailFor(it) },
            onPick = { viewModel.goToPage(it); showLibrary = false },
            onDismiss = { showLibrary = false }
        )
    }

    if (showDebug) {
        val pageIndex = state.virtualIndex.getOrNull(state.currentIndex)?.pageIndex ?: 0
        DebugSheet(
            pageIndex = pageIndex,
            pageCount = state.pages.size,
            panels = viewModel.panelsForDebug(pageIndex),
            loadBitmap = { viewModel.bitmapForDebug(pageIndex) },
            onDismiss = { showDebug = false }
        )
    }
}

/** Hides the Android status/navigation bars while [hide] is true -- the other half of "immersive". */
@Composable
private fun ImmersiveSystemBars(hide: Boolean) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        val activity = view.context as? Activity ?: return
        LaunchedEffect(hide) {
            val window = activity.window
            val controller = WindowInsetsControllerCompat(window, view)
            if (hide) {
                WindowCompat.setDecorFitsSystemWindows(window, false)
                controller.hide(WindowInsetsCompat.Type.systemBars())
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                WindowCompat.setDecorFitsSystemWindows(window, true)
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
}

private fun progressText(state: com.guidedview.reader.viewmodel.ReaderUiState, panelCount: Int): String {
    val vp = state.virtualIndex.getOrNull(state.currentIndex) ?: return "—"
    return if (vp.panelIndex == -1 || state.mode == ReaderMode.FULL_PAGE) {
        "Página ${vp.pageIndex + 1}/${state.pages.size}"
    } else {
        "Página ${vp.pageIndex + 1}/${state.pages.size} · Viñeta ${vp.panelIndex + 1}/$panelCount"
    }
}

private fun badgeText(state: com.guidedview.reader.viewmodel.ReaderUiState, panelCount: Int): String? {
    val vp = state.virtualIndex.getOrNull(state.currentIndex) ?: return null
    if (state.mode == ReaderMode.FULL_PAGE || panelCount <= 1) return null
    return if (vp.panelIndex == -1) "$panelCount viñetas en esta página" else "viñeta ${vp.panelIndex + 1} / $panelCount"
}

@Composable
private fun UploadScreen(onPick: () -> Unit, error: String?, resumeName: String?) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text("Cada viñeta, una página.", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(12.dp))
        Text(
            "Detección de viñetas por gutters (geométrica, sin ML) — CBZ, CBR (RAR4) y PDF.",
            style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onPick) { Text("Elegir archivo") }
        resumeName?.let {
            Spacer(Modifier.height(8.dp))
            Text("Retomando automáticamente: $it…", style = MaterialTheme.typography.bodySmall)
        }
        error?.let {
            Spacer(Modifier.height(16.dp))
            Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun LoadingScreen(message: String) {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        // No spinner on purpose -- a continuously-animated spinner forces
        // needless partial refreshes on e-ink. See README.txt.
        Box(Modifier.size(18.dp).border(2.dp, MaterialTheme.colorScheme.primary))
        Spacer(Modifier.height(12.dp))
        Text(message, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
    }
}

@Composable
private fun ReaderContent(
    bitmap: Bitmap?,
    box: com.guidedview.reader.detection.Panel?,
    zoom: Float, offsetX: Float, offsetY: Float,
    readingOrder: ReadingOrder,
    allowLoupe: Boolean,
    onZoomPanChange: (Float, Float, Float) -> Unit,
    onSwipeNext: () -> Unit,
    onSwipePrev: () -> Unit,
    onLoupeChange: (Offset?) -> Unit,
    onContainerSizeChange: (androidx.compose.ui.unit.IntSize) -> Unit
) {
    Box(modifier = Modifier.fillMaxSize()) {
        if (bitmap != null && box != null) {
            val cropped = remember(bitmap, box) {
                Bitmap.createBitmap(bitmap, box.x, box.y, box.w.coerceAtLeast(1), box.h.coerceAtLeast(1))
            }
            Image(
                bitmap = cropped.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier
                    .fillMaxSize()
                    .onGloballyPositioned { coords -> onContainerSizeChange(coords.size) }
                    .graphicsLayer(scaleX = zoom, scaleY = zoom, translationX = offsetX, translationY = offsetY)
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, gestureZoom, _ ->
                            val newZoom = (zoom * gestureZoom).coerceIn(1f, 4f)
                            onZoomPanChange(newZoom, offsetX + pan.x, offsetY + pan.y)
                        }
                    }
            )
        }

        // Swipe navigation across the whole reader (drag distance threshold).
        Box(
            Modifier.fillMaxSize().pointerInput(readingOrder) {
                var totalDrag = 0f
                detectHorizontalDragGestures(
                    onDragStart = { totalDrag = 0f },
                    onDragEnd = {
                        if (abs(totalDrag) > 120f) {
                            if (totalDrag < 0) onSwipeNext() else onSwipePrev()
                        }
                    }
                ) { _, dragAmount -> totalDrag += dragAmount }
            }
        )

        // Left/right tap zones (28% each side) + long-press-drag loupe in the middle,
        // same layout as the browser demo.
        Row(Modifier.fillMaxSize()) {
            Box(
                Modifier.fillMaxHeight().weight(0.28f)
                    .pointerInput(Unit) { detectTapGestures(onTap = { onSwipePrev() }) }
            )
            Box(
                Modifier.fillMaxHeight().weight(0.44f)
                    .pointerInput(allowLoupe) {
                        if (allowLoupe) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { pos -> onLoupeChange(pos) },
                                onDrag = { change, _ -> onLoupeChange(change.position) },
                                onDragEnd = { onLoupeChange(null) },
                                onDragCancel = { onLoupeChange(null) }
                            )
                        }
                    }
            )
            Box(
                Modifier.fillMaxHeight().weight(0.28f)
                    .pointerInput(Unit) { detectTapGestures(onTap = { onSwipeNext() }) }
            )
        }
    }
}

/**
 * Rectangular magnifier: shows a modestly-zoomed crop of the full page (or
 * panel) around [screenPos]. Maps the touch point to source-bitmap pixels
 * using the ACTUAL on-screen size of the displayed image ([containerSize],
 * captured via Modifier.onGloballyPositioned on the Image in ReaderContent),
 * replicating the same "fit and center" math ContentScale.Fit performs --
 * this is the piece that was left as a known gap in the previous pass, now
 * wired up properly.
 */
@Composable
private fun Loupe(
    bitmap: Bitmap?,
    box: com.guidedview.reader.detection.Panel?,
    screenPos: Offset,
    containerSize: androidx.compose.ui.unit.IntSize
) {
    if (bitmap == null || box == null) return
    if (containerSize.width <= 0 || containerSize.height <= 0) return

    val contentAspect = box.w.toFloat() / box.h.toFloat()
    val containerAspect = containerSize.width.toFloat() / containerSize.height.toFloat()
    val dispW: Float; val dispH: Float
    if (contentAspect > containerAspect) {
        dispW = containerSize.width.toFloat(); dispH = dispW / contentAspect
    } else {
        dispH = containerSize.height.toFloat(); dispW = dispH * contentAspect
    }
    val dispX = (containerSize.width - dispW) / 2f
    val dispY = (containerSize.height - dispH) / 2f
    val nx = ((screenPos.x - dispX) / dispW).coerceIn(0f, 1f)
    val ny = ((screenPos.y - dispY) / dispH).coerceIn(0f, 1f)

    Box(
        modifier = Modifier
            .size(220.dp, 150.dp)
            .border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(10.dp))
            .background(Color.White, RoundedCornerShape(10.dp))
    ) {
        val zoomFactor = 1.5f
        val srcW = (box.w / zoomFactor).toInt().coerceAtLeast(1)
        val srcH = (box.h / zoomFactor).toInt().coerceAtLeast(1)
        val cx = (nx * box.w).toInt().coerceIn(0, box.w)
        val cy = (ny * box.h).toInt().coerceIn(0, box.h)
        val srcX = (cx - srcW / 2).coerceIn(0, (box.w - srcW).coerceAtLeast(0))
        val srcY = (cy - srcH / 2).coerceIn(0, (box.h - srcH).coerceAtLeast(0))
        val crop = remember(bitmap, srcX, srcY, srcW, srcH) {
            Bitmap.createBitmap(
                bitmap, box.x + srcX, box.y + srcY,
                srcW.coerceAtMost(bitmap.width - 1), srcH.coerceAtMost(bitmap.height - 1)
            )
        }
        Image(bitmap = crop.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize())
    }
}

@Composable
private fun ProgressBadge(text: String?, modifier: Modifier = Modifier) {
    if (text == null) return
    Surface(
        modifier = modifier, color = MaterialTheme.colorScheme.background,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline), shape = MaterialTheme.shapes.small
    ) {
        Text(text, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun ErrorBanner(message: String, modifier: Modifier = Modifier) {
    Surface(modifier = modifier, color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium) {
        Text(message, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsSheet(
    readingOrder: ReadingOrder,
    onOrderChange: (ReadingOrder) -> Unit,
    onSensitivityChange: (Int) -> Unit,
    onForceSingle: () -> Unit,
    onReDetect: () -> Unit,
    onRescanAll: () -> Unit,
    onDismiss: () -> Unit
) {
    var sensitivity by remember { mutableStateOf(26f) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(20.dp)) {
            Text("Ajustes", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(16.dp))
            Text("Sensibilidad del detector: ${sensitivity.toInt()}")
            Slider(
                value = sensitivity, onValueChange = { sensitivity = it },
                onValueChangeFinished = { onSensitivityChange(sensitivity.toInt()) },
                valueRange = 8f..90f
            )
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = readingOrder == ReadingOrder.LTR, onClick = { onOrderChange(ReadingOrder.LTR) }, label = { Text("LTR") })
                FilterChip(selected = readingOrder == ReadingOrder.RTL, onClick = { onOrderChange(ReadingOrder.RTL) }, label = { Text("RTL") })
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onForceSingle) { Text("Página = 1 panel") }
                OutlinedButton(onClick = onReDetect) { Text("Re-detectar") }
            }
            Spacer(Modifier.height(16.dp))
            Text("Empezar de cero", style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.height(4.dp))
            OutlinedButton(onClick = onRescanAll, modifier = Modifier.fillMaxWidth()) {
                Text("Reescanear todo el libro")
            }
            Text(
                "Borra el análisis guardado y las correcciones manuales, y vuelve a detectar viñeta por viñeta desde cero.",
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LibrarySheet(
    pageCount: Int,
    currentPageIndex: Int,
    thumbnailFor: (Int) -> Bitmap?,
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text("Todas las páginas", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(16.dp))
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 84.dp),
            modifier = Modifier.fillMaxWidth().height(420.dp).padding(horizontal = 12.dp),
            contentPadding = PaddingValues(4.dp)
        ) {
            items(pageCount) { i ->
                val thumb = thumbnailFor(i)
                Box(
                    Modifier
                        .padding(4.dp)
                        .border(
                            if (i == currentPageIndex) 2.dp else 1.dp,
                            if (i == currentPageIndex) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                        )
                        .pointerInput(i) { detectTapGestures(onTap = { onPick(i) }) }
                ) {
                    if (thumb != null) {
                        Image(bitmap = thumb.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxWidth())
                    } else {
                        Box(Modifier.fillMaxWidth().height(100.dp))
                    }
                    Text(
                        "${i + 1}", style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.align(Alignment.BottomStart).background(MaterialTheme.colorScheme.background).padding(2.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DebugSheet(
    pageIndex: Int,
    pageCount: Int,
    panels: List<com.guidedview.reader.detection.Panel>,
    loadBitmap: suspend () -> Bitmap?,
    onDismiss: () -> Unit
) {
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(pageIndex) { bitmap = loadBitmap() }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(16.dp)) {
            Text("DEBUG — página ${pageIndex + 1}/$pageCount, ${panels.size} viñetas", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(8.dp))
            val bmp = bitmap
            if (bmp != null) {
                Box(Modifier.fillMaxWidth().height(420.dp)) {
                    Image(bitmap = bmp.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize())
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val sx = size.width / bmp.width
                        val sy = size.height / bmp.height
                        panels.forEach { p ->
                            drawRect(
                                color = Color.Black,
                                topLeft = Offset(p.x * sx, p.y * sy),
                                size = androidx.compose.ui.geometry.Size(p.w * sx, p.h * sy),
                                style = Stroke(width = 2f)
                            )
                        }
                    }
                }
            } else {
                Box(Modifier.fillMaxWidth().height(420.dp), contentAlignment = Alignment.Center) { Text("Cargando…") }
            }
        }
    }
}

private fun queryDisplayName(context: android.content.Context, uri: android.net.Uri): String? {
    val cursor = context.contentResolver.query(uri, null, null, null, null) ?: return null
    cursor.use {
        val nameIndex = it.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
        if (it.moveToFirst() && nameIndex >= 0) return it.getString(nameIndex)
    }
    return null
}
