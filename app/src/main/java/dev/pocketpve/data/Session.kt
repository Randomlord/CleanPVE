package dev.pocketpve.data

import dev.pocketpve.core.api.LoginResult
import dev.pocketpve.core.api.ProxmoxAuth
import dev.pocketpve.core.api.ProxmoxClient
import dev.pocketpve.core.api.ProxmoxException
import dev.pocketpve.core.model.qualifiedUser
import dev.pocketpve.core.tls.findUnpinned
import dev.pocketpve.core.tls.pinnedClient
import dev.pocketpve.core.tls.subjectLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.cancellation.CancellationException

data class Session(
    val profile: ServerProfile,
    val client: ProxmoxClient,
    val primary: ProxmoxAuth,
    val console: ProxmoxAuth,
    val clusterName: String?,
) {
    fun socketAuth(): ProxmoxAuth = if (console is ProxmoxAuth.Ticket) console else primary
}

sealed interface ConnectOutcome {
    data class Connected(val clusterName: String?, val username: String) : ConnectOutcome
    data class NeedsPin(val fingerprint: String, val subject: String) : ConnectOutcome
    data class NeedsOtp(val challenge: String, val username: String) : ConnectOutcome
    data class Failed(val message: String) : ConnectOutcome
}

class SessionController(
    private val profiles: ProfileStore,
    private val secrets: SecretStore,
) {
    private val _state = MutableStateFlow<Session?>(null)
    val state: StateFlow<Session?> = _state.asStateFlow()

    fun current(): Session? = _state.value

    suspend fun signIn(
        profile: ServerProfile,
        secret: String,
        otp: String? = null,
        challenge: String? = null,
    ): ConnectOutcome = withContext(Dispatchers.IO) {
        try {
            when (val attempt = attempt(profile, secret, otp, challenge)) {
                is Attempt.Ready -> {
                    publish(profile, attempt.opened)
                    ConnectOutcome.Connected(attempt.opened.clusterName, attempt.opened.username)
                }
                is Attempt.Stop -> attempt.outcome
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            unpinnedOrFailed(error)
        }
    }

    suspend fun connectSaved(profileId: String): ConnectOutcome = withContext(Dispatchers.IO) {
        val profile = profiles.get(profileId) ?: return@withContext ConnectOutcome.Failed("That server was removed.")
        val secret = secrets.secret(profileId)
            ?: return@withContext ConnectOutcome.Failed("Saved credentials are missing. Sign in again.")
        if (profile.mode == "password" && secrets.ticketFresh(profileId)) {
            val ticket = secrets.ticket(profileId)
            if (ticket != null) {
                try {
                    val opened = openTicket(profile, ticket)
                    publish(profile, opened)
                    return@withContext ConnectOutcome.Connected(null, ticket.username)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: ProxmoxException) {
                    if (error.code != 401) return@withContext ConnectOutcome.Failed(explainFailure(error))
                } catch (error: Exception) {
                    return@withContext unpinnedOrFailed(error)
                }
            }
        }
        signInBody(profile, secret, null, null)
    }

    suspend fun borrowClient(profileId: String): ProxmoxClient? = withContext(Dispatchers.IO) {
        current()?.takeIf { it.profile.id == profileId }?.client?.let { return@withContext it }
        val profile = profiles.get(profileId) ?: return@withContext null
        val secret = secrets.secret(profileId) ?: return@withContext null
        try {
            if (profile.mode == "password" && secrets.ticketFresh(profileId)) {
                val ticket = secrets.ticket(profileId)
                if (ticket != null) {
                    try {
                        return@withContext openTicket(profile, ticket).client
                    } catch (error: ProxmoxException) {
                        if (error.code != 401) return@withContext null
                    }
                }
            }
            when (val attempt = attempt(profile, secret, null, null)) {
                is Attempt.Ready -> attempt.opened.client
                is Attempt.Stop -> null
            }
        } catch (_: CancellationException) {
            null
        } catch (_: Exception) {
            null
        }
    }

    suspend fun consoleLogin(password: String, otp: String?, challenge: String?): LoginResult =
        withContext(Dispatchers.IO) {
            val session = _state.value ?: return@withContext LoginResult.Failed("Not connected")
            val user = when (val primary = session.primary) {
                is ProxmoxAuth.Token -> primary.id.substringBefore('!')
                is ProxmoxAuth.Ticket -> primary.username
                ProxmoxAuth.None -> qualifiedUser(session.profile.username, session.profile.realm)
            }
            val auth = AtomicReference<ProxmoxAuth>(ProxmoxAuth.None)
            val client = ProxmoxClient(session.client.ssl, session.client.base, auth)
            val passwordField = if (challenge.isNullOrBlank()) password else otp?.ifBlank { password } ?: password
            when (val result = client.login(user, passwordField, null, challenge)) {
                is LoginResult.Success -> {
                    secrets.saveConsoleTicket(session.profile.id, result.ticket, result.csrf, result.username)
                    _state.value = session.copy(console = ProxmoxAuth.Ticket(result.ticket, result.csrf, result.username))
                    result
                }
                else -> result
            }
        }

    fun toggleFavorite(guestId: String) {
        val session = _state.value ?: return
        val favorites = session.profile.favorites.toMutableList()
        if (!favorites.remove(guestId)) favorites.add(guestId)
        replaceProfile(session.profile.copy(favorites = favorites))
    }

    fun setWidgetGuest(guestId: String?) {
        val session = _state.value ?: return
        replaceProfile(session.profile.copy(widgetGuestId = guestId))
    }

    fun updateSecurity(fingerprint: String?, caPem: String?) {
        val session = _state.value ?: return
        replaceProfile(session.profile.copy(fingerprint = fingerprint, caPem = caPem))
    }

    fun disconnect() {
        _state.value = null
    }

    fun forget(id: String) {
        profiles.delete(id)
        secrets.clear(id)
        if (_state.value?.profile?.id == id) _state.value = null
        if (profiles.lastId() == id) profiles.setLast(null)
    }

    private suspend fun signInBody(
        profile: ServerProfile,
        secret: String,
        otp: String?,
        challenge: String?,
    ): ConnectOutcome = try {
        when (val attempt = attempt(profile, secret, otp, challenge)) {
            is Attempt.Ready -> {
                publish(profile, attempt.opened)
                ConnectOutcome.Connected(attempt.opened.clusterName, attempt.opened.username)
            }
            is Attempt.Stop -> attempt.outcome
        }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        unpinnedOrFailed(error)
    }

    private fun replaceProfile(profile: ServerProfile) {
        profiles.upsert(profile)
        val session = _state.value ?: return
        if (session.profile.id == profile.id) _state.value = session.copy(profile = profile)
    }

    private fun publish(profile: ServerProfile, opened: Opened) {
        val console = secrets.consoleTicket(profile.id)
            ?.takeIf { secrets.ticketFresh(profile.id, "console") }
            ?: opened.primary
        _state.value = Session(profile, opened.client, opened.primary, console, opened.clusterName)
    }

    private suspend fun attempt(
        profile: ServerProfile,
        secret: String,
        otp: String?,
        challenge: String?,
    ): Attempt {
        val ssl = pinnedClient(profile.fingerprint, profile.caPem)
        val auth = AtomicReference<ProxmoxAuth>(ProxmoxAuth.None)
        val client = ProxmoxClient(ssl, endpointUrl(profile.host, profile.port), auth)
        if (profile.mode != "password") {
            auth.set(ProxmoxAuth.Token(profile.username.trim(), secret))
            client.version()
            return Attempt.Ready(
                Opened(client, auth.get(), null, profile.username.substringBefore('!')),
            )
        }
        val user = qualifiedUser(profile.username, profile.realm)
        val passwordField = if (!challenge.isNullOrBlank()) otp.orEmpty() else secret
        return when (val result = client.login(user, passwordField, if (challenge.isNullOrBlank()) otp else null, challenge)) {
            is LoginResult.NeedTfa -> Attempt.Stop(ConnectOutcome.NeedsOtp(result.challenge, result.username.ifBlank { user }))
            is LoginResult.Failed -> Attempt.Stop(ConnectOutcome.Failed(result.message))
            is LoginResult.Success -> {
                val ticket = ProxmoxAuth.Ticket(result.ticket, result.csrf, result.username)
                auth.set(ticket)
                secrets.saveTicket(profile.id, result.ticket, result.csrf, result.username)
                client.version()
                Attempt.Ready(Opened(client, ticket, result.clusterName, result.username))
            }
        }
    }

    private suspend fun openTicket(profile: ServerProfile, ticket: ProxmoxAuth.Ticket): Opened {
        val ssl = pinnedClient(profile.fingerprint, profile.caPem)
        val auth = AtomicReference<ProxmoxAuth>(ticket)
        val client = ProxmoxClient(ssl, endpointUrl(profile.host, profile.port), auth)
        client.version()
        return Opened(client, ticket, null, ticket.username)
    }

    private fun unpinnedOrFailed(error: Exception): ConnectOutcome {
        findUnpinned(error)?.let {
            return ConnectOutcome.NeedsPin(it.fingerprint, subjectLabel(it.subject))
        }
        return ConnectOutcome.Failed(explainFailure(error))
    }

    private data class Opened(
        val client: ProxmoxClient,
        val primary: ProxmoxAuth,
        val clusterName: String?,
        val username: String,
    )

    private sealed interface Attempt {
        data class Ready(val opened: Opened) : Attempt
        data class Stop(val outcome: ConnectOutcome) : Attempt
    }
}

fun endpointUrl(host: String, port: Int): HttpUrl {
    val literal = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
    return "https://$literal:$port/api2/json/".toHttpUrl()
}
