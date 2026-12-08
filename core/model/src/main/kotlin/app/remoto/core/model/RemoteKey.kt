package app.remoto.core.model

/** Protocol-independent remote keys. Each adapter maps them to its own codes. */
enum class RemoteKey {
    POWER, POWER_ON, POWER_OFF,
    UP, DOWN, LEFT, RIGHT, OK, BACK, HOME, MENU,
    PLAY, PAUSE, PLAY_PAUSE, STOP, FAST_FORWARD, REWIND, NEXT, PREVIOUS,
    VOLUME_UP, VOLUME_DOWN, MUTE,
    CHANNEL_UP, CHANNEL_DOWN,
    INPUT, INFO, GUIDE, SETTINGS, SEARCH, ASSISTANT, CAPTIONS,
    DIGIT_0, DIGIT_1, DIGIT_2, DIGIT_3, DIGIT_4, DIGIT_5, DIGIT_6, DIGIT_7, DIGIT_8, DIGIT_9,
    RED, GREEN, YELLOW, BLUE,
    DEL, ENTER,
}

/** PRESS = down+up. DOWN/UP let the UI implement hold-to-repeat (e.g. volume) where supported. */
enum class KeyAction { PRESS, DOWN, UP }

/** Features an adapter may or may not support; the UI hides what is missing. */
enum class TvCapability {
    KEYS,
    TEXT_INPUT,
    APP_LAUNCH,
    VOLUME_SET,
    VOLUME_STATE,
    POWER_STATE,
    POWER_ON_OVER_NETWORK,
    /** A mouse-like cursor (e.g. for the TV's web browser): [TvController.movePointer], `pointerClick`, `scroll`. */
    POINTER,
}
