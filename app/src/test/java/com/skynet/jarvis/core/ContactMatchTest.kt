/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ContactMatchTest {
    private val names = listOf("Vishwa Sharma", "Papa", "Bhaiya", "Rohit Office", "Mummy")

    @Test fun devanagariName() = assertEquals("Vishwa Sharma", ContactMatch.best("विश्वा", names))
    @Test fun misheardName() = assertEquals("Vishwa Sharma", ContactMatch.best("बैसा", names))
    @Test fun firstNameOnly() = assertEquals("Rohit Office", ContactMatch.best("rohit", names))
    @Test fun noMatch() = assertNull(ContactMatch.best("zebra", names))
}
