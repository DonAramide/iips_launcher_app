package com.iips.launcher.install

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class ManifestBoundCatalogInstallerTest {

    private fun jws(payloadJson: String): String {
        fun enc(value: String): String =
            Base64.getUrlEncoder().withoutPadding()
                .encodeToString(value.toByteArray(Charsets.UTF_8))
        return enc("""{"alg":"ES256","kid":"mfs-test","typ":"dotroid-manifest+jws"}""") +
            "." + enc(payloadJson) + ".signature"
    }

    private val sacrificialPayload = jws(
        """{
          "manifest_id": "mfs-doc-test",
          "approved_ee_version": null,
          "approved_vendor_adapter": null,
          "approved_app_pocket_apps": [
            {
              "apk_sha256": "667deb9db75bbff05231fe2f477bdc3ad59c35b7c9a49013f141759fb8b4d47d",
              "package_name": "com.iips.dotroid.lab.sacrificial",
              "signer_cert_sha256": ["da2fed50eb64056e4a54b2005b5fab6e631ffbe7d721a665f57e95d066a9bb1c"],
              "version_code": 1
            }
          ]
        }""",
    )

    @Test
    fun `authorizes exact manifest-listed package and version`() {
        assertTrue(
            ManifestBoundCatalogInstaller.manifestAuthorizesAppPocketApp(
                sacrificialPayload, "com.iips.dotroid.lab.sacrificial", 1L,
            ),
        )
    }

    @Test
    fun `rejects different version of listed package`() {
        assertFalse(
            ManifestBoundCatalogInstaller.manifestAuthorizesAppPocketApp(
                sacrificialPayload, "com.iips.dotroid.lab.sacrificial", 2L,
            ),
        )
    }

    @Test
    fun `rejects unlisted package`() {
        assertFalse(
            ManifestBoundCatalogInstaller.manifestAuthorizesAppPocketApp(
                sacrificialPayload, "com.example.other", 1L,
            ),
        )
    }

    @Test
    fun `rejects manifest without app pocket entry`() {
        val payload = jws("""{"manifest_id":"mfs-doc-test","approved_ee_version":null}""")
        assertFalse(
            ManifestBoundCatalogInstaller.manifestAuthorizesAppPocketApp(
                payload, "com.iips.dotroid.lab.sacrificial", 1L,
            ),
        )
    }

    @Test
    fun `does not authorize EE or adapter roles as app pocket apps`() {
        val payload = jws(
            """{
              "approved_ee_version": {"package_name": "com.dotroid.ee", "version_code": 7},
              "approved_vendor_adapter": {"package_name": "com.dotroid.ee.adapter.topwise"}
            }""",
        )
        assertFalse(
            ManifestBoundCatalogInstaller.manifestAuthorizesAppPocketApp(
                payload, "com.dotroid.ee", 7L,
            ),
        )
        assertFalse(
            ManifestBoundCatalogInstaller.manifestAuthorizesAppPocketApp(
                payload, "com.dotroid.ee.adapter.topwise", 1L,
            ),
        )
    }

    @Test
    fun `rejects malformed manifests fail-closed`() {
        assertFalse(
            ManifestBoundCatalogInstaller.manifestAuthorizesAppPocketApp(
                null, "com.iips.dotroid.lab.sacrificial", 1L,
            ),
        )
        assertFalse(
            ManifestBoundCatalogInstaller.manifestAuthorizesAppPocketApp(
                "", "com.iips.dotroid.lab.sacrificial", 1L,
            ),
        )
        assertFalse(
            ManifestBoundCatalogInstaller.manifestAuthorizesAppPocketApp(
                "not-a-jws", "com.iips.dotroid.lab.sacrificial", 1L,
            ),
        )
        assertFalse(
            ManifestBoundCatalogInstaller.manifestAuthorizesAppPocketApp(
                jws("not json"), "com.iips.dotroid.lab.sacrificial", 1L,
            ),
        )
    }
}
