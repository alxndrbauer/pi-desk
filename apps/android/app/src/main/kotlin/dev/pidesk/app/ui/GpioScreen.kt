package dev.pidesk.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pidesk.app.R
import dev.pidesk.app.model.GpioPin
import dev.pidesk.app.model.GpioPinAction
import dev.pidesk.app.ui.components.PiCard
import dev.pidesk.app.ui.components.PillBadge
import dev.pidesk.app.ui.components.StatusDot
import dev.pidesk.app.ui.theme.PiBlue
import dev.pidesk.app.ui.theme.PiGreen
import dev.pidesk.app.ui.theme.PiOrange
import dev.pidesk.app.ui.theme.PiPurple
import dev.pidesk.app.ui.theme.PiRed

@Composable
fun GpioScreen(
    pins: List<GpioPin>,
    onRefresh: () -> Unit,
    onAction: (bcmGpio: Int, action: GpioPinAction) -> Unit
) {
    var selectedPhysPin by remember { mutableStateOf<Int?>(null) }
    val selectedPin = pins.firstOrNull { it.physicalPin == selectedPhysPin }

    Column(
        modifier = Modifier.fillMaxSize().padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.gpio_title),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )
            IconButton(onClick = onRefresh) {
                Icon(Icons.Default.Refresh, contentDescription = "Refresh")
            }
        }

        selectedPin?.let { pin ->
            PiCard(isHighlighted = true, contentPadding = 12.dp, modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Pin ${pin.physicalPin} · ${pin.name}",
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleSmall
                    )
                    pin.bcmGpio?.let { PillBadge(text = "BCM $it", color = PiBlue) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillBadge(text = "Mode: ${pin.mode}", color = PiPurple)
                    pin.level?.let { lvl ->
                        PillBadge(text = if (lvl) "HIGH (1)" else "LOW (0)", color = if (lvl) PiGreen else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    pin.pull?.let { PillBadge(text = "Pull: $it", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                if (pin.bcmGpio != null && pin.controllable) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onAction(pin.bcmGpio, GpioPinAction.SET_HIGH) }) { Text("HIGH") }
                        OutlinedButton(onClick = { onAction(pin.bcmGpio, GpioPinAction.SET_LOW) }) { Text("LOW") }
                        OutlinedButton(onClick = { onAction(pin.bcmGpio, GpioPinAction.SET_INPUT) }) { Text("IN") }
                        OutlinedButton(onClick = { onAction(pin.bcmGpio, GpioPinAction.SET_OUTPUT) }) { Text("OUT") }
                    }
                }
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(20) { row ->
                val left = pins.firstOrNull { it.physicalPin == row * 2 + 1 }
                val right = pins.firstOrNull { it.physicalPin == row * 2 + 2 }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (left != null) {
                        GpioPinTile(
                            pin = left,
                            isSelected = selectedPhysPin == left.physicalPin,
                            onClick = { selectedPhysPin = left.physicalPin },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (right != null) {
                        GpioPinTile(
                            pin = right,
                            isSelected = selectedPhysPin == right.physicalPin,
                            onClick = { selectedPhysPin = right.physicalPin },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GpioPinTile(
    pin: GpioPin,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val dotColor = when {
        pin.mode == "PWR" && pin.name.contains("5V") -> PiRed
        pin.mode == "PWR" -> PiOrange
        pin.mode == "GND" -> Color.Gray
        pin.level == true -> PiGreen
        pin.mode == "ALT" -> PiPurple
        else -> PiBlue
    }
    Surface(
        modifier = modifier.clickable(onClick = onClick),
        shape = MaterialTheme.shapes.small,
        color = if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            StatusDot(color = dotColor, size = 9.dp)
            Text(
                text = "${pin.physicalPin}",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
            )
            Text(
                text = pin.name,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = pin.mode,
                style = MaterialTheme.typography.labelSmall,
                color = dotColor
            )
        }
    }
}
