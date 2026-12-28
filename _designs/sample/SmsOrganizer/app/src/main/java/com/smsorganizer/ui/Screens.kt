@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.smsorganizer.ui

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FlightTakeoff
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import android.widget.Toast
import com.smsorganizer.OrganizerViewModel
import com.smsorganizer.data.MessageEntity
import com.smsorganizer.logic.Category
import com.smsorganizer.logic.Classifier
import com.smsorganizer.relay.RelayScreen

private val HOME_CATEGORIES = listOf(
    Category.PERSONAL, Category.TRANSACTIONS, Category.OTP, Category.PROMOTIONS, Category.UPDATES
)

// ------------------------------------------------------------------ navigation

@Composable
fun OrganizerApp(
    vm: OrganizerViewModel,
    startAddress: String?,
    startDraft: String,
    isDefault: Boolean,
    onMakeDefault: () -> Unit
) {
    val nav = rememberNavController()
    LaunchedEffect(startAddress) {
        if (!startAddress.isNullOrBlank()) nav.navigate("thread/${Uri.encode(startAddress)}")
    }
    NavHost(nav, startDestination = "home") {
        composable("home") { HomeScreen(vm, nav, isDefault, onMakeDefault) }
        composable("thread/{address}") { entry ->
            val address = entry.arguments?.getString("address").orEmpty()
            ThreadScreen(vm, nav, address, if (address == startAddress) startDraft else "")
        }
        composable("search") { SearchScreen(vm, nav) }
        composable("blocked") { BlockedScreen(vm, nav) }
        composable("reminders") { RemindersScreen(vm, nav) }
        composable("relay") { RelayScreen(nav) }
    }
}

private fun NavController.openThread(address: String) = navigate("thread/${Uri.encode(address)}")

// ------------------------------------------------------------------ home

@Composable
fun HomeScreen(vm: OrganizerViewModel, nav: NavController, isDefault: Boolean, onMakeDefault: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    val titles = listOf("Cards") + HOME_CATEGORIES.map { it.label }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("SMS Organizer") },
                actions = {
                    IconButton(onClick = { nav.navigate("search") }) { Icon(Icons.Default.Search, "Search") }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Reminders") }, onClick = { menu = false; nav.navigate("reminders") })
                            DropdownMenuItem(text = { Text("Blocked & spam") }, onClick = { menu = false; nav.navigate("blocked") })
                            DropdownMenuItem(text = { Text("Web sending") }, onClick = { menu = false; nav.navigate("relay") })
                        }
                    }
                }
            )
        }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (!isDefault) {
                Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Make this your default SMS app to receive and send messages here.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = onMakeDefault) { Text("Set default") }
                    }
                }
            }
            ScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
                titles.forEachIndexed { i, t -> Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) }) }
            }
            if (tab == 0) {
                CardsList(vm, nav)
            } else {
                val category = HOME_CATEGORIES[tab - 1]
                val list by remember(category) { vm.threads(category) }.collectAsStateWithLifecycle(emptyList())
                ThreadList(list, nav, emptyText = "No ${category.label.lowercase()} messages")
            }
        }
    }
}

@Composable
private fun ThreadList(list: List<MessageEntity>, nav: NavController, emptyText: String) {
    if (list.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(emptyText, color = MaterialTheme.colorScheme.outline) }
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(list, key = { it.address }) { m ->
            ThreadRow(m) { nav.openThread(m.address) }
            HorizontalDivider()
        }
    }
}

@Composable
private fun ThreadRow(m: MessageEntity, onClick: () -> Unit) {
    val name = rememberDisplayName(m.address)
    val unread = !m.read && !m.outgoing
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(44.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Text(name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "#", fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.size(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontWeight = if (unread) FontWeight.Bold else FontWeight.Medium)
            val snippet = if (m.otp != null && m.category == Category.OTP.name) "Code ${m.otp} • ${m.body}" else m.body
            Text(snippet, maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.size(8.dp))
        Text(formatListTime(m.date), style = MaterialTheme.typography.labelSmall,
            fontWeight = if (unread) FontWeight.Bold else FontWeight.Normal)
    }
}

// ------------------------------------------------------------------ cards (bills & travel)

@Composable
private fun CardsList(vm: OrganizerViewModel, nav: NavController) {
    val cards by remember { vm.cards() }.collectAsStateWithLifecycle(emptyList())
    var remindFor by remember { mutableStateOf<MessageEntity?>(null) }

    if (cards.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("No upcoming bills or trips", color = MaterialTheme.colorScheme.outline)
        }
    } else {
        LazyColumn(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(cards, key = { it.id }) { m ->
                Card(
                    onClick = { nav.openThread(m.address) },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (m.cardType == "TRAVEL") Icons.Default.FlightTakeoff else Icons.Default.Receipt, null)
                        Spacer(Modifier.size(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(m.cardTitle ?: "Card", fontWeight = FontWeight.Bold)
                            m.amount?.let { Text("₹%,.2f".format(it), style = MaterialTheme.typography.titleMedium) }
                            Text(dueLabel(m.dueAt), style = MaterialTheme.typography.bodySmall)
                        }
                        if (m.dueAt != null) {
                            IconButton(onClick = { remindFor = m }) { Icon(Icons.Default.Alarm, "Remind me") }
                        }
                    }
                }
            }
        }
    }

    remindFor?.let { m ->
        ReminderDialog(
            initialTitle = m.cardTitle ?: "Reminder",
            onDismiss = { remindFor = null },
            onConfirm = { title, at -> vm.addReminder(title, at, m.id); remindFor = null }
        )
    }
}

// ------------------------------------------------------------------ conversation

@Composable
fun ThreadScreen(vm: OrganizerViewModel, nav: NavController, address: String, initialDraft: String) {
    val messages by remember(address) { vm.conversation(address) }.collectAsStateWithLifecycle(emptyList())
    val name = rememberDisplayName(address)
    val clipboard = LocalClipboardManager.current
    val ctx = LocalContext.current
    val listState = rememberLazyListState()
    var draft by rememberSaveable(address) { mutableStateOf(initialDraft) }
    var menu by remember { mutableStateOf(false) }
    var reminderFor by remember { mutableStateOf<MessageEntity?>(null) }
    val canReply = !address.any { it.isLetter() } && address.filter { it.isDigit() }.length > 6

    LaunchedEffect(address, messages.size) {
        if (messages.isNotEmpty()) listState.scrollToItem(messages.lastIndex)
        vm.markRead(address)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Block sender") }, onClick = {
                                menu = false; vm.blockSender(address); nav.popBackStack()
                            })
                            if (messages.any { it.blocked }) {
                                DropdownMenuItem(text = { Text("Not spam") }, onClick = {
                                    menu = false
                                    messages.lastOrNull { !it.outgoing }?.let { vm.notSpam(it) }
                                })
                            }
                            DropdownMenuItem(text = { Text("Delete conversation") }, onClick = {
                                menu = false; vm.deleteThread(address); nav.popBackStack()
                            })
                        }
                    }
                }
            )
        },
        bottomBar = {
            if (canReply) {
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = draft, onValueChange = { draft = it }, modifier = Modifier.weight(1f),
                        placeholder = { Text("Message") }, maxLines = 5,
                        keyboardOptions = KeyboardOptions.Default
                    )
                    IconButton(
                        onClick = { vm.send(address, draft.trim()); draft = "" },
                        enabled = draft.isNotBlank()
                    ) { Icon(Icons.AutoMirrored.Filled.Send, "Send") }
                }
            } else {
                Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
                    Text("You can't reply to this sender", Modifier.fillMaxWidth().padding(16.dp),
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    ) { pad ->
        LazyColumn(
            Modifier.padding(pad).fillMaxSize().padding(horizontal = 10.dp),
            state = listState, verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(messages, key = { it.id }) { m ->
                Column(
                    Modifier.fillMaxWidth(),
                    horizontalAlignment = if (m.outgoing) Alignment.End else Alignment.Start
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (m.outgoing) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.widthIn(max = 300.dp)
                            .clickable(enabled = !m.outgoing) { reminderFor = m }
                    ) {
                        Column(Modifier.padding(10.dp)) {
                            Text(m.body)
                            if (m.otp != null) {
                                TextButton(onClick = {
                                    clipboard.setText(AnnotatedString(m.otp))
                                    Toast.makeText(ctx, "OTP copied", Toast.LENGTH_SHORT).show()
                                }) {
                                    Icon(Icons.Default.ContentCopy, null, Modifier.size(16.dp))
                                    Spacer(Modifier.size(6.dp))
                                    Text("Copy ${m.otp}")
                                }
                            }
                            Text(formatFull(m.date), style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.outline)
                        }
                    }
                }
            }
        }
    }

    reminderFor?.let { m ->
        ReminderDialog(
            initialTitle = "${Classifier.senderName(address)}: ${m.body.take(40)}",
            onDismiss = { reminderFor = null },
            onConfirm = { title, at -> vm.addReminder(title, at, m.id); reminderFor = null }
        )
    }
}

// ------------------------------------------------------------------ search

@Composable
fun SearchScreen(vm: OrganizerViewModel, nav: NavController) {
    var query by rememberSaveable { mutableStateOf("") }
    val results by remember(query) { vm.search(query) }.collectAsStateWithLifecycle(emptyList())

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    OutlinedTextField(
                        value = query, onValueChange = { query = it }, singleLine = true,
                        placeholder = { Text("Search messages") }, modifier = Modifier.fillMaxWidth()
                    )
                },
                navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } }
            )
        }
    ) { pad ->
        Box(Modifier.padding(pad)) {
            ThreadListFlat(results, nav, if (query.isBlank()) "Type to search" else "No results")
        }
    }
}

/** Unlike ThreadList, shows every matching message (keyed by id), not one row per sender. */
@Composable
private fun ThreadListFlat(list: List<MessageEntity>, nav: NavController, emptyText: String) {
    if (list.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(emptyText, color = MaterialTheme.colorScheme.outline) }
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(list, key = { it.id }) { m ->
            ThreadRow(m) { nav.openThread(m.address) }
            HorizontalDivider()
        }
    }
}

// ------------------------------------------------------------------ blocked & spam

@Composable
fun BlockedScreen(vm: OrganizerViewModel, nav: NavController) {
    val rules by vm.blockRules.collectAsStateWithLifecycle(emptyList())
    val blocked by remember { vm.blockedThreads() }.collectAsStateWithLifecycle(emptyList())
    var input by rememberSaveable { mutableStateOf("") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Blocked & spam") },
                navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } }
            )
        }
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize()) {
            item {
                Column(Modifier.padding(16.dp)) {
                    OutlinedTextField(
                        value = input, onValueChange = { input = it }, singleLine = true,
                        label = { Text("Sender (e.g. AX-PROMO) or keyword") }, modifier = Modifier.fillMaxWidth()
                    )
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { vm.addRule(false, input); input = "" }, enabled = input.isNotBlank()) { Text("Block sender") }
                        OutlinedButton(onClick = { vm.addRule(true, input); input = "" }, enabled = input.isNotBlank()) { Text("Block keyword") }
                    }
                }
            }
            if (rules.isNotEmpty()) {
                item { Text("Rules", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleSmall) }
                items(rules, key = { "r${it.id}" }) { r ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(r.value)
                            Text(if (r.isKeyword) "Keyword" else "Sender", style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.outline)
                        }
                        IconButton(onClick = { vm.removeRule(r) }) { Icon(Icons.Default.Delete, "Remove") }
                    }
                }
            }
            item { Text("Blocked messages", Modifier.padding(16.dp), style = MaterialTheme.typography.titleSmall) }
            if (blocked.isEmpty()) {
                item { Text("Nothing blocked yet", Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outline) }
            }
            items(blocked, key = { "b${it.id}" }) { m ->
                ThreadRow(m) { nav.openThread(m.address) }
                HorizontalDivider()
            }
        }
    }
}

// ------------------------------------------------------------------ reminders

@Composable
fun RemindersScreen(vm: OrganizerViewModel, nav: NavController) {
    val list by vm.reminders.collectAsStateWithLifecycle(emptyList())
    var adding by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Reminders") },
                navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } }
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { adding = true }) { Icon(Icons.Default.Add, "Add reminder") }
        }
    ) { pad ->
        if (list.isEmpty()) {
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No reminders", color = MaterialTheme.colorScheme.outline)
            }
        }
        LazyColumn(Modifier.padding(pad).fillMaxSize()) {
            items(list, key = { it.id }) { r ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            r.title,
                            color = if (r.done) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface
                        )
                        Text(formatFull(r.triggerAt), style = MaterialTheme.typography.labelSmall)
                    }
                    if (!r.done) IconButton(onClick = { vm.completeReminder(r) }) { Icon(Icons.Default.Check, "Done") }
                    IconButton(onClick = { vm.deleteReminder(r) }) { Icon(Icons.Default.Delete, "Delete") }
                }
                HorizontalDivider()
            }
        }
    }

    if (adding) {
        ReminderDialog(
            initialTitle = "",
            onDismiss = { adding = false },
            onConfirm = { title, at -> vm.addReminder(title, at); adding = false }
        )
    }
}

@Composable
private fun ReminderDialog(initialTitle: String, onDismiss: () -> Unit, onConfirm: (String, Long) -> Unit) {
    var title by remember { mutableStateOf(initialTitle) }
    var preset by remember { mutableStateOf(ReminderPreset.TOMORROW_9) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add reminder") },
        text = {
            Column {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") })
                FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReminderPreset.entries.forEach { p ->
                        FilterChip(selected = preset == p, onClick = { preset = p }, label = { Text(p.label) })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(title.ifBlank { "Reminder" }, preset.at()) }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
