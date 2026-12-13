package com.mtgmasterscanner.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * On-device persistence, file formats interchangeable with the PWA:
 *  - inventory.json:   JSON array of entry objects with the exact PWA keys
 *                      (id, uuid, tcgplayerProductId, name, set, setName, qty,
 *                      paidPrice, location, source, confidence, status, addedAt)
 *  - learned_upcs.json: JSON object { upc -> product uuid } — the same shape
 *                      the PWA keeps in localStorage; exportable back into the
 *                      data pipeline's upc_seed.csv.
 */
class InventoryStore(context: Context) {
    private val inventoryFile = File(context.filesDir, "inventory.json")
    private val learnedFile = File(context.filesDir, "learned_upcs.json")

    fun loadInventory(): List<InventoryEntry> {
        if (!inventoryFile.exists()) return emptyList()
        return try {
            val arr = JSONArray(inventoryFile.readText())
            (0 until arr.length()).map { parseEntry(arr.getJSONObject(it)) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun saveInventory(entries: List<InventoryEntry>) {
        val arr = JSONArray()
        entries.forEach { arr.put(entryToJson(it)) }
        inventoryFile.writeText(arr.toString())
    }

    fun loadLearnedUpcs(): Map<String, String> {
        if (!learnedFile.exists()) return emptyMap()
        return try {
            val o = JSONObject(learnedFile.readText())
            val map = HashMap<String, String>()
            val keys = o.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                map[k] = o.getString(k)
            }
            map
        } catch (e: Exception) {
            emptyMap()
        }
    }

    fun saveLearnedUpcs(map: Map<String, String>) {
        val o = JSONObject()
        map.forEach { (k, v) -> o.put(k, v) }
        learnedFile.writeText(o.toString())
    }

    private fun parseEntry(o: JSONObject): InventoryEntry {
        fun optStr(key: String): String? =
            if (o.isNull(key)) null else o.optString(key).ifEmpty { null }
        fun optDouble(key: String): Double? =
            if (o.isNull(key)) null else o.optDouble(key)
        return InventoryEntry(
            id = o.getString("id"),
            uuid = o.getString("uuid"),
            tcgplayerProductId = optStr("tcgplayerProductId"),
            name = o.getString("name"),
            set = optStr("set"),
            setName = optStr("setName"),
            qty = o.optInt("qty", 1),
            paidPrice = optDouble("paidPrice"),
            location = optStr("location"),
            source = o.optString("source", "search"),
            confidence = optDouble("confidence"),
            status = o.optString("status", "confirmed"),
            addedAt = o.optString("addedAt"),
        )
    }

    private fun entryToJson(e: InventoryEntry): JSONObject {
        val o = JSONObject()
        o.put("id", e.id)
        o.put("uuid", e.uuid)
        o.put("tcgplayerProductId", e.tcgplayerProductId ?: JSONObject.NULL)
        o.put("name", e.name)
        o.put("set", e.set ?: JSONObject.NULL)
        o.put("setName", e.setName ?: JSONObject.NULL)
        o.put("qty", e.qty)
        o.put("paidPrice", e.paidPrice ?: JSONObject.NULL)
        o.put("location", e.location ?: JSONObject.NULL)
        o.put("source", e.source)
        o.put("confidence", e.confidence ?: JSONObject.NULL)
        o.put("status", e.status)
        o.put("addedAt", e.addedAt)
        return o
    }
}
