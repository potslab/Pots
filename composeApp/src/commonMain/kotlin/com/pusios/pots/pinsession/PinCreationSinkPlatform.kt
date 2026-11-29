// Where «Добавить» actually puts the item, per platform.
//
// The card is the same everywhere, but the three destinations are not: Android
// has the calendar the agent's tools write to, the task list the scheduler fires
// from and the Obsidian vault the user pointed at; the desktop and the web have
// none of them and say so instead of pretending. Keeping the seam behind one
// expect is what lets [PinSessionActions] stay a pure confirmation layer with a
// test that proves nothing is created before the user taps.

package com.pusios.pots.pinsession

/**
 * The app's real write paths, or a sink that refuses everything.
 *
 * The returned object is safe to share: every call reads the current settings,
 * so a vault configured after the sink was built is used by the next tap.
 */
expect fun createPinCreationSink(): PinCreationSink
