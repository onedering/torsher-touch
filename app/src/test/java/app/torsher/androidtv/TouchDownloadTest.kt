package app.torsher.androidtv

import app.torsher.androidtv.TouchUpdateTarget.MOBILE
import app.torsher.androidtv.TouchUpdateTarget.TV
import app.torsher.androidtv.TouchUpdateTarget.VR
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
    @Test fun installedPackageSelectsOnlyItsOwnTarget() {
        assertEquals(MOBILE, TouchUpdateTarget.forPackage("local.torsher.touch"))
        assertEquals(MOBILE, TouchUpdateTarget.forPackage("local.torsher.touch.debug"))
        assertEquals(TV, TouchUpdateTarget.forPackage("local.torsher.touch.tv"))
        assertEquals(VR, TouchUpdateTarget.forPackage("local.torsher.touch.vr"))
        assertNull(TouchUpdateTarget.forPackage("local.torsher.touch.vr.debug"))
        assertNull(TouchUpdateTarget.forPackage("unrelated.tv"))
    }

    @Test fun stableUpdateSelectsTheExactAssetForEachDevice() {
        val stable = "v1.12.0-005"
        val releases = JSONArray()
            .put(release("v9.0.0-001", draft = true))
            .put(release("v8.0.0-001", preview = true))
            .put(release("v7.0.0-001-beta2"))
            .put(release("v6.0.0-002-vr"))
            .put(release("vr-v6.0.0-002"))
            .put(release("v5.0.0-000"))
            .put(release("v1.12.0-004"))
            .put(release(stable))
        val current = touchRelease("1.12.0-002")!!
        for ((target, filename) in mapOf(
            MOBILE to "Torsher-Touch-1.12.0-005.apk",
            TV to "Torsher-Touch-TV-1.12.0-005.apk",
            VR to "Touch-VR-1.12.0-005.apk",
        )) {
            val url = "https://github.com/onedering/torsher-touch/releases/download/$stable/$filename"
            assertEquals(
                TouchUpdate(touchRelease(stable)!!, url, SHA256, 3),
                selectTouchUpdate(releases, current, target),
            )
        }
    }

    @Test fun betaCanCheckNewerBetasAndStableWinsAtSameRevision() {
        val beta = "v1.12.0-002-beta9"
        val stable = "v1.12.0-002"
        val current = touchRelease("1.12.0-002-beta8")!!
        val releases = JSONArray().put(release(beta, preview = true))
        assertEquals(beta, selectTouchUpdate(releases, current, MOBILE)?.release?.tag)
        assertEquals(beta, selectTouchUpdate(releases, current, VR)?.release?.tag)
        releases.put(release(stable))
        assertEquals(stable, selectTouchUpdate(releases, current, MOBILE)?.release?.tag)
        assertEquals(stable, selectTouchUpdate(releases, current, VR)?.release?.tag)
        assertNull(selectTouchUpdate(releases, touchRelease(stable)!!, MOBILE))
        assertNull(selectTouchUpdate(releases, touchRelease(stable)!!, VR))
    }

    @Test fun missingOrUntrustedNewestAssetFailsInsteadOfSelectingAnOlderRelease() {
        val current = touchRelease("1.12.0-001")!!
        val newest = "v1.12.0-003"
        val invalidAssets = listOf(
            JSONArray().put(asset(newest, prefix = "Torsher-Touch-TV")),
            JSONArray().put(asset(newest).put("browser_download_url", "https://example.com/update.apk")),
            JSONArray().put(asset(newest).put("digest", JSONObject.NULL)),
            JSONArray().put(asset(newest).put("size", 1_000_000_000)),
            JSONArray().put(asset(newest)).put(asset(newest)),
        )
        for (invalid in invalidAssets) {
            val releases = JSONArray()
                .put(release("v1.12.0-002"))
                .put(release(newest).put("assets", invalid))
            assertThrows(IOException::class.java) { selectTouchUpdate(releases, current, MOBILE) }
        }
    }

    @Test fun vrRejectsOtherPlatformsAndApksFromAnotherRelease() {
        val current = touchRelease("1.12.0-002")!!
        val newest = "v1.12.0-005"
        val invalidAssets = listOf(
            JSONArray().put(asset(newest)).put(asset(newest, prefix = "Torsher-Touch-TV"))
                .put(asset(newest, prefix = "Torsher-Touch-VR")),
            JSONArray().put(asset(newest, prefix = "Touch-VR").put("browser_download_url",
                "https://github.com/onedering/torsher-touch/releases/download/vr-v1.12.0-005/Touch-VR-1.12.0-005.apk")),
        )
        for (invalid in invalidAssets) {
            val releases = JSONArray()
                .put(release("v1.12.0-004"))
                .put(release(newest).put("assets", invalid))
            assertThrows(IOException::class.java) { selectTouchUpdate(releases, current, VR) }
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
            VR,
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
        .put("assets", JSONArray().put(asset(tag)).put(asset(tag, prefix = "Torsher-Touch-TV"))
            .put(asset(tag, prefix = "Touch-VR")))

    private fun asset(tag: String, prefix: String = "Torsher-Touch"): JSONObject {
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
