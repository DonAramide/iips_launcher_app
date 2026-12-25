package com.iips.launcher.security.pds

import com.google.gson.JsonParser
import com.iips.launcher.network.ConfigService
import java.security.KeyFactory
import java.security.PublicKey
import java.security.spec.X509EncodedKeySpec
import java.time.Instant
import java.util.Base64
import java.util.UUID

/** Hosted staging only. Rotate the verification key with the staged trust bundle. */
internal object HostedParameters {

    suspend fun fetch(context: android.content.Context, api: ConfigService, state: PdsEnrollmentStateStore.EnrollmentState,
                      signer: PdsDeviceKeySigner, serial: String, model: String): String {
        require(state.pdsEnrollmentComplete && state.mdmRegistrationComplete)
        val id = state.deviceId
        val tenant = state.tenantId
        require(UUID.fromString(id).toString() == id && UUID.fromString(tenant).toString() == tenant)
        val kid = state.deviceKeyId
        val ts = Instant.now().epochSecond
        val nonce = UUID.randomUUID().toString()
        val body = PdsEnrollmentCrypto.buildDeviceRequestSigningBytes(
            PdsEnrollmentCrypto.DeviceRequestSigningParams(
                method = "GET", path = "/api/v1/device/pds/parameters",
                canonicalQuery = "device_id=$id&tenant_id=$tenant",
                deviceId = id, keyId = kid, timestampSec = ts, nonce = nonce
            )
        )
        val response = api.signedParameters(id, tenant, "kid=$kid,ts=$ts,nonce=$nonce,sig=${signer.signPayload(body)}")
        val envelope = response.body()
        check(response.isSuccessful && envelope?.responseCode == "00") {
            "Quasar device parameters unavailable (HTTP ${response.code()})"
        }
        val compact = requireNotNull(envelope?.data?.get("parameters_jws")?.asString)
        val anchor = HostedTrust.read(context).getAsJsonObject("manifest_key")
        require(anchor["purpose"].asString == "manifest" && anchor["alg"].asString == "ES256")
        val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(anchor["public_key_spki_b64"].asString)))
        verify(compact, key, id, tenant, serial, model, Instant.now(),
            anchor["kid"].asString, Instant.parse(anchor["not_before"].asString),
            Instant.parse(anchor["not_after"].asString))
        return compact
    }

    internal fun verify(compact: String, key: PublicKey, id: String, tenant: String,
                        serial: String, model: String, now: Instant,
                        keyId: String = "mfs-2026-11-active",
                        validFrom: Instant = Instant.parse("2026-10-01T00:00:00Z"),
                        validUntil: Instant = Instant.parse("2027-11-01T00:00:00Z")) {
        val parts = compact.split('.')
        require(parts.size == 3 && compact.length <= 65536)
        fun decode(i: Int) = PdsCanonicalCommandEnvelope.fromBase64UrlStrict(parts[i], "parameters")
        val signature = decode(2)
        require(signature.size == 64 && PdsCommandVerifier.verifyEs256Signature(
            key, (parts[0] + "." + parts[1]).toByteArray(Charsets.US_ASCII), signature
        )) { "Invalid Quasar parameters signature" }
        val header = JsonParser.parseString(String(decode(0), Charsets.UTF_8)).asJsonObject
        require(header["alg"].asString == "ES256" && header["typ"].asString == "dotroid-pos-parameters+jws" &&
            header["kid"].asString == keyId && header["v"].asInt == 1)
        val params = JsonParser.parseString(String(decode(1), Charsets.UTF_8)).asJsonObject
        val issued = Instant.parse(params["issued_at"].asString)
        val expires = Instant.parse(params["expires_at"].asString)
        require(now >= validFrom && now < validUntil)
        require(issued <= now.plusSeconds(60) && expires > now && expires > issued && expires <= issued.plusSeconds(86400))
        require(params["device_id"].asString == id && params["tenant_id"].asString == tenant) { "Wrong device or tenant" }
        require(serial.isNotBlank() && !serial.equals("unknown", true) && params["serial_number"].asString == serial &&
            params["device_model"].asString.equals(model, true)) { "Terminal serial or model does not match Quasar inventory" }
    }
}
