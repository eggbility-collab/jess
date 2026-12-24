package com.eggbility.jess

/** Visible assistant states. Labels are shown in the chat status line. */
enum class AssistantState(val label: String) {
    IDLE("Idle"),
    LISTENING("Listening..."),
    PROCESSING("Processing..."),
    EXECUTING("Executing"),
    SPEAKING("Speaking..."),
    ERROR("Error"),
    OFFLINE("Offline")
}
