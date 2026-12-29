package de.kilian.applimit.ui.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.kilian.applimit.data.config.ConfigurationSnapshot
import de.kilian.applimit.data.config.LimitTarget
import de.kilian.applimit.data.usage.FrictionEventEntity
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun FrictionEventCard(
    event: FrictionEventEntity,
    configuration: ConfigurationSnapshot,
    knownAppLabels: Map<String, String>,
) {
    val appLabel = knownAppLabels[event.triggeringPackageName] ?: event.triggeringPackageName
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(18.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(appLabel, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(formatTimestamp(event.timestampEpochMillis), style = MaterialTheme.typography.labelMedium)
            }
            Text(
                "${event.ruleType.ruleLabel()} · ${event.targetLabel(configuration)}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                event.extensionLabel(),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

private fun FrictionEventEntity.targetLabel(configuration: ConfigurationSnapshot): String {
    if (targetType == FrictionEventEntity.MULTIPLE) return "mehrere Limits"
    return LimitTarget.fromStorage(targetType, targetId)?.let(configuration::labelOf)
        ?: if (targetType == "GROUP") "Gelöschte Gruppe" else targetId
}

private fun FrictionEventEntity.extensionLabel(): String = listOfNotNull(
    "+$grantedMinutes Min".takeIf { grantedMinutes > 0 },
    "+$grantedOpenings Öffn.".takeIf { grantedOpenings > 0 },
).joinToString(" · ")

private fun String.ruleLabel(): String = when (this) {
    "OPENINGS" -> "Öffnungslimit"
    "MINUTES" -> "Minutenlimit"
    else -> "Mehrere Regeltypen"
}

private fun formatTimestamp(epochMillis: Long): String = Instant.ofEpochMilli(epochMillis)
    .atZone(ZoneId.systemDefault())
    .format(DateTimeFormatter.ofPattern("dd.MM.yy · HH:mm", Locale.GERMANY))
