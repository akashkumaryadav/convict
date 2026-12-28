/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.skills

import com.skynet.jarvis.os.UiNode

/**
 * Password, PIN and OTP fields (FR-30, FR-40): never recorded, never learned, never typed by a replay.
 * One policy, one place: [com.skynet.jarvis.safety.SecretFields]. Recorder events don't always say
 * whether a field is editable, so the string form treats it as one (the cautious choice).
 */
object SecretField {
    /** [password] = the node's isPassword flag. */
    fun isSecret(password: Boolean, hint: String, viewId: String, desc: String = ""): Boolean =
        com.skynet.jarvis.safety.SecretFields.isSecret(password, true, hint, viewId, desc)

    fun isSecret(n: UiNode): Boolean = n.secret || isSecret(n.password, n.hint, n.viewId, if (n.editable) n.desc else "")
}
