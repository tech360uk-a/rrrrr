package com.example

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.gateway.data.local.AloGatewayDatabase
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Validates the Room migration chain against the committed schema JSON files
 * in app/schemas (exported by KSP via room.schemaLocation; the androidTest
 * source set maps that directory to assets). Data-preservation behaviour is
 * covered by the Robolectric tests in SecurityHardeningRobolectricTest
 * (populated v6 -> v8 and v7 -> v8 upgrades through the real DAOs).
 *
 * Requires an emulator/device and the generated schemas:
 *   ./gradlew :app:connectedDebugAndroidTest \
 *     -Pandroid.testInstrumentationRunnerArguments.class=com.example.MigrationPathTest
 */
@RunWith(AndroidJUnit4::class)
class MigrationPathTest {

    @get:Rule
    val helper: MigrationTestHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AloGatewayDatabase::class.java,
    )

    @Test
    fun migrateV1ToV8_matchesCurrentSchema() {
        helper.createDatabase(TEST_DB, 1).close()
        helper.runMigrationsAndValidate(TEST_DB, 8, true).close()
    }

    @Test
    fun migrateV6ToV8_matchesCurrentSchema() {
        helper.createDatabase(TEST_DB, 6).close()
        helper.runMigrationsAndValidate(TEST_DB, 8, true).close()
    }

    private companion object {
        const val TEST_DB = "migration-path-test"
    }
}
