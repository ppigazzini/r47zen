package io.github.ppigazzini.r47zen.core.model

internal data class KeypadKeySnapshot(
    val primaryLabel: String,
    val fLabel: String,
    val gLabel: String,
    val letterLabel: String,
    val isEnabled: Boolean,
    val styleRole: Int,
    val labelRoles: Int,
    val layoutClass: Int,
    val sceneFlags: Int,
    // The mark upstream draws on a softkey, or null for none.
    val mark: SoftkeyMark?,
    // What a screen reader says when a label mode hides the drawn labels (Zen, softkey
    // labels off): the description of the labels before they were hidden. Null when
    // the labels show, which the key then describes itself.
    val spokenLabel: String? = null,
) {
    companion object {
        const val NO_VALUE = -126

        val EMPTY = KeypadKeySnapshot(
            primaryLabel = "",
            fLabel = "",
            gLabel = "",
            letterLabel = "",
            isEnabled = false,
            styleRole = 0,
            labelRoles = 0,
            layoutClass = 0,
            sceneFlags = 0,
            mark = null,
        )
    }
}

internal object KeypadSceneContract {
    const val LABEL_PRIMARY = 0
    const val LABEL_F = 1
    const val LABEL_G = 2
    const val LABEL_LETTER = 3

    const val STYLE_DEFAULT = 0
    const val STYLE_SOFTKEY = 1
    const val STYLE_SHIFT_F = 2
    const val STYLE_SHIFT_G = 3
    const val STYLE_SHIFT_FG = 4
    const val STYLE_NUMERIC = 5
    const val STYLE_ALPHA = 6

    const val TEXT_ROLE_NONE = 0
    const val TEXT_ROLE_PRIMARY = 1
    const val TEXT_ROLE_F = 2
    const val TEXT_ROLE_G = 3
    const val TEXT_ROLE_LETTER = 4
    const val TEXT_ROLE_F_UNDERLINE = 5
    const val TEXT_ROLE_G_UNDERLINE = 6
    const val TEXT_ROLE_LONGPRESS = 7
    const val TEXT_ROLE_SOFTKEY = 8

    const val LAYOUT_CLASS_DEFAULT = 0
    const val LAYOUT_CLASS_PACKED = 1
    const val LAYOUT_CLASS_OFFSET = 2
    const val LAYOUT_CLASS_EDGE = 3
    const val LAYOUT_CLASS_ALPHA = 4
    const val LAYOUT_CLASS_TAM = 5
    const val LAYOUT_CLASS_STATIC_SINGLE = 6
    const val LAYOUT_CLASS_SOFTKEY = 7

    const val SCENE_FLAG_SOFTKEY = 1 shl 0
    const val SCENE_FLAG_REVERSE_VIDEO = 1 shl 1
    const val SCENE_FLAG_TOP_LINE = 1 shl 2
    const val SCENE_FLAG_BOTTOM_LINE = 1 shl 3
    const val SCENE_FLAG_SHOW_CB = 1 shl 4

    // Bits 5 and 6 are unassigned.
    const val SCENE_FLAG_STRIKE_OUT = 1 shl 7
    const val SCENE_FLAG_STRIKE_THROUGH = 1 shl 8
    const val SCENE_FLAG_MENU = 1 shl 9
    const val SCENE_FLAG_PREVIEW_TARGET = 1 shl 10
    const val SCENE_FLAG_DOTTED_ROW = 1 shl 11

    // What upstream drew on a softkey besides its text and mark, as keypad_fixture_bridge.h
    // names it: the tick over a key whose double press is blocked or on the stopwatch's
    // top row, the diagonal hatch of diagonalsOnTop, ASSIGN's corner rivets, the half of a
    // conversion pair the key is, and a configured pair's double divider.
    const val SCENE_FLAG_TICK = 1 shl 12
    const val SCENE_FLAG_HATCH = 1 shl 13
    const val SCENE_FLAG_RIVETS = 1 shl 14
    const val SCENE_FLAG_PAIR_LEFT = 1 shl 15
    const val SCENE_FLAG_PAIR_RIGHT = 1 shl 16
    const val SCENE_FLAG_DOUBLE_DIVIDER = 1 shl 17

    // The key's strikes are in the LCD's light ink, not its dark ink.
    const val SCENE_FLAG_STRIKE_LIGHT_INK = 1 shl 18

    fun labelRole(labelRoles: Int, slot: Int): Int {
        return (labelRoles shr (slot * 4)) and 0xF
    }
}

// The mark upstream draws on a softkey, numbered as radioButtonCatalog.h numbers
// it: a radio button, a check box, or a menu badge, each off or on. The marks are
// in upstream's order, so each one's code is its ordinal, and UNKNOWN is last.
// The overlay lane is decoded once, in fromNative: NO_VALUE is no mark, and a code
// this enum does not number is UNKNOWN, which draws nothing rather than a guessed
// mark. test_keypad_snapshot_wire_contract.py holds the codes to upstream's both
// ways.
internal enum class SoftkeyMark {
    RADIO_FALSE,
    RADIO_TRUE,
    CHECK_FALSE,
    CHECK_TRUE,
    MENU_FALSE,
    MENU_TRUE,
    UNKNOWN,
    ;

    val code: Int?
        get() = if (this == UNKNOWN) null else ordinal

    companion object {
        private val byCode = entries.mapNotNull { mark -> mark.code?.let { it to mark } }.toMap()

        fun fromNative(code: Int): SoftkeyMark? {
            return if (code == KeypadKeySnapshot.NO_VALUE) null else byCode[code] ?: UNKNOWN
        }
    }
}

internal fun KeypadKeySnapshot.labelRole(slot: Int): Int {
    return KeypadSceneContract.labelRole(labelRoles, slot)
}

// Whether a main key's f or g label opens a menu: the scene's f and g
// underline roles, named after the GTK widgets fShiftedUnderline and
// gShiftedUnderline, mean that, whatever shape marks it.
internal fun KeypadKeySnapshot.opensMenu(slot: MainKeyLabelSlot): Boolean {
    return when (slot) {
        MainKeyLabelSlot.F -> labelRole(KeypadSceneContract.LABEL_F) == KeypadSceneContract.TEXT_ROLE_F_UNDERLINE
        MainKeyLabelSlot.G -> labelRole(KeypadSceneContract.LABEL_G) == KeypadSceneContract.TEXT_ROLE_G_UNDERLINE
        MainKeyLabelSlot.PRIMARY, MainKeyLabelSlot.LETTER -> false
    }
}

internal fun KeypadKeySnapshot.hasSceneFlag(flag: Int): Boolean {
    return (sceneFlags and flag) != 0
}

internal data class KeypadSnapshot(
    val keyboardState: KeyboardStateSnapshot,
    // A scene the calculator thread resolved, not EMPTY.
    val hasScene: Boolean,
    val softmenuId: Int,
    val softmenuFirstItem: Int,
    val softmenuItemCount: Int,
    val softmenuVisibleRowOffset: Int,
    val softmenuPage: Int,
    val softmenuPageCount: Int,
    val softmenuHasPreviousPage: Boolean,
    val softmenuHasNextPage: Boolean,
    val softmenuDottedRow: Int,
    val functionPreviewActive: Boolean,
    val functionPreviewKeyCode: Int,
    val functionPreviewRow: Int,
    val functionPreviewState: Int,
    val functionPreviewTimeoutActive: Boolean,
    val functionPreviewReleaseExec: Boolean,
    val functionPreviewNopOrExecuted: Boolean,
    private val keyStates: List<KeypadKeySnapshot>,
) {
    val shiftF: Boolean
        get() = keyboardState.shiftF

    val shiftG: Boolean
        get() = keyboardState.shiftG

    val calcMode: Int
        get() = keyboardState.calcMode

    val userModeEnabled: Boolean
        get() = keyboardState.userModeEnabled

    val alphaOn: Boolean
        get() = keyboardState.alphaOn

    fun keyStateFor(code: Int): KeypadKeySnapshot {
        if (code !in 1..KEY_COUNT) {
            return KeypadKeySnapshot.EMPTY
        }
        return keyStates[code - 1]
    }

    internal fun transformKeyStates(
        transform: (code: Int, keyState: KeypadKeySnapshot) -> KeypadKeySnapshot,
    ): KeypadSnapshot {
        return copy(
            keyStates = keyStates.mapIndexed { index, keyState ->
                transform(index + 1, keyState)
            },
        )
    }

    companion object {
        internal const val KEY_COUNT = 43

        // Codes 1 to MAIN_KEY_COUNT are the main keys, the rest the six softkeys.
        internal const val MAIN_KEY_COUNT = 37

        internal const val LABELS_PER_KEY = 4

        // Slots 0 to 4, the shift, mode, and alpha state, are read by
        // KeyboardStateSnapshot.fromMeta.
        internal const val META_SHIFT_F = 0
        internal const val META_SHIFT_G = 1
        internal const val META_CALC_MODE = 2
        internal const val META_USER_MODE = 3
        internal const val META_ALPHA = 4
        private const val META_SOFTMENU_ID = 5
        private const val META_SOFTMENU_FIRST_ITEM = 6
        private const val META_SOFTMENU_ITEM_COUNT = 7
        private const val META_SOFTMENU_VISIBLE_ROW = 8
        private const val META_SOFTMENU_PAGE = 9
        private const val META_SOFTMENU_PAGE_COUNT = 10
        private const val META_SOFTMENU_HAS_PREVIOUS = 11
        private const val META_SOFTMENU_HAS_NEXT = 12
        private const val META_KEY_ENABLED_OFFSET = 13
        private const val META_SOFTMENU_DOTTED_ROW = META_KEY_ENABLED_OFFSET + KEY_COUNT
        private const val META_FN_PREVIEW_ACTIVE = META_SOFTMENU_DOTTED_ROW + 1
        private const val META_FN_PREVIEW_KEY = META_FN_PREVIEW_ACTIVE + 1
        private const val META_FN_PREVIEW_ROW = META_FN_PREVIEW_KEY + 1
        private const val META_FN_PREVIEW_STATE = META_FN_PREVIEW_ROW + 1
        private const val META_FN_PREVIEW_TIMEOUT_ACTIVE = META_FN_PREVIEW_STATE + 1
        private const val META_FN_PREVIEW_RELEASE_EXEC = META_FN_PREVIEW_TIMEOUT_ACTIVE + 1
        private const val META_FN_PREVIEW_NOP_OR_EXECUTED = META_FN_PREVIEW_RELEASE_EXEC + 1
        private const val META_STYLE_ROLE_OFFSET = META_FN_PREVIEW_NOP_OR_EXECUTED + 1
        private const val META_LABEL_ROLE_OFFSET = META_STYLE_ROLE_OFFSET + KEY_COUNT
        private const val META_LAYOUT_CLASS_OFFSET = META_LABEL_ROLE_OFFSET + KEY_COUNT
        private const val META_SCENE_FLAGS_OFFSET = META_LAYOUT_CLASS_OFFSET + KEY_COUNT
        private const val META_OVERLAY_STATE_OFFSET = META_SCENE_FLAGS_OFFSET + KEY_COUNT
        internal const val META_LENGTH = META_OVERLAY_STATE_OFFSET + KEY_COUNT

        private val EMPTY_KEYS = List(KEY_COUNT) { KeypadKeySnapshot.EMPTY }

        val EMPTY = KeypadSnapshot(
            keyboardState = KeyboardStateSnapshot.EMPTY,
            hasScene = false,
            softmenuId = 0,
            softmenuFirstItem = 0,
            softmenuItemCount = 0,
            softmenuVisibleRowOffset = 0,
            softmenuPage = 0,
            softmenuPageCount = 0,
            softmenuHasPreviousPage = false,
            softmenuHasNextPage = false,
            softmenuDottedRow = -1,
            functionPreviewActive = false,
            functionPreviewKeyCode = 0,
            functionPreviewRow = -1,
            functionPreviewState = 0,
            functionPreviewTimeoutActive = false,
            functionPreviewReleaseExec = false,
            functionPreviewNopOrExecuted = false,
            keyStates = EMPTY_KEYS,
        )

        fun fromNative(meta: IntArray?, labels: Array<String>?): KeypadSnapshot {
            if (meta == null || meta.size < META_LENGTH) {
                return EMPTY
            }

            return NativeDecoder(meta, labels.orEmpty()).decode()
        }

        private class NativeDecoder(
            private val meta: IntArray,
            private val labels: Array<out String>,
        ) {
            fun decode(): KeypadSnapshot {
                return KeypadSnapshot(
                    keyboardState = KeyboardStateSnapshot.fromMeta(meta),
                    hasScene = true,
                    softmenuId = metaAt(META_SOFTMENU_ID),
                    softmenuFirstItem = metaAt(META_SOFTMENU_FIRST_ITEM),
                    softmenuItemCount = metaAt(META_SOFTMENU_ITEM_COUNT),
                    softmenuVisibleRowOffset = metaAt(META_SOFTMENU_VISIBLE_ROW),
                    softmenuPage = metaAt(META_SOFTMENU_PAGE),
                    softmenuPageCount = metaAt(META_SOFTMENU_PAGE_COUNT),
                    softmenuHasPreviousPage = flagAt(META_SOFTMENU_HAS_PREVIOUS),
                    softmenuHasNextPage = flagAt(META_SOFTMENU_HAS_NEXT),
                    softmenuDottedRow = metaAt(META_SOFTMENU_DOTTED_ROW),
                    functionPreviewActive = flagAt(META_FN_PREVIEW_ACTIVE),
                    functionPreviewKeyCode = metaAt(META_FN_PREVIEW_KEY),
                    functionPreviewRow = metaAt(META_FN_PREVIEW_ROW),
                    functionPreviewState = metaAt(META_FN_PREVIEW_STATE),
                    functionPreviewTimeoutActive = flagAt(META_FN_PREVIEW_TIMEOUT_ACTIVE),
                    functionPreviewReleaseExec = flagAt(META_FN_PREVIEW_RELEASE_EXEC),
                    functionPreviewNopOrExecuted = flagAt(META_FN_PREVIEW_NOP_OR_EXECUTED),
                    keyStates = List(KEY_COUNT, ::decodeKeyState),
                )
            }

            private fun decodeKeyState(index: Int): KeypadKeySnapshot {
                return KeypadKeySnapshot(
                    primaryLabel = labelAt(index, KeypadSceneContract.LABEL_PRIMARY),
                    fLabel = labelAt(index, KeypadSceneContract.LABEL_F),
                    gLabel = labelAt(index, KeypadSceneContract.LABEL_G),
                    letterLabel = labelAt(index, KeypadSceneContract.LABEL_LETTER),
                    isEnabled = keyFlagAt(META_KEY_ENABLED_OFFSET, index),
                    styleRole = keyMetaAt(META_STYLE_ROLE_OFFSET, index),
                    labelRoles = keyMetaAt(META_LABEL_ROLE_OFFSET, index),
                    layoutClass = keyMetaAt(META_LAYOUT_CLASS_OFFSET, index),
                    sceneFlags = keyMetaAt(META_SCENE_FLAGS_OFFSET, index),
                    mark = SoftkeyMark.fromNative(keyMetaAt(META_OVERLAY_STATE_OFFSET, index)),
                )
            }

            private fun labelAt(index: Int, slot: Int): String {
                return labels.getOrElse(index * LABELS_PER_KEY + slot) { "" }
            }

            private fun metaAt(offset: Int): Int = meta[offset]

            private fun flagAt(offset: Int): Boolean = metaAt(offset) != 0

            private fun keyMetaAt(offset: Int, index: Int): Int = meta[offset + index]

            private fun keyFlagAt(offset: Int, index: Int): Boolean = keyMetaAt(offset, index) != 0
        }
    }
}

internal data class KeyboardStateSnapshot(
    val shiftF: Boolean,
    val shiftG: Boolean,
    val calcMode: Int,
    val userModeEnabled: Boolean,
    val alphaOn: Boolean,
) {
    companion object {
        val EMPTY = KeyboardStateSnapshot(
            shiftF = false,
            shiftG = false,
            calcMode = 0,
            userModeEnabled = false,
            alphaOn = false,
        )

        // The keypad scene's meta lane, at the offsets KeypadSnapshot declares and
        // test_keypad_snapshot_wire_contract.py holds to native's.
        fun fromMeta(meta: IntArray?): KeyboardStateSnapshot {
            if (meta == null || meta.size <= KeypadSnapshot.META_ALPHA) {
                return EMPTY
            }

            return KeyboardStateSnapshot(
                shiftF = meta[KeypadSnapshot.META_SHIFT_F] != 0,
                shiftG = meta[KeypadSnapshot.META_SHIFT_G] != 0,
                calcMode = meta[KeypadSnapshot.META_CALC_MODE],
                userModeEnabled = meta[KeypadSnapshot.META_USER_MODE] != 0,
                alphaOn = meta[KeypadSnapshot.META_ALPHA] != 0,
            )
        }
    }
}
