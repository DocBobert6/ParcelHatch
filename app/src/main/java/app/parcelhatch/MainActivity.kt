package app.parcelhatch

import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.provider.OpenableColumns
import android.view.HapticFeedbackConstants
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.hamondev.shevery.api.SheveryApiConstants
import com.hamondev.shevery.api.SheveryPrivilege
import rikka.shizuku.Shizuku
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Gate 2: backend states (spec §4, §13). One activity, two surfaces —
 * home and the install sheet. Shevery native is the primary pairing,
 * Shizuku legacy the secondary; selection is automatic (granted beats
 * ungranted, Shevery wins ties) and the user never chooses. Both
 * backends bind the same narrow InstallUserService: argument arrays,
 * streamed bytes, never `-i`. A backend that dies mid-install fails
 * honestly; nothing silently retries on the other backend.
 */
class MainActivity : ComponentActivity() {

    private var decision by mutableStateOf(BackendDecision(BackendStatus.CHECKING))
    private var statusDetail by mutableStateOf("")
    private var sheetOpen by mutableStateOf(false)
    private var sheetPhase by mutableStateOf(SheetPhase.READING)
    private var candidate by mutableStateOf<CandidateInfo?>(null)
    private var sheetFileName by mutableStateOf("")
    private var writtenBytes by mutableLongStateOf(0L)
    private var totalBytes by mutableLongStateOf(0L)
    private var failureText by mutableStateOf("")
    private var rawOutput by mutableStateOf("")
    private var canOpenApp by mutableStateOf(false)
    private var homeBusy by mutableStateOf(false)

    private var stagedFile: File? = null
    private var stagedSize: Long = 0L
    private var fromIntent: Boolean = false
    private var installConnection: ServiceConnection? = null

    private val binderListener = SheveryPrivilege.OnBinderReceivedListener { refreshStatus() }
    private val permissionListener =
        SheveryPrivilege.OnPermissionResultListener { _, _ -> refreshStatus() }
    private val shizukuBinderListener = Shizuku.OnBinderReceivedListener { refreshStatus() }
    private val shizukuDeadListener = Shizuku.OnBinderDeadListener { refreshStatus() }
    private val shizukuPermissionListener =
        Shizuku.OnRequestPermissionResultListener { _, _ -> refreshStatus() }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        runCatching { SheveryPrivilege.addBinderReceivedListenerSticky(binderListener) }
        runCatching { SheveryPrivilege.addPermissionResultListener(permissionListener) }
        runCatching { Shizuku.addBinderReceivedListenerSticky(shizukuBinderListener) }
        runCatching { Shizuku.addBinderDeadListener(shizukuDeadListener) }
        runCatching { Shizuku.addRequestPermissionResultListener(shizukuPermissionListener) }
        sweepStagedLeftovers()
        setContent { ParcelHatchApp() }
        handleInstallIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleInstallIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    override fun onDestroy() {
        runCatching { SheveryPrivilege.removeBinderReceivedListener(binderListener) }
        runCatching { SheveryPrivilege.removePermissionResultListener(permissionListener) }
        runCatching { Shizuku.removeBinderReceivedListener(shizukuBinderListener) }
        runCatching { Shizuku.removeBinderDeadListener(shizukuDeadListener) }
        runCatching { Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener) }
        super.onDestroy()
    }

    /** VIEW / INSTALL_PACKAGE with a data URI opens the sheet directly. */
    private fun handleInstallIntent(intent: Intent?) {
        if (intent == null) return
        val action = intent.action
        if (action != Intent.ACTION_VIEW && action != Intent.ACTION_INSTALL_PACKAGE) return
        val uri = intent.data ?: return
        // One install at a time: never interleave sessions (spec §6.2).
        if (sheetPhase == SheetPhase.INSTALLING && sheetOpen) return
        fromIntent = true
        openSheetFor(uri)
    }

    private fun packageInstalled(packageName: String): Boolean = try {
        packageManager.getPackageInfo(packageName, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    /**
     * Probe both backends through the unified client. The pinned Shevery
     * artifacts bundle the legacy rikka.shizuku client, and both channels
     * feed one SheveryPrivilege state: `snapshot.legacy` says whether the
     * live link arrived natively (.shevery provider) or through the
     * legacy route (.shizuku provider, delivered by real Shizuku or
     * incidentally by Shevery Compatibility Stubs — never required,
     * never suggested). Attributing by pingBinder alone would call a
     * native Shevery link "Shizuku", so attribution is by channel plus
     * installed packages.
     */
    private fun probeBackends(): BackendProbe {
        val sheveryInstalled = packageInstalled(SHEVERY_PACKAGE)
        val shizukuInstalled = packageInstalled(SHIZUKU_PACKAGE)
        return try {
            runCatching { SheveryPrivilege.connectFast(applicationContext) }
            val snapshot = SheveryPrivilege.snapshot()
            val granted = snapshot.isReady() &&
                runCatching { SheveryPrivilege.isGranted() }.getOrDefault(false)
            val shevery = when {
                snapshot.isReady() && !snapshot.legacy -> when {
                    snapshot.protocol in 1 until MIN_PROTOCOL -> BackendState.TOO_OLD
                    granted -> BackendState.GRANTED
                    else -> BackendState.NOT_GRANTED
                }
                sheveryInstalled -> BackendState.NOT_RUNNING
                else -> BackendState.ABSENT
            }
            val shizuku = when {
                snapshot.isReady() && snapshot.legacy -> when {
                    snapshot.protocol in 1 until MIN_SHIZUKU_VERSION ->
                        BackendState.TOO_OLD
                    granted -> BackendState.GRANTED
                    else -> BackendState.NOT_GRANTED
                }
                shizukuInstalled -> BackendState.NOT_RUNNING
                else -> BackendState.ABSENT
            }
            BackendProbe(
                shevery = shevery,
                shizuku = shizuku,
                sheveryDetail = when {
                    shevery == BackendState.GRANTED ->
                        "Paired with Shevery. Server UID ${snapshot.uid}, " +
                            "protocol ${snapshot.protocol}.${snapshot.patch}."
                    shevery == BackendState.TOO_OLD ->
                        "Shevery needs updating for native pairing " +
                            "(protocol ${snapshot.protocol}, need " +
                            "$MIN_PROTOCOL+). ParcelHatch never asks you " +
                            "to enable Compatibility Stubs instead."
                    else -> null
                },
                shizukuDetail = if (shizuku == BackendState.GRANTED) {
                    "Paired with Shizuku. Server UID ${snapshot.uid}."
                } else {
                    null
                },
            )
        } catch (_: Throwable) {
            BackendProbe(
                shevery = if (sheveryInstalled) BackendState.ERROR else BackendState.ABSENT,
                shizuku = if (shizukuInstalled) BackendState.ERROR else BackendState.ABSENT,
                sheveryDetail = null,
                shizukuDetail = null,
            )
        }
    }

    private data class BackendProbe(
        val shevery: BackendState,
        val shizuku: BackendState,
        val sheveryDetail: String?,
        val shizukuDetail: String?,
    )

    private fun refreshStatus() {
        lifecycleScope.launch(Dispatchers.IO) {
            val probe = probeBackends()
            val (shevery, shizuku) = probe.shevery to probe.shizuku
            val (sheveryDetail, shizukuDetail) =
                probe.sheveryDetail to probe.shizukuDetail
            val next = BackendSelection.select(shevery, shizuku)
            val detail = when (next.status) {
                BackendStatus.READY_SHEVERY -> sheveryDetail
                    ?: BackendSelection.guidance(next, shevery, shizuku)
                BackendStatus.READY_SHIZUKU -> {
                    val base = shizukuDetail
                        ?: BackendSelection.guidance(next, shevery, shizuku)
                    val note = BackendSelection.guidance(next, shevery, shizuku)
                    if (note == "Paired with Shizuku.") {
                        base
                    } else {
                        base + " " + note.removePrefix("Paired with Shizuku. ")
                    }
                }
                BackendStatus.SHEVERY_TOO_OLD -> sheveryDetail
                    ?: BackendSelection.guidance(next, shevery, shizuku)
                else -> BackendSelection.guidance(next, shevery, shizuku)
            }
            withContext(Dispatchers.Main) {
                decision = next
                statusDetail = detail
            }
        }
    }

    private fun pairWith(backend: BackendKind) {
        when (backend) {
            BackendKind.SHEVERY -> lifecycleScope.launch(Dispatchers.IO) {
                runCatching { SheveryPrivilege.connectFast(applicationContext) }
                val error = runCatching {
                    SheveryPrivilege.requestPermission(REQUEST_CODE_PAIR)
                }.exceptionOrNull()
                if (error != null) {
                    withContext(Dispatchers.Main) {
                        statusDetail = "Pair request to Shevery failed: $error"
                    }
                }
            }
            BackendKind.SHIZUKU -> lifecycleScope.launch(Dispatchers.IO) {
                val rationale = runCatching {
                    Shizuku.shouldShowRequestPermissionRationale()
                }.getOrDefault(false)
                if (rationale) {
                    withContext(Dispatchers.Main) {
                        statusDetail = "Shizuku was told not to ask again. " +
                            "Open Shizuku and grant ParcelHatch there, " +
                            "then come back."
                    }
                } else {
                    val error = runCatching {
                        Shizuku.requestPermission(REQUEST_CODE_PAIR)
                    }.exceptionOrNull()
                    if (error != null) {
                        withContext(Dispatchers.Main) {
                            statusDetail = "Pair request to Shizuku failed: $error"
                        }
                    }
                }
            }
        }
    }

    private fun openBackend(backend: BackendKind) {
        val pkg = when (backend) {
            BackendKind.SHEVERY -> SHEVERY_PACKAGE
            BackendKind.SHIZUKU -> SHIZUKU_PACKAGE
        }
        val intent = packageManager.getLaunchIntentForPackage(pkg)
        if (intent != null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { startActivity(intent) }
        } else {
            statusDetail = "${backend.displayName} could not be opened from here."
        }
    }

    /** Neither present: store first, browser fallback (spec §3.1 amended
     *  by Robert's Gate 2 direction: get-actions, Shevery primary). */
    private fun getBackend(backend: BackendKind) {
        val pkg = when (backend) {
            BackendKind.SHEVERY -> SHEVERY_PACKAGE
            BackendKind.SHIZUKU -> SHIZUKU_PACKAGE
        }
        val web = when (backend) {
            BackendKind.SHEVERY -> "https://github.com/HmnDev-Tech/shevery"
            BackendKind.SHIZUKU -> "https://shizuku.rikka.app/download/"
        }
        val store = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val opened = runCatching { startActivity(store) }.isSuccess
        if (!opened) {
            val browser = Intent(Intent.ACTION_VIEW, Uri.parse(web))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { startActivity(browser) }
        }
    }

    private fun sweepStagedLeftovers() {
        lifecycleScope.launch(Dispatchers.IO) {
            val dir = File(cacheDir, "staged")
            val cutoff = System.currentTimeMillis() - 60 * 60 * 1000L
            dir.listFiles()?.forEach { file ->
                if (file.lastModified() < cutoff && file != stagedFile) file.delete()
            }
        }
    }

    /** Copy the URI to private cache at once, then inspect (spec §3.3). */
    private fun openSheetFor(uri: Uri) {
        sheetOpen = true
        sheetPhase = SheetPhase.READING
        candidate = null
        failureText = ""
        rawOutput = ""
        canOpenApp = false
        writtenBytes = 0L
        homeBusy = true
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val name = queryDisplayName(uri) ?: "package.apk"
                val declaredSize = querySize(uri)
                if (declaredSize > 0) {
                    val free = StatFs(cacheDir.path).availableBytes
                    if (free < declaredSize + FREE_SPACE_MARGIN) {
                        throw IllegalStateException(
                            "Not enough free space to stage this APK " +
                                "(${formatBytes(declaredSize)} needed)."
                        )
                    }
                }
                val dir = File(cacheDir, "staged").apply { mkdirs() }
                dir.listFiles()?.forEach { it.delete() }
                val staged = File(dir, "staged.apk")
                var total = 0L
                val input = contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("Could not open the file.")
                input.use { stream ->
                    staged.outputStream().use { out ->
                        val buffer = ByteArray(256 * 1024)
                        while (true) {
                            val read = stream.read(buffer)
                            if (read < 0) break
                            out.write(buffer, 0, read)
                            total += read
                        }
                    }
                }
                val inspected = inspectApk(staged, name, total)
                withContext(Dispatchers.Main) {
                    stagedFile = staged
                    stagedSize = total
                    totalBytes = total
                    sheetFileName = name
                    homeBusy = false
                    if (inspected == null) {
                        sheetPhase = SheetPhase.INVALID
                    } else {
                        candidate = inspected
                        sheetPhase = SheetPhase.READY
                    }
                }
            } catch (t: Throwable) {
                withContext(Dispatchers.Main) {
                    homeBusy = false
                    sheetFileName = queryDisplayName(uri) ?: ""
                    failureText = "Could not read the file: ${t.message ?: t}"
                    rawOutput = t.toString()
                    sheetPhase = SheetPhase.FAILURE
                }
            }
        }
    }

    /**
     * Basic inspection only (Gate 1): label, icon, package, version, size,
     * and an installed-version comparison when the installed package is
     * visible. No downgrade/signature/split claims — Gate 3 owns those.
     */
    private fun inspectApk(staged: File, fileName: String, size: Long): CandidateInfo? {
        val archive = packageManager.getPackageArchiveInfo(staged.path, 0) ?: return null
        val appInfo = archive.applicationInfo ?: return null
        appInfo.sourceDir = staged.path
        appInfo.publicSourceDir = staged.path
        val label = runCatching { appInfo.loadLabel(packageManager).toString() }
            .getOrDefault(archive.packageName)
        val icon = runCatching { appInfo.loadIcon(packageManager) }.getOrNull()
            ?.let { drawableToBitmap(it) }
        val installed: PackageInfo? = try {
            packageManager.getPackageInfo(archive.packageName, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
        return CandidateInfo(
            label = label,
            packageName = archive.packageName,
            versionName = archive.versionName ?: "—",
            versionCode = archive.longVersionCode,
            sizeBytes = size,
            fileName = fileName,
            icon = icon,
            installedStatus = InstalledComparison.compare(
                archive.longVersionCode,
                installed?.longVersionCode,
            ),
            installedVersionName = installed?.versionName,
        )
    }

    private fun drawableToBitmap(drawable: Drawable): Bitmap {
        val width = drawable.intrinsicWidth.takeIf { it > 0 } ?: 144
        val height = drawable.intrinsicHeight.takeIf { it > 0 } ?: 144
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bitmap
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    }.getOrNull()

    private fun querySize(uri: Uri): Long = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else -1L
            } ?: -1L
    }.getOrDefault(-1L)

    private fun installStaged() {
        val staged = stagedFile ?: return
        val size = stagedSize
        // The backend is chosen once, here, by the automatic selection.
        // If it dies mid-install the install fails honestly; it never
        // silently retries on the other backend (spec §4).
        val backend = decision.activeBackend ?: return
        if (size <= 0L || !staged.exists() || sheetPhase == SheetPhase.INSTALLING) return
        sheetPhase = SheetPhase.INSTALLING
        writtenBytes = 0L
        totalBytes = size
        failureText = ""
        rawOutput = ""
        lifecycleScope.launch(Dispatchers.IO) {
            val outcome = try {
                if (backend == BackendKind.SHEVERY) {
                    val snapshot = SheveryPrivilege.snapshot()
                    if (snapshot.supportedCapabilities != 0 &&
                        !SheveryPrivilege.hasCapability(SheveryApiConstants.CAP_USER_SERVICE)
                    ) {
                        throw IllegalStateException(
                            "Shevery has not granted the UserService capability " +
                                "to ParcelHatch. Re-pair in Shevery and try again."
                        )
                    }
                }
                val service = bindInstallService(backend)
                try {
                    val progress = object : IInstallProgress.Stub() {
                        override fun onProgress(written: Long, total: Long) {
                            lifecycleScope.launch(Dispatchers.Main) {
                                writtenBytes = written
                                totalBytes = total
                            }
                        }
                    }
                    val pfd = ParcelFileDescriptor.open(
                        staged,
                        ParcelFileDescriptor.MODE_READ_ONLY,
                    )
                    val raw = service.install(pfd, size, progress)
                    val serviceUid = runCatching { service.uid() }.getOrDefault(-1)
                    raw to serviceUid
                } finally {
                    unbindInstallService(backend)
                }
            } catch (t: Throwable) {
                // Backend died / grant revoked / bind refused: name the
                // backend, keep the raw error in Details, offer retry by
                // user tap only (spec §4, §11).
                ("BACKEND_DIED\n$t" to -1)
            }
            withContext(Dispatchers.Main) {
                val (raw, serviceUid) = outcome
                val body = raw.substringAfter('\n', raw)
                if (raw.startsWith("SUCCESS")) {
                    writtenBytes = size
                    sheetPhase = SheetPhase.SUCCESS
                    rawOutput = body
                    val pkg = candidate?.packageName
                    canOpenApp = pkg != null &&
                        packageManager.getLaunchIntentForPackage(pkg) != null
                    // Receipt keeps the identity; the staged copy goes.
                    stagedFile?.delete()
                    stagedFile = null
                    if (serviceUid >= 0) {
                        statusDetail = "Installed through ${backend.displayName} (service UID $serviceUid)."
                    }
                } else if (raw.startsWith("BACKEND_DIED")) {
                    failureText = "${backend.displayName} stopped or revoked " +
                        "access during the install, so nothing was " +
                        "installed. Check ${backend.displayName} is " +
                        "running and has granted ParcelHatch, then try again."
                    rawOutput = body
                    sheetPhase = SheetPhase.FAILURE
                } else {
                    val code = InstallPolicy.parseFailureCode(body)
                    failureText = FailureTaxonomy.plainEnglish(code)
                    rawOutput = body
                    sheetPhase = SheetPhase.FAILURE
                }
                refreshStatus()
            }
        }
    }

    private suspend fun bindInstallService(backend: BackendKind): IInstallService {
        val deferred = CompletableDeferred<IInstallService>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder?) {
                val service = binder?.let { IInstallService.Stub.asInterface(it) }
                if (service != null) {
                    deferred.complete(service)
                } else {
                    deferred.completeExceptionally(
                        IllegalStateException(
                            "${backend.displayName} returned an invalid service binder."
                        )
                    )
                }
            }

            override fun onServiceDisconnected(name: ComponentName) {
                if (!deferred.isCompleted) {
                    deferred.completeExceptionally(
                        IllegalStateException(
                            "Install service disconnected before binding."
                        )
                    )
                }
            }
        }
        installConnection = connection
        when (backend) {
            BackendKind.SHEVERY -> {
                val args = SheveryPrivilege.UserServiceArgs(
                    ComponentName(packageName, InstallUserService::class.java.name)
                )
                    .daemon(false)
                    .tag(USER_SERVICE_TAG)
                    .processNameSuffix("install")
                    .version(BuildConfig.VERSION_CODE)
                SheveryPrivilege.bindUserService(args, connection)
            }
            BackendKind.SHIZUKU -> {
                val args = Shizuku.UserServiceArgs(
                    ComponentName(packageName, InstallUserService::class.java.name)
                )
                    .daemon(false)
                    .tag(USER_SERVICE_TAG)
                    .processNameSuffix("install")
                    .version(BuildConfig.VERSION_CODE)
                Shizuku.bindUserService(args, connection)
            }
        }
        return withTimeout(BIND_TIMEOUT_MS) { deferred.await() }
    }

    private fun unbindInstallService(backend: BackendKind) {
        val connection = installConnection ?: return
        installConnection = null
        when (backend) {
            BackendKind.SHEVERY -> {
                val args = SheveryPrivilege.UserServiceArgs(
                    ComponentName(packageName, InstallUserService::class.java.name)
                ).tag(USER_SERVICE_TAG)
                runCatching { SheveryPrivilege.unbindUserService(args, connection, true) }
            }
            BackendKind.SHIZUKU -> {
                val args = Shizuku.UserServiceArgs(
                    ComponentName(packageName, InstallUserService::class.java.name)
                ).tag(USER_SERVICE_TAG)
                runCatching { Shizuku.unbindUserService(args, connection, true) }
            }
        }
    }

    private fun closeSheet() {
        if (sheetPhase == SheetPhase.INSTALLING) return
        stagedFile?.delete()
        stagedFile = null
        sheetOpen = false
        sheetPhase = SheetPhase.READING
        candidate = null
        if (fromIntent) {
            fromIntent = false
            finish()
        }
    }

    private fun openInstalledApp() {
        val pkg = candidate?.packageName ?: return
        val intent = packageManager.getLaunchIntentForPackage(pkg) ?: return
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(intent) }
    }

    @Composable
    private fun ParcelHatchApp() {
        // One theme only (Robert, 2026-12-30): dark gunmetal Depthform.
        val palette = HatchGunmetal
        val view = LocalView.current
        SideEffect {
            val window = (view.context as ComponentActivity).window
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = false
            controller.isAppearanceLightNavigationBars = false
        }
        val picker = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument()
        ) { uri ->
            if (uri != null) {
                fromIntent = false
                openSheetFor(uri)
            }
        }
        BackHandler(enabled = sheetOpen) { closeSheet() }
        GunmetalGround(palette) {
            Box(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    // Edge-to-edge with designed insets: content clears the
                    // status and navigation bars (Gate 0 overlap defect).
                    .padding(
                        start = 20.dp,
                        end = 20.dp,
                        top = 20.dp,
                        bottom = 20.dp,
                    )
                    .windowInsetsPadding(WindowInsets.systemBars),
            ) {
                if (sheetOpen) {
                    SheetScreen(
                        palette = palette,
                        phase = sheetPhase,
                        candidate = candidate,
                        fileName = sheetFileName,
                        decision = decision,
                        statusDetail = statusDetail,
                        writtenBytes = writtenBytes,
                        totalBytes = totalBytes,
                        failureText = failureText,
                        rawOutput = rawOutput,
                        canOpenApp = canOpenApp,
                        onPair = { pairWith(it) },
                        onOpenBackend = { openBackend(it) },
                        onGetBackend = { getBackend(it) },
                        onInstall = {
                            view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                            installStaged()
                        },
                        onOpenApp = { openInstalledApp() },
                        onDone = { closeSheet() },
                    )
                } else {
                    HomeScreen(
                        palette = palette,
                        decision = decision,
                        statusDetail = statusDetail,
                        busy = homeBusy,
                        onPair = { pairWith(it) },
                        onOpenBackend = { openBackend(it) },
                        onGetBackend = { getBackend(it) },
                        onRefresh = { refreshStatus() },
                        onChooseApk = {
                            picker.launch(
                                arrayOf(
                                    "application/vnd.android.package-archive",
                                    "application/octet-stream",
                                )
                            )
                        },
                    )
                }
            }
        }
    }

    private companion object {
        const val SHEVERY_PACKAGE = "com.hamondev.shevery"
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        const val REQUEST_CODE_PAIR = 1001
        const val USER_SERVICE_TAG = "parcelhatch-install"
        const val BIND_TIMEOUT_MS = 30_000L
        const val FREE_SPACE_MARGIN = 64L * 1024 * 1024
        const val MIN_PROTOCOL = 10
        const val MIN_SHIZUKU_VERSION = 11
    }
}
