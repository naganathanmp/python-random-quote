package com.tareimbursement.app

import com.tareimbursement.app.core.Splits
import com.tareimbursement.app.core.Splits.Debt
import com.tareimbursement.app.core.Splits.Flow
import com.tareimbursement.app.core.Splits.Mode
import com.tareimbursement.app.core.UpiLink
import com.tareimbursement.app.core.UpiLink.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v2.6 Personal splits: the arithmetic and the UPI link. */
class SplitsTest {
    @Test fun everyModeAddsUpToTheLastPaisa() {
        assertEquals(mapOf("a" to 3334L, "b" to 3333L, "c" to 3333L), Splits.split(100_00, Mode.EQUAL, mapOf("a" to 1, "b" to 1, "c" to 1)).shares)
        assertEquals(mapOf("a" to 50_00L, "b" to 25_00L, "c" to 25_00L), Splits.split(100_00, Mode.SHARES, mapOf("a" to 200, "b" to 100, "c" to 100)).shares)
        assertEquals(mapOf("a" to 60_00L, "b" to 40_00L), Splits.split(100_00, Mode.PERCENT, mapOf("a" to 60_00, "b" to 40_00)).shares)
        assertEquals("₹10 left to assign", Splits.split(100_00, Mode.AMOUNT, mapOf("a" to 90_00)).error)
        assertEquals("5% too much", Splits.split(100_00, Mode.PERCENT, mapOf("a" to 105_00)).error)
        assertNotNull(Splits.split(100_00, Mode.EQUAL, emptyMap()).error)
        val r = java.util.Random(7)
        repeat(2000) {
            val total = 1 + (r.nextDouble() * Splits.MAX_PAISE).toLong(); val n = 1 + r.nextInt(12)
            val s = Splits.split(total, Mode.SHARES, (0 until n).associate { i -> "p$i" to (1L + r.nextInt(100_000)) })
            assertNull(s.error); assertEquals(total, s.shares.values.sum()); assertTrue(s.shares.values.all { it >= 0 })
        }
    }

    @Test fun adjustSplitsTheRestEqually() {
        // ₹1,000 between three, one of whom had a ₹100 dessert: 300 + 100, 300, 300.
        assertEquals(mapOf("a" to 400_00L, "b" to 300_00L, "c" to 300_00L), Splits.split(1000_00, Mode.ADJUST, mapOf("a" to 100_00, "b" to 0, "c" to 0)).shares)
        assertEquals("₹50 too much", Splits.split(100_00, Mode.ADJUST, mapOf("a" to 150_00, "b" to 0)).error)
        assertNotNull(Splits.split(100_00, Mode.ADJUST, emptyMap()).error)
        assertEquals(mapOf("a" to 100_00L), Splits.split(100_00, Mode.ADJUST, mapOf("a" to 100_00, "b" to 0)).shares)
        val r = java.util.Random(5)
        repeat(1000) {
            val total = 1L + r.nextInt(1_000_000); val n = 1 + r.nextInt(8)
            val s = Splits.split(total, Mode.ADJUST, (0 until n).associate { i -> "p$i" to r.nextInt((total / n).toInt() + 1).toLong() })
            assertNull(s.error); assertEquals(total, s.shares.values.sum())
        }
    }

    @Test fun foreignAmountsBecomeWholePaise() {
        assertEquals(1040_00L, Splits.convert("12.5", "83.2")); assertEquals(33L, Splits.convert("0.1", "3.333333"))
        assertEquals(341_880L, Splits.convert("12.345", "276.938"))
        for ((a, r) in listOf("" to "83", "10" to "", "0" to "83", "10" to "0", "-1" to "83", "x" to "83", "999999999" to "999")) assertNull("$a at $r", Splits.convert(a, r))
    }

    @Test fun payingTheDebtsAlwaysSettlesTheGroup() {
        val r = java.util.Random(11)
        repeat(1000) {
            val people = (0 until 2 + r.nextInt(6)).map { "p$it" }
            val flows = (0 until 1 + r.nextInt(8)).map {
                val total = 1L + r.nextInt(500_000)
                Flow(Splits.allocate(total, people.associateWith { r.nextInt(3).toLong() }.ifZero(people)), Splits.allocate(total, people.associateWith { r.nextInt(3).toLong() }.ifZero(people)))
            }
            for (combine in listOf(true, false)) {
                val debts = Splits.debts(flows, combine)
                assertTrue(debts.all { it.paise > 0 && it.from != it.to })
                assertTrue("settled", Splits.net(flows + debts.map { Flow(mapOf(it.from to it.paise), mapOf(it.to to it.paise)) }).isEmpty())
                if (combine) assertTrue(debts.size < people.size)
            }
        }
    }
    private fun Map<String, Long>.ifZero(p: List<String>) = if (values.sum() == 0L) mapOf(p[0] to 1L) else this

    @Test fun fewerPaymentsSkipsTheMiddlePerson() {
        val flows = listOf(Flow(mapOf("b" to 100L), mapOf("a" to 100L)), Flow(mapOf("c" to 100L), mapOf("b" to 100L)))
        assertEquals(listOf(Debt("a", "c", 100)), Splits.debts(flows, combine = true))
        assertEquals(setOf(Debt("a", "b", 100), Debt("b", "c", 100)), Splits.debts(flows, combine = false).toSet())
    }

    @Test fun amountsAreReadStrictly() {
        assertEquals(125050L, Splits.parsePaise("1,250.50")); assertEquals(5L, Splits.parsePaise("0.05"))
        for (bad in listOf("", "abc", "1.234", "-5", "100000000", "1e9")) assertNull(bad, Splits.parsePaise(bad))
    }

    @Test fun linkHasThePersonAndAmountAndNoMerchantFields() {
        assertEquals("upi://pay?pa=ravi.k@okhdfcbank&pn=Ravi%20%26%20Co&am=900.50&cu=INR&tn=Goa%20trip", UpiLink.build("ravi.k@okhdfcbank", "Ravi & Co", 90050, "Goa trip"))
        // Text in a group's name can never change the amount or the receiver.
        val l = UpiLink.build("ravi@ybl", "R&am=1&pa=x@y", 90000, "Trip&am=1&pa=eve@ybl")
        assertEquals(listOf("pa", "pn", "am", "cu", "tn"), l.substringAfter('?').split('&').map { it.substringBefore('=') })
        assertTrue(l.contains("&am=900.00&"))
        for (bad in listOf("", "ravi", "ravi@", "@ybl", "a b@ybl", "ravi@ybl&am=1")) assertFalse(bad, UpiLink.isValidId(bad))
    }

    @Test fun repliesFromDifferentAppsAreUnderstood() {
        assertEquals(UpiLink.Reply(Outcome.SUCCESS, "412345678901"), UpiLink.parseReply("txnId=AXI1&responseCode=00&Status=SUCCESS&txnRef=&ApprovalRefNo=412345678901"))
        assertEquals(UpiLink.Reply(Outcome.SUCCESS, "T99"), UpiLink.parseReply("txnId=T99&responseCode=0&ApprovalRefNo=null&status=success"))
        assertEquals(Outcome.PENDING, UpiLink.parseReply("Status=SUBMITTED").outcome)
        assertEquals(Outcome.FAILED, UpiLink.parseReply("Status=FAILURE&responseCode=ZM").outcome)
        for (s in listOf(null, "", "undefined", "Status=")) assertEquals(Outcome.UNKNOWN, UpiLink.parseReply(s).outcome)
    }
}
