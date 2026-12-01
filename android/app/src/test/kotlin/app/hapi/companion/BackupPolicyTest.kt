package app.hapi.companion

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** R05: the personal build opts out of backup and device transfer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackupPolicyTest {

    @Test fun applicationDoesNotAllowBackup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(0, context.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
    }

    @Test fun extractionRulesExcludeEveryDomainForBothTransports() {
        val file = File("src/main/res/xml/data_extraction_rules.xml")
        assertTrue(file.isFile, "expected ${file.absolutePath}")
        val text = file.readText()
        for (domain in listOf("root", "file", "database", "sharedpref", "external")) {
            assertTrue(
                text.contains("<exclude domain=\"$domain\" path=\".\" />"),
                "cloud/device-transfer must exclude domain=$domain",
            )
        }
        assertTrue(text.contains("<cloud-backup>"))
        assertTrue(text.contains("<device-transfer>"))
    }

    @Test fun legacyFullBackupRulesExcludeEveryDomain() {
        val file = File("src/main/res/xml/backup_rules.xml")
        assertTrue(file.isFile, "expected ${file.absolutePath}")
        val text = file.readText()
        for (domain in listOf("root", "file", "database", "sharedpref", "external")) {
            assertTrue(text.contains("<exclude domain=\"$domain\" path=\".\" />"), "missing domain=$domain")
        }
    }
}
