package com.omahelfer.app.ui.tools

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.QuestionAnswer
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.omahelfer.app.ai.AiChatClient
import com.omahelfer.app.ai.AiChatException
import com.omahelfer.app.ai.AiChatTurn
import com.omahelfer.app.core.AdminAlert
import com.omahelfer.app.core.AppLogger
import com.omahelfer.app.core.AppSettings
import com.omahelfer.app.core.SpeechOutput
import com.omahelfer.app.scans.ImagePreprocessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

private enum class AskAiStage {
    CHOOSE_MODE,
    CAMERA,
    INPUT,
    LOADING,
    CHAT
}

private data class ChatUiMessage(
    val isUser: Boolean,
    val text: String,
    val jpegBytes: ByteArray? = null,
    val previewBitmap: Bitmap? = null
)

@Composable
fun AskAiScreen(
    title: String,
    settings: AppSettings,
    onFinish: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    var stage by remember { mutableStateOf(AskAiStage.CHOOSE_MODE) }
    var messages by remember { mutableStateOf<List<ChatUiMessage>>(emptyList()) }
    var questionText by remember { mutableStateOf("") }
    var pendingPhotoBytes by remember { mutableStateOf<ByteArray?>(null) }
    var pendingPhotoPreview by remember { mutableStateOf<Bitmap?>(null) }
    var errorMessage by remember { mutableStateOf("") }
    var activeRequestJob by remember { mutableStateOf<Job?>(null) }

    val accentColor = Color(0xFF0E6BA8)

    var requestedSpeechIndex by remember { mutableStateOf<Int?>(null) }
    var speakingIndex by remember { mutableStateOf<Int?>(null) }
    var speechUnavailable by remember { mutableStateOf(false) }
    val speech = remember {
        SpeechOutput(
            context = context,
            onSpeakingChanged = { isSpeaking -> speakingIndex = if (isSpeaking) requestedSpeechIndex else null },
            onUnavailable = { speechUnavailable = true }
        )
    }

    DisposableEffect(Unit) {
        onDispose {
            activeRequestJob?.cancel()
            speech.shutdown()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { speech.stop() }
    LaunchedEffect(stage) { if (stage != AskAiStage.CHAT) speech.stop() }

    fun submitQuestion() {
        val rawInput = questionText.trim()
        val photoBytes = pendingPhotoBytes
        val photoBitmap = pendingPhotoPreview

        val effectiveQuestion = when {
            rawInput.isNotBlank() -> rawInput
            photoBytes != null -> AiChatClient.DEFAULT_PHOTO_ONLY_QUESTION
            else -> {
                errorMessage = "Bitte eine Frage eingeben."
                return
            }
        }

        errorMessage = ""
        val userMsg = ChatUiMessage(
            isUser = true,
            text = effectiveQuestion,
            jpegBytes = photoBytes,
            previewBitmap = photoBitmap
        )
        val updatedHistory = messages + userMsg
        stage = AskAiStage.LOADING

        activeRequestJob?.cancel()
        activeRequestJob = scope.launch {
            val apiTurns = updatedHistory.map {
                AiChatTurn(isUser = it.isUser, text = it.text, jpegBytes = it.jpegBytes)
            }
            val result = withContext(Dispatchers.IO) {
                runCatching { AiChatClient().sendChat(apiTurns, settings) }
            }
            result.fold(
                onSuccess = { answer ->
                    messages = updatedHistory + ChatUiMessage(isUser = false, text = answer)
                    questionText = ""
                    pendingPhotoBytes = null
                    pendingPhotoPreview = null
                    errorMessage = ""
                    stage = AskAiStage.CHAT
                },
                onFailure = { err ->
                    val omaMsg = if (err is AiChatException) {
                        err.omaMessage
                    } else {
                        "Das hat leider nicht geklappt. Bitte nochmal versuchen."
                    }
                    errorMessage = omaMsg
                    if ((err as? AiChatException)?.isConnectionProblem != true) {
                        AdminAlert.send(
                            context = context,
                            settings = settings,
                            subject = "Frag die KI hat nicht geantwortet",
                            details = err.message ?: err.javaClass.simpleName,
                            throttleKey = "ask_ai"
                        )
                    }
                    stage = AskAiStage.INPUT
                }
            )
        }
    }

    // System-Zurücktaste sauber pro Schritt abfangen
    BackHandler {
        when (stage) {
            AskAiStage.CHOOSE_MODE -> onFinish()
            AskAiStage.CAMERA -> stage = AskAiStage.CHOOSE_MODE
            AskAiStage.INPUT -> {
                errorMessage = ""
                if (messages.isNotEmpty()) {
                    stage = AskAiStage.CHAT
                } else {
                    pendingPhotoBytes = null
                    pendingPhotoPreview = null
                    stage = AskAiStage.CHOOSE_MODE
                }
            }
            AskAiStage.LOADING -> {
                activeRequestJob?.cancel()
                stage = AskAiStage.INPUT
            }
            AskAiStage.CHAT -> onFinish()
        }
    }

    when (stage) {
        AskAiStage.CHOOSE_MODE -> {
            AskAiChooseModeView(
                title = title,
                accentColor = accentColor,
                onWithPhoto = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    errorMessage = ""
                    stage = AskAiStage.CAMERA
                },
                onWithoutPhoto = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    pendingPhotoBytes = null
                    pendingPhotoPreview = null
                    errorMessage = ""
                    stage = AskAiStage.INPUT
                },
                onBack = onFinish
            )
        }

        AskAiStage.CAMERA -> {
            AskAiCameraView(
                accentColor = accentColor,
                onPhotoCaptured = { rawFile ->
                    scope.launch {
                        val prepared = withContext(Dispatchers.IO) {
                            runCatching {
                                val bytes = ImagePreprocessor.prepareJpegBytes(
                                    photoFile = rawFile,
                                    maxDimension = 1600,
                                    quality = 84
                                )
                                val thumbOpts = BitmapFactory.Options().apply { inSampleSize = 4 }
                                val thumb = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, thumbOpts)
                                Pair(bytes, thumb)
                            }.also {
                                if (rawFile.exists()) rawFile.delete()
                            }
                        }
                        prepared.fold(
                            onSuccess = { (bytes, thumb) ->
                                pendingPhotoBytes = bytes
                                pendingPhotoPreview = thumb
                                errorMessage = ""
                                stage = AskAiStage.INPUT
                            },
                            onFailure = { e ->
                                AppLogger.error("FragKI", "Foto konnte nicht verarbeitet werden", e)
                                errorMessage = "Foto konnte nicht verarbeitet werden."
                                stage = AskAiStage.CHOOSE_MODE
                            }
                        )
                    }
                },
                onBack = { stage = AskAiStage.CHOOSE_MODE }
            )
        }

        AskAiStage.INPUT -> {
            AskAiInputView(
                headerTitle = if (messages.isEmpty()) "Deine Frage" else "Rückfrage",
                questionText = questionText,
                onQuestionChange = {
                    questionText = it
                    if (errorMessage.isNotEmpty()) errorMessage = ""
                },
                photoPreview = pendingPhotoPreview,
                hasPhoto = pendingPhotoBytes != null,
                errorMessage = errorMessage,
                accentColor = accentColor,
                onSubmit = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    submitQuestion()
                },
                onBack = {
                    errorMessage = ""
                    if (messages.isNotEmpty()) {
                        stage = AskAiStage.CHAT
                    } else {
                        pendingPhotoBytes = null
                        pendingPhotoPreview = null
                        stage = AskAiStage.CHOOSE_MODE
                    }
                }
            )
        }

        AskAiStage.LOADING -> {
            AskAiLoadingView(
                accentColor = accentColor,
                onCancel = {
                    activeRequestJob?.cancel()
                    stage = AskAiStage.INPUT
                }
            )
        }

        AskAiStage.CHAT -> {
            AskAiChatView(
                title = title,
                messages = messages,
                accentColor = accentColor,
                speakingIndex = speakingIndex,
                speechUnavailable = speechUnavailable,
                onToggleSpeech = { index ->
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if (speakingIndex == index) {
                        speech.stop()
                    } else {
                        requestedSpeechIndex = index
                        speech.speak(messages[index].text)
                    }
                },
                onAskFollowUp = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    errorMessage = ""
                    questionText = ""
                    pendingPhotoBytes = null
                    pendingPhotoPreview = null
                    stage = AskAiStage.INPUT
                },
                onFinish = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onFinish()
                }
            )
        }
    }
}

@Composable
private fun AskAiChooseModeView(
    title: String,
    accentColor: Color,
    onWithPhoto: () -> Unit,
    onWithoutPhoto: () -> Unit,
    onBack: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .safeDrawingPadding()
            .padding(horizontal = 20.dp, vertical = 14.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedButton(
                onClick = onBack,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.height(52.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = null,
                    modifier = Modifier.size(26.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Zurück", fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(modifier = Modifier.width(14.dp))
            Text(
                text = title,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Button(
                onClick = onWithPhoto,
                shape = RoundedCornerShape(24.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFB3541E),
                    contentColor = Color.White
                ),
                elevation = ButtonDefaults.buttonElevation(defaultElevation = 4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(185.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(horizontal = 12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CameraAlt,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(modifier = Modifier.width(18.dp))
                    Text(
                        text = "Mit Foto",
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Button(
                onClick = onWithoutPhoto,
                shape = RoundedCornerShape(24.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = accentColor,
                    contentColor = Color.White
                ),
                elevation = ButtonDefaults.buttonElevation(defaultElevation = 4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(185.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(horizontal = 12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.TextFields,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(modifier = Modifier.width(18.dp))
                    Text(
                        text = "Ohne Foto",
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun AskAiCameraView(
    accentColor: Color,
    onPhotoCaptured: (File) -> Unit,
    onBack: () -> Unit
) {
    CameraPermissionGate(onBack = onBack) {
        AskAiCameraContent(accentColor, onPhotoCaptured, onBack)
    }
}

@Composable
private fun AskAiCameraContent(
    accentColor: Color,
    onPhotoCaptured: (File) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptic = LocalHapticFeedback.current

    var errorMessage by remember { mutableStateOf("") }
    var isCapturing by remember { mutableStateOf(false) }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var boundCamera by remember { mutableStateOf<androidx.camera.core.Camera?>(null) }

    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    DisposableEffect(lifecycleOwner) {
        var disposed = false
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        val mainExecutor = ContextCompat.getMainExecutor(context)

        cameraProviderFuture.addListener({
            if (disposed) return@addListener
            try {
                val cameraProvider = cameraProviderFuture.get()
                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = previewView.surfaceProvider
                }
                val capture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                    .setFlashMode(ImageCapture.FLASH_MODE_AUTO)
                    .build()

                cameraProvider.unbindAll()
                val cam = cameraProvider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    capture
                )
                boundCamera = cam
                imageCapture = capture
            } catch (e: Exception) {
                AppLogger.error("FragKI/Kamera", "Kamera konnte nicht gestartet werden", e)
                errorMessage = "Kamera konnte nicht gestartet werden."
            }
        }, mainExecutor)

        onDispose {
            disposed = true
            boundCamera = null
            try {
                if (cameraProviderFuture.isDone) {
                    cameraProviderFuture.get().unbindAll()
                }
            } catch (_: Exception) {
            }
        }
    }

    fun takePhoto() {
        val capture = imageCapture ?: return
        if (isCapturing) return
        isCapturing = true
        errorMessage = ""
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)

        val photoFile = File(context.cacheDir, "ask_ai_${System.currentTimeMillis()}.jpg")
        val outputOptions = ImageCapture.OutputFileOptions.Builder(photoFile).build()

        capture.takePicture(
            outputOptions,
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    AppLogger.info("FragKI/Kamera", "Foto aufgenommen: ${photoFile.name}")
                    onPhotoCaptured(photoFile)
                }

                override fun onError(exception: ImageCaptureException) {
                    AppLogger.error("FragKI/Kamera", "Fotoaufnahme fehlgeschlagen", exception)
                    isCapturing = false
                    errorMessage = "Foto hat nicht geklappt. Bitte nochmal versuchen."
                }
            }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        AndroidView(
            factory = { previewView },
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(boundCamera) {
                    detectTapGestures { offset ->
                        val cam = boundCamera ?: return@detectTapGestures
                        runCatching {
                            val point = previewView.meteringPointFactory.createPoint(offset.x, offset.y)
                            val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF)
                                .setAutoCancelDuration(4, TimeUnit.SECONDS)
                                .build()
                            cam.cameraControl.startFocusAndMetering(action)
                        }
                    }
                }
        )

        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .safeDrawingPadding()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Button(
                onClick = onBack,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.Black.copy(alpha = 0.65f),
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.height(54.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = null,
                    modifier = Modifier.size(26.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Zurück", fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            }

            Box(
                modifier = Modifier
                    .background(accentColor.copy(alpha = 0.88f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "Foto",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.45f))
                .safeDrawingPadding()
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (errorMessage.isNotBlank()) {
                Text(
                    text = errorMessage,
                    color = Color(0xFFFF8A80),
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
            }

            Button(
                onClick = { takePhoto() },
                enabled = !isCapturing && imageCapture != null,
                shape = RoundedCornerShape(22.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFB3541E),
                    contentColor = Color.White
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(84.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.CameraAlt,
                    contentDescription = null,
                    modifier = Modifier.size(38.dp)
                )
                Spacer(modifier = Modifier.width(14.dp))
                Text(
                    text = if (isCapturing) "Moment..." else "Foto machen",
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun AskAiInputView(
    headerTitle: String,
    questionText: String,
    onQuestionChange: (String) -> Unit,
    photoPreview: Bitmap?,
    hasPhoto: Boolean,
    errorMessage: String,
    accentColor: Color,
    onSubmit: () -> Unit,
    onBack: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .safeDrawingPadding()
            .imePadding()
            .padding(horizontal = 20.dp, vertical = 14.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedButton(
                onClick = onBack,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.height(52.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = null,
                    modifier = Modifier.size(26.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Zurück", fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(modifier = Modifier.width(14.dp))
            Text(
                text = headerTitle,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        if (hasPhoto && photoPreview != null) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color.White),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(10.dp)
                ) {
                    Image(
                        bitmap = photoPreview.asImageBitmap(),
                        contentDescription = "Foto",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(64.dp)
                            .clip(RoundedCornerShape(10.dp))
                    )
                    Spacer(modifier = Modifier.width(14.dp))
                    Text(
                        text = "Foto bereit",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF1E5F5C)
                    )
                }
            }
        }

        OutlinedTextField(
            value = questionText,
            onValueChange = onQuestionChange,
            placeholder = {
                Text(
                    text = if (hasPhoto) {
                        "Frage zum Foto eingeben (oder direkt Absenden)..."
                    } else {
                        "Frage hier eintippen..."
                    },
                    fontSize = 21.sp,
                    color = Color(0xFF6B7280)
                )
            },
            textStyle = TextStyle(fontSize = 22.sp, lineHeight = 30.sp, color = Color(0xFF1C1C1E)),
            shape = RoundedCornerShape(16.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = Color.White,
                unfocusedContainerColor = Color.White,
                focusedBorderColor = accentColor,
                unfocusedBorderColor = Color(0xFFBDBDBD)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        )

        if (errorMessage.isNotBlank()) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = errorMessage,
                color = Color(0xFFB00020),
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Bei offener Tastatur wird der Platz für das Textfeld gebraucht
        val isKeyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        if (!isKeyboardOpen) {
            DictationButton(
                accentColor = accentColor,
                onDictated = { spoken ->
                    onQuestionChange(listOf(questionText.trim(), spoken).filter { it.isNotBlank() }.joinToString(" "))
                }
            )
        }

        Button(
            onClick = onSubmit,
            enabled = hasPhoto || questionText.isNotBlank(),
            shape = RoundedCornerShape(18.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = accentColor,
                contentColor = Color.White
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(74.dp)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.Send,
                contentDescription = null,
                modifier = Modifier.size(30.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = "Absenden",
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

/** Öffnet die Spracheingabe des Handys. Ohne installierte Spracheingabe erscheint kein Knopf. */
@Composable
private fun DictationButton(
    accentColor: Color,
    onDictated: (String) -> Unit
) {
    val context = LocalContext.current
    val intent = remember {
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "de-DE")
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Stell jetzt deine Frage")
    }
    var isAvailable by remember { mutableStateOf(intent.resolveActivity(context.packageManager) != null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val spoken = result.data
            ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()
            ?.trim()
            .orEmpty()
        if (spoken.isNotBlank()) onDictated(spoken)
    }
    if (!isAvailable) return

    OutlinedButton(
        onClick = {
            try {
                launcher.launch(intent)
            } catch (e: ActivityNotFoundException) {
                AppLogger.warn("FragKI", "Spracheingabe nicht verfügbar: ${e.message}")
                isAvailable = false
            }
        },
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(2.dp, accentColor),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = Color.White, contentColor = accentColor),
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
            .heightIn(min = 74.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.Mic,
            contentDescription = null,
            modifier = Modifier.size(32.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(text = "Sprechen", fontSize = 26.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun AskAiLoadingView(
    accentColor: Color,
    onCancel: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .safeDrawingPadding()
            .padding(24.dp),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(20.dp))

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(
                color = accentColor,
                strokeWidth = 6.dp,
                modifier = Modifier.size(72.dp)
            )
            Spacer(modifier = Modifier.height(26.dp))
            Text(
                text = "Einen Moment...",
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center
            )
        }

        OutlinedButton(
            onClick = onCancel,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(60.dp)
        ) {
            Text("Abbrechen", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun AskAiChatView(
    title: String,
    messages: List<ChatUiMessage>,
    accentColor: Color,
    speakingIndex: Int?,
    speechUnavailable: Boolean,
    onToggleSpeech: (Int) -> Unit,
    onAskFollowUp: () -> Unit,
    onFinish: () -> Unit
) {
    val scrollState = rememberScrollState()

    LaunchedEffect(messages.size) {
        scrollState.animateScrollTo(scrollState.maxValue)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .safeDrawingPadding()
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        Text(
            text = title,
            fontSize = 23.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(bottom = 10.dp)
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            messages.forEachIndexed { index, msg ->
                if (msg.isUser) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFFE3F2FD)),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(
                                text = "Deine Frage",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = accentColor
                            )
                            if (msg.previewBitmap != null) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Image(
                                    bitmap = msg.previewBitmap.asImageBitmap(),
                                    contentDescription = "Foto",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(96.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = msg.text,
                                fontSize = 20.sp,
                                lineHeight = 27.sp,
                                color = Color(0xFF1C1C1E)
                            )
                        }
                    }
                } else {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        border = BorderStroke(1.dp, Color(0xFFDDE3E7)),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = "Antwort",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF1E5F5C)
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = msg.text,
                                fontSize = 21.sp,
                                lineHeight = 30.sp,
                                color = Color(0xFF1C1C1E)
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            if (speechUnavailable) {
                                Text(
                                    text = "Vorlesen geht auf diesem Handy gerade nicht.",
                                    fontSize = 18.sp,
                                    color = Color(0xFF475569)
                                )
                            } else {
                                val isSpeaking = speakingIndex == index
                                OutlinedButton(
                                    onClick = { onToggleSpeech(index) },
                                    shape = RoundedCornerShape(16.dp),
                                    border = BorderStroke(2.dp, accentColor),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 58.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isSpeaking) Icons.Rounded.Stop else Icons.AutoMirrored.Rounded.VolumeUp,
                                        contentDescription = null,
                                        tint = accentColor,
                                        modifier = Modifier.size(28.dp)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = if (isSpeaking) "Stopp" else "Vorlesen",
                                        fontSize = 21.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = accentColor
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Genau 2 große, klare Buttons: "Rückfrage stellen" und "Fertig"
        Button(
            onClick = onAskFollowUp,
            shape = RoundedCornerShape(18.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = accentColor,
                contentColor = Color.White
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(66.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.QuestionAnswer,
                contentDescription = null,
                modifier = Modifier.size(28.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = "Rückfrage stellen",
                fontSize = 23.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Button(
            onClick = onFinish,
            shape = RoundedCornerShape(18.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFF1E5F5C),
                contentColor = Color.White
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                modifier = Modifier.size(28.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = "Fertig",
                fontSize = 23.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}
