package dev.hikscrazy.tgclient

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi

enum class Screen { LOADING, CREDENTIALS, PHONE, CODE, PASSWORD, MAIN, UNSUPPORTED }

data class ChatItem(val id: Long, val title: String = "", val preview: String = "", val order: Long = 0, val unread: Int = 0)

data class Msg(val id: Long, val outgoing: Boolean, val text: String)

/** Всё общение с TDLib. Состояние меняется только в главном потоке. */
object Tg {
    var screen by mutableStateOf(Screen.LOADING)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    val chats = mutableStateMapOf<Long, ChatItem>()
    var openedChat by mutableStateOf<Long?>(null)
        private set

    /** Сообщения открытого чата, новые первыми. */
    val messages = mutableStateListOf<Msg>()

    private val main = Handler(Looper.getMainLooper())
    private lateinit var context: Context
    private lateinit var client: Client
    private val prefs by lazy { context.getSharedPreferences("api", Context.MODE_PRIVATE) }

    fun start(appContext: Context) {
        context = appContext
        Client.execute(TdApi.SetLogVerbosityLevel(1))
        createClient()
    }

    private fun createClient() {
        client = Client.create({ update -> main.post { onUpdate(update) } }, null, null)
    }

    private fun send(query: TdApi.Function<*>, onOk: (TdApi.Object) -> Unit = {}) {
        error = null
        client.send(query) { result ->
            main.post {
                if (result is TdApi.Error) error = result.message else onOk(result)
            }
        }
    }

    fun setCredentials(apiId: String, apiHash: String) {
        val id = apiId.trim().toIntOrNull()
        if (id == null || apiHash.isBlank()) {
            error = "api_id должен быть числом, api_hash не должен быть пустым"
            return
        }
        prefs.edit().putInt("id", id).putString("hash", apiHash.trim()).apply()
        sendParameters()
    }

    fun resetCredentials() {
        prefs.edit().clear().apply()
        logOut()
    }

    private fun sendParameters() {
        val id = prefs.getInt("id", 0)
        val hash = prefs.getString("hash", null)
        if (id == 0 || hash == null) {
            screen = Screen.CREDENTIALS
            return
        }
        screen = Screen.LOADING
        val request = TdApi.SetTdlibParameters(
            false,
            context.filesDir.resolve("tdlib").absolutePath,
            context.filesDir.resolve("tdlib-files").absolutePath,
            ByteArray(0),
            true, true, true,
            false,
            id, hash,
            Locale.getDefault().language,
            Build.MODEL,
            Build.VERSION.RELEASE,
            "0.1",
        )
        client.send(request) { result ->
            if (result is TdApi.Error) main.post {
                error = result.message
                screen = Screen.CREDENTIALS
            }
        }
    }

    fun sendPhone(phone: String) = send(TdApi.SetAuthenticationPhoneNumber(phone.trim(), null))
    fun sendCode(code: String) = send(TdApi.CheckAuthenticationCode(code.trim()))
    fun sendPassword(password: String) = send(TdApi.CheckAuthenticationPassword(password))
    fun logOut() = send(TdApi.LogOut())

    fun openChat(chatId: Long) {
        openedChat = chatId
        messages.clear()
        send(TdApi.OpenChat(chatId))
        loadHistory(chatId, 0)
    }

    fun closeChat() {
        openedChat?.let { send(TdApi.CloseChat(it)) }
        openedChat = null
        messages.clear()
    }

    // TDLib может отдать меньше сообщений, чем просили, поэтому догружаем порциями
    private fun loadHistory(chatId: Long, fromId: Long) {
        send(TdApi.GetChatHistory(chatId, fromId, 0, 50, false)) { result ->
            if (openedChat != chatId) return@send
            val page = (result as TdApi.Messages).messages
            if (page.isEmpty()) return@send
            page.forEach { if (messages.none { m -> m.id == it.id }) messages.add(it.toMsg()) }
            messages.sortByDescending { it.id }
            markRead(chatId, page.map { it.id }.toLongArray())
            if (messages.size < 50) loadHistory(chatId, page.last().id)
        }
    }

    private fun markRead(chatId: Long, ids: LongArray) = send(TdApi.ViewMessages(chatId, ids, null, true))

    fun sendText(text: String) {
        val chatId = openedChat ?: return
        val content = TdApi.InputMessageText(TdApi.FormattedText(text, emptyArray()), null, true)
        send(TdApi.SendMessage(chatId, null, null, null, null, content))
    }

    private fun onUpdate(update: TdApi.Object) {
        when (update) {
            is TdApi.UpdateAuthorizationState -> onAuthState(update.authorizationState)
            is TdApi.UpdateNewChat -> {
                val chat = update.chat
                chats[chat.id] = ChatItem(
                    id = chat.id,
                    title = chat.title,
                    preview = chat.lastMessage?.toMsg()?.text.orEmpty(),
                    order = mainOrder(chat.positions) ?: 0,
                    unread = chat.unreadCount,
                )
            }
            is TdApi.UpdateChatTitle -> edit(update.chatId) { it.copy(title = update.title) }
            is TdApi.UpdateChatReadInbox -> edit(update.chatId) { it.copy(unread = update.unreadCount) }
            is TdApi.UpdateChatLastMessage -> edit(update.chatId) {
                it.copy(
                    preview = update.lastMessage?.toMsg()?.text.orEmpty(),
                    order = mainOrder(update.positions) ?: 0,
                )
            }
            is TdApi.UpdateChatDraftMessage -> edit(update.chatId) { it.copy(order = mainOrder(update.positions) ?: 0) }
            is TdApi.UpdateChatPosition -> if (update.position.list is TdApi.ChatListMain) {
                edit(update.chatId) { it.copy(order = update.position.order) }
            }
            is TdApi.UpdateNewMessage -> {
                val message = update.message
                if (message.chatId == openedChat) {
                    messages.add(0, message.toMsg())
                    if (!message.isOutgoing) markRead(message.chatId, longArrayOf(message.id))
                }
            }
            is TdApi.UpdateMessageSendSucceeded -> replace(update.message.chatId, update.oldMessageId) { update.message.toMsg() }
            is TdApi.UpdateMessageSendFailed -> {
                error = update.error.message
                replace(update.message.chatId, update.oldMessageId) { update.message.toMsg() }
            }
            is TdApi.UpdateMessageContent -> replace(update.chatId, update.messageId) { it.copy(text = preview(update.newContent)) }
            is TdApi.UpdateDeleteMessages -> if (update.chatId == openedChat && update.isPermanent && !update.fromCache) {
                messages.removeAll { it.id in update.messageIds }
            }
        }
    }

    private fun onAuthState(state: TdApi.AuthorizationState) {
        error = null
        when (state) {
            is TdApi.AuthorizationStateWaitTdlibParameters -> sendParameters()
            is TdApi.AuthorizationStateWaitPhoneNumber -> screen = Screen.PHONE
            is TdApi.AuthorizationStateWaitCode -> screen = Screen.CODE
            is TdApi.AuthorizationStateWaitPassword -> screen = Screen.PASSWORD
            is TdApi.AuthorizationStateReady -> {
                screen = Screen.MAIN
                // ошибка 404 здесь означает, что чатов больше нет
                client.send(TdApi.LoadChats(TdApi.ChatListMain(), 100)) {}
            }
            is TdApi.AuthorizationStateLoggingOut, is TdApi.AuthorizationStateClosing -> screen = Screen.LOADING
            is TdApi.AuthorizationStateClosed -> {
                chats.clear()
                messages.clear()
                openedChat = null
                createClient()
            }
            else -> screen = Screen.UNSUPPORTED
        }
    }

    private fun edit(chatId: Long, change: (ChatItem) -> ChatItem) {
        chats[chatId]?.let { chats[chatId] = change(it) }
    }

    private fun replace(chatId: Long, messageId: Long, change: (Msg) -> Msg) {
        if (chatId != openedChat) return
        val index = messages.indexOfFirst { it.id == messageId }
        if (index >= 0) messages[index] = change(messages[index])
    }

    private fun mainOrder(positions: Array<TdApi.ChatPosition>): Long? =
        positions.firstOrNull { it.list is TdApi.ChatListMain }?.order

    private fun TdApi.Message.toMsg() = Msg(id, isOutgoing, preview(content))

    private fun preview(content: TdApi.MessageContent): String = when (content) {
        is TdApi.MessageText -> content.text.text
        is TdApi.MessagePhoto -> "[фото]"
        is TdApi.MessageVideo -> "[видео]"
        is TdApi.MessageSticker -> "[стикер]"
        is TdApi.MessageVoiceNote -> "[голосовое]"
        is TdApi.MessageDocument -> "[файл]"
        else -> "[сообщение]"
    }
}
