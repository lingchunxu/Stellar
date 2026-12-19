package roro.stellar.server

import com.google.gson.annotations.SerializedName

class StellarConfig {

    @SerializedName("version")
    var version: Int = LATEST_VERSION
    @SerializedName("packages")
    var packages: MutableMap<Int, PackageEntry> = mutableMapOf()
    @SerializedName("shizukuCompatEnabled")
    var shizukuCompatEnabled: Boolean = true
    @SerializedName("accessibilityAutoStart")
    var accessibilityAutoStart: Boolean = false
    @SerializedName("daemonEnabled")
    var daemonEnabled: Boolean = false
    @SerializedName("logRetentionHours")
    var logRetentionHours: Int = 168
    @SerializedName("logReportLevel")
    var logReportLevel: Int = 6
    @SerializedName("adbTcpPort")
    var adbTcpPort: Int = 0

    class PackageEntry {
        @SerializedName("packages")
        var packages: MutableList<String> = ArrayList()
        @SerializedName("permissions")
        var permissions: MutableMap<String, Int> = mutableMapOf()
    }

    companion object {
        const val LATEST_VERSION: Int = 1
    }
}
