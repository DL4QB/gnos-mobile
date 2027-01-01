package de.gnos.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.gnos.mobile.R

private data class HudNavTab(
    val index: Int,
    val label: String,
    val iconRes: Int,
)

private val HudNavTabs = listOf(
    HudNavTab(0, "Postfach", R.drawable.ic_nav_mail),
    HudNavTab(1, "Chat", R.drawable.ic_nav_chat),
    HudNavTab(2, "MHeard", R.drawable.ic_nav_mheard),
    HudNavTab(3, "Media", R.drawable.ic_nav_media),
)

private val HudNavItemColors
    @Composable get() = NavigationBarItemDefaults.colors(
        selectedIconColor = HudAccent,
        selectedTextColor = HudAccent,
        indicatorColor = HudNavActive,
        unselectedIconColor = HudNavHead,
        unselectedTextColor = HudNavHead,
        disabledIconColor = HudMuted.copy(alpha = 0.4f),
        disabledTextColor = HudMuted.copy(alpha = 0.4f),
    )

/**
 * Untere Hauptnavigation im Quantum-HUD-Stil: vier Fachbereiche und "Mehr".
 * Die Ereignispunkte kommen aus der bestehenden alertMask (neue Ereignisse
 * seit dem letzten Besuch, keine behaupteten Ungelesen-Zahlen).
 */
@Composable
fun HudBottomNavigation(
    selectedTab: Int,
    alertMask: Int,
    enabled: Boolean = true,
    onSelectTab: (Int) -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        HorizontalDivider(color = HudBorder.copy(alpha = 0.8f))
        NavigationBar(
            modifier = Modifier.fillMaxWidth(),
            containerColor = HudNavBg,
            contentColor = HudNavText,
            tonalElevation = 0.dp,
            windowInsets = WindowInsets(0, 0, 0, 0),
        ) {
            HudNavTabs.forEach { tab ->
                val selected = selectedTab == tab.index
                val alerted = alertMask and (1 shl tab.index) != 0
                NavigationBarItem(
                    selected = selected,
                    onClick = { onSelectTab(tab.index) },
                    enabled = enabled,
                    colors = HudNavItemColors,
                    icon = {
                        if (alerted) {
                            BadgedBox(badge = { Badge(containerColor = HudAlert) }) {
                                Icon(
                                    painter = painterResource(tab.iconRes),
                                    contentDescription = null,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                        } else {
                            Icon(
                                painter = painterResource(tab.iconRes),
                                contentDescription = null,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    },
                    label = {
                        Text(
                            text = tab.label,
                            fontSize = 11.sp,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    alwaysShowLabel = true,
                )
            }
            NavigationBarItem(
                selected = false,
                onClick = onMore,
                enabled = enabled,
                colors = HudNavItemColors,
                icon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_nav_more),
                        contentDescription = null,
                        modifier = Modifier.size(24.dp),
                    )
                },
                label = {
                    Text(
                        text = "Mehr",
                        fontSize = 11.sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                alwaysShowLabel = true,
            )
        }
    }
}

/** "Mehr"-Sheet von unten: Einstellungen und App beenden, im Daumenbereich. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HudMoreSheet(
    onDismiss: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenMeshRoute: () -> Unit,
    onOpenOwnPosition: () -> Unit,
    onExit: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = HudCard,
        contentColor = HudText,
        scrimColor = Color(0x99000000),
        tonalElevation = 0.dp,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 10.dp, bottom = 4.dp)
                    .width(40.dp)
                    .height(4.dp)
                    .background(HudBorder, RoundedCornerShape(2.dp)),
            )
        },
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
            Text(
                text = "Mehr",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = HudAccent,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
            )
            MoreSheetRow(
                iconRes = R.drawable.ic_settings,
                label = "Einstellungen",
                color = HudText,
                onClick = onOpenSettings,
            )
            MoreSheetRow(
                iconRes = R.drawable.ic_nav_mheard,
                label = "Mesh-Routing",
                color = HudText,
                onClick = onOpenMeshRoute,
            )
            MoreSheetRow(
                iconRes = R.drawable.ic_location,
                label = "Eigene Position",
                color = HudText,
                onClick = onOpenOwnPosition,
            )
            HorizontalDivider(
                color = HudBorder.copy(alpha = 0.6f),
                modifier = Modifier.padding(horizontal = 20.dp),
            )
            MoreSheetRow(
                iconRes = R.drawable.ic_power,
                label = "App beenden",
                color = GnosTheme.colors.err,
                onClick = onExit,
            )
        }
    }
}

@Composable
private fun MoreSheetRow(
    iconRes: Int,
    label: String,
    color: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(14.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = color,
        )
    }
}
