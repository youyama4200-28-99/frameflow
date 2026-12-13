package jp.local.smbvideo.presentation.player

import jp.local.smbvideo.domain.MediaTrack

internal fun trackMenuEntries(tracks: List<MediaTrack>, reservedLabel: String? = null): List<Pair<MediaTrack, String>> {
    val labels = tracks.map { track ->
        val language = track.language.orEmpty().trim()
        val title = track.label.trim()
        when {
            title.isEmpty() -> language
            language.isEmpty() || title.equals(language, ignoreCase = true) -> title
            else -> "$language · $title"
        }
    }
    val numberEntries = labels.any { it.isEmpty() || it == reservedLabel } || labels.distinct().size != labels.size
    return tracks.mapIndexed { index, track ->
        val label = labels[index]
        val text = when {
            !numberEntries -> label
            label.isEmpty() -> "トラック ${index + 1}"
            else -> "${index + 1} · $label"
        }
        track to text
    }
}
