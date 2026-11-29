// The web build has no recognizer and no destinations: the sink refuses every
// item, which is what the card says if one is ever drawn there.

package com.pusios.pots.pinsession

actual fun createPinCreationSink(): PinCreationSink = PinCreationSink.None
