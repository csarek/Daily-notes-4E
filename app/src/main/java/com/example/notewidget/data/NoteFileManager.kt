package com.example.notewidget.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile

class NoteFileManager(private val context: Context) {

    private val prefs by lazy {
        context.getSharedPreferences("note_prefs", Context.MODE_PRIVATE)
    }

    fun saveRootUri(uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(uri, flags)
        prefs.edit().putString("root_folder_uri", uri.toString()).apply()
        synchronized(lock) {
            cache = null
            cacheRoot = null
        }
    }

    fun getRootUri(): Uri? {
        val s = prefs.getString("root_folder_uri", null) ?: return null
        return Uri.parse(s)
    }

    /** Igaz, ha van mentett mappa ÉS az engedély még érvényes. */
    fun hasValidRoot(): Boolean {
        val root = getRootUri() ?: return false
        return context.contentResolver.persistedUriPermissions.any {
            it.uri == root && it.isReadPermission && it.isWritePermission
        }
    }

    // ---------------------------------------------------------------------
    // Fájlkeresés: gyorsítótárazott, egylekérdezéses index + lassú, bevált tartalék
    // ---------------------------------------------------------------------

    /** A mappa fájljai (név -> URI) egyetlen lekérdezéssel. null = a lekérdezés NEM sikerült. */
    private fun queryIndex(root: Uri): Map<String, Uri>? {
        return try {
            val treeDocId = DocumentsContract.getTreeDocumentId(root)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(root, treeDocId)
            val cursor = context.contentResolver.query(
                childrenUri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME
                ),
                null, null, null
            ) ?: return null
            val result = HashMap<String, Uri>()
            cursor.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    val name = c.getString(1) ?: continue
                    result[name] = DocumentsContract.buildDocumentUriUsingTree(root, id)
                }
            }
            result
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    /** Frissíti a gyorsítótárat. Sikertelen lekérdezésnél null, a régi cache érintetlen marad. */
    private fun refresh(root: Uri): Map<String, Uri>? {
        val fresh = queryIndex(root) ?: return null
        cacheRoot = root
        cache = fresh
        cacheTime = SystemClock.elapsedRealtime()
        return fresh
    }

    /** A régi, lassú, de bevált keresés (DocumentFile). */
    private fun slowFind(root: Uri, candidates: List<String>): Uri? {
        return try {
            val dir = DocumentFile.fromTreeUri(context, root) ?: return null
            val files = dir.listFiles().filter { it.name in candidates }
            candidates.firstNotNullOfOrNull { c -> files.firstOrNull { it.name == c } }?.uri
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    /**
     * Megkeresi az adott nap fájlját. Sorrend: 2026_10_30.md, 2026_10_30.txt,
     * 2026-10-30.md, 2026-10-30.txt.
     *
     * verify = true: kötelezően friss ellenőrzés (létrehozás előtt), a régi cache-nek
     * nem hisz. Ha a gyors út nem működik, a lassú, megbízható keresésre vált.
     */
    private fun findNoteUri(root: Uri, dateString: String, verify: Boolean = false): Uri? =
        synchronized(lock) {
            val dashed = dateString.replace('_', '-')
            val candidates = listOf("$dateString.md", "$dateString.txt", "$dashed.md", "$dashed.txt")
            val now = SystemClock.elapsedRealtime()

            var index: Map<String, Uri>? = if (cacheRoot == root) cache else null
            var refreshed = false

            if (index == null || verify || now - cacheTime > MAX_AGE_MS) {
                val fresh = refresh(root)
                if (fresh != null) {
                    index = fresh
                    refreshed = true
                } else if (verify) {
                    index = null // ellenőrzésnél nem bízunk a régi gyorsítótárban
                }
            }

            var hit: Uri? = index?.let { m -> candidates.firstNotNullOfOrNull { m[it] } }

            // Nincs találat: lehet, hogy közben kívülről jött létre a fájl (szinkron, Obsidian)
            if (hit == null && index != null && !refreshed && now - cacheTime > MIN_RECHECK_MS) {
                val fresh = refresh(root)
                if (fresh != null) {
                    index = fresh
                    hit = candidates.firstNotNullOfOrNull { fresh[it] }
                }
            }

            if (index == null) slowFind(root, candidates) else hit
        }

    // ---------------------------------------------------------------------
    // Olvasás / írás
    // ---------------------------------------------------------------------

    fun readNoteForDate(dateString: String): String =
        synchronized(lock) { readLocked(dateString) }

    private fun readLocked(dateString: String): String {
        val root = getRootUri() ?: return ""
        for (attempt in 0..1) {
            // 2. próbálkozásnál (elavult URI esetén) friss ellenőrzéssel
            val uri = findNoteUri(root, dateString, verify = attempt == 1) ?: return ""
            try {
                return context.contentResolver.openInputStream(uri)?.use { input ->
                    input.readBytes().toString(Charsets.UTF_8)
                } ?: ""
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
        return ""
    }

    fun saveNoteForDate(dateString: String, content: String) {
        synchronized(lock) { saveLocked(dateString, content) }
    }

    private fun saveLocked(dateString: String, content: String) {
        val root = getRootUri() ?: return
        val bytes = content.toByteArray(Charsets.UTF_8)

        val uri = findNoteUri(root, dateString)
            ?: findNoteUri(root, dateString, verify = true) // létrehozás előtt biztosra megyünk
            ?: createNote(root, dateString)
            ?: return

        if (!write(uri, bytes)) {
            // Elavult URI lehet: friss kereséssel még egyszer megpróbáljuk
            val retry = findNoteUri(root, dateString, verify = true) ?: return
            write(retry, bytes)
        }
    }

    private fun write(uri: Uri, bytes: ByteArray): Boolean {
        return try {
            // "wt" = írás + a fájl tartalmának törlése előtte
            context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                out.write(bytes)
            } != null
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    private fun createNote(root: Uri, dateString: String): Uri? {
        return try {
            val dir = DocumentFile.fromTreeUri(context, root) ?: return null
            val name = "$dateString.${NoteDate.EXTENSION}"
            val file = dir.createFile("text/markdown", name) ?: return null
            // A gyorsítótárba is beírjuk, hogy a következő mentés már megtalálja
            val c = cache
            if (cacheRoot == root && c != null) {
                cache = c + ((file.name ?: name) to file.uri)
            }
            file.uri
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    companion object {
        /** Minden fájlművelet sorban fut (az app és a widget között is). */
        private val lock = Any()

        private var cacheRoot: Uri? = null
        private var cache: Map<String, Uri>? = null
        private var cacheTime = 0L

        private const val MAX_AGE_MS = 30_000L   // ennyi idő után a cache frissül
        private const val MIN_RECHECK_MS = 3_000L // hiányzó fájlnál ennyi idő után ellenőrzünk újra
    }
}
