package link.aurelixes.android.core.service

import link.aurelixes.android.core.shared.CustomRuleAction
import link.aurelixes.android.core.shared.CustomRuleMatchType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class CustomRuleStoreTest {

    @Test
    fun fileStorePersistsAtomicallyAndReloadsAcrossInstances() {
        val tempDir = Files.createTempDirectory("aurelix-rules-test").toFile()
        try {
            val store1 = FileCustomRuleStore(tempDir)
            var nextId = 1
            val manager1 = CustomRuleManager(
                store = store1,
                idGenerator = { "rule-${nextId++}" },
                clockEpochMs = { 1_700_000_000_000L },
            )

            manager1.upsert(CustomRuleMatchType.DOMAIN_SUFFIX, "openai.com", CustomRuleAction.PROXY)
            manager1.upsert(CustomRuleMatchType.IP_CIDR, "192.168.0.0/16", CustomRuleAction.DIRECT)

            val targetFile = File(tempDir, FileCustomRuleStore.FILE_NAME)
            val tmpFile = File(tempDir, "${FileCustomRuleStore.FILE_NAME}.tmp")
            assertTrue(targetFile.exists())
            assertFalse(tmpFile.exists())

            // Reload from disk in a fresh store/manager instance
            val store2 = FileCustomRuleStore(tempDir)
            val reloaded = CustomRuleManager(store = store2).rules.value
            assertEquals(2, reloaded.size)
            assertEquals("192.168.0.0/16", reloaded[0].value)
            assertEquals(CustomRuleAction.DIRECT, reloaded[0].action)
            assertEquals("openai.com", reloaded[1].value)
            assertEquals(CustomRuleAction.PROXY, reloaded[1].action)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun managerUpsertDeduplicatesCaseInsensitivelyReEnablesAndMovesToTop() {
        val store = InMemoryCustomRuleStore()
        var nextId = 1
        var now = 100L
        val manager = CustomRuleManager(
            store = store,
            idGenerator = { "id-${nextId++}" },
            clockEpochMs = { now++ },
        )

        manager.upsert(CustomRuleMatchType.DOMAIN_SUFFIX, "example.com", CustomRuleAction.DIRECT)
        manager.upsert(CustomRuleMatchType.DOMAIN, "api.github.com", CustomRuleAction.PROXY)

        val exampleId = manager.rules.value.last().id
        manager.toggleEnabled(exampleId)
        assertFalse(manager.rules.value.first { it.id == exampleId }.isEnabled)

        // Upsert same (matchType, value) ignoring case: should update action, re-enable, and move to top
        manager.upsert(CustomRuleMatchType.DOMAIN_SUFFIX, "EXAMPLE.COM", CustomRuleAction.REJECT)

        val rules = manager.rules.value
        assertEquals(2, rules.size)
        assertEquals(exampleId, rules[0].id)
        assertEquals(CustomRuleAction.REJECT, rules[0].action)
        assertTrue(rules[0].isEnabled)
        assertEquals("api.github.com", rules[1].value)

        // Update action, delete, clearAll
        manager.updateAction(exampleId, CustomRuleAction.PROXY)
        assertEquals(CustomRuleAction.PROXY, manager.rules.value[0].action)

        manager.delete(exampleId)
        assertEquals(1, manager.rules.value.size)

        manager.clearAll()
        assertTrue(manager.rules.value.isEmpty())
        assertTrue(store.readAll().isEmpty())
    }
}
