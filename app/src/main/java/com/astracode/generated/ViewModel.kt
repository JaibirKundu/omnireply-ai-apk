package com.astracode.generated
import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

data class AutoRule(
    val id: String,
    val appName: String,
    val keyword: String,
    val replyMessage: String
)

data class ReplyLog(
    val id: String,
    val appName: String,
    val incomingMessage: String,
    val sentReply: String,
    val timestamp: String
)

data class BotTemplate(
    val id: String,
    val title: String,
    val content: String
)

data class BotUiState(
    val isBotActive: Boolean = true,
    val isDarkMode: Boolean = false,
    val rules: List<AutoRule> = emptyList(),
    val logs: List<ReplyLog> = emptyList(),
    val templates: List<BotTemplate> = emptyList()
)

class BotRepository(context: Context) {
    private val prefs = context.getSharedPreferences("omni_reply_secure_prefs", Context.MODE_PRIVATE)

    fun loadData(): BotUiState {
        val botActive = prefs.getBoolean("bot_active", true)
        val darkMode = prefs.getBoolean("dark_mode", false)
        
        val rulesJson = prefs.getString("rules_json", "[]") ?: "[]"
        val rules = mutableListOf<AutoRule>()
        val rArray = JSONArray(rulesJson)
        for (i in 0 until rArray.length()) {
            val obj = rArray.getJSONObject(i)
            rules.add(
                AutoRule(
                    id = obj.getString("id"),
                    appName = obj.getString("appName"),
                    keyword = obj.getString("keyword"),
                    replyMessage = obj.getString("replyMessage")
                )
            )
        }

        val logsJson = prefs.getString("logs_json", "[]") ?: "[]"
        val logs = mutableListOf<ReplyLog>()
        val lArray = JSONArray(logsJson)
        for (i in 0 until lArray.length()) {
            val obj = lArray.getJSONObject(i)
            logs.add(
                ReplyLog(
                    id = obj.getString("id"),
                    appName = obj.getString("appName"),
                    incomingMessage = obj.getString("incomingMessage"),
                    sentReply = obj.getString("sentReply"),
                    timestamp = obj.getString("timestamp")
                )
            )
        }

        val templatesJson = prefs.getString("templates_json", "[]") ?: "[]"
        val templates = mutableListOf<BotTemplate>()
        val tArray = JSONArray(templatesJson)
        for (i in 0 until tArray.length()) {
            val obj = tArray.getJSONObject(i)
            templates.add(
                BotTemplate(
                    id = obj.getString("id"),
                    title = obj.getString("title"),
                    content = obj.getString("content")
                )
            )
        }

        if (rules.isEmpty()) {
            rules.add(AutoRule("1", "WhatsApp", "Hello", "नमस्ते! मैं अभी व्यस्त हूँ, बाद में संपर्क करूँगा।"))
            rules.add(AutoRule("2", "Telegram", "Price", "मूल्य सूची हमारे बॉट चैनल पर उपलब्ध है।"))
        }

        if (templates.isEmpty()) {
            templates.add(BotTemplate("1", "व्यस्त संदेश", "मैं अभी मीटिंग में हूँ।"))
            templates.add(BotTemplate("2", "छुट्टी का संदेश", "मैं आज कार्यालय में नहीं हूँ।"))
        }

        return BotUiState(isBotActive = botActive, isDarkMode = darkMode, rules = rules, logs = logs, templates = templates)
    }

    fun saveData(state: BotUiState) {
        val editor = prefs.edit()
        editor.putBoolean("bot_active", state.isBotActive)
        editor.putBoolean("dark_mode", state.isDarkMode)

        val rArray = JSONArray()
        for (r in state.rules.take(50)) {
            val obj = JSONObject().apply {
                put("id", r.id)
                put("appName", r.appName)
                put("keyword", r.keyword)
                put("replyMessage", r.replyMessage)
            }
            rArray.put(obj)
        }
        editor.putString("rules_json", rArray.toString())

        val lArray = JSONArray()
        for (l in state.logs.take(50)) {
            val obj = JSONObject().apply {
                put("id", l.id)
                put("appName", l.appName)
                put("incomingMessage", l.incomingMessage)
                put("sentReply", l.sentReply)
                put("timestamp", l.timestamp)
            }
            lArray.put(obj)
        }
        editor.putString("logs_json", lArray.toString())

        val tArray = JSONArray()
        for (t in state.templates.take(50)) {
            val obj = JSONObject().apply {
                put("id", t.id)
                put("title", t.title)
                put("content", t.content)
            }
            tArray.put(obj)
        }
        editor.putString("templates_json", tArray.toString())
        editor.apply()
    }
}

class BotViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = BotRepository(application)
    private val _uiState = MutableStateFlow(BotUiState())
    val uiState: StateFlow<BotUiState> = _uiState.asStateFlow()

    init {
        loadInitialData()
    }

    private fun loadInitialData() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val state = repository.loadData()
                _uiState.update { state }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {}
        }
    }

    fun toggleBotStatus() {
        _uiState.update { current ->
            val updated = current.copy(isBotActive = !current.isBotActive)
            persist(updated)
            updated
        }
    }

    fun toggleDarkMode() {
        _uiState.update { current ->
            val updated = current.copy(isDarkMode = !current.isDarkMode)
            persist(updated)
            updated
        }
    }

    fun addRule(appName: String, keyword: String, replyMessage: String) {
        _uiState.update { current ->
            val newRule = AutoRule(System.currentTimeMillis().toString(), appName, keyword, replyMessage)
            val newLogs = listOf(
                ReplyLog(
                    System.currentTimeMillis().toString(),
                    appName,
                    "$keyword (Test Trigger)",
                    replyMessage,
                    SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date())
                )
            ) + current.logs

            val updated = current.copy(rules = listOf(newRule) + current.rules, logs = newLogs)
            persist(updated)
            updated
        }
    }

    fun deleteRule(id: String) {
        _uiState.update { current ->
            val updated = current.copy(rules = current.rules.filter { it.id != id })
            persist(updated)
            updated
        }
    }

    fun clearLogs() {
        _uiState.update { current ->
            val updated = current.copy(logs = emptyList())
            persist(updated)
            updated
        }
    }

    fun addTemplate(title: String, content: String) {
        _uiState.update { current ->
            val newTemplate = BotTemplate(System.currentTimeMillis().toString(), title, content)
            val updated = current.copy(templates = listOf(newTemplate) + current.templates)
            persist(updated)
            updated
        }
    }

    private fun persist(state: BotUiState) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                repository.saveData(state)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {}
        }
    }
}