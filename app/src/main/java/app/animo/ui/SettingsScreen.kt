package app.animo.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.animo.collect.LocationTracking
import app.animo.collect.Reminders
import app.animo.collect.TrackerService
import app.animo.data.Db
import app.animo.data.Item
import app.animo.data.Prefs
import app.animo.data.Time
import app.animo.logic.Aggregator
import app.animo.logic.METRICS
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

private fun granted(ctx: Context, p: String) =
    ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

@Composable
fun SettingsScreen(modifier: Modifier) {
    val ctx = LocalContext.current
    val dao = remember { Db.dao(ctx) }
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    var msg by remember { mutableStateOf("") }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }

    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        tick++
        TrackerService.start(ctx)
        LocationTracking.start(ctx)
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) scope.launch(Dispatchers.IO) {
            val csv = buildCsv(ctx)
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(csv.toByteArray()) }
            withContext(Dispatchers.Main) { msg = "Exportado." }
        }
    }

    Column(modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())) {
        Text("Ajustes", style = MaterialTheme.typography.headlineSmall)

        // ---------- Permisos ----------
        Section("Permisos")
        val refresh = tick // se relee al volver de Ajustes del sistema
        if (refresh < 0) return@Column
        if (Build.VERSION.SDK_INT >= 33) PermRow("Notificaciones", granted(ctx, Manifest.permission.POST_NOTIFICATIONS)) {
            perm.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        PermRow("Actividad física (pasos)", granted(ctx, Manifest.permission.ACTIVITY_RECOGNITION)) {
            perm.launch(Manifest.permission.ACTIVITY_RECOGNITION)
        }
        PermRow("Ubicación precisa", granted(ctx, Manifest.permission.ACCESS_FINE_LOCATION)) {
            perm.launch(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        PermRow("Ubicación todo el tiempo", granted(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION)) {
            if (granted(ctx, Manifest.permission.ACCESS_FINE_LOCATION)) perm.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            else msg = "Primero activá la ubicación precisa."
        }
        PermRow("Acceso a uso de apps", Aggregator.hasUsageAccess(ctx)) {
            ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }
        PermRow(
            "Acceso a notificaciones (WhatsApp, MercadoPago)",
            NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName),
        ) {
            ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        PermRow(
            "Batería sin restricciones",
            ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName),
        ) {
            @SuppressLint("BatteryLife")
            val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))
            ctx.startActivity(i)
        }
        Text(
            "Si Android dice que se negó el acceso o que es un ajuste restringido: abrí la info de la app, tocá ⋮ arriba a la derecha → Permitir configuración restringida, y volvé a activar.",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 4.dp),
        )
        TextButton(onClick = {
            ctx.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
            )
        }) { Text("Abrir info de la app") }

        // ---------- Ítems ----------
        Section("Diarias, suplementos y sustancias")
        val items by remember { dao.itemsFlow() }.collectAsState(initial = emptyList())
        items.forEach { item ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text("${item.glyph}  ${item.name}")
                    val kind = when (item.kind) { Item.MED -> "diaria"; Item.SUPP -> "suplemento"; else -> "sustancia" }
                    Text(
                        if (item.kind == Item.SUB) kind else "$kind · máx ${item.maxPerDay}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (item.kind != Item.SUB) {
                    TextButton(onClick = {
                        scope.launch(Dispatchers.IO) {
                            dao.updateItem(item.copy(maxPerDay = (item.maxPerDay - 1).coerceAtLeast(1))); Reminders.ensure(ctx)
                        }
                    }) { Text("−") }
                    TextButton(onClick = {
                        scope.launch(Dispatchers.IO) {
                            dao.updateItem(item.copy(maxPerDay = item.maxPerDay + 1)); Reminders.ensure(ctx)
                        }
                    }) { Text("+") }
                }
                Switch(checked = item.active, onCheckedChange = { on ->
                    scope.launch(Dispatchers.IO) { dao.updateItem(item.copy(active = on)); Reminders.ensure(ctx) }
                })
            }
        }
        var name by remember { mutableStateOf("") }
        OutlinedTextField(
            value = name, onValueChange = { name = it },
            label = { Text("Nombre (ej. omega 3, marihuana, bebida)") },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
        Row {
            listOf(Item.MED to "+ Diaria", Item.SUPP to "+ Suplemento", Item.SUB to "+ Sustancia").forEach { (kind, label) ->
                OutlinedButton(
                    modifier = Modifier.padding(end = 6.dp, top = 8.dp),
                    onClick = {
                        val n = name.trim()
                        if (n.isNotEmpty()) scope.launch(Dispatchers.IO) {
                            dao.insertItem(Item(name = n, kind = kind, maxPerDay = 3, createdDay = Time.today().toString()))
                            Reminders.ensure(ctx)
                            withContext(Dispatchers.Main) { name = "" }
                        }
                    },
                ) { Text(label) }
            }
        }

        // ---------- Recordatorio ----------
        Section("Hora del aviso de sustancias")
        var hour by remember { mutableIntStateOf(Prefs.reminderHour(ctx)) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { hour = (hour + 23) % 24; Prefs.setReminderHour(ctx, hour) }) { Text("−") }
            Text("%02d:00".format(hour), modifier = Modifier.padding(horizontal = 16.dp))
            OutlinedButton(onClick = { hour = (hour + 1) % 24; Prefs.setReminderHour(ctx, hour) }) { Text("+") }
        }

        // ---------- Casa ----------
        Section("Casa")
        val home = remember(tick) { Prefs.home(ctx) }
        Text(
            if (home == null) "Sin marcar: se estima sola con dónde estás de madrugada."
            else "Marcada. Se usa para \"horas fuera de casa\" y \"fuera de casa de noche\".",
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedButton(onClick = { markHome(ctx) { msg = it; tick++ } }) { Text("Estoy en casa: marcar esta ubicación") }

        // ---------- Datos ----------
        Section("Datos")
        Row {
            OutlinedButton(modifier = Modifier.padding(end = 8.dp), onClick = {
                export.launch("animo-${Time.today()}.csv")
            }) { Text("Exportar CSV") }
            OutlinedButton(onClick = {
                scope.launch(Dispatchers.IO) {
                    Aggregator.computeRecent(ctx, days = 7)
                    withContext(Dispatchers.Main) { msg = "Recalculado." }
                }
            }) { Text("Recalcular") }
        }
        Text(
            "Todo queda cifrado en el teléfono. La app no tiene permiso de internet.",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 8.dp),
        )
        if (msg.isNotEmpty()) Text(msg, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun Section(title: String) {
    HorizontalDivider(Modifier.padding(top = 20.dp, bottom = 8.dp))
    Text(title, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun PermRow(label: String, ok: Boolean, onGrant: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text((if (ok) "✓ " else "✗ ") + label, modifier = Modifier.weight(1f))
        if (!ok) TextButton(onClick = onGrant) { Text("Activar") }
    }
}

@SuppressLint("MissingPermission")
private fun markHome(ctx: Context, done: (String) -> Unit) {
    if (!granted(ctx, Manifest.permission.ACCESS_FINE_LOCATION)) { done("Primero activá la ubicación precisa."); return }
    LocationServices.getFusedLocationProviderClient(ctx)
        .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
        .addOnSuccessListener { loc ->
            if (loc == null) done("No pude obtener la ubicación. Probá de nuevo.")
            else { Prefs.setHome(ctx, loc.latitude, loc.longitude); done("Casa marcada.") }
        }
        .addOnFailureListener { done("No pude obtener la ubicación.") }
}

private suspend fun buildCsv(ctx: Context): String {
    val dao = Db.dao(ctx)
    val rows = dao.allDaily()
    val items = dao.allItems()
    val logs = dao.allLogs().groupBy { it.day }
    val sb = StringBuilder()
    sb.append("dia,").append(METRICS.joinToString(",") { it.key })
    items.forEach { sb.append(",\"").append(it.name.replace("\"", "'")).append('"') }
    sb.append('\n')
    rows.forEach { r ->
        val j = JSONObject(r.values)
        sb.append(r.day)
        METRICS.forEach { m -> sb.append(',').append(if (j.has(m.key)) j.optDouble(m.key).toString() else "") }
        val dayLogs = logs[r.day].orEmpty().associateBy { it.itemId }
        items.forEach { sb.append(',').append(dayLogs[it.id]?.amount?.toString() ?: "") }
        sb.append('\n')
    }
    return sb.toString()
}
