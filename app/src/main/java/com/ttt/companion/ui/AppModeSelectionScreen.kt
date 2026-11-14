package com.ttt.companion.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ttt.companion.llm.ComputeMode

@Composable
fun AppModeSelectionScreen(
    viewModel: MainViewModel,
    onModeSelected: (MainViewModel.AppMode) -> Unit
) {
    val selectedComputeMode by viewModel.computeMode.collectAsStateWithLifecycle()
    val isNpuSupported by viewModel.isNpuSupported.collectAsStateWithLifecycle()

    AppModeSelectionContent(
        selectedComputeMode = selectedComputeMode,
        isNpuSupported = isNpuSupported,
        onComputeModeSelected = { viewModel.setComputeMode(it) },
        onModeSelected = onModeSelected
    )
}

@Composable
fun AppModeSelectionContent(
    selectedComputeMode: ComputeMode,
    isNpuSupported: Boolean,
    onComputeModeSelected: (ComputeMode) -> Unit,
    onModeSelected: (MainViewModel.AppMode) -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0xFF1A1A2E), Color(0xFF0F0F1B))
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(24.dp),
            modifier = Modifier.padding(24.dp)
        ) {
            Text(
                text = "CHOOSE YOUR EXPERIENCE",
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 4.sp
            )

            // --- Compute Unit Mode Selector ---
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.White.copy(alpha = 0.04f))
                    .border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(16.dp))
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "EXECUTION BACKEND",
                    color = Color(0xFF6699FF),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp
                )

                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black.copy(alpha = 0.3f))
                        .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ComputeMode.entries.forEach { mode ->
                        val isSelected = selectedComputeMode == mode
                        val isEnabled = mode != ComputeMode.NPU || isNpuSupported
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .then(
                                    if (isSelected && isEnabled) {
                                        Modifier.background(
                                            Brush.horizontalGradient(
                                                listOf(Color(0xFF6699FF), Color(0xFF3366CC))
                                            )
                                        )
                                    } else {
                                        Modifier.background(Color.Transparent)
                                    }
                                )
                                .clickable(enabled = isEnabled) { onComputeModeSelected(mode) }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = mode.displayName,
                                color = when {
                                    !isEnabled -> Color.Gray.copy(alpha = 0.35f)
                                    isSelected -> Color.White
                                    else -> Color.Gray
                                },
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                fontSize = 12.sp,
                                letterSpacing = 1.sp
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                val descriptionText = if (!isNpuSupported && selectedComputeMode == ComputeMode.NPU) {
                    "NPU requires a Q4_0 model variant (e.g. Qwen 2.5 3B Q4_0)"
                } else {
                    selectedComputeMode.description
                }

                Text(
                    text = descriptionText,
                    color = if (!isNpuSupported && selectedComputeMode == ComputeMode.NPU) Color(0xFFFF6666) else Color.LightGray.copy(alpha = 0.8f),
                    fontSize = 11.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }

            // --- 2D / 3D Mode Cards ---
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                ModeCard(
                    title = "2D MODE",
                    description = "Traditional chat interface. Light and fast.",
                    icon = Icons.Default.ChatBubbleOutline,
                    color = Color(0xFF6699FF),
                    modifier = Modifier.weight(1f),
                    onClick = { onModeSelected(MainViewModel.AppMode.MODE_2D) }
                )

                ModeCard(
                    title = "3D MODE",
                    description = "Full 3D avatar immersion. High fidelity.",
                    icon = Icons.Default.ViewInAr,
                    color = Color(0xFFFF6666),
                    modifier = Modifier.weight(1f),
                    onClick = { onModeSelected(MainViewModel.AppMode.MODE_3D) }
                )
            }
        }
    }
}

@Composable
private fun ModeCard(
    title: String,
    description: String,
    icon: ImageVector,
    color: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var isHovered by remember { mutableStateOf(false) }

    Surface(
        modifier = modifier
            .height(180.dp)
            .shadow(if (isHovered) 20.dp else 0.dp, shape = RoundedCornerShape(16.dp), spotColor = color)
            .clickable { onClick() },
        shape = RoundedCornerShape(16.dp),
        color = Color.White.copy(alpha = 0.05f),
        border = androidx.compose.foundation.BorderStroke(1.dp, color.copy(alpha = 0.3f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(40.dp)
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = title,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = description,
                color = Color.Gray,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
        }
    }
}
