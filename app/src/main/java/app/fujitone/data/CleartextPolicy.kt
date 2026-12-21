// Fujitone — an Apple Music client for Android.
// Copyright (C) 2026 the Fujitone contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.fujitone.data

import android.security.NetworkSecurityPolicy
import app.fujitone.BuildConfig
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Whether the app will send plain HTTP to [url]'s host, for the addresses a
 * person types in themselves (a Resonance scrobble server). The manifest
 * allows cleartext because the network-security config cannot name address
 * ranges, so the line is drawn here instead:
 *
 *  - dev builds: any host;
 *  - prod builds: only this phone (localhost, 127.0.0.1) and private-network
 *    addresses (192.168/16, 10/8, 172.16/12, 100.64/10 as Tailscale uses, IPv6
 *    unique-local), and `.local` names. Never link-local, never a public host.
 *
 * The platform's own answer is asked too, so a stricter policy set later in
 * the manifest is honoured.
 */
internal fun cleartextPermitted(url: String): Boolean {
    val host = url.trim().toHttpUrlOrNull()?.host ?: return true
    val platform = runCatching { NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted(host) }
        .getOrDefault(true)
    if (!platform) return false
    return BuildConfig.FLAVOR == "dev" || isLocalNetworkHost(host)
}

/** This phone, an address on the local network, or a `.local` (mDNS) name. */
internal fun isLocalNetworkHost(host: String): Boolean {
    val h = host.lowercase().trimEnd('.')
    if (h == "localhost" || h == "::1") return true
    if (h.endsWith(".local") && !h.contains(':')) return true
    val parts = h.split('.').mapNotNull { it.toIntOrNull()?.takeIf { n -> n in 0..255 && it == n.toString() } }
    if (parts.size == 4) {
        val (a, b) = parts
        return a == 127 || a == 10 || (a == 192 && b == 168) ||
            (a == 172 && b in 16..31) || (a == 100 && b in 64..127)
    }
    if (h.contains(':')) {
        // Link-local (fe80::/10) is never allowed; unique-local (fc00::/7) is.
        val first = h.substringBefore(':').ifEmpty { "0" }.toIntOrNull(16) ?: return false
        return (first and 0xfe00) == 0xfc00
    }
    return false
}
