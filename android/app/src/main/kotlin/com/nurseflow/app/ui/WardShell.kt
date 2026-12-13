package com.nurseflow.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nurseflow.app.core.ui.*
import com.nurseflow.app.ui.theme.NurseFlowColors as C

/** Bottom tabs of a ward (web mobile shell: 홈·근무표·신청·구성원·더보기). 구성원 is for admins only. */
enum class WardTab { HOME, ROSTER, REQUESTS, MEMBERS, MORE }

private data class TabSpec(val tab: WardTab, val label: String, val icon: ImageVector)

private fun tabsFor(isAdmin: Boolean) = listOfNotNull(
    TabSpec(WardTab.HOME, "홈", NfIcons.home),
    TabSpec(WardTab.ROSTER, if (isAdmin) "근무표" else "내 근무표", NfIcons.roster),
    TabSpec(WardTab.REQUESTS, "신청", NfIcons.requests),
    if (isAdmin) TabSpec(WardTab.MEMBERS, "구성원", NfIcons.members) else null,
    TabSpec(WardTab.MORE, "더보기", NfIcons.more),
)

/** Tabs a role can open; a stale tab (e.g. 구성원 after losing admin) falls back to home. */
fun WardTab.allowedFor(isAdmin: Boolean): WardTab = if (this == WardTab.MEMBERS && !isAdmin) WardTab.HOME else this

/**
 * The frame of one ward: a top bar on the tabs drawn by the shell itself (home, 더보기) and the bottom tabs.
 * Roster, requests and members keep their own headers until they are restyled.
 */
@Composable
fun WardShell(
    wardName: String,
    isAdmin: Boolean,
    displayName: String?,
    tab: WardTab,
    onTab: (WardTab) -> Unit,
    content: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxSize().background(C.canvas)) {
        if (tab == WardTab.HOME || tab == WardTab.MORE) {
            Row(
                Modifier.fillMaxWidth().background(C.surface).padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(wardName, style = MaterialTheme.typography.labelMedium, color = C.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (tab == WardTab.HOME) "홈" else "더보기", style = MaterialTheme.typography.titleLarge, color = C.text)
                }
                NfBadge(if (isAdmin) "관리자" else "간호사", if (isAdmin) Tone.Brand else Tone.Muted)
                NfAvatar(displayName?.take(1) ?: "나", size = 32.dp)
            }
            NfDivider()
        }
        Box(Modifier.weight(1f)) { content() }
        NavigationBar(containerColor = C.surface, tonalElevation = 0.dp) {
            tabsFor(isAdmin).forEach { spec ->
                val selected = spec.tab == tab
                NavigationBarItem(
                    selected = selected,
                    modifier = Modifier.testTag("tab-${spec.tab.name}"),
                    onClick = { onTab(spec.tab) },
                    icon = { NfIcon(spec.icon, if (selected) C.brand else C.muted, size = 22.dp) },
                    label = { Text(spec.label, style = MaterialTheme.typography.labelSmall) },
                    colors = NavigationBarItemDefaults.colors(
                        selectedTextColor = C.brand, unselectedTextColor = C.muted, indicatorColor = C.brandSoft,
                    ),
                )
            }
        }
    }
}

/** Admin roster tab switch between the published month and draft work (until the roster screens are merged). */
@Composable
fun RosterModeSwitch(draft: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().background(C.surface).padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(false to "공개된 근무표", true to "초안 작성·검토").forEach { (value, label) ->
            FilterChip(
                selected = draft == value, onClick = { onChange(value) }, label = { Text(label) },
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = C.brandSoft, selectedLabelColor = C.brandDeep),
            )
        }
    }
}
