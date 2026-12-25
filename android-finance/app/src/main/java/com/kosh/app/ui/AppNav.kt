package com.kosh.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import com.kosh.app.container
import com.kosh.app.core.Duplicates
import com.kosh.app.core.Gains
import com.kosh.app.core.Holding
import com.kosh.app.core.Portfolio
import com.kosh.app.core.Realized
import com.kosh.app.core.Recurring
import com.kosh.app.core.RecurringDetector
import com.kosh.app.core.Snapshot
import com.kosh.app.core.Trade
import com.kosh.app.core.TxnLite
import com.kosh.app.data.AssetEntity
import com.kosh.app.data.BillEntity
import com.kosh.app.data.BudgetEntity
import com.kosh.app.data.InstitutionEntity
import com.kosh.app.data.PriceEntity
import com.kosh.app.data.TxnEntity
import java.time.LocalDate

enum class Tab(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Filled.Home), ACTIVITY("Activity", Icons.Filled.ReceiptLong), CARDS("Cards", Icons.Filled.CreditCard),
    INVEST("Invest", Icons.Filled.ShowChart), INSIGHTS("Insights", Icons.Filled.Insights)
}

/** Everything the screens show, worked out once per data change. */
class Finance(
    val txns: List<TxnEntity>, val trades: List<Trade>, snaps: List<Snapshot>, val prices: Map<String, PriceEntity>,
    val bills: List<BillEntity>, val budgets: List<BudgetEntity>, val institutions: List<InstitutionEntity>, val assets: List<AssetEntity> = emptyList(),
    val today: LocalDate = LocalDate.now(),
) {
    /** Money paid back against each spend (refund center): the spend counts only the person's share. */
    val repaid: Map<Long, Long> = txns.filter { it.refundOf != null }.groupBy { it.refundOf!! }.mapValues { (_, v) -> v.sumOf { it.amountPaise } }
    /** What the totals and charts use: excluded entries and linked repayments left out, spends reduced by their repayments. */
    val lite: List<TxnLite> = txns.filter { !it.excluded && it.refundOf == null }.map { it.lite((it.amountPaise - (repaid[it.id] ?: 0)).coerceAtLeast(0)) }
    val duplicates = Duplicates.find(lite.filter { !it.date.isBefore(today.minusDays(60)) })
    val recurring: List<Recurring> = RecurringDetector.detect(lite, today)
    private val run = Gains.run(trades)
    val realized: List<Realized> = run.second
    val holdings: List<Holding> = Portfolio.combine(trades, run.first, snaps).map { h -> prices[h.key]?.price?.let { h.copy(price = it) } ?: h }
    val portfolioPaise = holdings.sumOf { it.valuePaise }
    val investedPaise = holdings.sumOf { it.investedPaise ?: it.valuePaise }
    /** Latest balance seen per account (from alerts and statements). */
    val balances: Map<String, Long> = txns.filter { it.balancePaise != null && it.account != null }.groupBy { it.account!! }.mapValues { (_, v) -> v.maxBy { it.date }.balancePaise!! }
    /** Hand-added deposits, retirement accounts, property and loans. */
    val manualPaise = assets.sumOf { it.core().netWorthPaise(today) }
    val cardDuePaise = bills.filter { !it.paid }.sumOf { it.totalDuePaise }
    val netWorthPaise = balances.values.sum() + portfolioPaise + manualPaise - cardDuePaise
}

@Composable
fun rememberFinance(): Finance {
    val repo = LocalContext.current.container.repo
    val txns by repo.txns.collectAsState(emptyList())
    val trades by repo.trades.collectAsState(emptyList())
    val holdings by repo.holdings.collectAsState(emptyList())
    val prices by repo.prices.collectAsState(emptyList())
    val bills by repo.bills.collectAsState(emptyList())
    val budgets by repo.budgets.collectAsState(emptyList())
    val insts by repo.institutions.collectAsState(emptyList())
    val assets by repo.assets.collectAsState(emptyList())
    return remember(txns, trades, holdings, prices, bills, budgets, insts, assets) {
        Finance(
            txns, trades.map { it.core() },
            holdings.map { Snapshot(it.key, it.name, it.kind, it.units, it.price, it.valuePaise, it.costPaise, it.asOf) },
            prices.associateBy { it.key }, bills, budgets, insts, assets,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppNav() {
    val c = LocalContext.current.container
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val ui by c.prefs.ui.collectAsState()
    val f = rememberFinance()
    if (settings) {
        BackHandler { settings = false }
        SettingsScreen(onBack = { settings = false })
        return
    }
    BackHandler(enabled = tab != Tab.HOME) { tab = Tab.HOME }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (tab == Tab.HOME) "Kosh" else tab.label, fontWeight = FontWeight.Bold) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                actions = {
                    IconButton(onClick = { c.prefs.update { it.copy(hideAmounts = !it.hideAmounts) } }) {
                        Icon(if (ui.hideAmounts) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = if (ui.hideAmounts) "Show amounts" else "Hide amounts")
                    }
                    IconButton(onClick = { settings = true }) { Icon(Icons.Filled.Settings, contentDescription = "Settings") }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { t -> NavigationBarItem(selected = t == tab, onClick = { tab = t }, icon = { Icon(t.icon, contentDescription = null) }, label = { Text(t.label) }) }
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { pad ->
        val m = Modifier.padding(pad)
        when (tab) {
            Tab.HOME -> HomeScreen(f, m, openSettings = { settings = true }, goTo = { tab = it })
            Tab.ACTIVITY -> ActivityScreen(f, m, query) { query = it }
            Tab.CARDS -> CardsScreen(f, m)
            Tab.INVEST -> InvestScreen(f, m)
            Tab.INSIGHTS -> InsightsScreen(f, m) { query = it; tab = Tab.ACTIVITY }
        }
    }
}
