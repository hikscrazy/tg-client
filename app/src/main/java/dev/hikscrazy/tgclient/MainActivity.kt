package dev.hikscrazy.tgclient

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.safeDrawingPadding()) {
                        Tg.error?.let {
                            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
                        }
                        Root()
                    }
                }
            }
        }
    }
}

@Composable
private fun Root() {
    when (Tg.screen) {
        Screen.LOADING -> Center { CircularProgressIndicator() }
        Screen.CREDENTIALS -> Credentials()
        Screen.PHONE -> Column {
            Input("Номер телефона (+7...)", KeyboardType.Phone, onSubmit = Tg::sendPhone)
            TextButton(onClick = Tg::resetCredentials) { Text("Изменить api_id") }
        }
        Screen.CODE -> Input("Код из Telegram", KeyboardType.Number, onSubmit = Tg::sendCode)
        Screen.PASSWORD -> Input("Облачный пароль", KeyboardType.Password, secret = true, onSubmit = Tg::sendPassword)
        Screen.MAIN -> Tg.openedChat?.let { Chat(it) } ?: ChatList()
        Screen.UNSUPPORTED -> Center { Text("Этот способ входа пока не поддерживается") }
    }
}

@Composable
private fun Center(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }
}

@Composable
private fun Credentials() {
    var id by rememberSaveable { mutableStateOf("") }
    var hash by rememberSaveable { mutableStateOf("") }
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Возьмите api_id и api_hash на my.telegram.org")
        OutlinedTextField(id, { id = it }, label = { Text("api_id") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(hash, { hash = it }, label = { Text("api_hash") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Button(onClick = { Tg.setCredentials(id, hash) }) { Text("Дальше") }
    }
}

@Composable
private fun Input(label: String, type: KeyboardType, secret: Boolean = false, onSubmit: (String) -> Unit) {
    var value by remember(label) { mutableStateOf("") }
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = value,
            onValueChange = { value = it },
            label = { Text(label) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = type),
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(onClick = { onSubmit(value) }, enabled = value.isNotBlank()) { Text("Дальше") }
    }
}

@Composable
private fun ChatList() {
    val chats = Tg.chats.values.filter { it.order != 0L }
        .sortedWith(compareByDescending<ChatItem> { it.order }.thenByDescending { it.id })
    Column {
        TextButton(onClick = { Tg.logOut() }) { Text("Выйти") }
        LazyColumn(Modifier.fillMaxSize()) {
            items(chats, key = { it.id }) { chat ->
                ListItem(
                    headlineContent = { Text(chat.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Text(chat.preview, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    trailingContent = { if (chat.unread > 0) Badge { Text("${chat.unread}") } },
                    modifier = Modifier.clickable { Tg.openChat(chat.id) },
                )
            }
        }
    }
}

@Composable
private fun Chat(chatId: Long) {
    BackHandler { Tg.closeChat() }
    var draft by rememberSaveable(chatId) { mutableStateOf("") }
    Column(Modifier.fillMaxSize()) {
        Text(
            Tg.chats[chatId]?.title.orEmpty(),
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            modifier = Modifier.padding(16.dp),
        )
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), reverseLayout = true) {
            items(Tg.messages, key = { it.id }) { msg ->
                Box(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp),
                    contentAlignment = if (msg.outgoing) Alignment.CenterEnd else Alignment.CenterStart,
                ) {
                    Surface(
                        color = if (msg.outgoing) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        shape = MaterialTheme.shapes.large,
                        modifier = Modifier.widthIn(max = 300.dp),
                    ) { Text(msg.text, Modifier.padding(10.dp)) }
                }
            }
        }
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(draft, { draft = it }, Modifier.weight(1f), placeholder = { Text("Сообщение") }, maxLines = 4)
            TextButton(
                onClick = { Tg.sendText(draft.trim()); draft = "" },
                enabled = draft.isNotBlank(),
            ) { Text("➤") }
        }
    }
}
