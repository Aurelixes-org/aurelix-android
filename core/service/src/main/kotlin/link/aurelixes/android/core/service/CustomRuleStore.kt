package link.aurelixes.android.core.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import link.aurelixes.android.core.shared.CustomRule
import link.aurelixes.android.core.shared.CustomRuleAction
import link.aurelixes.android.core.shared.CustomRuleMatchType
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

interface CustomRuleStore {
    fun readAll(): List<CustomRule>
    fun writeAll(rules: List<CustomRule>)
}

/**
 * Atomic JSON persistence for user Quick Rules under `context.filesDir/custom_rules.json`.
 * Writes to a sibling `.tmp` file, flushes/syncs, and atomically replaces the target file
 * so subscription refreshes or process crashes never corrupt or overwrite user rules.
 */
class FileCustomRuleStore(
    private val rootDir: File,
    private val json: Json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    },
) : CustomRuleStore {

    private val lock = Any()
    private val serializer = ListSerializer(CustomRule.serializer())

    private fun targetFile(): File = File(rootDir, FILE_NAME)

    override fun readAll(): List<CustomRule> = synchronized(lock) {
        val file = targetFile()
        if (!file.exists()) return emptyList()
        return runCatching {
            val raw = file.readText(Charsets.UTF_8)
            if (raw.isBlank()) emptyList() else json.decodeFromString(serializer, raw)
        }.getOrDefault(emptyList())
    }

    override fun writeAll(rules: List<CustomRule>) = synchronized(lock) {
        rootDir.mkdirs()
        val target = targetFile()
        val tmp = File(rootDir, "$FILE_NAME.tmp")
        val encoded = json.encodeToString(serializer, rules).toByteArray(Charsets.UTF_8)
        FileOutputStream(tmp).use { out ->
            out.write(encoded)
            out.flush()
            runCatching { out.fd.sync() }
        }
        if (!tmp.renameTo(target)) {
            // Fallback on filesystems where renameTo does not overwrite existing files
            if (target.exists()) {
                target.delete()
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
    }

    companion object {
        const val FILE_NAME = "custom_rules.json"
    }
}

class InMemoryCustomRuleStore(
    initialRules: List<CustomRule> = emptyList(),
) : CustomRuleStore {
    private var stored: List<CustomRule> = initialRules

    override fun readAll(): List<CustomRule> = stored

    override fun writeAll(rules: List<CustomRule>) {
        stored = rules.toList()
    }
}

/**
 * Manages user-defined Quick Rules with reactive [StateFlow], case-insensitive dedup upsert
 * (updating action, re-enabling, and moving to top), and persistent storage.
 */
class CustomRuleManager(
    private val store: CustomRuleStore,
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
    private val clockEpochMs: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val _rules = MutableStateFlow(store.readAll())
    val rules: StateFlow<List<CustomRule>> = _rules.asStateFlow()

    fun upsert(
        matchType: CustomRuleMatchType,
        value: String,
        action: CustomRuleAction,
    ): List<CustomRule> = mutate { current ->
        val candidate = CustomRule(
            id = idGenerator(),
            matchType = matchType,
            value = value,
            action = action,
            isEnabled = true,
            createdAtEpochMs = clockEpochMs(),
        )
        val key = candidate.dedupKey()
        val existing = current.firstOrNull { it.dedupKey() == key }
        val updatedRule = if (existing != null) {
            existing.copy(
                value = value,
                action = action,
                isEnabled = true,
                createdAtEpochMs = clockEpochMs(),
            )
        } else {
            candidate
        }
        val remaining = current.filterNot { it.dedupKey() == key }
        listOf(updatedRule) + remaining
    }

    fun toggleEnabled(ruleId: String): List<CustomRule> = mutate { current ->
        current.map { rule ->
            if (rule.id == ruleId) rule.copy(isEnabled = !rule.isEnabled) else rule
        }
    }

    fun updateAction(ruleId: String, action: CustomRuleAction): List<CustomRule> = mutate { current ->
        current.map { rule ->
            if (rule.id == ruleId) rule.copy(action = action) else rule
        }
    }

    fun delete(ruleId: String): List<CustomRule> = mutate { current ->
        current.filterNot { it.id == ruleId }
    }

    fun clearAll(): List<CustomRule> = mutate { emptyList() }

    private fun mutate(transform: (List<CustomRule>) -> List<CustomRule>): List<CustomRule> = synchronized(lock) {
        val next = transform(_rules.value)
        store.writeAll(next)
        _rules.value = next
        next
    }
}
