package eu.kanade.tachiyomi.source.model

import java.io.Serializable
import kotlinx.serialization.json.JsonObject

interface SChapter : Serializable {

    var url: String

    var name: String

    var chapter_number: Float

    var scanlator: String?

    var date_upload: Long

    var memo: JsonObject

    fun copyFrom(other: SChapter) {
        name = other.name
        url = other.url
        date_upload = other.date_upload
        chapter_number = other.chapter_number
        scanlator = other.scanlator
        memo = other.safeMemo()
    }

    companion object {
        fun create(): SChapter = SChapterImpl()
    }
}

fun SChapter.safeMemo(): JsonObject = try {
    memo
} catch (_: LinkageError) {
    JsonObject(emptyMap())
}
