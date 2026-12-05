package com.filelink.app

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Plan rank: 0 Free, 1 Pro, 2 Extended (same order as the website's plan matrix). */
fun planName(rank: Int) = if (rank >= 2) "Extended" else if (rank == 1) "Pro" else "Free"

/** Shown instead of a feature the current plan does not include. */
@Composable
fun LockedPlan(what: String, minRank: Int) {
    Box(Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Surface(shape = androidx.compose.foundation.shape.CircleShape, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(64.dp)) {
                Box(contentAlignment = Alignment.Center) { Icon(Icons.Filled.Lock, null, tint = MaterialTheme.colorScheme.primary) }
            }
            Text("$what is part of ${planName(minRank)}", fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            Text(
                "Your plan doesn't include it. Open Settings → Plans to upgrade to ${planName(minRank)}${if (minRank == 1) " or Extended" else ""}.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
            )
        }
    }
}
