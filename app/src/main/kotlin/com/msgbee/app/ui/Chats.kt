package com.msgbee.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.text.format.DateFormat
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.msgbee.app.bee
import com.msgbee.core.Analyzed
import com.msgbee.core.Category
import com.msgbee.core.Sender

@Composable
fun ChatsScreen(activity: MainActivity, items: List<Analyzed>, modifier: Modifier, onOpen: (String) -> Unit) {
    val repository = activity.bee.repository
    var category by rememberSaveable { mutableStateOf<Category?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var composing by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf<String?>(null) }
    // A comma in the address means a group thread: look up each contact and join their names.
    val title = { address: String ->
        if (',' in address) address.split(',').map { repository.sms.contactName(it.trim()) ?: it.trim() }.joinToString(", ")
        else repository.sms.contactName(address) ?: address
    }
    val all = remember(items) { conversations(items, title) }
    // "All" leaves spam out; it has its own tab.
    val shown = all.filter { chat ->
        val inCategory = category?.let { c -> chat.items.any { it.analysis.category == c } }
            ?: (chat.latest.analysis.category != Category.SPAM)
        inCategory && (query.isBlank() || chat.title.contains(query, true) || chat.items.any { it.sms.body.contains(query, true) })
    }

    Box(modifier) {
        Column {
            OutlinedTextField(
                query, { query = it }, placeholder = { Text("Search messages") }, singleLine = true,
                shape = RoundedCornerShape(50), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            )
            LazyRow(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(listOf<Category?>(null) + Category.entries) { option ->
                    val unread = all.filter { c -> option == null || c.items.any { it.analysis.category == option } }.sumOf { it.unread }
                    FilterChip(
                        selected = category == option, onClick = { category = option },
                        label = { Text((option?.label ?: "All") + if (unread > 0) "  $unread" else "") },
                    )
                }
            }
            LazyColumn(Modifier.fillMaxSize()) {
                if (shown.isEmpty()) item { Text("Nothing here yet.", Modifier.padding(32.dp)) }
                items(shown, key = { it.key }) { chat ->
                    SwipeRow(
                        onRead = { repository.markRead(chat.address) },
                        onMove = { moving = chat.address },
                        modifier = Modifier.animateItem(),
                    ) { ChatRow(chat) { repository.markRead(chat.address); onOpen(chat.address) } }
                }
            }
        }
        ExtendedFloatingActionButton(onClick = { composing = true }, modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)) {
            Text("✏️  New message")
        }
    }

    moving?.let { address -> CategoryPicker(address, onDismiss = { moving = null }) { repository.move(address, it) } }
    if (composing) {
        var to by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { composing = false },
            title = { Text("New message") },
            text = {
                Column {
                    OutlinedTextField(to, { to = it }, label = { Text("Phone number, or comma-separated for a group") }, singleLine = false)
                    Text("Groups are sent as picture messages (MMS). Up to 20 recipients.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(
                    enabled = to.count { it.isDigit() } >= 3,
                    onClick = {
                        composing = false
                        val list = to.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                        // Comma-joined sorted group key, or the single number.
                        onOpen(if (list.size > 1) list.toSortedSet().joinToString(",") else list.first())
                    },
                ) { Text("Next") }
            },
            dismissButton = { TextButton(onClick = { composing = false }) { Text("Cancel") } },
        )
    }
}

/** Swipe right to mark read, left to file the sender somewhere else. Rows never disappear by accident. */
@Composable
private fun SwipeRow(onRead: () -> Unit, onMove: () -> Unit, modifier: Modifier, content: @Composable () -> Unit) {
    val state = rememberSwipeToDismissBoxState()
    LaunchedEffect(state.currentValue) {
        when (state.currentValue) {
            SwipeToDismissBoxValue.StartToEnd -> onRead()
            SwipeToDismissBoxValue.EndToStart -> onMove()
            SwipeToDismissBoxValue.Settled -> return@LaunchedEffect
        }
        state.reset()
    }
    SwipeToDismissBox(
        state, modifier = modifier,
        backgroundContent = {
            val color by animateColorAsState(
                if (state.targetValue == SwipeToDismissBoxValue.Settled) MaterialTheme.colorScheme.surface
                else MaterialTheme.colorScheme.primaryContainer,
                label = "swipe",
            )
            Row(
                Modifier.fillMaxSize().background(color).padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
            ) { Text("✓ Read"); Text("Move ➜") }
        },
    ) { Box(Modifier.background(MaterialTheme.colorScheme.surface)) { content() } }
}

@Composable
private fun ChatRow(chat: Conversation, onClick: () -> Unit) {
    val latest = chat.latest
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        HexAvatar(chat.title)
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(chat.title, Modifier.weight(1f), fontWeight = if (chat.unread > 0) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(relativeTime(latest.sms.timestamp), style = MaterialTheme.typography.labelSmall)
            }
            Text(
                (if (latest.analysis.scam.isScam) "⚠ " else "") + latest.sms.body,
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (chat.unread > 0) Badge(containerColor = MaterialTheme.colorScheme.primary) { Text("${chat.unread}") }
    }
}

@Composable
fun CategoryPicker(address: String, onDismiss: () -> Unit, onPick: (Category) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Always file this sender under") },
        text = {
            Column {
                Category.entries.forEach { category ->
                    Text(category.label, Modifier.fillMaxWidth().clickable { onPick(category); onDismiss() }.padding(vertical = 10.dp))
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun ThreadScreen(activity: MainActivity, items: List<Analyzed>, address: String, onBack: () -> Unit) {
    val app = activity.bee
    val key = Sender.parse(address).key
    // Group threads match by the exact composite key; single-recipient threads match the parsed
    // normalised address, so messages from the same sender across SIM/encoding variations merge.
    val thread = remember(items, key, address) {
        if (',' in address) items.filter { it.sms.address == address }
        else items.filter { !it.sms.address.contains(',') && Sender.parse(it.sms.address).key == key }
    }
    val title = if (',' in address) {
        address.split(',').map { app.repository.sms.contactName(it.trim()) ?: it.trim() }.joinToString(", ")
    } else {
        app.repository.sms.contactName(address) ?: address
    }
    val isGroup = ',' in address
    val replyable = Sender.parse(address).let { !it.raw.any(Char::isLetter) }
    var text by rememberSaveable(address) { mutableStateOf(activity.draft) }
    var menu by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    var scheduling by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var pickingSim by remember { mutableStateOf<Pair<Long, Int>?>(null) }
    var picked by remember { mutableStateOf<android.net.Uri?>(null) }
    // Remembering when the SIM list was last queried keeps it fresh after permissions change.
    val sims = remember(address, thread.size) { com.msgbee.app.sim.Sims.active(activity) }

    LaunchedEffect(thread.size) { app.repository.markRead(address) }

    fun send(at: Long = 0, forceSub: Int? = null) {
        if (text.isBlank() && picked == null) return
        val chosen = forceSub ?: when {
            sims.size < 2 -> -1
            app.prefs.defaultSim == com.msgbee.app.sim.Sims.ASK -> {
                pickingSim = at to -1; return
            }
            else -> app.prefs.defaultSim
        }
        // Group threads and picture-attached messages go through MMS; everything else is SMS.
        if (isGroup || picked != null) {
            val recipients = if (isGroup) address.split(',').map { it.trim() }.filter { it.isNotEmpty() } else listOf(address)
            com.msgbee.app.sms.MmsSender.send(activity, recipients, text, picked, subscriptionId = chosen)
            text = ""; picked = null; activity.draft = ""; return
        }
        val item = app.messenger.send(address, text, at, subscriptionId = chosen)
        if (item.error == null) { text = ""; activity.draft = "" } else {
            android.widget.Toast.makeText(activity, item.error, android.widget.Toast.LENGTH_LONG).show()
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("←", style = MaterialTheme.typography.titleLarge) }
            HexAvatar(title, 38.dp)
            Text(title, Modifier.weight(1f).padding(start = 10.dp), style = MaterialTheme.typography.titleMedium, maxLines = 1)
            Box {
                TextButton(onClick = { menu = true }) { Text("⋮", style = MaterialTheme.typography.titleLarge) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Move to category") }, onClick = { menu = false; moving = true })
                    val blocked = key in app.prefs.blocked
                    DropdownMenuItem({ Text(if (blocked) "Unblock" else "Block sender") }, onClick = { menu = false; app.repository.setBlocked(address, !blocked) })
                    if (!isGroup) {
                        com.msgbee.app.rcs.Rcs.openIntent(activity, address)?.let { intent ->
                            DropdownMenuItem({ Text("Open in RCS app") }, onClick = { menu = false; activity.startActivity(intent) })
                        }
                    }
                    DropdownMenuItem({ Text("Delete conversation") }, onClick = { menu = false; deleting = true })
                }
            }
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
            reverseLayout = true, verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(thread, key = { "${it.sms.incoming}-${it.sms.id}" }) { Bubble(activity, it) }
        }
        if (replyable) {
            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.Bottom) {
                OutlinedTextField(text, { text = it }, placeholder = { Text("Message") }, maxLines = 5, shape = RoundedCornerShape(24.dp), modifier = Modifier.weight(1f))
                TextButton(onClick = { activity.pickImage { uri -> picked = uri } }) { Text("📎", style = MaterialTheme.typography.titleLarge) }
                TextButton(enabled = text.isNotBlank(), onClick = { scheduling = true }) { Text("🕑", style = MaterialTheme.typography.titleLarge) }
                TextButton(enabled = text.isNotBlank() || picked != null, onClick = { send() }) { Text("Send", fontWeight = FontWeight.Bold) }
            }
        } else {
            Text("This sender does not accept replies.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall)
        }
    }

    if (moving) CategoryPicker(address, { moving = false }) { app.repository.move(address, it) }
    if (scheduling) ScheduleDialog(onDismiss = { scheduling = false }) { scheduling = false; send(it) }
    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text("Delete this conversation?") },
        text = { Text("${thread.size} messages will be removed from this phone. This cannot be undone.") },
        confirmButton = { TextButton(onClick = { deleting = false; app.repository.delete(thread.map { it.sms.id }); onBack() }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text("Keep") } },
    )
    pickingSim?.let { (at, _) ->
        SimPickerDialog(
            sims = sims, selected = -1, onDismiss = { pickingSim = null },
            includeDefault = true,
            onPick = { subId -> send(at, forceSub = subId) },
        )
    }
}

@Composable
private fun Bubble(activity: MainActivity, item: Analyzed) {
    val incoming = item.sms.incoming
    val a = item.analysis
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (incoming) Alignment.Start else Alignment.End) {
        if (a.scam.isScam || a.scam.isSuspicious) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Column(Modifier.padding(12.dp)) {
                    Text(if (a.scam.isScam) "⚠ This looks like a scam" else "Be careful", fontWeight = FontWeight.Bold)
                    a.scam.reasons.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
        Card(
            modifier = Modifier.widthIn(max = 300.dp),
            shape = RoundedCornerShape(18.dp, 18.dp, if (incoming) 18.dp else 5.dp, if (incoming) 5.dp else 18.dp),
            colors = CardDefaults.cardColors(
                containerColor = if (incoming) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.primary,
                contentColor = if (incoming) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onPrimary,
            ),
        ) {
            Column(Modifier.padding(12.dp)) {
                item.sms.attachmentPath?.let { path ->
                    val bitmap = remember(path) {
                        runCatching { android.graphics.BitmapFactory.decodeFile(path)?.asImageBitmap() }.getOrNull()
                    }
                    bitmap?.let {
                        androidx.compose.foundation.Image(
                            bitmap = it, contentDescription = "Picture",
                            modifier = Modifier.padding(bottom = if (item.sms.body.isBlank()) 0.dp else 8.dp)
                                .widthIn(max = 280.dp)
                                .clip(RoundedCornerShape(12.dp)),
                        )
                    }
                }
                if (item.sms.body.isNotBlank()) Text(item.sms.body)
                a.otp?.let { code ->
                    TextButton(onClick = {
                        activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("code", code))
                    }) { Text("Copy $code", fontWeight = FontWeight.Bold) }
                }
            }
        }
        Text(DateFormat.format("d MMM, h:mm a", item.sms.timestamp).toString(), style = MaterialTheme.typography.labelSmall)
    }
}
