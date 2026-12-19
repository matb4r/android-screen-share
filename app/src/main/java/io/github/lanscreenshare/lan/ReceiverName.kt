package io.github.lanscreenshare.lan

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log
import java.io.Closeable
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import javax.jmdns.ServiceInfo
import javax.jmdns.impl.JmDNSImpl

internal fun publishReceiverName(
    context: Context,
    address: Inet4Address,
    port: Int,
): Closeable? {
    val wifi = context.getSystemService(WifiManager::class.java) ?: return null
    val lock = wifi.createMulticastLock(RECEIVER_HOSTNAME)
    var responder: Closeable? = null
    try {
        lock.acquire()
        responder = announceReceiverName(address, port) ?: return null
        return Closeable {
            try {
                responder.close()
            } finally {
                lock.release()
            }
        }
    } catch (failure: IOException) {
        Log.w("ReceiverName", "Could not advertise the receiver name", failure)
        return null
    } catch (failure: SecurityException) {
        Log.w("ReceiverName", "Multicast permission is unavailable", failure)
        return null
    } finally {
        if (responder == null && lock.isHeld) lock.release()
    }
}

internal fun announceReceiverName(
    address: Inet4Address,
    port: Int,
): Closeable? {
    val namedAddress = InetAddress.getByAddress(RECEIVER_HOSTNAME, address.address)
    val responder = JmDNSImpl(namedAddress, RECEIVER_HOSTNAME.substringBefore('.'))
    var claimedName = false
    try {
        responder.registerService(ServiceInfo.create("_http._tcp.local.", "LAN Screen Share", port, "path=/"))
        // JmDNS can choose another name after probing. Keep the bookmark name fixed.
        claimedName = responder.waitForAnnounced(8_000) && responder.hostName.removeSuffix(".") == RECEIVER_HOSTNAME
        return if (claimedName) responder else null
    } finally {
        if (!claimedName) responder.close()
    }
}
