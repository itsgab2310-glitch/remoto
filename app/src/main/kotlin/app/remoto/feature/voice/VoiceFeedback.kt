package app.remoto.feature.voice

import app.remoto.core.ui.UiError

/** What the remote did with a spoken phrase, shown under the recognized text. */
sealed interface VoiceFeedback {
    /** [command] was sent (or started, for scenes and power-on). */
    data class Done(val command: VoiceCommand) : VoiceFeedback

    data class NotUnderstood(val text: String) : VoiceFeedback

    data class MacroNotFound(val name: String) : VoiceFeedback

    /** Understood, but the TV cannot receive it now. */
    data class Failed(val error: UiError) : VoiceFeedback
}
