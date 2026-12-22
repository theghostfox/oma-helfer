package com.omahelfer.app.ui.tools

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.omahelfer.app.core.AppLogger

/**
 * Zeigt [content] erst, wenn die Kamera freigegeben ist, und fragt sonst direkt danach.
 * Android entzieht lange unbenutzten Apps Berechtigungen, deshalb kann das auch nach der Einrichtung passieren.
 */
@Composable
fun CameraPermissionGate(
    onBack: () -> Unit,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }

    fun isGranted() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED

    var granted by remember { mutableStateOf(isGranted()) }
    var refusals by remember { mutableIntStateOf(0) }
    var askedAtMillis by remember { mutableLongStateOf(0L) }
    // Nach mehrmaligem Ablehnen zeigt Android keine Frage mehr, dann helfen nur noch die Einstellungen
    var needsSettings by remember { mutableStateOf(false) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { result ->
        AppLogger.info("Berechtigungen", "Kamera freigegeben: $result")
        granted = result
        if (!result) {
            refusals++
            val canAskAgain = activity != null &&
                ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.CAMERA)
            // Kommt die Absage sofort, war gar keine Frage zu sehen. Ein bloßes Wegtippen der Frage zählt nicht.
            val answeredBySystem = SystemClock.elapsedRealtime() - askedAtMillis < 500L
            needsSettings = !canAskAgain && (answeredBySystem || refusals >= 2)
        }
    }

    fun ask() {
        askedAtMillis = SystemClock.elapsedRealtime()
        launcher.launch(Manifest.permission.CAMERA)
    }

    LaunchedEffect(Unit) {
        if (!granted) ask()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = isGranted() }

    if (granted) {
        content()
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF121212))
            .safeDrawingPadding()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Solange die Android-Frage offen ist, bleibt der Hintergrund ruhig
        if (refusals > 0) {
            Text(
                text = if (needsSettings) {
                    "Die Kamera ist ausgeschaltet.\n\nTippe auf den Knopf, dann auf „Berechtigungen“, „Kamera“ und „Zulassen“."
                } else {
                    "Dafür wird die Kamera gebraucht."
                },
                color = Color.White,
                fontSize = 24.sp,
                lineHeight = 32.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(24.dp))
            Button(
                onClick = {
                    if (needsSettings) {
                        runCatching {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", context.packageName, null)
                                )
                            )
                        }
                    } else {
                        ask()
                    }
                },
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1E5F5C), contentColor = Color.White),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 74.dp)
            ) {
                Text(
                    text = if (needsSettings) "Einstellungen öffnen" else "Kamera erlauben",
                    fontSize = 23.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
        Button(
            onClick = onBack,
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF424242), contentColor = Color.White),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 68.dp)
        ) {
            Text("Zurück", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
