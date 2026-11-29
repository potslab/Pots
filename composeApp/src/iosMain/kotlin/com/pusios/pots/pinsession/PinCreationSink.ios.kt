// iOS has the store (the vault crypto engine is null there, so sessions are not
// persisted) and no calendar seam of its own yet: the sink refuses every item
// and the card shows why.

package com.pusios.pots.pinsession

actual fun createPinCreationSink(): PinCreationSink = PinCreationSink.None
