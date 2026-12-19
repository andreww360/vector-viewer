package com.anddesign.vectorviewer.data

import android.content.Context
import com.anddesign.vectorviewer.format.VectorFormat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.Normalizer

/**
 * Catálogo de OneDrive guardado en el teléfono: SOLO nombres, carpetas, fechas y tamaños
 * (nunca el contenido; cada archivo se descarga recién al abrirlo).
 *
 * - Catálogo global (todo OneDrive): se arma en segundo plano mientras la app está abierta.
 *   Guarda el avance cada pocas páginas, así que si sales de la app continúa donde quedó.
 * - Catálogos por carpeta: la primera vez que buscas dentro de una carpeta se cataloga solo
 *   esa carpeta (mucho más rápido) y queda guardada.
 * - Después, cada catálogo solo pide los cambios (deltaLink), como máximo cada 10 minutos
 *   y solo con la app en uso.
 */
object OneDriveCatalog {

    data class Status(val ready: Boolean = false, val syncing: Boolean = false, val count: Int = 0, val updatedAt: Long = 0L, val error: String? = null)

    private class Node(val id: String, val name: String, val isFolder: Boolean, val size: Long, val modified: Long, val parentId: String) {
        val key: String by lazy { normalize(name) }
    }

    /** Un catálogo: de todo OneDrive ("root") o de una carpeta. */
    private class Catalog(val scopeId: String) {
        val mutex = Mutex()
        @Volatile var nodes: HashMap<String, Node> = HashMap()
        var deltaLink = ""
        var resumeLink = ""   // siguiente página pendiente de una carga inicial interrumpida
        var complete = false
        var updatedAt = 0L
        var loaded = false
    }

    private const val STALE_MS = 10 * 60 * 1000L
    private const val SELECT = "id,name,size,folder,file,lastModifiedDateTime,parentReference,deleted"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _status = MutableStateFlow(Status())
    /** Estado del catálogo global (todo OneDrive). */
    val status: StateFlow<Status> = _status.asStateFlow()

    private val catalogs = HashMap<String, Catalog>()
    @Volatile private var rootId = ""
    private var job: Job? = null

    fun normalize(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

    private fun dir(context: Context): File {
        File(context.filesDir, "onedrive_catalog.json").delete() // formato anterior (sin avance guardado)
        File(context.filesDir, "onedrive_catalog").takeIf { it.exists() }?.deleteRecursively() // sin fotos: se rehace
        return File(context.filesDir, "onedrive_catalog2").apply { mkdirs() }
    }
    private fun file(context: Context, scopeId: String) = File(dir(context), scopeId.replace(Regex("[^A-Za-z0-9!_-]"), "_") + ".json")
    private fun catalog(scopeId: String) = synchronized(catalogs) { catalogs.getOrPut(scopeId) { Catalog(scopeId) } }

    /** Pone al día el catálogo global (continúa la carga inicial si quedó a medias). */
    fun ensureFresh(context: Context, force: Boolean = false) {
        val app = context.applicationContext
        if (!OneDrive.isSignedIn(app)) return
        if (job?.isActive == true) return
        job = scope.launch {
            val c = catalog("root")
            runCatching { sync(app, c, force) }.onFailure { e -> _status.value = _status.value.copy(syncing = false, error = e.message) }
        }
    }

    fun clear(context: Context) {
        job?.cancel()
        synchronized(catalogs) { catalogs.clear() }
        rootId = ""
        _status.value = Status()
        dir(context.applicationContext).deleteRecursively()
    }

    private fun publish(c: Catalog, syncing: Boolean) {
        if (c.scopeId == "root") _status.value = Status(c.complete, syncing, c.nodes.size, c.updatedAt)
    }

    private suspend fun sync(context: Context, c: Catalog, force: Boolean) = c.mutex.withLock {
        if (!c.loaded) { c.loaded = true; load(context, c) }
        publish(c, false)
        if (c.complete && !force && System.currentTimeMillis() - c.updatedAt < STALE_MS) return@withLock
        if (rootId.isBlank()) rootId = JSONObject(OneDrive.getJson(context, "${OneDrive.GRAPH}/me/drive/root?\$select=id")).getString("id")
        publish(c, true)

        val first = if (c.scopeId == "root") "${OneDrive.GRAPH}/me/drive/root/delta?\$select=$SELECT"
        else "${OneDrive.GRAPH}/me/drive/items/${c.scopeId}/delta?\$select=$SELECT"
        var url: String? = when {
            c.complete && c.deltaLink.isNotBlank() -> c.deltaLink   // solo cambios
            c.resumeLink.isNotBlank() -> c.resumeLink                // continuar carga interrumpida
            else -> { c.nodes = HashMap(); first }
        }
        val work = c.nodes
        var pages = 0
        while (url != null) {
            val body = try {
                OneDrive.getJson(context, url)
            } catch (e: java.io.IOException) {
                // 410: el token venció; Microsoft pide volver a listar todo
                if (e.message?.contains("(410)") == true && url != first) {
                    work.clear(); c.complete = false; c.resumeLink = ""; url = first; continue
                } else throw e
            }
            val json = JSONObject(body)
            val arr = json.optJSONArray("value")
            if (arr != null) for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.optString("id"); if (id.isBlank()) continue
                if (o.has("deleted")) { work.remove(id); continue }
                val isFolder = o.has("folder")
                val name = o.optString("name")
                // solo carpetas y archivos vectoriales: fotos, videos, etc. no se guardan
                if (!isFolder && !VectorFormat.isSupportedName(name)) { work.remove(id); continue }
                work[id] = Node(
                    id, name, isFolder, o.optLong("size", -1),
                    runCatching { java.time.Instant.parse(o.optString("lastModifiedDateTime")).toEpochMilli() }.getOrDefault(0L),
                    o.optJSONObject("parentReference")?.optString("id").orEmpty(),
                )
            }
            val next = json.optString("@odata.nextLink").ifBlank { null }
            val delta = json.optString("@odata.deltaLink").ifBlank { null }
            pages++
            if (next != null && !c.complete) {
                c.resumeLink = next
                if (pages % 20 == 0) save(context, c)   // guardar avance: si sales de la app, continúa aquí
                if (pages % 3 == 0) publish(c, true)
            }
            if (delta != null) c.deltaLink = delta
            url = next
        }
        c.complete = true; c.resumeLink = ""; c.updatedAt = System.currentTimeMillis()
        save(context, c)
        publish(c, false)
    }

    /** Nombre y carpeta padre de un elemento, si está en algún catálogo cargado. */
    fun lookup(id: String): Pair<String, String>? {
        val list = synchronized(catalogs) { catalogs.values.toList() }
        for (c in list) c.nodes[id]?.let { return Pair(it.name, it.parentId) }
        return null
    }

    // ---------------------------------------------------------------- búsqueda

    /**
     * Busca por nombre (todas las palabras, sin importar mayúsculas ni tildes). Con [folderId] solo
     * dentro de esa carpeta y sus subcarpetas. Usa el catálogo global si está listo; si no, el de la
     * carpeta (lo crea en ese momento la primera vez). Devuelve null si no hay catálogo disponible.
     */
    suspend fun search(context: Context, query: String, folderId: String?): List<OneDrive.Item>? = withContext(Dispatchers.IO) {
        val scopeId = folderId?.takeIf { it != "root" && it != rootId }
        val global = catalog("root")
        if (!global.loaded) global.mutex.withLock { if (!global.loaded) { global.loaded = true; load(context, global); publish(global, false) } }
        if (global.complete) return@withContext searchIn(global, query, scopeId)
        if (scopeId == null) return@withContext null
        // Catálogo de la carpeta: rápido de armar y queda guardado para la próxima vez
        val c = catalog(scopeId)
        sync(context, c, force = false)
        searchIn(c, query, scopeId, OneDrive.folderPathOf(context, scopeId))
    }

    private fun searchIn(c: Catalog, query: String, scopeId: String?, scopePath: String? = null): List<OneDrive.Item> {
        val map = c.nodes
        val terms = normalize(query).split(Regex("\\s+")).filter { it.isNotBlank() }
        if (terms.isEmpty()) return emptyList()
        val top = if (c.scopeId == "root") rootId else c.scopeId
        val pathCache = HashMap<String, String?>()
        val insideCache = HashMap<String, Boolean>()

        fun inside(parentId: String): Boolean {
            if (scopeId == null || c.scopeId == scopeId) return true
            var id = parentId; val seen = ArrayList<String>(); var result = false; var steps = 0
            while (steps++ < 64) {
                if (id == scopeId) { result = true; break }
                val cached = insideCache[id]; if (cached != null) { result = cached; break }
                val n = map[id] ?: break
                seen.add(id); id = n.parentId
            }
            seen.forEach { insideCache[it] = result }
            return result
        }

        fun pathOf(fid: String): String? {
            if (fid == top || fid.isBlank()) return scopePath ?: ""
            if (pathCache.containsKey(fid)) return pathCache[fid]
            val n = map[fid]
            val p = if (n == null) null else pathOf(n.parentId)?.let { parent -> if (parent.isBlank()) n.name else "$parent / ${n.name}" }
            pathCache[fid] = p
            return p
        }

        val out = ArrayList<OneDrive.Item>()
        for (n in map.values) {
            if (out.size >= 2000) break
            if (n.id == top || n.id == scopeId) continue
            if (!terms.all { n.key.contains(it) }) continue
            if (!inside(n.parentId)) continue
            val path = pathOf(n.parentId) ?: continue // huérfano: su carpeta ya no existe
            out.add(OneDrive.Item(n.id, n.name, n.isFolder, n.size, n.modified, path, null, n.parentId))
        }
        return out
    }

    // ---------------------------------------------------------------- disco

    private fun save(context: Context, c: Catalog) {
        runCatching {
            val arr = JSONArray()
            c.nodes.values.forEach { n -> arr.put(JSONArray().put(n.id).put(n.name).put(if (n.isFolder) 1 else 0).put(n.size).put(n.modified).put(n.parentId)) }
            val f = file(context, c.scopeId)
            val tmp = File(f.path + ".tmp")
            tmp.writeText(
                JSONObject().put("root", rootId).put("delta", c.deltaLink).put("resume", c.resumeLink).put("complete", c.complete)
                    .put("at", c.updatedAt).put("nodes", arr).toString()
            )
            tmp.renameTo(f)
        }
    }

    private fun load(context: Context, c: Catalog) {
        runCatching {
            val f = file(context, c.scopeId)
            if (!f.exists()) return
            val o = JSONObject(f.readText())
            val arr = o.getJSONArray("nodes")
            val map = HashMap<String, Node>(arr.length() * 2)
            for (i in 0 until arr.length()) {
                val a = arr.getJSONArray(i)
                map[a.getString(0)] = Node(a.getString(0), a.getString(1), a.getInt(2) == 1, a.getLong(3), a.getLong(4), a.getString(5))
            }
            c.nodes = map; c.deltaLink = o.optString("delta"); c.resumeLink = o.optString("resume")
            c.complete = o.optBoolean("complete", o.has("at")); c.updatedAt = o.optLong("at")
            if (rootId.isBlank()) rootId = o.optString("root")
        }
    }
}
