package com.jarvis.perso

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetSocketAddress
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
class GeminiTest {
    private val paths = mutableListOf<String>()
    private val bodies = mutableListOf<JSONObject>()
    private var key = ""
    private var server: HttpServer? = null
    private var time = Instant.parse("2026-12-23T18:00:00Z").toEpochMilli()

    @After fun stop() { server?.stop(0) }

    private fun gemini(vararg replies: Pair<Int, String>): Gemini {
        val queue = ArrayDeque(replies.toList())
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                paths += exchange.requestURI.toString().substringAfter("/models/")
                key = exchange.requestHeaders.getFirst("x-goog-api-key").orEmpty()
                exchange.requestBody.bufferedReader().readText().takeIf { it.isNotEmpty() }?.let { bodies += JSONObject(it) }
                val (status, body) = queue.removeFirst()
                exchange.sendResponseHeaders(status, body.toByteArray().size.toLong())
                exchange.responseBody.use { it.write(body.toByteArray()) }
            }
            start()
        }
        return Gemini({ "cle-google" }, "http://127.0.0.1:${server!!.address.port}/v1beta") { time }
    }

    private fun reply(parts: String, reason: String = "STOP") = 200 to """{"candidates":[{"finishReason":"$reason","content":{"role":"model","parts":[$parts]}}]}"""
    private fun quota(id: String, retry: String = "") = 429 to """{"error":{"code":429,"message":"quota","details":[{"violations":[{"quotaId":"$id"}]}$retry]}}"""
    private val hands = Hands { tool, input -> ToolResult("ok $tool $input") }
    private val tap = """{"functionCall":{"id":"c1","name":"tap","args":{"id":3}},"thoughtSignature":"c2lnbg=="}"""

    @Test fun `ecoute la demande, agit puis repond`() {
        val gemini = gemini(reply("""{"text":"je réfléchis","thought":true},$tap"""), reply("""{"text":"je réfléchis","thought":true},{"text":"**Discord** est ouvert."}"""))
        val used = mutableListOf<String>()
        val answer = runBlocking { gemini.ask("ouvre du score", "Il est midi.", hands = { tool, input -> used += "$tool $input"; ToolResult("écran", image = byteArrayOf(1)) }, audio = wav(FloatArray(160))) }
        assertEquals("Discord est ouvert.", answer)
        assertEquals(listOf("""tap {"id":3}"""), used)
        assertEquals("cle-google", key)
        assertEquals("gemini-flash-lite-latest:generateContent", paths[0])

        val asked = bodies[0].getJSONArray("contents").getJSONObject(0).getJSONArray("parts")
        assertEquals("audio/wav", asked.getJSONObject(0).getJSONObject("inlineData").getString("mimeType"))
        assertTrue(asked.getJSONObject(1).getString("text").contains("ouvre du score"))
        val turns = bodies[1].getJSONArray("contents")
        assertEquals(3, turns.length())
        // La signature du raisonnement est renvoyée telle quelle, et la réponse porte le même numéro que l'appel.
        assertEquals("c2lnbg==", turns.getJSONObject(1).getJSONArray("parts").getJSONObject(1).getString("thoughtSignature"))
        val back = turns.getJSONObject(2).getJSONArray("parts")
        assertEquals("c1", back.getJSONObject(0).getJSONObject("functionResponse").getString("id"))
        assertEquals("écran", back.getJSONObject(0).getJSONObject("functionResponse").getJSONObject("response").getString("result"))
        assertEquals("image/jpeg", back.getJSONObject(1).getJSONObject("inlineData").getString("mimeType"))
    }

    @Test fun `quota du jour epuise en pleine tache, un autre modele continue sans refaire`() {
        val gemini = gemini(reply(tap), quota("GenerateRequestsPerDayPerProjectPerModel-FreeTier"), reply("""{"text":"Fini."}"""), reply("""{"text":"Encore."}"""))
        assertEquals("Fini.", runBlocking { gemini.ask("x", "", hands = hands) })
        assertEquals("gemini-flash-latest:generateContent", paths[2])
        val restart = bodies[2].getJSONArray("contents")
        assertEquals(1, restart.length())
        assertTrue(restart.toString().contains("à ne pas refaire") && restart.toString().contains("tap"))
        runBlocking { gemini.ask("y", "", hands = hands) }
        assertEquals("le modèle épuisé n'est pas rappelé le même jour", "gemini-flash-latest:generateContent", paths[3])
    }

    @Test fun `plus aucun quota, Jarvis se debrouille sans l'IA jusqu'au lendemain`() {
        val spent = quota("GenerateRequestsPerDayPerProjectPerModel-FreeTier")
        val gemini = gemini(spent, spent, spent, reply("""{"text":"De retour."}"""))
        fun ask() = runBlocking { FreeFallback().answer({ gemini.ask("x", "", hands = hands) }, { "Voici." }) }
        assertTrue(ask().startsWith("Voici. J'ai utilisé toutes les demandes gratuites"))
        assertEquals(3, paths.size)
        ask(); assertEquals("aucun appel inutile", 3, paths.size)
        time = Instant.parse("2026-12-24T08:01:00Z").toEpochMilli() // Minuit passé en Californie.
        assertEquals("De retour.", ask())
    }

    @Test fun `trop de demandes par minute, passe au modele suivant`() {
        val gemini = gemini(quota("GenerateRequestsPerMinutePerProjectPerModel-FreeTier", """,{"retryDelay":"21s"}"""), reply("""{"text":"Oui."}"""))
        assertEquals("Oui.", runBlocking { gemini.ask("x", "", hands = hands) })
        assertEquals(listOf("gemini-flash-lite-latest:generateContent", "gemini-flash-latest:generateContent"), paths)
    }

    @Test fun `explique les erreurs simplement`() {
        fun problem(vararg replies: Pair<Int, String>) = assertThrows(BrainException::class.java) { runBlocking { gemini(*replies).ask("x", "", hands = hands) } }.also { stop() }
        val invalid = 400 to """{"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","details":[{"reason":"API_KEY_INVALID"}]}}"""
        assertTrue(problem(invalid).let { "n'est pas valide" in it.message!! && it.unavailable })
        assertTrue(problem(400 to """{"error":{"message":"User location is not supported for the API use."}}""").message!!.contains("ton pays"))
        assertTrue(problem(200 to """{"promptFeedback":{"blockReason":"SAFETY"}}""").message!!.contains("Je ne peux pas"))
        assertTrue(problem(reply("", "SAFETY")).message!!.contains("Je ne peux pas"))
        assertTrue(runBlocking { gemini(invalid).check("x") }!!.contains("n'est pas valide")); stop()
        assertNull(runBlocking { gemini(200 to """{"models":[]}""").check("x") })
        assertEquals("/v1beta/models?pageSize=1", paths.last())
    }

    @Test fun `une reponse ratee est redemandee`() {
        val gemini = gemini(reply("", "MALFORMED_FUNCTION_CALL"), reply("""{"text":"Voilà."}"""))
        assertEquals("Voilà.", runBlocking { gemini.ask("x", "", hands = hands) })
    }

    @Test fun `les outils ont la forme attendue par Google`() {
        val tools = (0 until Gemini.FUNCTIONS.length()).map { Gemini.FUNCTIONS.getJSONObject(it) }
        assertEquals(Brain.TOOLS.length() - 1, tools.size)
        assertFalse(tools.any { it.getString("name") == "web_search" })
        assertTrue(tools.first { it.getString("name") == "tap" }.getJSONObject("parametersJsonSchema").getJSONObject("properties").has("id"))
        assertFalse(tools.first { it.getString("name") == "observe_screen" }.has("parametersJsonSchema"))
    }
}
