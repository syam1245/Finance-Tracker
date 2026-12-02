package com.naseeb.salestracker.data.repo

import com.naseeb.salestracker.data.model.SalesEntry
import com.naseeb.salestracker.data.model.SalesEntryValidator
import com.naseeb.salestracker.data.store.FileStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.decodeFromJsonElement
import java.util.UUID
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

@Singleton
class FileSalesRepository @Inject constructor(
    private val fileStore: FileStore,
    private val settingsRepository: SettingsRepository? = null,
    @Named("cpu") private val cpuDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.Default
) : SalesRepository {
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    private fun getKnownShops(): List<String> {
        val baseShops = settingsRepository?.settings?.value?.shopList ?: com.naseeb.salestracker.data.model.Shops.ALL
        val repoShops = (_entries.value + _deletedEntries.value).map { it.shop }
        return (baseShops + repoShops).filter { it.isNotBlank() }.distinct()
    }

    private sealed interface RepoState {
        data object Unloaded : RepoState
        data object Loaded : RepoState
        data class LoadFailed(val cause: Exception) : RepoState
    }

    private var state: RepoState = RepoState.Unloaded

    private val _entries = MutableStateFlow<List<SalesEntry>>(emptyList())
    override val entries: StateFlow<List<SalesEntry>> = _entries.asStateFlow()

    private val _deletedEntries = MutableStateFlow<List<SalesEntry>>(emptyList())
    override val deletedEntries: StateFlow<List<SalesEntry>> = _deletedEntries.asStateFlow()

    private fun publishStoredEntries(entries: List<SalesEntry>) {
        val sorted = sortEntries(entries)
        _entries.value = sorted.filterNot { it.isDeleted }
        _deletedEntries.value = sorted.filter { it.isDeleted }
    }

    private fun storedEntries(): List<SalesEntry> = _entries.value + _deletedEntries.value

    private val _loadReport = MutableStateFlow<LoadReport?>(null)
    override val loadReport: StateFlow<LoadReport?> = _loadReport.asStateFlow()

    private val _loadError = MutableStateFlow<Exception?>(null)
    override val loadError: StateFlow<Exception?> = _loadError.asStateFlow()

    private var needsBackup = false
    private var rawFileText: String? = null

    override suspend fun load() = mutex.withLock {
        loadInternal()
    }

    private suspend fun loadInternal() {
        val text = try {
            fileStore.read()
        } catch (e: Exception) {
            state = RepoState.LoadFailed(e)
            _loadError.value = e
            _entries.value = emptyList()
            _deletedEntries.value = emptyList()
            _loadReport.value = null
            return
        }

        state = RepoState.Loaded
        _loadError.value = null

        if (text == null) {
            needsBackup = false
            rawFileText = null
            _entries.value = emptyList()
            _deletedEntries.value = emptyList()
            _loadReport.value = LoadReport(0, 0)
            return
        }

        rawFileText = text
        val trimmed = text.trim()
        val loadedEntries = mutableListOf<SalesEntry>()
        var skipped = 0

        try {
            settingsRepository?.load()
        } catch (_: Exception) {}

        withContext(cpuDispatcher) {
            val knownShops = getKnownShops()
            fun isValid(entry: SalesEntry): Boolean {
                val entryKnown = if (entry.shop.isNotBlank()) (knownShops + entry.shop).distinct() else knownShops
                return SalesEntryValidator.validate(entry, entryKnown).isEmpty()
            }

            if (trimmed.startsWith("[")) {
                try {
                    val element = json.parseToJsonElement(trimmed)
                    if (element is JsonArray) {
                        for (item in element) {
                            try {
                                val entry = json.decodeFromJsonElement<SalesEntry>(item)
                                if (isValid(entry)) loadedEntries.add(entry) else skipped++
                            } catch (_: Exception) {
                                skipped++
                            }
                        }
                    } else {
                        skipped++
                    }
                } catch (_: Exception) {
                    val lines = text.lines()
                    for (line in lines) {
                        if (line.isBlank()) continue
                        try {
                            val entry = json.decodeFromString<SalesEntry>(line)
                            if (isValid(entry)) loadedEntries.add(entry) else skipped++
                        } catch (_: Exception) {
                            skipped++
                        }
                    }
                }
            } else {
                for (line in text.lines()) {
                    if (line.isBlank()) continue
                    try {
                        val entry = json.decodeFromString<SalesEntry>(line)
                        if (isValid(entry)) loadedEntries.add(entry) else skipped++
                    } catch (_: Exception) {
                        skipped++
                    }
                }
            }

            needsBackup = skipped > 0
            publishStoredEntries(loadedEntries)
            _loadReport.value = LoadReport(loadedEntries.size, skipped)
        }
    }

    private suspend fun ensureLoaded(): RepoState {
        if (state is RepoState.Unloaded) {
            loadInternal()
        }
        return state
    }

    private suspend fun ensureBackup() {
        if (needsBackup) {
            val text = rawFileText ?: return
            val name = "sales_data.corrupt-${System.currentTimeMillis()}.json"
            fileStore.writeBackup(name, text)
            needsBackup = false
            rawFileText = null
        }
    }

    private fun sortEntries(list: List<SalesEntry>): List<SalesEntry> {
        return list.sortedWith(compareByDescending<SalesEntry> { it.date }.thenBy { it.shop })
    }

    private suspend fun writeToStore(newList: List<SalesEntry>) {
        ensureBackup()
        val text = withContext(cpuDispatcher) {
            newList.joinToString("\n") { json.encodeToString(it) } + if (newList.isNotEmpty()) "\n" else ""
        }
        fileStore.write(text)
    }

    override suspend fun add(entry: SalesEntry): SaveResult = mutex.withLock {
        val currentState = ensureLoaded()
        if (currentState is RepoState.LoadFailed) {
            return SaveResult.IoFailure(currentState.cause)
        }

        val errors = SalesEntryValidator.validate(entry, getKnownShops())
        if (errors.isNotEmpty()) return SaveResult.Invalid(errors)

        val currentList = _entries.value
        if (storedEntries().any { it.id == entry.id }) {
            return SaveResult.Duplicate(entry.id)
        }

        val duplicate = currentList.find { it.date == entry.date && it.shop.equals(entry.shop, ignoreCase = true) }
        if (duplicate != null) return SaveResult.Duplicate(duplicate.id)

        val newList = sortEntries(storedEntries() + entry.copy(isDeleted = false))
        try {
            writeToStore(newList)
            publishStoredEntries(newList)
            return SaveResult.Saved(entry)
        } catch (e: Exception) {
            return SaveResult.IoFailure(e)
        }
    }

    override suspend fun update(entry: SalesEntry): SaveResult = mutex.withLock {
        val currentState = ensureLoaded()
        if (currentState is RepoState.LoadFailed) {
            return SaveResult.IoFailure(currentState.cause)
        }

        val errors = SalesEntryValidator.validate(entry, getKnownShops())
        if (errors.isNotEmpty()) return SaveResult.Invalid(errors)

        val currentList = _entries.value
        if (currentList.none { it.id == entry.id }) return SaveResult.NotFound

        val duplicate = currentList.find { it.date == entry.date && it.shop.equals(entry.shop, ignoreCase = true) && it.id != entry.id }
        if (duplicate != null) return SaveResult.Duplicate(duplicate.id)

        val newList = sortEntries(storedEntries().map { if (it.id == entry.id) entry.copy(isDeleted = false) else it })
        try {
            writeToStore(newList)
            publishStoredEntries(newList)
            return SaveResult.Saved(entry)
        } catch (e: Exception) {
            return SaveResult.IoFailure(e)
        }
    }

    override suspend fun delete(id: String): DeleteResult = mutex.withLock {
        val currentState = ensureLoaded()
        if (currentState is RepoState.LoadFailed) {
            return DeleteResult.IoFailure(currentState.cause)
        }

        val allEntries = storedEntries()
        val target = allEntries.firstOrNull { it.id == id && !it.isDeleted } ?: return DeleteResult.NotFound
        val newList = allEntries.map { if (it.id == target.id) it.copy(isDeleted = true) else it }
        try {
            writeToStore(newList)
            publishStoredEntries(newList)
            return DeleteResult.Deleted
        } catch (e: Exception) {
            return DeleteResult.IoFailure(e)
        }
    }

    override suspend fun deleteItem(entryId: String, itemId: String): DeleteResult = mutex.withLock {
        val currentState = ensureLoaded()
        if (currentState is RepoState.LoadFailed) {
            return DeleteResult.IoFailure(currentState.cause)
        }

        val allEntries = storedEntries()
        val targetEntry = allEntries.firstOrNull { it.id == entryId && !it.isDeleted } ?: return DeleteResult.NotFound
        val targetItem = targetEntry.items.firstOrNull { it.id == itemId } ?: return DeleteResult.NotFound

        val newList = if (targetEntry.items.size <= 1) {
            allEntries.map { if (it.id == targetEntry.id) it.copy(isDeleted = true) else it }
        } else {
            val remaining = targetEntry.items.filterNot { it.id == itemId }
            val deletedItemEntry = SalesEntry(
                id = UUID.randomUUID().toString(),
                date = targetEntry.date,
                shop = targetEntry.shop,
                items = listOf(targetItem),
                isDeleted = true
            )
            sortEntries(
                allEntries.map { if (it.id == targetEntry.id) it.copy(items = remaining) else it } + deletedItemEntry
            )
        }

        return try {
            writeToStore(newList)
            publishStoredEntries(newList)
            DeleteResult.Deleted
        } catch (e: Exception) {
            DeleteResult.IoFailure(e)
        }
    }

    override suspend fun restore(id: String): SaveResult = mutex.withLock {
        val currentState = ensureLoaded()
        if (currentState is RepoState.LoadFailed) return SaveResult.IoFailure(currentState.cause)
        val deleted = _deletedEntries.value.firstOrNull { it.id == id } ?: return SaveResult.NotFound
        val duplicate = _entries.value.firstOrNull { it.date == deleted.date && it.shop.equals(deleted.shop, ignoreCase = true) }
        if (duplicate != null) {
            if (duplicate.items.isNotEmpty() && deleted.items.isNotEmpty()) {
                val merged = duplicate.copy(items = duplicate.items + deleted.items)
                val updated = sortEntries(
                    storedEntries()
                        .filterNot { it.id == deleted.id }
                        .map { if (it.id == duplicate.id) merged else it }
                )
                return try {
                    writeToStore(updated)
                    publishStoredEntries(updated)
                    SaveResult.Saved(merged)
                } catch (e: Exception) {
                    SaveResult.IoFailure(e)
                }
            }
            return SaveResult.Duplicate(duplicate.id)
        }
        val restored = deleted.copy(isDeleted = false)
        val updated = sortEntries(storedEntries().map { if (it.id == id) restored else it })
        return try {
            writeToStore(updated)
            publishStoredEntries(updated)
            SaveResult.Saved(restored)
        } catch (e: Exception) {
            SaveResult.IoFailure(e)
        }
    }

    override suspend fun permanentlyDelete(id: String): DeleteResult = mutex.withLock {
        val currentState = ensureLoaded()
        if (currentState is RepoState.LoadFailed) return DeleteResult.IoFailure(currentState.cause)
        if (_deletedEntries.value.none { it.id == id }) return DeleteResult.NotFound
        val updated = storedEntries().filterNot { it.id == id }
        return try {
            writeToStore(updated)
            publishStoredEntries(updated)
            DeleteResult.Deleted
        } catch (e: Exception) {
            DeleteResult.IoFailure(e)
        }
    }

    override suspend fun emptyRecycleBin(): WipeResult = mutex.withLock {
        val currentState = ensureLoaded()
        if (currentState is RepoState.LoadFailed) return WipeResult.IoFailure(currentState.cause)
        val deletedCount = _deletedEntries.value.size
        val updated = _entries.value
        return try {
            writeToStore(updated)
            publishStoredEntries(updated)
            WipeResult.Wiped(deletedCount)
        } catch (e: Exception) {
            WipeResult.IoFailure(e)
        }
    }

    override suspend fun wipe(): WipeResult = mutex.withLock {
        val currentState = ensureLoaded()
        if (currentState is RepoState.LoadFailed) {
            return WipeResult.IoFailure(currentState.cause)
        }

        val count = storedEntries().size
        try {
            writeToStore(emptyList())
            publishStoredEntries(emptyList())
            return WipeResult.Wiped(count)
        } catch (e: Exception) {
            return WipeResult.IoFailure(e)
        }
    }

    override suspend fun import(entries: List<SalesEntry>): ImportResult = mutex.withLock {
        val currentState = ensureLoaded()
        if (currentState is RepoState.LoadFailed) {
            return ImportResult.IoFailure(currentState.cause)
        }

        var imported = 0
        var skippedDuplicates = 0
        var skippedInvalid = 0

        val deletedRecords = _deletedEntries.value
        val currentMap = _entries.value.associateBy { it.id }.toMutableMap()
        val existingDateShopKeys = _entries.value.map { "${it.date}|${it.shop.trim().lowercase()}" }.toMutableSet()
        val existingIds = storedEntries().map { it.id }.toMutableSet()
        val knownShops = getKnownShops()

        for (entry in entries) {
            val entryKnown = if (entry.shop.isNotBlank()) (knownShops + entry.shop).distinct() else knownShops
            if (SalesEntryValidator.validate(entry, entryKnown).isNotEmpty()) {
                skippedInvalid++
                continue
            }

            if (existingIds.contains(entry.id)) {
                skippedDuplicates++
                continue
            }

            val key = "${entry.date}|${entry.shop.trim().lowercase()}"
            if (existingDateShopKeys.contains(key)) {
                skippedDuplicates++
                continue
            }

            existingDateShopKeys.add(key)
            currentMap[entry.id] = entry
            existingIds.add(entry.id)
            imported++
        }

        if (imported == 0) {
            return ImportResult.Imported(imported, skippedDuplicates, skippedInvalid)
        }

        val newList = sortEntries(deletedRecords + currentMap.values)
        try {
            writeToStore(newList)
            publishStoredEntries(newList)
            return ImportResult.Imported(imported, skippedDuplicates, skippedInvalid)
        } catch (e: Exception) {
            return ImportResult.IoFailure(e)
        }
    }

    override suspend fun renameShop(oldName: String, newName: String): Boolean = mutex.withLock {
        val currentState = ensureLoaded()
        if (currentState is RepoState.LoadFailed) return false
        val currentList = storedEntries()
        val updatedList = currentList.map { entry ->
            if (entry.shop.equals(oldName, ignoreCase = true)) {
                entry.copy(shop = newName)
            } else {
                entry
            }
        }
        return try {
            writeToStore(updatedList)
            publishStoredEntries(updatedList)
            true
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun renameFinanceKey(oldKey: String, newKey: String): Boolean = mutex.withLock {
        val currentState = ensureLoaded()
        if (currentState is RepoState.LoadFailed) return false
        val currentList = storedEntries()
        val updatedList = currentList.map { entry ->
            val resolved = entry.getResolvedFinances().toMutableMap()
            val matchedKey = resolved.keys.firstOrNull { it.equals(oldKey, ignoreCase = true) }
            if (matchedKey != null) {
                val value = resolved.remove(matchedKey) ?: 0
                resolved[newKey] = value
            }
            entry.copy(
                financeValues = if (entry.items.isEmpty()) resolved else emptyMap(),
                bajaj = null, idfc = null, hdb = null, tvs = null, poonwala = null, others = null,
                items = entry.items.map { item -> if (item.financeProvider.equals(oldKey, ignoreCase = true)) item.copy(financeProvider = newKey) else item }
            )
        }
        return try {
            writeToStore(updatedList)
            publishStoredEntries(updatedList)
            true
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun deleteFinanceKey(key: String): Boolean = mutex.withLock {
        val currentState = ensureLoaded()
        if (currentState is RepoState.LoadFailed) return false
        val currentList = storedEntries()
        val updatedList = currentList.map { entry ->
            val resolved = entry.getResolvedFinances().toMutableMap()
            val matchedKey = resolved.keys.firstOrNull { it.equals(key, ignoreCase = true) }
            if (matchedKey != null) {
                resolved.remove(matchedKey)
            }
            entry.copy(
                financeValues = resolved,
                bajaj = null, idfc = null, hdb = null, tvs = null, poonwala = null, others = null
            )
        }
        return try {
            writeToStore(updatedList)
            publishStoredEntries(updatedList)
            true
        } catch (_: Exception) {
            false
        }
    }
}
