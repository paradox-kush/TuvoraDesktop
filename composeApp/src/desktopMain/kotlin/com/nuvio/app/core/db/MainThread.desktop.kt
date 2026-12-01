package com.nuvio.app.core.db

// The desktop UI thread is the Swing/AWT event dispatch thread. A headless or not-yet-initialised AWT answers "no".
internal actual fun isMainThread(): Boolean = runCatching { java.awt.EventQueue.isDispatchThread() }.getOrDefault(false)
