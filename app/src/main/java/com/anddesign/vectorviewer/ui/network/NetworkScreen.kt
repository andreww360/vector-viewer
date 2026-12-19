package com.anddesign.vectorviewer.ui.network

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anddesign.vectorviewer.R
import com.anddesign.vectorviewer.data.NetworkShares
import com.anddesign.vectorviewer.data.Repos
import com.anddesign.vectorviewer.ui.components.BrowserItem
import com.anddesign.vectorviewer.ui.components.FileItemsView
import com.anddesign.vectorviewer.ui.components.PathBar
import com.anddesign.vectorviewer.ui.components.SortKey
import com.anddesign.vectorviewer.ui.components.ViewMode
import com.anddesign.vectorviewer.ui.components.ViewPrefs
import com.anddesign.vectorviewer.ui.components.ViewSortActions
import com.anddesign.vectorviewer.ui.components.rememberViewPrefs
import com.anddesign.vectorviewer.ui.components.sortItems
import com.anddesign.vectorviewer.ui.theme.Accent
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Navegación por una carpeta de red (SMB) con vistas, orden y búsqueda en carpeta o en todo el servidor. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkScreen(serverId: String, startPath: String, onOpenFile: (String) -> Unit, onOpenSearch: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val servers by NetworkShares.servers.collectAsState()
    val server = servers.firstOrNull { it.id == serverId }
    val stack = remember(serverId, startPath) { mutableStateListOf(startPath) }
    val path = stack.last()
    var query by rememberSaveable { mutableStateOf("") }
    var inFolder by rememberSaveable { mutableStateOf(true) }
    var reload by remember { mutableStateOf(0) }
    var moreMenu by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0) }
    val (prefs, setPrefs) = rememberViewPrefs("network", ViewPrefs(ViewMode.LARGE_ICONS, SortKey.NAME, true))
    val favorites by Repos.library.favoriteFolders.collectAsStateWithLifecycle()
    val folderUri = NetworkShares.folderUri(serverId, path)
    val isFavorite = favorites.any { it.uri == folderUri }
    val folderName = path.substringAfterLast('/').ifBlank { server?.name ?: "" }
    val pathLabel = listOf(server?.name ?: "", path.replace("/", " / ")).filter { it.isNotBlank() }.joinToString(" / ")
    // Ruta de red como en Windows: \\\\192.168.1.10\\Compartida\\Carpeta
    val fullPath = (server?.unc ?: "") + if (path.isBlank()) "" else "\\" + path.trim('/').replace('/', '\\')
    val addedMsg = stringResource(R.string.folder_fav_added)
    val removedMsg = stringResource(R.string.folder_fav_removed)
    val searching = query.trim().length >= 2

    val result by produceState<Result<List<NetworkShares.Entry>>?>(null, serverId, path, query, inFolder, reload) {
        value = null; progress = 0
        val q = query.trim()
        value = resultOf {
            if (q.length >= 2) {
                delay(350)
                NetworkShares.search(serverId, if (inFolder) path else startPathRoot(), q) { n -> progress = n }
            } else NetworkShares.list(serverId, path)
        }
    }

    fun goUp() { if (stack.size > 1) stack.removeAt(stack.lastIndex) else onBack() }
    BackHandler(enabled = stack.size > 1) { goUp() }

    if (editing && server != null) {
        NetworkServerDialog(server, onDismiss = { editing = false }, onSaved = { editing = false; reload++ })
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(folderName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            server?.unc ?: "", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                navigationIcon = { IconButton(onClick = { goUp() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
                actions = {
                    IconButton(onClick = {
                        Repos.library.toggleFavoriteFolder(folderUri, folderName, pathLabel)
                        Toast.makeText(context, if (isFavorite) removedMsg else addedMsg, Toast.LENGTH_SHORT).show()
                    }) {
                        Icon(
                            if (isFavorite) Icons.Filled.Star else Icons.Outlined.StarBorder, stringResource(R.string.folder_favorite),
                            tint = if (isFavorite) Accent else LocalContentColor.current,
                        )
                    }
                    ViewSortActions(prefs, setPrefs, if (searching) SortKey.entries else listOf(SortKey.NAME, SortKey.MODIFIED, SortKey.TYPE, SortKey.SIZE))
                    Box {
                        IconButton(onClick = { moreMenu = true }) { Icon(Icons.Outlined.MoreVert, contentDescription = null) }
                        DropdownMenu(expanded = moreMenu, onDismissRequest = { moreMenu = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.search_all)) },
                                leadingIcon = { Icon(Icons.Outlined.TravelExplore, null) },
                                onClick = { moreMenu = false; onOpenSearch() },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.net_edit)) },
                                leadingIcon = { Icon(Icons.Outlined.Dns, null) },
                                onClick = { moreMenu = false; editing = true },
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
                value = query, onValueChange = { query = it }, singleLine = true,
                leadingIcon = { Icon(Icons.Outlined.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Close, stringResource(R.string.clear)) } },
                placeholder = { Text(if (inFolder) stringResource(R.string.search_in_folder, folderName) else stringResource(R.string.net_search_all_hint), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
            if (path.isNotBlank()) {
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = inFolder, onClick = { inFolder = true },
                        leadingIcon = { Icon(Icons.Outlined.Folder, null, Modifier.size(18.dp)) },
                        label = { Text(stringResource(R.string.scope_this_folder, folderName), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    FilterChip(
                        selected = !inFolder, onClick = { inFolder = false },
                        leadingIcon = { Icon(Icons.Outlined.Dns, null, Modifier.size(18.dp)) },
                        label = { Text(stringResource(R.string.net_scope_all), maxLines = 1) },
                    )
                }
            }

            val r = result
            when {
                r == null -> Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    if (searching) {
                        LinearProgressIndicator(Modifier.fillMaxWidth(0.6f))
                        Text(stringResource(R.string.net_searching, progress), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
                    } else CircularProgressIndicator()
                }
                r.isFailure -> Column(
                    Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    Text(r.exceptionOrNull()?.message ?: stringResource(R.string.net_error), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row {
                        TextButton(onClick = { reload++ }) { Text(stringResource(R.string.retry)) }
                        TextButton(onClick = { editing = true }) { Text(stringResource(R.string.net_edit)) }
                    }
                }
                r.getOrNull().isNullOrEmpty() -> Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                    Text(
                        if (searching) stringResource(R.string.no_results, query) else stringResource(R.string.empty_folder),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                    )
                }
                else -> {
                    val entries = r.getOrNull()!!
                    val items = sortItems(
                        entries.map { e ->
                            BrowserItem(
                                e.path, e.name, e.isDir,
                                if (e.isDir) NetworkShares.folderUri(serverId, e.path) else NetworkShares.fileUri(serverId, e.path, e.name, e.size, e.modified),
                                e.modified, e.size,
                                if (searching) listOf(server?.name ?: "", e.path.substringBeforeLast('/', "").replace("/", " / ")).filter { it.isNotBlank() }.joinToString(" / ") else "",
                            )
                        },
                        if (!searching && (prefs.sort == SortKey.RELEVANCE || prefs.sort == SortKey.LOCATION)) prefs.copy(sort = SortKey.NAME) else prefs,
                    )
                    FileItemsView(
                        items = items, prefs = prefs, onPrefsChange = setPrefs, showLocation = searching,
                        onClick = { b ->
                            if (b.isDir) { query = ""; openFolderPath(stack, b.key) } else onOpenFile(b.uri)
                        },
                    )
                }
            }
        }
    }
}

/** Abre [target] agregando cada carpeta intermedia, para que "atrás" suba de a un nivel. */
private fun openFolderPath(stack: MutableList<String>, target: String) {
    fun segmentsBetween(from: String, to: String): List<String> {
        val rest = if (from.isBlank()) to else to.removePrefix("$from/")
        var acc = from
        return rest.split('/').filter { it.isNotBlank() }.map { seg -> acc = if (acc.isBlank()) seg else "$acc/$seg"; acc }
    }
    val current = stack.last()
    val base = stack.first()
    when {
        current.isBlank() || target.startsWith("$current/") -> stack.addAll(segmentsBetween(current, target))
        base.isBlank() || target.startsWith("$base/") -> { while (stack.size > 1) stack.removeAt(stack.lastIndex); stack.addAll(segmentsBetween(base, target)) }
        else -> stack.add(target)
    }
}

/** La búsqueda "en todo el servidor" parte en la carpeta configurada del servidor (ruta relativa vacía). */
private fun startPathRoot() = ""

/** Formulario para agregar o editar una carpeta de red. */
@Composable
fun NetworkServerDialog(existing: NetworkShares.Server?, onDismiss: () -> Unit, onSaved: (NetworkShares.Server) -> Unit) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var location by remember { mutableStateOf(existing?.unc ?: "") }
    var user by remember { mutableStateOf(existing?.user ?: "") }
    var password by remember { mutableStateOf("") }
    var domain by remember { mutableStateOf(existing?.domain ?: "") }
    var guest by remember { mutableStateOf(existing?.guest ?: false) }
    var showPw by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var ok by remember { mutableStateOf(false) }
    val badLocation = stringResource(R.string.net_bad_location)
    val okMsg = stringResource(R.string.net_test_ok)

    fun build(): NetworkShares.Server? {
        val (host, share, base) = NetworkShares.parseLocation(location) ?: return null
        return NetworkShares.Server(existing?.id ?: "", name.ifBlank { share }, host, share, base, user.trim(), domain.trim(), guest)
    }
    // contraseña: si se edita y se deja vacía, se conserva la guardada
    fun pw(): String? = if (password.isEmpty() && existing != null && NetworkShares.hasPassword(existing.id)) null else password

    LaunchedEffect(location, user, password, guest) { ok = false; message = null }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Dns, null) },
        title = { Text(stringResource(if (existing == null) R.string.net_add else R.string.net_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    location, { location = it }, singleLine = true,
                    label = { Text(stringResource(R.string.net_location)) },
                    placeholder = { Text("\\\\192.168.1.10\\Diseños") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    supportingText = { Text(stringResource(R.string.net_location_help)) },
                )
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(stringResource(R.string.net_name)) })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(guest, { guest = it })
                    Text(stringResource(R.string.net_guest), style = MaterialTheme.typography.bodyMedium)
                }
                if (!guest) {
                    OutlinedTextField(
                        user, { user = it }, singleLine = true, label = { Text(stringResource(R.string.net_user)) },
                        supportingText = { Text(stringResource(R.string.net_user_help)) },
                    )
                    OutlinedTextField(
                        password, { password = it }, singleLine = true,
                        label = { Text(stringResource(R.string.net_password)) },
                        placeholder = { if (existing != null) Text(stringResource(R.string.net_password_keep)) },
                        visualTransformation = if (showPw) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = { IconButton(onClick = { showPw = !showPw }) { Icon(if (showPw) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, null) } },
                    )
                    OutlinedTextField(domain, { domain = it }, singleLine = true, label = { Text(stringResource(R.string.net_domain)) })
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                message?.let { Text(it, color = if (ok) Accent else MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                val s = build() ?: run { message = badLocation; return@TextButton }
                busy = true
                scope.launch {
                    val err = NetworkShares.test(s, pw())
                    busy = false
                    if (err == null) onSaved(NetworkShares.save(s, pw())) else { ok = false; message = err }
                }
            }) { Text(stringResource(R.string.net_save)) }
        },
        dismissButton = {
            Row {
                TextButton(enabled = !busy, onClick = {
                    val s = build() ?: run { message = badLocation; return@TextButton }
                    busy = true
                    scope.launch {
                        val err = NetworkShares.test(s, pw())
                        busy = false; ok = err == null; message = err ?: okMsg
                    }
                }) { Text(stringResource(R.string.net_test)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}

/** Como runCatching, pero deja pasar la cancelación (al escribir otra letra la búsqueda anterior se cancela). */
private suspend inline fun <T> resultOf(crossinline block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (e: kotlin.coroutines.cancellation.CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}
