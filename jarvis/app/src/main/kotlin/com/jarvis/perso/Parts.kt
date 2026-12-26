package com.jarvis.perso

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Corner = RoundedCornerShape(20.dp)

@Composable
fun Glyph(@DrawableRes icon: Int, modifier: Modifier = Modifier, tint: Color = MaterialTheme.colorScheme.primary, about: String? = null) =
    Icon(painterResource(icon), about, modifier.size(24.dp), tint)

@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxWidth().clip(Corner).background(MaterialTheme.colorScheme.surface).border(1.dp, MaterialTheme.colorScheme.outlineVariant, Corner).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp), content = content,
)

@Composable
fun Heading(text: String, modifier: Modifier = Modifier) = Text(text, modifier.fillMaxWidth().padding(top = 8.dp), fontFamily = TitleFont, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)

@Composable
fun Strong(text: String, modifier: Modifier = Modifier) = Text(text, modifier, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)

@Composable
fun Hint(text: String, modifier: Modifier = Modifier) = Text(text, modifier, fontSize = 14.sp, lineHeight = 20.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Une page des réglages : titre, retour, et un contenu qui défile. */
@Composable
fun Page(title: String, onBack: (() -> Unit)?, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxSize()) {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconButton(onBack) { Glyph(R.drawable.ic_back, tint = MaterialTheme.colorScheme.onBackground, about = "Retour") }
        Text(title, Modifier.padding(start = if (onBack == null) 14.dp else 4.dp), fontFamily = TitleFont, fontWeight = FontWeight.SemiBold, fontSize = 23.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 18.dp, end = 18.dp, bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

@Composable
fun Toggle(title: String, about: String?, on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().toggleable(on, enabled, Role.Switch, onValueChange = onChange), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) { Strong(title); about?.let { Hint(it) } }
        Switch(on, onCheckedChange = null, enabled = enabled)
    }

/** Un choix parmi quelques-uns. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> Choices(options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    options.forEach { (value, label) ->
        val on = value == selected
        val color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        Text(
            label,
            Modifier.clip(CircleShape).background(if (on) MaterialTheme.colorScheme.primaryContainer else Color.Transparent).border(BorderStroke(1.dp, color), CircleShape)
                .selectable(on, role = Role.RadioButton) { onPick(value) }.padding(horizontal = 16.dp, vertical = 11.dp),
            color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

/** Une ligne de liste, avec une action et une corbeille. */
@Composable
fun Item(title: String, about: String? = null, @DrawableRes icon: Int? = null, onClick: (() -> Unit)? = null, onDelete: (() -> Unit)? = null) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 6.dp),
    Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
) {
    icon?.let { Glyph(it) }
    Column(Modifier.weight(1f)) { Text(title, fontSize = 16.sp); about?.let { Hint(it) } }
    onDelete?.let { IconButton(it) { Glyph(R.drawable.ic_delete, tint = MaterialTheme.colorScheme.onSurfaceVariant, about = "Supprimer $title") } }
}

@Composable
fun MainButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) = Button(onClick, modifier, enabled) { Text(text, fontWeight = FontWeight.SemiBold) }

@Composable
fun SideButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) = OutlinedButton(onClick, modifier) { Text(text) }

@Composable
fun YesNo(onYes: () -> Unit, onNo: () -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    MainButton("Oui", onClick = onYes)
    SideButton("Non", onClick = onNo)
}

@Composable
fun Confirm(question: String, action: String, onDone: (Boolean) -> Unit) = AlertDialog(
    onDismissRequest = { onDone(false) }, text = { Text(question, fontSize = 16.sp) },
    confirmButton = { TextButton({ onDone(true) }) { Text(action) } }, dismissButton = { TextButton({ onDone(false) }) { Text("Annuler") } },
)

/** Bouton rond de l'accueil. */
@Composable
fun RoundAction(@DrawableRes icon: Int, label: String, on: Boolean = false, onClick: () -> Unit) = Column(
    Modifier.clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 8.dp, vertical = 6.dp),
    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
) {
    val scheme = MaterialTheme.colorScheme
    Box(Modifier.size(56.dp).clip(CircleShape).background(if (on) scheme.primary else scheme.surfaceContainerHigh).border(1.dp, if (on) scheme.primary else scheme.outline, CircleShape), Alignment.Center) {
        Glyph(icon, tint = if (on) scheme.onPrimary else scheme.primary)
    }
    Text(label, fontSize = 13.sp, color = scheme.onSurfaceVariant)
}
