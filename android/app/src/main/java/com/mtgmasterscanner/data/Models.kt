package com.mtgmasterscanner.data

/**
 * Shared data model — identical to the PWA (pwa/app.js) so the two apps'
 * inventory files and CSV exports are interchangeable.
 *
 * Catalog product: one row of lookup.json `products[]`
 * (MTGJSON catalog + tcgcsv TCGplayer market price).
 */
data class Product(
    val uuid: String,
    val name: String,
    val set: String?,
    val setName: String?,
    val category: String?,
    val subtype: String?,
    val releaseDate: String?,
    val tcgplayerProductId: String?,
    val tcgplayerUrl: String?,
    /** Current TCGplayer market price; null = no active listings. */
    val price: Double?,
    val priceDate: String?,
)

/**
 * Inventory entry — same fields, names and value domains as the PWA model:
 *   source:     "scan" | "search" | "shelf-sweep" | "import"
 *   status:     "confirmed" | "pending"
 *   confidence: 0..1 for vision/import matches, null for manual adds
 *   paidPrice:  per-unit cost basis, null = unknown
 * Market value is NEVER stored here; it is revalued from the catalog by
 * uuid at render/export time, so a data refresh reprices everything.
 */
data class InventoryEntry(
    val id: String,
    val uuid: String,
    val tcgplayerProductId: String?,
    val name: String,
    val set: String?,
    val setName: String?,
    val qty: Int,
    val paidPrice: Double?,
    val location: String?,
    val source: String,
    val confidence: Double?,
    val status: String,
    val addedAt: String, // ISO-8601, e.g. 2026-12-04T10:15:00.000Z
)
