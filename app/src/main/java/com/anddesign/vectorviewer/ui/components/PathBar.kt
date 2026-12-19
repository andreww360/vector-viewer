package com.anddesign.vectorviewer.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.anddesign.vectorviewer.R
import com.anddesign.vectorviewer.ui.theme.Accent

/**
 * Barra con la ruta completa de la carpeta actual: se puede seleccionar el texto
 * y el botón la copia al portapapeles.
 */
@Composable
fun PathBar(path: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val copied = stringResource(R.string.path_copied)
    val scroll = rememberScrollState()
    // Muestra el final de la ruta (la carpeta actual) cuando es más larga que la pantalla
    LaunchedEffect(path, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 12.dp)) {
            Icon(Icons.Outlined.FolderOpen, contentDescription = null, tint = Accent, modifier = Modifier.size(18.dp))
            SelectionContainer(Modifier.weight(1f).padding(start = 8.dp)) {
                Text(
                    path,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.horizontalScroll(scroll),
                )
            }
            IconButton(onClick = {
                copyToClipboard(context, path)
                Toast.makeText(context, copied, Toast.LENGTH_SHORT).show()
            }) {
                Icon(Icons.Outlined.ContentCopy, contentDescription = stringResource(R.string.path_copy), modifier = Modifier.size(20.dp))
            }
        }
    }
}

fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("path", text))
}

/**
 * Ruta real de una carpeta del teléfono a partir de su URI del selector de Android
 * ("primary:Download/Kits" → "/storage/emulated/0/Download/Kits").
 * Devuelve null si el proveedor no es el almacenamiento local (Drive, Dropbox…).
 */
fun localPathOf(context: Context, uri: Uri): String? = try {
    if (uri.authority != "com.android.externalstorage.documents") null
    else {
        val id = if (DocumentsContract.isDocumentUri(context, uri)) DocumentsContract.getDocumentId(uri)
        else DocumentsContract.getTreeDocumentId(uri)
        val volume = id.substringBefore(':')
        val rel = id.substringAfter(':', "").trim('/')
        val base = when {
            volume.equals("primary", ignoreCase = true) -> "/storage/emulated/0"
            volume.equals("home", ignoreCase = true) -> "/storage/emulated/0/Documents"
            else -> "/storage/$volume"
        }
        if (rel.isEmpty()) base else "$base/$rel"
    }
} catch (e: Exception) {
    null
}

/**
 * Ruta completa del archivo abierto: ruta real del teléfono, "OneDrive/Carpeta/archivo.ai"
 * o "\\servidor\compartida\archivo.ai". Si el origen no da ruta (Drive, WhatsApp…), el nombre.
 */
suspend fun filePathOf(context: Context, uri: Uri, name: String): String {
    localPathOf(context, uri)?.let { return it }
    try {
        if (uri.scheme == com.anddesign.vectorviewer.data.OneDrive.SCHEME) {
            val id = com.anddesign.vectorviewer.data.OneDrive.itemIdFromUri(uri)
            if (id != null) {
                val chain = com.anddesign.vectorviewer.data.OneDrive.ancestors(context, id)
                if (chain.isNotEmpty()) return (listOf("OneDrive") + chain.map { it.second }).joinToString("/")
            }
            return "OneDrive/$name"
        }
        if (uri.scheme == com.anddesign.vectorviewer.data.NetworkShares.SCHEME) {
            val (serverId, path) = com.anddesign.vectorviewer.data.NetworkShares.parse(uri) ?: return name
            val unc = com.anddesign.vectorviewer.data.NetworkShares.server(serverId)?.unc ?: return name
            return unc + "\\" + path.trim('/').replace('/', '\\')
        }
        if (uri.scheme == "file") uri.path?.let { return it }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        // sin ruta: se muestra el nombre
    }
    return name
}
