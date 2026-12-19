package roro.stellar.manager.util

import roro.stellar.manager.nativecore.StellarNative

object PinyinUtils {

    fun matches(text: String, query: String): Boolean = StellarNative.pinyinMatches(text, query)
}
