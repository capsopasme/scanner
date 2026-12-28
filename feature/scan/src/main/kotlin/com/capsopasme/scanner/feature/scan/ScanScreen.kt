package com.capsopasme.scanner.feature.scan

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.SurfaceRequest
import androidx.camera.viewfinder.compose.MutableCoordinateTransformer
import androidx.compose.animation.AnimatedContent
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.capsopasme.scanner.core.model.Quad
import com.capsopasme.scanner.core.ui.R as UiR
import com.capsopasme.scanner.core.ui.ScannerTheme
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun ScanScreen(documentId: String?, onClose: () -> Unit, onSaved: (String) -> Unit) {
    LightSystemBarIcons()
    // The viewfinder is always dark, whatever the system theme, so that colours can be judged.
    ScannerTheme(darkTheme = true) {
        if (rememberCameraPermission()) Camera(documentId, onClose, onSaved) else PermissionRequest(onClose)
    }
}

@Composable
private fun Camera(documentId: String?, onClose: () -> Unit, onSaved: (String) -> Unit) {
    val viewModel = hiltViewModel<ScanViewModel, ScanViewModel.Factory> { it.create(documentId) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val request by viewModel.surfaceRequest.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(owner, attempt) { viewModel.runCamera(owner) }

    val currentOnSaved by rememberUpdatedState(onSaved)
    LaunchedEffect(state.savedDocumentId) { state.savedDocumentId?.let { currentOnSaved(it) } }
    KeepScreenOn()

    if (state.camera == CameraStatus.Unavailable) {
        Notice(
            title = stringResource(R.string.scan_unavailable_title),
            text = stringResource(R.string.scan_unavailable_text),
            action = stringResource(R.string.scan_retry),
            onAction = { attempt++ },
            onClose = onClose,
        )
    } else {
        ScanContent(
            state = state,
            outline = viewModel.outline,
            onClose = onClose,
            onToggleTorch = viewModel::toggleTorch,
            onCapture = viewModel::capture,
            onDismissError = viewModel::dismissError,
            viewfinder = { request?.let { Viewfinder(it, viewModel::focusOn) } },
        )
    }
}

/** Everything around and on top of the viewfinder, without the camera itself. */
@Composable
internal fun ScanContent(
    state: ScanUiState,
    outline: StateFlow<Quad?>,
    onClose: () -> Unit,
    onToggleTorch: () -> Unit,
    onCapture: () -> Unit,
    onDismissError: () -> Unit,
    viewfinder: @Composable BoxScope.() -> Unit,
) {
    val hasOutline = outline.collectAsStateWithLifecycle().value != null
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
        // As large as the screen allows in the shape of the camera's picture, so that nothing is cut
        // off, while the buttons above and below always keep their room.
        val height = min(maxWidth * 4 / 3, maxHeight - TOP_BAR - MIN_CONTROLS)
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(
                Modifier.fillMaxWidth().height(TOP_BAR).padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClose) {
                    Icon(painterResource(UiR.drawable.ic_close), stringResource(R.string.scan_close), tint = Color.White)
                }
                if (state.hasTorch) TorchButton(state.isTorchOn, onToggleTorch)
            }
            Box(
                Modifier.size(width = height * 3 / 4, height = height).clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF111413)),
            ) {
                viewfinder()
                OutlineOverlay(outline, Modifier.fillMaxSize())
                ShutterBlink(state.isCapturing, Modifier.fillMaxSize())
                Hint(state, hasOutline, onDismissError, Modifier.align(Alignment.BottomCenter).padding(16.dp))
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Shutter(enabled = state.canCapture, isBusy = state.isCapturing, isReady = hasOutline, onClick = onCapture)
            }
        }
    }
}

private val TOP_BAR = 56.dp
private val MIN_CONTROLS = 120.dp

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
private fun Shutter(enabled: Boolean, isBusy: Boolean, isReady: Boolean, onClick: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val isPressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (isPressed || isBusy) .88f else 1f, label = "shutter")
    val ring = if (isReady && !isBusy) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = .55f)
    val label = stringResource(R.string.scan_shutter)
    Box(
        Modifier.size(80.dp)
            .clip(CircleShape)
            .clickable(interaction, indication = null, enabled = enabled, role = Role.Button) {
                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                onClick()
            }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        if (isBusy) {
            CircularProgressIndicator(Modifier.size(78.dp), strokeWidth = 4.dp)
        } else {
            Spacer(Modifier.size(78.dp).border(4.dp, ring, CircleShape))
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

private enum class HintKind { Searching, Found, Saving, Failed }

@Composable
private fun Hint(state: ScanUiState, hasOutline: Boolean, onDismissError: () -> Unit, modifier: Modifier) {
    val kind = when {
        state.captureFailed -> HintKind.Failed
        state.isCapturing || state.savedDocumentId != null -> HintKind.Saving
        state.camera != CameraStatus.Open -> return
        hasOutline -> HintKind.Found
        else -> HintKind.Searching
    }
    AnimatedContent(
        kind,
        modifier.semantics { liveRegion = LiveRegionMode.Polite },
        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
        contentAlignment = Alignment.BottomCenter,
        label = "hint",
    ) { shown ->
        val isError = shown == HintKind.Failed
        Text(
            text = stringResource(
                when (shown) {
                    HintKind.Searching -> R.string.scan_hint_searching
                    HintKind.Found -> R.string.scan_hint_found
                    HintKind.Saving -> R.string.scan_hint_saving
                    HintKind.Failed -> R.string.scan_failed
                },
            ),
            style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.Center,
            color = if (isError) MaterialTheme.colorScheme.onErrorContainer else Color.White,
            modifier = Modifier
                .background(
                    if (isError) MaterialTheme.colorScheme.errorContainer else Color.Black.copy(alpha = .6f),
                    RoundedCornerShape(20.dp),
                )
                .then(if (isError) Modifier.clickable(onClick = onDismissError) else Modifier)
                .padding(horizontal = 16.dp, vertical = 9.dp),
        )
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

/** White status bar icons on the black viewfinder, even in light mode. */
@Composable
private fun LightSystemBarIcons() {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        val status = bars.isAppearanceLightStatusBars
        val navigation = bars.isAppearanceLightNavigationBars
        bars.isAppearanceLightStatusBars = false
        bars.isAppearanceLightNavigationBars = false
        onDispose {
            bars.isAppearanceLightStatusBars = status
            bars.isAppearanceLightNavigationBars = navigation
        }
    }
}
