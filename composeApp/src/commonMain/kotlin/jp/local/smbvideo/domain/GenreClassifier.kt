package jp.local.smbvideo.domain

object GenreClassifier {
    private val englishWord = Regex("[a-z]+")
    private val fullWidthLetters = Regex("[ａ-ｚ]+")
    private val numberedEpisode = Regex("第[ 　]*[0-9０-９〇零一二三四五六七八九十百千万]+[ 　]*話(?!題|者|法|術)")
    // ドライブ and ライブラリ contain ライブ, while バンドライブ names a band performance.
    private val japaneseLive = Regex("(?:バンド|(?<!ド))ライブ(?!ラリ)")
    private val esports = Regex("(?<![a-z])e(?:スポーツ|[- ]sports(?![a-z]))")
    private val rules = linkedMapOf(
        MediaGenre.LIVE_ACTION to setOf("real", "実写"),
        MediaGenre.GAMING to setOf("game", "games", "gaming", "gameplay", "esports", "ゲーム", "実況プレイ"),
        MediaGenre.EDUCATION to setOf("tutorial", "tutorials", "lesson", "lessons", "講座", "解説", "学習"),
        MediaGenre.TRAVEL to setOf("travel", "旅行", "風景", "散歩"),
        MediaGenre.ANIMATION to setOf("anime", "animation", "animations", "cartoon", "cartoons", "アニメ"),
        MediaGenre.DRAMA to setOf("drama", "dramas", "series", "episode", "episodes", "ドラマ"),
        MediaGenre.MUSIC to setOf("music", "concert", "concerts", "live", "mv", "音楽", "ライブ"),
        MediaGenre.SPORTS to setOf("sport", "sports", "soccer", "football", "baseball", "tennis", "スポーツ", "試合", "野球", "サッカー"),
        MediaGenre.FAMILY to setOf("family", "families", "kids", "baby", "babies", "子供", "家族"),
        MediaGenre.DOCUMENTARY to setOf("documentary", "documentaries", "nature", "history", "science", "ドキュメンタリー", "自然", "歴史"),
        MediaGenre.MOVIE to setOf("movie", "movies", "cinema", "film", "films", "映画"),
    )

    fun classify(path: String): Set<MediaGenre> {
        val fullPath = path.replace('\\', '/').lowercase()
        val extensionStart = fullPath.lastIndexOf('.')
        val stem = if (extensionStart > fullPath.lastIndexOf('/') + 1) {
            fullPath.substring(0, extensionStart)
        } else fullPath
        val normalized = fullWidthLetters.replace(stem) { match ->
            buildString(match.value.length) {
                for (letter in match.value) append('a' + (letter - 'ａ'))
            }
        }
        val words = englishWord.findAll(normalized).map { it.value }.toHashSet()
        val matches = rules
            .filterValues { keywords -> keywords.any { word ->
                when {
                    word == "episode" -> word in words || numberedEpisode.containsMatchIn(normalized)
                    word == "ライブ" -> japaneseLive.containsMatchIn(normalized)
                    word.first() in 'a'..'z' -> word in words
                    else -> word in normalized
                }
            } }
            .keys
        // 実況 also describes sports commentary. An explicit gameplay cue still wins there.
        if (esports.containsMatchIn(normalized) || ("実況" in normalized && MediaGenre.SPORTS !in matches)) {
            return matches + MediaGenre.GAMING
        }
        return matches.ifEmpty { setOf(MediaGenre.OTHER) }
    }

    fun folder(path: String): String = path.replace('\\', '/').trim('/').substringBeforeLast('/', "")

    /** Exact directory boundaries, most-specific rule first; never cross a source. */
    fun classify(path: String, sourceId: String, rules: List<FolderGenreRule>): Set<MediaGenre> =
        folderRule(path, sourceId, rules)?.genres ?: classify(path)

    internal fun folderRule(path: String, sourceId: String, rules: List<FolderGenreRule>): FolderGenreRule? {
        val parent = folder(path)
        return rules.filter { rule ->
            rule.sourceId == sourceId && (rule.folder.isEmpty() || parent == rule.folder || parent.startsWith(rule.folder + "/"))
        }.maxByOrNull { it.folder.length }
    }
}

data class FolderGenreRule(val sourceId: String, val folder: String, val genres: Set<MediaGenre>)
