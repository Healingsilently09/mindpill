package com.mindpill.app.account

import com.google.firebase.appcheck.AppCheckProviderFactory
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory

/**
 * Debug builds: the App Check debug provider. It prints a debug token to logcat once; add it in
 * Firebase console → App Check → Apps → Manage debug tokens to let this build through.
 */
internal fun appCheckProviderFactory(): AppCheckProviderFactory = DebugAppCheckProviderFactory.getInstance()
