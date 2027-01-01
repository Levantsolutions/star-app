package com.starucation.app

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.starucation.app.ui.AppViewModel

/**
 * The activity's own model (D-326, #271 review): made with the same factory MainActivity uses, from this activity's
 * application, so a test that asks before the activity has read its model never gets one from lifecycle's process-wide
 * AndroidViewModelFactory, which keeps the first test's application for the rest of the test JVM.
 */
internal fun MainActivity.appViewModel(): AppViewModel =
    ViewModelProvider(this, viewModelFactory { initializer { AppViewModel(application) } })[AppViewModel::class.java]
