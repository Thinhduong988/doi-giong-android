package com.example.voicechanger.call

import java.net.Inet4Address
import java.net.NetworkInterface

/** Lấy danh sách địa chỉ IPv4 của máy (để máy khác biết IP mà gọi tới). */
object LocalIp {

    fun getLocalIpv4(): List<String> {
        val result = ArrayList<String>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return result
            for (ni in interfaces) {
                if (!ni.isUp || ni.isLoopback) continue
                for (addr in ni.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val host = addr.hostAddress
                        if (!host.isNullOrEmpty()) result.add(host)
                    }
                }
            }
        } catch (_: Exception) {
        }
        return result
    }
}
