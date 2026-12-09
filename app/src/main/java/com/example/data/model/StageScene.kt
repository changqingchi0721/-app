package com.example.data.model

/**
 * The stage backdrops the user can switch between by hand.
 *
 * [id] is what gets persisted in DataStore; [label] is what the top bar shows in place of the
 * backend's own scene field (which arrives as `auto`).
 */
enum class StageScene(val id: String, val label: String) {
    BEDROOM("bedroom", "卧室"),
    BATHROOM("bathroom", "浴室"),
    KITCHEN("kitchen", "厨房"),
    ENTRYWAY("entryway", "玄关"),
    PARK("park", "公园");

    companion object {
        fun fromId(id: String?): StageScene = fromWire(id) ?: BEDROOM
        fun fromWire(id: String?): StageScene? {
            val normalized = id?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != "null" } ?: return null
            return values().firstOrNull { it.id == normalized }
        }
    }
}
