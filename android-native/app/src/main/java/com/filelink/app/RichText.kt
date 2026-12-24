package com.filelink.app

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/** Emoji an AI model may still write, and the line icon drawn in its place. Any other emoji is left out. */
private val ICONS: List<Pair<String, ImageVector>> = listOf(
    "✅✔✓☑" to Icons.Outlined.CheckCircle, "❌✖✗✘⛔🚫" to Icons.Outlined.Cancel, "⚠🚨" to Icons.Outlined.WarningAmber,
    "ℹ" to Icons.Outlined.Info, "💡" to Icons.Outlined.Lightbulb, "📁📂🗂" to Icons.Outlined.Folder,
    "📄📃📝📑📋" to Icons.Outlined.Description, "🔍🔎" to Icons.Outlined.Search, "🖥💻" to Icons.Outlined.Computer,
    "📱" to Icons.Outlined.Smartphone, "🔒🔐" to Icons.Outlined.Lock, "🔑" to Icons.Outlined.Key, "🌐🌍" to Icons.Outlined.Language,
    "🚀" to Icons.Outlined.RocketLaunch, "⚡" to Icons.Outlined.Bolt, "🔄🔁" to Icons.Outlined.Refresh, "📊📈📉" to Icons.Outlined.BarChart,
    "🗑" to Icons.Outlined.Delete, "📸📷" to Icons.Outlined.PhotoCamera, "🎤🎙" to Icons.Outlined.Mic, "🔊🔉" to Icons.Outlined.VolumeUp,
    "🔔" to Icons.Outlined.Notifications, "⏰⏱⏳⌛🕒" to Icons.Outlined.Schedule, "⚙🛠🔧🔨" to Icons.Outlined.Build,
    "📦" to Icons.Outlined.Inventory2, "🎵🎶" to Icons.Outlined.MusicNote, "🛡" to Icons.Outlined.Shield, "✨" to Icons.Outlined.AutoAwesome,
    "⭐🌟" to Icons.Outlined.StarOutline, "👤👥" to Icons.Outlined.Person, "📶📡" to Icons.Outlined.Wifi, "💾💿" to Icons.Outlined.Save,
    "📤📨✉📧" to Icons.Outlined.Send, "🤖" to Icons.Outlined.SmartToy, "✏🖊" to Icons.Outlined.Edit, "🔗" to Icons.Outlined.Link,
)
private val BY_CODE: Map<Int, Int> = ICONS.flatMapIndexed { i, (s, _) -> s.codePoints().toArray().map { it to i } }.toMap()
private fun isEmoji(c: Int) = c == 0x2139 || c in 0x231A..0x23FF || c == 0x25B6 || c in 0x2600..0x27BF || c in 0x2B00..0x2BFF || c in 0x1F000..0x1FAFF
private fun isJoiner(c: Int) = c == 0xFE0F || c == 0xFE0E || c == 0x200D || c in 0x1F3FB..0x1F3FF

private fun AnnotatedString.Builder.plain(s: String) {
    var i = 0
    while (i < s.length) {
        val c = s.codePointAt(i); i += Character.charCount(c)
        when {
            isJoiner(c) -> {}
            isEmoji(c) -> { val k = BY_CODE[c]; if (k != null) appendInlineContent("i$k", " ") else if (i < s.length && s[i] == ' ') i++ }
            else -> append(String(Character.toChars(c)))
        }
    }
}

private val MARK = Regex("`([^`]+)`|\\*\\*([^*]+)\\*\\*|\\*([^*\\s][^*]*)\\*|\\[([^\\]]+)]\\(([^)\\s]+)\\)")

private fun line(s: String, code: Color, link: Color): AnnotatedString = buildAnnotatedString {
    var last = 0
    for (m in MARK.findAll(s)) {
        plain(s.substring(last, m.range.first))
        val g = m.groupValues
        when {
            g[1].isNotEmpty() -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, fontSize = 0.92.em, background = code)) { append(g[1]) }
            g[2].isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { plain(g[2]) }
            g[3].isNotEmpty() -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { plain(g[3]) }
            else -> withStyle(SpanStyle(color = link)) { plain(g[4]) }
        }
        last = m.range.last + 1
    }
    plain(s.substring(last))
}

/** An AI answer: headings, lists, bold, code and icons. Emoji never show as stickers. */
@Composable
fun RichText(text: String, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val inline = ICONS.mapIndexed { i, (_, icon) ->
        val tint = when (i) { 0 -> scheme.tertiary; 1 -> scheme.error; 2 -> Color(0xFFE08A00); else -> scheme.primary }
        "i$i" to InlineTextContent(Placeholder(1.2.em, 1.2.em, PlaceholderVerticalAlign.TextCenter)) { Icon(icon, null, Modifier.fillMaxSize(), tint = tint) }
    }.toMap()
    val code = scheme.onSurface.copy(alpha = 0.1f)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        var block: StringBuilder? = null
        val parts = mutableListOf<Pair<Boolean, String>>()
        text.trim().lines().forEach { l ->
            val b = block
            if (l.trimStart().startsWith("```")) { if (b == null) block = StringBuilder() else { parts.add(true to b.toString().trimEnd()); block = null } }
            else if (b != null) b.appendLine(l) else parts.add(false to l)
        }
        block?.let { parts.add(true to it.toString().trimEnd()) }
        parts.forEach { (isCode, l) ->
            if (isCode) {
                Text(l, Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(code).horizontalScroll(rememberScrollState()).padding(12.dp), fontFamily = FontFamily.Monospace, fontSize = 13.sp, softWrap = false)
            } else if (l.isNotBlank()) {
                val head = Regex("^#{1,4}\\s+(.*)").find(l)
                val item = Regex("^(\\s*)([-*•]|\\d+[.)])\\s+(.*)").find(l)
                when {
                    head != null -> Text(line(head.groupValues[1], code, scheme.primary), inlineContent = inline, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    item != null -> Row(Modifier.padding(start = (item.groupValues[1].length * 6).dp), verticalAlignment = Alignment.Top) {
                        Text(if (item.groupValues[2][0].isDigit()) item.groupValues[2] else "•", color = scheme.primary, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(8.dp))
                        Text(line(item.groupValues[3], code, scheme.primary), inlineContent = inline)
                    }
                    else -> Text(line(l, code, scheme.primary), inlineContent = inline)
                }
            }
        }
    }
}
