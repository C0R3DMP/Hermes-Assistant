package com.openclaw.assistant.ui.voice

/**
 * Capabilities the local voice fast path may run.
 *
 * The Mobile Bridge advertises only the groups the user allowed for external
 * agents. A spoken, read-only question about this device must not depend on
 * that setting: when the group is off, `LocalVoiceIntentRouter` finds no
 * capability and the sentence leaves the phone for the LLM. That is exactly
 * how "كم مستوى الصوت" reached the model while Voice Mode was open.
 *
 * Only permission-free readers are added here. Every command that changes the
 * device or needs a runtime permission stays behind the bridge opt-in.
 */
object LocalVoiceAvailability {

    /** Read-only readers that need no permission and no bridge opt-in. */
    val ALWAYS_LOCAL: Set<String> = setOf(
        "audio.volume.get",
        "brightness.get",
    )

    /** Bridge-visible capabilities plus the safe local readers. */
    fun resolve(bridgeVisible: Set<String>): Set<String> = bridgeVisible + ALWAYS_LOCAL
}
