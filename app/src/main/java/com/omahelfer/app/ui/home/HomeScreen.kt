package com.omahelfer.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omahelfer.app.BuildConfig
import com.omahelfer.app.core.OmaToolDefinition
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun HomeScreen(
    tools: List<OmaToolDefinition>,
    pendingError: String,
    onDismissError: () -> Unit,
    onToolClick: (OmaToolDefinition) -> Unit,
    onOpenAdminRequested: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .safeDrawingPadding()
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Kurze Fehlermeldung nur wenn etwas nicht geklappt hat
        if (pendingError.isNotBlank()) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFFFFEBEE)),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = pendingError,
                        color = Color(0xFFB00020),
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        lineHeight = 26.sp
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Button(
                        onClick = onDismissError,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB00020)),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                    ) {
                        Text(text = "OK", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        val spacing = when {
            tools.size <= 3 -> 18.dp
            tools.size == 4 -> 15.dp
            else -> 12.dp
        }

        // Große, klar benannte Haupt-Optionen
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(spacing, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (tools.isEmpty()) {
                Text(
                    text = "Keine Werkzeuge aktiv.",
                    fontSize = 22.sp,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f)
                )
            } else {
                val buttonHeight = when {
                    tools.size <= 2 -> 185.dp
                    tools.size == 3 -> 148.dp
                    tools.size == 4 -> 126.dp
                    tools.size == 5 -> 108.dp
                    tools.size == 6 -> 94.dp
                    else -> 86.dp
                }
                val textSize = when {
                    tools.size <= 3 -> 26.sp
                    tools.size == 4 -> 24.sp
                    else -> 22.sp
                }
                val iconSize = when {
                    tools.size <= 3 -> 46.dp
                    tools.size == 4 -> 40.dp
                    else -> 36.dp
                }

                tools.forEach { tool ->
                    Button(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onToolClick(tool)
                        },
                        shape = RoundedCornerShape(22.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = tool.backgroundColor,
                            contentColor = tool.contentColor
                        ),
                        elevation = ButtonDefaults.buttonElevation(defaultElevation = 4.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(buttonHeight)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Start,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp)
                        ) {
                            Icon(
                                imageVector = tool.icon,
                                contentDescription = null,
                                modifier = Modifier.size(iconSize)
                            )
                            Spacer(modifier = Modifier.width(16.dp))
                            Text(
                                text = tool.title,
                                fontSize = textSize,
                                fontWeight = FontWeight.Bold,
                                lineHeight = 28.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Start
                            )
                        }
                    }
                }
            }
        }

        // Unauffälliger Admin-Zugang: 3 Sekunden lang gedrückt halten
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onPress = {
                            val holdJob = scope.launch {
                                delay(3000L)
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onOpenAdminRequested()
                            }
                            tryAwaitRelease()
                            holdJob.cancel()
                        }
                    )
                },
            contentAlignment = Alignment.BottomCenter
        ) {
            Text(
                text = "v${BuildConfig.VERSION_NAME}",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.22f)
            )
        }
    }
}
