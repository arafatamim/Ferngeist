package com.tamimarafat.ferngeist.acp.bridge.session.persist

import com.tamimarafat.ferngeist.acp.bridge.session.SessionRuntime
import java.io.ByteArrayOutputStream

/** The text [writeSavedState] puts in a chat's state file. */
internal fun SessionRuntime.savedState(): String =
    ByteArrayOutputStream().also { writeSavedState(it) }.toByteArray().decodeToString()
