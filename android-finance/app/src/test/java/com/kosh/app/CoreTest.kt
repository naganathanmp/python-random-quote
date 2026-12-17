package com.kosh.app

import com.kosh.app.core.AssetKind
import com.kosh.app.core.Cards
import com.kosh.app.core.Duplicates
import com.kosh.app.core.ManualAsset
import com.kosh.app.core.ManualKind
import com.kosh.app.core.CasParser
import com.kosh.app.core.Categorizer
import com.kosh.app.core.Category
import com.kosh.app.core.Channel
import com.kosh.app.core.ChargeDetector
import com.kosh.app.core.ContractNoteParser
import com.kosh.app.core.Direction
import com.kosh.app.core.Gains
import com.kosh.app.core.Insights
import com.kosh.app.core.Money
import com.kosh.app.core.Period
import com.kosh.app.core.RecurringDetector
import com.kosh.app.core.Side
import com.kosh.app.core.StatementParser
import com.kosh.app.core.TradebookParser
import com.kosh.app.core.TxnLite
import com.kosh.app.core.TxnParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** All messages and statements here are synthetic. */
class CoreTest {
    private val today = LocalDate.of(2026, 12, 17)

    @Test fun upiDebitAlert() {
        val t = TxnParser.parse("Sent Rs.499.00 From HDFC Bank A/C *1234 To NETFLIX On 05/12/26 Ref 634512345678 Not You? Call 18002586161/SMS BLOCK UPI to 7308080808", today)!!
        assertEquals(49_900L, t.amountPaise)
        assertEquals(Direction.DEBIT, t.direction)
        assertEquals(Channel.UPI, t.channel)
        assertEquals("Netflix", t.merchant)
        assertEquals("1234", t.account)
        assertEquals(LocalDate.of(2026, 12, 5), t.date)
        assertEquals("634512345678", t.ref)
        assertEquals(Category.SUBSCRIPTIONS, Categorizer.categorize(t.merchant, "", t.direction, t.channel))
    }

    @Test fun cardSpendIgnoresAvailableLimit() {
        val t = TxnParser.parse("INR 1,250.00 spent on ICICI Bank Card XX5678 on 10-Dec-26 at SWIGGY. Avl Limit: INR 45,000.00. If not you, call 1800 1080.", today)!!
        assertEquals(125_000L, t.amountPaise)
        assertEquals(Channel.CARD, t.channel)
        assertEquals("Swiggy", t.merchant)
        assertEquals("5678", t.account)
        assertEquals(LocalDate.of(2026, 12, 10), t.date)
        assertEquals(Category.FOOD, Categorizer.categorize(t.merchant, "", t.direction, t.channel))
    }

    @Test fun salaryCreditWithBalance() {
        val raw = "Rs 85,000.00 credited to A/c XX1234 on 01-12-2026 by NEFT from ACME TECHNOLOGIES PVT LTD SALARY DEC. Avl Bal Rs 1,02,345.50"
        val t = TxnParser.parse(raw, today)!!
        assertEquals(Direction.CREDIT, t.direction)
        assertEquals(8_500_000L, t.amountPaise)
        assertEquals(10_234_550L, t.balancePaise)
        assertEquals(Category.SALARY, Categorizer.categorize(t.merchant, raw, t.direction, t.channel))
    }

    @Test fun otpsPromotionsAndRemindersAreNotTransactions() {
        assertNull(TxnParser.parse("123456 is your OTP for txn of Rs 500 at Amazon. Do not share.", today))
        assertNull(TxnParser.parse("Rs 2,999 will be debited on 20-12-2026 towards your e-mandate for NETFLIX", today))
        assertNull(TxnParser.parse("You are eligible for a pre-approved loan of Rs 5,00,000. Apply now!", today))
    }

    @Test fun userCorrectionBeatsRules() {
        val rules = mapOf(TxnParser.merchantKey("Swiggy") to Category.GROCERIES)
        assertEquals(Category.GROCERIES, Categorizer.categorize("Swiggy", "", Direction.DEBIT, Channel.UPI, rules))
        assertEquals(Category.BILLS, Categorizer.categorize("Airtel Recharge", "", Direction.DEBIT, Channel.UPI))
    }

    @Test fun hiddenCharges() {
        assertNotNull(ChargeDetector.reason("Late Payment Fee", "", Direction.DEBIT, false))
        assertNotNull(ChargeDetector.reason("Markup Fee", "DCC MARKUP", Direction.DEBIT, false))
        assertNotNull(ChargeDetector.reason("Amazon Web Services", "", Direction.DEBIT, true))
        assertNull(ChargeDetector.reason("Swiggy", "", Direction.DEBIT, false))
        assertNull(ChargeDetector.reason("Late Payment Fee Reversal", "", Direction.CREDIT, false))
    }

    @Test fun findsMonthlySubscriptionAndPriceRise() {
        val d = LocalDate.of(2026, 8, 5)
        val txns = listOf(499_00L, 499_00L, 499_00L, 649_00L).mapIndexed { i, a -> TxnLite("Netflix", d.plusMonths(i.toLong()), a, Direction.DEBIT, Category.SUBSCRIPTIONS) } +
            TxnLite("Swiggy", d, 300_00, Direction.DEBIT, Category.FOOD) + TxnLite("Swiggy", d.plusDays(3), 520_00, Direction.DEBIT, Category.FOOD)
        val r = RecurringDetector.detect(txns, today)
        assertEquals(1, r.size)
        assertEquals(Period.MONTHLY, r[0].period)
        assertEquals(LocalDate.of(2026, 12, 5), r[0].nextDue)
        assertTrue(r[0].active)
        assertEquals(30.06, r[0].priceChangePct!!, 0.1)
        assertTrue(Insights.suggestions(txns, r, today).any { it.title.startsWith("Netflix went up") })
    }

    @Test fun bankStatementUsesRunningBalance() {
        val text = """
            01/11/2026 Opening Balance 50,000.00
            02/11/2026 UPI-SWIGGY-swiggy@icici 0000123456789 450.00 49,550.00
            03/11/2026 03/11/2026 NEFT CR-ACME SALARY 85,000.00 1,34,550.00
        """.trimIndent()
        val rows = StatementParser.rows(text)
        assertEquals(2, rows.size)
        assertEquals(Direction.DEBIT, rows[0].direction); assertEquals(45_000L, rows[0].amountPaise); assertEquals("UPI-SWIGGY-swiggy@icici", rows[0].description)
        assertEquals(Direction.CREDIT, rows[1].direction); assertEquals(8_500_000L, rows[1].amountPaise)
    }

    @Test fun cardStatementRowsAndSummary() {
        val text = """
            05/11/2026 AMAZON PAY INDIA 2,499.00
            08/11/2026 PAYMENT RECEIVED - THANK YOU 15,000.00 Cr
            12/11/2026 LATE PAYMENT FEE 1,000.00
            Total Amount Due Rs. 18,499.00  Minimum Amount Due Rs. 925.00  Payment Due Date 28/11/2026
        """.trimIndent()
        val rows = StatementParser.rows(text)
        assertEquals(listOf(Direction.DEBIT, Direction.CREDIT, Direction.DEBIT), rows.map { it.direction })
        val s = StatementParser.cardSummary(text)!!
        assertEquals(1_849_900L, s.totalDuePaise); assertEquals(92_500L, s.minDuePaise); assertEquals(LocalDate.of(2026, 11, 28), s.dueDate)
    }

    @Test fun camsCasGivesTradesSnapshotAndGains() {
        val text = """
            Folio No: 1234567 / 89
            B123-Axis Bluechip Fund - Direct Growth (Advisor: DIRECT) - ISIN: INF846K01DP8 Registrar : KFINTECH
            01-Feb-2025 Purchase - SIP 5,000.00 110.473 45.2600 110.473
            01-Mar-2025 Purchase - SIP 5,000.00 105.000 47.6190 215.473
            10-Jun-2026 Redemption (2,750.00) (50.000) 55.0000 165.473
            Closing Unit Balance: 165.473 NAV on 15-Dec-2026: INR 56.1230 Total Cost Value: 7,553.00 Market Value on 15-Dec-2026: INR 9,286.94
            INE002A01018 RELIANCE INDUSTRIES LIMITED 10 2,950.00 29,500.00
        """.trimIndent()
        val cas = CasParser.parse(text, today)
        assertEquals(3, cas.trades.size)
        assertEquals("Axis Bluechip Fund - Direct Growth", cas.trades[0].name)
        assertEquals(Side.SELL, cas.trades[2].side)
        assertEquals(2, cas.snapshots.size)
        assertEquals(165.473, cas.snapshots[0].units, 1e-6)
        assertEquals(928_694L, cas.snapshots[0].valuePaise)
        assertEquals(AssetKind.EQUITY, cas.snapshots[1].kind)
        val (pos, real) = Gains.run(cas.trades)
        assertEquals(165.473, pos.single().qty, 1e-6)
        assertEquals(48_700L, real.single().gainPaise)
        assertTrue(real.single().longTerm)
    }

    @Test fun tradebookFifoAndTax() {
        val csv = """
            symbol,isin,trade_date,exchange,segment,series,trade_type,auction,quantity,price,trade_id,order_id,order_execution_time
            INFY,INE009A01021,2024-01-10,NSE,EQ,EQ,buy,false,10.000000,1500.000000,1,2,2024-01-10T10:00:00
            INFY,INE009A01021,2025-03-10,NSE,EQ,EQ,sell,false,4.000000,1800.000000,3,4,2025-03-10T10:00:00
            TCS,INE467B01029,2025-01-10,NSE,EQ,EQ,buy,false,2,4000,5,6,x
            TCS,INE467B01029,2025-02-10,NSE,EQ,EQ,sell,false,2,4500,7,8,x
        """.trimIndent()
        val trades = TradebookParser.parse(csv)
        assertEquals(4, trades.size)
        val (pos, real) = Gains.run(trades)
        assertEquals(6.0, pos.single().qty, 1e-9)
        assertEquals(900_000L, pos.single().investedPaise)
        val infy = real.first { it.key == "INE009A01021" }
        assertEquals(120_000L, infy.gainPaise); assertTrue(infy.longTerm)
        val tax = Gains.tax(real, 2024)
        assertEquals(100_000L, tax.stcgPaise) // TCS ₹1,000 short term
        assertEquals(20_000L, tax.taxPaise) // 20% of STCG; LTCG is under the ₹1.25 lakh exemption
    }

    @Test fun contractNote() {
        val text = "Trade Date: 12/03/2026\n1300000012345 10:15:22 5550001 10:15:22 RELIANCE INDUSTRIES LTD / INE002A01018 B 10 2950.00 0.00 2950.00 -29500.00"
        val t = ContractNoteParser.parse(text).single()
        assertEquals(Side.BUY, t.side); assertEquals(10.0, t.qty, 0.0); assertEquals(2950.0, t.price, 0.0)
        assertEquals(LocalDate.of(2026, 3, 12), t.date)
        assertEquals("RELIANCE INDUSTRIES LTD", t.name)
    }

    @Test fun xirrAndMoney() {
        assertEquals(0.10, Gains.xirr(listOf(LocalDate.of(2025, 1, 1) to -10_000.0, LocalDate.of(2026, 1, 1) to 11_000.0))!!, 0.001)
        assertEquals(123_456_789L, Money.paise("12,34,567.89"))
        assertEquals("₹12.35 L", Money.short(123_456_789L))
        assertEquals(2025, Gains.fy(LocalDate.of(2026, 3, 31)))
    }

    @Test fun duplicateCharges() {
        fun t(day: Int, amt: Long, m: String = "Amazon", acc: String? = "1234") = TxnLite(m, LocalDate.of(2026, 5, day), amt, Direction.DEBIT, Category.SHOPPING, account = acc)
        val d = Duplicates.find(listOf(t(1, 99_900), t(2, 99_900), t(9, 99_900), t(3, 5_000), t(3, 5_000), t(4, 50_000, acc = "9999"), t(4, 50_000)))
        assertEquals(1, d.size) // ₹999 twice in a day; ₹50 coffees and different cards are not flagged
        assertEquals(LocalDate.of(2026, 5, 2), d.single().second.date)
    }

    @Test fun cardCycleAndManualAssets() {
        val due = LocalDate.of(2026, 5, 20) // statement around 30 Apr
        val txns = listOf(
            TxnLite("Swiggy", LocalDate.of(2026, 4, 25), 50_000, Direction.DEBIT, Category.FOOD), // billed already
            TxnLite("Swiggy", LocalDate.of(2026, 5, 3), 60_000, Direction.DEBIT, Category.FOOD),
            TxnLite("Myntra", LocalDate.of(2026, 5, 4), 200_000, Direction.DEBIT, Category.SHOPPING),
            TxnLite("Myntra", LocalDate.of(2026, 5, 6), 50_000, Direction.CREDIT, Category.REFUND),
            TxnLite("Payment", LocalDate.of(2026, 5, 7), 500_000, Direction.CREDIT, Category.CARD_PAYMENT),
        )
        val c = Cards.cycle(txns, due, LocalDate.of(2026, 5, 10))
        assertEquals(210_000L, c.unbilledPaise)
        assertEquals(Category.SHOPPING, c.byCategory.first().first)

        val today = LocalDate.of(2026, 6, 15)
        val rd = ManualAsset("RD", ManualKind.RD, 100_000, monthlyPaise = 500_000, start = LocalDate.of(2026, 1, 5))
        assertEquals(2_600_000L, rd.valueOn(today)) // 5 months of ₹5,000 on top of ₹1,000
        val loan = ManualAsset("Car loan", ManualKind.LOAN, 10_000_000, monthlyPaise = 1_000_000, start = LocalDate.of(2026, 1, 1))
        assertEquals(-5_000_000L, loan.netWorthPaise(today))
        assertEquals(0L, loan.copy(include = false).netWorthPaise(today))
        assertEquals(0L, ManualAsset("Health", ManualKind.INSURANCE, 50_000_000).netWorthPaise(today))
    }
}
