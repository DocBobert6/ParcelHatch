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
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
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
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Gate 1: Files flow + Hatch Steel UI (spec §13). One activity, two
 * surfaces — home and the install sheet. VIEW / INSTALL_PACKAGE intents
 * (and the in-app picker) stage the APK to private cache at once,
 * inspect it, and install through the Gate 0 native Shevery UserService
 * path, unchanged: argument arrays, streamed bytes, never `-i`.
 */
class MainActivity : ComponentActivity() {

    private var status by mutableStateOf(BackendStatus.CHECKING)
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

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        runCatching { SheveryPrivilege.addBinderReceivedListenerSticky(binderListener) }
        runCatching { SheveryPrivilege.addPermissionResultListener(permissionListener) }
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

    private fun sheveryInstalled(): Boolean = try {
        packageManager.getPackageInfo(SHEVERY_PACKAGE, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    private fun refreshStatus() {
        if (!sheveryInstalled()) {
            status = BackendStatus.NOT_INSTALLED
            statusDetail = "Shevery is not installed on this phone. " +
                "ParcelHatch pairs with Shevery to install APKs."
            return
        }
        lifecycleScope.launch(Dispatchers.IO) {
            val (next, detail) = try {
                runCatching { SheveryPrivilege.connectFast(applicationContext) }
                val snapshot = SheveryPrivilege.snapshot()
                when {
                    !snapshot.isReady() -> BackendStatus.NOT_RUNNING to
                        "Shevery is installed but not running. Open Shevery, " +
                        "start it, then come back. After a reboot Shevery " +
                        "needs starting again."
                    snapshot.protocol in 1 until MIN_PROTOCOL -> BackendStatus.TOO_OLD to
                        "Shevery needs updating for native pairing " +
                        "(protocol ${snapshot.protocol}, need $MIN_PROTOCOL+)."
                    SheveryPrivilege.isGranted() -> BackendStatus.READY to
                        "Paired with Shevery. Server UID ${snapshot.uid}, " +
                        "protocol ${snapshot.protocol}.${snapshot.patch}."
                    else -> BackendStatus.NOT_GRANTED to
                        "Shevery is running but has not granted ParcelHatch " +
                        "access yet. Tap Pair with Shevery."
                }
            } catch (t: Throwable) {
                BackendStatus.ERROR to "Could not talk to Shevery: $t"
            }
            withContext(Dispatchers.Main) {
                status = next
                statusDetail = detail
            }
        }
    }

    private fun pairWithShevery() {
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching { SheveryPrivilege.connectFast(applicationContext) }
            val error = runCatching {
                SheveryPrivilege.requestPermission(REQUEST_CODE_PAIR)
            }.exceptionOrNull()
            if (error != null) {
                withContext(Dispatchers.Main) {
                    statusDetail = "Pair request failed: $error"
                }
            }
        }
    }

    private fun openShevery() {
        val intent = packageManager.getLaunchIntentForPackage(SHEVERY_PACKAGE)
        if (intent != null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { startActivity(intent) }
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
        if (size <= 0L || !staged.exists() || sheetPhase == SheetPhase.INSTALLING) return
        sheetPhase = SheetPhase.INSTALLING
        writtenBytes = 0L
        totalBytes = size
        failureText = ""
        rawOutput = ""
        lifecycleScope.launch(Dispatchers.IO) {
            val outcome = try {
                val snapshot = SheveryPrivilege.snapshot()
                if (snapshot.supportedCapabilities != 0 &&
                    !SheveryPrivilege.hasCapability(SheveryApiConstants.CAP_USER_SERVICE)
                ) {
                    throw IllegalStateException(
                        "Shevery has not granted the UserService capability " +
                            "to ParcelHatch. Re-pair in Shevery and try again."
                    )
                }
                val service = bindInstallService()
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
                    unbindInstallService()
                }
            } catch (t: Throwable) {
                ("FAILURE\n$t" to -1)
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
                        statusDetail = "Installed through Shevery (service UID $serviceUid)."
                    }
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

    private suspend fun bindInstallService(): IInstallService {
        val deferred = CompletableDeferred<IInstallService>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder?) {
                val service = binder?.let { IInstallService.Stub.asInterface(it) }
                if (service != null) {
                    deferred.complete(service)
                } else {
                    deferred.completeExceptionally(
                        IllegalStateException("Shevery returned an invalid service binder.")
                    )
                }
            }

            override fun onServiceDisconnected(name: ComponentName) {
                if (!deferred.isCompleted) {
                    deferred.completeExceptionally(
                        IllegalStateException("Install service disconnected before binding.")
                    )
                }
            }
        }
        installConnection = connection
        val args = SheveryPrivilege.UserServiceArgs(
            ComponentName(packageName, InstallUserService::class.java.name)
        )
            .daemon(false)
            .tag(USER_SERVICE_TAG)
            .processNameSuffix("install")
            .version(BuildConfig.VERSION_CODE)
        SheveryPrivilege.bindUserService(args, connection)
        return withTimeout(BIND_TIMEOUT_MS) { deferred.await() }
    }

    private fun unbindInstallService() {
        val connection = installConnection ?: return
        installConnection = null
        val args = SheveryPrivilege.UserServiceArgs(
            ComponentName(packageName, InstallUserService::class.java.name)
        ).tag(USER_SERVICE_TAG)
        runCatching { SheveryPrivilege.unbindUserService(args, connection, true) }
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
        val dark = isSystemInDarkTheme()
        val palette = if (dark) HatchDark else HatchLight
        val view = LocalView.current
        SideEffect {
            val window = (view.context as ComponentActivity).window
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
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
        Box(
            Modifier
                .fillMaxSize()
                .background(palette.background),
        ) {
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
                        status = status,
                        statusDetail = statusDetail,
                        writtenBytes = writtenBytes,
                        totalBytes = totalBytes,
                        failureText = failureText,
                        rawOutput = rawOutput,
                        canOpenApp = canOpenApp,
                        onPair = { pairWithShevery() },
                        onOpenShevery = { openShevery() },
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
                        status = status,
                        statusDetail = statusDetail,
                        busy = homeBusy,
                        onPair = { pairWithShevery() },
                        onOpenShevery = { openShevery() },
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
        const val REQUEST_CODE_PAIR = 1001
        const val USER_SERVICE_TAG = "parcelhatch-install"
        const val BIND_TIMEOUT_MS = 30_000L
        const val FREE_SPACE_MARGIN = 64L * 1024 * 1024
        const val MIN_PROTOCOL = 10
    }
}
