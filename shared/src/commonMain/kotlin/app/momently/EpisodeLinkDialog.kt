package app.momently

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import app.momently.media.*
import app.momently.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
private fun episodeLabel(season: Int, number: Int, title: String): String {
    val slot = if (season == 0) stringResource(Res.string.series_special_label, number)
        else stringResource(Res.string.series_label, season, number)
    return slot + " · " + title.ifBlank { stringResource(Res.string.episode_link_untitled) }
}

@Composable
private fun EpisodeLocalIdentity(target: EpisodeIdentity, modifier: Modifier = Modifier) {
    val label = episodeLabel(target.local.season, target.local.number, target.title)
    val text = if (target.fromTvmaze) stringResource(Res.string.episode_link_tvmaze, label) else label
    Text(stringResource(Res.string.sync_local, text), modifier, style = MaterialTheme.typography.bodyMedium)
}

@Composable
internal fun EpisodeLinkRow(episode: RemoteEpisode, target: EpisodeIdentity, enabled: Boolean, onClick: () -> Unit) {
    val link = target.remoteId == null
    Column(Modifier.padding(horizontal = Gap)) {
        EpisodeLocalIdentity(target)
        if (link) {
            Text(stringResource(Res.string.episode_link_number), Modifier.testTag("episodeNumberOnly-" + episode.id),
                style = MaterialTheme.typography.bodySmall)
        }
        val prefix = if (link) "episodeLink-" else "episodeUnlink-"
        StitchTextButton(onClick, Modifier.testTag(prefix + episode.id), enabled = enabled) {
            Text(stringResource(if (link) Res.string.episode_link_review else Res.string.episode_unlink_review))
        }
    }
}

@Composable
internal fun EpisodeLinkDialog(
    profile: ServerProfile,
    binding: ServerBinding,
    episode: RemoteEpisode,
    target: EpisodeIdentity,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val link = target.remoteId == null
    StitchAlertDialog(
        scrollBody = false,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (link) Res.string.episode_link_review else Res.string.episode_unlink_review)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Gap)) {
                ProfileLabel(profile)
                Text(binding.title, style = MaterialTheme.typography.titleMedium)
                EpisodeLocalIdentity(target, Modifier.testTag("episodeLinkLocal"))
                val server = episodeLabel(episode.season, episode.number, episode.title) + " · " + episode.id
                Text(stringResource(Res.string.server_remote, server), Modifier.testTag("episodeLinkRemote"))
                if (link) {
                    Text(stringResource(Res.string.episode_link_number))
                } else if (!target.matches(episode)) {
                    Text(stringResource(Res.string.episode_unlink_old, target.remoteTitle.orEmpty(), target.remoteId.orEmpty()),
                        Modifier.testTag("episodeOldLink"), color = MaterialTheme.colorScheme.error)
                }
                Text(stringResource(if (link) Res.string.episode_link_effect else Res.string.episode_unlink_effect))
            }
        },
        confirmButton = {
            StitchButton(onConfirm, Modifier.testTag("episodeLinkConfirm")) {
                Text(stringResource(if (link) Res.string.episode_link_confirm else Res.string.episode_unlink_review))
            }
        },
        dismissButton = {
            StitchTextButton(onDismiss, Modifier.testTag("episodeLinkCancel")) { Text(stringResource(Res.string.cancel_label)) }
        },
    )
}
