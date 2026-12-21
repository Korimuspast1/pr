package android.content.pm

open class ApplicationInfo {
    var nativeLibraryDir: String = ""
    var dataDir: String = ""
    var packageName: String = ""
    var flags: Int = 0
    companion object {
        const val FLAG_SYSTEM: Int = 0x00000001
        const val FLAG_UPDATED_SYSTEM_APP: Int = 0x00000080
    }
}
