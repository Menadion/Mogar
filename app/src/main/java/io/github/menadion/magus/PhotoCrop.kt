package io.github.menadion.magus

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

// Full-screen framing step shown after picking a profile picture on Setup or the Family page.
// Saves the square inside the circle as a 128 x 128 JPEG (see Photos).
@Composable
fun PhotoCropScreen(
    uri: Uri,
    onCancel: () -> Unit,
    onSave: (ByteArray) -> Unit,
    onError: (String) -> Unit,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()

    var bitmap by remember(uri) { mutableStateOf<Bitmap?>(null) }
    val imageBitmap = remember(bitmap) { bitmap?.asImageBitmap() }
    var zoom by rememberSaveable(uri.toString()) { mutableFloatStateOf(Photos.MIN_ZOOM) }
    var u by rememberSaveable(uri.toString()) { mutableFloatStateOf(0f) }
    var v by rememberSaveable(uri.toString()) { mutableFloatStateOf(0f) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(uri) {
        runCatching { withContext(Dispatchers.IO) { Photos.loadForCrop(context, uri) } }
            .onSuccess { loaded ->
                val clamped = Photos.clampCrop(loaded.width, loaded.height, zoom, u, v)
                zoom = clamped.zoom
                u = clamped.u
                v = clamped.v
                bitmap = loaded
            }
            .onFailure { onError(context.getString(R.string.cant_read_picture)) }
    }

    BackHandler(enabled = !saving) { onCancel() }

    Surface(modifier = Modifier.fillMaxSize(), color = colors.surface) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 64.dp)
                    .padding(start = 4.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(onClick = onCancel, enabled = !saving, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.cancel))
                }
                Text(
                    stringResource(R.string.crop_picture_title),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f),
                )
                val moved = zoom > 1.001f || abs(u) > 0.001f || abs(v) > 0.001f
                TextButton(
                    onClick = { zoom = Photos.MIN_ZOOM; u = 0f; v = 0f },
                    enabled = moved && !saving,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.crop_reset)) }
            }

            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                val bmp = bitmap
                val img = imageBitmap
                if (bmp == null || img == null) {
                    Text(stringResource(R.string.working), color = colors.onSurfaceVariant)
                } else {
                    val boxDp = minOf(maxWidth, maxHeight, 360.dp)
                    val insetDp = 12.dp
                    val boxPx = with(LocalDensity.current) { boxDp.toPx() }
                    val insetPx = with(LocalDensity.current) { insetDp.toPx() }
                    val circleDiameter = (boxPx - 2f * insetPx).coerceAtLeast(1f)

                    Box(
                        modifier = Modifier
                            .size(boxDp)
                            .clip(MaterialTheme.shapes.large)
                            .background(Color.Black)
                            .pointerInput(uri, circleDiameter, bmp) {
                                detectTransformGestures { _, pan, gestureZoom, _ ->
                                    if (saving) return@detectTransformGestures
                                    val nextZ = (zoom * gestureZoom).coerceIn(Photos.MIN_ZOOM, Photos.MAX_ZOOM)
                                    val c = Photos.clampCrop(
                                        bmp.width,
                                        bmp.height,
                                        nextZ,
                                        u + pan.x / (circleDiameter * nextZ),
                                        v + pan.y / (circleDiameter * nextZ),
                                    )
                                    zoom = c.zoom
                                    u = c.u
                                    v = c.v
                                }
                            },
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val d = (size.minDimension - 2f * insetDp.toPx()).coerceAtLeast(1f)
                            val baseSide = min(bmp.width, bmp.height).toFloat()
                            val pxScale = (d / baseSide) * zoom
                            val drawnW = bmp.width * pxScale
                            val drawnH = bmp.height * pxScale
                            val drawLeft = (size.width - drawnW) / 2f + u * d * zoom
                            val drawTop = (size.height - drawnH) / 2f + v * d * zoom

                            drawImage(
                                image = img,
                                dstOffset = IntOffset(drawLeft.roundToInt(), drawTop.roundToInt()),
                                dstSize = IntSize(drawnW.roundToInt().coerceAtLeast(1), drawnH.roundToInt().coerceAtLeast(1)),
                            )

                            val hole = Path().apply {
                                fillType = PathFillType.EvenOdd
                                addRect(Rect(0f, 0f, size.width, size.height))
                                addOval(
                                    Rect(
                                        offset = Offset((size.width - d) / 2f, (size.height - d) / 2f),
                                        size = Size(d, d),
                                    )
                                )
                            }
                            drawPath(hole, color = Color.Black.copy(alpha = 0.58f))
                            drawCircle(
                                color = Color.White.copy(alpha = 0.85f),
                                radius = d / 2f,
                                style = Stroke(width = 2.dp.toPx()),
                            )
                        }
                    }
                }
            }

            val zoomLabel = stringResource(R.string.crop_zoom)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    stringResource(R.string.crop_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        zoomLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onSurfaceVariant,
                    )
                    Slider(
                        value = zoom,
                        onValueChange = { z ->
                            bitmap?.let { bmp ->
                                val c = Photos.clampCrop(bmp.width, bmp.height, z, u, v)
                                zoom = c.zoom
                                u = c.u
                                v = c.v
                            }
                        },
                        valueRange = Photos.MIN_ZOOM..Photos.MAX_ZOOM,
                        enabled = bitmap != null && !saving,
                        modifier = Modifier
                            .weight(1f)
                            .semantics { contentDescription = zoomLabel },
                    )
                    Text(
                        String.format(Locale.US, "%.1f×", zoom),
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onSurfaceVariant,
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    FilledTonalButton(
                        onClick = onCancel,
                        enabled = !saving,
                        shape = CircleShape,
                        modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                    ) { Text(stringResource(R.string.cancel), textAlign = TextAlign.Center) }
                    Button(
                        onClick = {
                            val bmp = bitmap ?: return@Button
                            saving = true
                            scope.launch {
                                runCatching { withContext(Dispatchers.Default) { Photos.cropToJpeg(bmp, zoom, u, v) } }
                                    .onSuccess { onSave(it) }
                                    .onFailure {
                                        saving = false
                                        onError(context.getString(R.string.cant_read_picture))
                                    }
                            }
                        },
                        enabled = bitmap != null && !saving,
                        shape = CircleShape,
                        modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                    ) {
                        Text(
                            stringResource(if (saving) R.string.saving else R.string.save),
                            style = MaterialTheme.typography.titleSmall,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}
