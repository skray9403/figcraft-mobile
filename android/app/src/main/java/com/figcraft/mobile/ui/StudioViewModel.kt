package com.figcraft.mobile.ui

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.figcraft_bridge_mobile.MobileFigCraftSession
import uniffi.figcraft_bridge_mobile.SketchPoint
import java.nio.ByteBuffer
import kotlin.math.roundToInt

class StudioViewModel : ViewModel() {

    private val _state = MutableStateFlow(StudioUiState())
    val state: StateFlow<StudioUiState> = _state.asStateFlow()

    private var session: MobileFigCraftSession? = null

    fun onEvent(event: StudioEvent) {
        when (event) {
            is StudioEvent.ViewportChanged -> initOrResize(event.widthPx, event.heightPx, event.dpr)
            is StudioEvent.PanZoom -> runEngine { s ->
                val vp = s.panZoom(
                    event.dx.toDouble(),
                    event.dy.toDouble(),
                    event.zoomDelta.toDouble(),
                    event.focalX.toDouble(),
                    event.focalY.toDouble(),
                )
                _state.update { it.copy(zoomPercent = (vp.zoom * 100.0).roundToInt()) }
            }
            is StudioEvent.TapCanvas -> runEngine { s ->
                s.tapSelect(event.x.toDouble(), event.y.toDouble())
            }
            is StudioEvent.SketchStart -> _state.update {
                it.copy(activeStroke = listOf(event.point))
            }
            is StudioEvent.SketchMove -> _state.update {
                it.copy(activeStroke = it.activeStroke + event.point)
            }
            StudioEvent.SketchEnd -> commitStroke()
            is StudioEvent.SelectTab -> _state.update { current ->
                val next = if (current.activeTab == event.tab) null else event.tab
                current.copy(
                    activeTab = next,
                    sketchMode = next == StudioTab.SKETCH,
                )
            }
            is StudioEvent.InsertBlock -> runEngine(toast = "Inserted ${event.blockKind}") { s ->
                s.insertUiBlock(event.blockKind, true, 0.0, 0.0)
                _state.update { it.copy(activeTab = null) }
            }
            is StudioEvent.SelectLayer -> runEngine { s ->
                s.selectLayer(event.nodeId.toULong())
            }
            is StudioEvent.ToggleLayerVisibility -> runEngine { s ->
                val vis = !event.currentlyVisible
                s.runCommand("node.set", """{"ids":[${event.nodeId}],"visible":$vis}""")
            }
            is StudioEvent.UpdateCornerRadius -> runEngine { s ->
                s.updateSelectedProps("""{"cornerRadius":${event.radius}}""")
            }
            is StudioEvent.UpdateOpacity -> runEngine { s ->
                s.updateSelectedProps("""{"opacity":${event.opacity}}""")
            }
            is StudioEvent.UpdateFillColor -> runEngine { s ->
                s.updateSelectedProps("""{"fill":"${event.hex}"}""")
            }
            StudioEvent.Undo -> runEngine(toast = "Undone") { it.undo() }
            StudioEvent.Redo -> runEngine(toast = "Redone") { it.redo() }
            StudioEvent.DeleteSelected -> runEngine(toast = "Deleted layer") { it.deleteSelected() }
            StudioEvent.ResetView -> runEngine { s ->
                val vp = s.resetView()
                _state.update { it.copy(zoomPercent = (vp.zoom * 100.0).roundToInt()) }
            }
            StudioEvent.ToggleDarkCanvas -> {
                val nextDark = !_state.value.darkCanvas
                _state.update { it.copy(darkCanvas = nextDark) }
                runEngine { s -> s.setDarkMode(nextDark) }
            }
            StudioEvent.DismissToast -> _state.update { it.copy(statusToast = null) }
        }
    }

    private fun initOrResize(widthPx: Int, heightPx: Int, dpr: Float) {
        if (widthPx <= 0 || heightPx <= 0) return
        viewModelScope.launch {
            withContext(Dispatchers.Default) {
                val current = session
                if (current == null) {
                    session = MobileFigCraftSession(
                        widthPx.toUInt(),
                        heightPx.toUInt(),
                        dpr,
                        _state.value.darkCanvas,
                    )
                } else {
                    current.resizeViewport(widthPx.toUInt(), heightPx.toUInt(), dpr)
                }
            }
            refreshFrameAndLayers()
        }
    }

    private fun commitStroke() {
        val points = _state.value.activeStroke
        _state.update { it.copy(activeStroke = emptyList()) }
        if (points.size < 3) return
        val rustPoints = points.map { SketchPoint(it.x.toDouble(), it.y.toDouble()) }
        runEngine(toast = "Converted sketch to layer") { s ->
            s.commitSketchStroke(rustPoints)
        }
    }

    private fun runEngine(
        toast: String? = null,
        block: (MobileFigCraftSession) -> Unit,
    ) {
        val s = session ?: return
        viewModelScope.launch {
            val error = withContext(Dispatchers.Default) {
                runCatching { block(s) }.exceptionOrNull()
            }
            if (error != null) {
                _state.update { it.copy(statusToast = error.message ?: "Engine error") }
            } else {
                if (toast != null) {
                    _state.update { it.copy(statusToast = toast) }
                }
                refreshFrameAndLayers()
            }
        }
    }

    private suspend fun refreshFrameAndLayers() {
        val s = session ?: return
        val (bitmap, layers, zoomPct) = withContext(Dispatchers.Default) {
            val frame = s.renderRgba()
            val bmp = Bitmap.createBitmap(
                frame.width.toInt(),
                frame.height.toInt(),
                Bitmap.Config.ARGB_8888,
            )
            bmp.copyPixelsFromBuffer(ByteBuffer.wrap(frame.rgbaPremul))
            val tree = s.listLayers()
            val vp = s.getViewport()
            Triple(bmp.asImageBitmap(), tree, (vp.zoom * 100.0).roundToInt())
        }
        _state.update { current ->
            current.copy(
                canvasBitmap = bitmap,
                layers = layers,
                selectedLayer = layers.firstOrNull { it.selected },
                zoomPercent = zoomPct,
            )
        }
    }

    override fun onCleared() {
        session?.close()
        session = null
        super.onCleared()
    }
}
