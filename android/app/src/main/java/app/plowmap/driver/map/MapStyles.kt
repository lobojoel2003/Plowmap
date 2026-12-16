package app.plowmap.driver.map

/** Styles and colours of the driver map. */
object MapStyles {
    const val BACKGROUND_COLOR = "#0b1626"
    const val STREET_COLOR = "#51627a"
    const val DRIVEN_COLOR = "#2a3a52"
    const val DEADHEAD_COLOR = "#9aa8bc"
    const val CASING_COLOR = "#06101c"
    const val MANEUVER_FILL_COLOR = "#ffffff"
    const val TRUCK_COLOR = "#38bdf8"

    /**
     * Used when the town has no basemap (`style_url` is null) or the basemap cannot load: a plain
     * background under the Plowmap layers, which needs no network at all.
     */
    const val OFFLINE_STYLE_JSON = """
{
  "version": 8,
  "name": "Plowmap offline",
  "sources": {},
  "layers": [
    { "id": "background", "type": "background", "paint": { "background-color": "$BACKGROUND_COLOR" } }
  ]
}
"""
}
