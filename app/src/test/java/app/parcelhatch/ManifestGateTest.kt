package app.parcelhatch

import android.content.pm.PackageManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Manifest contract (spec §5.3, §5.4, §7): both provider authorities are
 * exact — `app.parcelhatch.shevery` and `app.parcelhatch.shizuku` (the
 * CleanBot lesson — any other authority and the binder is never
 * delivered) — both backend permissions are declared, and there is no
 * INTERNET permission.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ManifestGateTest {

    @Test
    fun providerAuthoritiesAreExact() {
        val context = RuntimeEnvironment.getApplication()
        val info = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PROVIDERS or PackageManager.GET_PERMISSIONS,
        )
        val providers = info.providers?.toList().orEmpty()
        val shevery = providers.singleOrNull {
            it.name == "com.hamondev.shevery.api.SheveryProvider"
        }
        assertTrue("SheveryProvider missing from manifest: $providers", shevery != null)
        assertEquals("app.parcelhatch.shevery", shevery!!.authority)
        assertTrue(shevery.exported)
        assertFalse(shevery.multiprocess)

        val permissions = info.requestedPermissions?.toList().orEmpty()
        val shizuku = providers.singleOrNull {
            it.name == "rikka.shizuku.ShizukuProvider"
        }
        assertTrue("ShizukuProvider missing from manifest: $providers", shizuku != null)
        assertEquals("app.parcelhatch.shizuku", shizuku!!.authority)
        assertTrue(shizuku.exported)
        assertFalse(shizuku.multiprocess)

        assertTrue(
            "native Shevery permission missing: $permissions",
            permissions.contains("com.hamondev.shevery.permission.PRIVILEGED_API"),
        )
        assertTrue(
            "Shizuku permission missing: $permissions",
            permissions.contains("moe.shizuku.manager.permission.API_V23"),
        )
        assertFalse(
            "INTERNET permission must never be declared",
            permissions.contains("android.permission.INTERNET"),
        )
    }
}
