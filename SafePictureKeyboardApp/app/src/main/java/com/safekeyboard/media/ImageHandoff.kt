package com.safekeyboard.media

import android.graphics.Bitmap

/**
 * ImageHandoff - tiny singleton bridge used to hand a picked image back
 * from the transparent [com.safekeyboard.ui.ImagePickerActivity] to the
 * running [com.safekeyboard.ime.SafeKeyboardIME].
 *
 * IMEs cannot call startActivityForResult directly, so the IME launches a
 * transparent picker Activity (new task) and registers a one-shot listener
 * here.
 *
 * IMPORTANT: the picker Activity decodes the Bitmap itself (synchronously,
 * before finishing) and hands over the decoded [Bitmap] rather than the raw
 * content Uri. The system Photo Picker's read grant is tied to the
 * requesting Activity's lifetime; if we instead handed over the Uri and
 * decoded it later/async in the IME service, the grant could already be
 * revoked by the time decode runs (finish() happens right after delivery),
 * causing silent decode failures. Decoding inside the still-alive Activity
 * avoids that race entirely.
 */
object ImageHandoff {
    var listener: ((Bitmap?) -> Unit)? = null

    fun deliver(bitmap: Bitmap?) {
        listener?.invoke(bitmap)
        listener = null
    }
}
