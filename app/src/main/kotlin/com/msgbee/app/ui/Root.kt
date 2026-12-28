package com.msgbee.app.ui

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.msgbee.app.bee
import com.msgbee.app.link.LinkService
import com.msgbee.core.Analyzed
import com.msgbee.core.Sender

data class Conversation(val key: String, val address: String, val title: String, val items: List<Analyzed>) {
    val latest get() = items.last()
    val unread get() = items.count { it.sms.incoming && !it.sms.read }
}

/** Items arrive newest first; each conversation lists its own oldest first. */
fun conversations(items: List<Analyzed>, title: (String) -> String): List<Conversation> = items
    .groupBy { Sender.parse(it.sms.address).key }
    .map { (key, list) ->
        val address = list.first().sms.address
        Conversation(key, address, title(address), list.asReversed())
    }
    .sortedByDescending { it.latest.sms.timestamp }

fun relativeTime(time: Long): String =
    DateUtils.getRelativeTimeSpanString(time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

private enum class Tab(val label: String, val icon: String) { CHATS("Chats", "💬"), MONEY("Money", "₹"), UPCOMING("Upcoming", "🗓"), WEB("Web", "🖥") }

@Composable
fun MsgBeeRoot(activity: MainActivity) {
    val app = activity.bee
    val items by app.repository.messages.collectAsState()
    val link by LinkService.state.collectAsState()
    var tab by rememberSaveable { mutableStateOf(Tab.CHATS) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(activity.openAddress) {
        activity.openAddress?.let { open = it; activity.openAddress = null }
    }
    LaunchedEffect(link.confirm) { if (link.confirm != null) { tab = Tab.WEB; open = null } }

    Surface(Modifier.fillMaxSize()) {
        if (!activity.isDefaultSmsApp) {
            Welcome(activity)
            return@Surface
        }
        AnimatedContent(
            targetState = open,
            transitionSpec = {
                if (targetState != null) slideInHorizontally { it } togetherWith slideOutHorizontally { -it / 3 }
                else slideInHorizontally { -it / 3 } togetherWith slideOutHorizontally { it }
            },
            label = "screen",
        ) { address ->
            if (address != null) {
                BackHandler { open = null }
                ThreadScreen(activity, items, address, onBack = { open = null })
            } else {
                Scaffold(
                    bottomBar = {
                        NavigationBar {
                            Tab.entries.forEach {
                                NavigationBarItem(
                                    selected = tab == it, onClick = { tab = it },
                                    icon = { Text(it.icon, style = MaterialTheme.typography.titleLarge) }, label = { Text(it.label) },
                                )
                            }
                        }
                    },
                ) { padding ->
                    val modifier = Modifier.padding(padding).fillMaxSize()
                    when (tab) {
                        Tab.CHATS -> ChatsScreen(activity, items, modifier, onOpen = { open = it })
                        Tab.MONEY -> MoneyScreen(activity, items, modifier)
                        Tab.UPCOMING -> UpcomingScreen(activity, items, modifier)
                        Tab.WEB -> WebScreen(activity, link, modifier)
                    }
                }
            }
        }
    }
}

@Composable
private fun Welcome(activity: MainActivity) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        HexAvatar("Bee", 110.dp)
        Text("msgBee", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
        Text(
            "Your texts, sorted on your phone: OTPs, spending, bills, trips and scam warnings. " +
                "Nothing is uploaded unless you link a browser yourself.",
            textAlign = TextAlign.Center,
        )
        Button(onClick = activity::becomeDefault) { Text("Make msgBee my SMS app") }
        Text(
            "Your existing messages stay where they are. You can switch back at any time.",
            style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
        )
    }
}
