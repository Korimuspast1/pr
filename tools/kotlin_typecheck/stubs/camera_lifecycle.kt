package androidx.camera.lifecycle

import android.content.Context
import androidx.camera.core.CameraSelector
import androidx.lifecycle.LifecycleOwner
import com.google.common.util.concurrent.ListenableFuture

class ProcessCameraProvider {
    fun unbindAll() {}
    fun bindToLifecycle(owner: LifecycleOwner, selector: CameraSelector, vararg useCases: Any?): Any? = null
    companion object {
        fun getInstance(context: Context): ListenableFuture<ProcessCameraProvider> = ListenableFuture()
    }
}
