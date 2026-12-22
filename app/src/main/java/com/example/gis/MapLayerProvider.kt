package com.example.gis

import android.graphics.Color
import com.example.data.model.MapLayerStyle
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.BackgroundLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Modular MapLibre style provider configuration.
 * Swap tile/style URLs here to plug in licensed MapTiler, Protomaps, or private GIS servers later.
 */
sealed interface MapStyleSource {
    data class RemoteUri(val uri: String) : MapStyleSource
    data class InlineJson(val json: String) : MapStyleSource
}

object MapLayerProvider {
    private const val GRATICULE_SOURCE_ID = "roomly_graticule_source"
    private const val GRATICULE_LAYER_ID = "roomly_graticule_layer"

    fun styleSourceFor(layer: MapLayerStyle): MapStyleSource = when (layer) {
        MapLayerStyle.DARK_TACTICAL ->
            MapStyleSource.RemoteUri("https://tiles.openfreemap.org/styles/dark")

        MapLayerStyle.BRIGHT ->
            MapStyleSource.RemoteUri("https://tiles.openfreemap.org/styles/bright")

        MapLayerStyle.STREET ->
            MapStyleSource.RemoteUri("https://tiles.openfreemap.org/styles/liberty")

        MapLayerStyle.TOPOGRAPHIC ->
            MapStyleSource.InlineJson(topographicStyleJson())

        MapLayerStyle.SATELLITE ->
            MapStyleSource.InlineJson(satelliteStyleJson())
    }

    fun applyStyle(layer: MapLayerStyle): Style.Builder = when (val source = styleSourceFor(layer)) {
        is MapStyleSource.RemoteUri -> Style.Builder().fromUri(source.uri)
        is MapStyleSource.InlineJson -> Style.Builder().fromJson(source.json)
    }

    /**
     * Enhances the loaded MapLibre style with ROOMLY's tactical military-green palette
     * (for DARK_TACTICAL) and manages the optional geographic coordinate graticule grid.
     */
    fun applyPostLoadEnhancements(
        style: Style,
        layer: MapLayerStyle,
        showGrid: Boolean,
        visibleBounds: LatLngBounds?
    ) {
        if (layer == MapLayerStyle.DARK_TACTICAL) {
            applyDarkTacticalPalette(style)
        }
        updateCoordinateGrid(
            style = style,
            visible = showGrid && (layer == MapLayerStyle.DARK_TACTICAL || layer == MapLayerStyle.TOPOGRAPHIC),
            bounds = visibleBounds,
            lineColor = if (layer == MapLayerStyle.DARK_TACTICAL) "#38D39F" else "#1E293B",
            opacity = if (layer == MapLayerStyle.DARK_TACTICAL) 0.16f else 0.18f
        )
    }

    private fun applyDarkTacticalPalette(style: Style) {
        style.layers.forEach { layer ->
            val id = layer.id.lowercase()
            try {
                when {
                    layer is BackgroundLayer -> {
                        layer.setProperties(PropertyFactory.backgroundColor(Color.parseColor("#0D1412")))
                    }
                    layer is FillLayer && (id.contains("park") || id.contains("wood") || id.contains("forest") || id.contains("grass") || id.contains("landcover")) -> {
                        layer.setProperties(PropertyFactory.fillColor(Color.parseColor("#13261E")))
                    }
                    layer is FillLayer && id.contains("water") -> {
                        layer.setProperties(PropertyFactory.fillColor(Color.parseColor("#0A1F22")))
                    }
                    layer is FillLayer && id.contains("building") -> {
                        layer.setProperties(
                            PropertyFactory.fillColor(Color.parseColor("#192622")),
                            PropertyFactory.fillOutlineColor(Color.parseColor("#2A453B"))
                        )
                    }
                    layer is LineLayer && id.contains("highway") || (layer is LineLayer && id.contains("road") && id.contains("motorway")) -> {
                        layer.setProperties(PropertyFactory.lineColor(Color.parseColor("#355E4B")))
                    }
                    layer is LineLayer && (id.contains("boundary") || id.contains("contour")) -> {
                        layer.setProperties(PropertyFactory.lineColor(Color.parseColor("#2D5A47")))
                    }
                    layer is SymbolLayer && (id.contains("poi") || id.contains("place")) -> {
                        layer.setProperties(
                            PropertyFactory.textColor(Color.parseColor("#E6F4F0")),
                            PropertyFactory.textHaloColor(Color.parseColor("#0D1412")),
                            PropertyFactory.textHaloWidth(1.4f)
                        )
                    }
                }
            } catch (_: Exception) {
                // Skip layer if property expression is incompatible with the remote vector style schema
            }
        }
    }

    fun updateCoordinateGrid(
        style: Style,
        visible: Boolean,
        bounds: LatLngBounds?,
        lineColor: String = "#38D39F",
        opacity: Float = 0.16f
    ) {
        try {
            if (!visible || bounds == null) {
                (style.getLayer(GRATICULE_LAYER_ID) as? LineLayer)?.setProperties(
                    PropertyFactory.lineOpacity(0f)
                )
                return
            }

            val geoJson = buildGraticuleGeoJson(bounds)
            val existingSource = style.getSourceAs<GeoJsonSource>(GRATICULE_SOURCE_ID)
            if (existingSource != null) {
                existingSource.setGeoJson(geoJson)
            } else {
                style.addSource(GeoJsonSource(GRATICULE_SOURCE_ID, geoJson))
            }

            val existingLayer = style.getLayerAs<LineLayer>(GRATICULE_LAYER_ID)
            if (existingLayer != null) {
                existingLayer.setProperties(
                    PropertyFactory.lineColor(Color.parseColor(lineColor)),
                    PropertyFactory.lineOpacity(opacity),
                    PropertyFactory.lineWidth(0.9f),
                    PropertyFactory.lineDasharray(arrayOf(4f, 4f))
                )
            } else {
                style.addLayer(
                    LineLayer(GRATICULE_LAYER_ID, GRATICULE_SOURCE_ID).withProperties(
                        PropertyFactory.lineColor(Color.parseColor(lineColor)),
                        PropertyFactory.lineOpacity(opacity),
                        PropertyFactory.lineWidth(0.9f),
                        PropertyFactory.lineDasharray(arrayOf(4f, 4f))
                    )
                )
            }
        } catch (_: Exception) {
            // Safe fallback if style is mid-transition
        }
    }

    private fun buildGraticuleGeoJson(bounds: LatLngBounds): String {
        val latSpan = (bounds.latitudeNorth - bounds.latitudeSouth).coerceAtLeast(0.001)
        val lonSpan = (bounds.longitudeEast - bounds.longitudeWest).coerceAtLeast(0.001)
        val step = chooseStep(maxOf(latSpan, lonSpan))

        val startLat = floor(bounds.latitudeSouth / step) * step
        val endLat = ceil(bounds.latitudeNorth / step) * step
        val startLon = floor(bounds.longitudeWest / step) * step
        val endLon = ceil(bounds.longitudeEast / step) * step

        val features = mutableListOf<String>()
        var lat = startLat
        var count = 0
        while (lat <= endLat && count < 24) {
            val clampedLat = lat.coerceIn(-85.0, 85.0)
            features.add(
                """{"type":"Feature","properties":{},"geometry":{"type":"LineString","coordinates":[[$startLon,$clampedLat],[$endLon,$clampedLat]]}}"""
            )
            lat += step
            count++
        }

        var lon = startLon
        count = 0
        while (lon <= endLon && count < 24) {
            features.add(
                """{"type":"Feature","properties":{},"geometry":{"type":"LineString","coordinates":[[$lon,${startLat.coerceIn(-85.0, 85.0)}],[$lon,${endLat.coerceIn(-85.0, 85.0)}]]}}"""
            )
            lon += step
            count++
        }

        return """{"type":"FeatureCollection","features":[${features.joinToString(",")}]}"""
    }

    private fun chooseStep(span: Double): Double = when {
        span > 60.0 -> 15.0
        span > 25.0 -> 5.0
        span > 10.0 -> 2.0
        span > 4.0 -> 1.0
        span > 1.5 -> 0.5
        span > 0.5 -> 0.1
        span > 0.15 -> 0.05
        span > 0.04 -> 0.01
        span > 0.01 -> 0.005
        else -> 0.002
    }

    private fun topographicStyleJson(): String = """
        {
          "version": 8,
          "name": "ROOMLY Topographic",
          "sources": {
            "opentopomap": {
              "type": "raster",
              "tiles": [
                "https://a.tile.opentopomap.org/{z}/{x}/{y}.png",
                "https://b.tile.opentopomap.org/{z}/{x}/{y}.png",
                "https://c.tile.opentopomap.org/{z}/{x}/{y}.png"
              ],
              "tileSize": 256,
              "minzoom": 0,
              "maxzoom": 17,
              "attribution": "Map data © OpenStreetMap contributors, SRTM | Style © OpenTopoMap (CC-BY-SA)"
            }
          },
          "layers": [
            {
              "id": "topo-background",
              "type": "background",
              "paint": { "background-color": "#1E2620" }
            },
            {
              "id": "opentopomap-layer",
              "type": "raster",
              "source": "opentopomap",
              "minzoom": 0,
              "maxzoom": 22
            }
          ]
        }
    """.trimIndent()

    private fun satelliteStyleJson(): String = """
        {
          "version": 8,
          "name": "ROOMLY Satellite",
          "sources": {
            "esri-imagery": {
              "type": "raster",
              "tiles": [
                "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"
              ],
              "tileSize": 256,
              "minzoom": 0,
              "maxzoom": 19,
              "attribution": "Imagery © Esri, Maxar, Earthstar Geographics"
            },
            "esri-labels": {
              "type": "raster",
              "tiles": [
                "https://server.arcgisonline.com/ArcGIS/rest/services/Reference/World_Boundaries_and_Places/MapServer/tile/{z}/{y}/{x}"
              ],
              "tileSize": 256,
              "minzoom": 0,
              "maxzoom": 19
            }
          },
          "layers": [
            {
              "id": "sat-background",
              "type": "background",
              "paint": { "background-color": "#0A1014" }
            },
            {
              "id": "esri-imagery-layer",
              "type": "raster",
              "source": "esri-imagery",
              "minzoom": 0,
              "maxzoom": 22
            },
            {
              "id": "esri-labels-layer",
              "type": "raster",
              "source": "esri-labels",
              "minzoom": 0,
              "maxzoom": 22,
              "paint": { "raster-opacity": 0.85 }
            }
          ]
        }
    """.trimIndent()
}
