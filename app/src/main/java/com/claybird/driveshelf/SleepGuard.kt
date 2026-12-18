package com.claybird.driveshelf

/**
 * While a sleep timer is armed, or after it has stopped playback, headphone/earbud play presses are ignored:
 * only a tap on the phone (the app, the notification or the lock screen) starts playback again.
 * That stops an earbud that "thinks" it's back in your ear from restarting the book.
 */
object SleepGuard {
    @Volatile var armed = false
    @Volatile var latched = false
    val locked: Boolean get() = Store.sleepStrictResume && (armed || latched)
}
