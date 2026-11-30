package androidx.activity.result

import androidx.activity.result.contract.ActivityResultContract

class ActivityResultLauncher<I> { fun launch(input: I) {} }

abstract class ActivityResultRegistryOwner
