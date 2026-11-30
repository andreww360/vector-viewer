package com.anddesign.vectorviewer.data

import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.anddesign.vectorviewer.format.VectorFormat
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.protocol.commons.EnumWithValue
import com.hierynomus.security.bc.BCSecurityProvider
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.text.Normalizer
import java.util.EnumSet
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.coroutines.coroutineContext

/**
 * Carpetas de red (SMB): carpetas compartidas de Windows, NAS, Mac o Linux (Samba).
 * Se guardan el servidor, la carpeta compartida y el usuario; la contraseña va cifrada con
 * una llave del Android Keystore que nunca sale del teléfono.
 */
object NetworkShares {

    const val SCHEME = "andsmb"

    data class Server(
        val id: String,
        val name: String,
        val host: String,
        val share: String,
        val basePath: String,
        val user: String,
        val domain: String,
        val guest: Boolean,
    ) {
        /** Ruta como en Windows: \\192.168.1.10\Diseños\Motos */
        val unc: String get() = "\\\\$host\\$share" + if (basePath.isBlank()) "" else "\\" + basePath.replace("/", "\\")
    }

    data class Entry(val name: String, val path: String, val isDir: Boolean, val size: Long, val modified: Long)

    private lateinit var appContext: Context
    private val _servers = MutableStateFlow<List<Server>>(emptyList())
    val servers: StateFlow<List<Server>> = _servers.asStateFlow()

    fun init(context: Context) {
        appContext = context.applicationContext
        _servers.value = load()
    }

    // ------------------------------------------------------------------ rutas y URIs

    /** Interpreta "\\PC\Compartida\sub", "smb://PC/Compartida/sub" o "PC/Compartida". */
    fun parseLocation(input: String): Triple<String, String, String>? {
        val s = input.trim().removePrefix("smb://").removePrefix("SMB://").replace('\\', '/').trim('/')
        val parts = s.split('/').filter { it.isNotBlank() }
        if (parts.size < 2) return null
        return Triple(parts[0], parts[1], parts.drop(2).joinToString("/"))
    }

    fun fileUri(serverId: String, path: String, name: String, size: Long, modified: Long): String =
        "$SCHEME://file/$serverId?path=${Uri.encode(path)}&name=${Uri.encode(name)}&size=$size&mod=$modified"

    fun folderUri(serverId: String, path: String): String = "$SCHEME://folder/$serverId?path=${Uri.encode(path)}"

    fun parse(uri: Uri): Pair<String, String>? {
        if (uri.scheme != SCHEME) return null
        val id = uri.pathSegments.firstOrNull() ?: return null
        return Pair(id, uri.getQueryParameter("path").orEmpty())
    }

    fun server(id: String): Server? = _servers.value.firstOrNull { it.id == id }

    private fun join(a: String, b: String) = if (a.isBlank()) b else "$a/$b"

    // ------------------------------------------------------------------ guardar

    fun save(server: Server, password: String?): Server {
        val s = if (server.id.isBlank()) server.copy(id = UUID.randomUUID().toString().take(8)) else server
        if (password != null) prefs().edit().putString("pw_" + s.id, encrypt(password)).apply()
        _servers.value = _servers.value.filterNot { it.id == s.id } + s
        persist()
        disconnect(s.id)
        return s
    }

    fun remove(id: String) {
        _servers.value = _servers.value.filterNot { it.id == id }
        prefs().edit().remove("pw_$id").apply()
        persist()
        disconnect(id)
    }

    private fun prefs() = appContext.getSharedPreferences("network_shares", Context.MODE_PRIVATE)

    private fun persist() {
        val arr = JSONArray()
        _servers.value.forEach {
            arr.put(
                JSONObject().put("id", it.id).put("name", it.name).put("host", it.host).put("share", it.share)
                    .put("base", it.basePath).put("user", it.user).put("domain", it.domain).put("guest", it.guest)
            )
        }
        prefs().edit().putString("servers", arr.toString()).apply()
    }

    private fun load(): List<Server> = runCatching {
        val arr = JSONArray(prefs().getString("servers", "[]"))
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            Server(o.getString("id"), o.optString("name"), o.getString("host"), o.getString("share"), o.optString("base"),
                o.optString("user"), o.optString("domain"), o.optBoolean("guest"))
        }
    }.getOrDefault(emptyList())

    fun hasPassword(id: String) = prefs().contains("pw_$id")

    private fun password(id: String): String = prefs().getString("pw_$id", null)?.let { runCatching { decrypt(it) }.getOrNull() } ?: ""

    // ------------------------------------------------------------------ cifrado (Android Keystore)

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey("and_network_shares", null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder("and_network_shares", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()
        )
        return gen.generateKey()
    }

    private fun encrypt(text: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val out = c.iv + c.doFinal(text.toByteArray())
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    private fun decrypt(data: String): String {
        val b = Base64.decode(data, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12)) }
        return String(c.doFinal(b, 12, b.size - 12))
    }

    // ------------------------------------------------------------------ SMB

    private class Live(val client: SMBClient, val conn: Connection, val session: Session, val share: DiskShare)
    private val live = HashMap<String, Live>()

    private val config: SmbConfig = SmbConfig.builder()
        .withSecurityProvider(BCSecurityProvider())
        .withTimeout(20, TimeUnit.SECONDS)
        .withSoTimeout(30, TimeUnit.SECONDS)
        .build()

    private fun open(s: Server, user: String = s.user, pass: String = password(s.id), guest: Boolean = s.guest): Live {
        val client = SMBClient(config)
        try {
            val conn = client.connect(s.host)
            val auth = when {
                guest -> AuthenticationContext.guest()
                user.isBlank() -> AuthenticationContext.anonymous()
                else -> AuthenticationContext(user, pass.toCharArray(), s.domain.ifBlank { null })
            }
            val session = conn.authenticate(auth)
            val share = session.connectShare(s.share) as? DiskShare ?: throw IOException("«${s.share}» no es una carpeta compartida")
            return Live(client, conn, session, share)
        } catch (e: Exception) {
            runCatching { client.close() }
            throw IOException(friendly(e), e)
        }
    }

    private fun friendly(e: Throwable): String {
        val m = (e.message ?: "") + " " + (e.cause?.message ?: "")
        return when {
            "LOGON_FAILURE" in m -> "Usuario o contraseña incorrectos"
            "BAD_NETWORK_NAME" in m -> "No existe esa carpeta compartida en el servidor"
            "ACCESS_DENIED" in m -> "Acceso denegado: revisa los permisos de la carpeta compartida"
            "ACCOUNT_RESTRICTION" in m -> "Windows no permite entrar sin contraseña: usa un usuario con contraseña"
            "UnknownHost" in m || "Unable to resolve" in m -> "No se encontró el servidor. Prueba con la dirección IP"
            "timed out" in m || "ConnectException" in m || "connect" in m.lowercase() && "failed" in m.lowercase() ->
                "No se pudo conectar. Revisa que estés en la misma red Wi-Fi y que el equipo esté encendido"
            else -> e.message ?: "No se pudo conectar"
        }
    }

    private fun disconnect(id: String) {
        synchronized(live) { live.remove(id) }?.let { runCatching { it.client.close() } }
    }

    /** Ejecuta [block] con la conexión del servidor; si se cortó, reconecta una vez. */
    private fun <T> withShare(id: String, block: (DiskShare) -> T): T {
        val s = server(id) ?: throw IOException("Servidor de red no encontrado")
        repeat(2) { attempt ->
            // si no se puede abrir la conexión, el error se muestra tal cual (sin reintentar)
            val l = synchronized(live) { live[id] } ?: open(s).also { synchronized(live) { live[id] = it } }
            try {
                return block(l.share)
            } catch (e: Exception) {
                disconnect(id) // la conexión pudo haberse cortado: se reintenta una vez con una nueva
                if (attempt == 1) throw (e as? IOException ?: IOException(friendly(e), e))
            }
        }
        throw IOException("No se pudo conectar")
    }

    private fun smbPath(s: Server, rel: String) = join(s.basePath, rel).replace('/', '\\')

    /** Prueba datos de conexión antes de guardarlos. Devuelve null si funciona, o el error. */
    suspend fun test(s: Server, password: String?): String? = withContext(Dispatchers.IO) {
        try {
            val l = open(s, pass = password ?: password(s.id))
            try { l.share.list(s.basePath.replace('/', '\\')) } finally { runCatching { l.client.close() } }
            null
        } catch (e: Exception) {
            if (e is IOException) e.message else friendly(e)
        }
    }

    suspend fun list(serverId: String, path: String): List<Entry> = withContext(Dispatchers.IO) {
        withShare(serverId) { share ->
            val s = server(serverId)!!
            share.list(smbPath(s, path)).mapNotNull { f ->
                val n = f.fileName
                if (n == "." || n == ".." || n.startsWith(".") || n.startsWith("~$")) return@mapNotNull null
                val isDir = EnumWithValue.EnumUtils.isSet(f.fileAttributes, FileAttributes.FILE_ATTRIBUTE_DIRECTORY)
                val hidden = EnumWithValue.EnumUtils.isSet(f.fileAttributes, FileAttributes.FILE_ATTRIBUTE_HIDDEN)
                if (hidden || (!isDir && !VectorFormat.isSupportedName(n))) return@mapNotNull null
                Entry(n, join(path, n), isDir, if (isDir) -1L else f.endOfFile, f.lastWriteTime.toEpochMillis())
            }
        }
    }

    private fun normalize(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

    /** Busca por nombre en [path] y todas sus subcarpetas (como el Explorador de Windows). */
    suspend fun search(serverId: String, path: String, query: String, onProgress: (Int) -> Unit): List<Entry> = withContext(Dispatchers.IO) {
        val terms = normalize(query).split(Regex("\\s+")).filter { it.isNotBlank() }
        val out = ArrayList<Entry>()
        val queue = ArrayDeque<Pair<String, Int>>().apply { add(Pair(path, 0)) }
        var scanned = 0
        while (queue.isNotEmpty() && out.size < 2000) {
            coroutineContext.ensureActive()
            val (dir, depth) = queue.removeFirst()
            val entries = runCatching { list(serverId, dir) }.getOrElse { if (dir == path) throw it else emptyList() }
            for (e in entries) {
                if (e.isDir && depth < 20) queue.add(Pair(e.path, depth + 1))
                val k = normalize(e.name)
                if (terms.all { k.contains(it) }) out.add(e)
            }
            scanned += entries.size
            onProgress(scanned)
        }
        out
    }

    /** Descarga a la caché (reutiliza la copia si el archivo no cambió). */
    fun downloadToCache(context: Context, serverId: String, path: String, name: String, modified: Long): File {
        val dir = File(context.cacheDir, "docs").apply { mkdirs() }
        val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_").takeLast(80)
        val target = File(dir, "smb_${(serverId + path).hashCode().toUInt()}_${modified}_$safe")
        if (target.exists() && target.length() > 0) return target
        withShare(serverId) { share ->
            val s = server(serverId)!!
            share.openFile(
                smbPath(s, path), EnumSet.of(AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL,
                SMB2CreateDisposition.FILE_OPEN, null,
            ).use { f ->
                val tmp = File(target.path + ".tmp")
                f.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it, 256 * 1024) } }
                tmp.renameTo(target)
            }
        }
        return target
    }
}
