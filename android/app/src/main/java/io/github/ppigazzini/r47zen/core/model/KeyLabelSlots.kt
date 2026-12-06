package io.github.ppigazzini.r47zen.core.model

// The label slots a key render spec names, plain data the model and the
// spoken text read too.
internal sealed interface KeyRenderLabelSlot {
    val id: String
}

internal enum class MainKeyLabelSlot(override val id: String) : KeyRenderLabelSlot {
    PRIMARY("main-primary"),
    F("main-f"),
    G("main-g"),
    LETTER("main-letter"),
}

internal enum class SoftkeyLabelSlot(override val id: String) : KeyRenderLabelSlot {
    PRIMARY("primary"),
    OVERLAY_MENU("overlay-menu"),
}
