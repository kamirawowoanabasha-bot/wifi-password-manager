package com.jarvis.perso

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetSocketAddress

@RunWith(RobolectricTestRunner::class)
class BrainTest {
    private val requests = mutableListOf<JSONObject>()
    private val headers = mutableListOf<Map<String, List<String>>>()
    private var server: HttpServer? = null

    @After fun stop() { server?.stop(0) }

    private fun brain(vararg replies: Pair<Int, String>, key: String? = "sk-ant-test"): Brain {
        val queue = ArrayDeque(replies.toList())
        val http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/v1/messages") { exchange ->
                requests += JSONObject(exchange.requestBody.bufferedReader().readText())
                headers += exchange.requestHeaders.toMap()
                val (status, body) = queue.removeFirst()
                exchange.sendResponseHeaders(status, body.toByteArray().size.toLong())
                exchange.responseBody.use { it.write(body.toByteArray()) }
            }
            start()
        }
        server = http
        return Brain({ key }, "http://127.0.0.1:${http.address.port}/v1/messages")
    }

    private fun reply(stop: String, vararg blocks: String) = 200 to """{"id":"m","stop_reason":"$stop","content":[${blocks.joinToString(",")}]}"""
    private val hands = Hands { tool, input -> ToolResult("ok $tool $input") }

    @Test fun `enchaine les outils puis repond`() {
        val thinking = """{"type":"thinking","thinking":"","signature":"abc/def=="}"""
        val brain = brain(
            reply("tool_use", thinking, """{"type":"tool_use","id":"t1","name":"open_app","input":{"name":"WhatsApp"}}""", """{"type":"tool_use","id":"t2","name":"tap","input":{"id":3}}"""),
            reply("end_turn", """{"type":"text","text":"**C'est** ouvert."}"""),
        )
        val used = mutableListOf<String>()
        val answer = runBlocking { brain.ask("ouvre WhatsApp", "Contexte", hands = { tool, input -> used += "$tool $input"; ToolResult("écran", isError = tool == "tap") }) }
        assertEquals("C'est ouvert.", answer)
        assertEquals(listOf("""open_app {"name":"WhatsApp"}""", """tap {"id":3}"""), used)

        val (first, second) = requests
        assertEquals("claude-opus-5-6", first.getString("model"))
        assertEquals("low", first.getJSONObject("output_config").getString("effort"))
        assertEquals(listOf("2026-10-21"), headers[0].entries.first { it.key.equals("anthropic-version", true) }.value)
        val messages = second.getJSONArray("messages")
        assertEquals(3, messages.length())
        // L'historique est complété sans être modifié, raisonnement compris.
        assertEquals(first.getJSONArray("messages").getJSONObject(0).toString(), messages.getJSONObject(0).toString())
        assertEquals(JSONObject(thinking).toString(), messages.getJSONObject(1).getJSONArray("content").getJSONObject(0).toString())
        val results: JSONArray = messages.getJSONObject(2).getJSONArray("content")
        assertEquals(listOf("t1", "t2"), (0..1).map { results.getJSONObject(it).getString("tool_use_id") })
        assertEquals(listOf(false, true), (0..1).map { results.getJSONObject(it).getBoolean("is_error") })
    }

    @Test fun `envoie la photo avant la question`() {
        val brain = brain(reply("end_turn", """{"type":"text","text":"Une tasse."}"""))
        assertEquals("Une tasse.", runBlocking { brain.ask("c'est quoi", "", byteArrayOf(1, 2, 3), hands) })
        val content = requests[0].getJSONArray("messages").getJSONObject(0).getJSONArray("content")
        assertEquals("image", content.getJSONObject(0).getString("type")); assertEquals("AQID", content.getJSONObject(0).getJSONObject("source").getString("data"))
    }

    @Test fun `reprend apres une pause et une surcharge`() {
        val brain = brain(529 to "{}", reply("pause_turn", """{"type":"text","text":"Je cherche"}"""), reply("end_turn", """{"type":"text","text":"Il fera beau."}"""))
        assertEquals("Il fera beau.", runBlocking { brain.ask("météo", "", hands = hands) })
        assertEquals("assistant", requests.last().getJSONArray("messages").getJSONObject(1).getString("role"))
    }

    @Test fun `explique les erreurs simplement`() {
        fun message(vararg replies: Pair<Int, String>, key: String? = "sk") = assertThrows(BrainException::class.java) { runBlocking { brain(*replies, key = key).ask("x", "", hands = hands) } }.message!!.also { stop() }
        assertTrue(message(401 to """{"error":{"message":"invalid x-api-key"}}""").contains("n'est pas valide"))
        assertTrue(message(400 to """{"error":{"message":"Your credit balance is too low"}}""").contains("pas de crédit"))
        assertTrue(message(reply("refusal")).contains("Je ne peux pas"))
        assertTrue(message(key = null).contains("clé"))
    }

    @Test fun `sans credit, continue en mode gratuit et ne le dit qu'une fois`() {
        val noCredit = 400 to """{"error":{"message":"Your credit balance is too low to access the Anthropic API."}}"""
        val brain = brain(noCredit, noCredit, reply("end_turn", """{"type":"text","text":"Bonjour."}"""), noCredit)
        val fallback = FreeFallback()
        fun ask() = runBlocking { fallback.answer({ brain.ask("météo", "", hands = hands) }, { "Voici ce que je trouve." }) }
        assertEquals("Voici ce que je trouve. Le compte de ta clé d'IA n'a pas de crédit. Tu peux en ajouter depuis l'application Jarvis. En attendant, je continue en mode gratuit.", ask())
        assertEquals("Voici ce que je trouve.", ask())
        assertEquals("dès que le crédit revient, l'IA est réutilisée", "Bonjour.", ask())
        assertTrue(ask().contains("pas de crédit"))
    }

    @Test fun `si le credit s'epuise en pleine tache, ne recommence pas autrement`() {
        val brain = brain(
            reply("tool_use", """{"type":"tool_use","id":"t1","name":"tap","input":{"id":3}}"""),
            400 to """{"error":{"message":"Your credit balance is too low"}}""",
        )
        var free = false
        assertThrows(BrainException::class.java) { runBlocking { FreeFallback().answer({ brain.ask("x", "", hands = hands) }, { free = true; "" }) } }
        assertEquals(false, free)
    }

    @Test fun `les outils sont bien formes`() {
        val names = (0 until Brain.TOOLS.length()).map { Brain.TOOLS.getJSONObject(it) }
        assertEquals(names.size, names.map { it.getString("name") }.toSet().size)
        names.filter { it.has("input_schema") }.forEach { tool ->
            val schema = tool.getJSONObject("input_schema")
            val required = schema.getJSONArray("required")
            (0 until required.length()).forEach { assertTrue(schema.getJSONObject("properties").has(required.getString(it))) }
        }
    }
}
