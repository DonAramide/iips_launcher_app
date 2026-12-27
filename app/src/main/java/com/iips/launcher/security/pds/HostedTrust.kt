package com.iips.launcher.security.pds

import android.content.Context
import com.google.gson.JsonParser
import com.iips.launcher.BuildConfig
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import okhttp3.OkHttpClient

internal object HostedTrust {
    fun manifestVerifier(context: Context): PdsManifestVerifier {
        val anchor = read(context).getAsJsonObject("manifest_key")
        require(anchor["purpose"].asString == "manifest" && anchor["alg"].asString == "ES256")
        val now = java.time.Instant.now()
        require(now >= java.time.Instant.parse(anchor["not_before"].asString) &&
            now < java.time.Instant.parse(anchor["not_after"].asString))
        val key = PdsCommandVerifier.TrustedCommandPublicKey(
            kid = anchor["kid"].asString,
            purpose = PdsCommandVerifier.KeyPurpose.MANIFEST,
            status = PdsCommandVerifier.KeyStatus.valueOf(anchor["status"].asString.uppercase(java.util.Locale.ROOT)),
            notBeforeIso = anchor["not_before"].asString,
            notAfterIso = anchor["not_after"].asString,
            publicKeySpkiB64 = anchor["public_key_spki_b64"].asString,
        )
        return PdsManifestVerifier(PdsCommandVerifier(initialKeys = listOf(key)))
    }

    fun read(context: Context) = context.assets.open("quasar-trust.json").bufferedReader().use {
        JsonParser.parseReader(it).asJsonObject.also { bundle ->
            require(bundle["schema_version"].asInt == 1 && bundle["environment"].asString == "STAGING")
        }
    }

    fun configure(context: Context, builder: OkHttpClient.Builder) {
        val tls = read(context).getAsJsonObject("tls")
        require(tls["verify_hostname"].asBoolean &&
            BuildConfig.BASE_URL == tls["origin"].asString + "/api/v1/")
        val ca = CertificateFactory.getInstance("X.509")
            .generateCertificate(tls["ca_pem"].asString.byteInputStream()) as X509Certificate
        val digest = MessageDigest.getInstance("SHA-256").digest(ca.encoded)
            .joinToString("") { "%02x".format(it) }
        require(ca.basicConstraints >= 0 && digest == tls["ca_sha256"].asString)
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null)
            setCertificateEntry("quasar-staging", ca)
        }
        val manager = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).run {
            init(store)
            trustManagers.filterIsInstance<X509TrustManager>().single()
        }
        val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf(manager), null) }
        builder.sslSocketFactory(ssl.socketFactory, manager)
    }
}
