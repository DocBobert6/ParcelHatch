package app.parcelhatch

import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
 * Gate 0 minimal screen (spec §13): Shevery status, Choose APK, Install,
 * plain result plus raw pm output. No Depthform polish yet; that is Gate 5.
 */
class MainActivity : ComponentActivity() {

    private enum class Status {
        CHECKING, NOT_INSTALLED, NOT_RUNNING, NOT_GRANTED, READY, TOO_OLD, ERROR
    }

    private var status by mutableStateOf(Status.CHECKING)
    private var statusDetail by mutableStateOf("")
    private var pickedName by mutableStateOf<String?>(null)
    private var pickedSize by mutableStateOf(0L)
    private var stagedFile: File? = null
    private var busy by mutableStateOf(false)
    private var resultText by mutableStateOf("")

    private val binderListener = SheveryPrivilege.OnBinderReceivedListener { refreshStatus() }
    private val permissionListener =
        SheveryPrivilege.OnPermissionResultListener { _, _ -> refreshStatus() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching { SheveryPrivilege.addBinderReceivedListenerSticky(binderListener) }
        runCatching { SheveryPrivilege.addPermissionResultListener(permissionListener) }
        setContent { ParcelHatchScreen() }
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

    private fun sheveryInstalled(): Boolean = try {
        packageManager.getPackageInfo(SHEVERY_PACKAGE, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    private fun refreshStatus() {
        if (!sheveryInstalled()) {
            status = Status.NOT_INSTALLED
            statusDetail = "Shevery is not installed on this phone. " +
                "ParcelHatch pairs with Shevery to install APKs."
            return
        }
        lifecycleScope.launch(Dispatchers.IO) {
            val (next, detail) = try {
                // Synchronous IPC stays off the main thread (SDK guidance).
                runCatching { SheveryPrivilege.connectFast(applicationContext) }
                val snapshot = SheveryPrivilege.snapshot()
                when {
                    !snapshot.isReady() -> Status.NOT_RUNNING to
                        "Shevery is installed but not running. Open Shevery, " +
                        "start it, then come back. After a reboot Shevery " +
                        "needs starting again."
                    snapshot.protocol in 1 until MIN_PROTOCOL -> Status.TOO_OLD to
                        "Shevery needs updating for native pairing " +
                        "(protocol ${snapshot.protocol}, need $MIN_PROTOCOL+)."
                    SheveryPrivilege.isGranted() -> Status.READY to
                        "Paired with Shevery. Server UID ${snapshot.uid}, " +
                        "protocol ${snapshot.protocol}.${snapshot.patch}."
                    else -> Status.NOT_GRANTED to
                        "Shevery is running but has not granted ParcelHatch " +
                        "access yet. Tap Pair with Shevery."
                }
            } catch (t: Throwable) {
                Status.ERROR to "Could not talk to Shevery: $t"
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
            withContext(Dispatchers.Main) {
                if (error != null) {
                    resultText = "Pair request failed: $error"
                }
            }
            // The permission listener refreshes status on the result.
        }
    }

    private fun openShevery() {
        val intent = packageManager.getLaunchIntentForPackage(SHEVERY_PACKAGE)
        if (intent != null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { startActivity(intent) }
        }
    }

    private fun stagePickedApk(uri: Uri) {
        busy = true
        resultText = ""
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val name = queryDisplayName(uri) ?: "picked.apk"
                val dir = File(cacheDir, "staged").apply { mkdirs() }
                dir.listFiles()?.forEach { it.delete() }
                val staged = File(dir, "staged.apk")
                var total = 0L
                val input = contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("Could not open the picked file.")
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
                withContext(Dispatchers.Main) {
                    stagedFile = staged
                    pickedName = name
                    pickedSize = total
                    busy = false
                }
            } catch (t: Throwable) {
                withContext(Dispatchers.Main) {
                    busy = false
                    resultText = "Could not read the picked file: $t"
                }
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String? =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }

    private fun installPicked() {
        val staged = stagedFile ?: return
        val size = pickedSize
        if (size <= 0L || !staged.exists()) {
            resultText = "Pick an APK first."
            return
        }
        busy = true
        resultText = "Installing…"
        lifecycleScope.launch(Dispatchers.IO) {
            val outcome = try {
                // Capability check before binding (spec §5.3). Older servers
                // that do not report capabilities (supported mask 0) are not
                // blocked on an unknown; the server still enforces access.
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
                    val pfd = ParcelFileDescriptor.open(
                        staged,
                        ParcelFileDescriptor.MODE_READ_ONLY,
                    )
                    val raw = service.install(pfd, size)
                    val serviceUid = runCatching { service.uid() }.getOrDefault(-1)
                    raw to serviceUid
                } finally {
                    unbindInstallService()
                }
            } catch (t: Throwable) {
                ("FAILURE\n$t" to -1)
            }
            withContext(Dispatchers.Main) {
                busy = false
                val (raw, serviceUid) = outcome
                val body = raw.substringAfter('\n', raw)
                resultText = if (raw.startsWith("SUCCESS")) {
                    "Installed. The parcel went through the hatch" +
                        (if (serviceUid >= 0) " (service UID $serviceUid)." else ".") +
                        "\n\n$body"
                } else {
                    val code = InstallPolicy.parseFailureCode(body)
                    FailureTaxonomy.plainEnglish(code) +
                        "\n\nRaw output:\n$body"
                }
                refreshStatus()
            }
        }
    }

    private var installConnection: ServiceConnection? = null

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

    @Composable
    private fun ParcelHatchScreen() {
        val dark = isSystemInDarkTheme()
        val scheme = if (dark) {
            darkColorScheme(
                primary = Color(0xFFE3A63B),
                background = Color(0xFF141518),
                surface = Color(0xFF1E2025),
                onBackground = Color(0xFFF0EBDD),
                onSurface = Color(0xFFF0EBDD),
            )
        } else {
            lightColorScheme(
                primary = Color(0xFFB96F00),
                background = Color(0xFFF5F1E8),
                surface = Color(0xFFFFFCF4),
                onBackground = Color(0xFF23262C),
                onSurface = Color(0xFF23262C),
            )
        }
        MaterialTheme(colorScheme = scheme) {
            val picker = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri -> if (uri != null) stagePickedApk(uri) }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    "ParcelHatch",
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    "Gate 0 native proof: pair with Shevery, pick an APK, " +
                        "and install it through the shell identity.",
                    color = MaterialTheme.colorScheme.onBackground,
                )

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            when (status) {
                                Status.CHECKING -> "Checking Shevery…"
                                Status.NOT_INSTALLED -> "Shevery not installed"
                                Status.NOT_RUNNING -> "Shevery not running"
                                Status.NOT_GRANTED -> "Not paired yet"
                                Status.READY -> "Ready"
                                Status.TOO_OLD -> "Shevery too old"
                                Status.ERROR -> "Shevery error"
                            },
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        if (statusDetail.isNotEmpty()) {
                            Text(statusDetail, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }

                if (status == Status.NOT_GRANTED) {
                    Button(
                        onClick = { pairWithShevery() },
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFFD98E1B),
                            contentColor = Color(0xFF1D1A12),
                        ),
                    ) { Text("Pair with Shevery") }
                }
                if (status == Status.NOT_RUNNING || status == Status.NOT_GRANTED) {
                    OutlinedButton(
                        onClick = { openShevery() },
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                    ) { Text("Open Shevery") }
                }
                OutlinedButton(
                    onClick = { refreshStatus() },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) { Text("Refresh status") }

                Spacer(Modifier.height(4.dp))

                Button(
                    onClick = {
                        picker.launch(
                            arrayOf(
                                "application/vnd.android.package-archive",
                                "application/octet-stream",
                            )
                        )
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFD98E1B),
                        contentColor = Color(0xFF1D1A12),
                    ),
                ) { Text("Choose APK") }

                val name = pickedName
                if (name != null) {
                    Text(
                        "$name (${formatBytes(pickedSize)})",
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                }

                Button(
                    onClick = { installPicked() },
                    enabled = !busy && status == Status.READY && pickedName != null,
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF2E7D32),
                        contentColor = Color.White,
                    ),
                ) { Text(if (busy) "Working…" else "Install") }

                if (resultText.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        SelectionContainer {
                            Text(
                                resultText,
                                modifier = Modifier.padding(16.dp),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1024L * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024))
        bytes >= 1024 -> "%.1f KB".format(bytes / 1024.0)
        else -> "$bytes B"
    }

    private companion object {
        const val SHEVERY_PACKAGE = "com.hamondev.shevery"
        const val REQUEST_CODE_PAIR = 1001
        const val USER_SERVICE_TAG = "parcelhatch-install"
        const val BIND_TIMEOUT_MS = 30_000L

        // UserService binding needs server protocol 10+ (Shevery-API demo
        // floor); the native client also attaches to earlier 14.x servers.
        const val MIN_PROTOCOL = 10
    }
}
