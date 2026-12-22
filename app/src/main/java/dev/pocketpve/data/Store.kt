package dev.pocketpve.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dev.pocketpve.core.api.ProxmoxAuth
import dev.pocketpve.core.model.Guest
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

@Serializable
data class ServerProfile(
    val id: String,
    val label: String,
    val host: String,
    val port: Int = 8006,
    val mode: String = "token",
    val username: String = "",
    val realm: String = "pam",
    val fingerprint: String? = null,
    val caPem: String? = null,
    val favorites: List<String> = emptyList(),
    val widgetGuestId: String? = null,
)

@Serializable
data class CachedGuest(
    val id: String,
    val name: String,
    val node: String,
    val kind: String,
    val vmid: Int,
    val status: String,
    val profileId: String,
)

fun Guest.cached(profileId: String) = CachedGuest(
    id = id,
    name = displayName,
    node = node,
    kind = kind.api,
    vmid = vmid,
    status = status,
    profileId = profileId,
)

class ProfileStore(private val file: File, private val prefs: SharedPreferences) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val lock = Any()

    fun list(): List<ServerProfile> = synchronized(lock) { read() }

    fun get(id: String): ServerProfile? = list().firstOrNull { it.id == id }

    fun upsert(profile: ServerProfile) = synchronized(lock) {
        write(read().filter { it.id != profile.id } + profile)
    }

    fun delete(id: String) = synchronized(lock) {
        write(read().filter { it.id != id })
    }

    fun lastId(): String? = prefs.getString("last", null)

    fun setLast(id: String?) {
        prefs.edit().putString("last", id).apply()
    }

    private fun read(): List<ServerProfile> {
        if (!file.exists()) return emptyList()
        return try {
            json.decodeFromString(ListSerializer(ServerProfile.serializer()), file.readText())
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun write(list: List<ServerProfile>) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(json.encodeToString(ListSerializer(ServerProfile.serializer()), list))
        if (!tmp.renameTo(file)) {
            file.writeText(tmp.readText())
            tmp.delete()
        }
    }
}

class SecretStore(context: Context) {
    private val lock = Any()
    private val prefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "pocket_secrets",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    fun secret(id: String): String? = get("secret:$id")

    fun saveSecret(id: String, value: String) = put("secret:$id", value)

    fun saveTicket(id: String, ticket: String, csrf: String, username: String) {
        put("ticket:$id", ticket)
        put("csrf:$id", csrf)
        put("tuser:$id", username)
        put("tat:$id", System.currentTimeMillis().toString())
    }

    fun ticket(id: String): ProxmoxAuth.Ticket? {
        val ticket = get("ticket:$id") ?: return null
        val csrf = get("csrf:$id") ?: return null
        val user = get("tuser:$id") ?: return null
        return ProxmoxAuth.Ticket(ticket, csrf, user)
    }

    fun ticketFresh(id: String, prefix: String = "", maxAgeMs: Long = 90 * 60 * 1000L): Boolean {
        val key = if (prefix.isEmpty()) "tat:$id" else "${prefix}tat:$id"
        val at = get(key)?.toLongOrNull() ?: return false
        return System.currentTimeMillis() - at < maxAgeMs
    }

    fun saveConsoleTicket(id: String, ticket: String, csrf: String, username: String) {
        put("consoleticket:$id", ticket)
        put("consolecsrf:$id", csrf)
        put("consoleuser:$id", username)
        put("consoletat:$id", System.currentTimeMillis().toString())
    }

    fun consoleTicket(id: String): ProxmoxAuth.Ticket? {
        val ticket = get("consoleticket:$id") ?: return null
        val csrf = get("consolecsrf:$id") ?: return null
        val user = get("consoleuser:$id") ?: return null
        return ProxmoxAuth.Ticket(ticket, csrf, user)
    }

    fun clear(id: String) {
        listOf(
            "secret:$id", "ticket:$id", "csrf:$id", "tuser:$id", "tat:$id",
            "consoleticket:$id", "consolecsrf:$id", "consoleuser:$id", "consoletat:$id",
        ).forEach { put(it, null) }
    }

    private fun get(key: String): String? = synchronized(lock) { prefs.getString(key, null) }

    private fun put(key: String, value: String?) = synchronized(lock) {
        prefs.edit().apply {
            if (value == null) remove(key) else putString(key, value)
        }.apply()
    }
}

class GuestCache(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()

    fun save(profileId: String, guests: List<Guest>) = synchronized(lock) {
        val others = read().filter { it.profileId != profileId }
        write(others + guests.map { it.cached(profileId) })
    }

    fun load(profileId: String): List<CachedGuest> = synchronized(lock) {
        read().filter { it.profileId == profileId }
    }

    private fun read(): List<CachedGuest> {
        if (!file.exists()) return emptyList()
        return try {
            json.decodeFromString(ListSerializer(CachedGuest.serializer()), file.readText())
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun write(list: List<CachedGuest>) {
        file.parentFile?.mkdirs()
        file.writeText(json.encodeToString(ListSerializer(CachedGuest.serializer()), list))
    }
}

class WidgetStore(context: Context) {
    private val prefs = context.getSharedPreferences("pocket_widgets", Context.MODE_PRIVATE)

    fun token(): String {
        val existing = prefs.getString("token", null)
        if (existing != null) return existing
        val created = UUID.randomUUID().toString()
        prefs.edit().putString("token", created).apply()
        return created
    }

    fun save(widgetId: Int, profileId: String, guestId: String) {
        prefs.edit()
            .putString("p:$widgetId", profileId)
            .putString("g:$widgetId", guestId)
            .apply()
    }

    fun profile(widgetId: Int): String? = prefs.getString("p:$widgetId", null)

    fun guest(widgetId: Int): String? = prefs.getString("g:$widgetId", null)

    fun remove(widgetId: Int) {
        prefs.edit().remove("p:$widgetId").remove("g:$widgetId").apply()
    }

    fun ids(): List<Int> = prefs.all.keys.mapNotNull { key ->
        key.removePrefix("g:").toIntOrNull()?.takeIf { key.startsWith("g:") }
    }

    fun setTile(profileId: String, guestId: String) {
        prefs.edit().putString("tileProfile", profileId).putString("tileGuest", guestId).apply()
    }

    fun tileProfile(): String? = prefs.getString("tileProfile", null)

    fun tileGuest(): String? = prefs.getString("tileGuest", null)
}
