package androidx.core.content

import android.content.Context
import android.net.Uri
import java.io.File

object ContextCompat {
    @JvmStatic fun checkSelfPermission(context: Context, permission: String): Int = 0
    @JvmStatic fun getMainExecutor(context: Context): java.util.concurrent.Executor = java.util.concurrent.Executors.newSingleThreadExecutor()
}

object FileProvider {
    @JvmStatic fun getUriForFile(context: Context, authority: String, file: File): Uri = Uri()
}
