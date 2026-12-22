package dev.pocketpve.core.monitor

import kotlinx.serialization.json.Json
import java.io.File

class FileMonitorStore(private val dir: File) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }
    private val lock = Any()

    fun loadConfig(): MonitorConfig = synchronized(lock) {
        read("config.json", MonitorConfig.serializer()) ?: MonitorConfig()
    }

    fun saveConfig(config: MonitorConfig) = synchronized(lock) {
        write("config.json", json.encodeToString(MonitorConfig.serializer(), config))
    }

    fun loadState(): MonitorState = synchronized(lock) {
        read("state.json", MonitorState.serializer()) ?: MonitorState()
    }

    fun saveState(state: MonitorState) = synchronized(lock) {
        write("state.json", json.encodeToString(MonitorState.serializer(), state))
    }

    private fun <T> read(name: String, serializer: kotlinx.serialization.KSerializer<T>): T? {
        val file = File(dir, name)
        if (!file.exists()) return null
        return try {
            json.decodeFromString(serializer, file.readText())
        } catch (_: Exception) {
            null
        }
    }

    private fun write(name: String, text: String) {
        dir.mkdirs()
        val file = File(dir, name)
        val tmp = File(dir, "$name.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) {
            file.writeText(text)
            tmp.delete()
        }
    }
}
