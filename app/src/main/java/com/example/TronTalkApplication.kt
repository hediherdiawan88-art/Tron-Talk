package com.example

import android.app.Application
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import com.example.viewmodel.TronTalkViewModel

/** The radio session is process-scoped so the opt-in foreground service and UI share it. */
class TronTalkApplication : Application(), ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()
    val radioViewModel: TronTalkViewModel by lazy {
        ViewModelProvider(this, ViewModelProvider.AndroidViewModelFactory.getInstance(this))[TronTalkViewModel::class.java]
    }
}
