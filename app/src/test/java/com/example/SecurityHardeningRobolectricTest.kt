package com.example

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.gateway.data.local.AloGatewayDatabase
import com.example.gateway.data.local.OtpRecordEntity
import com.example.gateway.calling.data.BoundProjectEntity
import com.example.gateway.security.GatewayPreferencesStore
import com.example.gateway.server.ControlCenterHttpHandler
import com.example.gateway.server.LocalHttpGatewayServer
import com.example.gateway.alore.AloReEngine
import com.example.gateway.alore.FreeAiGatewayClient
import com.example.gateway.sms.SmsDispatcher
import com.example.gateway.telemetry.DeviceTelemetryCollector
import com.example.gateway.data.local.SmsJobEntity
import com.example.gateway.data.local.SmsJobStatus
import com.example.gateway.data.local.SmsSegmentEntity
import com.example.gateway.data.remote.AloNetworkClient
import com.example.gateway.security.KeystoreCryptoManager
import com.example.gateway.sms.SmsSegmentAggregate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import okhttp3.Request
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.ServerSocket
import java.net.Socket
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SecurityHardeningRobolectricTest {
    private lateinit var db: AloGatewayDatabase

    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Application>(),
            AloGatewayDatabase::class.java).build()
    }
    @After fun tearDown() { db.close() }

    private fun job(id: String, scope: String = "org:project") = SmsJobEntity(
        id = id, remoteJobId = null, idempotencyKey = "same-request", idempotencyScope = scope,
        payloadFingerprint = "same-payload", recipient = "+8801711000001", body = "Hello",
        simSubscriptionId = null, simSlotIndex = null, segmentCount = 2, isUnicode = false)

    @Test fun `Keystore failure never returns plaintext and old RAW credentials cannot be used`() {
        val failed = KeystoreCryptoManager { throw IllegalStateException("Keystore unavailable") }
        try {
            failed.encrypt("super-secret")
            fail("Encryption must fail closed")
        } catch (ex: IllegalStateException) {
            assertTrue(ex.message!!.contains("Secure credential storage unavailable"))
        }
        assertEquals("", failed.decrypt("RAW:super-secret"))
        val prefs = GatewayPreferencesStore(ApplicationProvider.getApplicationContext(), failed)
        val before = runBlocking { prefs.getDecryptedPublicApiKey() }
        try {
            runBlocking { prefs.savePublicApiKey("should-not-persist") }
            fail("Storage must reject plaintext")
        } catch (_: IllegalStateException) { }
        assertEquals(before, runBlocking { prefs.getDecryptedPublicApiKey() })
        val testingKey = SecretKeySpec(ByteArray(32) { 7 }, "AES")
        val working = KeystoreCryptoManager { testingKey }
        val encrypted = working.encrypt("super-secret")
        assertFalse(encrypted.contains("super-secret"))
        assertEquals("super-secret", working.decrypt(encrypted))
    }

    @Test fun `external request retains its destination after CRM URL changes and redirects are disabled`() {
        val client = AloNetworkClient()
        val externalClient = client.newExternalClient()
        client.apiFor("https://crm.example.test/api/")
        try {
            client.apiFor("http://unsafe.example.test/")
            fail("CRM must require TLS")
        } catch (_: IllegalArgumentException) { }
        assertFalse(externalClient.followRedirects)
        ServerSocket(0).use { server ->
            val responder = Thread {
                server.accept().use { socket ->
                    val input = socket.getInputStream().bufferedReader()
                    val request = input.readLine()
                    while (!input.readLine().isNullOrEmpty()) { }
                    assertTrue(request?.startsWith("GET /original ") == true)
                    socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok".toByteArray())
                }
            }
            responder.start()
            externalClient.newCall(Request.Builder().url("http://127.0.0.1:${server.localPort}/original").build())
                .execute().use { assertEquals("ok", it.body!!.string()) }
            responder.join(3000)
        }
    }

    @Test fun `Room migrates a populated version 7 database to version 8 without losing jobs`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val name = "security-migration-v7-${System.nanoTime()}"
        val path = context.getDatabasePath(name)
        try {
            val old = Room.databaseBuilder(context, AloGatewayDatabase::class.java, name).build()
            try {
                assertTrue(old.smsJobDao().insertIfAbsent(job("migration-seed", "migration-scope")) != -1L)
            } finally {
                old.close()
            }
            // Simulate a real v7 file: the v8 schema adds only the sms_segments table.
            SQLiteDatabase.openDatabase(path.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { raw ->
                raw.execSQL("DROP TABLE sms_segments")
                raw.version = 7
            }
            val upgraded = Room.databaseBuilder(context, AloGatewayDatabase::class.java, name)
                .addMigrations(AloGatewayDatabase.MIGRATION_7_8).build()
            try {
                assertEquals("migration-seed", upgraded.smsJobDao().getById("migration-seed")?.id)
                upgraded.smsSegmentDao().insert(listOf(SmsSegmentEntity("migration-seed", 0, 1, null, 42L)))
                assertEquals(1, upgraded.smsSegmentDao().getForJob("migration-seed").size)
            } finally {
                upgraded.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test fun `Room upgrades populated version 6 jobs and OTP records through both migrations`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val name = "security-migration-v6-${System.nanoTime()}"
        val path = context.getDatabasePath(name)
        try {
            val current = Room.databaseBuilder(context, AloGatewayDatabase::class.java, name).build()
            try {
                assertTrue(current.smsJobDao().insertIfAbsent(job("legacy-job", "original-scope")) != -1L)
                current.otpRecordDao().upsert(OtpRecordEntity("legacy-otp", "COMPANY_A", "old-project", "old-org",
                    "+8801711000001", "", "hash", "SIM", expiresAt = Long.MAX_VALUE))
            } finally {
                current.close()
            }
            SQLiteDatabase.openDatabase(path.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { raw ->
                fun recreateWithout(table: String, removed: Set<String>) {
                    val columns = mutableListOf<String>()
                    val definitions = mutableListOf<String>()
                    raw.rawQuery("PRAGMA table_info(`$table`)", null).use { cursor ->
                        while (cursor.moveToNext()) {
                            val nameColumn = cursor.getString(1)
                            if (nameColumn in removed) continue
                            columns += "`$nameColumn`"
                            val type = cursor.getString(2)
                            val required = if (cursor.getInt(3) == 1) " NOT NULL" else ""
                            val default = if (cursor.isNull(4)) "" else " DEFAULT ${cursor.getString(4)}"
                            definitions += "`$nameColumn` $type$required$default"
                        }
                    }
                    val oldTable = "${table}_v6"
                    raw.execSQL("CREATE TABLE `$oldTable` (${definitions.joinToString()}, PRIMARY KEY(`id`))")
                    val fields = columns.joinToString()
                    raw.execSQL("INSERT INTO `$oldTable` ($fields) SELECT $fields FROM `$table`")
                    raw.execSQL("DROP TABLE `$table`")
                    raw.execSQL("ALTER TABLE `$oldTable` RENAME TO `$table`")
                }
                raw.beginTransaction()
                try {
                    recreateWithout("sms_jobs", setOf("idempotencyScope", "payloadFingerprint"))
                    raw.execSQL("CREATE UNIQUE INDEX index_sms_jobs_idempotencyKey ON sms_jobs(idempotencyKey)")
                    raw.execSQL("CREATE INDEX index_sms_jobs_status ON sms_jobs(status)")
                    raw.execSQL("CREATE INDEX index_sms_jobs_acceptedAt ON sms_jobs(acceptedAt)")
                    recreateWithout("otp_records", setOf("projectId", "organizationId"))
                    raw.execSQL("CREATE INDEX index_otp_records_recipientPhone ON otp_records(recipientPhone)")
                    raw.execSQL("CREATE INDEX index_otp_records_recipientEmail ON otp_records(recipientEmail)")
                    raw.execSQL("CREATE INDEX index_otp_records_createdAt ON otp_records(createdAt)")
                    raw.execSQL("DROP TABLE sms_segments")
                    raw.version = 6
                    raw.setTransactionSuccessful()
                } finally {
                    raw.endTransaction()
                }
            }
            val upgraded = Room.databaseBuilder(context, AloGatewayDatabase::class.java, name)
                .addMigrations(AloGatewayDatabase.MIGRATION_6_7, AloGatewayDatabase.MIGRATION_7_8).build()
            try {
                val oldJob = upgraded.smsJobDao().getById("legacy-job")!!
                assertEquals("LEGACY:legacy-job", oldJob.idempotencyScope)
                assertTrue(upgraded.smsJobDao().insertIfAbsent(job("new-project-job", "org:new-project")) != -1L)
                val oldOtp = upgraded.otpRecordDao().findScopedActive("+8801711000001", "COMPANY_A", "", "")
                assertEquals("legacy-otp", oldOtp?.id)
                assertNull(upgraded.otpRecordDao().findScopedActive("+8801711000001", "COMPANY_A", "old-project", "old-org"))
                upgraded.smsSegmentDao().insert(listOf(SmsSegmentEntity("legacy-job", 0, 1, null, 44L)))
                assertEquals(1, upgraded.smsSegmentDao().getForJob("legacy-job").size)
            } finally {
                upgraded.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test fun `concurrent idempotency insert and dispatch claim are atomic and scoped`() = runTest {
        val dao = db.smsJobDao()
        val inserted = (1..12).map { i -> async(Dispatchers.IO) { dao.insertIfAbsent(job("job-$i")) } }.awaitAll()
        assertEquals(1, inserted.count { it != -1L })
        assertNotNull(dao.getByScopedIdempotencyKey("org:project", "same-request"))
        assertTrue(dao.insertIfAbsent(job("other-project", "org:other")) != -1L)
        val claimedId = dao.getByScopedIdempotencyKey("org:project", "same-request")!!.id
        val now = System.currentTimeMillis()
        val claims = (1..12).map { async(Dispatchers.IO) { dao.claimForDispatch(claimedId, now) } }.awaitAll()
        assertEquals(1, claims.sum())
        assertEquals(SmsJobStatus.IN_FLIGHT.name, dao.getById(claimedId)?.status)
        assertEquals(1, dao.markInterruptedSubmissionsUnknown())
        assertEquals(SmsJobStatus.UNKNOWN.name, dao.getById(claimedId)?.status)
    }

    @Test fun `carrier failures and uncertain submissions can never be retried in place`() = runTest {
        val dao = db.smsJobDao()
        val now = System.currentTimeMillis()
        dao.insertIfAbsent(job("radio-failed", "scope:radio-failed").copy(status = SmsJobStatus.FAILED.name,
            submittedAt = now - 1000, nextRetryAt = now - 100, maxRetries = 5))
        dao.insertIfAbsent(job("unknown", "scope:unknown").copy(status = SmsJobStatus.UNKNOWN.name,
            submittedAt = now - 1000, maxRetries = 5))
        assertTrue(dao.getRetryableFailedJobs(now).isEmpty())
        assertTrue(dao.getManualRetryablePreSubmissionFailures().isEmpty())
        assertEquals(0, dao.claimForDispatch("radio-failed", now))
        assertEquals(0, dao.requeueJobForManualRetry("radio-failed", 6))
        assertEquals(0, dao.requeueJobForManualRetry("unknown", 6))
        assertNull(dao.nextDeferredAt())
        dao.insertIfAbsent(job("pre-radio", "scope:pre-radio").copy(status = SmsJobStatus.FAILED.name, maxRetries = 5))
        assertEquals(1, dao.requeueJobForManualRetry("pre-radio", 6))
        assertEquals(SmsJobStatus.QUEUED.name, dao.getById("pre-radio")?.status)
    }

    @Test fun `stale UI dispatch cannot change an uncertain outcome or create a pending log`() = runTest {
        val now = System.currentTimeMillis()
        val uncertain = job("ambiguous", "scope:ambiguous").copy(
            status = SmsJobStatus.UNKNOWN.name, submittedAt = now, retryCount = 3)
        db.smsJobDao().insertIfAbsent(uncertain)
        val context = ApplicationProvider.getApplicationContext<Application>()
        val dispatcher = SmsDispatcher(context, db.smsJobDao(), db.simConfigDao(), db.auditLogDao(),
            GatewayPreferencesStore(context, KeystoreCryptoManager { SecretKeySpec(ByteArray(32) { 9 }, "AES") }),
            db.smsLogDao(), db.smsSegmentDao())
        assertEquals(SmsJobStatus.UNKNOWN, dispatcher.dispatchJob(uncertain.copy(status = SmsJobStatus.QUEUED.name)))
        assertEquals(SmsJobStatus.UNKNOWN.name, db.smsJobDao().getById(uncertain.id)?.status)
        assertNull(db.smsLogDao().getById(uncertain.id))
    }

    @Test fun `deferred jobs cannot be claimed early and become due at retry time`() = runTest {
        val dao = db.smsJobDao()
        val now = System.currentTimeMillis()
        val item = job("deferred").copy(status = SmsJobStatus.RATE_LIMITED.name, nextRetryAt = now + 20_000)
        dao.insertIfAbsent(item)
        assertEquals(now + 20_000, dao.nextDeferredAt())
        assertTrue(dao.getPendingDispatchJobs(now).isEmpty())
        assertEquals(0, dao.claimForDispatch(item.id, now))
        assertEquals(1, dao.getPendingDispatchJobs(now + 20_000).size)
        assertEquals(1, dao.claimForDispatch(item.id, now + 20_000))
    }

    @Test fun `OTP records for identical recipients remain separate by company project and organization`() = runTest {
        val dao = db.otpRecordDao()
        val recipient = "+8801711000001"
        dao.upsert(OtpRecordEntity(id = "a", companyCode = "A", projectId = "p1", organizationId = "org1",
            recipientPhone = recipient, recipientEmail = "", codeHash = "a", channelUsed = "SIM", expiresAt = Long.MAX_VALUE))
        dao.upsert(OtpRecordEntity(id = "b", companyCode = "B", projectId = "p2", organizationId = "org2",
            recipientPhone = recipient, recipientEmail = "", codeHash = "b", channelUsed = "SIM", expiresAt = Long.MAX_VALUE))
        assertEquals("a", dao.findScopedActive(recipient, "A", "p1", "org1")?.id)
        assertEquals("b", dao.findScopedActive(recipient, "B", "p2", "org2")?.id)
        assertNull(dao.findScopedActive(recipient, "A", "p2", "org2"))
        assertEquals(1, dao.updateVerificationIfActive("a", 0, "VERIFIED", 1, System.currentTimeMillis()))
        assertEquals(0, dao.updateVerificationIfActive("a", 0, "VERIFIED", 1, System.currentTimeMillis()))
    }

    @Test fun `multipart outcomes require every part and ignore duplicate callbacks`() = runTest {
        val dao = db.smsJobDao()
        val segments = db.smsSegmentDao()
        val now = System.currentTimeMillis()
        dao.insertIfAbsent(job("multi"))
        dao.claimForDispatch("multi", now)
        segments.insert((0..1).map { SmsSegmentEntity("multi", it, 2, 1, now) })
        assertEquals(SmsJobStatus.SUBMITTED.name, SmsSegmentAggregate.status(segments.getForJob("multi")).name)
        segments.recordResult("multi", 0, false, true, null, now)
        assertNotEquals(SmsJobStatus.SENT.name, dao.getById("multi")?.status)
        assertNull(segments.recordResult("multi", 0, false, true, null, now))
        assertEquals(SmsJobStatus.FAILED.name, segments.recordResult("multi", 1, false, false, "radio off", now))
        assertEquals(SmsJobStatus.FAILED.name, dao.getById("multi")?.status)
        assertEquals(0, dao.claimForDispatch("multi", now + 1000))
    }
    @Test fun `all multipart callbacks required and missing delivery is not success`() = runTest {
        val now = System.currentTimeMillis()
        val first = SmsSegmentEntity("m", 0, 2, 1, now)
        val last = SmsSegmentEntity("m", 1, 2, 1, now)
        assertEquals(SmsJobStatus.SUBMITTED, SmsSegmentAggregate.status(listOf(first.copy(sentResult = "SENT"), last)))
        assertEquals(SmsJobStatus.FAILED, SmsSegmentAggregate.status(listOf(first.copy(sentResult = "FAILED"), last.copy(sentResult = "SENT"))))
        assertEquals(SmsJobStatus.FAILED, SmsSegmentAggregate.status(listOf(first.copy(sentResult = "SENT"), last.copy(sentResult = "FAILED"))))
        assertEquals(SmsJobStatus.SENT, SmsSegmentAggregate.status(listOf(first.copy(sentResult = "SENT"), last.copy(sentResult = "SENT"))))
        assertEquals(SmsJobStatus.SENT, SmsSegmentAggregate.status(listOf(first.copy(deliveryResult = "DELIVERED"), last.copy(sentResult = "SENT"))))
        assertEquals(SmsJobStatus.UNKNOWN, SmsSegmentAggregate.status(listOf(first.copy(deliveryResult = "DELIVERED"), last.copy(deliveryResult = "UNKNOWN"))))
        assertEquals(SmsJobStatus.DELIVERED, SmsSegmentAggregate.status(listOf(first.copy(deliveryResult = "DELIVERED"), last.copy(deliveryResult = "DELIVERED"))))
    }

    @Test fun `project credentials cannot read other projects messages or use another company`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val crypto = KeystoreCryptoManager { SecretKeySpec(ByteArray(32) { 4 }, "AES") }
        val prefs = GatewayPreferencesStore(context, crypto)
        val network = AloNetworkClient()
        val dispatcher = SmsDispatcher(context, db.smsJobDao(), db.simConfigDao(), db.auditLogDao(),
            prefs, db.smsLogDao(), db.smsSegmentDao())
        val otp = com.example.gateway.otp.ZeroCostOtpRouter(db, crypto, dispatcher, network.newExternalClient())
        val control = ControlCenterHttpHandler(db, prefs, crypto,
            AloReEngine(network.newExternalClient()), FreeAiGatewayClient(network.newExternalClient()))
        val server = LocalHttpGatewayServer(db, prefs, crypto,
            DeviceTelemetryCollector(context, db.simConfigDao()), dispatcher, otp, control)
        db.boundProjectDao().upsert(BoundProjectEntity("a", "Project A", "COMPANY_A", "https://a.test",
            encryptedApiKey = crypto.encrypt("project-a-key"), keyPrefix = "project"))
        db.boundProjectDao().upsert(BoundProjectEntity("b", "Project B", "COMPANY_B", "https://b.test",
            encryptedApiKey = crypto.encrypt("project-b-key"), keyPrefix = "project"))
        db.smsJobDao().insertIfAbsent(job("private-b").copy(direction = "PRJ:b"))
        val port = ServerSocket(0).use { it.localPort }
        server.start(port)
        try {
            repeat(50) { if (server.runningPort != null) return@repeat; Thread.sleep(20) }
            assertEquals(port, server.runningPort)
            fun request(method: String, path: String, body: String = "", key: String = "project-a-key"): String {
                Socket("127.0.0.1", port).use { socket ->
                    socket.soTimeout = 3000
                    socket.getOutputStream().write(("$method $path HTTP/1.1\r\nHost: localhost\r\n" +
                        "x-api-key: $key\r\nContent-Length: ${body.toByteArray().size}\r\n\r\n$body").toByteArray())
                    return socket.getInputStream().bufferedReader().readText()
                }
            }
            assertFalse(request("GET", "/v1/messages").contains("private-b"))
            assertTrue(request("GET", "/v1/messages/private-b").startsWith("HTTP/1.1 404"))
            assertTrue(request("GET", "/v1/sims").startsWith("HTTP/1.1 403"))
            val wrongCompany = """{"companyCode":"COMPANY_B","phone":"+8801711000001"}"""
            assertTrue(request("POST", "/v1/otp/send", wrongCompany).startsWith("HTTP/1.1 403"))
            val body = """{"to":"+8801711000001","content":"Hi","requestId":"same-id"}"""
            assertTrue(request("POST", "/v1/messages/send", body).startsWith("HTTP/1.1 202"))
            assertTrue(request("POST", "/v1/messages/send", body).contains("deduplicated"))
            val mismatch = body.replace("\"Hi\"", "\"Different\"")
            assertTrue(request("POST", "/v1/messages/send", mismatch).startsWith("HTTP/1.1 409"))
            assertTrue(request("POST", "/v1/messages/send", body, "project-b-key").startsWith("HTTP/1.1 202"))
            assertEquals(2, db.smsJobDao().observeRecentJobs().first().count { it.idempotencyKey == "same-id" })
            fun rawRequest(raw: String): String = Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 3000
                socket.getOutputStream().write(raw.toByteArray())
                socket.getInputStream().bufferedReader().readText()
            }
            val headers = (1..50).joinToString("") { "X-Test-$it: value\r\n" }
            assertTrue(rawRequest("GET /v1/messages HTTP/1.1\r\nx-api-key: project-a-key\r\n" +
                headers + "\r\n").startsWith("HTTP/1.1 431"))
            assertTrue(rawRequest("POST /v1/messages/send HTTP/1.1\r\nx-api-key: project-a-key\r\n" +
                "Content-Length: 70000\r\n\r\n").startsWith("HTTP/1.1 413"))
        } finally {
            server.stop()
        }
    }

    @Test fun `repeated bad local api keys engage authentication lockout`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val crypto = KeystoreCryptoManager { SecretKeySpec(ByteArray(32) { 5 }, "AES") }
        val prefs = GatewayPreferencesStore(context, crypto)
        val network = AloNetworkClient()
        val dispatcher = SmsDispatcher(context, db.smsJobDao(), db.simConfigDao(), db.auditLogDao(),
            prefs, db.smsLogDao(), db.smsSegmentDao())
        val otp = com.example.gateway.otp.ZeroCostOtpRouter(db, crypto, dispatcher, network.newExternalClient())
        val control = ControlCenterHttpHandler(db, prefs, crypto,
            AloReEngine(network.newExternalClient()), FreeAiGatewayClient(network.newExternalClient()))
        val server = LocalHttpGatewayServer(db, prefs, crypto,
            DeviceTelemetryCollector(context, db.simConfigDao()), dispatcher, otp, control)
        val port = ServerSocket(0).use { it.localPort }
        server.start(port)
        try {
            repeat(50) { if (server.runningPort != null) return@repeat; Thread.sleep(20) }
            assertEquals(port, server.runningPort)
            fun badRequest(): String = Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 3000
                socket.getOutputStream().write(
                    ("GET /v1/health HTTP/1.1\r\nHost: localhost\r\n" +
                        "x-api-key: wrong-key-12345\r\nContent-Length: 0\r\n\r\n").toByteArray()
                )
                socket.getInputStream().bufferedReader().readText()
            }
            // 10 failures are tolerated, the 11th engages the lockout (still 401),
            // and the next attempt is rejected with 429 before any auth work.
            repeat(11) { attempt ->
                assertTrue("attempt ${attempt + 1}", badRequest().startsWith("HTTP/1.1 401"))
            }
            assertTrue(badRequest().startsWith("HTTP/1.1 429"))
        } finally {
            server.stop()
        }
    }

}
