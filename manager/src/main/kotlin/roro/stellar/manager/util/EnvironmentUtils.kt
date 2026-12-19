package roro.stellar.manager.util

import roro.stellar.manager.nativecore.StellarNative

object EnvironmentUtils {

    fun getWifiIpAddress(): String? = StellarNative.getWifiIpAddress()

    fun isRooted(): Boolean = StellarNative.isRooted()

    fun getAdbTcpPort(): Int = StellarNative.getAdbTcpPort()
}
