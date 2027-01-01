package app.torsher.androidtv

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TouchInstallerTest {
    @Test fun onlyTheUpdatesDirectoryCanBeGrantedToAndroid() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val update = File(context.cacheDir, "updates/client.apk")
        val opener = context.apkInstaller(update)
        assertEquals(Intent.ACTION_VIEW, opener.action)
        assertEquals("application/vnd.android.package-archive", opener.type)
        assertEquals("content", opener.data?.scheme)
        assertEquals(context.packageName + ".updates", opener.data?.authority)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, opener.flags)
        assertTrue(runCatching { context.apkInstaller(File(context.cacheDir, "other")) }
            .exceptionOrNull() is IllegalArgumentException)
        assertEquals(TouchUpdateActivity::class.java.name, context.touchUpdateIntent()?.component?.className)
    }
}
