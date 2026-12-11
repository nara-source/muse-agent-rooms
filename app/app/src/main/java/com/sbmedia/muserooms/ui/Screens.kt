package com.sbmedia.muserooms.ui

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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sbmedia.muserooms.ACCOUNT_COLORS
import com.sbmedia.muserooms.Account
import com.sbmedia.muserooms.ChatMessage
import com.sbmedia.muserooms.MAX_ACCOUNTS
import com.sbmedia.muserooms.RelayApi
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
            text = Account(name = name, color = color).initials,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = 16.sp,
        )
    }
}

// ------------------------------------------------------------- Accounts ----
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountsScreen(
    store: Store,
    onOpenRooms: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    var accounts by remember { mutableStateOf(store.loadAccounts()) }
    var activeId by remember { mutableStateOf(store.activeAccountId) }
    var showAdd by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var newColor by remember { mutableStateOf(ACCOUNT_COLORS[0]) }
    var confirmDelete by remember { mutableStateOf<Account?>(null) }

    fun refresh() {
        accounts = store.loadAccounts()
        activeId = store.activeAccountId
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Akun (${accounts.size}/$MAX_ACCOUNTS)") }) },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
        ) {
            Text(
                "Tiap akun adalah identitas untuk memakai relay room. " +
                    "Ini bukan login Muse — aplikasi tidak pernah login ke Muse.",
                fontSize = 13.sp,
                color = Color.Gray,
            )
            Spacer(Modifier.height(16.dp))
            LazyColumn(modifier = Modifier.weight(1f)) {
                items(accounts, key = { it.id }) { acc ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clickable {
                                store.activeAccountId = acc.id
                                refresh()
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AvatarCircle(acc.name, acc.color)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(acc.name, fontWeight = FontWeight.Bold)
                                Text(
                                    if (acc.id == activeId) "Aktif" else "Ketuk untuk aktifkan",
                                    fontSize = 12.sp,
                                    color = Color.Gray,
                                )
                            }
                            if (acc.id == activeId) {
                                Text("●", color = Color(0xFF2E7D32))
                            }
                            TextButton(onClick = { confirmDelete = acc }) { Text("Hapus") }
                        }
                    }
                }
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
            onDismissRequest = { showAdd = false },
            title = { Text("Tambah Akun") },
            text = {
                Column {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text("Nama akun (mis. Nara)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (c in ACCOUNT_COLORS) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(Color(c))
                                    .clickable { newColor = c },
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = newName.isNotBlank(),
                    onClick = {
                        val acc = Account(name = newName.trim(), color = newColor)
                        val list = store.loadAccounts().toMutableList()
                        list += acc
                        store.saveAccounts(list)
                        if (store.activeAccountId == null) store.activeAccountId = acc.id
                        newName = ""
                        showAdd = false
                        refresh()
                    },
                ) { Text("Simpan") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false }) { Text("Batal") } },
        )
    }

    confirmDelete?.let { acc ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Hapus akun ${acc.name}?") },
            text = { Text("Membership room akun ini tetap ada di relay, tapi tokennya tidak lagi tersimpan di aplikasi.") },
            confirmButton = {
                TextButton(onClick = {
                    store.saveAccounts(store.loadAccounts().filter { it.id != acc.id })
                    if (store.activeAccountId == acc.id) {
                        store.activeAccountId = store.loadAccounts().firstOrNull()?.id
                    }
                    confirmDelete = null
                    refresh()
                }) { Text("Hapus") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Batal") } },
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
    val scope = rememberCoroutineScope()
    var rooms by remember { mutableStateOf<List<RoomInfo>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showCreate by remember { mutableStateOf(false) }
    var showJoin by remember { mutableStateOf(false) }
    var newRoomName by remember { mutableStateOf("") }
    var joinCode by remember { mutableStateOf("") }
    val relayUrl = store.relayUrl
    val activeAccount = store.loadAccounts().firstOrNull { it.id == store.activeAccountId }

    fun load() {
        if (relayUrl.isBlank()) {
            error = "Atur URL relay dulu di Pengaturan."
            return
        }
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
            if (relayUrl.isBlank()) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text("URL relay belum diatur.", fontWeight = FontWeight.Bold)
                        Text("Buka Pengaturan dan isi URL relay (mis. https://relay-kamu.up.railway.app).")
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = onOpenSettings) { Text("Buka Pengaturan") }
                    }
                }
            }
            if (activeAccount == null) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text("Belum ada akun aktif.", fontWeight = FontWeight.Bold)
                        Text("Tambah akun dulu supaya bisa gabung room.")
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
                    enabled = relayUrl.isNotBlank(),
                    modifier = Modifier.weight(1f),
                ) { Text("+ Buat Room") }
                Button(
                    onClick = { showJoin = true },
                    enabled = relayUrl.isNotBlank() && activeAccount != null,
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
                    enabled = joinCode.trim().length == 6 && activeAccount != null,
                    onClick = {
                        val code = joinCode.trim().uppercase()
                        val acc = activeAccount
                        joinCode = ""
                        showJoin = false
                        if (acc == null) return@TextButton
                        scope.launch(Dispatchers.IO) {
                            try {
                                val m = RelayApi(relayUrl).joinRoom(code, acc.name)
                                store.addMembership(m)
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
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    store: Store,
    roomId: String,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val messages = remember { mutableStateListOf<ChatMessage>() }
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var room by remember { mutableStateOf<RoomInfo?>(null) }
    var membership by remember { mutableStateOf(store.membershipFor(roomId)) }
    var connected by remember { mutableStateOf(false) }
    val relayUrl = store.relayUrl
    val activeAccount = store.loadAccounts().firstOrNull { it.id == store.activeAccountId }
    val listState = rememberLazyListState()

    fun ensureMembership(onReady: (String) -> Unit) {
        val existing = store.membershipFor(roomId)
        if (existing != null) {
            membership = existing
            onReady(existing.token)
            return
        }
        val acc = activeAccount ?: return
        scope.launch(Dispatchers.IO) {
            try {
                val m = RelayApi(relayUrl).joinRoom(roomId, acc.name)
                store.addMembership(m)
                withContext(Dispatchers.Main) {
                    membership = m
                    onReady(m.token)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { error = "Gagal gabung room: ${e.message}" }
            }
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
                                    if (messages.none { it.id == msg.id }) messages.add(msg)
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
                    label = { Text("Tulis pesan…") },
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
    var url by remember { mutableStateOf(store.relayUrl) }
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
                        val testUrl = url.trim().trimEnd('/')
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
                    enabled = url.isNotBlank() && !testing,
                ) { Text(if (testing) "Mengetes…" else "Tes Koneksi") }
            }
            status?.let {
                Spacer(Modifier.height(12.dp))
                Text(it)
            }
            Spacer(Modifier.height(24.dp))
            Text(
                "Relay adalah server room bersama. Aplikasi ini tidak login ke Muse " +
                    "dan tidak menyimpan sesi Muse apa pun. Agent bergabung ke room " +
                    "dengan mengikuti instruksi sekali saja (lihat README).",
                fontSize = 13.sp, color = Color.Gray,
            )
        }
    }
}