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
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.Normalizer

/**
 * Catálogo de OneDrive guardado en el teléfono: todas las carpetas y archivos vectoriales con su
 * nombre, carpeta, fecha y tamaño. Con él la búsqueda es instantánea y exacta (como Windows).
 *
 * - La primera vez se descarga el listado completo (delta de Microsoft Graph, por páginas).
 * - Después solo se piden los cambios desde la última vez (token "deltaLink"): consulta muy liviana.
 * - Solo se actualiza mientras la app está en uso (al abrirla o al entrar a OneDrive) y como máximo
 *   cada 10 minutos. Con la app cerrada no consume batería ni datos.
 */
object OneDriveCatalog {

    data class Status(val ready: Boolean = false, val syncing: Boolean = false, val count: Int = 0, val updatedAt: Long = 0L, val error: String? = null)

    private class Node(val id: String, val name: String, val isFolder: Boolean, val size: Long, val modified: Long, val parentId: String) {
        val key: String by lazy { normalize(name) }
    }

    private const val STALE_MS = 10 * 60 * 1000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status.asStateFlow()

    @Volatile private var nodes: Map<String, Node> = emptyMap()
    @Volatile private var rootId = ""
    private var deltaLink = ""
    private var loaded = false
    private var job: Job? = null

    private fun file(context: Context) = File(context.filesDir, "onedrive_catalog.json")

    fun normalize(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

    /** Carga el catálogo guardado y, si está viejo, pide los cambios. No hace nada si no hay sesión. */
    fun ensureFresh(context: Context, force: Boolean = false) {
        val app = context.applicationContext
        if (!OneDrive.isSignedIn(app)) return
        if (job?.isActive == true) return
        job = scope.launch {
            if (!loaded) { loaded = true; load(app) }
            val st = _status.value
            if (force || !st.ready || System.currentTimeMillis() - st.updatedAt > STALE_MS) sync(app)
        }
    }

    fun clear(context: Context) {
        job?.cancel()
        nodes = emptyMap(); rootId = ""; deltaLink = ""; loaded = true
        _status.value = Status()
        file(context.applicationContext).delete()
    }

    private fun sync(context: Context) {
        _status.value = _status.value.copy(syncing = true, error = null)
        try {
            if (rootId.isBlank()) rootId = JSONObject(OneDrive.getJson(context, "${OneDrive.GRAPH}/me/drive/root?\$select=id")).getString("id")
            val work = HashMap(nodes)
            var full = deltaLink.isBlank()
            var url: String? = if (full) "${OneDrive.GRAPH}/me/drive/root/delta?\$select=id,name,size,folder,file,lastModifiedDateTime,parentReference,deleted&\$top=1000" else deltaLink
            var newDelta = ""
            var pages = 0
            while (url != null) {
                val body = try {
                    OneDrive.getJson(context, url)
                } catch (e: java.io.IOException) {
                    // 410: el token venció y Microsoft pide volver a listar todo
                    if (!full && e.message?.contains("(410)") == true) {
                        work.clear(); full = true
                        url = "${OneDrive.GRAPH}/me/drive/root/delta?\$select=id,name,size,folder,file,lastModifiedDateTime,parentReference,deleted&\$top=1000"
                        continue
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
                    if (!isFolder && !VectorFormat.isSupportedName(name)) { work.remove(id); continue }
                    work[id] = Node(
                        id, name, isFolder, o.optLong("size", -1),
                        runCatching { java.time.Instant.parse(o.optString("lastModifiedDateTime")).toEpochMilli() }.getOrDefault(0L),
                        o.optJSONObject("parentReference")?.optString("id").orEmpty(),
                    )
                }
                pages++
                if (full && pages % 5 == 0) _status.value = _status.value.copy(count = work.size)
                newDelta = json.optString("@odata.deltaLink").ifBlank { newDelta }
                url = json.optString("@odata.nextLink").ifBlank { null }
            }
            nodes = work
            deltaLink = newDelta
            val now = System.currentTimeMillis()
            _status.value = Status(ready = true, syncing = false, count = work.size, updatedAt = now)
            save(context, now)
        } catch (e: Exception) {
            _status.value = _status.value.copy(syncing = false, error = e.message)
        }
    }

    // ---------------------------------------------------------------- búsqueda

    /**
     * Busca por nombre (todas las palabras, sin importar mayúsculas ni tildes). Con [folderId] solo
     * dentro de esa carpeta y sus subcarpetas. Devuelve null si el catálogo todavía no está listo.
     */
    fun search(query: String, folderId: String?): List<OneDrive.Item>? {
        if (!_status.value.ready) return null
        val map = nodes
        val terms = normalize(query).split(Regex("\\s+")).filter { it.isNotBlank() }
        if (terms.isEmpty()) return emptyList()
        val scopeId = folderId?.takeIf { it != "root" && it != rootId }
        val pathCache = HashMap<String, String?>() // id de carpeta -> ruta legible (null = fuera del alcance o huérfano)
        val insideCache = HashMap<String, Boolean>()

        fun inside(parentId: String): Boolean {
            if (scopeId == null) return true
            var id = parentId
            val seen = ArrayList<String>()
            var result = false
            var steps = 0
            while (steps++ < 64) {
                if (id == scopeId) { result = true; break }
                val cached = insideCache[id]
                if (cached != null) { result = cached; break }
                val n = map[id] ?: break
                seen.add(id); id = n.parentId
            }
            seen.forEach { insideCache[it] = result }
            return result
        }

        fun pathOf(folderId: String): String? {
            if (folderId == rootId || folderId.isBlank()) return ""
            if (pathCache.containsKey(folderId)) return pathCache[folderId]
            val n = map[folderId]
            val p = if (n == null) null else pathOf(n.parentId)?.let { parent -> if (parent.isBlank()) n.name else "$parent / ${n.name}" }
            pathCache[folderId] = p
            return p
        }

        val out = ArrayList<OneDrive.Item>()
        for (n in map.values) {
            if (out.size >= 2000) break
            if (!terms.all { n.key.contains(it) }) continue
            if (!inside(n.parentId)) continue
            val path = pathOf(n.parentId) ?: continue // huérfano: su carpeta ya no existe
            out.add(OneDrive.Item(n.id, n.name, n.isFolder, n.size, n.modified, path, null, n.parentId))
        }
        return out
    }

    // ---------------------------------------------------------------- disco

    private fun save(context: Context, at: Long) {
        runCatching {
            val arr = JSONArray()
            nodes.values.forEach { n -> arr.put(JSONArray().put(n.id).put(n.name).put(if (n.isFolder) 1 else 0).put(n.size).put(n.modified).put(n.parentId)) }
            val tmp = File(file(context).path + ".tmp")
            tmp.writeText(JSONObject().put("root", rootId).put("delta", deltaLink).put("at", at).put("nodes", arr).toString())
            tmp.renameTo(file(context))
        }
    }

    private fun load(context: Context) {
        runCatching {
            val f = file(context)
            if (!f.exists()) return
            val o = JSONObject(f.readText())
            val arr = o.getJSONArray("nodes")
            val map = HashMap<String, Node>(arr.length() * 2)
            for (i in 0 until arr.length()) {
                val a = arr.getJSONArray(i)
                map[a.getString(0)] = Node(a.getString(0), a.getString(1), a.getInt(2) == 1, a.getLong(3), a.getLong(4), a.getString(5))
            }
            nodes = map; rootId = o.optString("root"); deltaLink = o.optString("delta")
            _status.value = Status(ready = true, count = map.size, updatedAt = o.optLong("at"))
        }
    }
}
