package com.mtgmasterscanner

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.meta.wearable.dat.core.types.PermissionStatus
import com.mtgmasterscanner.data.CardEntry
import com.mtgmasterscanner.data.CsvExport
import com.mtgmasterscanner.data.Product
import com.mtgmasterscanner.glasses.DatSdk
import com.mtgmasterscanner.glasses.GlassesCameraSource
import com.mtgmasterscanner.glasses.GlassesTab
import com.mtgmasterscanner.glasses.GlassesViewModel
import java.io.File
import kotlinx.coroutines.launch

fun money(n: Double?): String =
    if (n == null) "—" else "$" + String.format(java.util.Locale.US, "%.2f", n)

/** A sealed product waiting for the user's confirm-add (sheet is open). */
data class SealedPendingAdd(val product: Product, val viaUpc: String?, val note: String)

class MainActivity : ComponentActivity() {

    // Same instance MasterScannerApp receives below (shared ViewModel store).
    private val glassesVm: GlassesViewModel by viewModels()

    /* ---- DAT (glasses) permission plumbing --------------------------
     * The DAT camera permission is granted in the Meta AI app, not in a
     * system dialog: the SDK's RequestPermissionContract routes the user
     * there and delivers the result here. Mirrors Meta's CameraAccess
     * sample, including reading the result via getOrDefault. */
    private var datPermissionCallback: ((Boolean) -> Unit)? = null

    private val datPermissionLauncher =
        registerForActivityResult(DatSdk.cameraPermissionContract()) { result ->
            val callback = datPermissionCallback
            datPermissionCallback = null
            callback?.invoke(
                result.getOrDefault(PermissionStatus.Denied) == PermissionStatus.Granted
            )
        }

    /** Asks the glasses for the DAT camera permission (via Meta AI app). */
    fun requestGlassesCameraPermission(onResult: (Boolean) -> Unit) {
        datPermissionCallback = onResult
        datPermissionLauncher.launch(DatSdk.cameraPermission)
    }

    /* The Android permissions the DAT SDK needs. BLUETOOTH and INTERNET
     * are install-time; BLUETOOTH_CONNECT is a runtime permission on
     * Android 12+. Requested when the Glasses tab opens so phone-only
     * users are never prompted. */
    private val datPermissionsLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (hasDatBluetoothPermission()) glassesVm.initialize()
            else glassesVm.onAndroidPermissionsDenied()
        }

    private fun hasDatBluetoothPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(
                this, Manifest.permission.BLUETOOTH_CONNECT,
            ) == PackageManager.PERMISSION_GRANTED

    /** Called when the Glasses tab opens: grant Bluetooth, then init DAT. */
    fun ensureGlassesReady() {
        if (hasDatBluetoothPermission()) {
            glassesVm.initialize()
        } else {
            datPermissionsLauncher.launch(
                arrayOf(
                    Manifest.permission.BLUETOOTH,
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.INTERNET,
                )
            )
        }
    }

    fun registerGlasses() = glassesVm.register(this)

    fun unregisterGlasses() = glassesVm.unregister(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                MasterScannerApp(glassesVm = glassesVm)
            }
        }
    }
}

@Composable
fun MasterScannerApp(
    deckVm: DeckViewModel = viewModel(),
    sealedVm: ScannerViewModel = viewModel(),
    glassesVm: GlassesViewModel,
) {
    val glassesState by glassesVm.state.collectAsState()
    val deckEntries by deckVm.entries.collectAsState()
    val collectionEntries by deckVm.collectionEntries.collectAsState()
    val sealedInventory by sealedVm.inventory.collectAsState()

    val activity = LocalContext.current as MainActivity
    val uiScope = rememberCoroutineScope()
    val glassesSource = remember { GlassesCameraSource(glassesVm) }

    var tab by remember { mutableStateOf(0) }
    /** What a glasses capture should be identified as: "cards" | "sealed". */
    var glassesMode by remember { mutableStateOf("cards") }
    var pendingSealedAdd by remember { mutableStateOf<SealedPendingAdd?>(null) }
    var sealedAddFromGlasses by remember { mutableStateOf(false) }
    var sealedNote by remember { mutableStateOf<String?>(null) }

    fun handleSealedUpc(raw: String, fromGlasses: Boolean) {
        val upc = raw.filter { it.isDigit() }
        if (upc.isEmpty()) return
        val product = sealedVm.resolveUpc(upc)
        if (product != null) {
            pendingSealedAdd = SealedPendingAdd(
                product, upc,
                if (fromGlasses) "Glasses photo · barcode $upc recognized."
                else "Barcode $upc recognized.",
            )
            sealedAddFromGlasses = fromGlasses
            if (fromGlasses) glassesVm.speak("Found ${product.name}")
        } else {
            sealedVm.markUpcUnknown(upc)
            sealedNote =
                "Barcode $upc isn't in the catalog yet — search for the product below and tap it to teach the app."
            if (fromGlasses) {
                glassesVm.speak("That barcode isn't recognized yet. Teach it from the Sealed tab search.")
            }
        }
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    icon = { Icon(Icons.Filled.Home, contentDescription = "Home") },
                    label = { Text("Home") },
                )
                NavigationBarItem(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    icon = { Icon(Icons.Filled.Visibility, contentDescription = "Glasses") },
                    label = { Text("Glasses") },
                )
                NavigationBarItem(
                    selected = tab == 2,
                    onClick = { tab = 2 },
                    icon = { Icon(Icons.Filled.PhotoCamera, contentDescription = "Cards") },
                    label = { Text("Cards") },
                )
                NavigationBarItem(
                    selected = tab == 3,
                    onClick = { tab = 3 },
                    icon = { Icon(Icons.Filled.GridView, contentDescription = "Binder") },
                    label = { Text("Binder") },
                )
                NavigationBarItem(
                    selected = tab == 4,
                    onClick = { tab = 4 },
                    icon = { Icon(Icons.Filled.QrCodeScanner, contentDescription = "Sealed") },
                    label = { Text("Sealed") },
                )
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (tab) {
                0 -> HomeTab(
                    deckCount = deckEntries.sumOf { it.quantity },
                    collectionCount = collectionEntries.sumOf { it.quantity },
                    collectionValue = collectionEntries.sumOf { (it.priceUsd ?: 0.0) * it.quantity },
                    sealedCount = sealedInventory.sumOf { it.qty },
                    sealedValue = sealedInventory.sumOf {
                        (sealedVm.currentPrice(it) ?: 0.0) * it.qty
                    },
                    glassesRegistered = glassesState.isRegistered,
                    onOpen = { tab = it },
                )
                1 -> Column(Modifier.fillMaxSize()) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("Glasses photos add to:", style = MaterialTheme.typography.bodyMedium)
                        FilterChip(
                            selected = glassesMode == "cards",
                            onClick = { glassesMode = "cards" },
                            label = { Text("Cards") },
                        )
                        FilterChip(
                            selected = glassesMode == "sealed",
                            onClick = { glassesMode = "sealed" },
                            label = { Text("Sealed") },
                        )
                    }
                    Box(Modifier.weight(1f)) {
                        GlassesTab(
                            state = glassesState,
                            onEnsureReady = { activity.ensureGlassesReady() },
                            onRegister = { activity.registerGlasses() },
                            onUnregister = { activity.unregisterGlasses() },
                            onStartCamera = {
                                glassesVm.startCameraFlow { request ->
                                    activity.requestGlassesCameraPermission(request)
                                }
                            },
                            onStopCamera = { glassesVm.stopCamera() },
                            onCapture = {
                                uiScope.launch {
                                    val bitmap = glassesSource.capture()
                                    if (bitmap == null) {
                                        glassesVm.speak("Capture failed. Try again.")
                                    } else if (glassesMode == "cards") {
                                        deckVm.identify(bitmap) { glassesVm.speak(it) }
                                    } else {
                                        val upc = PhotoBarcodeScanner.scan(bitmap)
                                        if (upc == null) {
                                            glassesVm.speak(
                                                "No barcode found. Move closer to the box and try again."
                                            )
                                        } else {
                                            handleSealedUpc(upc, fromGlasses = true)
                                        }
                                    }
                                }
                            },
                        )
                    }
                }
                2 -> CardsTab(deckVm = deckVm)
                3 -> BinderTab(
                    vm = deckVm,
                    onSpeak = { glassesVm.speak(it) },
                )
                else -> SealedTab(
                    sealedVm = sealedVm,
                    note = sealedNote,
                    sheetOpen = pendingSealedAdd != null,
                    onUpc = { handleSealedUpc(it, fromGlasses = false) },
                    onPickSearchResult = { product ->
                        pendingSealedAdd = SealedPendingAdd(
                            product, sealedVm.pendingUpc.value,
                            if (sealedVm.pendingUpc.value != null)
                                "Search result — adding teaches barcode ${sealedVm.pendingUpc.value}."
                            else "Search result.",
                        )
                        sealedAddFromGlasses = false
                    },
                )
            }
        }
    }

    // Sealed confirm-add sheet (shared by camera, glasses, and search)
    pendingSealedAdd?.let { pa ->
        SealedAddSheet(
            pa = pa,
            onDismiss = {
                pendingSealedAdd = null
                sealedAddFromGlasses = false
            },
            onConfirm = { qty, paid, location ->
                sealedVm.confirmAdd(pa.product, qty, paid, location, pa.viaUpc)
                if (sealedAddFromGlasses) glassesVm.speak("Added ${pa.product.name}")
                pendingSealedAdd = null
                sealedAddFromGlasses = false
                sealedNote = null
            },
        )
    }

    // Printing picker (review of a name-only card identification)
    val pickerEntry by deckVm.pickerEntry.collectAsState()
    val pickerOptions by deckVm.pickerOptions.collectAsState()
    pickerEntry?.let { entry ->
        PrintingPickerSheet(
            entry = entry,
            options = pickerOptions,
            onPick = { print -> deckVm.choosePrinting(entry, print) },
            onDismiss = { deckVm.closePrintingPicker() },
        )
    }
}

// ---------------------------------------------------------------------
// Home tab — the startup mode menu
// ---------------------------------------------------------------------

@Composable
fun HomeTab(
    deckCount: Int,
    collectionCount: Int,
    collectionValue: Double,
    sealedCount: Int,
    sealedValue: Double,
    glassesRegistered: Boolean,
    onOpen: (Int) -> Unit,
) {
    Column(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            "MTG Master Scanner",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
        )
        Text(
            "What are you scanning?",
            style = MaterialTheme.typography.titleMedium,
        )

        ModeCard(
            title = "Individual Cards",
            subtitle = "Flip through a deck with your glasses or phone — every card " +
                "identified to its exact printing and added to a deck list for Moxfield.",
            stats = "$deckCount cards in the current deck",
            onClick = { onOpen(2) },
        )
        ModeCard(
            title = "Binder Pages",
            subtitle = "Photograph a full binder page — every pocket is identified " +
                "into your collection, with its page and slot recorded.",
            stats = "$collectionCount cards · ${money(collectionValue)} market value",
            onClick = { onOpen(3) },
        )
        ModeCard(
            title = "Sealed Products",
            subtitle = "Barcode-scan booster boxes, bundles and packs into your " +
                "sealed inventory.",
            stats = "$sealedCount items · ${money(sealedValue)} market value",
            onClick = { onOpen(4) },
        )

        Spacer(Modifier.height(4.dp))
        Text(
            if (glassesRegistered)
                "Glasses: connected — use the Glasses tab to scan hands-free."
            else
                "Glasses: not connected yet — open the Glasses tab to register your Ray-Ban Metas.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun ModeCard(title: String, subtitle: String, stats: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable { onClick() }) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium)
            Text(
                stats,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

// ---------------------------------------------------------------------
// Cards tab — single-card scan + deck list
// ---------------------------------------------------------------------

@Composable
fun CardsTab(deckVm: DeckViewModel) {
    var subTab by remember { mutableStateOf(0) }
    val entries by deckVm.entries.collectAsState()
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = subTab == 0,
                onClick = { subTab = 0 },
                label = { Text("Scan") },
            )
            FilterChip(
                selected = subTab == 1,
                onClick = { subTab = 1 },
                label = { Text("Deck (${entries.sumOf { it.quantity }})") },
            )
        }
        if (subTab == 0) {
            PhoneScanTab(
                status = deckVm.status.collectAsState().value,
                identifying = deckVm.identifying.collectAsState().value,
                onPhoto = { bitmap -> deckVm.identify(bitmap) },
            )
        } else {
            DeckTab(vm = deckVm)
        }
    }
}

// ---------------------------------------------------------------------
// Phone camera — still capture used by the Cards and Binder tabs
// ---------------------------------------------------------------------

@Composable
fun PhoneScanTab(status: String, identifying: Boolean, onPhoto: (Bitmap) -> Unit) {
    val context = LocalContext.current
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> hasPermission = granted }
    LaunchedEffect(Unit) { if (!hasPermission) launcher.launch(Manifest.permission.CAMERA) }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!hasPermission) {
            Text("Camera permission not granted — the Glasses tab still works.")
        } else {
            val lifecycleOwner = LocalLifecycleOwner.current
            val previewView = remember { PreviewView(context) }
            var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }

            LaunchedEffect(previewView) {
                val provider = ProcessCameraProvider.getInstance(context).get()
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }
                val capture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                    .build()
                provider.unbindAll()
                provider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    capture,
                )
                imageCapture = capture
            }

            AndroidView(
                factory = { previewView },
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
            Button(
                onClick = {
                    val capture = imageCapture ?: return@Button
                    val file = File(context.cacheDir, "card-${System.currentTimeMillis()}.jpg")
                    val options = ImageCapture.OutputFileOptions.Builder(file).build()
                    capture.takePicture(
                        options,
                        ContextCompat.getMainExecutor(context),
                        object : ImageCapture.OnImageSavedCallback {
                            override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                                decodeUpright(file)?.let(onPhoto)
                                file.delete()
                            }

                            override fun onError(exception: ImageCaptureException) {
                                Toast.makeText(
                                    context, "Capture failed: ${exception.message}",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                    )
                },
                enabled = imageCapture != null && !identifying,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (identifying) "Identifying…" else "Capture card")
            }
        }
        Text(status, style = MaterialTheme.typography.bodyMedium)
        Text(
            "Fill the frame with one card, flat and evenly lit — the app " +
                "reads the name and the set/number line at the bottom.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** Decodes a JPEG file and rotates it upright per its EXIF orientation. */
private fun decodeUpright(file: File): Bitmap? {
    val bitmap = BitmapFactory.decodeFile(file.absolutePath) ?: return null
    val orientation = runCatching {
        ExifInterface(file.absolutePath).getAttributeInt(
            ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL,
        )
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    val degrees = when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
        else -> 0f
    }
    if (degrees == 0f) return bitmap
    val matrix = Matrix().apply { postRotate(degrees) }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
}

// ---------------------------------------------------------------------
// Deck tab — session header, entries, Moxfield export
// ---------------------------------------------------------------------

@Composable
fun DeckTab(vm: DeckViewModel) {
    val context = LocalContext.current
    val entries by vm.entries.collectAsState()
    val sessions by vm.sessions.collectAsState()
    val sessionId by vm.sessionId.collectAsState()
    val defaultFinish by vm.defaultFinish.collectAsState()
    val status by vm.status.collectAsState()
    val session = sessions.firstOrNull { it.id == sessionId }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(session?.name ?: "Deck", fontWeight = FontWeight.Bold)
                Text(
                    "${entries.sumOf { it.quantity }} cards · " +
                        "market value ${money(entries.sumOf { (it.priceUsd ?: 0.0) * it.quantity })}"
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("New scans are: ", style = MaterialTheme.typography.bodySmall)
                    FilterChip(
                        selected = defaultFinish == "foil",
                        onClick = { vm.setDefaultFinish("foil") },
                        label = { Text("Foil") },
                    )
                    Spacer(Modifier.width(6.dp))
                    FilterChip(
                        selected = defaultFinish == "nonfoil",
                        onClick = { vm.setDefaultFinish("nonfoil") },
                        label = { Text("Nonfoil") },
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.newSession() }) { Text("New deck") }
                    OutlinedButton(onClick = { vm.refreshPrices() }) { Text("Refresh prices") }
                    OutlinedButton(onClick = { vm.undoLast() }) { Text("Undo last") }
                }
            }
        }

        Text(status, style = MaterialTheme.typography.bodySmall)

        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(entries, key = { it.id }) { entry ->
                EntryRow(
                    entry = entry,
                    onToggleFinish = { vm.toggleFinish(entry) },
                    onQty = { q -> vm.setQuantity(entry, q) },
                    onCommander = { vm.setCommander(entry) },
                    onRemove = { vm.removeEntry(entry) },
                    onReview = { vm.openPrintingPicker(entry) },
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    val text = vm.buildMoxfieldExport()
                    val file = File(context.cacheDir, "moxfield-deck.txt")
                    file.writeText(text)
                    val uri = FileProvider.getUriForFile(
                        context, "${context.packageName}.fileprovider", file,
                    )
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_TEXT, text)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(intent, "Export deck"))
                    vm.markExported()
                },
                enabled = entries.isNotEmpty(),
                modifier = Modifier.weight(1f),
            ) { Text("Export for Moxfield") }
            OutlinedButton(
                onClick = {
                    val clipboard =
                        context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(
                        ClipData.newPlainText("Moxfield deck", vm.buildMoxfieldExport())
                    )
                    Toast.makeText(context, "Deck list copied", Toast.LENGTH_SHORT).show()
                    vm.markExported()
                },
                enabled = entries.isNotEmpty(),
                modifier = Modifier.weight(1f),
            ) { Text("Copy list") }
        }
    }
}

@Composable
private fun EntryRow(
    entry: CardEntry,
    onToggleFinish: () -> Unit,
    onQty: (Int) -> Unit,
    onCommander: () -> Unit,
    onRemove: () -> Unit,
    onReview: () -> Unit,
    showCommander: Boolean = true,
    subtitle: String? = null,
) {
    Card(Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            entry.imageUrl?.let { url ->
                AsyncImage(
                    model = url,
                    contentDescription = entry.name,
                    modifier = Modifier.width(42.dp).height(58.dp),
                )
                Spacer(Modifier.width(8.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    entry.name + if (entry.isCommander) " ★" else "",
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "${entry.setName} (${entry.setCode.uppercase()}) ${entry.collectorNumber} · " +
                        money(entry.priceUsd),
                    style = MaterialTheme.typography.bodySmall,
                )
                subtitle?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall)
                }
                if (entry.needsReview) {
                    Text(
                        "Printing guessed — tap Review to confirm the art.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(
                        selected = entry.finish != "nonfoil",
                        onClick = onToggleFinish,
                        label = { Text(if (entry.finish == "nonfoil") "Nonfoil" else "Foil") },
                    )
                    TextButton(onClick = { onQty(entry.quantity - 1) }) { Text("−") }
                    Text("${entry.quantity}", Modifier.padding(top = 10.dp))
                    TextButton(onClick = { onQty(entry.quantity + 1) }) { Text("+") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (showCommander) {
                        TextButton(onClick = onCommander) { Text("Set commander") }
                    }
                    if (entry.needsReview) {
                        TextButton(onClick = onReview) { Text("Review") }
                    }
                    TextButton(onClick = onRemove) { Text("Remove") }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------
// Printing picker — choose the exact printing (art match) for an entry
// ---------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrintingPickerSheet(
    entry: CardEntry,
    options: List<com.mtgmasterscanner.data.CardPrint>,
    onPick: (com.mtgmasterscanner.data.CardPrint) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Which printing is your ${entry.name}?",
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleMedium,
            )
            if (options.isEmpty()) {
                Text("Loading printings…")
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(options, key = { it.scryfallId }) { print ->
                    Card(
                        Modifier.fillMaxWidth().clickable { onPick(print) },
                    ) {
                        Row(
                            Modifier.padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            print.imageUrl?.let { url ->
                                AsyncImage(
                                    model = url,
                                    contentDescription = print.name,
                                    modifier = Modifier.width(52.dp).height(72.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                            }
                            Column {
                                Text(
                                    "${print.setName} (${print.setCode.uppercase()}) ${print.collectorNumber}",
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    "Nonfoil ${money(print.priceNonfoil)} · Foil ${money(print.priceFoil)}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

// ---------------------------------------------------------------------
// Binder tab — page capture with grid overlay + the collection
// ---------------------------------------------------------------------

@Composable
fun BinderTab(vm: DeckViewModel, onSpeak: (String) -> Unit) {
    val context = LocalContext.current
    val collection by vm.collectionEntries.collectAsState()
    val binderBusy by vm.binderBusy.collectAsState()
    val binderProgress by vm.binderProgress.collectAsState()
    val status by vm.status.collectAsState()
    val defaultFinish by vm.defaultFinish.collectAsState()

    var gridLabel by remember { mutableStateOf("3×3") }
    val (rows, cols) = when (gridLabel) {
        "2×2" -> 2 to 2
        "4×4" -> 4 to 4
        else -> 3 to 3
    }

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> hasPermission = granted }
    LaunchedEffect(Unit) { if (!hasPermission) launcher.launch(Manifest.permission.CAMERA) }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!hasPermission) {
            Text("Camera permission not granted.")
        } else {
            val lifecycleOwner = LocalLifecycleOwner.current
            val previewView = remember { PreviewView(context) }
            var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }

            LaunchedEffect(previewView) {
                val provider = ProcessCameraProvider.getInstance(context).get()
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }
                val capture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                    .build()
                provider.unbindAll()
                provider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    capture,
                )
                imageCapture = capture
            }

            Box(Modifier.fillMaxWidth().height(300.dp)) {
                AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
                Canvas(Modifier.fillMaxSize()) {
                    val lineColor = Color.White.copy(alpha = 0.85f)
                    for (c in 1 until cols) {
                        val x = size.width * c / cols
                        drawLine(lineColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 3f)
                    }
                    for (r in 1 until rows) {
                        val y = size.height * r / rows
                        drawLine(lineColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 3f)
                    }
                    drawRect(lineColor, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 4f))
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Page grid:", style = MaterialTheme.typography.bodySmall)
                for (label in listOf("2×2", "3×3", "4×4")) {
                    FilterChip(
                        selected = gridLabel == label,
                        onClick = { gridLabel = label },
                        label = { Text(label) },
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("New scans are:", style = MaterialTheme.typography.bodySmall)
                FilterChip(
                    selected = defaultFinish == "foil",
                    onClick = { vm.setDefaultFinish("foil") },
                    label = { Text("Foil") },
                )
                FilterChip(
                    selected = defaultFinish == "nonfoil",
                    onClick = { vm.setDefaultFinish("nonfoil") },
                    label = { Text("Nonfoil") },
                )
            }

            Button(
                onClick = {
                    val capture = imageCapture ?: return@Button
                    val file = File(context.cacheDir, "binder-${System.currentTimeMillis()}.jpg")
                    val options = ImageCapture.OutputFileOptions.Builder(file).build()
                    capture.takePicture(
                        options,
                        ContextCompat.getMainExecutor(context),
                        object : ImageCapture.OnImageSavedCallback {
                            override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                                decodeUpright(file)?.let { bmp ->
                                    vm.processBinderPage(bmp, rows, cols, onSpeak)
                                }
                                file.delete()
                            }

                            override fun onError(exception: ImageCaptureException) {
                                Toast.makeText(
                                    context, "Capture failed: ${exception.message}",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                    )
                },
                enabled = imageCapture != null && !binderBusy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (binderBusy) "Scanning page…" else "Scan binder page")
            }
            Text(
                binderProgress ?: status,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Collection", fontWeight = FontWeight.Bold)
                Text(
                    "${collection.sumOf { it.quantity }} cards · " +
                        "market value ${money(collection.sumOf { (it.priceUsd ?: 0.0) * it.quantity })}"
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.refreshPrices() }) { Text("Refresh prices") }
                    OutlinedButton(
                        onClick = {
                            val file = File(context.cacheDir, "collection.csv")
                            file.writeText(vm.buildCollectionCsv())
                            val uri = FileProvider.getUriForFile(
                                context, "${context.packageName}.fileprovider", file,
                            )
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/csv"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(intent, "Export collection"))
                        },
                        enabled = collection.isNotEmpty(),
                    ) { Text("Export CSV") }
                }
            }
        }

        val sorted = collection.sortedWith(
            compareBy(
                { it.binderPage ?: Int.MAX_VALUE },
                { it.binderSlot ?: Int.MAX_VALUE },
                { it.name },
            )
        )
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(sorted, key = { it.id }) { entry ->
                EntryRow(
                    entry = entry,
                    onToggleFinish = { vm.toggleFinish(entry) },
                    onQty = { q -> vm.setQuantity(entry, q) },
                    onCommander = {},
                    onRemove = { vm.removeEntry(entry) },
                    onReview = { vm.openPrintingPicker(entry) },
                    showCommander = false,
                    subtitle = entry.binderPage?.let { page ->
                        "Binder page $page" + (entry.binderSlot?.let { " · slot $it" } ?: "")
                    },
                )
            }
        }
    }
}

// ---------------------------------------------------------------------
// Sealed tab — live barcode scanning + sealed inventory
// ---------------------------------------------------------------------

@Composable
fun SealedTab(
    sealedVm: ScannerViewModel,
    note: String?,
    sheetOpen: Boolean,
    onUpc: (String) -> Unit,
    onPickSearchResult: (Product) -> Unit,
) {
    val context = LocalContext.current
    val catalog by sealedVm.catalog.collectAsState()
    val inventory by sealedVm.inventory.collectAsState()
    val pendingUpc by sealedVm.pendingUpc.collectAsState()

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> hasPermission = granted }
    LaunchedEffect(Unit) { if (!hasPermission) launcher.launch(Manifest.permission.CAMERA) }

    var manualUpc by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    val results = remember(query, catalog) {
        if (query.trim().length >= 2) sealedVm.search(query.trim()) else emptyList()
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (catalog == null) {
            Text("Loading sealed catalog…")
        }
        if (hasPermission) {
            val lifecycleOwner = LocalLifecycleOwner.current
            val previewView = remember { PreviewView(context) }
            val upcCallback = rememberUpdatedState(onUpc)
            val gateState = rememberUpdatedState(!sheetOpen)
            val analyzer = remember {
                BarcodeAnalyzer(
                    gate = { gateState.value },
                    onBarcode = { upc -> upcCallback.value(upc) },
                )
            }
            LaunchedEffect(previewView) {
                val provider = ProcessCameraProvider.getInstance(context).get()
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build().also { it.setAnalyzer(ContextCompat.getMainExecutor(context), analyzer) }
                provider.unbindAll()
                provider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analysis,
                )
            }
            AndroidView(
                factory = { previewView },
                modifier = Modifier.fillMaxWidth().height(220.dp),
            )
            Text(
                "Point at a sealed product's barcode, or enter it below.",
                style = MaterialTheme.typography.bodySmall,
            )
        } else {
            Text("Camera permission not granted — manual entry and search still work.")
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = manualUpc,
                onValueChange = { manualUpc = it },
                label = { Text("Barcode (UPC)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
                singleLine = true,
            )
            Button(
                onClick = {
                    if (manualUpc.isNotBlank()) {
                        onUpc(manualUpc)
                        manualUpc = ""
                    }
                },
                modifier = Modifier.padding(top = 8.dp),
            ) { Text("Look up") }
        }

        note?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        if (pendingUpc != null) {
            Text(
                "Teaching mode: the next product you add from search will be linked to barcode $pendingUpc.",
                style = MaterialTheme.typography.bodySmall,
            )
        }

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Search the catalog (e.g. “Nauctis Collector”)") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        if (results.isNotEmpty()) {
            LazyColumn(Modifier.height(150.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(results, key = { it.uuid }) { product ->
                    Card(Modifier.fillMaxWidth().clickable { onPickSearchResult(product) }) {
                        Column(Modifier.padding(8.dp)) {
                            Text(product.name, fontWeight = FontWeight.Bold)
                            Text(
                                "${product.setName ?: ""} · market ${money(product.price)}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Row(
                Modifier.padding(12.dp).fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Sealed inventory", fontWeight = FontWeight.Bold)
                Text(
                    "${inventory.sumOf { it.qty }} items · " +
                        money(inventory.sumOf { (sealedVm.currentPrice(it) ?: 0.0) * it.qty })
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    val cat = catalog ?: return@OutlinedButton
                    val file = File(context.cacheDir, "sealed-inventory.csv")
                    file.writeText(CsvExport.build(inventory, cat))
                    val uri = FileProvider.getUriForFile(
                        context, "${context.packageName}.fileprovider", file,
                    )
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/csv"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(intent, "Export sealed inventory"))
                },
                enabled = inventory.isNotEmpty() && catalog != null,
            ) { Text("Export CSV") }
        }

        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(inventory, key = { it.id }) { entry ->
                Card(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(entry.name, fontWeight = FontWeight.Bold)
                            Text(
                                "${entry.setName ?: ""} · market ${money(sealedVm.currentPrice(entry))}" +
                                    (entry.paidPrice?.let { " · paid ${money(it)}" } ?: "") +
                                    (entry.location?.let { " · $it" } ?: ""),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = { sealedVm.changeQty(entry.id, -1) }) { Text("−") }
                                Text("${entry.qty}", Modifier.padding(top = 10.dp))
                                TextButton(onClick = { sealedVm.changeQty(entry.id, +1) }) { Text("+") }
                                TextButton(onClick = { sealedVm.removeEntry(entry.id) }) { Text("Remove") }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------
// Sealed confirm-add sheet
// ---------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SealedAddSheet(
    pa: SealedPendingAdd,
    onDismiss: () -> Unit,
    onConfirm: (qty: Int, paid: Double?, location: String?) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var qty by remember(pa.product.uuid) { mutableStateOf(1) }
    var paidText by remember(pa.product.uuid) { mutableStateOf("") }
    var location by remember(pa.product.uuid) { mutableStateOf("") }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(pa.note, style = MaterialTheme.typography.bodySmall)
            Text(
                pa.product.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "${pa.product.setName ?: ""} · market ${money(pa.product.price)}",
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Qty: ")
                TextButton(onClick = { if (qty > 1) qty-- }) { Text("−") }
                Text("$qty")
                TextButton(onClick = { qty++ }) { Text("+") }
            }
            OutlinedTextField(
                value = paidText,
                onValueChange = { paidText = it },
                label = { Text("Paid price each (optional)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            OutlinedTextField(
                value = location,
                onValueChange = { location = it },
                label = { Text("Location (optional)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        onConfirm(qty, paidText.toDoubleOrNull(), location.ifBlank { null })
                    },
                    modifier = Modifier.weight(1f),
                ) { Text("Add to inventory") }
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                    Text("Cancel")
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}
