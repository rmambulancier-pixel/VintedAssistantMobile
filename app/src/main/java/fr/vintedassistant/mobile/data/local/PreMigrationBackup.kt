package fr.vintedassistant.mobile.data.local

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Copie de la base avant migration (issue #5, étape 3). Avant que Room n'ouvre une base d'une version plus ancienne
 * que le code, le fichier et son journal WAL sont copiés tels quels dans le dossier privé [DIR]. Les [KEEP] copies
 * les plus récentes sont gardées. Sans Android : testé sur la JVM.
 */
object PreMigrationBackup {
    const val DIR = "avant-migration"
    const val KEEP = 3

    /** Version du schéma lue dans l'en-tête SQLite (user_version, octets 60 à 63) ; null si ce n'est pas une base. */
    fun schemaVersion(db: File): Int? {
        if (!db.isFile || db.length() < 100) return null
        return try {
            RandomAccessFile(db, "r").use { f ->
                val magic = ByteArray(16).also { f.readFully(it) }
                if (String(magic, Charsets.US_ASCII) != "SQLite format 3\u0000") return null
                f.seek(60)
                f.readInt()
            }
        } catch (e: IOException) {
            null
        }
    }

    /**
     * Copie [db] dans [dir] si sa version est inférieure à [target]. Renvoie la copie, ou null si rien n'était à faire
     * ou si la copie a échoué (la migration, faite uniquement d'ajouts, se poursuit alors).
     */
    fun copyIfOlder(db: File, target: Int, dir: File, now: Long = System.currentTimeMillis()): File? {
        val version = schemaVersion(db) ?: return null
        if (version <= 0 || version >= target) return null
        return try {
            dir.mkdirs()
            val copy = File(dir, "${db.name}-v$version-$now")
            db.copyTo(copy, overwrite = true)
            File(db.path + "-wal").takeIf { it.isFile }?.copyTo(File(copy.path + "-wal"), overwrite = true)
            prune(dir)
            copy
        } catch (e: IOException) {
            null
        }
    }

    /** Copie présente : version de la base copiée, heure de la copie, taille (avec le WAL). */
    data class Copy(val version: Int, val at: Long, val bytes: Long)

    /** Copies présentes dans [dir], plus récentes d'abord (Réglages › Diagnostic). */
    fun list(dir: File): List<Copy> = dir.listFiles().orEmpty()
        .filter { it.isFile && !it.name.endsWith("-wal") }
        .mapNotNull { f ->
            val parts = f.name.split('-')
            val at = parts.lastOrNull()?.toLongOrNull() ?: return@mapNotNull null
            val v = parts.getOrNull(parts.size - 2)?.removePrefix("v")?.toIntOrNull() ?: return@mapNotNull null
            Copy(v, at, f.length() + File(f.path + "-wal").let { if (it.isFile) it.length() else 0L })
        }
        .sortedByDescending { it.at }

    private fun prune(dir: File) {
        val copies = dir.listFiles().orEmpty().filter { it.isFile && !it.name.endsWith("-wal") }
            .sortedByDescending { it.name.substringAfterLast('-').toLongOrNull() ?: 0L }
        copies.drop(KEEP).forEach { old ->
            old.delete()
            File(old.path + "-wal").delete()
        }
    }
}
