package com.nurseflow.app.core.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nurseflow.app.ui.theme.NurseFlowColors as C

/*
 * Shared building blocks of the redesigned screens: the same parts the web uses after its redesign (card, badge,
 * shift chip, hero, list row, line icons), so a screen reads the same on both clients.
 */

/** Line icons drawn from the web's SVG paths (web/src/ui/WardNav.tsx), 24×24, stroke 1.8. */
object NfIcons {
    private fun line(name: String, vararg paths: String): ImageVector = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        paths.forEach { d ->
            addPath(addPathNodes(d), fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
        }
    }.build()
    val home = line("home", "M3 10.5 12 3l9 7.5V20a1 1 0 0 1-1 1h-5v-6H9v6H4a1 1 0 0 1-1-1z")
    val roster = line("roster", "M4 6a2 2 0 0 1 2-2h12a2 2 0 0 1 2 2v13a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2zM4 10h16M8 2v4M16 2v4")
    val requests = line("requests", "M4 6a2 2 0 0 1 2-2h12a2 2 0 0 1 2 2v13a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2zM8 2v4M16 2v4M9 14l2 2 4-4")
    val members = line("members", "M9 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM2 21v-1a6 6 0 0 1 12 0v1M16 3.5a4 4 0 0 1 0 7M22 21v-1a6 6 0 0 0-4-5.6")
    val settings = line("settings", "M4 7h10M18 7h2M4 17h4M12 17h8M14 4v6M8 14v6")
    val more = line("more", "M4 6h16M4 12h16M4 18h16")
    val chevron = line("chevron", "M9 6l6 6-6 6")
    val back = line("back", "M15 6l-6 6 6 6")
    val logout = line("logout", "M15 4h3a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-3M10 17l5-5-5-5M15 12H3")
    val swap = line("swap", "M7 4v16M7 4 4 7M7 4l3 3M17 20V4M17 20l-3-3M17 20l3-3")
    val invite = line("invite", "M9 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM2 21v-1a6 6 0 0 1 12 0v1M19 8v6M16 11h6")
    val clock = line("clock", "M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM12 7v5l3 2")
    val check = line("check", "M5 12l4 4 10-10")
    val up = line("up", "M6 15l6-6 6 6")
    val down = line("down", "M6 9l6 6 6-6")
    val plus = line("plus", "M12 5v14M5 12h14")
    /** Vertical ellipsis drawn as three short round-capped strokes (overflow menu). */
    val moreVert = line("moreVert", "M12 5v.5M12 12v.5M12 19v.5")
}

@Composable
fun NfIcon(icon: ImageVector, tint: Color, size: Dp = 24.dp, description: String? = null) {
    Image(rememberVectorPainter(icon), description, Modifier.size(size), colorFilter = ColorFilter.tint(tint))
}

/** White card with the web's soft border and shadow. */
@Composable
fun NfCard(modifier: Modifier = Modifier, padding: Dp = 18.dp, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .fillMaxWidth()
            .shadow(2.dp, shape, ambientColor = Color(0x14161833), spotColor = Color(0x14161833))
            .clip(shape)
            .background(C.surface)
            .border(1.dp, C.border, shape)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(padding),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

@Composable
fun NfSectionTitle(text: String, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.titleMedium, color = C.text, modifier = Modifier.weight(1f).semantics { heading() })
        trailing?.invoke()
    }
}

enum class Tone(val bg: Color, val fg: Color) {
    Brand(C.brandSoft, C.brandDeep), Success(C.successSoft, C.success), Warning(C.warningSoft, C.warning),
    Danger(C.dangerSoft, C.danger), Muted(C.subtle, C.secondary), Info(C.infoSoft, C.info),
}

@Composable
fun NfBadge(text: String, tone: Tone = Tone.Brand, modifier: Modifier = Modifier) {
    Text(
        text, modifier.clip(RoundedCornerShape(999.dp)).background(tone.bg).padding(horizontal = 10.dp, vertical = 3.dp),
        color = tone.fg, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, maxLines = 1,
    )
}

/** Colours of a shift or rest code, as web ShiftChip; unknown codes keep a neutral look. */
fun shiftColors(code: String): Pair<Color, Color> = when (code.uppercase()) {
    "D" -> C.dayBg to C.dayFg
    "E" -> C.eveningBg to C.eveningFg
    "N" -> C.nightBg to C.nightFg
    "OF", "O", "OFF" -> C.offBg to C.offFg
    "SOF" -> C.sofBg to C.sofFg
    "VY", "AM", "PM", "반차" -> C.leaveBg to C.leaveFg
    else -> C.subtle to C.secondary
}

@Composable
fun ShiftChip(code: String, modifier: Modifier = Modifier, size: Dp = 28.dp) {
    val (bg, fg) = shiftColors(code)
    Box(
        modifier.defaultMinSize(size, size).clip(RoundedCornerShape(6.dp)).background(bg).padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) { Text(code, color = fg, fontWeight = FontWeight.Bold, fontSize = if (size >= 28.dp) 13.sp else 11.sp, maxLines = 1) }
}

@Composable
fun NfPrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, loading: Boolean = false) {
    Button(
        onClick, modifier.heightIn(min = 48.dp), enabled = enabled && !loading, shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(containerColor = C.brand, contentColor = Color.White),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
    ) {
        if (loading) CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
        else Text(text, style = MaterialTheme.typography.labelLarge, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
fun NfSecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    OutlinedButton(
        onClick, modifier.heightIn(min = 48.dp), enabled = enabled, shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, C.borderStrong),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = C.surface, contentColor = C.text),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
    ) { Text(text, style = MaterialTheme.typography.labelLarge, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
}

/** Gradient summary block at the top of a home (web .home-hero). */
@Composable
fun NfHero(caption: String, title: String, modifier: Modifier = Modifier, actions: @Composable RowScope.() -> Unit = {}) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier.fillMaxWidth().shadow(6.dp, shape, ambientColor = C.brand, spotColor = C.brand).clip(shape).background(C.heroBrush).padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(caption, color = Color.White.copy(alpha = 0.82f), style = MaterialTheme.typography.bodyMedium)
        Text(title, color = Color.White, style = MaterialTheme.typography.headlineMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

/** A white button on the hero for the first action, translucent outlined for the others. */
@Composable
fun HeroButton(text: String, onClick: () -> Unit, primary: Boolean, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier.heightIn(min = 44.dp).clip(shape)
            .background(if (primary) Color.White else Color.White.copy(alpha = 0.12f))
            .border(1.dp, Color.White.copy(alpha = if (primary) 1f else 0.35f), shape)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (primary) C.brandDeep else Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 1) }
}

/** A tappable row with an optional count and a chevron (web .todo-list). */
@Composable
fun NfListRow(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, count: Int? = null, detail: String? = null, icon: ImageVector? = null) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (icon != null) NfIcon(icon, C.secondary, 22.dp)
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = C.text)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = C.secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (count != null) {
            Box(
                Modifier.defaultMinSize(28.dp, 24.dp).clip(RoundedCornerShape(999.dp)).background(if (count > 0) C.brandSoft else C.subtle).padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) { Text("$count", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = if (count > 0) C.brandDeep else C.secondary) }
        }
        NfIcon(NfIcons.chevron, C.muted, 18.dp)
    }
}

@Composable
fun NfDivider() = HorizontalDivider(color = C.border, thickness = 1.dp)

/** Round initial of a person or ward. */
@Composable
fun NfAvatar(text: String, size: Dp = 36.dp, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).clip(CircleShape).background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(C.brandBright, C.violet))),
        contentAlignment = Alignment.Center,
    ) { Text(text.take(1), color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.42f).sp) }
}

/** Screen header for pages opened from a tab: back arrow, title and optional caption. */
@Composable
fun NfPageHeader(title: String, onBack: (() -> Unit)?, caption: String? = null, trailing: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().background(C.surface).padding(start = if (onBack != null) 4.dp else 20.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onBack).semantics { contentDescription = "뒤로" }, contentAlignment = Alignment.Center) {
                NfIcon(NfIcons.back, C.text, 22.dp)
            }
        }
        Column(Modifier.weight(1f)) {
            if (caption != null) Text(caption, style = MaterialTheme.typography.bodySmall, color = C.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(title, style = MaterialTheme.typography.titleLarge, color = C.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
        }
        trailing?.invoke()
    }
    NfDivider()
}

@Composable
fun NfLoading(text: String = "불러오고 있어요…") {
    Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(20.dp), color = C.brand, strokeWidth = 2.dp)
        Spacer(Modifier.width(10.dp))
        Text(text, color = C.secondary, style = MaterialTheme.typography.bodyMedium)
    }
}

/**
 * A page opened from a tab or 더보기: [NfPageHeader] over the canvas, then the body column. [scroll] false is for
 * bodies holding their own lazy list.
 */
@Composable
fun NfPage(
    title: String, onBack: (() -> Unit)?, caption: String? = null, trailing: (@Composable () -> Unit)? = null,
    scroll: Boolean = true, spacing: Dp = 12.dp, content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize().background(C.canvas)) {
        NfPageHeader(title, onBack, caption, trailing)
        Column(
            Modifier.fillMaxSize().then(if (scroll) Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()) else Modifier).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(spacing), content = content,
        )
    }
}

/** Two or more equal segments in a soft track, the selected one raised (web .segmented). */
@Composable
fun NfSegmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.subtle).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEachIndexed { index, label ->
            val on = index == selected
            Box(
                Modifier.weight(1f).heightIn(min = 40.dp).clip(RoundedCornerShape(9.dp))
                    .background(if (on) C.surface else Color.Transparent)
                    .then(if (on) Modifier.border(1.dp, C.border, RoundedCornerShape(9.dp)) else Modifier)
                    .selectable(on, role = Role.Tab, onClick = { onSelect(index) }),
                contentAlignment = Alignment.Center,
            ) { Text(label, style = MaterialTheme.typography.titleSmall, color = if (on) C.brandDeep else C.secondary, maxLines = 1) }
        }
    }
}

/** A label on the left and its value on the right, for read-only facts inside a card. */
@Composable
fun NfLabelValue(label: String, value: String, modifier: Modifier = Modifier, valueContent: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth().heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = C.secondary, modifier = Modifier.width(104.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            if (valueContent != null) valueContent()
            else Text(value, style = MaterialTheme.typography.bodyLarge, color = C.text, textAlign = androidx.compose.ui.text.style.TextAlign.End)
        }
    }
}

/** A short tinted note (info, warning) instead of loose body text. */
@Composable
fun NfNote(text: String, modifier: Modifier = Modifier, tone: Tone = Tone.Info) {
    Text(
        text, modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(tone.bg).padding(horizontal = 14.dp, vertical = 10.dp),
        color = tone.fg, style = MaterialTheme.typography.bodySmall,
    )
}

/** A selectable pill for choosing one value among a few (team, rank, stage). */
@Composable
fun NfChoiceChip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier.heightIn(min = 36.dp).clip(shape)
            .background(if (selected) C.brandSoft else C.surface)
            .border(1.dp, if (selected) C.brand else C.borderStrong, shape)
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = when { selected -> C.brandDeep; enabled -> C.text; else -> C.muted }, maxLines = 1)
    }
}

/** Small round icon button (36dp visual, 44dp touch) with an accessibility label. */
@Composable
fun NfIconButton(icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Box(
        modifier.size(40.dp).clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { NfIcon(icon, if (enabled) C.secondary else C.borderStrong, 20.dp) }
}

/** Title and optional caption at the top of a section card, with an optional trailing badge or action. */
@Composable
fun NfCardHeader(title: String, caption: String? = null, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = C.text, modifier = Modifier.weight(1f).semantics { heading() })
            trailing?.invoke()
        }
        if (caption != null) Text(caption, style = MaterialTheme.typography.bodySmall, color = C.secondary)
    }
}

/**
 * Numbered steps of a flow: done steps show a check, the current one is filled and labelled in brand colour.
 * [current] past the last index means every step is done.
 */
@Composable
fun NfStepBar(steps: List<String>, current: Int, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        steps.forEachIndexed { i, label ->
            val done = i < current
            val now = i == current
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).height(2.dp).background(if (i == 0) Color.Transparent else if (i <= current) C.brand else C.border))
                    Box(
                        Modifier.size(24.dp).clip(CircleShape)
                            .background(when { done -> C.brand; now -> C.brand; else -> C.surface })
                            .border(if (done || now) 0.dp else 1.5.dp, if (done || now) Color.Transparent else C.borderStrong, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (done) NfIcon(NfIcons.check, Color.White, 14.dp)
                        else Text("${i + 1}", color = if (now) Color.White else C.muted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    Box(Modifier.weight(1f).height(2.dp).background(if (i == steps.lastIndex) Color.Transparent else if (i < current) C.brand else C.border))
                }
                Text(label, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontWeight = if (now) FontWeight.Bold else FontWeight.Medium,
                    color = when { now -> C.brandDeep; done -> C.text; else -> C.muted })
            }
        }
    }
}

/** One summary number with its label (필요·배치·빈 칸): a tinted tile so the figure reads first. */
@Composable
fun NfMetric(label: String, value: String, modifier: Modifier = Modifier, tone: Tone = Tone.Muted, unit: String? = null) {
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).background(if (tone == Tone.Muted) C.subtle else tone.bg)
            .semantics(mergeDescendants = true) { contentDescription = "$label $value${unit.orEmpty()}" }
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = if (tone == Tone.Muted) C.secondary else tone.fg, maxLines = 1)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold, color = if (tone == Tone.Muted) C.text else tone.fg, maxLines = 1)
            if (unit != null) Text(unit, style = MaterialTheme.typography.labelMedium, color = C.secondary, modifier = Modifier.padding(start = 2.dp, bottom = 3.dp))
        }
    }
}

/** Metrics side by side in equal widths. */
@Composable
fun NfMetricRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

/**
 * A count with − and + around an editable number, for headcounts. Typing replaces the value; [tag] goes on the text field
 * so tests can still type into it.
 */
@Composable
fun NfStepper(value: Int, onChange: (Int) -> Unit, label: String, modifier: Modifier = Modifier, enabled: Boolean = true, tag: String? = null, max: Int = 999) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier.height(40.dp).clip(shape).background(if (enabled) C.surface else C.subtle).border(1.dp, C.borderStrong, shape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StepperButton("−", "$label 줄이기", enabled && value > 0) { onChange(value - 1) }
        androidx.compose.foundation.text.BasicTextField(
            value.toString(), { t -> (t.filter(Char::isDigit).take(3).toIntOrNull() ?: 0).coerceAtMost(max).let(onChange) },
            enabled = enabled, singleLine = true,
            textStyle = MaterialTheme.typography.titleSmall.copy(color = if (enabled) C.text else C.muted, textAlign = androidx.compose.ui.text.style.TextAlign.Center),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
            modifier = Modifier.width(36.dp).semantics { contentDescription = label }.then(if (tag != null) Modifier.testTag(tag) else Modifier),
        )
        StepperButton("+", "$label 늘리기", enabled && value < max) { onChange(value + 1) }
    }
}

@Composable
private fun StepperButton(text: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(40.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { Text(text, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = if (enabled) C.brand else C.borderStrong) }
}

/** Sideways-scrolling tabs for one level of navigation inside a page (settings sections). */
@Composable
fun NfTabs(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.subtle)
            .horizontalScroll(androidx.compose.foundation.rememberScrollState()).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEachIndexed { index, label ->
            val on = index == selected
            Box(
                Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(9.dp))
                    .background(if (on) C.surface else Color.Transparent)
                    .then(if (on) Modifier.border(1.dp, C.border, RoundedCornerShape(9.dp)) else Modifier)
                    .selectable(on, enabled = enabled, role = Role.Tab, onClick = { onSelect(index) })
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) { Text(label, style = MaterialTheme.typography.titleSmall, color = if (on) C.brandDeep else C.secondary, maxLines = 1) }
        }
    }
}

/** A dropdown that looks like a form field: small label above the chosen value and a down chevron. */
@Composable
fun NfSelectField(
    label: String, value: String?, options: List<Pair<String, String>>, onPick: (String) -> Unit,
    modifier: Modifier = Modifier, enabled: Boolean = true, placeholder: String = "선택해 주세요", tag: String? = null,
) {
    var expanded by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    Box(modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().clip(shape).background(if (enabled) C.surface else C.subtle).border(1.dp, C.borderStrong, shape)
                .clickable(enabled = enabled && options.isNotEmpty(), role = Role.Button) { expanded = true }
                .then(if (tag != null) Modifier.testTag(tag) else Modifier)
                .padding(horizontal = 14.dp, vertical = 8.dp),
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = C.secondary)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(value ?: placeholder, style = MaterialTheme.typography.bodyLarge, color = if (value == null) C.muted else if (enabled) C.text else C.muted,
                    modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                NfIcon(NfIcons.down, C.secondary, 18.dp)
            }
        }
        DropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            options.forEach { (id, title) -> DropdownMenuItem(text = { Text(title) }, onClick = { expanded = false; onPick(id) }) }
        }
    }
}

/** A setting turned on or off: label and help on the left, a switch on the right. */
@Composable
fun NfSwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, help: String? = null, enabled: Boolean = true, tag: String? = null) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = if (enabled) C.text else C.muted)
            if (help != null) Text(help, style = MaterialTheme.typography.bodySmall, color = C.secondary)
        }
        Switch(checked, null, enabled = enabled, modifier = if (tag != null) Modifier.testTag(tag) else Modifier,
            colors = SwitchDefaults.colors(checkedTrackColor = C.brand, checkedThumbColor = Color.White))
    }
}

/**
 * A tappable row inside a card: leading content (shift chip, avatar), a title with an optional subtitle, and trailing
 * chips. Used for slots, problems and requests so every list reads the same.
 */
@Composable
fun NfItemRow(
    title: String, modifier: Modifier = Modifier, subtitle: String? = null, subtitleColor: Color = C.secondary,
    selected: Boolean = false, onClick: (() -> Unit)? = null, enabled: Boolean = true, description: String? = null,
    leading: (@Composable () -> Unit)? = null, trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier.fillMaxWidth().heightIn(min = 52.dp).clip(shape)
            .background(if (selected) C.brandSoft else C.surface)
            .border(1.dp, if (selected) C.brand else C.border, shape)
            .then(if (onClick != null) Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick) else Modifier)
            .then(if (description != null) Modifier.semantics(mergeDescendants = true) { contentDescription = description; this.selected = selected } else Modifier)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        leading?.invoke()
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = C.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = subtitleColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        trailing?.invoke(this)
    }
}

/** A small coloured square with a label, for calendar and grid legends. */
@Composable
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
fun NfLegend(items: List<Triple<String, Color, Color>>, modifier: Modifier = Modifier) {
    androidx.compose.foundation.layout.FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items.forEach { (label, bg, border) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.size(12.dp).clip(RoundedCornerShape(3.dp)).background(bg).border(1.dp, border, RoundedCornerShape(3.dp)))
                Text(label, style = MaterialTheme.typography.labelMedium, color = C.secondary)
            }
        }
    }
}
