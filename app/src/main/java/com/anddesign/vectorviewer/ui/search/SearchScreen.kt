package com.anddesign.vectorviewer.ui.search

import android.content.Intent
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anddesign.vectorviewer.R
import com.anddesign.vectorviewer.data.FileIndex
import com.anddesign.vectorviewer.data.IndexedFile
import com.anddesign.vectorviewer.data.OneDrive
import com.anddesign.vectorviewer.data.Repos
import com.anddesign.vectorviewer.format.VectorFormat
import com.anddesign.vectorviewer.ui.components.DocThumbnail
import com.anddesign.vectorviewer.ui.components.BrowserItem
import com.anddesign.vectorviewer.ui.components.FileItemsView
import com.anddesign.vectorviewer.ui.components.SortKey
import com.anddesign.vectorviewer.ui.components.ViewMode
import com.anddesign.vectorviewer.ui.components.ViewPrefs
import com.anddesign.vectorviewer.ui.components.ViewSortActions
import com.anddesign.vectorviewer.ui.components.rememberViewPrefs
import com.anddesign.vectorviewer.ui.components.sortItems
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.TravelExplore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val FORMAT_FILTERS = listOf("AI", "PDF", "EPS", "SVG", "CDR", "DXF", "PLT", "IMG")

/**
 * Búsqueda: en la carpeta actual (con sus subcarpetas, recorrida en vivo) o global
 * (todas las carpetas guardadas, recientes y OneDrive). Resultados con vistas y orden como en Windows.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(scopeUri: String?, scopeName: String?, onOpenFile: (String) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val index by FileIndex.state.collectAsStateWithLifecycle()
    val folders by Repos.library.folders.collectAsStateWithLifecycle()
    val recents by Repos.library.recents.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var formatFilter by rememberSaveable { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    var inFolder by rememberSaveable { mutableStateOf(scopeUri != null) }
    val (prefs, setPrefs) = rememberViewPrefs("search", ViewPrefs(ViewMode.CONTENT, SortKey.RELEVANCE, true))
    var folderRefresh by remember { mutableStateOf(0) }
    var folderCount by remember { mutableStateOf(0) }
    var folderScanning by remember { mutableStateOf(false) }
    val folderFiles by produceState<List<IndexedFile>?>(null, scopeUri, folderRefresh) {
        if (scopeUri == null) return@produceState
        value = null; folderScanning = true; folderCount = 0
        value = withContext(Dispatchers.IO) {
            FileIndex.scanFolder(context, scopeUri, scopeName ?: "") { n -> folderCount = n }
        }
        folderScanning = false
    }
    val recentsLabel = stringResource(R.string.recents)

    LaunchedEffect(folders) { FileIndex.ensureFresh(context) }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    val addFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val name = DocumentFile.fromTreeUri(context, uri)?.name ?: "Carpeta"
            Repos.library.addFolder(uri.toString(), name)
        }
    }

    // Índice de carpetas + recientes que no estén dentro de ellas (p. ej. abiertos desde Drive)
    val all = remember(index.files, recents, recentsLabel) {
        val known = index.files.mapTo(HashSet()) { it.uri }
        index.files + recents.filter { it.uri !in known }.map {
            IndexedFile(it.uri, it.name, recentsLabel, "", it.openedAt, -1L)
        }
    }

    val source: List<IndexedFile>? = if (inFolder) folderFiles else all
    val results by produceState<List<IndexedFile>?>(null, source, query, formatFilter) {
        val src = source ?: run { value = null; return@produceState }
        delay(120)
        val format = formatFilter?.let { VectorFormat.fromBadge(it) }
        value = withContext(Dispatchers.Default) { FileIndex.search(src, query, format) }
    }

    // OneDrive: búsqueda en vivo en todo el OneDrive (si hay sesión iniciada)
    val oneDriveAccount by OneDrive.account.collectAsStateWithLifecycle()
    val oneDriveResults by produceState(emptyList<IndexedFile>(), query, oneDriveAccount) {
        value = emptyList()
        val q = query.trim()
        if (!inFolder && oneDriveAccount != null && q.length >= 2) {
            delay(400)
            value = try {
                OneDrive.search(context, q).filter { !it.isFolder }.map {
                    IndexedFile(it.fileUri, it.name, "OneDrive", it.path, it.modified, it.size)
                }
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
        }
    }
    val combined = results?.let { local ->
        val known = local.mapTo(HashSet()) { it.uri }
        val format = formatFilter?.let { VectorFormat.fromBadge(it) }
        local + oneDriveResults.filter { it.uri !in known && (format == null || VectorFormat.fromExtension(it.name) == format) }
    }
    val items = remember(combined, prefs) {
        combined?.let { list ->
            sortItems(
                list.map { f ->
                    BrowserItem(f.uri, f.name, false, f.uri, f.modified, f.size, listOf(f.folder, f.path).filter { it.isNotBlank() }.joinToString(" / "))
                },
                prefs,
            )
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                title = {
                    TextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        placeholder = { Text(stringResource(R.string.search_hint), maxLines = 1) },
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                        ),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    )
                },
                actions = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.clear))
                        }
                    }
                    IconButton(
                        onClick = { if (inFolder) folderRefresh++ else FileIndex.ensureFresh(context, force = true) },
                        enabled = if (inFolder) !folderScanning else !index.scanning,
                    ) {
                        Icon(Icons.Outlined.Refresh, contentDescription = stringResource(R.string.refresh_index))
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (if (inFolder) folderScanning else index.scanning) LinearProgressIndicator(Modifier.fillMaxWidth())

            if (scopeUri != null) {
                Row(
                    Modifier.padding(horizontal = 12.dp).padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = inFolder,
                        onClick = { inFolder = true },
                        leadingIcon = { Icon(Icons.Outlined.Folder, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        label = { Text(stringResource(R.string.scope_this_folder, scopeName ?: ""), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    FilterChip(
                        selected = !inFolder,
                        onClick = { inFolder = false },
                        leadingIcon = { Icon(Icons.Outlined.TravelExplore, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        label = { Text(stringResource(R.string.scope_everywhere), maxLines = 1) },
                    )
                }
            }

            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    FilterChip(
                        selected = formatFilter == null,
                        onClick = { formatFilter = null },
                        label = { Text(stringResource(R.string.filter_all)) },
                    )
                }
                items(FORMAT_FILTERS) { badge ->
                    FilterChip(
                        selected = formatFilter == badge,
                        onClick = { formatFilter = if (formatFilter == badge) null else badge },
                        label = { Text(badge) },
                    )
                }
            }

            Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = when {
                        inFolder && folderScanning -> stringResource(R.string.scanning_folder, scopeName ?: "", folderCount)
                        inFolder -> stringResource(R.string.folder_scope_status, folderFiles?.size ?: 0, scopeName ?: "")
                        index.scanning -> stringResource(R.string.indexing, index.scannedCount)
                        else -> stringResource(R.string.index_status, index.files.size, folders.size)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                ViewSortActions(prefs, setPrefs, SortKey.entries)
            }

            val list = items
            when {
                !inFolder && folders.isEmpty() && recents.isEmpty() && oneDriveAccount == null -> NoFolders { addFolder.launch(null) }
                list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                list.isEmpty() -> Column(
                    Modifier.fillMaxSize().padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                ) {
                    Text(
                        if (query.isBlank()) stringResource(R.string.empty_folder) else stringResource(R.string.no_results, query),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    if (!inFolder && folders.isEmpty()) {
                        Button(onClick = { addFolder.launch(null) }) { Text(stringResource(R.string.add_folder)) }
                    }
                }
                else -> FileItemsView(
                    items = list,
                    prefs = prefs,
                    onPrefsChange = setPrefs,
                    onClick = { onOpenFile(it.uri) },
                    showLocation = true,
                    footer = if (!inFolder && folders.isNotEmpty()) {
                        {
                            Row(
                                Modifier.fillMaxWidth().clickable { addFolder.launch(null) }.padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Outlined.CreateNewFolder, contentDescription = null)
                                Text("  " + stringResource(R.string.add_folder))
                            }
                        }
                    } else null,
                )
            }
        }
    }
}

@Composable
private fun NoFolders(onAdd: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Icon(Icons.Outlined.CreateNewFolder, contentDescription = null, modifier = Modifier.size(48.dp))
        Text(
            stringResource(R.string.search_no_folders),
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(onClick = onAdd) { Text(stringResource(R.string.add_folder)) }
    }
}
