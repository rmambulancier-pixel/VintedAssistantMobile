package fr.vintedassistant.mobile.data.files

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/**
 * Petits fichiers de réglages (mots-clés, macros) : écrits hors du fil d'affichage, un par un et dans l'ordre des
 * demandes. La portée est celle de l'application : quitter l'écran n'annule pas la dernière écriture. Le texte passe
 * par un fichier voisin puis remplace l'ancien, pour ne jamais laisser un fichier à moitié écrit.
 */
object SmallFiles {
    @OptIn(ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    fun write(file: File, text: String): Job = scope.launch {
        runCatching {
            val next = File(file.path + ".tmp")
            next.writeText(text)
            if (!next.renameTo(file)) {
                file.writeText(text)
                next.delete()
            }
        }
    }
}
