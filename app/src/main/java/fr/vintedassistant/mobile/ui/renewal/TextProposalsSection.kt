package fr.vintedassistant.mobile.ui.renewal

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import fr.vintedassistant.mobile.ai.AssistantResult
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.ListingDraft
import fr.vintedassistant.mobile.domain.ListingRenewal
import fr.vintedassistant.mobile.domain.ListingTemplate
import fr.vintedassistant.mobile.domain.TextProposal
import fr.vintedassistant.mobile.domain.AttributeCheck
import fr.vintedassistant.mobile.domain.TextProposals
import fr.vintedassistant.mobile.domain.TextStructure
import fr.vintedassistant.mobile.domain.WordingCheck
import fr.vintedassistant.mobile.ui.Field
import kotlinx.coroutines.launch

/** Proposition affichée ; [id] suit la carte pendant qu'on modifie son texte. */
private data class Shown(val id: Int, val proposal: TextProposal)

private val ShownSaver = Saver<List<Shown>, ArrayList<String>>(
    save = { l -> ArrayList(l.flatMap { listOf(it.id.toString(), it.proposal.title, it.proposal.description, it.proposal.byAi.toString(), it.proposal.structure?.name.orEmpty()) }) },
    restore = { l -> l.chunked(5) { (id, t, d, ai, s) -> Shown(id.toInt(), TextProposal(t, d, ai.toBoolean(), TextStructure.entries.firstOrNull { it.name == s })) } },
)

/**
 * Propositions de textes pour la rotation. Elles restent à l'écran, modifiables, tant que l'utilisateur ne les garde
 * pas ; [ai] est null quand l'IA est désactivée dans les réglages.
 */
@Composable
fun TextProposalsSection(
    article: Article?,
    templates: List<ListingTemplate>,
    ai: (suspend (Article, List<String>) -> AssistantResult<List<ListingDraft>>)?,
    onKeep: (String, String) -> Unit,
    onOpenArticle: (Long) -> Unit,
) {
    if (article == null) {
        Text("Aucune fiche décrite pour ce bijou : complète d'abord une fiche pour obtenir des propositions.", style = MaterialTheme.typography.bodySmall)
        return
    }
    val scope = rememberCoroutineScope()
    var shown by rememberSaveable(article.id, stateSaver = ShownSaver) { mutableStateOf(emptyList()) }
    var next by rememberSaveable(article.id) { mutableStateOf(0) }
    var note by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun show(list: List<TextProposal>) {
        shown = shown + list.map { Shown(next++, it) }
    }
    val attributes = TextProposals.attributes(article)
    Text(
        if (attributes.isEmpty()) "La fiche n° ${article.id} n'a ni matière, ni couleur, ni dimensions, ni état : rien à reformuler."
        else "D'après la fiche n° ${article.id} : " + attributes.joinToString(", ") { it.second } + if (article.material.isBlank()) ". Matière non renseignée." else ".",
        style = MaterialTheme.typography.bodySmall,
    )
    if (attributes.isEmpty() || article.material.isBlank()) TextButton(onClick = { onOpenArticle(article.id) }) { Text("Compléter la fiche") }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = {
                val known = templates + shown.map { ListingTemplate(0, "", it.proposal.title, it.proposal.description, 0) }
                val list = TextProposals.local(article, known)
                show(list)
                note = if (list.isEmpty()) "Pas d'autre formulation avec ces attributs. Complète la fiche ou écris un texte." else null
            },
            enabled = attributes.isNotEmpty() && !busy,
            modifier = Modifier.weight(1f),
        ) { Text("Proposer des textes") }
        if (ai != null) OutlinedButton(
            onClick = {
                busy = true
                scope.launch {
                    try {
                        val known = shown.map { it.proposal }
                        val result = ai(article, templates.map { it.title } + known.map { it.title })
                        val list = TextProposals.fromAi(result.value, article, templates, known)
                        show(list)
                        note = result.note ?: if (list.isEmpty()) "L'IA a repris des textes déjà connus." else null
                    } finally {
                        busy = false
                    }
                }
            },
            enabled = !busy,
            modifier = Modifier.weight(1f),
        ) { Text(if (busy) "Rédaction…" else "IA du téléphone") }
    }
    note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    shown.forEach { s ->
        key(s.id) {
            ProposalCard(
                s.proposal, article, TextProposals.sameShape(s.proposal.description, templates),
                onChange = { p -> shown = shown.map { if (it.id == s.id) it.copy(proposal = p) else it } },
                onKeep = { onKeep(s.proposal.title, s.proposal.description); shown = shown.filter { it.id != s.id } },
                onDrop = { shown = shown.filter { it.id != s.id } },
            )
        }
    }
}

@Composable
fun ProposalCard(proposal: TextProposal, article: Article, twin: ListingTemplate?, onChange: (TextProposal) -> Unit, onKeep: () -> Unit, onDrop: () -> Unit) {
    val text = proposal.title + "\n" + proposal.description
    val problem = ListingRenewal.problem(proposal.title, proposal.description)
    val checks = TextProposals.check(text, article)
    val hits = WordingCheck.hits(text)
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text((if (proposal.byAi) "Proposition de l'IA" else proposal.structure?.label ?: "Proposition") + ", à relire", style = MaterialTheme.typography.labelMedium)
            Field(if (proposal.title.isBlank()) "Titre (vide : celui de la fiche)" else "Titre", proposal.title, { onChange(proposal.copy(title = it)) }, singleLine = false)
            Field("Description", proposal.description, { onChange(proposal.copy(description = it)) }, singleLine = false, minLines = 3)
            problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            checks.forEach { c ->
                Text(
                    c.label + when (c.status) {
                        AttributeCheck.Status.OK -> " : conforme à la fiche"
                        AttributeCheck.Status.MISSING -> " : absent du texte"
                        AttributeCheck.Status.CONFLICT -> " : « ${c.detail} » ne correspond pas à la fiche"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (c.status == AttributeCheck.Status.CONFLICT) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (twin != null) Text("Même structure que le texte ${twin.position + 1} de la rotation.", style = MaterialTheme.typography.bodySmall)
            if (hits.isNotEmpty()) Text(WordingCheck.line(hits), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onKeep, enabled = problem == null && !TextProposals.blocks(checks)) { Text("Garder dans la rotation") }
                TextButton(onClick = onDrop) { Text("Écarter") }
            }
        }
    }
}
