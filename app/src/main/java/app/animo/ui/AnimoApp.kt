package app.animo.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

@Composable
fun AnimoApp(tab: MutableIntState) {
    val colors = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
    MaterialTheme(colorScheme = colors) {
        var chartKey by remember { mutableStateOf<String?>(null) }
        var creating by remember { mutableStateOf(false) }
        Scaffold(
            bottomBar = {
                NavigationBar {
                    val items = listOf(
                        Triple("Señales", Icons.Default.Home, 0),
                        Triple("Registro", Icons.Default.Edit, 1),
                        Triple("Ajustes", Icons.Default.Settings, 2),
                    )
                    items.forEach { (label, icon, i) ->
                        NavigationBarItem(
                            selected = tab.intValue == i,
                            onClick = { tab.intValue = i; chartKey = null; creating = false },
                            icon = { Icon(icon, contentDescription = label) },
                            label = { Text(label) },
                        )
                    }
                }
            }
        ) { pad ->
            val m = Modifier.padding(pad)
            val key = chartKey
            when {
                creating -> CreateSignalScreen(m) { creating = false }
                key != null -> ChartScreen(key, m) { chartKey = null }
                tab.intValue == 0 -> SignalsScreen(m, onOpen = { chartKey = it }, onCreate = { creating = true })
                tab.intValue == 1 -> LogScreen(m)
                else -> SettingsScreen(m)
            }
        }
    }
}
