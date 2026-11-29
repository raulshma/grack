package com.raulshma.grack.feature.files

import kotlinx.coroutines.Dispatchers
import kotlin.coroutines.CoroutineContext

actual val transferIoDispatcher: CoroutineContext = Dispatchers.Default
