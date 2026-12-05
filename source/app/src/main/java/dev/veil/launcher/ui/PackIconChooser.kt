package dev.veil.launcher.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.Text
import dev.veil.launcher.data.AppEntry
import dev.veil.launcher.data.PackArtwork
import dev.veil.launcher.data.rankIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun PackIconChooser(app: AppEntry, artwork: PackArtwork?, onPick: (String) -> Unit, onBack: () -> Unit) {
    Dialog(onDismissRequest = onBack, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.width(630.dp).height(398.dp).clip(RoundedCornerShape(18.dp))
                .background(Veil.Sheet).padding(18.dp),
        ) {
            Text("Choose icon for ${app.label}", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Veil.Text)
            Spacer(Modifier.height(10.dp))
            key(app.pkg, artwork) {
                val names by produceState<List<String>?>(null) {
                    value = withContext(Dispatchers.IO) { rankIcons(artwork?.names.orEmpty(), app.label, app.pkg) }
                }
                val icons = names
                when {
                    icons == null -> Text("Loading icons…", color = Veil.Muted)
                    icons.isEmpty() || artwork == null -> Text("No icons available", color = Veil.Muted)
                    else -> IconGrid(icons, artwork, onPick)
                }
            }
        }
    }
}

@Composable
private fun IconGrid(names: List<String>, artwork: PackArtwork, onPick: (String) -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    val first = remember { FocusRequester() }
    var initialFocus by remember { mutableStateOf(true) }
    LazyVerticalGrid(
        columns = GridCells.Fixed(6),
        contentPadding = PaddingValues(4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(names, key = { _, name -> name }) { index, name ->
            val image by produceState<ImageBitmap?>(null, artwork, name) {
                value = withContext(Dispatchers.IO) { artwork.icon(name) }
            }
            Card(
                onClick = { Sfx.select(); onPick(name) },
                modifier = Modifier.then(if (index == 0) Modifier.focusRequester(first) else Modifier).focusSound(),
                shape = CardDefaults.shape(shape),
                scale = CardDefaults.scale(focusedScale = 1f),
                border = CardDefaults.border(focusedBorder = Border(BorderStroke(2.dp, Veil.Accent), shape = shape)),
                colors = CardDefaults.colors(containerColor = Veil.Bg, focusedContainerColor = Veil.Bg),
            ) {
                Column(Modifier.fillMaxWidth().padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(39.dp), contentAlignment = Alignment.Center) {
                        image?.let {
                            Image(it, contentDescription = null, contentScale = ContentScale.Inside, modifier = Modifier.fillMaxSize())
                        }
                    }
                    Text(name.replace('_', ' '), fontSize = 10.sp, color = Veil.Text,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (index == 0 && initialFocus) LaunchedEffect(Unit) {
                first.requestFocus()
                initialFocus = false
            }
        }
    }
}
