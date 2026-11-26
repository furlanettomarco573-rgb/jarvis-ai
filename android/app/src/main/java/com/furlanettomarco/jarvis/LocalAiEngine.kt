package com.furlanettomarco.jarvis

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.withContext
import java.io.File

class LocalAiEngine(private val context: Context) : AutoCloseable {
    companion object {
        private const val MODEL_FILE_NAME = "jarvis-model.litertlm"
        private const val MIN_MODEL_BYTES = 10L * 1024L * 1024L
    }

    private var engine: Engine? = null
    private var conversation: Conversation? = null

    val modelFile: File
        get() = File(context.filesDir, MODEL_FILE_NAME)

    fun hasUsableModel(): Boolean = modelFile.isFile && modelFile.length() >= MIN_MODEL_BYTES

    suspend fun importModel(source: File): File = withContext(Dispatchers.IO) {
        require(source.extension.equals("litertlm", ignoreCase = true)) {
            "Seleziona un file con estensione .litertlm."
        }
        require(source.isFile && source.length() >= MIN_MODEL_BYTES) {
            "Il file selezionato non sembra essere un modello LiteRT-LM valido."
        }
        val temporary = File(context.filesDir, "$MODEL_FILE_NAME.tmp")
        source.inputStream().use { input -> temporary.outputStream().use { output -> input.copyTo(output) } }
        require(temporary.length() == source.length()) { "Copia del modello incompleta." }
        if (!temporary.renameTo(modelFile)) {
            modelFile.delete()
            check(temporary.renameTo(modelFile)) { "Impossibile salvare il modello nella memoria privata." }
        }
        modelFile
    }

    suspend fun importModelFromUri(uri: android.net.Uri): File = withContext(Dispatchers.IO) {
        val temporary = File(context.filesDir, "$MODEL_FILE_NAME.tmp")
        context.contentResolver.openInputStream(uri)?.use { input ->
            temporary.outputStream().use { output -> input.copyTo(output) }
        } ?: error("Impossibile leggere il file selezionato.")
        require(temporary.length() >= MIN_MODEL_BYTES) {
            temporary.delete()
            "Il file selezionato non sembra essere un modello LiteRT-LM valido."
        }
        if (!temporary.renameTo(modelFile)) {
            modelFile.delete()
            check(temporary.renameTo(modelFile)) { "Impossibile salvare il modello nella memoria privata." }
        }
        modelFile
    }

    suspend fun initialize(history: List<ChatMessage> = emptyList()) = withContext(Dispatchers.Default) {
        check(hasUsableModel()) { "Importa prima un modello .litertlm." }
        closeRuntimeOnly()
        val config = EngineConfig(
            modelPath = modelFile.absolutePath,
            backend = Backend.CPU(),
            cacheDir = context.cacheDir.absolutePath
        )
        val newEngine = Engine(config)
        newEngine.initialize()
        engine = newEngine
        conversation = newEngine.createConversation(
            ConversationConfig(
                systemInstruction = Contents.of(
                    "Sei Jarvis, un assistente personale locale. Rispondi in italiano in modo utile e conciso. " +
                        "Considera il contesto della conversazione e non dichiarare di avere accesso a Internet."
                ),
                initialMessages = history.takeLast(20).map { message ->
                    when (message.author) {
                        ChatMessage.Author.USER -> com.google.ai.edge.litertlm.Message.user(message.text)
                        ChatMessage.Author.JARVIS -> com.google.ai.edge.litertlm.Message.model(message.text)
                    }
                }
            )
        )
    }

    fun sendMessage(prompt: String): Flow<String> = flow {
        val activeConversation = conversation ?: error("Il modello non è ancora inizializzato.")
        val messages = activeConversation.sendMessageAsync(prompt).toList()
        emit(messages.joinToString(separator = "") { it.toString() }.trim())
    }

    override fun close() {
        closeRuntimeOnly()
    }

    private fun closeRuntimeOnly() {
        conversation?.close()
        conversation = null
        engine?.close()
        engine = null
    }
}
