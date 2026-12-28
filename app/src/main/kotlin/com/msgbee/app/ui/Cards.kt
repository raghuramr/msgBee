package com.msgbee.app.ui

import android.text.format.DateFormat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.msgbee.app.bee
import com.msgbee.core.Analyzed
import com.msgbee.core.Day
import com.msgbee.core.Insights
import com.msgbee.core.Money
import com.msgbee.core.link.SendStatus
import java.util.Calendar
import java.util.TimeZone

private fun offset() = TimeZone.getDefault().getOffset(System.currentTimeMillis()).toLong()

@Composable
private fun Section(title: String, content: @Composable () -> Unit) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        content()
    }
}

@Composable
private fun Line(left: String, right: String) = Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
    Text(left, Modifier.weight(1f)); Text(right, fontWeight = FontWeight.Medium)
}

/** A passbook built from bank texts. Amounts stay masked until the phone's owner asks. */
@Composable
fun MoneyScreen(activity: MainActivity, items: List<Analyzed>, modifier: Modifier) {
    var back by remember { mutableIntStateOf(0) }
    var revealed by remember { mutableStateOf(false) }
    var grown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { grown = true }
    val month = Calendar.getInstance().apply { set(Calendar.DAY_OF_MONTH, 1); add(Calendar.MONTH, -back) }
    val summary = remember(items, back) { Insights.month(items, month.get(Calendar.YEAR), month.get(Calendar.MONTH) + 1, offset()) }
    val accounts = remember(items) { Insights.accounts(items) }
    fun money(value: Long) = if (revealed) Money.format(value) else "₹ • • •"

    LazyColumn(modifier, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { back++ }) { Text("‹") }
                Text(DateFormat.format("MMMM yyyy", month).toString(), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(enabled = back > 0, onClick = { back-- }) { Text("›") }
                TextButton(onClick = { if (revealed) revealed = false else activity.whenUnlocked("Show amounts") { revealed = true } }) {
                    Text(if (revealed) "Hide" else "Show")
                }
            }
        }
        item {
            Section("This month") {
                Text("Spent", style = MaterialTheme.typography.labelMedium)
                Text(money(summary.spent), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                Line("Received", money(summary.received))
            }
        }
        if (summary.byCategory.isNotEmpty()) item {
            Section("Where it went") {
                val largest = summary.byCategory.first().second.toFloat()
                summary.byCategory.forEach { (category, amount) ->
                    Line(category.label, money(amount))
                    val width by animateFloatAsState(if (grown) amount / largest else 0f, tween(700), label = "bar")
                    Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.secondaryContainer)) {
                        Box(Modifier.fillMaxWidth(width).height(8.dp).background(MaterialTheme.colorScheme.primary))
                    }
                }
            }
        }
        if (summary.topMerchants.isNotEmpty()) item {
            Section("Top payees") { summary.topMerchants.forEach { Line(it.first, money(it.second)) } }
        }
        if (accounts.isNotEmpty()) item {
            Section("Accounts and cards") {
                accounts.forEach { account ->
                    Line("${account.bank} ••${account.last4}", account.balance?.let(::money) ?: "No balance in texts")
                }
            }
        }
        if (accounts.isEmpty() && summary.spent == 0L) item { Text("Bank and card texts will build your passbook here.") }
    }
}

@Composable
fun UpcomingScreen(activity: MainActivity, items: List<Analyzed>, modifier: Modifier) {
    val app = activity.bee
    val today = Day.of(System.currentTimeMillis(), offset())
    val bills = remember(items) { Insights.upcomingBills(items, today) }
    val trips = remember(items) {
        items.mapNotNull { it.analysis.trip }.distinctBy { it.reference to it.date }
            .filter { (it.date ?: today) >= today }.sortedBy { it.date }
    }
    val orders = remember(items) {
        items.filter { it.analysis.order != null && System.currentTimeMillis() - it.sms.timestamp < 14L * 86_400_000 }
            .map { it.analysis.order!! }.distinctBy { it.orderId ?: it.merchant }
    }
    var refresh by remember { mutableIntStateOf(0) }
    val scheduled = remember(items, refresh) { app.prefs.outbox.all().filter { it.status == SendStatus.SCHEDULED }.sortedBy { it.sendAt } }

    LazyColumn(modifier, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Section("Bills") {
                if (bills.isEmpty()) Text("No bills due.")
                bills.forEach { Line("${it.biller} · ${it.kind.label}\nDue ${it.dueDate}", it.amount?.let(Money::format) ?: "") }
            }
        }
        item {
            Section("Trips") {
                if (trips.isEmpty()) Text("No upcoming trips.")
                trips.forEach {
                    Line("${it.kind.name.lowercase().replaceFirstChar(Char::uppercase)} ${it.number.orEmpty()}\nPNR ${it.reference ?: "not stated"}", "${it.date ?: ""} ${it.time.orEmpty()}")
                }
            }
        }
        if (orders.isNotEmpty()) item { Section("Deliveries") { orders.forEach { Line(it.merchant, it.status.label) } } }
        item {
            Section("Scheduled messages") {
                if (scheduled.isEmpty()) Text("Nothing scheduled.")
                scheduled.forEach { message ->
                    Column(Modifier.fillMaxWidth()) {
                        Line(message.to, DateFormat.format("d MMM, h:mm a", message.sendAt).toString())
                        Text(message.body, style = MaterialTheme.typography.bodySmall)
                        Text("Cancel", Modifier.clickable { app.messenger.cancel(message.id); refresh++ }.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}
