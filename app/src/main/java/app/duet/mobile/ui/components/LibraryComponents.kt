package app.duet.mobile.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import app.duet.mobile.core.Source
import app.duet.mobile.ui.theme.gold
import app.duet.mobile.ui.theme.rounded
import app.duet.mobile.ui.theme.tint

@Composable internal fun BadgeIcon(s: Source, enabled: Boolean = true, label: String? = null) {
    val alpha = if (enabled) 1f else 0.35f
    Box(
        Modifier
            .size(43.dp)
            .background(s.tint.copy(alpha = if (enabled) .14f else .07f), RoundedCornerShape(14.dp))
            .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier),
        contentAlignment = Alignment.Center
    ) {
        Text(if (s == Source.VK) "VK" else "Я", color = s.tint.copy(alpha = alpha), fontWeight = FontWeight.Bold, fontSize = 16.sp)
    }
}

@Composable internal fun SyncWarning(message: String, retry: () -> Unit, accept: (() -> Unit)? = null) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp)
            .background(gold.copy(alpha = .09f), rounded)
            .padding(start = 12.dp, top = 8.dp, end = 6.dp, bottom = 4.dp)
    ) {
        Text(message, fontSize = 13.sp, lineHeight = 17.sp, color = gold)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            if (accept != null) TextButton(onClick = accept) { Text("Принять") }
            TextButton(onClick = retry) { Text("Повторить") }
        }
    }
}
