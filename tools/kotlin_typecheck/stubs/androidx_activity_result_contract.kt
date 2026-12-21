package androidx.activity.result.contract

import android.content.Intent

abstract class ActivityResultContract<I, O>

class ActivityResult {
    val resultCode: Int get() = 0
    val data: Intent? get() = null
}

class ActivityResultContracts {
    class RequestPermission : ActivityResultContract<String, Boolean>()
    class StartActivityForResult : ActivityResultContract<Intent?, ActivityResult>()
    class GetContent : ActivityResultContract<String, android.net.Uri?>()
    class OpenDocument : ActivityResultContract<Array<String>, android.net.Uri?>()
    class CreateDocument(private val mimeType: String) : ActivityResultContract<String, android.net.Uri?>()
    class PickVisualMedia : ActivityResultContract<Any?, android.net.Uri?>() {}
}
