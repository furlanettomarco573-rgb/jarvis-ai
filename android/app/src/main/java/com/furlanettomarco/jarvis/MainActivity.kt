package com.furlanettomarco.jarvis

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { JarvisApp() }
    }
}

private class JarvisViewModel(private val appContext: android.content.Context) : ViewModel() {
    private val engine = LocalAiEngine(appContext)
    private val store = ChatStore(appContext)
    private val _messages = MutableStateFlow(store.load())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()
    private val _modelStatus = MutableStateFlow(
        if (engine.hasUsableModel()) ModelStatus.READY_TO_LOAD else ModelStatus.MISSING
    )
    val modelStatus: StateFlow<ModelStatus> = _modelStatus.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()
    private val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating.asStateFlow()

    init {
        if (engine.hasUsableModel()) initializeModel()
    }

    fun importModel(uri: Uri) {
        viewModelScope.launch {
            _error.value = null
            _modelStatus.value = ModelStatus.IMPORTING
            runCatching {
                engine.importModelFromUri(uri)
                initializeModelInternal()
            }.onFailure { throwable ->
                _modelStatus.value = ModelStatus.MISSING
                _error.value = throwable.message ?: "Importazione del modello non riuscita."
            }
        }
    }

    fun initializeModel() {
        viewModelScope.launch {
            _error.value = null
            runCatching { initializeModelInternal() }
                .onFailure { throwable ->
                    _modelStatus.value = ModelStatus.ERROR
                    _error.value = throwable.message ?: "Inizializzazione del modello non riuscita."
                }
        }
    }

    fun send(text: String) {
        val prompt = text.trim()
        if (prompt.isEmpty() || _isGenerating.value || _modelStatus.value != ModelStatus.READY) return
        val updated = _messages.value + ChatMessage(System.currentTimeMillis(), ChatMessage.Author.USER, prompt)
        _messages.value = updated
        store.save(updated)
        viewModelScope.launch {
            _isGenerating.value = true
            _error.value = null
            runCatching {
                var answer = ""
                engine.sendMessage(prompt).collect { answer = it }
                require(answer.isNotBlank()) { "Il modello non ha prodotto una risposta." }
                val withAnswer = _messages.value + ChatMessage(
                    System.currentTimeMillis(), ChatMessage.Author.JARVIS, answer
                )
                _messages.value = withAnswer
                store.save(withAnswer)
            }.onFailure { throwable ->
                _error.value = throwable.message ?: "Errore durante la generazione della risposta."
            }
            _isGenerating.value = false
        }
    }

    private suspend fun initializeModelInternal() {
        _modelStatus.value = ModelStatus.LOADING
        engine.initialize(_messages.value)
        _modelStatus.value = ModelStatus.READY
    }

    override fun onCleared() {
        engine.close()
        super.onCleared()
    }
}

private enum class ModelStatus { MISSING, IMPORTING, READY_TO_LOAD, LOADING, READY, ERROR }

@Suppress("UNCHECKED_CAST")
private class JarvisViewModelFactory(private val context: android.content.Context) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T = JarvisViewModel(context.applicationContext) as T
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun JarvisApp() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val viewModel: JarvisViewModel = viewModel(factory = JarvisViewModelFactory(context))
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val modelStatus by viewModel.modelStatus.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val generating by viewModel.isGenerating.collectAsStateWithLifecycle()
    var draft by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importModel(uri)
    }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    MaterialTheme {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text("JARVIS", fontWeight = FontWeight.Bold)
                            Text("AI locale · CPU", style = MaterialTheme.typography.labelSmall)
                        }
                    },
                    actions = {
                        OutlinedButton(
                            onClick = { picker.launch(arrayOf("*/*")) },
                            modifier = Modifier.padding(end = 8.dp)
                        ) { Text("Modello") }
                    }
                )
            }
        ) { padding ->
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).imePadding()
            ) {
                ModelBanner(modelStatus = modelStatus, error = error, onRetry = viewModel::initializeModel)
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 12.dp)
                ) {
                    if (messages.isEmpty()) {
                        item {
                            Text(
                                "Importa un modello .litertlm dal telefono, poi scrivi il primo messaggio.",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                    items(messages, key = { it.id }) { message -> MessageBubble(message) }
                    if (generating) {
                        item {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                                Text("Jarvis sta elaborando…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        modifier = Modifier.weight(1f),
                        enabled = modelStatus == ModelStatus.READY && !generating,
                        placeholder = { Text("Scrivi a Jarvis…") },
                        maxLines = 4,
                        shape = RoundedCornerShape(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { viewModel.send(draft); draft = "" },
                        enabled = draft.isNotBlank() && modelStatus == ModelStatus.READY && !generating,
                        modifier = Modifier.height(56.dp),
                        shape = RoundedCornerShape(18.dp)
                    ) { Text("Invia") }
                }
            }
        }
    }
}

@Composable
private fun ModelBanner(modelStatus: ModelStatus, error: String?, onRetry: () -> Unit) {
    val (label, color) = when (modelStatus) {
        ModelStatus.MISSING -> "Nessun modello: tocca Modello per importare .litertlm" to MaterialTheme.colorScheme.error
        ModelStatus.IMPORTING -> "Copio il modello nella memoria privata…" to MaterialTheme.colorScheme.primary
        ModelStatus.READY_TO_LOAD, ModelStatus.LOADING -> "Caricamento del modello in background…" to MaterialTheme.colorScheme.primary
        ModelStatus.READY -> "Modello locale pronto · backend CPU" to Color(0xFF16803A)
        ModelStatus.ERROR -> "Modello non disponibile" to MaterialTheme.colorScheme.error
    }
    Column(modifier = Modifier.fillMaxWidth().background(color.copy(alpha = 0.10f)).padding(12.dp)) {
        Text(label, color = color, style = MaterialTheme.typography.bodyMedium)
        if (error != null) {
            Spacer(Modifier.height(4.dp))
            Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            if (modelStatus == ModelStatus.ERROR) {
                Text("Puoi toccare Modello per selezionare nuovamente il file.", style = MaterialTheme.typography.bodySmall)
                Button(onClick = onRetry, modifier = Modifier.padding(top = 4.dp)) { Text("Riprova") }
            }
        }
    }
}

@Composable
private fun MessageBubble(message: ChatMessage) {
    val isUser = message.author == ChatMessage.Author.USER
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            color = if (isUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth(if (isUser) 0.88f else 0.94f)
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Text(
                    if (isUser) "TU" else "JARVIS",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(3.dp))
                Text(message.text, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}
