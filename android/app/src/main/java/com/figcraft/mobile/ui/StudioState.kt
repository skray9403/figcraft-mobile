package com.figcraft.mobile.ui

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import uniffi.figcraft_bridge_mobile.LayerSummary

enum class StudioTab {
    INSERT,
    SKETCH,
    LAYERS,
    INSPECT,
}

@Immutable
data class StudioUiState(
    val canvasBitmap: ImageBitmap? = null,
    val zoomPercent: Int = 100,
    val activeTab: StudioTab? = null,
    val sketchMode: Boolean = false,
    val activeStroke: List<Offset> = emptyList(),
    val layers: List<LayerSummary> = emptyList(),
    val selectedLayer: LayerSummary? = null,
    val darkCanvas: Boolean = true,
    val statusToast: String? = null,
)

sealed interface StudioEvent {
    data class ViewportChanged(val widthPx: Int, val heightPx: Int, val dpr: Float) : StudioEvent
    data class PanZoom(val dx: Float, val dy: Float, val zoomDelta: Float, val focalX: Float, val focalY: Float) : StudioEvent
    data class TapCanvas(val x: Float, val y: Float) : StudioEvent
    data class SketchStart(val point: Offset) : StudioEvent
    data class SketchMove(val point: Offset) : StudioEvent
    data object SketchEnd : StudioEvent
    data class SelectTab(val tab: StudioTab?) : StudioEvent
    data class InsertBlock(val blockKind: String) : StudioEvent
    data class SelectLayer(val nodeId: Long) : StudioEvent
    data class ToggleLayerVisibility(val nodeId: Long, val currentlyVisible: Boolean) : StudioEvent
    data class UpdateCornerRadius(val radius: Float) : StudioEvent
    data class UpdateOpacity(val opacity: Float) : StudioEvent
    data class UpdateFillColor(val hex: String) : StudioEvent
    data object Undo : StudioEvent
    data object Redo : StudioEvent
    data object DeleteSelected : StudioEvent
    data object ResetView : StudioEvent
    data object ToggleDarkCanvas : StudioEvent
    data object DismissToast : StudioEvent
}
