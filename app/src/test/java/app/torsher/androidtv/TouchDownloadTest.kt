package app.torsher.androidtv

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI

class TouchDownloadTest {
    @Test fun stableUpdateSelectsTheExactAssetForEachDevice() {
        val stable = "v1.13.0-002"
        val releases = JSONArray()
            .put(release("v9.0.0-001", draft = true))
            .put(release("v8.0.0-001", preview = true))
            .put(release("v7.0.0-001-beta2"))
            .put(release("v6.0.0-002-vr"))
            .put(release("v5.0.0-000"))
            .put(release("v1.13.0-001"))
            .put(release(stable))
        val current = touchRelease("1.12.0-001")!!
        assertEquals(
            TouchUpdate(touchRelease(stable)!!, asset(stable).getString("browser_download_url"), SHA256, 3),
            selectTouchUpdate(releases, current, tv = false),
        )
        assertEquals(
            asset(stable, tv = true).getString("browser_download_url"),
            selectTouchUpdate(releases, current, tv = true)?.url,
        )
    }

    @Test fun betaCanCheckNewerBetasAndStableWinsAtSameRevision() {
        val beta = "v1.12.0-002-beta9"
        val stable = "v1.12.0-002"
        val current = touchRelease("1.12.0-002-beta8")!!
        val releases = JSONArray().put(release(beta, preview = true))
        assertEquals(beta, selectTouchUpdate(releases, current, tv = false)?.release?.tag)
        releases.put(release(stable))
        assertEquals(stable, selectTouchUpdate(releases, current, tv = false)?.release?.tag)
        assertNull(selectTouchUpdate(releases, touchRelease(stable)!!, tv = false))
    }

    @Test fun missingOrUntrustedNewestAssetFailsInsteadOfSelectingAnOlderRelease() {
        val current = touchRelease("1.12.0-001")!!
        val newest = "v1.12.0-003"
        val invalidAssets = listOf(
            JSONArray().put(asset(newest, tv = true)),
            JSONArray().put(asset(newest).put("browser_download_url", "https://example.com/update.apk")),
            JSONArray().put(asset(newest).put("digest", JSONObject.NULL)),
            JSONArray().put(asset(newest).put("size", 1_000_000_000)),
            JSONArray().put(asset(newest)).put(asset(newest)),
        )
        for (invalid in invalidAssets) {
            val releases = JSONArray()
                .put(release("v1.12.0-002"))
                .put(release(newest).put("assets", invalid))
            assertThrows(IOException::class.java) { selectTouchUpdate(releases, current, tv = false) }
        }
    }

    @Test fun redirectsRequireHttpsAndTheExactGitHubAssetHost() {
        assertTrue(allowedApkRedirect(URI("https://release-assets.githubusercontent.com/asset?token=sample")))
        assertTrue(allowedApkRedirect(URI("https://objects.githubusercontent.com/asset")))
        val unsafe = listOf(
            "http://objects.githubusercontent.com/asset",
            "https://objects.githubusercontent.com:8443/asset",
            "https://user@objects.githubusercontent.com/asset",
            "https://objects.githubusercontent.com@invalid.example/asset",
            "https://objects.githubusercontent.com.invalid.example/asset",
            "https://github.com/onedering/torsher-touch/releases",
            "https://objects.githubusercontent.com/asset#fragment",
        )
        unsafe.forEach { assertFalse(it, allowedApkRedirect(URI(it))) }
    }

    @Test fun downloadChecksSizeAndShaAndReservesCompletionForPackageVerification() {
        val tag = "v1.12.0-003"
        val metadata = selectTouchUpdate(
            JSONArray().put(release(tag)),
            touchRelease("1.12.0-002")!!,
            tv = false,
        )!!
        val data = "abc".toByteArray()
        val output = ByteArrayOutputStream()
        val progress = mutableListOf<Int>()
        runBlocking { copyVerifiedApk(data.inputStream(), output, metadata) { progress.add(it) } }
        assertArrayEquals(data, output.toByteArray())
        assertEquals(listOf(99), progress)

        for (invalid in listOf("ab", "abcd", "xyz")) {
            assertThrows(IOException::class.java) {
                runBlocking {
                    copyVerifiedApk(invalid.byteInputStream(), ByteArrayOutputStream(), metadata) {}
                }
            }
        }
    }

    private fun release(tag: String, preview: Boolean = false, draft: Boolean = false) = JSONObject()
        .put("tag_name", tag)
        .put("prerelease", preview)
        .put("draft", draft)
        .put("assets", JSONArray().put(asset(tag)).put(asset(tag, tv = true)))

    private fun asset(tag: String, tv: Boolean = false): JSONObject {
        val prefix = if (tv) "Torsher-Touch-TV" else "Torsher-Touch"
        val name = "$prefix-${tag.removePrefix("v")}.apk"
        return JSONObject()
            .put("name", name)
            .put("state", "uploaded")
            .put("size", 3)
            .put("digest", "sha256:$SHA256")
            .put("browser_download_url", "https://github.com/onedering/torsher-touch/releases/download/$tag/$name")
    }

    private companion object {
        const val SHA256 = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    }
}
