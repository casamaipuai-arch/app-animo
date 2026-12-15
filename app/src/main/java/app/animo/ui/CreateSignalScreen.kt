package app.animo.ui

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.animo.collect.Reminders
import app.animo.data.CustomSignal
import app.animo.data.CustomSignals
import app.animo.data.Db
import app.animo.data.Item
import app.animo.data.Prefs
import app.animo.data.Time
import app.animo.logic.Aggregator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class AppRow(val pkg: String, val label: String)

private fun launchableApps(ctx: Context): List<AppRow> {
    val pm = ctx.packageManager
    val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(i, 0)
        .map { AppRow(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
        .filter { it.pkg != ctx.packageName }
        .distinctBy { it.pkg }
        .sortedBy { it.label.lowercase() }
}

/** Crear señal: nombre → qué medir → de qué app o lugar. */
@Composable
fun CreateSignalScreen(modifier: Modifier, onDone: () -> Unit) {
    BackHandler(onBack = onDone)
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var type by remember { mutableStateOf<String?>(null) }
    var target by remember { mutableStateOf<Pair<String, String>?>(null) }
    var word by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    val apps by produceState(initialValue = emptyList<AppRow>()) {
        value = withContext(Dispatchers.IO) { launchableApps(ctx) }
    }
    val places = remember { Prefs.places(ctx).filter { it.coords() != null } }
    val needsApp = type in setOf(CustomSignal.AUDIO, CustomSignal.APP_TIME, CustomSignal.APP_OPENS, CustomSignal.NOTIFS)
    val ready = name.isNotBlank() && type != null && (type == CustomSignal.COUNTER || target != null)

    LazyColumn(modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            TextButton(onClick = onDone) { Text("← Volver") }
            Text("Crear señal", style = MaterialTheme.typography.headlineSmall)
            OutlinedTextField(
                value = name, onValueChange = { name = it }, singleLine = true,
                label = { Text("Nombre (ej. escuchar música)") },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            Text("Qué medir", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
            CustomSignal.TYPES.forEach { (t, label) ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable { type = t; target = null },
                ) {
                    RadioButton(selected = type == t, onClick = { type = t; target = null })
                    Text(label, style = MaterialTheme.typography.bodyMedium)
                }
            }
            when (type) {
                CustomSignal.AUDIO -> Hint("Cuenta los minutos que la app está reproduciendo, aunque la pantalla esté apagada. Necesita el acceso a notificaciones. Arranca a contar desde hoy.")
                CustomSignal.APP_TIME, CustomSignal.APP_OPENS -> Hint("Necesita el acceso a uso de apps. Se rellenan los últimos 7 días.")
                CustomSignal.NOTIFS -> Hint("Necesita el acceso a notificaciones. Arranca a contar desde hoy. Solo se guarda la cantidad, nunca el texto.")
                CustomSignal.PLACE -> Hint("Radio de 200 m. Se rellenan los últimos 14 días. Los lugares se marcan en Ajustes → Lugares.")
                CustomSignal.COUNTER -> Hint("Aparece como botón en la notificación de Hábitos: cada toque suma 1.")
                else -> {}
            }
            if (type == CustomSignal.NOTIFS) OutlinedTextField(
                value = word, onValueChange = { word = it }, singleLine = true,
                label = { Text("Solo las que digan... (opcional)") },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            if (needsApp) {
                Text("App", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
                OutlinedTextField(
                    value = search, onValueChange = { search = it }, singleLine = true,
                    label = { Text("Buscar (ej. Spotify)") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (type == CustomSignal.PLACE) {
                Text("Lugar", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
                if (places.isEmpty()) Hint("Todavía no marcaste ningún lugar. Andá a Ajustes → Lugares.")
            }
        }
        if (needsApp) {
            val shown = apps.filter { search.isBlank() || it.label.contains(search, true) || it.pkg.contains(search, true) }
            val sel = target
            if (sel != null && shown.none { it.pkg == sel.first }) item { Choice(true, sel.second) {} }
            items(shown.take(60), key = { it.pkg }) { a ->
                Choice(target?.first == a.pkg, a.label) { target = a.pkg to a.label }
            }
        }
        if (type == CustomSignal.PLACE) items(places, key = { it.id }) { p ->
            Choice(target?.first == p.id, p.name) { target = p.id to p.name }
        }
        item {
            Button(
                enabled = ready && !saving,
                modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                onClick = {
                    saving = true
                    scope.launch(Dispatchers.IO) {
                        val t = type!!
                        val today = Time.today().toString()
                        var tgt = target
                        if (t == CustomSignal.COUNTER) {
                            val id = Db.dao(ctx).insertItem(Item(name = name.trim(), kind = Item.HAB, maxPerDay = 5, createdDay = today))
                            tgt = id.toString() to name.trim()
                            Reminders.ensure(ctx)
                        }
                        CustomSignals.add(
                            ctx,
                            CustomSignal(
                                id = System.currentTimeMillis().toString(36),
                                name = name.trim(), type = t, target = tgt!!.first, targetLabel = tgt.second,
                                word = word.trim().takeIf { t == CustomSignal.NOTIFS && it.isNotEmpty() },
                                since = today,
                            ),
                        )
                        Aggregator.computeRecent(ctx, days = 14)
                        withContext(Dispatchers.Main) { onDone() }
                    }
                },
            ) { Text(if (saving) "Guardando…" else "Crear") }
        }
    }
}

@Composable
private fun Hint(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))

@Composable
private fun Choice(selected: Boolean, label: String, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Text(label)
    }
}
