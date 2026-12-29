package com.capsopasme.scanner.feature.scan

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.SurfaceRequest
import androidx.camera.viewfinder.compose.MutableCoordinateTransformer
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.capsopasme.scanner.core.model.PageFilter
import com.capsopasme.scanner.core.model.Quad
import com.capsopasme.scanner.core.ui.LightSystemBarIcons
import com.capsopasme.scanner.core.ui.R as UiR
import com.capsopasme.scanner.core.ui.ScannerTheme
import com.capsopasme.scanner.core.ui.label
import java.io.File
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun ScanScreen(key: ScanKey, onClose: () -> Unit, onSaved: (String, String?) -> Unit) {
    LightSystemBarIcons()
    // The viewfinder is always dark, whatever the system theme, so that colours can be judged.
    ScannerTheme(darkTheme = true) {
        if (rememberCameraPermission()) Camera(key, onClose, onSaved) else PermissionRequest(onClose)
    }
}

@Composable
private fun Camera(key: ScanKey, onClose: () -> Unit, onSaved: (String, String?) -> Unit) {
    val viewModel = hiltViewModel<ScanViewModel, ScanViewModel.Factory> { it.create(key) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val request by viewModel.surfaceRequest.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(owner, attempt) { viewModel.runCamera(owner) }
    LifecycleResumeEffect(viewModel) {
        viewModel.setInFront(true)
        onPauseOrDispose { viewModel.setInFront(false) }
    }

    val currentOnSaved by rememberUpdatedState(onSaved)
    LaunchedEffect(state.result) { state.result?.let { currentOnSaved(it.documentId, it.reviewPageId) } }
    KeepScreenOn()

    // Leaving never throws scanned pages away: with some taken, every way out leads to the document.
    val leave = { if (!viewModel.finish()) onClose() }
    BackHandler(enabled = state.pageCount > 0, onBack = leave)
    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MAX_IMPORT),
        viewModel::import,
    )

    if (state.camera == CameraStatus.Unavailable) {
        Notice(
            title = stringResource(R.string.scan_unavailable_title),
            text = stringResource(R.string.scan_unavailable_text),
            action = stringResource(R.string.scan_retry),
            onAction = { attempt++ },
            onClose = leave,
        )
    } else {
        ScanContent(
            state = state,
            outline = viewModel.outline,
            autoShutter = viewModel.autoShutter,
            actions = ScanActions(
                onClose = leave,
                onToggleTorch = viewModel::toggleTorch,
                onToggleAuto = viewModel::toggleAutoCapture,
                onSetBatch = viewModel::setBatch,
                onSetFilter = viewModel::setFilter,
                onCapture = viewModel::capture,
                onImport = {
                    photoPicker.launch(
                        PickVisualMediaRequest.Builder()
                            .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            .setMaxItems(MAX_IMPORT)
                            .setOrderedSelection(true)
                            .build(),
                    )
                },
                onDismissProblem = viewModel::dismissProblem,
            ),
            viewfinder = { request?.let { Viewfinder(it, viewModel::focusOn) } },
        )
    }
}

internal class ScanActions(
    val onClose: () -> Unit = {},
    val onToggleTorch: () -> Unit = {},
    val onToggleAuto: () -> Unit = {},
    val onSetBatch: (Boolean) -> Unit = {},
    val onSetFilter: (PageFilter) -> Unit = {},
    val onCapture: () -> Unit = {},
    val onImport: () -> Unit = {},
    val onDismissProblem: () -> Unit = {},
)

/** Everything around and on top of the viewfinder, without the camera itself. */
@Composable
internal fun ScanContent(
    state: ScanUiState,
    outline: StateFlow<Quad?>,
    autoShutter: StateFlow<AutoShutter.State>,
    actions: ScanActions,
    viewfinder: @Composable BoxScope.() -> Unit,
) {
    val hasOutline = outline.collectAsStateWithLifecycle().value != null
    val shutter by autoShutter.collectAsStateWithLifecycle()
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
        // As large as the screen allows in the shape of the camera's picture, so that nothing is cut
        // off, while the buttons above and below always keep their room.
        val height = min(maxWidth * 4 / 3, maxHeight - TOP_BAR - MIN_CONTROLS)
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            TopBar(state, actions)
            Box(
                Modifier.size(width = height * 3 / 4, height = height).clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF111413)),
            ) {
                viewfinder()
                OutlineOverlay(outline, Modifier.fillMaxSize())
                ShutterBlink(state.work == Work.Capturing, Modifier.fillMaxSize())
                Hint(
                    hintFor(state, hasOutline, shutter),
                    actions.onDismissProblem,
                    Modifier.align(Alignment.BottomCenter).padding(16.dp),
                )
            }
            Column(
                Modifier.weight(1f).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceEvenly,
            ) {
                if (!state.isRetake) ModeSwitch(state.batch, actions.onSetBatch)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        if (!state.isRetake) ImportButton(enabled = state.work == Work.None, actions.onImport)
                    }
                    Shutter(
                        enabled = state.canCapture,
                        isBusy = state.work != Work.None,
                        isReady = hasOutline && !(state.autoCapture && shutter.isWaitingForNextPage),
                        progress = if (state.autoCapture && state.canCapture) shutter.progress else 0f,
                        onClick = actions.onCapture,
                    )
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        if (state.pageCount > 0) DoneButton(state.pageCount, state.lastPage, actions.onClose)
                    }
                }
            }
        }
    }
}

private val TOP_BAR = 56.dp
private val MIN_CONTROLS = 152.dp

/** More than this at once is more likely a slip than a document. */
private const val MAX_IMPORT = 50

@Composable
private fun TopBar(state: ScanUiState, actions: ScanActions) {
    Row(
        Modifier.fillMaxWidth().height(TOP_BAR).padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(actions.onClose) {
            Icon(painterResource(UiR.drawable.ic_close), stringResource(R.string.scan_close), tint = Color.White)
        }
        Spacer(Modifier.weight(1f))
        // A page that is taken again keeps the filter it had.
        if (!state.isRetake) FilterMenu(state.filter, actions.onSetFilter)
        AutoToggle(state.autoCapture, actions.onToggleAuto)
        if (state.hasTorch) TorchButton(state.isTorchOn, actions.onToggleTorch)
    }
}

/** What new pages are cleaned up with. Can be changed for each page later. */
@Composable
private fun FilterMenu(filter: PageFilter, onSetFilter: (PageFilter) -> Unit) {
    var isOpen by remember { mutableStateOf(false) }
    val name = stringResource(filter.label)
    Box {
        IconButton({ isOpen = true }) {
            Icon(
                painterResource(UiR.drawable.ic_photo_filter),
                stringResource(R.string.scan_filter, name),
                tint = if (filter == PageFilter.Original) Color.White else MaterialTheme.colorScheme.primary,
            )
        }
        DropdownMenu(isOpen, onDismissRequest = { isOpen = false }) {
            for (entry in PageFilter.entries) {
                val isSelected = entry == filter
                DropdownMenuItem(
                    text = { Text(stringResource(entry.label)) },
                    onClick = {
                        isOpen = false
                        onSetFilter(entry)
                    },
                    modifier = Modifier.semantics { selected = isSelected },
                    trailingIcon = { if (isSelected) Icon(painterResource(UiR.drawable.ic_check), contentDescription = null) },
                )
            }
        }
    }
}

@Composable
private fun AutoToggle(isOn: Boolean, onToggle: () -> Unit) {
    val content = if (isOn) Color.Black else Color.White
    val description = stringResource(R.string.scan_auto_description)
    Row(
        Modifier
            .minimumInteractiveComponentSize()
            .clip(CircleShape)
            .toggleable(isOn, role = Role.Switch, onValueChange = { onToggle() })
            .then(
                if (isOn) Modifier.background(Color.White)
                else Modifier.border(1.dp, Color.White.copy(alpha = .4f), CircleShape),
            )
            .clearAndSetSemantics {
                contentDescription = description
                role = Role.Switch
                toggleableState = ToggleableState(isOn)
                onClick {
                    onToggle()
                    true
                }
            }
            .padding(start = 10.dp, end = 14.dp, top = 7.dp, bottom = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(UiR.drawable.ic_motion_photos_auto), null, Modifier.size(20.dp), tint = content)
        Text(stringResource(R.string.scan_auto), style = MaterialTheme.typography.labelLarge, color = content)
    }
}

@Composable
private fun ModeSwitch(isBatch: Boolean, onSetBatch: (Boolean) -> Unit) {
    Row(
        Modifier.background(Color.White.copy(alpha = .1f), CircleShape).padding(3.dp).selectableGroup(),
    ) {
        for (batch in listOf(false, true)) {
            val isSelected = batch == isBatch
            Text(
                stringResource(if (batch) R.string.scan_mode_batch else R.string.scan_mode_single),
                style = MaterialTheme.typography.labelLarge,
                color = if (isSelected) Color.Black else Color.White,
                modifier = Modifier
                    .clip(CircleShape)
                    .selectable(isSelected, role = Role.RadioButton, onClick = { onSetBatch(batch) })
                    .then(if (isSelected) Modifier.background(Color.White) else Modifier)
                    .padding(horizontal = 18.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun ImportButton(enabled: Boolean, onClick: () -> Unit) {
    IconButton(
        onClick,
        Modifier.size(52.dp),
        enabled = enabled,
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = Color.White.copy(alpha = .12f),
            contentColor = Color.White,
            disabledContainerColor = Color.White.copy(alpha = .06f),
            disabledContentColor = Color.White.copy(alpha = .3f),
        ),
    ) {
        Icon(painterResource(UiR.drawable.ic_photo_library), stringResource(R.string.scan_import))
    }
}

/** The last page taken, with the number of pages so far. Leads to the document. */
@Composable
private fun DoneButton(count: Int, lastPage: File?, onClick: () -> Unit) {
    val description = pluralStringResource(R.plurals.scan_done_description, count, count)
    Column(
        Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = description
                role = Role.Button
                onClick {
                    onClick()
                    true
                }
            }
            .padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box {
            AsyncImage(
                model = lastPage,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.padding(top = 6.dp, end = 6.dp).size(width = 38.dp, height = 50.dp)
                    .clip(RoundedCornerShape(4.dp)).background(Color.White.copy(alpha = .15f)),
            )
            Text(
                "$count",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.TopEnd).background(MaterialTheme.colorScheme.primary, CircleShape)
                    .defaultMinSize(minWidth = 20.dp).padding(horizontal = 5.dp, vertical = 2.dp),
            )
        }
        Text(stringResource(R.string.scan_done), style = MaterialTheme.typography.labelLarge, color = Color.White)
    }
}

@Composable
private fun Viewfinder(request: SurfaceRequest, onFocus: (x: Float, y: Float) -> Unit) {
    val transformer = remember { MutableCoordinateTransformer() }
    val currentOnFocus by rememberUpdatedState(onFocus)
    CameraXViewfinder(
        surfaceRequest = request,
        coordinateTransformer = transformer,
        modifier = Modifier.fillMaxSize().pointerInput(transformer) {
            detectTapGestures { tap -> with(transformer) { tap.transform() }.let { currentOnFocus(it.x, it.y) } }
        },
    )
}

@Composable
private fun TorchButton(isOn: Boolean, onToggle: () -> Unit) {
    IconButton(
        onClick = onToggle,
        colors = if (isOn) {
            IconButtonDefaults.iconButtonColors(containerColor = Color.White, contentColor = Color.Black)
        } else {
            IconButtonDefaults.iconButtonColors(contentColor = Color.White)
        },
    ) {
        Icon(
            painterResource(if (isOn) UiR.drawable.ic_flashlight_on else UiR.drawable.ic_flashlight_off),
            stringResource(if (isOn) R.string.scan_torch_off else R.string.scan_torch_on),
        )
    }
}

@Composable
private fun Shutter(enabled: Boolean, isBusy: Boolean, isReady: Boolean, progress: Float, onClick: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val isPressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (isPressed || isBusy) .88f else 1f, label = "shutter")
    // Detection reports about ten times a second; the ring fills evenly in between.
    val filled by animateFloatAsState(progress, tween(if (progress > 0f) 130 else 90, easing = LinearEasing), label = "ring")
    val accent = MaterialTheme.colorScheme.primary
    val ring = if (isReady && !isBusy && progress == 0f) accent else Color.White.copy(alpha = .55f)
    val label = stringResource(R.string.scan_shutter)
    // The same tick whether the user or the app takes the photo.
    LaunchedEffect(isBusy) { if (isBusy) haptics.performHapticFeedback(HapticFeedbackType.Confirm) }
    Box(
        Modifier.size(80.dp)
            .clip(CircleShape)
            .clickable(interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        if (isBusy) {
            CircularProgressIndicator(Modifier.size(78.dp), strokeWidth = 4.dp)
        } else {
            Spacer(
                Modifier.size(78.dp).drawBehind {
                    val stroke = Stroke(4.dp.toPx(), cap = StrokeCap.Round)
                    val inset = stroke.width / 2
                    val area = Size(size.width - stroke.width, size.height - stroke.width)
                    drawArc(ring, 0f, 360f, false, Offset(inset, inset), area, style = stroke)
                    if (filled > 0f) drawArc(accent, -90f, 360f * filled, false, Offset(inset, inset), area, style = stroke)
                },
            )
        }
        Spacer(
            Modifier.size(60.dp).scale(scale)
                .background(Color.White.copy(alpha = if (enabled || isBusy) 1f else .4f), CircleShape),
        )
    }
}

@Composable
private fun ShutterBlink(isCapturing: Boolean, modifier: Modifier) {
    val cover by animateFloatAsState(if (isCapturing) .5f else 0f, tween(if (isCapturing) 90 else 240), label = "blink")
    Spacer(modifier.drawBehind { if (cover > 0f) drawRect(Color.Black, alpha = cover) })
}

private sealed interface HintKind {
    data object Searching : HintKind
    data object Found : HintKind
    data object HoldStill : HintKind
    data object NextPage : HintKind
    data object Saving : HintKind
    data object TooHot : HintKind
    data class Importing(val current: Int, val total: Int) : HintKind
    data class Failed(val problem: Problem) : HintKind
}

private fun hintFor(state: ScanUiState, hasOutline: Boolean, shutter: AutoShutter.State): HintKind? = when {
    state.problem != null -> HintKind.Failed(state.problem)
    state.work is Work.Importing -> HintKind.Importing(minOf(state.work.done + 1, state.work.total), state.work.total)
    state.work == Work.Saving || state.result != null -> HintKind.Saving
    state.work == Work.Capturing || state.camera != CameraStatus.Open -> null
    state.isTooHot -> HintKind.TooHot
    state.autoCapture && shutter.isWaitingForNextPage && state.pageCount > 0 -> HintKind.NextPage
    state.autoCapture && shutter.progress > 0f -> HintKind.HoldStill
    hasOutline -> HintKind.Found
    else -> HintKind.Searching
}

@Composable
private fun Hint(kind: HintKind?, onDismissProblem: () -> Unit, modifier: Modifier) {
    AnimatedContent(
        kind,
        modifier.semantics { liveRegion = LiveRegionMode.Polite },
        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
        contentAlignment = Alignment.BottomCenter,
        // Counting up while importing changes the text in place, without fading.
        contentKey = { it?.let { kind -> kind::class } },
        label = "hint",
    ) { shown ->
        if (shown == null) return@AnimatedContent
        val isError = shown is HintKind.Failed
        Text(
            text = hintText(shown),
            style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.Center,
            color = if (isError) MaterialTheme.colorScheme.onErrorContainer else Color.White,
            modifier = Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(if (isError) MaterialTheme.colorScheme.errorContainer else Color.Black.copy(alpha = .6f))
                .then(if (isError) Modifier.clickable(onClick = onDismissProblem) else Modifier)
                .padding(horizontal = 16.dp, vertical = 9.dp),
        )
    }
}

@Composable
private fun hintText(kind: HintKind): String = when (kind) {
    HintKind.Searching -> stringResource(R.string.scan_hint_searching)
    HintKind.Found -> stringResource(R.string.scan_hint_found)
    HintKind.HoldStill -> stringResource(R.string.scan_hint_hold)
    HintKind.NextPage -> stringResource(R.string.scan_hint_next)
    HintKind.Saving -> stringResource(R.string.scan_hint_saving)
    HintKind.TooHot -> stringResource(R.string.scan_hint_hot)
    is HintKind.Importing -> stringResource(R.string.scan_hint_importing, kind.current, kind.total)
    is HintKind.Failed -> when (val problem = kind.problem) {
        Problem.NotSaved -> stringResource(R.string.scan_failed)
        is Problem.NotImported -> pluralStringResource(R.plurals.scan_import_failed, problem.count, problem.count)
    }
}

@Composable
private fun Notice(title: String, text: String, action: String, onAction: () -> Unit, onClose: () -> Unit) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
        IconButton(onClose, Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
            Icon(
                painterResource(UiR.drawable.ic_close),
                stringResource(R.string.scan_close),
                tint = MaterialTheme.colorScheme.onBackground,
            )
        }
        Column(Modifier.align(Alignment.Center).padding(32.dp).widthIn(max = 360.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
            Spacer(Modifier.height(8.dp))
            Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(24.dp))
            Button(onAction, contentPadding = ButtonDefaults.ContentPadding) { Text(action) }
        }
    }
}

@Composable
internal fun PermissionRequest(onClose: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var wasRefused by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // After a second refusal Android stops asking, and only the settings page can help.
        wasRefused = !granted && activity != null &&
            !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.CAMERA)
    }
    LaunchedEffect(Unit) { if (!wasRefused) launcher.launch(Manifest.permission.CAMERA) }
    Notice(
        title = stringResource(R.string.scan_permission_title),
        text = stringResource(R.string.scan_permission_text),
        action = stringResource(if (wasRefused) R.string.scan_permission_settings else R.string.scan_permission_allow),
        onAction = {
            if (wasRefused) {
                val details = Uri.fromParts("package", context.packageName, null)
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, details))
            } else {
                launcher.launch(Manifest.permission.CAMERA)
            }
        },
        onClose = onClose,
    )
}

/** Checked again on every return to the app, since it can be changed in the settings meanwhile. */
@Composable
private fun rememberCameraPermission(): Boolean {
    val context = LocalContext.current
    fun check() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var isGranted by remember { mutableStateOf(check()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { isGranted = check() }
    return isGranted
}

@Composable
private fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}
