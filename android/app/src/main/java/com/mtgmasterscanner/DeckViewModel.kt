package com.mtgmasterscanner

import android.app.Application
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mtgmasterscanner.data.CardDatabase
import com.mtgmasterscanner.data.CardEntry
import com.mtgmasterscanner.data.CardPrint
import com.mtgmasterscanner.data.DeckSession
import com.mtgmasterscanner.data.PricePoint
import com.mtgmasterscanner.data.ScryfallApi
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Owns the scanning pipeline and the deck-session state.
 *
 * Pipeline (glasses photo or phone photo alike):
 *   Bitmap → [CardOcr] (name + collector info line)
 *   → info line read: Scryfall exact printing by set + number
 *   → name only: Scryfall fuzzy match, entry flagged needsReview
 *   → entry stored in Room with the printing's current market price.
 *
 * Prices are maintained by [refreshPrices], which re-fetches every
 * stored printing in batches and appends a daily [PricePoint].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DeckViewModel(app: Application) : AndroidViewModel(app) {

    private val dao = CardDatabase.get(app).cardDao()

    val sessions: StateFlow<List<DeckSession>> = dao.observeSessions()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _sessionId = MutableStateFlow<Long?>(null)
    val sessionId: StateFlow<Long?> = _sessionId.asStateFlow()

    val entries: StateFlow<List<CardEntry>> = _sessionId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else dao.observeEntries(id) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Finish assumed for newly scanned cards in this session. His
     *  collection skews foil, so the session default starts at foil;
     *  one tap in the Deck tab changes it. */
    private val _defaultFinish = MutableStateFlow("foil")
    val defaultFinish: StateFlow<String> = _defaultFinish.asStateFlow()

    private val _status = MutableStateFlow("Ready. Start the glasses camera or use the Phone tab.")
    val status: StateFlow<String> = _status.asStateFlow()

    private val _identifying = MutableStateFlow(false)
    val identifying: StateFlow<Boolean> = _identifying.asStateFlow()

    /** Printing-picker state for reviewing a name-only identification. */
    private val _pickerEntry = MutableStateFlow<CardEntry?>(null)
    val pickerEntry: StateFlow<CardEntry?> = _pickerEntry.asStateFlow()
    private val _pickerOptions = MutableStateFlow<List<CardPrint>>(emptyList())
    val pickerOptions: StateFlow<List<CardPrint>> = _pickerOptions.asStateFlow()

    /** The binder collection: one long-lived session of kind
     *  "collection", created on first use. */
    private val _collectionId = MutableStateFlow<Long?>(null)
    val collectionId: StateFlow<Long?> = _collectionId.asStateFlow()

    val collectionEntries: StateFlow<List<CardEntry>> = _collectionId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else dao.observeEntries(id) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _binderBusy = MutableStateFlow(false)
    val binderBusy: StateFlow<Boolean> = _binderBusy.asStateFlow()

    private val _binderProgress = MutableStateFlow<String?>(null)
    val binderProgress: StateFlow<String?> = _binderProgress.asStateFlow()

    init {
        viewModelScope.launch {
            val latest = dao.latestDeckSession()
            if (latest != null) {
                _sessionId.value = latest.id
            } else {
                _sessionId.value = dao.insertSession(
                    DeckSession(name = defaultSessionName(), createdAt = System.currentTimeMillis())
                )
            }
            _collectionId.value = ensureCollection()
        }
    }

    private suspend fun ensureCollection(): Long {
        _collectionId.value?.let { return it }
        val existing = dao.collectionSession()
        if (existing != null) {
            _collectionId.value = existing.id
            return existing.id
        }
        val id = dao.insertSession(
            DeckSession(
                name = "Binder Collection",
                createdAt = System.currentTimeMillis(),
                kind = "collection",
            )
        )
        _collectionId.value = id
        return id
    }

    private fun defaultSessionName(): String =
        "Deck scan — " + SimpleDateFormat("MMM d, h:mm a", Locale.US).format(Date())

    fun newSession() {
        viewModelScope.launch {
            _sessionId.value = dao.insertSession(
                DeckSession(name = defaultSessionName(), createdAt = System.currentTimeMillis())
            )
            _status.value = "New deck session started."
        }
    }

    fun switchSession(id: Long) {
        _sessionId.value = id
    }

    fun setDefaultFinish(finish: String) {
        _defaultFinish.value = finish
    }

    // ---------------------------------------------------------------
    // Identification pipeline
    // ---------------------------------------------------------------

    /** Result of running the OCR + Scryfall pipeline over one card photo. */
    private data class Resolved(val print: CardPrint, val needsReview: Boolean, val readName: String?)

    /**
     * OCR + Scryfall resolution shared by the single-card and binder
     * paths. Returns null when no name could be read or matched.
     */
    private suspend fun resolveBitmap(bitmap: Bitmap): Resolved? {
        val ocr = CardOcr.readCard(bitmap)
        if (ocr.setCode != null && ocr.collectorNumber != null) {
            ScryfallApi.bySetNumber(ocr.setCode, ocr.collectorNumber)?.let { print ->
                // Cross-check the info line against the name that was
                // read: a single misread digit/set letter resolves to a
                // real but wrong card, which must never enter silently
                // (binder scans have no per-card spoken readout).
                val nameAgrees = ocr.name == null || nameMatches(print, ocr.name)
                return Resolved(print, needsReview = !nameAgrees, readName = ocr.name)
            }
        }
        if (ocr.name != null) {
            ScryfallApi.byFuzzyName(ocr.name)?.let {
                return Resolved(it, needsReview = true, readName = ocr.name)
            }
        }
        return null
    }

    /**
     * Does the OCR'd title agree with this printing? Accepts the
     * canonical name, the printed reskin (flavor) name, and the front
     * face of a double-faced card, with a small edit-distance allowance
     * for OCR noise. A completely different card (misread info line)
     * does not pass.
     */
    private fun nameMatches(print: CardPrint, ocrName: String): Boolean {
        fun normalize(s: String): String = s.lowercase()
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        val read = normalize(ocrName)
        if (read.isEmpty()) return true
        val candidates = listOfNotNull(
            print.name,
            print.flavorName,
            print.name.substringBefore("//"),
            print.flavorName?.substringBefore("//"),
        ).map(::normalize).filter { it.isNotEmpty() }
        return candidates.any { candidate ->
            candidate == read ||
                (read.length >= 4 && candidate.startsWith(read)) ||
                (candidate.length >= 4 && read.startsWith(candidate)) ||
                editDistance(candidate, read) <= 2
        }
    }

    private fun editDistance(a: String, b: String): Int {
        if (kotlin.math.abs(a.length - b.length) > 2) return Int.MAX_VALUE
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            prev = cur
        }
        return prev[b.length]
    }

    fun identify(bitmap: Bitmap, speak: (String) -> Unit = {}) {
        if (_identifying.value) return
        _identifying.value = true
        viewModelScope.launch {
            try {
                val sid = _sessionId.value
                val resolved = resolveBitmap(bitmap)
                when {
                    resolved == null -> {
                        _status.value =
                            "Could not read a card name. Move closer, flatten the card, and try again."
                        speak("Could not read that card.")
                    }
                    sid == null -> _status.value = "No active deck session."
                    resolved.needsReview -> {
                        addOrIncrementInto(resolved.print, needsReview = true, sessionId = sid)
                        _status.value =
                            "Added ${resolved.print.name} — flagged for review; tap it in the Deck tab to confirm the printing."
                        speak("Added ${resolved.print.name}. Needs review.")
                    }
                    else -> {
                        addOrIncrementInto(resolved.print, needsReview = false, sessionId = sid)
                        _status.value =
                            "Added ${resolved.print.name} (${resolved.print.setCode.uppercase()} ${resolved.print.collectorNumber})"
                        speak("Found ${resolved.print.name}, ${resolved.print.setName}")
                    }
                }
            } finally {
                _identifying.value = false
            }
        }
    }

    private suspend fun addOrIncrementInto(
        print: CardPrint,
        needsReview: Boolean,
        sessionId: Long,
        binderPage: Int? = null,
        binderSlot: Int? = null,
    ) {
        val finish = print.resolveFinish(_defaultFinish.value)
        // Binder entries are located objects: the same card in another
        // pocket is a separate entry with its own page/slot, never a
        // quantity bump on the first copy found.
        val existing = dao.entriesSnapshot(sessionId).firstOrNull {
            it.scryfallId == print.scryfallId && it.finish == finish && !it.isCommander &&
                (binderPage == null || (it.binderPage == binderPage && it.binderSlot == binderSlot))
        }
        if (existing != null) {
            dao.updateEntry(
                existing.copy(
                    quantity = existing.quantity + 1,
                    needsReview = existing.needsReview || needsReview,
                )
            )
            return
        }
        val now = System.currentTimeMillis()
        val price = print.priceFor(finish)
        dao.insertEntry(
            CardEntry(
                sessionId = sessionId,
                scryfallId = print.scryfallId,
                name = print.name,
                setCode = print.setCode,
                setName = print.setName,
                collectorNumber = print.collectorNumber,
                finish = finish,
                rarity = print.rarity,
                imageUrl = print.imageUrl,
                priceUsd = price,
                priceUpdatedAt = if (price != null) now else null,
                needsReview = needsReview,
                binderPage = binderPage,
                binderSlot = binderSlot,
                addedAt = now,
            )
        )
        dao.upsertPricePoint(PricePoint(print.scryfallId, finish, today(), price))
    }

    // ---------------------------------------------------------------
    // Binder page scanning → collection
    // ---------------------------------------------------------------

    /**
     * Processes one binder-page photo: splits it into pockets, runs the
     * identification pipeline per pocket, and stores the results in the
     * collection under the next page number. Unreadable pockets are
     * counted and reported, never guessed silently.
     */
    fun processBinderPage(bitmap: Bitmap, rows: Int, cols: Int, speak: (String) -> Unit = {}) {
        if (_binderBusy.value) return
        _binderBusy.value = true
        viewModelScope.launch {
            try {
                val collId = ensureCollection()
                val page = (dao.maxBinderPage(collId) ?: 0) + 1
                val cells = BinderScan.splitGrid(bitmap, rows, cols)
                var exact = 0
                var review = 0
                var missed = 0
                for ((index, cell) in cells.withIndex()) {
                    _binderProgress.value =
                        "Page $page: identifying card ${index + 1} of ${cells.size}…"
                    val resolved = resolveBitmap(cell)
                    if (resolved == null) {
                        missed++
                    } else {
                        addOrIncrementInto(
                            resolved.print,
                            needsReview = resolved.needsReview,
                            sessionId = collId,
                            binderPage = page,
                            binderSlot = index + 1,
                        )
                        if (resolved.needsReview) review++ else exact++
                    }
                    cell.recycle()
                }
                val summary = buildString {
                    append("Page $page scanned: ${exact + review} of ${cells.size} cards added to the collection")
                    if (review > 0) append(" ($review need printing review)")
                    if (missed > 0) append(" — $missed pocket(s) unreadable; rescan closer or add them from the Phone tab")
                    append(".")
                }
                _status.value = summary
                speak("Page $page scanned. ${exact + review} of ${cells.size} cards added.")
            } finally {
                _binderProgress.value = null
                _binderBusy.value = false
            }
        }
    }

    /** Collection export: one row per entry, spreadsheet-friendly. */
    fun buildCollectionCsv(): String {
        val sb = StringBuilder()
        sb.append("name,set,set_name,collector_number,finish,quantity,price_usd,binder_page,binder_slot")
        sb.append('\n')
        fun csv(s: String): String {
            val q = '"'.toString()
            return if (s.contains(',') || s.contains('"')) {
                q + s.replace(q, q + q) + q
            } else {
                s
            }
        }
        for (e in collectionEntries.value.sortedWith(
            compareBy({ it.binderPage ?: Int.MAX_VALUE }, { it.binderSlot ?: Int.MAX_VALUE }, { it.name })
        )) {
            sb.append(
                listOf(
                    csv(e.name), e.setCode.uppercase(), csv(e.setName), e.collectorNumber,
                    e.finish, e.quantity.toString(),
                    e.priceUsd?.let { String.format(Locale.US, "%.2f", it) } ?: "",
                    e.binderPage?.toString() ?: "", e.binderSlot?.toString() ?: "",
                ).joinToString(",")
            )
            sb.append('\n')
        }
        return sb.toString()
    }

    // ---------------------------------------------------------------
    // Entry editing (review screen)
    // ---------------------------------------------------------------

    fun undoLast(speak: (String) -> Unit = {}) {
        val sid = _sessionId.value ?: return
        viewModelScope.launch {
            val last = dao.lastEntry(sid) ?: return@launch
            if (last.quantity > 1) {
                dao.updateEntry(last.copy(quantity = last.quantity - 1))
            } else {
                dao.deleteEntry(last)
            }
            _status.value = "Removed ${last.name}."
            speak("Removed ${last.name}")
        }
    }

    fun setQuantity(entry: CardEntry, quantity: Int) {
        viewModelScope.launch {
            if (quantity <= 0) dao.deleteEntry(entry)
            else dao.updateEntry(entry.copy(quantity = quantity))
        }
    }

    fun removeEntry(entry: CardEntry) {
        viewModelScope.launch { dao.deleteEntry(entry) }
    }

    /** Flips foil ↔ nonfoil and re-prices from Scryfall. */
    fun toggleFinish(entry: CardEntry) {
        viewModelScope.launch {
            val newFinish = if (entry.finish == "foil") "nonfoil" else "foil"
            val print = ScryfallApi.bySetNumber(entry.setCode, entry.collectorNumber)
            val price = print?.priceFor(newFinish) ?: entry.priceUsd
            dao.updateEntry(
                entry.copy(
                    finish = newFinish,
                    priceUsd = price,
                    priceUpdatedAt = if (print != null) System.currentTimeMillis() else entry.priceUpdatedAt,
                    // Flipping the finish does not confirm the printing;
                    // needsReview is cleared only in the printing picker.
                )
            )
        }
    }

    fun setCommander(entry: CardEntry) {
        viewModelScope.launch {
            for (e in entries.value) {
                if (e.isCommander && e.id != entry.id) {
                    dao.updateEntry(e.copy(isCommander = false))
                }
            }
            dao.updateEntry(entry.copy(isCommander = true))
        }
    }

    fun openPrintingPicker(entry: CardEntry) {
        _pickerEntry.value = entry
        _pickerOptions.value = emptyList()
        viewModelScope.launch {
            _pickerOptions.value = ScryfallApi.printingsOf(entry.name)
        }
    }

    fun closePrintingPicker() {
        _pickerEntry.value = null
        _pickerOptions.value = emptyList()
    }

    fun choosePrinting(entry: CardEntry, print: CardPrint) {
        viewModelScope.launch {
            val finish = print.resolveFinish(entry.finish)
            val now = System.currentTimeMillis()
            val price = print.priceFor(finish)
            dao.updateEntry(
                entry.copy(
                    scryfallId = print.scryfallId,
                    name = print.name,
                    setCode = print.setCode,
                    setName = print.setName,
                    collectorNumber = print.collectorNumber,
                    finish = finish,
                    rarity = print.rarity,
                    imageUrl = print.imageUrl,
                    priceUsd = price,
                    priceUpdatedAt = if (price != null) now else null,
                    needsReview = false,
                )
            )
            dao.upsertPricePoint(PricePoint(print.scryfallId, finish, today(), price))
            closePrintingPicker()
        }
    }

    // ---------------------------------------------------------------
    // Prices
    // ---------------------------------------------------------------

    fun refreshPrices() {
        viewModelScope.launch {
            _status.value = "Refreshing prices…"
            val printings = dao.distinctPrintings()
            if (printings.isEmpty()) {
                _status.value = "No cards to price yet."
                return@launch
            }
            val fetched = ScryfallApi.fetchCollection(
                printings.map { it.setCode to it.collectorNumber }.distinct()
            )
            val now = System.currentTimeMillis()
            var updated = 0
            for (p in printings) {
                val card = fetched["${p.setCode}|${p.collectorNumber.lowercase()}"] ?: continue
                val price = card.priceFor(p.finish)
                dao.updatePrice(p.scryfallId, p.finish, price, now)
                dao.upsertPricePoint(PricePoint(p.scryfallId, p.finish, today(), price))
                updated++
            }
            _status.value = "Prices refreshed for $updated printing(s)."
        }
    }

    // ---------------------------------------------------------------
    // Export (Moxfield bulk-import format)
    // ---------------------------------------------------------------

    fun buildMoxfieldExport(): String {
        val list = entries.value
        val commander = list.filter { it.isCommander }
        val rest = list.filter { !it.isCommander }
            .sortedWith(compareBy({ it.name }, { it.setCode }, { it.collectorNumber }))
        fun line(e: CardEntry): String {
            val base = "${e.quantity} ${e.name} (${e.setCode.uppercase()}) ${e.collectorNumber}"
            val foilMark = if (e.finish == "nonfoil") "" else " *F*"
            val cmdrMark = if (e.isCommander) " *CMDR*" else ""
            return base + foilMark + cmdrMark
        }
        return (commander.map(::line) + rest.map(::line)).joinToString("\n")
    }

    fun markExported() {
        val sid = _sessionId.value ?: return
        viewModelScope.launch { dao.markExported(sid, System.currentTimeMillis()) }
    }

    fun totalValue(): Double =
        entries.value.sumOf { (it.priceUsd ?: 0.0) * it.quantity }

    fun totalCount(): Int = entries.value.sumOf { it.quantity }

    private fun today(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
}
