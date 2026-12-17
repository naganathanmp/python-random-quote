package com.kosh.app.core

import java.time.LocalDate

data class StatementRow(val date: LocalDate, val description: String, val amountPaise: Long, val direction: Direction, val balancePaise: Long?)

/** Credit card bill: what is due and when. */
data class CardSummary(val totalDuePaise: Long, val minDuePaise: Long?, val dueDate: LocalDate?)

/**
 * Reads the text of a bank or credit card statement (from a PDF or CSV). Works on any layout
 * where each row starts with a date and ends with amounts; the debit/credit side comes from a
 * Cr/Dr marker or, on bank statements, from how the running balance moves.
 */
object StatementParser {
    private val ROW_DATE = Regex("""^\s*(\d{1,2}[-/.]\d{1,2}[-/.]\d{2,4}|\d{1,2}[- ]?[A-Za-z]{3}[- ,]?\s?\d{2,4}|\d{4}-\d{2}-\d{2})\s+(.*)$""")
    private val AMT = Regex("""(?<![\w.])(-?[\d,]*\d\.\d{2})(\s*(?:Cr|CR|cr|Dr|DR|dr|C|D)\b)?""")
    private val SECOND_DATE = Regex("""^(\d{1,2}[-/.]\d{1,2}[-/.]\d{2,4}|\d{1,2}[- ]?[A-Za-z]{3}[- ]?\d{2,4})\s+""")
    private val CREDIT_WORDS = Regex("""(?i)payment received|thank you|refund|reversal|cashback|credited|neft cr|imps cr|by transfer|salary|interest|dividend""")

    fun rows(text: String): List<StatementRow> {
        val out = mutableListOf<StatementRow>()
        var prevBalance: Long? = null
        for (line in text.lines()) {
            val m = ROW_DATE.find(line) ?: continue
            val date = TxnParser.parseDate(m.groupValues[1].replace(",", "")) ?: continue
            var rest = m.groupValues[2]
            SECOND_DATE.find(rest)?.let { rest = rest.substring(it.range.last + 1) } // value date column
            val amts = AMT.findAll(rest).toList()
            if (amts.isEmpty()) continue
            val desc = rest.substring(0, amts.first().range.first).replace(Regex("""\s+\d{8,}\s*$"""), "").trim()
            if (desc.isBlank() || Regex("(?i)opening balance|closing balance|total").containsMatchIn(desc)) {
                prevBalance = amts.last().let { Money.paise(it.groupValues[1]) } ?: prevBalance
                continue
            }
            val marker = { r: MatchResult -> r.groupValues[2].trim().lowercase() }
            val (amountM, balance) = if (amts.size >= 2) amts[amts.size - 2] to Money.paise(amts.last().groupValues[1]) else amts.first() to null
            val amount = Money.paise(amountM.groupValues[1])?.let { kotlin.math.abs(it) } ?: continue
            if (amount == 0L) continue
            val mk = marker(amountM)
            val dir = when {
                mk.startsWith("c") -> Direction.CREDIT
                mk.startsWith("d") -> Direction.DEBIT
                balance != null && prevBalance != null -> if (balance > prevBalance) Direction.CREDIT else Direction.DEBIT
                amountM.groupValues[1].startsWith("-") -> Direction.CREDIT
                CREDIT_WORDS.containsMatchIn(desc) -> Direction.CREDIT
                else -> Direction.DEBIT
            }
            out += StatementRow(date, desc, amount, dir, balance)
            if (balance != null) prevBalance = balance
        }
        return out
    }

    fun cardSummary(text: String): CardSummary? {
        val flat = text.replace(Regex("\\s+"), " ")
        fun amount(label: String) = Regex("""(?i)(?:$label)[^0-9₹]{0,40}(?:₹|rs\.?|inr)?\s*([\d,]+\.\d{2})""").find(flat)?.groupValues?.get(1)?.let(Money::paise)
        val total = amount("total (?:amount )?due|total outstanding|amount payable") ?: return null
        val due = Regex("""(?i)(?:payment )?due date[^0-9A-Za-z]{0,20}(\d{1,2}[-/ ]?(?:\d{1,2}|[A-Za-z]{3})[-/ ,]?\s?\d{2,4})""").find(flat)?.groupValues?.get(1)?.let { TxnParser.parseDate(it.replace(",", "")) }
        return CardSummary(total, amount("min(?:imum)? (?:amount )?due"), due)
    }
}

enum class Side { BUY, SELL }
enum class AssetKind(val label: String) { EQUITY("Stocks"), MUTUAL_FUND("Mutual funds"), OTHER("Other") }

data class Trade(
    val date: LocalDate, val key: String, val name: String, val kind: AssetKind, val side: Side,
    val qty: Double, val price: Double, val source: String,
)

/** Latest value of a holding from a statement (the statement's own price). */
data class Snapshot(val key: String, val name: String, val kind: AssetKind, val units: Double, val price: Double, val valuePaise: Long, val costPaise: Long?, val asOf: LocalDate)

data class CasResult(val trades: List<Trade>, val snapshots: List<Snapshot>)

/**
 * Consolidated Account Statements: CAMS / KFintech (mutual funds, with every purchase, SIP and
 * redemption) and NSDL / CDSL (demat holdings).
 * shortcut: layouts are matched by regular expressions written from published samples; tune against real statements if a scheme is missed.
 */
object CasParser {
    private val ISIN = Regex("""\b(IN[EF][A-Z0-9]{9})\b""")
    private val MF_ROW = Regex("""^\s*(\d{2}-[A-Za-z]{3}-\d{4})\s+(.+?)\s+(\(?-?[\d,]+\.\d+\)?)\s+(\(?-?[\d,]+\.\d+\)?)\s+([\d,]+\.\d+)\s+(\(?-?[\d,]+\.\d+\)?)\s*$""")
    private val CLOSING = Regex("""(?i)closing unit balance:?\s*([\d,]+\.\d+).*?nav on\s*(\d{2}-[A-Za-z]{3}-\d{4}):?\s*(?:inr|rs\.?)?\s*([\d,]+\.\d+)(?:.*?(?:total )?cost value:?\s*(?:inr|rs\.?)?\s*([\d,]+\.\d+))?.*?(?:market )?value on\s*\d{2}-[A-Za-z]{3}-\d{4}:?\s*(?:inr|rs\.?)?\s*([\d,]+\.\d+)""")
    private val DEMAT_ROW = Regex("""^\s*(INE[A-Z0-9]{9})\s+(.+?)\s+((?:\(?[\d,]+(?:\.\d+)?\)?\s+){1,6}[\d,]+\.\d+)\s*$""")
    private val STATEMENT_DATE = Regex("""(?i)(?:as on|statement (?:date|period).*?to|holding as on)\s*:?\s*(\d{1,2}[- ][A-Za-z]{3}[- ]\d{4}|\d{1,2}[-/]\d{1,2}[-/]\d{4})""")

    private fun num(s: String) = s.replace(",", "").replace("(", "-").replace(")", "").toDoubleOrNull()

    fun parse(text: String, today: LocalDate): CasResult {
        val trades = mutableListOf<Trade>()
        val snaps = mutableListOf<Snapshot>()
        val asOf = STATEMENT_DATE.find(text)?.groupValues?.get(1)?.let(TxnParser::parseDate) ?: today
        var scheme: Pair<String, String>? = null // key (ISIN) to name
        for (line in text.lines()) {
            val isin = ISIN.find(line)
            if (isin != null && isin.value.startsWith("INF") && Regex("(?i)fund|plan|growth|idcw|dividend").containsMatchIn(line)) {
                val name = line.substringBefore("(Advisor").substringBefore("- ISIN").substringBefore("ISIN").replace(Regex("""^\s*[A-Z0-9]{2,8}-"""), "").trim().trimEnd('-').trim()
                scheme = isin.value to name
                continue
            }
            val s = scheme
            if (s != null) {
                MF_ROW.find(line)?.let { m ->
                    val units = num(m.groupValues[4]) ?: return@let
                    val nav = num(m.groupValues[5]) ?: return@let
                    val date = TxnParser.parseDate(m.groupValues[1]) ?: return@let
                    if (units != 0.0 && !Regex("(?i)stamp duty|stt|tds").containsMatchIn(m.groupValues[2]))
                        trades += Trade(date, s.first, s.second, AssetKind.MUTUAL_FUND, if (units > 0) Side.BUY else Side.SELL, kotlin.math.abs(units), nav, "CAS")
                }
                CLOSING.find(line)?.let { m ->
                    val units = num(m.groupValues[1]) ?: 0.0
                    val nav = num(m.groupValues[3]) ?: 0.0
                    val value = num(m.groupValues[5]) ?: (units * nav)
                    snaps += Snapshot(s.first, s.second, AssetKind.MUTUAL_FUND, units, nav, (value * 100).toLong(), num(m.groupValues[4])?.let { (it * 100).toLong() }, TxnParser.parseDate(m.groupValues[2]) ?: asOf)
                    scheme = null
                }
            }
            DEMAT_ROW.find(line)?.let { m ->
                val nums = Regex("""\(?[\d,]+(?:\.\d+)?\)?""").findAll(m.groupValues[3]).mapNotNull { num(it.value) }.toList()
                if (nums.size >= 3) {
                    val qty = nums.first(); val price = nums[nums.size - 2]; val value = nums.last()
                    if (qty > 0 && kotlin.math.abs(qty * price - value) <= value * 0.02 + 1)
                        snaps += Snapshot(m.groupValues[1], m.groupValues[2].trim(), AssetKind.EQUITY, qty, price, (value * 100).toLong(), null, asOf)
                }
            }
        }
        return CasResult(trades, snaps)
    }
}

/** Broker tradebooks (Zerodha Console, Groww, Upstox, ...) exported as CSV: exact buys and sells. */
object TradebookParser {
    fun csvRows(text: String): List<List<String>> = text.lines().filter { it.isNotBlank() }.map { line ->
        val cells = mutableListOf<String>(); val sb = StringBuilder(); var q = false
        for (ch in line) when {
            ch == '"' -> q = !q
            ch == ',' && !q -> { cells += sb.toString().trim(); sb.clear() }
            else -> sb.append(ch)
        }
        cells += sb.toString().trim(); cells
    }

    fun parse(csv: String): List<Trade> {
        val rows = csvRows(csv)
        val hi = rows.indexOfFirst { r -> r.any { it.contains("symbol", true) || it.contains("stock name", true) } && r.any { it.contains("qty", true) || it.contains("quantity", true) } }
        if (hi < 0) return emptyList()
        val h = rows[hi].map { it.lowercase() }
        fun col(vararg names: String) = h.indexOfFirst { c -> names.any { c.contains(it) } }
        val cSym = col("symbol", "tradingsymbol", "stock name"); val cIsin = col("isin"); val cName = col("stock name", "name")
        val cDate = col("trade_date", "trade date", "execution date", "order_execution_time", "date"); val cSide = col("trade_type", "type", "side", "buy/sell", "transaction")
        val cQty = col("quantity", "qty"); val cPrice = col("price", "rate"); val cValue = col("value", "amount")
        val cStatus = col("status"); val cSeg = col("segment")
        return rows.drop(hi + 1).mapNotNull { r ->
            fun at(i: Int) = r.getOrNull(i)?.takeIf { i >= 0 }.orEmpty()
            if (cStatus >= 0 && at(cStatus).isNotBlank() && !at(cStatus).contains("exec", true) && !at(cStatus).contains("complete", true)) return@mapNotNull null
            if (cSeg >= 0 && Regex("(?i)fo|cds|mcx|nfo").matches(at(cSeg))) return@mapNotNull null
            val qty = at(cQty).replace(",", "").toDoubleOrNull()?.let { kotlin.math.abs(it) } ?: return@mapNotNull null
            val price = at(cPrice).replace(",", "").toDoubleOrNull() ?: at(cValue).replace(",", "").toDoubleOrNull()?.div(qty) ?: return@mapNotNull null
            val side = when { at(cSide).startsWith("b", true) -> Side.BUY; at(cSide).startsWith("s", true) -> Side.SELL; else -> return@mapNotNull null }
            val date = Regex("""\d{4}-\d{2}-\d{2}|\d{1,2}[-/ ][A-Za-z0-9]{2,3}[-/ ,]+\d{2,4}""").find(at(cDate))?.value?.let { TxnParser.parseDate(it.replace(",", "")) } ?: return@mapNotNull null
            val isin = at(cIsin)
            val sym = at(cSym).ifBlank { at(cName) }
            Trade(date, isin.ifBlank { sym.uppercase() }, if (cName >= 0 && cName != cSym) at(cName).ifBlank { sym } else sym, if (isin.startsWith("INF")) AssetKind.MUTUAL_FUND else AssetKind.EQUITY, side, qty, price, "Tradebook")
        }
    }
}

/** Equity contract notes (PDF text): one row per trade with ISIN, B/S, quantity and price. */
object ContractNoteParser {
    private val TRADE_DATE = Regex("""(?i)trade date\s*:?\s*(\d{1,2}[-/][A-Za-z0-9]{2,3}[-/]\d{2,4})""")
    private val ROW = Regex("""(?i)(?:([A-Z][A-Z0-9&\-]{1,20})\s*/\s*)?(INE[A-Z0-9]{9}).*?\s([BS]|buy|sell)\s+(\d+)\s+([\d,]+\.\d{2,4})""")

    fun parse(text: String): List<Trade> {
        val date = TRADE_DATE.find(text)?.groupValues?.get(1)?.let(TxnParser::parseDate) ?: return emptyList()
        return text.lines().mapNotNull { line ->
            val m = ROW.find(line) ?: return@mapNotNull null
            val name = line.substringBefore(m.groupValues[2]).replace(Regex("""^[\d:\s]+"""), "").trim().trimEnd('/', '-').trim().ifBlank { m.groupValues[1] }
            Trade(date, m.groupValues[2], name.ifBlank { m.groupValues[2] }, AssetKind.EQUITY,
                if (m.groupValues[3].startsWith("b", true)) Side.BUY else Side.SELL,
                m.groupValues[4].toDouble(), m.groupValues[5].replace(",", "").toDouble(), "Contract note")
        }
    }
}
