package app.plowmap.driver.data

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException

class PlowmapApiTest {

    private lateinit var server: MockWebServer
    private lateinit var api: PlowmapApi

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        api = PlowmapApi(PlowmapApi.defaultClient(), userAgent = "PlowmapDriver/test")
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun baseUrl(prefix: String = "") = server.url(prefix).toString()

    @Test
    fun `lists trucks without a token`() = runBlocking {
        server.enqueue(json("""{"town":{"name":"Maple Falls","units":"metric"},"trucks":[{"id":1,"name":"Truck 1","size":"large"}]}"""))
        val response = api.trucks(baseUrl())
        assertEquals("Maple Falls", response.town?.name)
        assertEquals(1, response.trucks.size)

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/driver/trucks", request.path)
        assertNull(request.getHeader("Authorization"))
        assertEquals("PlowmapDriver/test", request.getHeader("User-Agent"))
    }

    @Test
    fun `logs in with truck and PIN`() = runBlocking {
        server.enqueue(json("""{"token":"pmd_abc","truck":{"id":3,"name":"Truck 3","size":"medium"},"expires_at":"2026-12-17T01:31:02Z"}"""))
        val response = api.login(baseUrl(), truckId = 3, pin = "4821")
        assertEquals("pmd_abc", response.token)

        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/driver/login", request.path)
        assertTrue(request.getHeader("Content-Type")!!.startsWith("application/json"))
        val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("3", body["truck_id"]!!.jsonPrimitive.content)
        assertEquals("4821", body["pin"]!!.jsonPrimitive.content)
    }

    @Test
    fun `wrong PIN surfaces the server message`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"message":"Invalid truck or PIN"}"""))
        try {
            api.login(baseUrl(), truckId = 3, pin = "0000")
            fail("expected ApiException")
        } catch (e: ApiException) {
            assertEquals(401, e.status)
            assertTrue(e.isUnauthorized)
            assertEquals("Invalid truck or PIN", e.message)
        }
    }

    @Test
    fun `route and streets send the bearer token and keep a path prefix`() = runBlocking {
        server.enqueue(json("""{"route":{"id":21,"path":[[-72.53,42.65],[-72.52,42.65]],"instructions":[]}}"""))
        server.enqueue(json("""{"type":"FeatureCollection","features":[]}"""))
        val base = baseUrl("/plowmap/")

        val raw = api.routeJson(base, "pmd_abc")
        assertEquals(21L, api.parseRoute(raw).route.id)
        val streets = api.streetsJson(base, "pmd_abc")
        assertTrue(streets.contains("FeatureCollection"))

        val routeRequest = server.takeRequest()
        assertEquals("/plowmap/api/driver/route", routeRequest.path)
        assertEquals("Bearer pmd_abc", routeRequest.getHeader("Authorization"))
        assertEquals("/plowmap/api/driver/streets", server.takeRequest().path)
    }

    @Test
    fun `missing route is a 404 with the server message`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"message":"No published route for this truck"}"""))
        try {
            api.routeJson(baseUrl(), "pmd_abc")
            fail("expected ApiException")
        } catch (e: ApiException) {
            assertEquals(404, e.status)
            assertEquals("No published route for this truck", e.message)
        }
    }

    @Test
    fun `posts positions in a batch`() = runBlocking {
        server.enqueue(json("""{"accepted":2,"plowed":[{"street_id":101,"name":"Elm St"}]}"""))
        val points = listOf(
            PositionPoint(lat = 42.65, lon = -72.53, ts = "2026-12-16T07:31:02Z", headingDeg = 90.0, plowDown = true),
            PositionPoint(lat = 42.66, lon = -72.53, ts = "2026-12-16T07:31:04Z", plowDown = false),
        )
        val response = api.postPositions(baseUrl(), "pmd_abc", points)
        assertEquals(2, response?.accepted)

        val request = server.takeRequest()
        assertEquals("/api/driver/positions", request.path)
        val sent = Json.parseToJsonElement(request.body.readUtf8()).jsonObject["points"]!!.jsonArray
        assertEquals(2, sent.size)
        assertEquals("true", sent[0].jsonObject["plow_down"]!!.jsonPrimitive.content)
        assertEquals(null, sent[1].jsonObject["heading_deg"])
    }

    @Test
    fun `a 2xx with an unreadable body still counts as delivered`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("OK"))
        val response = api.postPositions(baseUrl(), "pmd_abc", emptyList())
        assertNull(response)
    }

    @Test
    fun `server errors and network failures are distinguishable`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(503).setBody("busy"))
        try {
            api.trucks(baseUrl())
            fail("expected ApiException")
        } catch (e: ApiException) {
            assertEquals(503, e.status)
            assertEquals("HTTP 503", e.message)
        }

        val unreachable = baseUrl()
        server.shutdown()
        try {
            api.trucks(unreachable)
            fail("expected IOException")
        } catch (e: IOException) {
            // expected
        }
    }

    @Test
    fun `server addresses are normalised`() {
        assertEquals("http://10.0.2.2:3000", PlowmapApi.normalizeServerUrl(" http://10.0.2.2:3000/ "))
        assertEquals("http://192.168.1.20:3000", PlowmapApi.normalizeServerUrl("192.168.1.20:3000"))
        assertEquals("http://192.168.1.20", PlowmapApi.normalizeServerUrl("192.168.1.20"))
        assertEquals("http://plowmap.local", PlowmapApi.normalizeServerUrl("plowmap.local"))
        assertEquals("http://townhall", PlowmapApi.normalizeServerUrl("townhall"))
        assertEquals("https://plowmap.mytown.gov", PlowmapApi.normalizeServerUrl("plowmap.mytown.gov/"))
        assertEquals("https://example.org/plowmap", PlowmapApi.normalizeServerUrl("https://example.org/plowmap/"))
        assertEquals("", PlowmapApi.normalizeServerUrl("   "))
    }

    @Test
    fun `endpoints are built under the server address`() {
        assertEquals("http://10.0.2.2:3000/api/driver/route", PlowmapApi.endpoint("http://10.0.2.2:3000", "api/driver/route").toString())
        assertEquals("https://example.org/plowmap/api/driver/route", PlowmapApi.endpoint("https://example.org/plowmap/", "api/driver/route").toString())
    }

    @Test(expected = InvalidServerUrlException::class)
    fun `invalid server addresses are rejected`() {
        PlowmapApi.endpoint("http://", "api/driver/route")
    }

    private fun json(body: String) = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(body)
}
