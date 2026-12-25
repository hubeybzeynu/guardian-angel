package com.filelink.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Two signs of our own, the same as on the website (src/components/link/ownIcons.tsx). */
object OwnIcons {
    private fun of(name: String, vararg paths: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        paths.forEach { addPath(addPathNodes(it), PathFillType.EvenOdd, fill = SolidColor(Color.Black)) }
    }.build()

    /** Ask AI: a speech bubble with a spark in it. */
    val Ai by lazy { of("Ai", "M7 2.5h10a4.5 4.5 0 0 1 4.5 4.5v6.5a4.5 4.5 0 0 1-4.5 4.5h-3.6L8.9 21.6A.85.85 0 0 1 7.5 21v-3H7a4.5 4.5 0 0 1-4.5-4.5V7A4.5 4.5 0 0 1 7 2.5zM12 5.1l1.45 3.7 3.7 1.45-3.7 1.45L12 15.4l-1.45-3.7-3.7-1.45 3.7-1.45z") }
    /** Connectors: a plug. */
    val Plug by lazy { of("Plug", "M8.25 1.75a1.4 1.4 0 0 1 1.4 1.4V6.5h-2.8V3.15a1.4 1.4 0 0 1 1.4-1.4z", "M15.75 1.75a1.4 1.4 0 0 1 1.4 1.4V6.5h-2.8V3.15a1.4 1.4 0 0 1 1.4-1.4z", "M4.75 7.75h14.5a1.25 1.25 0 0 1 1.25 1.25v1.75a8.5 8.5 0 0 1-7 8.36v1.74a1.5 1.5 0 0 1-3 0v-1.74a8.5 8.5 0 0 1-7-8.36V9a1.25 1.25 0 0 1 1.25-1.25z") }
    /** AI providers: a key with a spark. */
    val AiKey by lazy { of("AiKey", "M8.5 9.5a6 6 0 1 1-6 6 6 6 0 0 1 6-6zM8.5 13.2a2.3 2.3 0 1 0 2.3 2.3 2.3 2.3 0 0 0-2.3-2.3z", "M12 11.1l5.6-5.6 1.9 1.9-1.4 1.4 1.7 1.7-2 2-1.7-1.7-2.2 2.2z", "M6 1.8l.95 2.45 2.45.95-2.45.95L6 8.6l-.95-2.45L2.6 5.2l2.45-.95z") }
}

/** A sign on its own small blue ground, as in the Control page. */
@Composable
fun IconSpot(icon: ImageVector, size: Dp = 38.dp, ground: Color = MaterialTheme.colorScheme.primaryContainer, tint: Color = MaterialTheme.colorScheme.primary) {
    Box(Modifier.size(size).background(ground, RoundedCornerShape(size * 0.28f)), contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(size * 0.56f), tint = tint) }
}
