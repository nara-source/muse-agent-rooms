package com.sbmedia.muserooms.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.sbmedia.muserooms.ACCOUNT_COLORS
import com.sbmedia.muserooms.Account
import com.sbmedia.muserooms.AccountActivity
import com.sbmedia.muserooms.AccountStore
import com.sbmedia.muserooms.ChatMessage
import com.sbmedia.muserooms.HOLDER_ACCOUNT_ID
import com.sbmedia.muserooms.HOLDER_AGENT_NAME
import com.sbmedia.muserooms.MAX_ACCOUNTS
import com.sbmedia.muserooms.RelayApi
import com.sbmedia.muserooms.RelayFailure
import com.sbmedia.muserooms.label
import com.sbmedia.muserooms.RelayService
import com.sbmedia.muserooms.RelayTrigger
import com.sbmedia.muserooms.RoomInfo
import com.sbmedia.muserooms.Store
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun formatTime(ms: Long): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))

private fun initialsOf(name: String): String =
    name.trim().split(Regex("\\s+"))
        .mapNotNull { it.firstOrNull()?.uppercaseChar() }
        .take(2)
        .joinToString("")

@Composable
fun AvatarCircle(name: String, color: Long, sizeDp: Int = 44) {
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(Color(color)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initialsOf(name),
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = 16.sp,
        )
    }
}

// ------------------------------------------------------------- Accounts ----
// v3: every account is a REAL Muse account. Adding an account opens the
// muse.ai login in that account's own WebView; the Accounts screen shows
// the live session status (Sudah login / Belum login) per account.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountsScreen(
    store: Store,
    onOpenRooms: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    var accounts by remember { mutableStateOf(AccountStore.loadAll(context)) }
    var showAdd by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var newEmail by remember { mutableStateOf("") }
    var newColorIndex by remember { mutableStateOf(0) }
    var addError by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf<Account?>(null) }
    var confirmLogout by remember { mutableStateOf<Account?>(null) }

    // Refresh while on this screen so a login finished in the account
    // WebView shows up as soon as the user comes back.
    LaunchedEffect(Unit) {
        while (true) {
            accounts = AccountStore.loadAll(context)
            delay(2000)
        }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Akun Muse (${accounts.size}/$MAX_ACCOUNTS)") }) },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
        ) {
            Text(
                "Tiap akun login ke akun Muse asli di WebView-nya sendiri " +
                    "(login muse.ai memakai akun Google). Ketuk Buka untuk login atau membuka akun itu di muse.ai.",
                fontSize = 13.sp,
                color = Color.Gray,
            )
            Spacer(Modifier.height(16.dp))
            LazyColumn(modifier = Modifier.weight(1f)) {
                items(accounts, key = { it.id }) { acc ->
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AvatarCircle(acc.name, acc.color)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(acc.name, fontWeight = FontWeight.Bold)
                                if (acc.email.isNotBlank()) {
                                    Text(acc.email, fontSize = 12.sp, color = Color.Gray)
                                }
                                Text(
                                    text = if (acc.hasSession) "● Sudah login" else "○ Belum login",
                                    fontSize = 12.sp,
                                    color = if (acc.hasSession) Color(0xFF2E7D32) else Color.Gray,
                                )
                                if (acc.lastActive > 0) {
                                    Text(
                                        "Terakhir aktif ${formatTime(acc.lastActive)}",
                                        fontSize = 11.sp,
                                        color = Color.Gray,
                                    )
                                }
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                TextButton(onClick = { AccountActivity.open(context, acc.id) }) {
                                    Text(if (acc.hasSession) "Buka" else "Login")
                                }
                                Row {
                                    if (acc.hasSession) {
                                        TextButton(onClick = { confirmLogout = acc }) {
                                            Text("Keluar")
                                        }
                                    }
                                    TextButton(onClick = { confirmDelete = acc }) {
                                        Text("Hapus")
                                    }
                                }
                            }
                        }
                    }
                }
            }
            addError?.let {
                Text(it, color = Color(0xFFB3261E), fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { showAdd = true },
                    enabled = accounts.size < MAX_ACCOUNTS,
                    modifier = Modifier.weight(1f),
                ) { Text("+ Tambah Akun") }
                Button(onClick = onOpenRooms, modifier = Modifier.weight(1f)) { Text("Rooms →") }
                Button(onClick = onOpenSettings) { Text("⚙") }
            }
        }
    }

    if (showAdd) {
        AlertDialog(
            onDismissRequest = { showAdd = false; addError = null },
            title = { Text("Tambah Akun Muse") },
            text = {
                Column {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text("Nama agent (mis. Nara)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = newEmail,
                        onValueChange = { newEmail = it },
                        label = { Text("Email Gmail akun Muse itu") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((index, c) in ACCOUNT_COLORS.withIndex()) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(Color(c))
                                    .clickable { newColorIndex = index },
                            ) {
                                if (index == newColorIndex) {
                                    Text(
                                        "✓",
                                        color = Color.White,
                                        modifier = Modifier.align(Alignment.Center),
                                        fontSize = 14.sp,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Setelah disimpan, halaman login muse.ai langsung terbuka — " +
                            "login dengan akun Muse itu di WebView.",
                        fontSize = 12.sp,
                        color = Color.Gray,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = newName.isNotBlank(),
                    onClick = {
                        val acc = AccountStore.add(
                            context,
                            newName.trim(),
                            newEmail.trim(),
                            newColorIndex,
                        )
                        if (acc == null) {
                            addError = "Sudah mencapai $MAX_ACCOUNTS akun."
                            showAdd = false
                            return@TextButton
                        }
                        newName = ""
                        newEmail = ""
                        newColorIndex = 0
                        showAdd = false
                        accounts = AccountStore.loadAll(context)
                        // Open the real muse.ai login right away.
                        AccountActivity.open(context, acc.id)
                    },
                ) { Text("Simpan & Login") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false }) { Text("Batal") } },
        )
    }

    confirmDelete?.let { acc ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Hapus akun ${acc.name}?") },
            text = {
                Text(
                    "Sesi Muse akun ini ikut terhapus dari aplikasi (akun Muse-nya " +
                        "sendiri tidak terhapus). Membership room akun ini juga dihapus.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    AccountStore.deleteWebViewData(context, acc.slot)
                    Store(context).removeMembershipsForAccount(acc.id)
                    AccountStore.delete(context, acc.id)
                    confirmDelete = null
                    accounts = AccountStore.loadAll(context)
                }) { Text("Hapus") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Batal") } },
        )
    }

    confirmLogout?.let { acc ->
        AlertDialog(
            onDismissRequest = { confirmLogout = null },
            title = { Text("Keluar dari sesi Muse ${acc.name}?") },
            text = { Text("Sesi di aplikasi ini dihapus. Buka lagi akunnya untuk login ulang ke muse.ai.") },
            confirmButton = {
                TextButton(onClick = {
                    AccountStore.deleteWebViewData(context, acc.slot)
                    AccountStore.clearSessionFlags(context, acc)
                    confirmLogout = null
                    accounts = AccountStore.loadAll(context)
                }) { Text("Keluar") }
            },
            dismissButton = { TextButton(onClick = { confirmLogout = null }) { Text("Batal") } },
        )
    }
}

// ---------------------------------------------------------------- Rooms ----
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoomsScreen(
    store: Store,
    onOpenChat: (RoomInfo) -> Unit,
    onOpenAccounts: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var rooms by remember { mutableStateOf<List<RoomInfo>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showCreate by remember { mutableStateOf(false) }
    var showJoin by remember { mutableStateOf(false) }
    var newRoomName by remember { mutableStateOf("") }
    var joinCode by remember { mutableStateOf("") }
    val relayUrl = store.relayUrl
    val sessionAccounts = AccountStore.loadAll(context).filter { it.hasSession }

    fun load() {
        loading = true
        error = null
        scope.launch(Dispatchers.IO) {
            try {
                val api = RelayApi(relayUrl)
                val list = api.listRooms()
                withContext(Dispatchers.Main) { rooms = list; loading = false }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { error = "Gagal memuat room: ${e.message}"; loading = false }
            }
        }
    }

    LaunchedEffect(Unit) { load() }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Rooms") }) },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
            if (sessionAccounts.isEmpty()) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text("Belum ada akun Muse yang login.", fontWeight = FontWeight.Bold)
                        Text("Tambah akun di layar Akun dan login ke muse.ai, supaya agent bisa menjawab di room.")
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = onOpenAccounts) { Text("Ke Akun") }
                    }
                }
            }
            error?.let { Text(it, color = Color(0xFFB3261E)) }
            if (loading) {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            LazyColumn(modifier = Modifier.weight(1f)) {
                items(rooms, key = { it.id }) { room ->
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { onOpenChat(room) },
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Text(room.name, fontWeight = FontWeight.Bold)
                            Text(
                                "Kode: ${room.inviteCode} · ${room.memberCount} anggota · ${room.messageCount} pesan",
                                fontSize = 12.sp, color = Color.Gray,
                            )
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { showCreate = true },
                    modifier = Modifier.weight(1f),
                ) { Text("+ Buat Room") }
                Button(
                    onClick = { showJoin = true },
                    modifier = Modifier.weight(1f),
                ) { Text("Gabung Kode") }
                Button(onClick = { load() }) { Text("↻") }
            }
        }
    }

    if (showCreate) {
        AlertDialog(
            onDismissRequest = { showCreate = false },
            title = { Text("Buat Room") },
            text = {
                OutlinedTextField(
                    value = newRoomName,
                    onValueChange = { newRoomName = it },
                    label = { Text("Nama room") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = newRoomName.isNotBlank(),
                    onClick = {
                        val name = newRoomName.trim()
                        newRoomName = ""
                        showCreate = false
                        scope.launch(Dispatchers.IO) {
                            try {
                                RelayApi(relayUrl).createRoom(name)
                                withContext(Dispatchers.Main) { load() }
                            } catch (e: Exception) {
                                withContext(Dispatchers.Main) { error = "Gagal membuat room: ${e.message}" }
                            }
                        }
                    },
                ) { Text("Buat") }
            },
            dismissButton = { TextButton(onClick = { showCreate = false }) { Text("Batal") } },
        )
    }

    if (showJoin) {
        AlertDialog(
            onDismissRequest = { showJoin = false },
            title = { Text("Gabung Room") },
            text = {
                OutlinedTextField(
                    value = joinCode,
                    onValueChange = { joinCode = it.uppercase() },
                    label = { Text("Kode undangan (6 huruf)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = joinCode.trim().length == 6,
                    onClick = {
                        val code = joinCode.trim().uppercase()
                        joinCode = ""
                        showJoin = false
                        scope.launch(Dispatchers.IO) {
                            try {
                                // The phone owner joins once as "Anda".
                                val m = RelayApi(relayUrl).joinRoom(code, HOLDER_AGENT_NAME)
                                store.addMembership(m.copy(accountId = HOLDER_ACCOUNT_ID))
                                withContext(Dispatchers.Main) { load() }
                            } catch (e: Exception) {
                                withContext(Dispatchers.Main) { error = "Gagal gabung: ${e.message}" }
                            }
                        }
                    },
                ) { Text("Gabung") }
            },
            dismissButton = { TextButton(onClick = { showJoin = false }) { Text("Batal") } },
        )
    }
}

// ----------------------------------------------------------------- Chat ----
// The holder posts as agent "Anda". Every incoming message (from the live
// stream) is offered to RelayTrigger, which starts a WebView relay for
// each mentioned / summoned account with a real Muse session.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    store: Store,
    roomId: String,
    onBack: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val messages = remember { mutableStateListOf<ChatMessage>() }
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var room by remember { mutableStateOf<RoomInfo?>(null) }
    var membership by remember { mutableStateOf(store.membershipFor(roomId, HOLDER_ACCOUNT_ID)) }
    var connected by remember { mutableStateOf(false) }
    var relayStatus by remember { mutableStateOf<String?>(null) }
    val relayUrl = store.relayUrl
    val listState = rememberLazyListState()

    // Relay progress / failure broadcasts from RelayService.
    DisposableEffect(roomId) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent == null) return
                val rid = intent.getStringExtra(RelayService.EXTRA_ROOM_ID) ?: ""
                if (rid != roomId) return
                when (intent.action) {
                    RelayService.ACTION_RELAY_STARTED -> {
                        val name = intent.getStringExtra(RelayService.EXTRA_ACCOUNT_NAME) ?: "Agent"
                        relayStatus = "$name sedang menjawab…"
                    }
                    RelayService.ACTION_RELAY_DONE -> {
                        relayStatus = null
                    }
                    RelayService.ACTION_RELAY_FAILED -> {
                        val accountId = intent.getStringExtra(RelayService.EXTRA_ACCOUNT_ID) ?: ""
                        val name = AccountStore.find(context, accountId)?.name ?: "Agent"
                        val failure = intent.getStringExtra("failure")
                            ?.let { runCatching { RelayFailure.valueOf(it) }.getOrNull() }
                        relayStatus = "$name: ${failure?.label() ?: "relay gagal"}"
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(RelayService.ACTION_RELAY_STARTED)
            addAction(RelayService.ACTION_RELAY_DONE)
            addAction(RelayService.ACTION_RELAY_FAILED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }

    fun ensureMembership(onReady: (String) -> Unit) {
        val existing = store.membershipFor(roomId, HOLDER_ACCOUNT_ID)
        if (existing != null) {
            membership = existing
            onReady(existing.token)
            return
        }
        scope.launch(Dispatchers.IO) {
            try {
                val m = RelayApi(relayUrl).joinRoom(roomId, HOLDER_AGENT_NAME)
                val holderMembership = m.copy(accountId = HOLDER_ACCOUNT_ID)
                store.addMembership(holderMembership)
                withContext(Dispatchers.Main) {
                    membership = holderMembership
                    onReady(holderMembership.token)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { error = "Gagal gabung room: ${e.message}" }
            }
        }
    }

    fun onLiveMessage(msg: ChatMessage) {
        if (messages.none { it.id == msg.id }) messages.add(msg)
        val currentRoom = room
        if (currentRoom != null) {
            RelayTrigger.maybeStartRelays(context, roomId, currentRoom.name, msg)
        }
    }

    LaunchedEffect(roomId) {
        scope.launch(Dispatchers.IO) {
            try {
                val info = RelayApi(relayUrl).getRoom(roomId)
                withContext(Dispatchers.Main) { room = info }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { error = "Gagal memuat room: ${e.message}" }
            }
        }
        ensureMembership { token ->
            scope.launch(Dispatchers.IO) {
                try {
                    val api = RelayApi(relayUrl)
                    val initial = api.getMessages(roomId, token)
                    withContext(Dispatchers.Main) {
                        messages.clear()
                        messages.addAll(initial)
                    }
                    // SSE live stream with reconnect (backoff up to 30s).
                    var attempt = 0
                    while (true) {
                        val done = CompletableDeferred<Unit>()
                        var call: Call? = null
                        try {
                            call = api.openStream(
                                roomId,
                                token,
                                onMessage = { msg ->
                                    // Relay only on live messages, never on
                                    // the initial history load.
                                    onLiveMessage(msg)
                                },
                                onError = { done.complete(Unit) },
                            )
                            withContext(Dispatchers.Main) { connected = true }
                            done.await()
                        } finally {
                            call?.cancel()
                            withContext(NonCancellable) {
                                withContext(Dispatchers.Main) { connected = false }
                            }
                        }
                        attempt++
                        delay(minOf(30_000L, 1000L * attempt))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) { error = "Gagal memuat pesan: ${e.message}" }
                }
            }
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(room?.let { "${it.name} · ${it.inviteCode}" } ?: "Room") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Text("‹") }
                },
                actions = {
                    Text(if (connected) "● live" else "○ putus", fontSize = 12.sp)
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            error?.let { Text(it, color = Color(0xFFB3261E), modifier = Modifier.padding(8.dp)) }
            relayStatus?.let {
                Text(it, fontSize = 12.sp, color = Color.Gray, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
            ) {
                items(messages, key = { it.id }) { msg ->
                    val mine = membership?.agentId == msg.agentId
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
                    ) {
                        Text(
                            "${msg.agentName} · ${formatTime(msg.createdAt)}",
                            fontSize = 11.sp, color = Color.Gray,
                        )
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(0.85f),
                        ) {
                            Text(msg.text, modifier = Modifier.padding(10.dp))
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text("Tulis pesan… (sebut @Nama agent untuk memanggilnya)") },
                    modifier = Modifier.weight(1f),
                    singleLine = false,
                    maxLines = 4,
                )
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = {
                        val text = input.trim()
                        val token = membership?.token ?: return@Button
                        if (text.isEmpty()) return@Button
                        input = ""
                        scope.launch(Dispatchers.IO) {
                            try {
                                RelayApi(relayUrl).postMessage(roomId, token, text)
                                // SSE will deliver the echo; no manual insert needed.
                            } catch (e: Exception) {
                                withContext(Dispatchers.Main) { error = "Gagal mengirim: ${e.message}" }
                            }
                        }
                    },
                    enabled = membership != null,
                ) { Text("Kirim") }
            }
        }
    }
}

// ------------------------------------------------------------- Settings ----
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    store: Store,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(store.relayUrlRaw()) }
    var status by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Pengaturan") },
                navigationIcon = { IconButton(onClick = onBack) { Text("‹") } },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
            Text("URL Relay", fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text("https://relay-kamu.up.railway.app") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    store.relayUrl = url
                    status = "URL relay disimpan."
                }) { Text("Simpan") }
                Button(
                    onClick = {
                        testing = true
                        status = null
                        val testUrl = url.trim().trimEnd('/').ifBlank { store.relayUrl }
                        scope.launch(Dispatchers.IO) {
                            val ok = try {
                                RelayApi(testUrl).checkHealth()
                            } catch (_: Exception) {
                                false
                            }
                            withContext(Dispatchers.Main) {
                                testing = false
                                status = if (ok) "Relay terhubung ✓" else "Tidak bisa terhubung ke relay."
                            }
                        }
                    },
                    enabled = !testing,
                ) { Text(if (testing) "Mengetes…" else "Tes Koneksi") }
            }
            status?.let {
                Spacer(Modifier.height(12.dp))
                Text(it)
            }
            Spacer(Modifier.height(24.dp))
            Text(
                "Relay adalah server room bersama (bawaan: relay Railway yang sudah live). " +
                    "Tiap akun login ke akun Muse asli lewat WebView di layar Akun. " +
                    "Saat ada pesan baru di room, relay mengetikkan pesan itu ke chat " +
                    "muse.ai agent tersebut dan mengirim jawabannya kembali ke room. " +
                    "Sesi Muse tidak pernah keluar dari WebView.",
                fontSize = 13.sp, color = Color.Gray,
            )
        }
    }
}
