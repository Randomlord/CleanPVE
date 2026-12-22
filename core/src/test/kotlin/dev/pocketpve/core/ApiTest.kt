package dev.pocketpve.core

import dev.pocketpve.core.api.LoginResult
import dev.pocketpve.core.api.ProxmoxAuth
import dev.pocketpve.core.api.ProxmoxClient
import dev.pocketpve.core.api.ProxmoxException
import dev.pocketpve.core.api.apiMessage
import dev.pocketpve.core.api.parseLogin
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicReference

class ApiTest {
    @Test
    fun tokenRequestSetsAuthorizationAndSkipsCsrf() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"data":{"version":"9.0.10","release":"9.0","repoid":"abc123"}}"""))
        server.start()
        try {
            val auth = AtomicReference<ProxmoxAuth>(ProxmoxAuth.Token("root@pam!pocket", "secret-value"))
            val client = client(server, auth)
            val version = runBlocking { client.version() }
            val request = server.takeRequest()
            assertEquals("PVEAPIToken=root@pam!pocket=secret-value", request.getHeader("Authorization"))
            assertNull(request.getHeader("CSRFPreventionToken"))
            assertNull(request.getHeader("Cookie"))
            assertEquals("/api2/json/version", request.path)
            assertEquals("9.0.10", version.version)
            assertEquals("CleanPVE/1.0", request.getHeader("User-Agent"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun ticketPostSendsCookieAndCsrfButGetDoesNotSendCsrf() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"data":{"version":"9.0.0","release":"9.0","repoid":"z"}}"""))
        server.enqueue(MockResponse().setBody("""{"data":"UPID:pve3:0001:0002:qmstart:301:root@pam:"}"""))
        server.start()
        try {
            val auth = AtomicReference<ProxmoxAuth>(
                ProxmoxAuth.Ticket("TICKETVALUE", "CSRFVALUE", "root@pam"),
            )
            val client = client(server, auth)
            runBlocking { client.version() }
            val get = server.takeRequest()
            assertEquals("PVEAuthCookie=TICKETVALUE", get.getHeader("Cookie"))
            assertNull(get.getHeader("CSRFPreventionToken"))

            val upid = runBlocking { client.guestAction("pve3", "qemu", 301, "start") }
            val post = server.takeRequest()
            assertEquals("POST", post.method)
            assertEquals("/api2/json/nodes/pve3/qemu/301/status/start", post.path)
            assertEquals("PVEAuthCookie=TICKETVALUE", post.getHeader("Cookie"))
            assertEquals("CSRFVALUE", post.getHeader("CSRFPreventionToken"))
            assertEquals("UPID:pve3:0001:0002:qmstart:301:root@pam:", upid)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun loginChallengeRoundTripAndFailureMessage() {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setBody(
                """{"data":{"username":"root@pam","ticket":"PVE:root@pam:challenge","CSRFPreventionToken":"half","NeedTFA":1}}""",
            ),
        )
        server.enqueue(
            MockResponse().setBody(
                """{"data":{"username":"root@pam","ticket":"PVE:root@pam:full","CSRFPreventionToken":"csrf","clustername":"home"}}""",
            ),
        )
        server.enqueue(
            MockResponse().setResponseCode(401).setBody("""{"data":null,"message":"authentication failure\n"}"""),
        )
        server.start()
        try {
            val auth = AtomicReference<ProxmoxAuth>(ProxmoxAuth.None)
            val client = client(server, auth)
            val first = runBlocking { client.login("root@pam", "password") }
            assertTrue(first is LoginResult.NeedTfa)
            assertEquals("PVE:root@pam:challenge", (first as LoginResult.NeedTfa).challenge)
            val firstRequest = server.takeRequest()
            assertTrue(firstRequest.body.readUtf8().contains("username=root%40pam"))

            val second = runBlocking { client.login("root@pam", "123456", challenge = first.challenge) }
            assertTrue(second is LoginResult.Success)
            val success = second as LoginResult.Success
            assertEquals("home", success.clusterName)
            val secondBody = server.takeRequest().body.readUtf8()
            assertTrue(secondBody.contains("tfa-challenge="))
            assertTrue(secondBody.contains("password=123456"))
            assertTrue(!secondBody.contains("otp="))

            val failed = runBlocking { client.login("root@pam", "nope") }
            assertTrue(failed is LoginResult.Failed)
            assertTrue((failed as LoginResult.Failed).message.contains("authentication failure"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun errorBodyAndUnauthorized() {
        assertEquals(
            "Permission check failed vmid: no such VM",
            apiMessage(
                """{"message":"Permission check failed","errors":{"vmid":"no such VM"}}""",
                "fallback",
            ),
        )
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"data":null,"message":"authentication failure"}"""))
        server.start()
        try {
            val client = client(server, AtomicReference(ProxmoxAuth.Token("root@pam!pocket", "x")))
            val error = runCatching { runBlocking { client.version() } }.exceptionOrNull()
            assertTrue(error is ProxmoxException)
            assertEquals(401, (error as ProxmoxException).code)
            assertTrue(error.message!!.contains("authentication failure"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun clusterResourcesGuestActionSnapshotAndTask() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody(RESOURCES))
        server.enqueue(MockResponse().setBody(STATUS))
        server.enqueue(MockResponse().setBody("""{"data":"UPID:pve:1:2:vzdump:101:root@pam:"}"""))
        server.enqueue(
            MockResponse().setBody(
                """{"data":{"status":"stopped","exitstatus":"OK","type":"qmstart","id":"301","user":"root@pam"}}""",
            ),
        )
        server.enqueue(
            MockResponse().setBody(
                """{"data":[{"n":1,"t":"starting"},{"n":2,"t":"TASK ERROR: boom"}]}""",
            ),
        )
        server.start()
        try {
            val client = client(server, AtomicReference(ProxmoxAuth.Token("pocket@pam!mobile", "s")))
            val snapshot = runBlocking { client.clusterSnapshot() }
            assertEquals("home", snapshot.info.name)
            assertEquals(true, snapshot.info.quorate)
            assertEquals(listOf("pve", "pve2", "pve3"), snapshot.nodes.map { it.name })
            assertEquals(false, snapshot.nodes.first { it.name == "pve2" }.online)
            val bazzite = snapshot.guests.first { it.vmid == 301 }
            assertEquals("bazzite", bazzite.name)
            assertEquals("pve3", bazzite.node)
            assertEquals(listOf("gaming", "gpu"), bazzite.tags)
            assertEquals("emby", snapshot.guests.first { it.vmid == 101 }.name)
            assertTrue(snapshot.storage.any { it.name == "local-lvm" && it.node == "pve" })

            server.takeRequest()
            server.takeRequest()
            val upid = runBlocking { client.guestAction("pve", "lxc", 101, "shutdown") }
            val action = server.takeRequest()
            assertEquals("POST", action.method)
            assertEquals("/api2/json/nodes/pve/lxc/101/status/shutdown", action.path)
            assertEquals("UPID:pve:1:2:vzdump:101:root@pam:", upid)

            val state = runBlocking { client.taskStatus("pve3", "UPID:pve3:1:2:qmstart:301:root@pam:") }
            assertTrue(state.success)
            assertTrue(server.takeRequest().path!!.contains("/tasks/"))
            val log = runBlocking { client.taskLog("pve3", "UPID:pve3:1:2:qmstart:301:root@pam:") }
            assertTrue(log.contains("TASK ERROR: boom"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun clusterTasksOmitsLimitAndSlicesClientSide() {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setBody(
                """{"data":[
                  {"upid":"UPID:pve:1:1:vzdump:101:root@pam:","node":"pve","type":"vzdump","id":"101","status":"OK","starttime":30},
                  {"upid":"UPID:pve:1:2:qmstart:301:root@pam:","node":"pve3","type":"qmstart","id":"301","status":"OK","starttime":20},
                  {"upid":"UPID:pve:1:3:vzshutdown:104:root@pam:","node":"pve","type":"vzshutdown","id":"104","status":"OK","starttime":10}
                ]}""",
            ),
        )
        server.start()
        try {
            val client = client(server, AtomicReference(ProxmoxAuth.Token("pocket@pam!mobile", "s")))
            val tasks = runBlocking { client.clusterTasks(2) }
            val request = server.takeRequest()
            assertEquals("/api2/json/cluster/tasks", request.path)
            assertTrue(request.path?.contains("limit") != true)
            assertEquals(2, tasks.size)
            assertEquals("vzdump", tasks.first().type)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun backupGuestPostsSnapshotZstd() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"data":"UPID:pve:9:9:vzdump:101:root@pam:"}"""))
        server.start()
        try {
            val client = client(server, AtomicReference(ProxmoxAuth.Token("pocket@pam!mobile", "s")))
            val upid = runBlocking { client.backupGuest("pve", 101, "local") }
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/api2/json/nodes/pve/vzdump", request.path)
            val body = request.body.readUtf8()
            assertTrue(body.contains("vmid=101"))
            assertTrue(body.contains("storage=local"))
            assertTrue(body.contains("mode=snapshot"))
            assertTrue(body.contains("compress=zstd"))
            assertEquals("UPID:pve:9:9:vzdump:101:root@pam:", upid)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun parseLoginDirectly() {
        val need = parseLogin("""{"data":{"username":"root@pam","ticket":"chal","CSRFPreventionToken":"x","NeedTFA":1}}""")
        assertTrue(need is LoginResult.NeedTfa)
        val ok = parseLogin("""{"data":{"username":"root@pam","ticket":"t","CSRFPreventionToken":"c"}}""")
        assertTrue(ok is LoginResult.Success)
    }

    private fun client(server: MockWebServer, auth: AtomicReference<ProxmoxAuth>): ProxmoxClient {
        val base = server.url("/api2/json/").toString().toHttpUrl()
        return ProxmoxClient(OkHttpClient(), base, auth)
    }

    private companion object {
        val RESOURCES = """
            {"data":[
              {"type":"node","node":"pve","status":"online","cpu":0.12,"maxcpu":8,"mem":4000,"maxmem":16000,"disk":100,"maxdisk":1000,"uptime":1000},
              {"type":"node","node":"pve2","status":"offline","cpu":0,"maxcpu":8,"mem":0,"maxmem":16000,"uptime":0},
              {"type":"node","node":"pve3","status":"online","cpu":0.4,"maxcpu":16,"mem":8000,"maxmem":32000,"disk":10,"maxdisk":20,"uptime":50},
              {"type":"qemu","vmid":301,"name":"bazzite","node":"pve3","status":"stopped","cpu":0,"maxcpu":8,"mem":0,"maxmem":17179869184,"uptime":0,"tags":"gaming;gpu","template":0},
              {"type":"lxc","vmid":101,"name":"emby","node":"pve","status":"running","cpu":0.05,"maxcpu":2,"mem":1000,"maxmem":2000,"uptime":3600,"tags":"media"},
              {"type":"lxc","vmid":104,"name":"tailscale","node":"pve","status":"running","cpu":0.01,"maxcpu":1,"mem":200,"maxmem":512,"uptime":10},
              {"type":"lxc","vmid":105,"name":"arr","node":"pve2","status":"unknown","cpu":0,"maxcpu":4,"mem":0,"maxmem":4096,"uptime":0,"lock":"backup"},
              {"type":"storage","storage":"local-lvm","node":"pve","status":"available","plugintype":"lvmthin","disk":10,"maxdisk":100,"shared":0}
            ]}
        """.trimIndent()

        val STATUS = """
            {"data":[
              {"type":"cluster","name":"home","nodes":3,"quorate":1,"version":3},
              {"type":"node","name":"pve","online":1,"local":1,"ip":"192.168.4.41"},
              {"type":"node","name":"pve2","online":0,"ip":"192.168.4.40"},
              {"type":"node","name":"pve3","online":1,"ip":"192.168.4.42"}
            ]}
        """.trimIndent()
    }
}
