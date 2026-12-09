package dev.fitiavana.accounting.features.sync

import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Sync needs the network, the Wi-Fi state, and the multicast lock without which Android drops broadcasts. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [21])
class SyncManifestTest {
    private val requested: Set<String> = ApplicationProvider.getApplicationContext<Context>().let { context ->
        context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions.orEmpty().toSet()
    }

    @Test
    fun `the app asks for the permissions P2P sync needs`() {
        assertTrue(requested.contains("android.permission.INTERNET"))
        assertTrue(requested.contains("android.permission.ACCESS_WIFI_STATE"))
        assertTrue(requested.contains("android.permission.CHANGE_WIFI_MULTICAST_STATE"))
    }
}

/** business-app may be reached over plain http on a local network, which Android blocks by default from API 28. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28]) // the attribute exists from API 23, older parsers ignore it
class CleartextManifestTest {
    @Test
    fun `the application allows cleartext traffic for http business-app URLs`() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        val flags = context.packageManager.getApplicationInfo(context.packageName, 0).flags

        assertTrue(flags and android.content.pm.ApplicationInfo.FLAG_USES_CLEARTEXT_TRAFFIC != 0)
    }
}
