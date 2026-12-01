package com.nurseflow.app.core.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.YearMonth

@Composable
fun YearMonthField(label: String, value: String, enabled: Boolean, optional: Boolean = false, onChange: (String) -> Unit) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    var year by rememberSaveable { mutableStateOf("") }
    Column {
        OutlinedTextField(value, onChange, label = { Text(label) }, enabled = enabled, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row {
            TextButton(enabled = enabled, onClick = { year = runCatching { YearMonth.parse(value).year }.getOrDefault(YearMonth.now().year).toString(); choosing = true }) { Text("$label 선택") }
            if (optional && value.isNotEmpty()) TextButton(enabled = enabled, onClick = { onChange("") }) { Text("$label 비우기") }
        }
    }
    if (choosing) AlertDialog(onDismissRequest = { choosing = false }, title = { Text(label) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val number = year.toIntOrNull()
            Row {
                OutlinedButton(enabled = enabled && number != null && number > 1, onClick = { year = ((number ?: 1) - 1).toString() }) { Text("이전 해") }
                OutlinedButton(enabled = enabled && number != null && number < 9999, onClick = { year = ((number ?: 9999) + 1).toString() }) { Text("다음 해") }
            }
            OutlinedTextField(year, { if (it.length <= 4 && it.all(Char::isDigit)) year = it }, label = { Text("연도") }, singleLine = true, enabled = enabled, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            (1..12).chunked(3).forEach { months -> Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                months.forEach { month -> OutlinedButton(modifier = Modifier.weight(1f), contentPadding = PaddingValues(4.dp), enabled = enabled && number in 1..9999, onClick = { onChange(YearMonth.of(number!!, month).toString()); choosing = false }) { Text("${month}월") } }
            } }
        }
    }, confirmButton = { TextButton(onClick = { choosing = false }) { Text("닫기") } })
}
