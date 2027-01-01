package com.iips.launcher.core

import android.content.Context
import android.net.ConnectivityManager
import java.net.InetAddress
import java.net.NetworkInterface

/**
 * Current device IP for call-home. Prefers the active network IPv4, then a
 * global IPv6, and never invents an address when none is assigned.
 */
object DeviceIpAddress {
    fun current(context: Context): String? {
        return try {
            preferred(collectCandidates(context))
        } catch (_: Exception) {
            null
        }
    }

    fun preferred(candidates: Iterable<String>): String? {
        val cleaned = candidates.mapNotNull { normalize(it) }.distinct()
        return cleaned.firstOrNull { isIpv4(it) }
            ?: cleaned.firstOrNull { isGlobalIpv6(it) }
            ?: cleaned.firstOrNull()
    }

    fun normalize(raw: String?): String? {
        val value = raw?.trim()?.substringBefore('%')?.trim().orEmpty()
        if (value.isEmpty()) return null
        if (value == "0.0.0.0" || value == "::" || value == "::1") return null
        if (value.startsWith("127.")) return null
        return value
    }

    private fun collectCandidates(context: Context): List<String> {
        val found = mutableListOf<String>()
        val connectivity =
            context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val active = connectivity?.activeNetwork
        val linkAddresses = active?.let { connectivity.getLinkProperties(it)?.linkAddresses }
        linkAddresses?.forEach { link ->
            hostAddress(link.address)?.let { found.add(it) }
        }
        if (preferred(found) != null) return found

        val interfaces = NetworkInterface.getNetworkInterfaces() ?: return found
        while (interfaces.hasMoreElements()) {
            val networkInterface = interfaces.nextElement()
            if (!networkInterface.isUp || networkInterface.isLoopback) continue
            val addresses = networkInterface.inetAddresses ?: continue
            while (addresses.hasMoreElements()) {
                val address = addresses.nextElement()
                if (address.isLoopbackAddress || address.isAnyLocalAddress) continue
                hostAddress(address)?.let { found.add(it) }
            }
        }
        return found
    }

    private fun hostAddress(address: InetAddress?): String? {
        if (address == null || address.isLoopbackAddress || address.isAnyLocalAddress) return null
        return address.hostAddress
    }

    private fun isIpv4(value: String): Boolean = value.contains('.') && !value.contains(':')

    private fun isGlobalIpv6(value: String): Boolean {
        if (!value.contains(':')) return false
        val lower = value.lowercase()
        return !lower.startsWith("fe80:") && !lower.startsWith("fc") && !lower.startsWith("fd")
    }
}
