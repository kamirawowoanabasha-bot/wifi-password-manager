package com.jarvis.perso

import android.util.Base64
import android.util.Log
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.Instant
import java.time.ZoneId

/**
 * Boucle d'agent sur l'API Gemini de Google, utilisable gratuitement avec un quota par jour et par modèle.
 * Quand un modèle a épuisé le sien, Jarvis passe au suivant.
 */
class Gemini(
    private val apiKey: () -> String?,
    private val base: String = "https://generativelanguage.googleapis.com/v1beta",
    private val now: () -> Long = System::currentTimeMillis,
) : Ai {
    /** Modèles à laisser tranquilles jusqu'à une certaine heure. */
    private val resting = mutableMapOf<String, Long>()

    private class Busy : Exception()

    override suspend fun ask(request: String, context: String, image: ByteArray?, hands: Hands, audio: ByteArray?): String {
        val key = apiKey()?.takeIf { it.isNotBlank() } ?: throw BrainException("Il me faut une clé d'IA pour ça. Elle est gratuite, tout est expliqué dans l'application Jarvis.", unavailable = true)
        val done = mutableListOf<String>()
        fun opening(): JSONArray {
            val parts = JSONArray()
            image?.let { parts.put(media("image/jpeg", it)) }
            audio?.let { parts.put(media("audio/wav", it)) }
            val heard = if (audio != null) "Demande : écoute l'enregistrement joint. Transcription automatique, souvent fausse : $request" else "Demande : $request"
            val before = if (done.isEmpty()) "" else "\n\nÉtapes déjà faites sur le téléphone, à ne pas refaire :\n${done.joinToString("\n")}\nRegarde l'écran puis continue."
            parts.put(text("$context\n\n$heard$before"))
            return JSONArray().put(JSONObject().put("role", "user").put("parts", parts))
        }

        var model = free(done.isEmpty())
        var contents = opening()
        var odd = 0
        repeat(MAX_STEPS) {
            val response = try {
                send(key, model, contents, started = done.isNotEmpty())
            } catch (_: Busy) {
                val next = free(done.isEmpty())
                // Le raisonnement signé d'un modèle n'est pas relu par un autre : on lui résume ce qui est fait.
                if (next != model) { model = next; contents = opening() }
                return@repeat
            }
            val candidate = response.optJSONArray("candidates")?.optJSONObject(0)
            val reason = candidate?.optString("finishReason").orEmpty()
            if (candidate == null || reason in REFUSALS) throw BrainException("Je ne peux pas t'aider pour cette demande.")
            val content = candidate.optJSONObject("content")
            val parts = content?.optJSONArray("parts") ?: JSONArray()
            val calls = (0 until parts.length()).mapNotNull { parts.getJSONObject(it).optJSONObject("functionCall") }
            if (calls.isEmpty()) {
                val answer = (0 until parts.length()).map { parts.getJSONObject(it) }.filter { !it.optBoolean("thought") }.joinToString("") { it.optString("text") }
                if (answer.isNotBlank()) return spoken(answer)
                if (reason == "STOP" && done.isNotEmpty()) return "C'est fait."
                Log.w("Jarvis", "Réponse vide : $reason")
                if (++odd > 2) throw BrainException("L'IA s'est arrêtée avant la fin. Réessaie.")
                return@repeat
            }
            contents.put(content!!.put("role", "model")) // Renvoyé tel quel : l'API exige ses signatures.
            val results = JSONArray()
            val pictures = mutableListOf<JSONObject>()
            for (call in calls) {
                val name = call.getString("name")
                val input = call.optJSONObject("args") ?: JSONObject()
                val result = hands.run(name, input)
                done += "- $name $input${if (result.isError) " (a échoué)" else ""}"
                val reply = JSONObject().put("name", name).put("response", JSONObject().put(if (result.isError) "error" else "result", result.text))
                call.optString("id").takeIf { it.isNotEmpty() }?.let { reply.put("id", it) }
                results.put(JSONObject().put("functionResponse", reply))
                result.image?.let { pictures += media("image/jpeg", it) }
            }
            pictures.forEach(results::put)
            contents.put(JSONObject().put("role", "user").put("parts", results))
        }
        return "J'ai fait beaucoup d'étapes sans finir, alors je m'arrête là. Dis-moi comment continuer."
    }

    /** Premier modèle disponible, en patientant un peu s'ils sont tous occupés. */
    private suspend fun free(nothingDone: Boolean): String {
        MODELS.firstOrNull { (resting[it] ?: 0) <= now() }?.let { return it }
        val soonest = MODELS.minBy { resting.getValue(it) }
        val wait = resting.getValue(soonest) - now()
        if (wait <= PATIENCE_MS) { delay(wait); resting.remove(soonest); return soonest }
        throw BrainException(
            if (wait > 3_600_000) "J'ai utilisé toutes les demandes gratuites d'aujourd'hui. L'IA revient demain matin."
            else "L'IA gratuite est très demandée en ce moment. Réessaie dans quelques minutes.",
            unavailable = nothingDone,
        )
    }

    private suspend fun send(key: String, model: String, contents: JSONArray, started: Boolean): JSONObject {
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(text(SYSTEM))))
            .put("contents", contents)
            .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", FUNCTIONS)))
            .put("generationConfig", JSONObject().put("maxOutputTokens", 8_192))
            .toString()
        var attempt = 0
        while (true) {
            val (status, reply) = try {
                http("$base/models/$model:generateContent", mapOf("x-goog-api-key" to key), body, 60_000)
            } catch (e: IOException) {
                if (attempt++ < 1) { delay(800); continue }
                throw BrainException("Je n'arrive pas à joindre l'IA. Vérifie ta connexion Internet.", unavailable = !started)
            }
            if (status == 200) return JSONObject(reply)
            Log.e("Jarvis", "Erreur de l'IA $status ($model) : ${reply.take(500)}")
            when (status) {
                404 -> { resting[model] = now() + DAY_MS; throw Busy() }
                429 -> { resting[model] = quotaReturns(reply); throw Busy() }
                in 500..599 -> { if (attempt++ < 1) { delay(1_200); continue }; resting[model] = now() + 60_000; throw Busy() }
            }
            throw BrainException(explain(status, reply), unavailable = !started)
        }
    }

    /** Google dit quand réessayer. Le quota du jour, lui, revient à minuit en Californie. */
    private fun quotaReturns(reply: String): Long {
        if ("PerDay" in reply) return Instant.ofEpochMilli(now()).atZone(PACIFIC).toLocalDate().plusDays(1).atStartOfDay(PACIFIC).toInstant().toEpochMilli()
        val seconds = Regex("\"retryDelay\"\\s*:\\s*\"(\\d+)").find(reply)?.groupValues?.get(1)?.toLong() ?: 30
        return now() + (seconds + 1) * 1_000
    }

    /** Vérifie la clé sans rien dépenser. Renvoie null si tout va bien, sinon l'explication. */
    suspend fun check(key: String): String? = try {
        val (status, reply) = http("$base/models?pageSize=1", mapOf("x-goog-api-key" to key), null, 15_000)
        if (status == 200) null else explain(status, reply)
    } catch (_: IOException) {
        "Pas de connexion Internet. Réessaie."
    }

    private fun explain(status: Int, reply: String): String {
        val message = runCatching { JSONObject(reply).getJSONObject("error").getString("message") }.getOrDefault(reply.take(200))
        return when {
            "API_KEY_INVALID" in reply || "API key not valid" in message || status == 401 -> "Ta clé d'IA n'est pas valide. Vérifie-la dans l'application Jarvis."
            "location is not supported" in message -> "Google ne propose pas son IA gratuite dans ton pays."
            status == 403 -> "Google refuse ta clé d'IA. Crée-en une nouvelle depuis l'application Jarvis."
            else -> "L'IA a refusé la demande : ${message.take(150)}"
        }
    }

    private fun text(value: String) = JSONObject().put("text", value)
    private fun media(type: String, data: ByteArray) =
        JSONObject().put("inlineData", JSONObject().put("mimeType", type).put("data", Base64.encodeToString(data, Base64.NO_WRAP)))

    companion object {
        /** Le modèle que Google conseille en gratuit d'abord ; quand son quota est fini, les autres prennent la suite. */
        val MODELS = listOf("gemini-helium", "gemini-flash-latest", "gemini-flash-lite-latest", "gemini-4-hydrogen")
        private const val MAX_STEPS = 30
        private const val PATIENCE_MS = 35_000L
        private const val DAY_MS = 86_400_000L
        private val PACIFIC = ZoneId.of("America/Los_Angeles")
        private val REFUSALS = setOf("SAFETY", "PROHIBITED_CONTENT", "BLOCKLIST", "SPII", "RECITATION")

        private val SYSTEM = AGENT_RULES + "\n" + """
            Quand un enregistrement est joint, fie-toi à ce que tu entends plutôt qu'à la transcription.
            Le nombre d'étapes est limité : va au plus court.
            Pour une information récente (météo, actualité, horaires), utilise phone_command « cherche … », puis lis le résultat avec observe_screen.
        """.trimIndent()

        /** Les mêmes outils que pour Claude, sauf la recherche web qui tourne sur ses serveurs. */
        val FUNCTIONS: JSONArray = JSONArray().also { list ->
            for (i in 0 until Brain.TOOLS.length()) {
                val tool = Brain.TOOLS.getJSONObject(i)
                val schema = tool.optJSONObject("input_schema") ?: continue
                val function = JSONObject().put("name", tool.getString("name")).put("description", tool.getString("description"))
                if (schema.getJSONObject("properties").length() > 0) function.put("parametersJsonSchema", schema)
                list.put(function)
            }
        }
    }
}
