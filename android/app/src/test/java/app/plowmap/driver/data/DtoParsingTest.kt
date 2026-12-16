package app.plowmap.driver.data

import app.plowmap.core.ManeuverIcon
import app.plowmap.core.ManeuverType
import app.plowmap.core.Units
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Parses the sample payloads of docs/api.md, section 1, exactly as written there. */
class DtoParsingTest {

    private val json = PlowmapJson

    @Test
    fun `trucks response`() {
        val body = """
            {
              "town": { "name": "Maple Falls", "units": "imperial" },
              "trucks": [
                { "id": 1, "name": "Truck 1", "size": "large" },
                { "id": 5, "name": "Pickup 5", "size": "small" }
              ]
            }
        """.trimIndent()
        val response = json.decodeFromString(TrucksResponse.serializer(), body)
        assertEquals("Maple Falls", response.town?.name)
        assertEquals("imperial", response.town?.units)
        assertEquals(listOf(1L, 5L), response.trucks.map { it.id })
        assertEquals("Pickup 5", response.trucks[1].name)
        assertEquals("small", response.trucks[1].size)
    }

    @Test
    fun `login request and response`() {
        val request = json.encodeToString(LoginRequest.serializer(), LoginRequest(truckId = 1, pin = "4821"))
        assertEquals(
            Json.parseToJsonElement("""{ "truck_id": 1, "pin": "4821" }"""),
            Json.parseToJsonElement(request),
        )

        val body = """
            {
              "token": "pmd_3f0c…",
              "truck": { "id": 1, "name": "Truck 1", "size": "large" },
              "expires_at": "2026-12-17T01:31:02Z"
            }
        """.trimIndent()
        val response = json.decodeFromString(LoginResponse.serializer(), body)
        assertEquals("pmd_3f0c…", response.token)
        assertEquals(1L, response.truck.id)
        assertEquals("2026-12-17T01:31:02Z", response.expiresAt)
        assertEquals(1_797_471_062_000L, SessionStore.parseInstantMillis(response.expiresAt))
    }

    @Test
    fun `route response`() {
        val response = json.decodeFromString(RouteResponse.serializer(), ROUTE_SAMPLE)
        assertEquals(7L, response.plan?.id)
        assertEquals("Winter plan v3", response.plan?.name)
        assertEquals("Truck 1", response.truck?.name)
        assertEquals(21L, response.route.id)
        assertEquals(1, response.route.number)
        assertEquals("#2f80ed", response.route.color)
        assertEquals(182.5, response.route.stats!!.durationMin, 0.0)
        assertEquals(31.2, response.route.stats!!.plowKm, 0.0)
        assertEquals(48, response.route.stats!!.streets)
        assertEquals(listOf(listOf(-72.5301, 42.6502), listOf(-72.5299, 42.6507)), response.route.path)
        assertEquals(2, response.route.instructions.size)

        val depart = response.route.instructions[0]
        assertEquals("depart", depart.type)
        assertNull(depart.modifier)
        assertEquals("Mill St", depart.name)
        assertEquals(420.0, depart.distanceM, 0.0)
        assertFalse(depart.plow)
        assertEquals(0, depart.pathIndex)

        val turn = response.route.instructions[1]
        assertEquals("left", turn.modifier)
        assertTrue(turn.plow)
        assertEquals(17, turn.pathIndex)
        assertEquals(listOf(-72.5280, 42.6533), turn.location)

        assertEquals(listOf(-72.56, 42.63, -72.50, 42.67), response.bbox)
        assertNull(response.styleUrl)
        assertEquals("Dec 16 nor'easter", response.storm?.name)
        assertEquals("imperial", response.units)
    }

    @Test
    fun `route maps to a navigable route`() {
        val response = json.decodeFromString(RouteResponse.serializer(), ROUTE_SAMPLE)
        val loaded = RouteMapper.toLoadedRoute(response)
        assertEquals(21L, loaded.routeId)
        assertEquals(Units.IMPERIAL, loaded.units)
        assertEquals("#2f80ed", loaded.color)
        assertEquals(-72.56, loaded.bounds.west, 0.0)
        assertEquals(42.67, loaded.bounds.north, 0.0)
        assertEquals(182.5, loaded.route.durationMin!!, 0.0)
        assertEquals(42.6502, loaded.route.path.points[0].lat, 0.0)
        assertEquals(-72.5301, loaded.route.path.points[0].lon, 0.0)

        val instructions = loaded.route.instructions
        assertEquals(ManeuverType.DEPART, instructions[0].type)
        assertEquals(ManeuverIcon.LEFT, instructions[1].icon)
        assertEquals("Elm St", instructions[1].streetName)
        // The sample path is shortened; indexes past its end are clamped to the last point.
        assertEquals(1, instructions[1].pathIndex)
    }

    @Test
    fun `streets feature collection is plain GeoJSON`() {
        val body = """
            {
              "type": "FeatureCollection",
              "features": [
                {
                  "type": "Feature",
                  "geometry": { "type": "LineString", "coordinates": [[-72.53, 42.65], [-72.52, 42.65]] },
                  "properties": {
                    "id": 101,
                    "name": "Elm St",
                    "route_number": 3,
                    "plowed_at": "2026-12-16T06:51:40Z"
                  }
                }
              ]
            }
        """.trimIndent()
        val feature = Json.parseToJsonElement(body).jsonObject["features"]!!.jsonArray[0].jsonObject
        assertEquals("LineString", feature["geometry"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("Elm St", feature["properties"]!!.jsonObject["name"]!!.jsonPrimitive.content)
    }

    @Test
    fun `positions request and response`() {
        val point = PositionPoint(
            lat = 42.65031,
            lon = -72.53002,
            ts = "2026-12-16T07:31:02Z",
            speedMps = 8.1,
            headingDeg = 271.0,
            accuracyM = 6.0,
            plowDown = true,
        )
        val encoded = json.encodeToString(PositionsRequest.serializer(), PositionsRequest(listOf(point)))
        val expected = """
            {
              "points": [
                {
                  "lat": 42.65031,
                  "lon": -72.53002,
                  "ts": "2026-12-16T07:31:02Z",
                  "speed_mps": 8.1,
                  "heading_deg": 271.0,
                  "accuracy_m": 6.0,
                  "plow_down": true
                }
              ]
            }
        """.trimIndent()
        assertEquals(Json.parseToJsonElement(expected), Json.parseToJsonElement(encoded))

        val sparse = json.encodeToString(
            PositionPoint.serializer(),
            PositionPoint(lat = 1.0, lon = 2.0, ts = "2026-12-16T07:31:04Z", plowDown = false),
        )
        assertFalse("optional fields are omitted, not null", sparse.contains("speed_mps"))

        val response = json.decodeFromString(
            PositionsResponse.serializer(),
            """{ "accepted": 12, "plowed": [{ "street_id": 101, "name": "Elm St" }] }""",
        )
        assertEquals(12, response.accepted)
        assertEquals(101L, response.plowed.single().streetId)
        assertEquals("Elm St", response.plowed.single().name)
    }

    @Test
    fun `error body and unknown fields`() {
        assertEquals(
            "Invalid truck or PIN",
            json.decodeFromString(ErrorDto.serializer(), """{"message": "Invalid truck or PIN"}""").message,
        )
        val future = json.decodeFromString(
            TrucksResponse.serializer(),
            """{ "town": { "name": "X", "units": "metric", "zone": "EST" }, "trucks": [], "extra": true }""",
        )
        assertEquals("metric", future.town?.units)
    }

    @Test
    fun `route colours are normalised`() {
        assertEquals("#2f80ed", RouteMapper.normalizeColor("#2F80ED"))
        assertEquals("#aabbcc", RouteMapper.normalizeColor("#abc"))
        assertEquals(DEFAULT_ROUTE_COLOR, RouteMapper.normalizeColor("blue"))
        assertEquals(DEFAULT_ROUTE_COLOR, RouteMapper.normalizeColor(null))
    }

    @Test(expected = InvalidRouteException::class)
    fun `routes with a bad coordinate are rejected`() {
        val broken = ROUTE_SAMPLE.replace("[-72.5299, 42.6507]", "[-72.5299, 142.6507]")
        RouteMapper.toLoadedRoute(json.decodeFromString(RouteResponse.serializer(), broken))
    }

    private companion object {
        const val ROUTE_SAMPLE = """
{
  "plan": { "id": 7, "name": "Winter plan v3", "published_at": "2026-12-01T15:02:11Z" },
  "truck": { "id": 1, "name": "Truck 1", "size": "large" },
  "route": {
    "id": 21,
    "number": 1,
    "color": "#2f80ed",
    "stats": {
      "duration_min": 182.5,
      "plow_km": 31.2,
      "deadhead_km": 6.4,
      "salt_kg": 4100,
      "refills": 1,
      "streets": 48
    },
    "path": [[-72.5301, 42.6502], [-72.5299, 42.6507]],
    "instructions": [
      {
        "index": 0,
        "type": "depart",
        "modifier": null,
        "text": "Leave DPW Garage heading north on Mill St, blade up",
        "name": "Mill St",
        "distance_m": 420.0,
        "plow": false,
        "path_index": 0,
        "location": [-72.5301, 42.6502],
        "street_ids": ["s12"]
      },
      {
        "index": 1,
        "type": "turn",
        "modifier": "left",
        "text": "Turn left onto Elm St and plow 0.4 mi",
        "name": "Elm St",
        "distance_m": 640.0,
        "plow": true,
        "path_index": 17,
        "location": [-72.5280, 42.6533],
        "street_ids": ["s40", "s41"]
      }
    ]
  },
  "bbox": [-72.56, 42.63, -72.50, 42.67],
  "style_url": null,
  "storm": { "id": 4, "name": "Dec 16 nor'easter", "started_at": "2026-12-16T05:10:00Z" },
  "units": "imperial"
}
"""
    }
}
