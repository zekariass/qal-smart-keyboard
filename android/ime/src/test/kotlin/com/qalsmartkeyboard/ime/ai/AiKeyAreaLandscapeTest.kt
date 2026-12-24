package com.qalsmartkeyboard.ime.ai

import org.robolectric.annotation.Config

/**
 * [AiKeyAreaTest] on a phone held sideways (780 x 360 dp): the shortest key area (no number row, 40 dp bar). Every AI
 * panel is still exactly that tall in every step, and no action of its fixed header or footer is squeezed or cut off.
 */
@Config(sdk = [34], qualifiers = "w780dp-h360dp-land-xxhdpi")
class AiKeyAreaLandscapeTest : AiKeyAreaTest()
