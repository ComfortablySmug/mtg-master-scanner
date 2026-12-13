package com.mtgmasterscanner.data

import android.content.Context
import org.json.JSONObject

/**
 * Loads lookup.json (bundled in assets; produced by data-pipeline/build_lookup.py)
 * and provides product lookup + the same token-AND search the PWA uses.
 *
 * UPC resolution order (mirrors the PWA): catalog `byUpc` first, then the
 * on-device learned UPC table (learned wins — it is fresher user knowledge).
 * lookup.json's byUpc is currently empty in practice (no UPC source exists —
 * see DATA_NOTES.md), so the learned table does most of the work.
 */
class Catalog private constructor(
    val metaLine: String,
    val products: List<Product>,
    private val byUuid: Map<String, Product>,
    private val catalogByUpc: Map<String, Product>,
) {
    fun productByUuid(uuid: String): Product? = byUuid[uuid]

    fun resolveUpc(rawUpc: String, learned: Map<String, String>): Product? {
        val upc = rawUpc.filter { it.isDigit() }
        if (upc.isEmpty()) return null
        val candidates = listOf(upc, upc.trimStart('0'))
        for (c in candidates) {
            learned[c]?.let { uuid -> byUuid[uuid]?.let { return it } }
        }
        for (c in candidates) {
            catalogByUpc[c]?.let { return it }
        }
        return null
    }

    /** Same semantics as the PWA: every whitespace term must appear in
     *  "name setName set"; at most 40 results. */
    fun search(query: String): List<Product> {
        val q = query.trim().lowercase()
        if (q.length < 2) return emptyList()
        val terms = q.split(Regex("\\s+"))
        return products.filter { p ->
            val hay = "${p.name} ${p.setName ?: ""} ${p.set ?: ""}".lowercase()
            terms.all { hay.contains(it) }
        }.take(40)
    }

    companion object {
        fun load(context: Context): Catalog {
            val text = context.assets.open("lookup.json").bufferedReader().use { it.readText() }
            val root = JSONObject(text)
            val arr = root.getJSONArray("products")
            val products = ArrayList<Product>(arr.length())
            for ( i in 0 until arr.length()) {
                products.add(parseProduct(arr.getJSONObject(i)))
            }
            val byUuid = products.associateBy { it.uuid }

            val byUpc = HashMap<String, Product>()
            val byUpcJson = root.optJSONObject("byUpc") ?: JSONObject()
            val keys = byUpcJson.keys()
            while (keys.hasNext()) {
                val upc = keys.next()
                val v = byUpcJson.get(upc)
                // Values may be full product objects (pipeline shape) or uuid
                // strings (seed shape); accept both.
                val product = when (v) {
                    is JSONObject -> parseProduct(v)
                    is String -> byUuid[v]
                    else -> null
                }
                if (product != null) byUpc[upc] = product
            }

            val meta = root.optJSONObject("meta")
            val count = meta?.optInt("sealedProducts", products.size) ?: products.size
            val priceDate = meta?.optJSONArray("priceDates")?.optString(0) ?: ""
            val metaLine = "Catalog: $count products" +
                if (priceDate.isNotEmpty()) " · prices $priceDate" else ""
            return Catalog(metaLine, products, byUuid, byUpc)
        }

        private fun parseProduct(o: JSONObject): Product {
            fun optStr(key: String): String? =
                if (o.isNull(key)) null else o.optString(key).ifEmpty { null }
            return Product(
                uuid = o.getString("uuid"),
                name = o.getString("name"),
                set = optStr("set"),
                setName = optStr("setName"),
                category = optStr("category"),
                subtype = optStr("subtype"),
                releaseDate = optStr("releaseDate"),
                tcgplayerProductId = optStr("tcgplayerProductId"),
                tcgplayerUrl = optStr("tcgplayerUrl"),
                price = if (o.isNull("price")) null else o.optDouble("price"),
                priceDate = optStr("priceDate"),
            )
        }
    }
}
