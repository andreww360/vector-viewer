package com.anddesign.vectorviewer.ui.components

import android.content.Context
import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Sort
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material.icons.outlined.ViewHeadline
import androidx.compose.material.icons.outlined.ViewModule
import androidx.compose.material.icons.outlined.ViewQuilt
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.anddesign.vectorviewer.R
import com.anddesign.vectorviewer.format.VectorFormat
import com.anddesign.vectorviewer.ui.theme.Accent
import java.text.DateFormat
import java.util.Date

/** Vistas como en el Explorador de Windows. */
enum class ViewMode(@StringRes val label: Int, val icon: ImageVector) {
    LARGE_ICONS(R.string.view_large_icons, Icons.Outlined.ViewModule),
    MEDIUM_ICONS(R.string.view_medium_icons, Icons.Outlined.GridView),
    SMALL_ICONS(R.string.view_small_icons, Icons.Outlined.Apps),
    LIST(R.string.view_list, Icons.Outlined.ViewHeadline),
    DETAILS(R.string.view_details, Icons.AutoMirrored.Outlined.ViewList),
    TILES(R.string.view_tiles, Icons.Outlined.ViewQuilt),
    CONTENT(R.string.view_content, Icons.Outlined.ViewAgenda),
}

enum class SortKey(@StringRes val label: Int) {
    RELEVANCE(R.string.sort_relevance),
    NAME(R.string.col_name),
    MODIFIED(R.string.col_modified),
    TYPE(R.string.col_type),
    SIZE(R.string.col_size),
    LOCATION(R.string.col_location),
}

data class ViewPrefs(val mode: ViewMode, val sort: SortKey, val ascending: Boolean)

/** Un elemento mostrable: archivo o carpeta. */
data class BrowserItem(
    val key: String,
    val name: String,
    val isDir: Boolean,
    val uri: String,
    val modified: Long,
    val size: Long,
    val location: String = "",
    /** Miniatura remota (OneDrive); si es null se genera localmente. */
    val thumbUrl: String? = null,
) {
    val badge: String get() = VectorFormat.fromExtension(name).badge
}

/** Preferencias de vista y orden, guardadas por pantalla ("folder", "search"). */
@Composable
fun rememberViewPrefs(screen: String, default: ViewPrefs): Pair<ViewPrefs, (ViewPrefs) -> Unit> {
    val context = LocalContext.current
    val sp = remember { context.getSharedPreferences("view_prefs", Context.MODE_PRIVATE) }
    var prefs by remember(screen) {
        mutableStateOf(
            ViewPrefs(
                mode = runCatching { ViewMode.valueOf(sp.getString("$screen.mode", null)!!) }.getOrDefault(default.mode),
                sort = runCatching { SortKey.valueOf(sp.getString("$screen.sort", null)!!) }.getOrDefault(default.sort),
                ascending = sp.getBoolean("$screen.asc", default.ascending),
            )
        )
    }
    return Pair(prefs) { p ->
        prefs = p
        sp.edit().putString("$screen.mode", p.mode.name).putString("$screen.sort", p.sort.name).putBoolean("$screen.asc", p.ascending).apply()
    }
}

/** Ordena como Windows: carpetas primero y luego por la columna elegida. RELEVANCE conserva el orden recibido. */
fun sortItems(items: List<BrowserItem>, prefs: ViewPrefs): List<BrowserItem> {
    if (prefs.sort == SortKey.RELEVANCE) return items
    val byKey: Comparator<BrowserItem> = when (prefs.sort) {
        SortKey.NAME -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }
        SortKey.MODIFIED -> compareBy { it.modified }
        SortKey.TYPE -> compareBy<BrowserItem> { if (it.isDir) "" else it.badge }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
        SortKey.SIZE -> compareBy { it.size }
        SortKey.LOCATION -> compareBy<BrowserItem, String>(String.CASE_INSENSITIVE_ORDER) { it.location }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
        SortKey.RELEVANCE -> compareBy { 0 }
    }
    val dirsFirst = compareByDescending<BrowserItem> { it.isDir }
    return items.sortedWith(dirsFirst.then(if (prefs.ascending) byKey else byKey.reversed()))
}

/** Botones de la barra superior: "Vista" y "Ordenar por", con sus menús. */
@Composable
fun ViewSortActions(prefs: ViewPrefs, onChange: (ViewPrefs) -> Unit, sortKeys: List<SortKey>) {
    var viewMenu by remember { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { viewMenu = true }) { Icon(prefs.mode.icon, contentDescription = stringResource(R.string.view_menu)) }
        DropdownMenu(expanded = viewMenu, onDismissRequest = { viewMenu = false }) {
            MenuTitle(R.string.view_menu)
            ViewMode.entries.forEach { m ->
                DropdownMenuItem(
                    text = { Text(stringResource(m.label)) },
                    leadingIcon = { Icon(m.icon, contentDescription = null) },
                    trailingIcon = { if (m == prefs.mode) Icon(Icons.Outlined.Check, contentDescription = null, tint = Accent) },
                    onClick = { onChange(prefs.copy(mode = m)); viewMenu = false },
                )
            }
        }
    }
    Box {
        IconButton(onClick = { sortMenu = true }) { Icon(Icons.Outlined.Sort, contentDescription = stringResource(R.string.sort_menu)) }
        DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
            MenuTitle(R.string.sort_menu)
            sortKeys.forEach { k ->
                DropdownMenuItem(
                    text = { Text(stringResource(k.label)) },
                    trailingIcon = { if (k == prefs.sort) Icon(Icons.Outlined.Check, contentDescription = null, tint = Accent) },
                    onClick = {
                        // Fechas y tamaños empiezan de mayor a menor, como en Windows
                        val asc = if (k == prefs.sort) prefs.ascending else k != SortKey.MODIFIED && k != SortKey.SIZE
                        onChange(prefs.copy(sort = k, ascending = asc)); sortMenu = false
                    },
                )
            }
            if (prefs.sort != SortKey.RELEVANCE) {
                HorizontalDivider()
                listOf(true to R.string.sort_ascending, false to R.string.sort_descending).forEach { (asc, label) ->
                    DropdownMenuItem(
                        text = { Text(stringResource(label)) },
                        leadingIcon = { Icon(if (asc) Icons.Outlined.ArrowUpward else Icons.Outlined.ArrowDownward, contentDescription = null) },
                        trailingIcon = { if (prefs.ascending == asc) Icon(Icons.Outlined.Check, contentDescription = null, tint = Accent) },
                        onClick = { onChange(prefs.copy(ascending = asc)); sortMenu = false },
                    )
                }
            }
        }
    }
}

@Composable
private fun MenuTitle(@StringRes res: Int) {
    Text(
        stringResource(res),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

private fun formatDate(ms: Long): String =
    if (ms <= 0) "" else DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(ms))

private fun formatSize(context: Context, size: Long, isDir: Boolean): String =
    if (isDir || size < 0) "" else Formatter.formatShortFileSize(context, size)

@Composable
private fun typeLabel(item: BrowserItem): String =
    if (item.isDir) stringResource(R.string.type_folder) else stringResource(R.string.type_file, item.badge)

@Composable
private fun ItemIcon(item: BrowserItem, size: Dp) {
    if (item.isDir) {
        Box(Modifier.size(size), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.Folder, contentDescription = null, tint = Accent, modifier = Modifier.size(size * 0.8f))
        }
    } else Thumb(item, Modifier.size(size))
}

@Composable
private fun Thumb(item: BrowserItem, modifier: Modifier) {
    val oneDriveId = if (item.uri.startsWith("${com.anddesign.vectorviewer.data.OneDrive.SCHEME}://item/"))
        com.anddesign.vectorviewer.data.OneDrive.itemIdFromUri(android.net.Uri.parse(item.uri)) else null
    if (item.thumbUrl != null || oneDriveId != null) RemoteThumbnail(item.thumbUrl, modifier, oneDriveId)
    else DocThumbnail(item.uri, modifier, version = item.modified)
}

/**
 * Muestra los elementos en la vista elegida. [footer] se agrega al final (p. ej. "Agregar carpeta").
 * En "Detalles", tocar el encabezado de una columna ordena por ella (y otra vez invierte el orden).
 */
@Composable
fun FileItemsView(
    items: List<BrowserItem>,
    prefs: ViewPrefs,
    onPrefsChange: (ViewPrefs) -> Unit,
    onClick: (BrowserItem) -> Unit,
    showLocation: Boolean,
    footer: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    // Dos elementos con la misma clave cierran la app (Compose): se deja uno solo
    val items = remember(items) { items.distinctBy { it.key } }
    when (prefs.mode) {
        ViewMode.LARGE_ICONS, ViewMode.MEDIUM_ICONS -> {
            val large = prefs.mode == ViewMode.LARGE_ICONS
            LazyVerticalGrid(
                columns = GridCells.Adaptive(if (large) 160.dp else 104.dp),
                contentPadding = PaddingValues(12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(items, key = { it.key }) { e ->
                    Card(onClick = { onClick(e) }) {
                        Column(Modifier.padding(if (large) 8.dp else 6.dp)) {
                            if (e.isDir) {
                                Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Outlined.Folder, contentDescription = null, tint = Accent, modifier = Modifier.size(if (large) 64.dp else 44.dp))
                                }
                            } else Thumb(e, Modifier.fillMaxWidth().aspectRatio(1f))
                            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (!e.isDir && large) FormatBadge(e.badge, Modifier.padding(end = 6.dp))
                                Text(e.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                if (footer != null) item(span = { GridItemSpan(maxLineSpan) }) { footer() }
            }
        }

        ViewMode.SMALL_ICONS -> LazyVerticalGrid(
            columns = GridCells.Adaptive(170.dp),
            contentPadding = PaddingValues(8.dp),
        ) {
            items(items, key = { it.key }) { e ->
                Row(
                    Modifier.clickable { onClick(e) }.padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ItemIcon(e, 28.dp)
                    Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 8.dp))
                }
            }
            if (footer != null) item(span = { GridItemSpan(maxLineSpan) }) { footer() }
        }

        ViewMode.LIST -> LazyColumn(contentPadding = PaddingValues(vertical = 4.dp)) {
            items(items, key = { it.key }) { e ->
                Row(
                    Modifier.fillMaxWidth().clickable { onClick(e) }.padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ItemIcon(e, 28.dp)
                    Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 12.dp))
                }
            }
            if (footer != null) item { footer() }
        }

        ViewMode.DETAILS -> {
            val nameW = 240.dp; val dateW = 140.dp; val typeW = 110.dp; val sizeW = 84.dp; val locW = 220.dp
            val scroll = rememberScrollState()
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.horizontalScroll(scroll).padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Spacer(Modifier.width(36.dp))
                    HeaderCell(R.string.col_name, SortKey.NAME, nameW, prefs, onPrefsChange)
                    HeaderCell(R.string.col_modified, SortKey.MODIFIED, dateW, prefs, onPrefsChange)
                    HeaderCell(R.string.col_type, SortKey.TYPE, typeW, prefs, onPrefsChange)
                    HeaderCell(R.string.col_size, SortKey.SIZE, sizeW, prefs, onPrefsChange)
                    if (showLocation) HeaderCell(R.string.col_location, SortKey.LOCATION, locW, prefs, onPrefsChange)
                }
                HorizontalDivider()
                LazyColumn(Modifier.fillMaxSize()) {
                    items(items, key = { it.key }) { e ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onClick(e) }.horizontalScroll(scroll).padding(horizontal = 12.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ItemIcon(e, 28.dp)
                            Spacer(Modifier.width(8.dp))
                            Cell(e.name, nameW, bold = false, primary = true)
                            Cell(formatDate(e.modified), dateW)
                            Cell(typeLabel(e), typeW)
                            Cell(formatSize(context, e.size, e.isDir), sizeW)
                            if (showLocation) Cell(e.location, locW)
                        }
                    }
                    if (footer != null) item { footer() }
                }
            }
        }

        ViewMode.TILES -> LazyVerticalGrid(
            columns = GridCells.Adaptive(250.dp),
            contentPadding = PaddingValues(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(items, key = { it.key }) { e ->
                Row(
                    Modifier.clickable { onClick(e) }.padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ItemIcon(e, 56.dp)
                    Column(Modifier.padding(start = 10.dp)) {
                        Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        Text(typeLabel(e), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        val sz = formatSize(context, e.size, e.isDir)
                        if (sz.isNotEmpty()) Text(sz, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (footer != null) item(span = { GridItemSpan(maxLineSpan) }) { footer() }
        }

        ViewMode.CONTENT -> LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            items(items, key = { it.key }) { e ->
                Row(
                    Modifier.fillMaxWidth().clickable { onClick(e) }.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ItemIcon(e, 64.dp)
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                            if (!e.isDir) FormatBadge(e.badge, Modifier.padding(end = 6.dp))
                            Text(
                                listOf(e.location, formatDate(e.modified), formatSize(context, e.size, e.isDir)).filter { it.isNotBlank() }.joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            if (footer != null) item { footer() }
        }
    }
}

@Composable
private fun HeaderCell(@StringRes label: Int, key: SortKey, width: Dp, prefs: ViewPrefs, onChange: (ViewPrefs) -> Unit) {
    val active = prefs.sort == key
    Row(
        Modifier.width(width).clickable {
            onChange(if (active) prefs.copy(ascending = !prefs.ascending) else prefs.copy(sort = key, ascending = key != SortKey.MODIFIED && key != SortKey.SIZE))
        }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(label),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
            color = if (active) Accent else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        if (active) Icon(
            if (prefs.ascending) Icons.Outlined.ArrowUpward else Icons.Outlined.ArrowDownward,
            contentDescription = null, tint = Accent, modifier = Modifier.size(14.dp).padding(start = 2.dp),
        )
    }
}

@Composable
private fun Cell(text: String, width: Dp, bold: Boolean = false, primary: Boolean = false) {
    Text(
        text,
        modifier = Modifier.width(width).padding(end = 8.dp),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        style = MaterialTheme.typography.bodySmall,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        color = if (primary) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private val resolvedUrls = java.util.concurrent.ConcurrentHashMap<String, String>()

private val remoteThumbs = object : android.util.LruCache<String, android.graphics.Bitmap>(16 * 1024 * 1024) {
    override fun sizeOf(key: String, value: android.graphics.Bitmap): Int = value.byteCount
}

/** Miniatura generada por el servidor (OneDrive): no descarga el archivo completo. */
@Composable
fun RemoteThumbnail(url0: String?, modifier: Modifier = Modifier, oneDriveId: String? = null) {
    val context = LocalContext.current
    val bmp by androidx.compose.runtime.produceState((url0 ?: oneDriveId?.let { resolvedUrls[it] })?.let { remoteThumbs.get(it) }, url0, oneDriveId) {
        // si la búsqueda no trajo la miniatura, se pide a OneDrive solo cuando el elemento se ve
        val url = url0 ?: oneDriveId?.let { id ->
            resolvedUrls[id] ?: com.anddesign.vectorviewer.data.OneDrive.thumbnailUrl(context, id)?.also { resolvedUrls[id] = it }
        }
        if (url != null && value == null) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { java.net.URL(url).openStream().use { android.graphics.BitmapFactory.decodeStream(it) } }.getOrNull()
            }?.also { remoteThumbs.put(url, it) }
        }
    }
    Box(
        modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).background(androidx.compose.ui.graphics.Color(0xFFF1F1F1)),
        contentAlignment = Alignment.Center,
    ) {
        val b = bmp
        if (b != null) {
            androidx.compose.foundation.Image(
                b.asImageBitmap(), contentDescription = null,
                contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                modifier = Modifier.fillMaxSize().padding(4.dp),
            )
        } else Icon(Icons.Outlined.Draw, contentDescription = null, tint = androidx.compose.ui.graphics.Color(0xFFBDBDBD), modifier = Modifier.size(28.dp))
    }
}
