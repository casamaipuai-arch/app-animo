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
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.produceState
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
import app.animo.data.Place
import app.animo.data.Prefs
import app.animo.data.Time
import app.animo.logic.Aggregator
import app.animo.data.allMetrics
import app.animo.collect.SoundCheck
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
        TrackerService.start(ctx, fromUi = true)
        LocationTracking.start(ctx)
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) scope.launch(Dispatchers.IO) {
            val csv = buildCsv(ctx)
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(csv.toByteArray()) }
            withContext(Dispatchers.Main) { msg = "Exportado." }
        }
    }

    val exportSounds = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) scope.launch(Dispatchers.IO) {
            val sb = StringBuilder("fecha_hora,voz,musica,tv,silencio,db,lo_que_respondiste,clasificador\n")
            dao.allSounds().forEach { x ->
                val t = java.time.Instant.ofEpochMilli(x.ts).atZone(Time.zone).toLocalDateTime()
                sb.append("$t,${x.speech},${x.music},${x.tv},${x.silence},${"%.1f".format(java.util.Locale.US, x.db)},${x.tag ?: ""},\"${x.top.orEmpty().replace("\"", "'")}\"\n")
            }
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(sb.toString().toByteArray()) }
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
            "Acceso a notificaciones (WhatsApp, MercadoPago, audio)",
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
        Section("Diarias, estimulantes, sustancias y hábitos")
        val items by remember { dao.itemsFlow() }.collectAsState(initial = emptyList())
        items.forEach { item ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text("${item.glyph}  ${item.name}")
                    Text(
                        "${Item.groupName(item.kind).lowercase()} · máx ${item.maxPerDay}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                run {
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
            label = { Text("Nombre (ej. omega 3, mate, gimnasio)") },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
        listOf(
            listOf(Item.MED to "+ Diaria", Item.SUPP to "+ Estimulante"),
            listOf(Item.SUB to "+ Sustancia", Item.HAB to "+ Hábito"),
        ).forEach { pair -> Row {
            pair.forEach { (kind, label) ->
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
        } }

        // ---------- Lugares ----------
        Section("Lugares")
        Text(
            "Parate en el lugar y tocá \"Estoy acá\". Casa se usa para \"horas fuera de casa\" y Trabajo para \"horas en el trabajo\" (radio de 200 m).",
            style = MaterialTheme.typography.bodySmall,
        )
        val places = remember(tick) { Prefs.places(ctx) }
        var marking by remember { mutableStateOf<String?>(null) }
        var placeMsg by remember { mutableStateOf<Pair<String, String>?>(null) }
        var adding by remember { mutableStateOf(false) }
        places.forEach { pl ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text((if (pl.coords() != null) "✓ " else "○ ") + pl.name)
                    Text(
                        when {
                            marking == pl.id -> "Buscando ubicación…"
                            placeMsg?.first == pl.id -> placeMsg!!.second
                            pl.coords() != null -> "Marcada" + (pl.markedAt?.let { " el " + whenStr(it) } ?: "")
                            pl.id == Place.HOME -> "Sin marcar: mientras tanto se estima con dónde estás de madrugada."
                            else -> "Sin marcar."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (pl.coords() != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(enabled = marking == null, onClick = {
                    marking = pl.id
                    markPlace(ctx, pl.id) { r -> marking = null; placeMsg = pl.id to r; tick++ }
                }) { Text(if (pl.coords() != null) "Volver a marcar" else "Estoy acá") }
                if (pl.id != Place.HOME && pl.id != Place.WORK) TextButton(onClick = {
                    Prefs.removePlace(ctx, pl.id); tick++
                }) { Text("Quitar") }
            }
        }
        OutlinedButton(modifier = Modifier.padding(top = 8.dp), onClick = { adding = true }) { Text("+ Añadir otro") }
        if (adding) {
            var newName by remember { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { adding = false },
                title = { Text("Nuevo lugar") },
                text = {
                    OutlinedTextField(
                        value = newName, onValueChange = { newName = it }, singleLine = true,
                        label = { Text("Nombre (ej. gimnasio, casa de mamá)") },
                    )
                },
                confirmButton = {
                    TextButton(enabled = newName.isNotBlank(), onClick = {
                        Prefs.addPlace(ctx, newName.trim()); adding = false; tick++
                    }) { Text("Agregar") }
                },
                dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancelar") } },
            )
        }

        // ---------- Escucha ----------
        Section("Escucha de sonido (tiempo muerto solo)")
        Text(
            "Cada 15 min, solo si estás en casa, quieto y entre las 10 y las 23, escucha 30 s. " +
                "Un clasificador que corre en el teléfono dice si hubo voces, música, TV o silencio; el audio se descarta al instante. " +
                "Mientras escucha, Android muestra el punto verde del micrófono.",
            style = MaterialTheme.typography.bodySmall,
        )
        val soundOn = remember(tick) { Prefs.soundOn(ctx) }
        val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            if (ok) { Prefs.setSoundOn(ctx, true); TrackerService.start(ctx, fromUi = true) }
            else msg = "Sin permiso de micrófono no puede escuchar."
            tick++
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text("Activada", modifier = Modifier.weight(1f))
            Switch(checked = soundOn && SoundCheck.micGranted(ctx), onCheckedChange = { on ->
                if (on && !SoundCheck.micGranted(ctx)) mic.launch(Manifest.permission.RECORD_AUDIO)
                else { Prefs.setSoundOn(ctx, on); TrackerService.start(ctx, fromUi = true); tick++ }
            })
        }
        val why by produceState(initialValue = "", tick) { value = withContext(Dispatchers.IO) { SoundCheck.conditions(ctx).reason } }
        val todayChecks by produceState(initialValue = 0, tick) {
            value = withContext(Dispatchers.IO) {
                dao.sounds(Time.start(Time.today()), Time.start(Time.today().plusDays(1))).size
            }
        }
        if (soundOn) Text(
            "Ahora: $why. Escuchas de hoy: $todayChecks.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
        )

        Text("Wifi de casa", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp))
        Text(
            "Conectado a uno de estos = estás en casa, aunque el GPS no sea preciso adentro.",
            style = MaterialTheme.typography.bodySmall,
        )
        val wifis = remember(tick) { Prefs.homeWifis(ctx) }
        wifis.sorted().forEach { w ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("📶  $w", modifier = Modifier.weight(1f))
                TextButton(onClick = { Prefs.setHomeWifis(ctx, wifis - w); tick++ }) { Text("Quitar") }
            }
        }
        val current = remember(tick) { SoundCheck.currentWifi(ctx) }
        when {
            current == null -> Text(
                "No veo a qué wifi estás conectado (hace falta estar conectado, con la ubicación precisa activada).",
                style = MaterialTheme.typography.bodySmall,
            )
            current in wifis -> Text("Conectado a $current (ya está en la lista).", style = MaterialTheme.typography.bodySmall)
            else -> OutlinedButton(onClick = { Prefs.setHomeWifis(ctx, wifis + current); tick++ }) {
                Text("+ Agregar \"$current\"")
            }
        }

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
        OutlinedButton(modifier = Modifier.padding(top = 8.dp), onClick = {
            exportSounds.launch("animo-escuchas-${Time.today()}.csv")
        }) { Text("Exportar escuchas (CSV)") }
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

private fun whenStr(ms: Long): String =
    java.time.Instant.ofEpochMilli(ms).atZone(Time.zone)
        .format(java.time.format.DateTimeFormatter.ofPattern("d/M 'a las' HH:mm"))

@SuppressLint("MissingPermission")
private fun markPlace(ctx: Context, id: String, done: (String) -> Unit) {
    if (!granted(ctx, Manifest.permission.ACCESS_FINE_LOCATION)) { done("Primero activá la ubicación precisa (arriba, en Permisos)."); return }
    val client = LocationServices.getFusedLocationProviderClient(ctx)
    fun save(lat: Double, lon: Double, acc: Float) {
        Prefs.setPlace(ctx, id, lat, lon)
        done("Marcada recién (precisión ±${acc.toInt()} m).")
    }
    client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
        .addOnSuccessListener { loc ->
            if (loc != null) save(loc.latitude, loc.longitude, loc.accuracy)
            else client.lastLocation.addOnSuccessListener { last ->
                if (last != null) save(last.latitude, last.longitude, last.accuracy)
                else done("No pude obtener la ubicación. ¿Está prendido el GPS?")
            }.addOnFailureListener { done("No pude obtener la ubicación.") }
        }
        .addOnFailureListener { done("No pude obtener la ubicación.") }
}

private suspend fun buildCsv(ctx: Context): String {
    val dao = Db.dao(ctx)
    val rows = dao.allDaily()
    val items = dao.allItems()
    val logs = dao.allLogs().groupBy { it.day }
    val sb = StringBuilder()
    val metrics = allMetrics(ctx)
    sb.append("dia,").append(metrics.joinToString(",") { it.key })
    items.forEach { sb.append(",\"").append(it.name.replace("\"", "'")).append('"') }
    sb.append('\n')
    rows.forEach { r ->
        val j = JSONObject(r.values)
        sb.append(r.day)
        metrics.forEach { m -> sb.append(',').append(if (j.has(m.key)) j.optDouble(m.key).toString() else "") }
        val dayLogs = logs[r.day].orEmpty().associateBy { it.itemId }
        items.forEach { sb.append(',').append(dayLogs[it.id]?.amount?.toString() ?: "") }
        sb.append('\n')
    }
    return sb.toString()
}
