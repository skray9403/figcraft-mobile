package com.figcraft.mobile.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AddBox
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.figcraft.mobile.R
import uniffi.figcraft_bridge_mobile.LayerSummary

@Composable
fun StudioRoute(vm: StudioViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    StudioScreen(state = state, onEvent = vm::onEvent)
}

@Composable
fun StudioScreen(
    state: StudioUiState,
    onEvent: (StudioEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current.density

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .onSizeChanged { size ->
                onEvent(StudioEvent.ViewportChanged(size.width, size.height, density))
            },
    ) {
        // 1. Live tiny-skia RGBA Canvas + Touch Gestures
        val gestureModifier = if (state.sketchMode) {
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { onEvent(StudioEvent.SketchStart(it)) },
                        onDrag = { change, _ ->
                            change.consume()
                            onEvent(StudioEvent.SketchMove(change.position))
                        },
                        onDragEnd = { onEvent(StudioEvent.SketchEnd) },
                    )
                }
        } else {
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTransformGestures { centroid, pan, zoom, _ ->
                        onEvent(StudioEvent.PanZoom(pan.x, pan.y, zoom, centroid.x, centroid.y))
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        onEvent(StudioEvent.TapCanvas(offset.x, offset.y))
                    }
                }
        }

        Box(modifier = gestureModifier) {
            state.canvasBitmap?.let { bmp ->
                Image(
                    bitmap = bmp,
                    contentDescription = null,
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            // Live Mockzo Sketch Trail Overlay
            if (state.activeStroke.size >= 2) {
                val strokeColor = MaterialTheme.colorScheme.primary
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val path = Path().apply {
                        moveTo(state.activeStroke.first().x, state.activeStroke.first().y)
                        for (i in 1 until state.activeStroke.size) {
                            lineTo(state.activeStroke[i].x, state.activeStroke[i].y)
                        }
                    }
                    drawPath(
                        path = path,
                        color = strokeColor,
                        style = Stroke(width = 7f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
            }
        }

        // 2. Top Floating Expressive Pill Bar
        TopFloatingToolbar(
            zoomPercent = state.zoomPercent,
            darkCanvas = state.darkCanvas,
            onUndo = { onEvent(StudioEvent.Undo) },
            onRedo = { onEvent(StudioEvent.Redo) },
            onResetZoom = { onEvent(StudioEvent.ResetView) },
            onToggleTheme = { onEvent(StudioEvent.ToggleDarkCanvas) },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 12.dp, start = 16.dp, end = 16.dp),
        )

        // 3. Bottom Dock + Expressive Contextual Tray
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AnimatedVisibility(
                visible = state.activeTab != null,
                enter = slideInVertically { it / 2 } + fadeIn(),
                exit = slideOutVertically { it / 2 } + fadeOut(),
            ) {
                when (state.activeTab) {
                    StudioTab.INSERT -> WirezoInsertTray(
                        onInsert = { onEvent(StudioEvent.InsertBlock(it)) },
                    )
                    StudioTab.SKETCH -> MockzoSketchBanner()
                    StudioTab.LAYERS -> LayersTray(
                        layers = state.layers,
                        onSelect = { onEvent(StudioEvent.SelectLayer(it)) },
                        onToggleVisibility = { id, vis ->
                            onEvent(StudioEvent.ToggleLayerVisibility(id, vis))
                        },
                        onDelete = { onEvent(StudioEvent.DeleteSelected) },
                    )
                    StudioTab.INSPECT -> InspectTray(
                        selected = state.selectedLayer,
                        onRadius = { onEvent(StudioEvent.UpdateCornerRadius(it)) },
                        onOpacity = { onEvent(StudioEvent.UpdateOpacity(it)) },
                        onFill = { onEvent(StudioEvent.UpdateFillColor(it)) },
                    )
                    null -> Unit
                }
            }

            ExpressiveBottomDock(
                activeTab = state.activeTab,
                onSelectTab = { onEvent(StudioEvent.SelectTab(it)) },
            )
        }
    }
}

@Composable
private fun TopFloatingToolbar(
    zoomPercent: Int,
    darkCanvas: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onResetZoom: () -> Unit,
    onToggleTheme: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
        tonalElevation = 6.dp,
        shadowElevation = 6.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IconButton(onClick = onUndo) {
                Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = stringResource(R.string.action_undo))
            }
            IconButton(onClick = onRedo) {
                Icon(Icons.AutoMirrored.Rounded.Redo, contentDescription = stringResource(R.string.action_redo))
            }
            Surface(
                onClick = onResetZoom,
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Text(
                    text = "$zoomPercent%",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
            IconButton(onClick = onToggleTheme) {
                Icon(
                    imageVector = if (darkCanvas) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                    contentDescription = stringResource(R.string.action_toggle_theme),
                )
            }
        }
    }
}

@Composable
private fun ExpressiveBottomDock(
    activeTab: StudioTab?,
    onSelectTab: (StudioTab) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(32.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
        tonalElevation = 8.dp,
        shadowElevation = 10.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DockButton(
                label = stringResource(R.string.tab_insert),
                icon = Icons.Rounded.AddBox,
                selected = activeTab == StudioTab.INSERT,
                onClick = { onSelectTab(StudioTab.INSERT) },
            )
            DockButton(
                label = stringResource(R.string.tab_sketch),
                icon = Icons.Rounded.Draw,
                selected = activeTab == StudioTab.SKETCH,
                onClick = { onSelectTab(StudioTab.SKETCH) },
            )
            DockButton(
                label = stringResource(R.string.tab_layers),
                icon = Icons.Rounded.Layers,
                selected = activeTab == StudioTab.LAYERS,
                onClick = { onSelectTab(StudioTab.LAYERS) },
            )
            DockButton(
                label = stringResource(R.string.tab_inspect),
                icon = Icons.Rounded.Tune,
                selected = activeTab == StudioTab.INSPECT,
                onClick = { onSelectTab(StudioTab.INSPECT) },
            )
        }
    }
}

@Composable
private fun DockButton(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val bg = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    val fg = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(22.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(imageVector = icon, contentDescription = label, tint = fg, modifier = Modifier.size(20.dp))
        if (selected) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = fg,
            )
        }
    }
}

private data class BlockPreset(val id: String, val label: String)

private val WIREZO_BLOCKS = listOf(
    BlockPreset("m3_phone_frame", "Phone Frame"),
    BlockPreset("m3_top_bar", "Top App Bar"),
    BlockPreset("m3_bottom_bar", "Floating Dock"),
    BlockPreset("m3_card", "Expressive Card"),
    BlockPreset("m3_fab", "Squircle FAB"),
    BlockPreset("m3_button", "Pill Button"),
    BlockPreset("m3_input", "Text Field"),
    BlockPreset("m3_avatar_row", "List Item Row"),
)

@Composable
private fun WirezoInsertTray(onInsert: (String) -> Unit) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.96f),
        tonalElevation = 6.dp,
    ) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 260.dp),
        ) {
            items(WIREZO_BLOCKS, key = { it.id }) { block ->
                FilledTonalButton(
                    onClick = { onInsert(block.id) },
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.height(48.dp),
                ) {
                    Text(text = block.label, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun MockzoSketchBanner() {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.94f),
    ) {
        Text(
            text = stringResource(R.string.sketch_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
}

@Composable
private fun LayersTray(
    layers: List<LayerSummary>,
    onSelect: (Long) -> Unit,
    onToggleVisibility: (Long, Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.96f),
        tonalElevation = 6.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Layers (${layers.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                IconButton(onClick = onDelete) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = stringResource(R.string.action_delete))
                }
            }
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 220.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(layers, key = { it.id.toLong() }) { layer ->
                    val bg = if (layer.selected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        Color.Transparent
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(bg)
                            .clickable { onSelect(layer.id.toLong()) }
                            .padding(
                                start = (12 + layer.depth.toInt() * 14).dp,
                                end = 8.dp,
                                top = 6.dp,
                                bottom = 6.dp,
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = layer.name,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (layer.selected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                            Text(
                                text = "${layer.kind} · ${layer.width.toInt()}×${layer.height.toInt()}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { onToggleVisibility(layer.id.toLong(), layer.visible) }) {
                            Icon(
                                imageVector = if (layer.visible) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

private val SWATCHES = listOf("#6750A4", "#EADDFF", "#006874", "#B3261E", "#2B2930", "#FEF7FF")

@Composable
private fun InspectTray(
    selected: LayerSummary?,
    onRadius: (Float) -> Unit,
    onOpacity: (Float) -> Unit,
    onFill: (String) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.96f),
        tonalElevation = 6.dp,
    ) {
        if (selected == null) {
            Text(
                text = "Tap any layer on the canvas to inspect",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(18.dp),
            )
            return@Surface
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "${selected.name} (${selected.kind})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "Corner Radius: ${selected.cornerRadius.toInt()}dp",
                style = MaterialTheme.typography.labelMedium,
            )
            Slider(
                value = selected.cornerRadius.toFloat().coerceIn(0f, 64f),
                onValueChange = onRadius,
                valueRange = 0f..64f,
            )
            Text(
                text = "Opacity: ${(selected.opacity * 100).toInt()}%",
                style = MaterialTheme.typography.labelMedium,
            )
            Slider(
                value = selected.opacity.coerceIn(0.05f, 1f),
                onValueChange = onOpacity,
                valueRange = 0.05f..1f,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SWATCHES.forEach { hex ->
                    val parsed = Color(android.graphics.Color.parseColor(hex))
                    Spacer(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(parsed)
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                            .clickable { onFill(hex) },
                    )
                }
            }
        }
    }
}
