package io.github.ppigazzini.r47zen.core.model

/** A key as the native core numbers it, from 1; 0 and below are no key. */
@JvmInline
internal value class KeyCode(val value: Int) {
    init {
        require(value > 0) { "a key code is positive, got $value" }
    }
}

/**
 * What the keypad sends the calculator: a key down, the key up, or a touch the
 * platform canceled. A release and a cancel are not keys, so they cannot be
 * mistaken for one.
 */
internal sealed interface KeyInput {
    data class Press(val key: KeyCode) : KeyInput

    data object Release : KeyInput

    data object Cancel : KeyInput
}
