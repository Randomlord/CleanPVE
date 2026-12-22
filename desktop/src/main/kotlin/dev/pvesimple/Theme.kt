package dev.pvesimple

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val Bg = Color(0xFF0A0A0A)
internal val Surface = Color(0xFF161616)
internal val FieldBg = Color(0xFF1C1C1C)
internal val Line = Color(0xFF2A2A2A)
internal val TextMain = Color(0xFFF3F3F3)
internal val Muted = Color(0xFFA3A3A3)
internal val Danger = Color(0xFFF07178)
internal val Ok = Color(0xFF8FDBB0)
internal val Warn = Color(0xFFE6C37A)
internal val Ram = Color(0xFF9BB0C9)
internal val Track = Color(0xFF2A2A2A)

internal val SliceColors = listOf(
    Color(0xFFF3F3F3),
    Color(0xFF9BB0C9),
    Color(0xFF8FDBB0),
    Color(0xFFE6C37A),
    Color(0xFFD2A8FF),
    Color(0xFFF07178),
    Color(0xFF8AB4FF),
    Color(0xFFC9A27A),
)

@Composable
internal fun Field(label: String, value: String, onChange: (String) -> Unit) {
    Column(Modifier.padding(vertical = 6.dp).width(520.dp)) {
        Text(label, color = Muted, fontSize = 12.sp)
        BasicTextField(
            value = value,
            onValueChange = onChange,
            textStyle = TextStyle(color = TextMain, fontSize = 15.sp),
            cursorBrush = SolidColor(Color.White),
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(FieldBg).border(1.dp, Line, RoundedCornerShape(12.dp)).padding(12.dp),
        )
    }
}

@Composable
internal fun Chip(label: String, on: Boolean, onClick: () -> Unit) {
    Text(
        label,
        color = if (on) Bg else TextMain,
        modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(if (on) TextMain else FieldBg).border(1.dp, Line, RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

@Composable
internal fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Surface).border(1.dp, Line, RoundedCornerShape(16.dp)).animateContentSize().padding(14.dp),
        content = content,
    )
}
