package app.duet.mobile

import app.duet.mobile.core.Source
import app.duet.mobile.security.Secrets
import app.duet.mobile.security.SessionKey
import app.duet.mobile.security.SessionUpgrade
import app.duet.mobile.security.StorageFailure
import java.io.File
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SecretsTest {
    @get:Rule val folder = TemporaryFolder()
    private val dir get() = folder.root
    private val old get() = File(dir, "legacy-test")
    private val file get() = File(dir, "session-YANDEX.bin")
    private val yaKey = FakeKey()
    private val vkKey = FakeKey()
    private val ya get() = Secrets(dir, Source.YANDEX, yaKey)
    private val vk get() = Secrets(dir, Source.VK, vkKey)
    private val upgrade get() = SessionUpgrade(dir, old, ya, vk)
    private val one = listOf("pretend-private-material-for-unit-test")
    private val two = listOf("artificial-first-field", "вымышленное поле")

    private class FakeKey : SessionKey {
        var current: SecretKey? = null
        var failRead = false
        var failDelete = false
        override fun get(create: Boolean): SecretKey {
            if (failRead && !create) error("this text must not escape")
            if (current == null && create) current = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
            return checkNotNull(current)
        }
        override fun delete() {
            if (failDelete) error("key service unavailable")
            current = null
        }
    }

    @Test fun reloadIndependentSessionsAndSignOut() {
        assertNull(ya.read())
        assertNull(yaKey.current)
        ya.write(one)
        vk.write(two)
        assertEquals(one, ya.read())
        assertEquals(two, vk.read())
        dir.listFiles()!!.forEach { file ->
            val bytes = file.readText(Charsets.ISO_8859_1)
            assertFalse(bytes.contains(one.single()))
            assertFalse(bytes.contains(two.first()))
        }
        ya.clear()
        assertNull(ya.read())
        assertNull(yaKey.current)
        assertEquals(two, vk.read())
        ya.clear()
    }

    @Test fun repeatedSaveDoesNotReuseIv() {
        ya.write(one)
        val before = file.readBytes()
        ya.write(one)
        assertFalse(before.copyOfRange(1,13).contentEquals(file.readBytes().copyOfRange(1,13)))
        assertEquals(one, ya.read())
    }

    @Test fun corruptedOrLostRecordIsNotAnEmptySession() {
        ya.write(one)
        val original = file.readBytes()
        for (i in listOf(0, 1, original.lastIndex)) {
            file.writeBytes(original.clone().also { it[i] = (it[i].toInt() xor 1).toByte() })
            assertThrows(StorageFailure::class.java) { ya.read() }
        }
        file.writeBytes(byteArrayOf())
        assertThrows(StorageFailure::class.java) { ya.read() }
        file.writeBytes(original)
        yaKey.current = null
        assertThrows(StorageFailure::class.java) { ya.read() }
        assertNull(yaKey.current)
        assertArrayEquals(original, file.readBytes())
    }

    @Test fun precommitFailureDoesNotReplaceGoodRecordOrExposeMessage() {
        ya.write(one)
        yaKey.failRead = true
        val error = assertThrows(StorageFailure::class.java) { ya.write(listOf("replacement")) }
        assertFalse(error.message!!.contains("escape"))
        assertNull(error.cause)
        yaKey.failRead = false
        assertEquals(one, ya.read())
        assertFalse(File(dir, "session-YANDEX.bin.pending").exists())
    }

    @Test fun interruptedWriteDoesNotReplaceSession() {
        ya.write(one)
        val tmp = File(dir, "session-YANDEX.bin.pending")
        tmp.writeBytes(byteArrayOf(1,2))
        assertEquals(one, ya.read())
        assertFalse(tmp.exists())
    }

    @Test fun failedDeleteIsReportedAndRetriable() {
        ya.write(one)
        yaKey.failDelete = true
        assertThrows(StorageFailure::class.java) { ya.clear() }
        yaKey.failDelete = false
        ya.clear()
        assertNull(yaKey.current)
        assertNull(ya.read())
    }

    @Test fun failedMigrationRetainsSourceAndResumesWithoutOverwriting() {
        old.writeText("fake legacy fixture")
        vkKey.failRead = true
        assertThrows(StorageFailure::class.java) { upgrade.migrate({ one.single() }, { two }) }
        assertTrue(upgrade.pending())
        assertTrue(old.exists())
        assertEquals(one, ya.read())
        vkKey.failRead = false
        upgrade.migrate({ error("should not import again") }, { two })
        assertFalse(old.exists())
        assertFalse(upgrade.pending())
        assertEquals(one, ya.read())
        assertEquals(two, vk.read())
    }

    @Test fun noReimportFromWebOrOldFilesAfterLogout() {
        upgrade.migrate({ one.single() }, { two })
        vk.clear()
        ya.clear()
        old.writeText("stale fixture")
        upgrade.migrate({ error("must not read") }, { error("must not read") })
        assertFalse(old.exists())
        assertNull(ya.read())
        assertNull(vk.read())
    }

    @Test fun freshInstallDoesNotCreateSessionKeys() {
        upgrade.migrate({ null }, { null })
        assertFalse(upgrade.pending())
        assertNull(yaKey.current)
        assertNull(vkKey.current)
    }
}
