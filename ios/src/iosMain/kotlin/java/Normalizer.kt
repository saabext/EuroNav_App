package java.text

import platform.Foundation.NSString
import platform.Foundation.decomposedStringWithCanonicalMapping

object Normalizer {
    enum class Form { NFD }

    @Suppress("CAST_NEVER_SUCCEEDS", "UNUSED_PARAMETER")
    fun normalize(text: String, form: Form): String = (text as NSString).decomposedStringWithCanonicalMapping
}
