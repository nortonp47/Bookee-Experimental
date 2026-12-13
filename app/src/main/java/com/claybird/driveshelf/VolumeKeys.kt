package com.claybird.driveshelf

/**
 * While a book is open, the activity offers the volume buttons here first. The reader that is on screen
 * sets [handler]; it returns true when it used the key (so the volume does not change).
 * Volume down turns forward, volume up turns back.
 */
object VolumeKeys {
    @Volatile var handler: ((forward: Boolean) -> Boolean)? = null
}
