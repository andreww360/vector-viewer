package com.anddesign.vectorviewer.ui.folder

import android.net.Uri
import com.anddesign.vectorviewer.data.Repos
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material3.LocalContentColor
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.filled.Star
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SortByAlpha
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import com.anddesign.vectorviewer.R
import com.anddesign.vectorviewer.format.VectorFormat
import com.anddesign.vectorviewer.ui.components.DocThumbnail
import com.anddesign.vectorviewer.ui.components.FormatBadge
import com.anddesign.vectorviewer.ui.components.BrowserItem
import com.anddesign.vectorviewer.ui.components.FileItemsView
import com.anddesign.vectorviewer.ui.components.PathBar
import com.anddesign.vectorviewer.ui.components.localPathOf
import com.anddesign.vectorviewer.ui.components.SortKey
import com.anddesign.vectorviewer.ui.components.ViewMode
import com.anddesign.vectorviewer.ui.components.ViewPrefs
import com.anddesign.vectorviewer.ui.components.ViewSortActions
import com.anddesign.vectorviewer.ui.components.rememberViewPrefs
import com.anddesign.vectorviewer.ui.components.sortItems
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import com.anddesign.vectorviewer.ui.theme.Accent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private class FolderEntry(
    val file: DocumentFile,
    val uri: Uri,
    val name: String,
    val isDir: Boolean,
    val modified: Long,
    val size: Long,
)

/** Galería de una carpeta (local o en la nube) con miniaturas, búsqueda y orden. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FolderScreen(
    treeUri: String,
    title: String,
    onOpenFile: (String) -> Unit,
    onOpenSearch: (scopeUri: String?, scopeName: String?) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val root = remember(treeUri) { DocumentFile.fromTreeUri(context, Uri.parse(treeUri)) }
    val stack = remember(treeUri) { mutableStateListOf<DocumentFile>().apply { root?.let { add(it) } } }
    val current = stack.lastOrNull()
    val (prefs, setPrefs) = rememberViewPrefs("folder", ViewPrefs(ViewMode.LARGE_ICONS, SortKey.NAME, true))
    val favoriteFolders by Repos.library.favoriteFolders.collectAsStateWithLifecycle()
    val currentUri = current?.uri?.toString()
    val isFavorite = currentUri != null && favoriteFolders.any { it.uri == currentUri }
    // Ruta legible: "Trabajos / Yamaha / YZ250 / 2024"
    val pathLabel = (listOf(title) + stack.drop(1).map { it.name ?: "?" }).joinToString(" / ")
    // Ruta completa para la barra copiable: ruta real del teléfono si se puede, o la ruta legible
    val fullPath = remember(current?.uri, pathLabel) { current?.uri?.let { localPathOf(context, it) } ?: pathLabel }
    val addedMsg = stringResource(R.string.folder_fav_added)
    val removedMsg = stringResource(R.string.folder_fav_removed)

    val entries by produceState<List<FolderEntry>?>(null, current) {
        value = null
        value = current?.let { dir ->
            withContext(Dispatchers.IO) {
                runCatching {
                    dir.listFiles().mapNotNull { f ->
                        val name = f.name ?: return@mapNotNull null
                        val isDir = f.isDirectory
                        if (!isDir && !VectorFormat.isSupportedName(name)) return@mapNotNull null
                        FolderEntry(f, f.uri, name, isDir, f.lastModified(), if (isDir) -1L else f.length())
                    }
                }.getOrDefault(emptyList())
            }
        } ?: emptyList()
    }

    fun goUp() {
        if (stack.size > 1) stack.removeAt(stack.lastIndex) else onBack()
    }
    BackHandler(enabled = stack.size > 1) { goUp() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(current?.name ?: title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (stack.size > 1) {
                            Text(
                                pathLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { goUp() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    if (current != null && currentUri != null) {
                        IconButton(onClick = {
                            Repos.library.toggleFavoriteFolder(currentUri, current.name ?: title, pathLabel)
                            Toast.makeText(context, if (isFavorite) removedMsg else addedMsg, Toast.LENGTH_SHORT).show()
                        }) {
                            Icon(
                                if (isFavorite) Icons.Filled.Star else Icons.Outlined.StarBorder,
                                contentDescription = stringResource(R.string.folder_favorite),
                                tint = if (isFavorite) Accent else LocalContentColor.current,
                            )
                        }
                    }
                    IconButton(onClick = { onOpenSearch(null, null) }) {
                        Icon(Icons.Outlined.TravelExplore, contentDescription = stringResource(R.string.search_all))
                    }
                    ViewSortActions(prefs, setPrefs, listOf(SortKey.NAME, SortKey.MODIFIED, SortKey.TYPE, SortKey.SIZE))
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            PathBar(fullPath)
            // Barra de búsqueda: abre el buscador dentro de esta carpeta (con opción de buscar en todas)
            Surface(
                onClick = { currentUri?.let { onOpenSearch(it, current?.name ?: title) } },
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Search, contentDescription = null, tint = Accent)
                    Text(
                        stringResource(R.string.search_in_folder, current?.name ?: title),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 12.dp),
                    )
                }
            }

            val list = entries
            val byKey = remember(list) { list.orEmpty().associateBy { it.uri.toString() } }
            val items = remember(list, prefs) {
                sortItems(list.orEmpty().map { BrowserItem(it.uri.toString(), it.name, it.isDir, it.uri.toString(), it.modified, it.size) }, prefs)
            }

            if (list == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else if (items.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.empty_folder), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else FileItemsView(
                items = items,
                prefs = prefs,
                onPrefsChange = setPrefs,
                onClick = { item ->
                    val e = byKey[item.key]
                    if (e != null && e.isDir) stack.add(e.file) else onOpenFile(item.uri)
                },
                showLocation = false,
            )
        }
    }
}
