package com.filelink.app

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Plan rank: 0 Free, 1 Pro, 2 Extended (same order as the website's plan matrix). */
fun planName(rank: Int) = if (rank >= 2) "Extended" else if (rank == 1) "Pro" else "Free"

/** Set to true from anywhere to open the Plans page (the room screen listens). */
object Upgrade { var request by mutableStateOf(false) }

/** What each locked section gives you, shown on the upgrade screen. */
fun sectionFeatures(title: String): List<String> = when (title) {
    "Screen & mouse" -> listOf("See the PC screen live on your phone", "Move the mouse, click, double-click, scroll", "Highlight with a blue box, draw on the screen", "Full-screen mode with keyboard and admin terminal")
    "Keyboard" -> listOf("Type into any open app on the PC", "Press shortcuts like Ctrl+C, Ctrl+V, Enter, Esc", "Pick which app receives the text")
    "Power" -> listOf("Lock, sleep, log out, restart and shut down", "Shut down or restart starts in 5 seconds with Cancel", "Run it on two or more PCs at once", "Schedule a time (Extended) with a countdown banner")
    "Message" -> listOf("Pop up an alert on the PC (info, warning, error)", "Ask a Yes / No question and get the answer", "Run a command on the PC when the answer is Yes", "Send to several PCs together")
    "Audio" -> listOf("Listen to the PC's microphone", "Speak through the PC's speakers", "Record short clips from the PC")
    "Open file / link" -> listOf("Open a web address in the PC's browser", "Upload a file from your phone and open it on the PC", "Open a file, folder or program by its path", "Works on several PCs at once")
    "Display" -> listOf("Capture the PC screen as a picture", "Take a picture with the PC's camera", "Choose which display to capture")
    "Agent" -> listOf("Update FileLink on the PC", "Restart or stop the agent remotely", "Remove FileLink from a PC")
    "Audit" -> listOf("See every remote action: who did what and when", "Check what happened on each PC")
    else -> listOf("Everything in $title")
}

/** Shown instead of a feature the current plan does not include: what it gives you, and an Upgrade button. */
@Composable
fun LockedPlan(what: String, minRank: Int) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Spacer(Modifier.height(12.dp))
        Surface(shape = androidx.compose.foundation.shape.CircleShape, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(64.dp)) {
            Box(contentAlignment = Alignment.Center) { Icon(Icons.Filled.Lock, null, tint = MaterialTheme.colorScheme.primary) }
        }
        Text("$what is part of ${planName(minRank)}", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("What you get", fontWeight = FontWeight.Medium)
                sectionFeatures(what).forEach { f ->
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp).padding(top = 2.dp))
                        Spacer(Modifier.width(10.dp)); Text(f, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        UpgradeButton("Upgrade to ${planName(minRank)}")
        Text("Your plan doesn't include it yet${if (minRank == 1) ". Pro and Extended both do" else ""}.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

@Composable
fun UpgradeButton(label: String = "Upgrade") {
    Button(onClick = { Upgrade.request = true }, modifier = Modifier.fillMaxWidth().height(52.dp), shape = androidx.compose.foundation.shape.RoundedCornerShape(26.dp)) {
        Icon(Icons.Filled.WorkspacePremium, null); Spacer(Modifier.width(8.dp)); Text(label)
    }
}
