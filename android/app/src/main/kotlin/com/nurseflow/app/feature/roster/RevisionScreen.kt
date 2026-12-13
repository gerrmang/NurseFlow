package com.nurseflow.app.feature.roster

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nurseflow.app.R
import com.nurseflow.app.ui.theme.NurseFlowColors as C
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalTextApi::class)
private val revisionFont = FontFamily(listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.Bold).map { weight ->
    Font(R.font.noto_sans_kr, weight = weight, variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)))
})
private val caption = androidx.compose.ui.text.TextStyle(fontFamily = revisionFont, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 14.sp, color = C.secondary)
private val body = androidx.compose.ui.text.TextStyle(fontFamily = revisionFont, fontSize = 14.sp, lineHeight = 20.sp, color = C.text)
private val sectionTitle = body.copy(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold)

@Composable
fun RevisionScreen(month: YearMonth, state: RevisionScreenState, onBack: () -> Unit, onReload: () -> Unit) {
    var comparing by rememberSaveable(month.toString()) { mutableStateOf(false) }
    BackHandler { if (comparing) comparing = false else onBack() }
    Column(Modifier.fillMaxSize().background(C.canvas).verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("‹ 뒤로", Modifier.width(36.dp).heightIn(min = 43.dp).clickable(role = Role.Button) { if (comparing) comparing = false else onBack() }.wrapContentHeight(Alignment.CenterVertically), style = body.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = C.secondary))
            Column {
                Text(if (comparing) "공개본 비교" else "버전 기록", style = body.copy(fontSize = 18.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold))
                Text("${month.year}년 ${month.monthValue}월", style = caption.copy(fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight.Normal))
            }
        }
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (state.loading) CircularProgressIndicator()
            state.error?.let { Text(it, style = body); OutlinedButton(onClick = onReload) { Text("다시 불러오기") } }
            state.content?.let { content ->
                if (!comparing) {
                    Column(Modifier.fillMaxWidth().background(C.surface, RoundedCornerShape(16.dp)).padding(horizontal = 16.dp, vertical = 4.dp)) {
                        content.history.items.forEachIndexed { index, item ->
                            Row(Modifier.fillMaxWidth().then(if (item.current) Modifier.clickable { comparing = true } else Modifier).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text("공개본 v${item.revision}", style = body)
                                    Text(Instant.parse(item.publishedAt).atZone(ZoneId.of(content.timeZone)).format(DateTimeFormatter.ofPattern("M월 d일 HH:mm", Locale.KOREAN)), style = caption)
                                }
                                Text(if (item.current) "현재 공개" else "이전", Modifier.background(if (item.current) C.brandSoft else C.offBg, RoundedCornerShape(16.dp)).padding(horizontal = 10.dp, vertical = 4.dp), style = caption.copy(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, color = if (item.current) C.brandDeep else C.secondary))
                                if (item.current) Image(painterResource(R.drawable.b11_chevron), contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                            if (index < content.history.items.lastIndex) HorizontalDivider(color = C.border)
                        }
                    }
                    Text("현재 공개본을 누르면 직전 공개본과 바뀐 근무를 보여 줘요. 공개본은 수정할 수 없어요.", style = caption)
                } else {
                    Column(Modifier.fillMaxWidth().border(1.dp, C.border, RoundedCornerShape(16.dp)).background(C.surface, RoundedCornerShape(16.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (content.previousRevision == null) "처음 공개한 근무표예요" else "공개본 v${content.revision} ↔ v${content.previousRevision} 비교", style = sectionTitle)
                        when {
                            content.previousRevision == null -> Text("아직 비교할 이전 공개본이 없어요.", style = body)
                            content.rows.isEmpty() -> Text("직전 공개본과 바뀐 근무가 없어요.", style = body)
                            else -> {
                                Text("바뀐 날짜 ${content.rows.map { it.date }.distinct().size}일", Modifier.border(1.dp, C.brand, RoundedCornerShape(8.dp)).background(C.brandSoft, RoundedCornerShape(8.dp)).padding(horizontal = 14.dp, vertical = 7.dp), style = body.copy(color = C.brandDeep, fontWeight = FontWeight.Bold))
                                content.rows.forEach { row ->
                                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Text(row.name, Modifier.weight(1f), style = body)
                                            Text(LocalDate.parse(row.date).format(DateTimeFormatter.ofPattern("M월 d일 (E)", Locale.KOREAN)), style = body.copy(color = C.secondary))
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                            RevisionShifts(row.before, content.timeZone, "이전", Modifier.weight(1f))
                                            Text("→", style = body)
                                            RevisionShifts(row.after, content.timeZone, "현재", Modifier.weight(1f))
                                        }
                                    }
                                    HorizontalDivider(color = C.border)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RevisionShifts(shifts: List<RevisionShift>, zone: String, label: String, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = caption)
        if (shifts.isEmpty()) Text("배정 없음", style = caption)
        shifts.forEach { shift ->
            val colors = when (shift.code) { "D" -> C.dayBg to C.dayFg; "E" -> C.eveningBg to C.eveningFg; "N" -> C.nightBg to C.nightFg; else -> C.offBg to C.offFg }
            Box(Modifier.sizeIn(minWidth = 22.dp, minHeight = 22.dp).background(colors.first, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) { Text(shift.code, style = caption.copy(color = colors.second, fontWeight = FontWeight.Bold)) }
            val start = Instant.parse(shift.start).atZone(ZoneId.of(zone)); val end = Instant.parse(shift.end).atZone(ZoneId.of(zone))
            val time = DateTimeFormatter.ofPattern("HH:mm")
            Text("${start.format(time)} → ${if (start.toLocalDate() == end.toLocalDate()) "" else "${end.toLocalDate()} "}${end.format(time)}", style = caption)
        }
    }
}
