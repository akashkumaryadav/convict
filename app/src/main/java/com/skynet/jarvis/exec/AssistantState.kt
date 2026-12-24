/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.exec

import com.skynet.jarvis.agent.Phase
import com.skynet.jarvis.agent.TaskState

/** The one compact "what is Skynet doing" state (FR-20), for the pill, card and notification. */
enum class AssistantState {
    IDLE, LISTENING, WORKING, NEEDS_INPUT, REVIEW, COMPLETED, STOPPED, ERROR;

    companion object {
        fun of(task: TaskState?): AssistantState = when (task?.phase) {
            null -> IDLE
            Phase.LISTENING -> LISTENING
            Phase.WORKING -> WORKING
            Phase.YOUR_TURN -> if (task.confirmation != null) REVIEW else NEEDS_INPUT
            Phase.HANDED_OFF -> NEEDS_INPUT
            Phase.DONE -> COMPLETED
            Phase.FAILED -> ERROR
            Phase.CANCELLED -> STOPPED
        }
    }
}
