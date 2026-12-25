package com.iips.launcher.security.pds

import org.junit.Assert.assertThrows
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.time.Instant
import java.util.Base64

class HostedParametersTest {
    private val pair = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
    private val now = Instant.parse("2026-12-16T12:00:00Z")
    private fun encode(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    private fun issue(serial: String): String {
        val header = """{"alg":"ES256","typ":"dotroid-pos-parameters+jws","kid":"mfs-2026-11-active","v":1}"""
        val payload = """{"device_id":"dev","tenant_id":"tenant","device_model":"MP45P","serial_number":"$serial","issued_at":"$now","expires_at":"${now.plusSeconds(600)}"}"""
        val input = encode(header.toByteArray()) + "." + encode(payload.toByteArray())
        val sig = Signature.getInstance("SHA256withECDSAinP1363Format").run {
            initSign(pair.private)
            update(input.toByteArray())
            sign()
        }
        return input + "." + encode(sig)
    }
    @Test fun acceptsOnlyBoundSerial() {
        val jws = issue("MP-A")
        HostedParameters.verify(jws,pair.public,"dev","tenant","MP-A","MP45P",now)
        HostedParameters.verify(issue("MP-B"),pair.public,"dev","tenant","MP-B","MP45P",now)
        assertThrows(IllegalArgumentException::class.java) {
            HostedParameters.verify(jws,pair.public,"dev","tenant","MP-B","MP45P",now)
        }
    }
    @Test fun rejectsTamperingExpiryAndWrongScope() {
        val jws = issue("MP-A")
        fun fails(value:String=jws,id:String="dev",tenant:String="tenant",model:String="MP45P",time:Instant=now) {
            assertThrows(IllegalArgumentException::class.java) {
                HostedParameters.verify(value,pair.public,id,tenant,"MP-A",model,time)
            }
        }
        fails(id="other")
        fails(tenant="other")
        fails(model="MP46")
        fails(time=now.plusSeconds(601))
        fails(value=issue("MP-B").substringBeforeLast('.')+"."+jws.substringAfterLast('.'))
    }
}
