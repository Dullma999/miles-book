package com.bhullarp.milesbook

import android.Manifest
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val openBackup = intent?.getBooleanExtra(EXTRA_OPEN_BACKUP, false) == true
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { App(openBackup) } } }
    }
    companion object { const val EXTRA_OPEN_BACKUP = "open_backup" }
}

private sealed interface Screen {
    data object List : Screen
    data object Edit : Screen      // confirm/edit extracted fields
    data class Detail(val trip: Trip) : Screen
    data object Backup : Screen    // Drive backup / restore / auto-backup settings
}

@Composable
fun App(openBackupFirst: Boolean = false) {
    val ctx = LocalContext.current
    val dao = remember { AppDb.get(ctx).trips() }
    val trips by dao.all().collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    var screen by remember { mutableStateOf<Screen>(if (openBackupFirst) Screen.Backup else Screen.List) }
    var status by remember { mutableStateOf("") }

    // Temporary capture state. Photos live only in cache and are deleted
    // after extraction/save, or on cancel — never kept with the trip.
    val photoFiles = remember { mutableStateListOf<File>() }
    var parsed by remember { mutableStateOf(ParsedTrip()) }
    var askNext by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var pendingPhoto by remember { mutableStateOf<File?>(null) }
    var confirmCancel by remember { mutableStateOf(false) }

    fun tempDir() = File(ctx.cacheDir, "preplan_temp").apply { mkdirs() }
    fun deleteTempPhotos() {
        photoFiles.forEach { runCatching { it.delete() } }
        photoFiles.clear()
        pendingPhoto?.let { runCatching { it.delete() } }; pendingPhoto = null
    }
    // Clean leftovers from a previous session / old versions on start.
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            tempDir().listFiles()?.forEach { runCatching { it.delete() } }
            File(ctx.filesDir, "photos").listFiles()?.forEach { runCatching { it.delete() } }
        }
    }

    fun newPhotoFile(): File = File(tempDir(), "preplan_${System.currentTimeMillis()}.jpg")
    suspend fun ocr(file: File): String = withContext(Dispatchers.IO) {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            recognizer.process(InputImage.fromFilePath(ctx, Uri.fromFile(file))).await().text
        } catch (e: Exception) { "" } finally { recognizer.close() }
    }
    fun onPhotoAdded(file: File) {
        photoFiles += file
        busy = true
        scope.launch {
            val text = ocr(file)
            val p = PreplanParser.parse(text)
            parsed = ParsedTrip().also { it.mergeFrom(parsed); it.mergeFrom(p) }
            busy = false
            askNext = true   // app itself asks for the next page
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = pendingPhoto
        if (ok && f != null && f.exists() && f.length() > 0) onPhotoAdded(f)
        else f?.let { runCatching { it.delete() } }   // cancelled shot: no temp left
        pendingPhoto = null
    }
    fun takePhoto() {
        val f = newPhotoFile(); pendingPhoto = f
        val uri = FileProvider.getUriForFile(ctx, "com.bhullarp.milesbook.fileprovider", f)
        cameraLauncher.launch(uri)
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) takePhoto() else status = "Camera permission denied — allow Camera in Settings, or use Gallery"
    }
    fun startCamera() {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) takePhoto()
        else permLauncher.launch(Manifest.permission.CAMERA)
    }
    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            val f = newPhotoFile()
            withContext(Dispatchers.IO) {
                ctx.contentResolver.openInputStream(uri)?.use { input -> f.outputStream().use { input.copyTo(it) } }
            }
            if (f.exists() && f.length() > 0) onPhotoAdded(f) else runCatching { f.delete() }
        }
    }
    fun startNewTrip() { deleteTempPhotos(); parsed = ParsedTrip(); screen = Screen.Edit; startCamera() }
    fun cancelEdit() {
        val had = photoFiles.size
        deleteTempPhotos(); parsed = ParsedTrip(); screen = Screen.List
        status = if (had > 0) "Cancelled — $had photo(s) deleted, nothing saved" else "Cancelled, nothing saved"
    }

    fun saveTrip() {
        scope.launch {
            val trip = Trip(
                id = UUID.randomUUID().toString(), createdAt = System.currentTimeMillis(),
                manifest = parsed.manifest, loadAtCompany = parsed.loadAtCompany,
                loadAtCity = parsed.loadAtCity, loadAtProv = parsed.loadAtProv,
                delToCompany = parsed.delToCompany, delToCity = parsed.delToCity, delToProv = parsed.delToProv,
                pickupDate = parsed.pickupDate, pickupTime = parsed.pickupTime,
                deliveryDate = parsed.deliveryDate, deliveryTime = parsed.deliveryTime,
                extraStops = parsed.extraStops, commodity = parsed.commodity,
                loadedMiles = parsed.loadedMiles.toIntOrNull() ?: 0,
                emptyMiles = parsed.emptyMiles.toIntOrNull() ?: 0,
                bobtailMiles = parsed.bobtailMiles.toIntOrNull() ?: 0,
                trailerNumber = parsed.trailerNumber, specialInstructions = parsed.specialInstructions,
                rawText = parsed.rawText
            )
            dao.insert(trip)
            val n = photoFiles.size
            deleteTempPhotos()   // extracted details saved -> photos deleted
            parsed = ParsedTrip()
            screen = Screen.List
            status = if (n > 0) "Trip saved ✓  •  $n photo(s) deleted after extraction"
                     else "Trip saved ✓"
        }
    }

    when (val s = screen) {
        Screen.List -> TripList(trips, status,
            onNew = { startNewTrip() },
            onManual = { deleteTempPhotos(); parsed = ParsedTrip(); screen = Screen.Edit },
            onOpen = { screen = Screen.Detail(it) },
            onBackup = { screen = Screen.Backup })
        Screen.Edit -> EditTrip(parsed, photoFiles, busy,
            onChange = { parsed = it },
            onAddPhoto = { startCamera() },
            onAddGallery = { galleryLauncher.launch("image/*") },
            onSave = { saveTrip() },
            onBack = { if (photoFiles.isEmpty()) cancelEdit() else confirmCancel = true })
        is Screen.Detail -> TripDetail(s.trip,
            onBack = { screen = Screen.List },
            onDelete = { scope.launch { dao.delete(s.trip.id); screen = Screen.List; status = "Trip deleted from phone" } })
        Screen.Backup -> BackupScreen(trips,
            onBack = { screen = Screen.List },
            onStatus = { status = it },
            onRestore = { restored ->
                scope.launch {
                    dao.insertAll(restored)
                    status = "Restored ${restored.size} trip(s) from backup ✓"
                    screen = Screen.List
                }
            })
    }

    if (confirmCancel) {
        AlertDialog(onDismissRequest = { confirmCancel = false },
            title = { Text("Cancel this trip?") },
            text = { Text("Nothing will be saved and the ${photoFiles.size} photo(s) will be deleted.") },
            confirmButton = { Button(onClick = { confirmCancel = false; cancelEdit() }) { Text("Cancel trip, delete photos") } },
            dismissButton = { TextButton(onClick = { confirmCancel = false }) { Text("Keep editing") } })
    }
    if (askNext) {
        AlertDialog(onDismissRequest = { askNext = false },
            title = { Text("Photo ${photoFiles.size} read") },
            text = { Text(buildString {
                append("Read so far:")
                if (parsed.manifest.isNotBlank()) append("\nManifest ${parsed.manifest}")
                if (parsed.routeText().isNotBlank()) append("\n${parsed.routeText()}")
                if (parsed.loadedMiles.isNotBlank()) append("\nLoaded miles ${parsed.loadedMiles}")
                if (parsed.trailerNumber.isNotBlank()) append("\nTrailer ${parsed.trailerNumber}")
                append("\n\nTake photo of next page? (page 2 has miles / commodity / instructions)")
                append("\n\nPhotos are deleted after you save the trip.")
            }) },
            confirmButton = { Button(onClick = { askNext = false; startCamera() }) { Text("Next page photo") } },
            dismissButton = { TextButton(onClick = { askNext = false }) { Text("Done — check details") } })
    }
    if (busy) {
        AlertDialog(onDismissRequest = {}, title = { Text("Reading photo…") },
            text = { Row { CircularProgressIndicator(); Spacer(Modifier.width(12.dp)); Text("Extracting preplan details") } },
            confirmButton = {})
    }
}

fun ParsedTrip.routeText(): String =
    listOf(loadAtCity, delToCity).filter { it.isNotBlank() }.joinToString(" → ")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TripList(trips: List<Trip>, status: String, onNew: () -> Unit, onManual: () -> Unit,
             onOpen: (Trip) -> Unit, onBackup: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val shown = trips.filter {
        query.isBlank() || listOf(it.manifest, it.trailerNumber, it.loadAtCity, it.delToCity,
            it.loadAtCompany, it.delToCompany).any { f -> f.contains(query, true) }
    }
    Scaffold(
        topBar = { TopAppBar(title = { Text("MilesBook  v${BuildConfig.VERSION_NAME}") },
            actions = { IconButton(onClick = onBackup) { Icon(Icons.Filled.Settings, "Backup / settings") } }) },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = onNew, icon = { Icon(Icons.Filled.PhotoCamera, null) },
                text = { Text("New preplan photo") })
        }) { pad ->
        Column(Modifier.padding(pad).padding(16.dp)) {
            if (status.isNotBlank()) Card(Modifier.fillMaxWidth()) { Text(status, Modifier.padding(12.dp)) }
            Spacer(Modifier.height(8.dp))
            Text("Total: ${trips.sumOf { it.totalMiles }} miles  •  Loaded ${trips.sumOf { it.loadedMiles }}  •  Empty ${trips.sumOf { it.emptyMiles }}  •  Bobtail ${trips.sumOf { it.bobtailMiles }}  •  ${trips.size} trips",
                fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(),
                label = { Text("Search manifest / trailer / city") }, singleLine = true)
            TextButton(onClick = onManual) { Text("Add trip manually (no photo)") }
            if (shown.isEmpty()) Text("No trips yet. Tap “New preplan photo”, take page 1, app asks for page 2, check details, Save. Photos are deleted after extraction — only details are kept.")
            LazyColumn {
                items(shown) { t ->
                    Card(Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { onOpen(t) }) {
                        Column(Modifier.padding(12.dp)) {
                            Text(t.route.ifBlank { "Trip ${t.manifest}" }, fontWeight = FontWeight.Bold)
                            Text("Manifest ${t.manifest.ifBlank { "—" }}  •  Trailer ${t.trailerNumber.ifBlank { "—" }}  •  ${t.totalMiles} mi")
                            Text("${t.pickupDate} ${t.pickupTime}  ${t.commodity}")
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditTrip(p: ParsedTrip, photos: List<File>, busy: Boolean, onChange: (ParsedTrip) -> Unit,
             onAddPhoto: () -> Unit, onAddGallery: () -> Unit, onSave: () -> Unit, onBack: () -> Unit) {
    var f by remember(p) { mutableStateOf(p) }
    fun upd(block: ParsedTrip.() -> Unit) { f = ParsedTrip().also { it.mergeFrom(f); it.rawText = f.rawText; it.block() }; onChange(f) }
    Scaffold(topBar = { TopAppBar(title = { Text("Check details v${BuildConfig.VERSION_NAME}") },
        navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, "Back") } }) }) { pad ->
        Column(Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState())) {
            Text("${photos.size} photo(s) read. Fix anything OCR read wrong, then Save — photos are deleted after saving, only details are kept.",
                fontWeight = FontWeight.Bold)
            Row {
                Button(onClick = onAddPhoto, enabled = !busy) { Icon(Icons.Filled.PhotoCamera, null); Text(" Add page photo") }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = onAddGallery, enabled = !busy) { Text("Gallery") }
            }
            photos.forEach { file -> PhotoThumb(file) }
            Field("Manifest #", f.manifest) { v -> upd { manifest = v } }
            Field("Trailer #", f.trailerNumber) { v -> upd { trailerNumber = v } }
            Field("Load at company", f.loadAtCompany) { v -> upd { loadAtCompany = v } }
            Row { Box(Modifier.weight(2f)) { Field("Load city", f.loadAtCity) { v -> upd { loadAtCity = v } } }
                  Box(Modifier.weight(1f)) { Field("Prov", f.loadAtProv) { v -> upd { loadAtProv = v } } } }
            Field("Deliver to company", f.delToCompany) { v -> upd { delToCompany = v } }
            Row { Box(Modifier.weight(2f)) { Field("Deliver city", f.delToCity) { v -> upd { delToCity = v } } }
                  Box(Modifier.weight(1f)) { Field("Prov", f.delToProv) { v -> upd { delToProv = v } } } }
            Row { Box(Modifier.weight(1f)) { Field("Pickup date", f.pickupDate) { v -> upd { pickupDate = v } } }
                  Box(Modifier.weight(1f)) { Field("Pickup time", f.pickupTime) { v -> upd { pickupTime = v } } } }
            Row { Box(Modifier.weight(1f)) { Field("Delivery date", f.deliveryDate) { v -> upd { deliveryDate = v } } }
                  Box(Modifier.weight(1f)) { Field("Delivery time", f.deliveryTime) { v -> upd { deliveryTime = v } } } }
            Row { Box(Modifier.weight(1f)) { Field("Loaded miles", f.loadedMiles, true) { v -> upd { loadedMiles = v } } }
                  Box(Modifier.weight(1f)) { Field("Empty miles", f.emptyMiles, true) { v -> upd { emptyMiles = v } } }
                  Box(Modifier.weight(1f)) { Field("Bobtail miles", f.bobtailMiles, true) { v -> upd { bobtailMiles = v } } } }
            Text("Total miles: ${f.totalMiles()}", fontWeight = FontWeight.Bold)
            Field("Commodity", f.commodity) { v -> upd { commodity = v } }
            Field("Extra stops", f.extraStops) { v -> upd { extraStops = v } }
            Field("Special instructions", f.specialInstructions) { v -> upd { specialInstructions = v } }
            if (f.rawText.isNotBlank()) {
                Spacer(Modifier.height(8.dp)); Text("Text read from photo:", fontWeight = FontWeight.Bold)
                Text(f.rawText)
            }
            Spacer(Modifier.height(16.dp))
            Button(onClick = onSave, Modifier.fillMaxWidth()) { Text("Save trip — delete photos") }
            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
fun Field(label: String, value: String, numeric: Boolean = false, onValue: (String) -> Unit) {
    OutlinedTextField(value, { onValue(if (numeric) it.filter { c -> c.isDigit() } else it) },
        Modifier.fillMaxWidth().padding(vertical = 4.dp), label = { Text(label) }, singleLine = !label.contains("instructions"))
}

@Composable
fun PhotoThumb(file: File) {
    val bmp = remember(file.absolutePath) {
        try {
            val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
            BitmapFactory.decodeFile(file.absolutePath, opts)?.asImageBitmap()
        } catch (e: Exception) { null }
    }
    if (bmp != null) Image(bmp, "Preplan photo (deleted after save)", Modifier.fillMaxWidth().height(220.dp).padding(vertical = 4.dp))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TripDetail(t: Trip, onBack: () -> Unit, onDelete: () -> Unit) {
    var confirmDelete by remember { mutableStateOf(false) }
    Scaffold(topBar = { TopAppBar(title = { Text(t.route.ifBlank { "Trip" }) },
        navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, "Back") } }) }) { pad ->
        Column(Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState())) {
            val fmt = SimpleDateFormat("MMM d, yyyy h:mm a", Locale.CANADA)
            Text("Saved ${fmt.format(Date(t.createdAt))}  •  Photo deleted after extraction — details only")
            listOf(
                "Manifest" to t.manifest, "Trailer" to t.trailerNumber,
                "Load at" to "${t.loadAtCompany}, ${t.loadAtCity} ${t.loadAtProv}",
                "Deliver to" to "${t.delToCompany}, ${t.delToCity} ${t.delToProv}",
                "Pickup" to "${t.pickupDate} ${t.pickupTime}",
                "Delivery" to "${t.deliveryDate} ${t.deliveryTime}",
                "Miles" to "Loaded ${t.loadedMiles} • Empty ${t.emptyMiles} • Bobtail ${t.bobtailMiles} • Total ${t.totalMiles}",
                "Commodity" to t.commodity, "Extra stops" to t.extraStops,
                "Special instructions" to t.specialInstructions
            ).forEach { (k, v) -> if (v.isNotBlank()) Text("$k: $v", Modifier.padding(vertical = 2.dp)) }
            Spacer(Modifier.height(16.dp))
            OutlinedButton(onClick = { confirmDelete = true }) { Text("Delete trip from phone") }
        }
    }
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false },
        title = { Text("Delete this trip?") },
        text = { Text("Removes it from this phone. A backup file you saved to Drive is not changed.") },
        confirmButton = { Button(onClick = onDelete) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } })
}

/**
 * Backup to Google Drive + restore + auto-backup schedule.
 * No Firebase / no cloud account / no paid plan. Files go to Drive through
 * Android's share/save picker, so Prem picks his own Drive folder.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupScreen(trips: List<Trip>, onBack: () -> Unit, onStatus: (String) -> Unit,
                 onRestore: (List<Trip>) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var msg by remember { mutableStateOf("") }
    var frequency by remember { mutableStateOf(BackupPrefs.frequency(ctx)) }
    var lastBackup by remember { mutableStateOf(BackupPrefs.lastBackupAt(ctx)) }
    var lastExport by remember { mutableStateOf(BackupPrefs.lastExportAt(ctx)) }
    var nextDue by remember { mutableStateOf(BackupPrefs.nextDueAt(ctx)) }
    fun refreshDates() {
        lastBackup = BackupPrefs.lastBackupAt(ctx)
        lastExport = BackupPrefs.lastExportAt(ctx)
        nextDue = BackupPrefs.nextDueAt(ctx)
    }

    fun shareBackup() {
        if (trips.isEmpty()) { msg = "No trips to back up yet"; return }
        scope.launch {
            try {
                val (json, csv) = withContext(Dispatchers.IO) { writeBackupFiles(ctx) }
                val uris = arrayListOf(json, csv).map {
                    FileProvider.getUriForFile(ctx, "com.bhullarp.milesbook.fileprovider", it)
                }
                val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = "*/*"
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                    putExtra(Intent.EXTRA_SUBJECT, "MilesBook backup ${json.name}")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    clipData = ClipData.newRawUri("MilesBook backup", uris[0]).apply {
                        if (uris.size > 1) addItem(ClipData.Item(uris[1]))
                    }
                }
                ctx.startActivity(Intent.createChooser(intent, "Save MilesBook backup to Google Drive"))
                msg = "Choose Google Drive in the list to finish saving (${trips.size} trips, JSON + CSV)."
                refreshDates()
            } catch (e: Exception) { msg = "Backup failed: ${e.message}" }
        }
    }

    var pendingSaveKind by remember { mutableStateOf("json") }
    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        if (uri == null) { msg = "Save cancelled"; return@rememberLauncherForActivityResult }
        scope.launch {
            try {
                val content = if (pendingSaveKind == "csv") BackupCodec.toCsv(trips) else BackupCodec.toJson(trips)
                withContext(Dispatchers.IO) {
                    ctx.contentResolver.openOutputStream(uri)?.use { it.write(content.toByteArray()) }
                        ?: error("Could not open that location")
                }
                BackupPrefs.markBackupSaved(ctx); refreshDates()
                msg = "Backup saved ✓ (${trips.size} trips)"
                onStatus(msg)
            } catch (e: Exception) { msg = "Save failed: ${e.message}" }
        }
    }
    fun saveBackup(kind: String) {
        if (trips.isEmpty()) { msg = "No trips to back up yet"; return }
        pendingSaveKind = kind
        val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.CANADA).format(Date())
        saveLauncher.launch("milesbook-backup-$stamp.$kind")
    }

    val restoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val text = withContext(Dispatchers.IO) {
                    ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.readText()
                        ?: error("Could not read that file")
                }
                val restored = BackupCodec.parseBackup(text)
                if (restored.isEmpty()) msg = "No trips found in that backup file"
                else onRestore(restored)
            } catch (e: Exception) { msg = "Restore failed: ${e.message}" }
        }
    }

    val notifPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) msg = "Notifications off — auto-backup file will still be created, check here when due."
    }
    fun chooseFrequency(f: BackupFrequency) {
        frequency = f
        BackupPrefs.setFrequency(ctx, f)
        refreshDates()
        if (f != BackupFrequency.OFF && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        msg = when (f) {
            BackupFrequency.OFF -> "Auto-backup off. Use Backup now any time."
            BackupFrequency.DAILY -> "Daily auto-backup on — next ${BackupPrefs.fmt(nextDue)}"
            BackupFrequency.WEEKLY -> "Weekly auto-backup on — next ${BackupPrefs.fmt(nextDue)}"
        }
    }

    Scaffold(topBar = { TopAppBar(title = { Text("Backup — Google Drive") },
        navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, "Back") } }) }) { pad ->
        Column(Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState())) {
            Text("Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text("${trips.size} trips on this phone. Backup file has trip details only — no photos (deleted after extraction). No Firebase, no paid plan, separate from RigRoute.")
            Spacer(Modifier.height(12.dp))
            Text("Last backup saved: ${BackupPrefs.fmt(lastBackup)}")
            Text("Last backup export created: ${BackupPrefs.fmt(lastExport)}")
            Text("Next auto-backup due: " +
                if (frequency == BackupFrequency.OFF) "— (auto-backup off)" else BackupPrefs.fmt(nextDue))
            Spacer(Modifier.height(16.dp))

            Text("Auto-backup", fontWeight = FontWeight.Bold)
            Row {
                BackupFrequency.entries.forEach { f ->
                    FilterChip(selected = frequency == f, onClick = { chooseFrequency(f) },
                        label = { Text(f.label) }, modifier = Modifier.padding(end = 8.dp))
                }
            }
            Text("Daily/Weekly creates the backup file on schedule and sends a notification — tap it and choose Google Drive to finish saving. Android cannot upload to your Drive silently without Google sign-in setup in the app, so that one tap is needed. No fake silent upload.")
            Spacer(Modifier.height(16.dp))

            Button(onClick = { shareBackup() }, Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.CloudUpload, null); Text("  Backup now — save to Google Drive")
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { saveBackup("json") }, Modifier.fillMaxWidth()) {
                Text("Save backup file (JSON, for restore)")
            }
            OutlinedButton(onClick = { saveBackup("csv") }, Modifier.fillMaxWidth()) {
                Text("Save backup file (CSV, for Sheets/Excel)")
            }
            Spacer(Modifier.height(16.dp))
            Text("Restore", fontWeight = FontWeight.Bold)
            Text("Pick a MilesBook backup (.json or .csv) from Drive. Trips with the same ID are replaced, others are added.")
            OutlinedButton(onClick = { restoreLauncher.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Restore, null); Text("  Restore backup file")
            }
            if (msg.isNotBlank()) { Spacer(Modifier.height(12.dp)); Text(msg) }
            Spacer(Modifier.height(32.dp))
        }
    }
}
