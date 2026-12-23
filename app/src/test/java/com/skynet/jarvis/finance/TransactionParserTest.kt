/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.finance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TransactionParserTest {

    @Test fun bankDebitToVpa() {
        val t = TransactionParser.parse("Rs.450.00 debited from A/c XX1234 on 23-12-26 to VPA swiggy@icici. Ref 1234")
        assertNotNull(t); t!!
        assertEquals(450.0, t.amount, 0.001)
        assertTrue(t.isDebit)
        assertEquals("swiggy@icici", t.merchant)
        assertEquals("food", t.category)
    }

    @Test fun upiAppPaidToShop() {
        val t = TransactionParser.parse("You paid ₹120 to Sharma General Store")!!
        assertEquals(120.0, t.amount, 0.001)
        assertTrue(t.isDebit)
        assertEquals("Sharma General Store", t.merchant)
        assertEquals("groceries", t.category)
    }

    @Test fun creditWithCommas() {
        val t = TransactionParser.parse("INR 2,000.00 credited to your a/c XX9876")!!
        assertEquals(2000.0, t.amount, 0.001)
        assertFalse(t.isDebit)
    }

    @Test fun creditCardSpendIsDebit() {
        val t = TransactionParser.parse("Credit Card XX1234 spent Rs 1,299 at AMAZON on 23-Dec")!!
        assertTrue(t.isDebit)
        assertEquals(1299.0, t.amount, 0.001)
        assertEquals("AMAZON", t.merchant)
        assertEquals("shopping", t.category)
    }

    @Test fun otpIsIgnored() {
        assertNull(TransactionParser.parse("Your OTP for txn of Rs 500 is 123456"))
    }

    @Test fun noDirectionIsIgnored() {
        assertNull(TransactionParser.parse("Get Rs 500 off on your next order"))
    }

    @Test fun categoryFromTextWhenNoMerchant() {
        val t = TransactionParser.parse("Uber trip Rs 230 paid via UPI")!!
        assertEquals("travel", t.category)
    }

    @Test fun keywordsNeedWordStart() {
        assertEquals("other", TransactionParser.categorize("Coca cola corner", ""))
        assertEquals("travel", TransactionParser.categorize("OLA cabs", ""))
    }
}
