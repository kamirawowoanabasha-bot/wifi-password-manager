package com.jarvis.perso

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jarvis.perso.JarvisState.Phase

/** Tout ce qui s'est dit, et un champ pour écrire quand on ne peut pas parler. */
@Composable
fun ChatPage() {
    val context = LocalContext.current
    val lines by Chat.lines.collectAsStateWithLifecycle()
    val phase by JarvisState.phase.collectAsStateWithLifecycle()
    val question by JarvisState.question.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    var asking by remember { mutableStateOf(false) }
    LaunchedEffect(lines.size, lines.lastOrNull()?.text?.length, phase) { if (lines.isNotEmpty()) list.scrollToItem(list.layoutInfo.totalItemsCount.coerceAtLeast(lines.size) - 1) }
    fun send(text: String) = JarvisService.send(context, JarvisService.ACTION_TEXT, text)

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 20.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Discussion", Modifier.weight(1f), fontFamily = TitleFont, fontWeight = FontWeight.SemiBold, fontSize = 23.sp)
            if (lines.isNotEmpty()) IconButton({ asking = true }) { Glyph(R.drawable.ic_delete, tint = MaterialTheme.colorScheme.onSurfaceVariant, about = "Effacer la discussion") }
        }
        if (lines.isEmpty()) {
            Column(Modifier.weight(1f).fillMaxWidth().padding(24.dp), Arrangement.spacedBy(12.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                Glyph(R.drawable.ic_chat, Modifier.size(44.dp))
                Strong("Vos échanges s'affichent ici")
                Text("Parle à Jarvis, ou écris-lui si tu ne peux pas parler.", fontSize = 14.sp, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                listOf("Quelle heure est-il ?", "Rappelle-moi dans 10 minutes de sortir le plat", "Que sais-tu de moi ?").forEach { SideButton(it) { send(it) } }
            }
        } else LazyColumn(Modifier.weight(1f).fillMaxWidth(), list, PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(lines, { it.id }) { Bubble(it) }
            if (question != null) item { YesNo({ JarvisService.send(context, JarvisService.ACTION_YES) }, { JarvisService.send(context, JarvisService.ACTION_NO) }) }
            else if (phase == Phase.WORKING) item { Hint("Jarvis s'en occupe…", Modifier.padding(start = 6.dp)) }
        }
        Composer(::send)
    }
    if (asking) Confirm("Effacer toute la discussion ? Ce que Jarvis a retenu dans sa mémoire est gardé.", "Effacer") { if (it) Chat.clear(); asking = false }
}

@Composable
private fun Bubble(line: Chat.Line) {
    val scheme = MaterialTheme.colorScheme
    if (line.who == Chat.Who.STEP) {
        Row(Modifier.padding(start = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(scheme.primary.copy(alpha = 0.7f)))
            Text(line.text, fontSize = 13.sp, color = scheme.onSurfaceVariant)
        }
        return
    }
    val mine = line.who == Chat.Who.ME
    val shape = RoundedCornerShape(20.dp, 20.dp, if (mine) 6.dp else 20.dp, if (mine) 20.dp else 6.dp)
    Box(Modifier.fillMaxWidth(), if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Box(Modifier.widthIn(max = 320.dp).clip(shape).background(if (mine) scheme.primaryContainer else scheme.surface).border(1.dp, if (mine) scheme.primary.copy(alpha = 0.35f) else scheme.outlineVariant, shape).padding(horizontal = 15.dp, vertical = 10.dp)) {
            SelectionContainer { Text(line.text, fontSize = 16.sp, lineHeight = 22.sp, textAlign = TextAlign.Start) }
        }
    }
}

@Composable
private fun Composer(send: (String) -> Unit) {
    val context = LocalContext.current
    var text by rememberSaveable { mutableStateOf("") }
    fun go() { if (text.isNotBlank()) { send(text.trim()); text = "" } }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        OutlinedTextField(
            text, { text = it }, Modifier.weight(1f), placeholder = { Text("Écris à Jarvis") }, shape = RoundedCornerShape(26.dp), maxLines = 4,
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { go() }),
        )
        FilledIconButton({ if (text.isBlank()) JarvisService.send(context, JarvisService.ACTION_LISTEN) else go() }, Modifier.size(52.dp)) {
            Glyph(if (text.isBlank()) R.drawable.ic_mic else R.drawable.ic_send, tint = MaterialTheme.colorScheme.onPrimary, about = if (text.isBlank()) "Parler" else "Envoyer")
        }
    }
}
