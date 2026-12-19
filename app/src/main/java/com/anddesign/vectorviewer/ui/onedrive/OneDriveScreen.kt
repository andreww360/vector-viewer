package com.anddesign.vectorviewer.ui.onedrive

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.text.format.DateUtils
import android.util.LruCache
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anddesign.vectorviewer.R
import com.anddesign.vectorviewer.data.OneDrive
import com.anddesign.vectorviewer.data.OneDriveCatalog
import com.anddesign.vectorviewer.data.Repos
import com.anddesign.vectorviewer.format.VectorFormat
import com.anddesign.vectorviewer.ui.components.BrowserItem
import com.anddesign.vectorviewer.ui.components.FileItemsView
import com.anddesign.vectorviewer.ui.components.PathBar
import com.anddesign.vectorviewer.ui.components.SortKey
import com.anddesign.vectorviewer.ui.components.ViewMode
import com.anddesign.vectorviewer.ui.components.ViewPrefs
import com.anddesign.vectorviewer.ui.components.ViewSortActions
import com.anddesign.vectorviewer.ui.components.rememberViewPrefs
import com.anddesign.vectorviewer.ui.components.sortItems
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import com.anddesign.vectorviewer.ui.theme.Accent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URL

private data class Crumb(val id: String, val name: String)

/** OneDrive dentro de la app: carpetas, favoritas, búsqueda en la carpeta o en todo OneDrive, vistas y orden como en Windows. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OneDriveScreen(folderId: String, title: String, onOpenFile: (String) -> Unit, onOpenSearch: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val rootName = stringResource(R.string.onedrive_root)
    val stack = remember(folderId) { mutableStateListOf(Crumb(folderId, title.ifBlank { rootName })) }
    val current = stack.last()
    val navScope = androidx.compose.runtime.rememberCoroutineScope()

    /** Abre una carpeta encontrada en la búsqueda armando la ruta completa, para que "atrás" suba de a un nivel. */
    fun openFound(id: String, name: String) {
        navScope.launch {
            val chain = runCatching { OneDrive.ancestors(context, id) }.getOrDefault(emptyList())
                .ifEmpty { listOf(Pair(id, name)) }
            val here = chain.indexOfFirst { it.first == current.id }
            val base = chain.indexOfFirst { it.first == stack.first().id }
            when {
                here >= 0 -> chain.drop(here + 1).forEach { stack.add(Crumb(it.first, it.second)) }
                base >= 0 -> { while (stack.size > 1) stack.removeAt(stack.lastIndex); chain.drop(base + 1).forEach { stack.add(Crumb(it.first, it.second)) } }
                stack.first().id == "root" -> { while (stack.size > 1) stack.removeAt(stack.lastIndex); chain.forEach { stack.add(Crumb(it.first, it.second)) } }
                else -> stack.add(Crumb(id, name))
            }
        }
    }
    var query by rememberSaveable { mutableStateOf("") }
    var reload by remember { mutableStateOf(0) }
    var inFolder by rememberSaveable { mutableStateOf(true) }
    var moreMenu by remember { mutableStateOf(false) }
    val (prefs, setPrefs) = rememberViewPrefs("onedrive", ViewPrefs(ViewMode.LARGE_ICONS, SortKey.NAME, true))
    val atRoot = current.id == "root"
    val catalog by OneDriveCatalog.status.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(Unit) { OneDriveCatalog.ensureFresh(context) }
    val account by OneDrive.account.collectAsStateWithLifecycle()
    val favorites by Repos.library.favoriteFolders.collectAsStateWithLifecycle()
    val folderUri = "${OneDrive.SCHEME}://folder/${current.id}"
    val isFavorite = favorites.any { it.uri == folderUri }
    val pathLabel = (listOf("OneDrive") + stack.map { it.name }.filter { it != rootName }).joinToString(" / ")
    // Ruta completa desde la raíz de OneDrive (aunque se haya entrado por una favorita o una búsqueda)
    val fullPath by produceState("OneDrive/" + stack.map { it.name }.filter { it != rootName }.joinToString("/"), current.id) {
        if (current.id == "root") { value = "OneDrive"; return@produceState }
        try {
            val chain = OneDrive.ancestors(context, current.id)
            if (chain.isNotEmpty()) value = (listOf("OneDrive") + chain.map { it.second }).joinToString("/")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // se queda con la ruta armada desde la navegación
        }
    }
    val addedMsg = stringResource(R.string.folder_fav_added)
    val removedMsg = stringResource(R.string.folder_fav_removed)

    // Estado: null = cargando
    val result by produceState<Result<List<OneDrive.Item>>?>(null, current.id, query, reload, inFolder, catalog.ready) {
        value = null
        val q = query.trim()
        value = resultOf {
            if (q.length >= 2) {
                delay(350) // espera a que termine de escribir
                OneDrive.search(context, q, if (inFolder && !atRoot) current.id else null)
            } else {
                OneDrive.children(context, current.id)
            }
        }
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
                        Text(current.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            account?.email?.ifBlank { null } ?: pathLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { goUp() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    IconButton(onClick = {
                        Repos.library.toggleFavoriteFolder(folderUri, current.name, pathLabel)
                        Toast.makeText(context, if (isFavorite) removedMsg else addedMsg, Toast.LENGTH_SHORT).show()
                    }) {
                        Icon(
                            if (isFavorite) Icons.Filled.Star else Icons.Outlined.StarBorder,
                            contentDescription = stringResource(R.string.folder_favorite),
                            tint = if (isFavorite) Accent else LocalContentColor.current,
                        )
                    }
                    ViewSortActions(
                        prefs, setPrefs,
                        if (query.isNotBlank()) SortKey.entries else listOf(SortKey.NAME, SortKey.MODIFIED, SortKey.TYPE, SortKey.SIZE),
                    )
                    Box {
                        IconButton(onClick = { moreMenu = true }) { Icon(Icons.Outlined.MoreVert, contentDescription = null) }
                        DropdownMenu(expanded = moreMenu, onDismissRequest = { moreMenu = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.search_all)) },
                                leadingIcon = { Icon(Icons.Outlined.TravelExplore, contentDescription = null) },
                                onClick = { moreMenu = false; onOpenSearch() },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.onedrive_sign_out)) },
                                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.Logout, contentDescription = null) },
                                onClick = { moreMenu = false; OneDrive.signOut(context); onBack() },
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            PathBar(fullPath)
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.clear)) }
                    }
                },
                placeholder = {
                    Text(
                        if (inFolder && !atRoot) stringResource(R.string.search_in_folder, current.name) else stringResource(R.string.onedrive_search_hint),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )

            // Alcance de la búsqueda: esta carpeta (con subcarpetas) o todo el OneDrive
            if (!atRoot) {
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = inFolder,
                        onClick = { inFolder = true },
                        leadingIcon = { Icon(Icons.Outlined.Folder, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        label = { Text(stringResource(R.string.scope_this_folder, current.name), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    FilterChip(
                        selected = !inFolder,
                        onClick = { inFolder = false },
                        leadingIcon = { Icon(Icons.Outlined.Cloud, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        label = { Text(stringResource(R.string.scope_all_onedrive), maxLines = 1) },
                    )
                }
            }

            // Estado del catálogo de búsqueda
            if (catalog.syncing && !catalog.ready) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(
                        stringResource(R.string.catalog_building, catalog.count),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            } else if (query.isNotBlank() && catalog.ready) {
                Text(
                    stringResource(
                        R.string.catalog_status, catalog.count,
                        android.text.format.DateUtils.getRelativeTimeSpanString(catalog.updatedAt).toString(),
                    ) + if (catalog.syncing) " · " + stringResource(R.string.catalog_updating) else "",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }

            val r = result
            val items = r?.getOrNull()
            when {
                r == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                r.isFailure -> Column(
                    Modifier.fillMaxSize().padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        r.exceptionOrNull()?.message ?: stringResource(R.string.onedrive_error),
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    androidx.compose.material3.TextButton(onClick = { reload++ }) { Text(stringResource(R.string.retry)) }
                }
                items.isNullOrEmpty() -> Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                    Text(
                        if (query.isBlank()) stringResource(R.string.empty_folder) else stringResource(R.string.no_results, query),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
                else -> {
                    val searching = query.trim().length >= 2
                    val byId = items.associateBy { it.id }
                    val list = sortItems(
                        items.map {
                            BrowserItem(
                                it.id, it.name, it.isFolder, if (it.isFolder) it.folderUri else it.fileUri, it.modified,
                                if (it.isFolder) -1L else it.size,
                                if (searching) listOf("OneDrive", it.path).filter { p -> p.isNotBlank() }.joinToString(" / ") else "",
                                thumbUrl = it.thumbnailUrl,
                            )
                        },
                        if (!searching && (prefs.sort == SortKey.RELEVANCE || prefs.sort == SortKey.LOCATION)) prefs.copy(sort = SortKey.NAME) else prefs,
                    )
                    FileItemsView(
                        items = list,
                        prefs = prefs,
                        onPrefsChange = setPrefs,
                        showLocation = searching,
                        onClick = { b ->
                            val item = byId[b.key]
                            if (item != null && item.isFolder) {
                                query = ""
                                openFound(item.id, item.name)
                            } else if (item != null) onOpenFile(item.fileUri)
                        },
                    )
                }
            }
        }
    }
}

/** Como runCatching, pero deja pasar la cancelación (al escribir otra letra la búsqueda anterior se cancela). */
private suspend inline fun <T> resultOf(crossinline block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (e: kotlin.coroutines.cancellation.CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}
