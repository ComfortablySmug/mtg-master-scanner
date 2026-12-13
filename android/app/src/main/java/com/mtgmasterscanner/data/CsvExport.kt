package com.mtgmasterscanner.data

/**
 * CSV export identical to the PWA's, matching the user's sealed ledger
 * (~/workspace/sealed-ledger/ledger.json) columns:
 *   date, seller, product, qty, total, per_box
 * Mapping (same as PWA): date = date added; seller = location if set, else
 * entry source; per_box = paid price if known, else current market price;
 * total = per_box * qty. Market prices are revalued from the catalog at
 * export time — never read off the entry.
 */
object CsvExport {
    fun build(entries: List<InventoryEntry>, catalog: Catalog): String {
        fun esc(v: Any?): String = "\"${(v ?: "").toString().replace("\"", "\"\"")}\""
        val sb = StringBuilder()
        sb.append(listOf("date", "seller", "product", "qty", "total", "per_box")
            .joinToString(",") { esc(it) }).append("\n")
        for (e in entries) {
            val unit: Double? = e.paidPrice ?: catalog.productByUuid(e.uuid)?.price
            val total = unit?.let { it * e.qty }
            // Locale pinned so decimals always use '.', matching the PWA/ledger.
            sb.append(
                listOf(
                    e.addedAt.take(10),
                    e.location ?: e.source,
                    e.name,
                    e.qty.toString(),
                    total?.let { String.format(java.util.Locale.US, "%.2f", it) } ?: "",
                    unit?.let { String.format(java.util.Locale.US, "%.2f", it) } ?: "",
                ).joinToString(",") { esc(it) }
            ).append("\n")
        }
        return sb.toString()
    }
}
