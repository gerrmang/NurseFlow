package com.nurseflow.app.core.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.nurseflow.app.R
import com.nurseflow.app.ui.theme.NurseFlowColors as C

@Composable
fun ShiftChip(code: String, modifier: Modifier = Modifier, leave: Boolean = false) {
    val isLeave = leave || code.uppercase() in listOf("VY", "AM", "PM")
    val colors = if (isLeave) C.leaveBg to C.leaveFg else when (code.uppercase()) {
        "D" -> C.dayBg to C.dayFg; "E" -> C.eveningBg to C.eveningFg
        "N" -> C.nightBg to C.nightFg; "SOF" -> C.sofBg to C.sofFg
        "VY", "AM", "PM" -> C.leaveBg to C.leaveFg
        else -> C.offBg to C.offFg
    }
    Box(modifier.background(colors.first, RoundedCornerShape(6.dp)).drawBehind {
        if (isLeave) drawRoundRect(colors.second, cornerRadius = CornerRadius(6.dp.toPx()), style = Stroke(width = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx()))))
    }.defaultMinSize(minWidth = 24.dp, minHeight = 24.dp).padding(horizontal = 4.dp, vertical = 2.dp), contentAlignment = Alignment.Center) {
        Text(code, color = colors.second, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
fun WardNavigation(selected: String, admin: Boolean, onSelect: (String) -> Unit) {
    val tabs = listOf(Triple("home", "홈", R.drawable.nav_home), Triple("roster", "근무표", R.drawable.nav_calendar), Triple("requests", "신청", R.drawable.nav_schedule)) +
        (if (admin) listOf(Triple("staff", "구성원", R.drawable.nav_users)) else emptyList()) + Triple("more", "더보기", R.drawable.nav_menu)
    Surface(color = C.surface, shadowElevation = 1.dp) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            tabs.forEach { (id, label, asset) ->
                TextButton(onClick = { onSelect(id) }, modifier = Modifier.weight(1f).heightIn(min = 64.dp), contentPadding = PaddingValues(4.dp)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Image(painterResource(asset), contentDescription = null, modifier = Modifier.size(24.dp))
                        Text(label, color = if (id == selected) C.brandDeep else C.secondary, style = if (id == selected) MaterialTheme.typography.labelSmall.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold) else MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
fun MenuRow(label: String, value: String = "", onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(vertical = 14.dp)) {
        Text(label, Modifier.weight(1f), color = C.text, style = MaterialTheme.typography.bodyMedium)
        Text("$value  ›", color = C.secondary, style = MaterialTheme.typography.bodySmall)
    }
}
