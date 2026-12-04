package com.personal.voiceagent.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class AssistantTab(
    val title: String,
    val subtitle: String,
    val activeIcon: ImageVector,
    val inactiveIcon: ImageVector,
    val accentColor: Color
) {
    LIVE(
        title = "En Vivo",
        subtitle = "HUD",
        activeIcon = Icons.Filled.GraphicEq,
        inactiveIcon = Icons.Outlined.GraphicEq,
        accentColor = AppColors.Primary
    ),
    API(
        title = "API",
        subtitle = "Clave",
        activeIcon = Icons.Filled.Key,
        inactiveIcon = Icons.Outlined.Key,
        accentColor = AppColors.PrimaryContainer
    ),
    VOICE(
        title = "Voz",
        subtitle = "Perfil",
        activeIcon = Icons.Filled.RecordVoiceOver,
        inactiveIcon = Icons.Outlined.RecordVoiceOver,
        accentColor = AppColors.Secondary
    ),
    PERMISSIONS(
        title = "Sistema",
        subtitle = "Permisos",
        activeIcon = Icons.Filled.VerifiedUser,
        inactiveIcon = Icons.Outlined.VerifiedUser,
        accentColor = AppColors.InverseSurface
    )
}

@Composable
fun Flip3DTabBar(
    selectedTab: AssistantTab,
    onTabSelected: (AssistantTab) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = AppColors.SurfaceContainerLowest,
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, AppColors.OutlineVariant.copy(alpha = 0.7f)),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AssistantTab.entries.forEach { tab ->
                Flip3DTabItem(
                    tab = tab,
                    selected = tab == selectedTab,
                    onClick = { onTabSelected(tab) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun Flip3DTabItem(
    tab: AssistantTab,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current.density
    val rotationY by animateFloatAsState(
        targetValue = if (selected) 180f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "tab_flip_${tab.name}"
    )

    val scale by animateFloatAsState(
        targetValue = if (selected) 1.04f else 0.96f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "tab_scale_${tab.name}"
    )

    val showingBack = rotationY > 90f

    Box(
        modifier = modifier
            .height(64.dp)
            .graphicsLayer {
                this.rotationY = rotationY
                this.scaleX = scale
                this.scaleY = scale
                cameraDistance = 14f * density
            }
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (showingBack) tab.accentColor else AppColors.SurfaceContainerLow
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        if (showingBack) {
            // Cara trasera activa (volteada en 3D): des-espejamos con rotationY = 180f
            Column(
                modifier = Modifier
                    .graphicsLayer { this.rotationY = 180f }
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.22f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = tab.activeIcon,
                        contentDescription = tab.title,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    text = tab.title,
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
        } else {
            // Cara frontal inactiva
            Column(
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = tab.inactiveIcon,
                    contentDescription = tab.title,
                    tint = AppColors.OnSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = tab.title,
                    color = AppColors.OnSurfaceVariant,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1
                )
            }
        }
    }
}
