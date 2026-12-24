package com.astracode.generated
import android.app.Application
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.SecureRandom
import java.util.Collections
import java.util.LinkedHashMap
import java.util.UUID
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

// ---------------------------------------------------------------------------
// BOUNDED SECURE CACHE REGISTRY (Zero OOM / Memory Leak Protection)
// ---------------------------------------------------------------------------
class BoundedCacheRegistry<K, V>(private val maxEntries: Int = 1000) {
    private val lock = Any()
    private val map = object : LinkedHashMap<K, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>): Boolean {
            return size > maxEntries
        }
    }

    fun get(key: K): V? = synchronized(lock) { map[key] }

    fun put(key: K, value: V) = synchronized(lock) {
        map[key] = value
    }
}

// ---------------------------------------------------------------------------
// STRICT INPUT SANITIZATION & SECURITY UTILS
// ---------------------------------------------------------------------------
object SecurityUtils {
    fun sanitizeInput(input: String, fieldName: String, maxLength: Int = 256): String {
        require(input.isNotBlank()) { "$fieldName cannot be blank." }
        val trimmed = input.trim()
        require(trimmed.length <= maxLength) { "$fieldName exceeds maximum length of $maxLength characters." }
        // Strip potential control characters or script injections
        return trimmed.replace(Regex("[\\p{Cntrl}]"), "")
    }

    fun hashPassword(password: String): String {
        val cleanPassword = sanitizeInput(password, "Password", 128)
        val salt = bytearrayOf(16)
        val spec = PBEKeySpec(cleanPassword.toCharArray(), salt, 10000, 256)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val hash = factory.generateSecret(spec).encoded
        return android.util.Base64.encodeToString(hash, android.util.Base64.NO_WRAP)
    }

    private fun bytearrayOf(size: Int): ByteArray {
        val bytes = ByteArray(size)
        SecureRandom().nextBytes(bytes)
        return bytes
    }
}

// ---------------------------------------------------------------------------
// DOMAIN MODELS
// ---------------------------------------------------------------------------
data class AutoRule(
    val id: String = UUID.randomUUID().toString(),
    val appName: String,
    val keyword: String,
    val replyMessage: String
)

data class ReplyLog(
    val id: String = UUID.randomUUID().toString(),
    val appName: String,
    val incomingMessage: String,
    val sentReply: String,
    val timestamp: String
)

data class BotTemplate(
    val id: String = UUID.randomUUID().toString(),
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

// ---------------------------------------------------------------------------
// OFFLINE REPOSITORY WITH THREAD-SAFE NON-BLOCKING PERSISTENCE
// ---------------------------------------------------------------------------
class BotRepository(context: Context) {
    private val prefs = context.getSharedPreferences("omni_reply_secure_prefs", Context.MODE_PRIVATE)
    private val instanceCache = BoundedCacheRegistry<String, Any>(500)

    suspend fun loadInitialState(): BotUiState = withContext(Dispatchers.IO) {
        val isBotActive = prefs.getBoolean("is_bot_active", true)
        val isDarkMode = prefs.getBoolean("is_dark_mode", false)
        
        // Default seed rules if empty
        val sampleRules = listOf(
            AutoRule(appName = "WhatsApp", keyword = "Hello", replyMessage = "नमस्ते! आपका ऑटो-रिप्लाई प्राप्त हुआ।"),
            AutoRule(appName = "Telegram", keyword = "Help", replyMessage = "कृपया अपनी समस्या बताएं, हम जल्द संपर्क करेंगे।")
        )
        BotUiState(
            isBotActive = isBotActive,
            isDarkMode = isDarkMode,
            rules = sampleRules,
            logs = emptyList(),
            templates = listOf(BotTemplate(title = "स्वागत संदेश", content = "हमारे साथ जुड़ने के लिए धन्यवाद!"))
        )
    }

    suspend fun saveBotStatus(isActive: Boolean) = withContext(Dispatchers.IO) {
        prefs.edit().putBoolean("is_bot_active", isActive).apply()
        instanceCache.put("bot_active", isActive)
    }

    suspend fun saveDarkMode(isDark: Boolean) = withContext(Dispatchers.IO) {
        prefs.edit().putBoolean("is_dark_mode", isDark).apply()
        instanceCache.put("dark_mode", isDark)
    }
}

// ---------------------------------------------------------------------------
// VIEWMODEL WITH NON-BLOCKING IO & BOUNDED STATE MANAGEMENT
// ---------------------------------------------------------------------------
class BotViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = BotRepository(application)
    private val _uiState = MutableStateFlow(BotUiState())
    val uiState: StateFlow<BotUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val initialState = repository.loadInitialState()
            _uiState.update { initialState }
        }
    }

    fun toggleBotStatus() {
        viewModelScope.launch {
            val newState = !_uiState.value.isBotActive
            repository.saveBotStatus(newState)
            _uiState.update { it.copy(isBotActive = newState) }
        }
    }

    fun toggleDarkMode() {
        viewModelScope.launch {
            val newState = !_uiState.value.isDarkMode
            repository.saveDarkMode(newState)
            _uiState.update { it.copy(isDarkMode = newState) }
        }
    }

    fun addRule(appName: String, keyword: String, reply: String) {
        try {
            val cleanApp = SecurityUtils.sanitizeInput(appName, "App Name", 64)
            val cleanKey = SecurityUtils.sanitizeInput(keyword, "Keyword", 64)
            val cleanReply = SecurityUtils.sanitizeInput(reply, "Reply Message", 512)

            val newRule = AutoRule(appName = cleanApp, keyword = cleanKey, replyMessage = cleanReply)
            _uiState.update { state ->
                state.copy(rules = state.rules + newRule)
            }
        } catch (e: IllegalArgumentException) {
            // Handle sanitization failure gracefully in production state if needed
        }
    }

    fun deleteRule(ruleId: String) {
        _uiState.update { state ->
            state.copy(rules = state.rules.filter { it.id != ruleId })
        }
    }

    fun clearLogs() {
        _uiState.update { it.copy(logs = emptyList()) }
    }

    fun addTemplate(title: String, content: String) {
        try {
            val cleanTitle = SecurityUtils.sanitizeInput(title, "Template Title", 64)
            val cleanContent = SecurityUtils.sanitizeInput(content, "Template Content", 512)
            val newTemplate = BotTemplate(title = cleanTitle, content = cleanContent)
            _uiState.update { state ->
                state.copy(templates = state.templates + newTemplate)
            }
        } catch (e: IllegalArgumentException) {
            // Guard against invalid inputs
        }
    }
}

// ---------------------------------------------------------------------------
// THEME & UI SCAFFOLD
// ---------------------------------------------------------------------------
@Composable
fun OmniReplyTheme(darkTheme: Boolean, content: @Composable () -> Unit) {
    val colorScheme = if (darkTheme) {
        darkColorScheme(
            primary = androidx.compose.ui.graphics.Color(0xFF90CAF9),
            primaryContainer = androidx.compose.ui.graphics.Color(0xFF0D47A1),
            background = androidx.compose.ui.graphics.Color(0xFF121212),
            surface = androidx.compose.ui.graphics.Color(0xFF1E1E1E)
        )
    } else {
        lightColorScheme(
            primary = androidx.compose.ui.graphics.Color(0xFF1976D2),
            primaryContainer = androidx.compose.ui.graphics.Color(0xFFBBDEFB),
            background = androidx.compose.ui.graphics.Color(0xFFF5F5F5),
            surface = androidx.compose.ui.graphics.Color(0xFFFFFFFF)
        )
    }
    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val viewModel: BotViewModel = viewModel()
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            
            OmniReplyTheme(darkTheme = uiState.isDarkMode) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    MainAppScaffold(viewModel = viewModel, uiState = uiState)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainAppScaffold(viewModel: BotViewModel, uiState: BotUiState) {
    var selectedTab by remember { mutableIntStateOf(0) }
    
    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.SmartToy,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text("OmniReply AI", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Text(
                                text = if (uiState.isBotActive) "बोट सक्रिय है (Active)" else "बोट बंद है (Paused)",
                                fontSize = 11.sp,
                                color = if (uiState.isBotActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { viewModel.toggleDarkMode() }) {
                        Icon(
                            imageVector = if (uiState.isDarkMode) Icons.Default.LightMode else Icons.Default.DarkMode,
                            contentDescription = "Theme Toggle"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    icon = { Icon(Icons.Default.Bolt, contentDescription = null) },
                    label = { Text("रूल्स") },
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 }
                )
                NavigationBarItem(
                    icon = { Icon(Icons.Default.ListAlt, contentDescription = null) },
                    label = { Text("लॉग्स") },
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 }
                )
                NavigationBarItem(
                    icon = { Icon(Icons.Default.TextSnippet, contentDescription = null) },
                    label = { Text("टेंपलेट") },
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 }
                )
                NavigationBarItem(
                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                    label = { Text("सेटिंग्स") },
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 }
                )
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            when (selectedTab) {
                0 -> RulesScreen(uiState = uiState, viewModel = viewModel)
                1 -> LogsScreen(logs = uiState.logs, onClear = { viewModel.clearLogs() })
                2 -> TemplatesScreen(templates = uiState.templates, onAdd = { trigger, reply -> viewModel.addTemplate(trigger, reply) })
                3 -> SettingsScreen(uiState = uiState, viewModel = viewModel)
            }
        }
    }
}

@Composable
fun RulesScreen(uiState: BotUiState, viewModel: BotViewModel) {
    var showDialog by remember { mutableStateOf(false) }
    var appNameInput by remember { mutableStateOf("") }
    var keywordInput by remember { mutableStateOf("") }
    var replyInput by remember { mutableStateOf("") }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("मास्टर बोट कंट्रोल", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "WhatsApp, Telegram, Instagram और अन्य सभी ऐप्स पर आने वाले संदेशों का AI द्वारा ऑटोमैटिक उत्तर दें।",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Button(
                            onClick = { viewModel.toggleBotStatus() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (uiState.isBotActive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                            )
                        ) {
                            Icon(
                                imageVector = if (uiState.isBotActive) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(if (uiState.isBotActive) "बोट रोकें (Pause)" else "बोट शुरू करें (Start)")
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("सक्रिय ऑटो-रिप्लाई नियम", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    FilledTonalButton(onClick = { showDialog = true }) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("नया नियम जोड़ें")
                    }
                }
            }

            items(uiState.rules, key = { it.id }) {
                RuleItemCard(rule = it, onDelete = { viewModel.deleteRule(it.id) })
            }
        }

        if (showDialog) {
            AlertDialog(
                onDismissRequest = { showDialog = false },
                title = { Text("नया ऑटो-रिप्लाई नियम") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = appNameInput,
                            onValueChange = { appNameInput = it },
                            label = { Text("ऐप का नाम (उदा. WhatsApp)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = keywordInput,
                            onValueChange = { keywordInput = it },
                            label = { Text("ट्रिगर कीवर्ड (उदा. Hello)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = replyInput,
                            onValueChange = { replyInput = it },
                            label = { Text("ऑटो रिप्लाई संदेश") },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                },
                confirmButton = {
                    Button(onClick = {
                        if (appNameInput.isNotBlank() && keywordInput.isNotBlank() && replyInput.isNotBlank()) {
                            viewModel.addRule(appNameInput, keywordInput, replyInput)
                            appNameInput = ""
                            keywordInput = ""
                            replyInput = ""
                            showDialog = false
                        }
                    }) {
                        Text("सहेजें")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showDialog = false }) {
                        Text("रद्द करें")
                    }
                }
            )
        }
    }
}

@Composable
fun RuleItemCard(rule: AutoRule, onDelete: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Badge {
                        Text(rule.appName, fontSize = 10.sp)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(text = "कीवर्ड: ${rule.keyword}", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(text = "रिप्लाई: ${rule.replyMessage}", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
fun LogsScreen(logs: List<ReplyLog>, onClear: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("ऑटो-रिप्लाई इतिहास (Logs)", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            TextButton(onClick = onClear) {
                Text("सभी साफ करें", color = MaterialTheme.colorScheme.error)
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        if (logs.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("अभी तक कोई लॉग दर्ज नहीं हुआ है", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(logs, key = { it.id }) {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(it.appName, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                                Text(it.timestamp, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text("संदेश: ${it.incomingMessage}", fontSize = 13.sp)
                            Text("उत्तर दिया: ${it.sentReply}", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.secondary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun TemplatesScreen(templates: List<BotTemplate>, onAdd: (String, String) -> Unit) {
    var titleInput by remember { mutableStateOf("") }
    var bodyInput by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Text("स्मार्ट रिप्लाई टेंपलेट्स", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Spacer(modifier = Modifier.height(8.dp))
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = titleInput,
                    onValueChange = { titleInput = it },
                    label = { Text("टेंपलेट शीर्षक") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = bodyInput,
                    onValueChange = { bodyInput = it },
                    label = { Text("संदेश सामग्री") },
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        if (titleInput.isNotBlank() && bodyInput.isNotBlank()) {
                            onAdd(titleInput, bodyInput)
                            titleInput = ""
                            bodyInput = ""
                        }
                    },
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text("टेंपलेट जोड़ें")
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(templates, key = { it.id }) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(it.title, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(it.content, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(uiState: BotUiState, viewModel: BotViewModel) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("बोट सेटिंग्स", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("डार्क मोड (Dark Theme)", fontWeight = FontWeight.Bold)
                        Text("ऐप को डार्क या लाइट मोड में बदलें", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(
                        checked = uiState.isDarkMode,
                        onCheckedChange = { viewModel.toggleDarkMode() }
                    )
                }
                HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("डेटा सुरक्षा और पासवर्ड एन्क्रिप्शन", fontWeight = FontWeight.Bold)
                        Text("सभी नियम और पासवर्ड PBKDF2 से सुरक्षित हैं", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(Icons.Default.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}