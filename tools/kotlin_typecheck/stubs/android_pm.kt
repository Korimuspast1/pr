package android.content.pm

import android.content.pm.ApplicationInfo

object PackageManager {
    const val PERMISSION_GRANTED: Int = 0
    const val GET_META_DATA: Int = 0x80
    fun getInstalledApplications(flags: Int): List<ApplicationInfo> = emptyList()
    fun getApplicationLabel(info: ApplicationInfo): CharSequence = ""
}
