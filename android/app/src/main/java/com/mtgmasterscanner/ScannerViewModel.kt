package com.mtgmasterscanner

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mtgmasterscanner.data.Catalog
import com.mtgmasterscanner.data.InventoryEntry
import com.mtgmasterscanner.data.InventoryStore
import com.mtgmasterscanner.data.Product
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

class ScannerViewModel(app: Application) : AndroidViewModel(app) {
    private val store = InventoryStore(app)

    private val _catalog = MutableStateFlow<Catalog?>(null)
    val catalog: StateFlow<Catalog?> = _catalog.asStateFlow()

    private val _inventory = MutableStateFlow<List<InventoryEntry>>(emptyList())
    val inventory: StateFlow<List<InventoryEntry>> = _inventory.asStateFlow()

    private var learnedUpcs: Map<String, String> = emptyMap()

    /** UPC that failed resolution and is waiting for the user to pick the
     *  product via search; confirming the add teaches this mapping. */
    private val _pendingUpc = MutableStateFlow<String?>(null)
    val pendingUpc: StateFlow<String?> = _pendingUpc.asStateFlow()

    init {
        _inventory.value = store.loadInventory()
        learnedUpcs = store.loadLearnedUpcs()
        viewModelScope.launch {
            _catalog.value = withContext(Dispatchers.IO) { Catalog.load(app) }
        }
    }

    fun currentPrice(entry: InventoryEntry): Double? =
        _catalog.value?.productByUuid(entry.uuid)?.price

    fun resolveUpc(rawUpc: String): Product? {
        val cat = _catalog.value ?: return null
        return cat.resolveUpc(rawUpc, learnedUpcs)
    }

    /** Called when a scanned/typed UPC doesn't resolve: park it so the next
     *  confirmed add (from search) learns the mapping, like the PWA. */
    fun markUpcUnknown(rawUpc: String) {
        _pendingUpc.value = rawUpc.filter { it.isDigit() }.ifEmpty { null }
    }

    fun clearPendingUpc() { _pendingUpc.value = null }

    fun search(query: String): List<Product> = _catalog.value?.search(query) ?: emptyList()

    fun confirmAdd(
        product: Product,
        qty: Int,
        paidPrice: Double?,
        location: String?,
        viaUpc: String?,
    ) {
        // Learn the UPC -> product link so the next scan resolves instantly.
        if (viaUpc != null && learnedUpcs[viaUpc] == null &&
            _catalog.value?.resolveUpc(viaUpc, emptyMap()) == null
        ) {
            learnedUpcs = learnedUpcs + (viaUpc to product.uuid)
            store.saveLearnedUpcs(learnedUpcs)
        }
        if (viaUpc != null) _pendingUpc.value = null

        val loc = location?.trim()?.ifEmpty { null }
        val list = _inventory.value.toMutableList()
        // Merge into an identical confirmed line (same product + paid + location),
        // exactly like the PWA.
        val idx = list.indexOfFirst {
            it.uuid == product.uuid && it.status == "confirmed" &&
                it.paidPrice == paidPrice && (it.location ?: "") == (loc ?: "")
        }
        if (idx >= 0) {
            val e = list[idx]
            list[idx] = e.copy(qty = e.qty + qty.coerceAtLeast(1))
        } else {
            list.add(
                0,
                InventoryEntry(
                    id = UUID.randomUUID().toString().replace("-", "").take(12),
                    uuid = product.uuid,
                    tcgplayerProductId = product.tcgplayerProductId,
                    name = product.name,
                    set = product.set,
                    setName = product.setName,
                    qty = qty.coerceAtLeast(1),
                    paidPrice = paidPrice,
                    location = loc,
                    source = if (viaUpc != null) "scan" else "search",
                    confidence = null,
                    status = "confirmed",
                    addedAt = isoNow(),
                ),
            )
        }
        _inventory.value = list
        store.saveInventory(list)
    }

    fun changeQty(id: String, delta: Int) {
        val list = _inventory.value.map { e ->
            if (e.id == id) e.copy(qty = e.qty + delta) else e
        }.filter { it.qty > 0 }
        _inventory.value = list
        store.saveInventory(list)
    }

    fun removeEntry(id: String) {
        val list = _inventory.value.filter { it.id != id }
        _inventory.value = list
        store.saveInventory(list)
    }

    fun confirmEntry(id: String) {
        val list = _inventory.value.map { e ->
            if (e.id == id) e.copy(status = "confirmed") else e
        }
        _inventory.value = list
        store.saveInventory(list)
    }

    fun clearAll() {
        _inventory.value = emptyList()
        store.saveInventory(emptyList())
    }

    private fun isoNow(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date())
    }
}
