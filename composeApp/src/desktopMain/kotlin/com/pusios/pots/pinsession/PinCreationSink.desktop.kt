// The desktop has no calendar, no task list the scheduler fires from and no
// Obsidian vault: a card from a session recorded on the phone can be read here,
// but «Добавить» says so instead of writing a file nothing displays.

package com.pusios.pots.pinsession

actual fun createPinCreationSink(): PinCreationSink = PinCreationSink.None
