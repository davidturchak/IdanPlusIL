package com.idanplusil.tv.ui.vod

import android.content.Intent
import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import com.idanplusil.resolver.vod.VodError
import com.idanplusil.resolver.vod.VodResult
import com.idanplusil.tv.R
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

/**
 * For text that comes from a broadcaster's catalogue (titles, section names),
 * which is mostly Hebrew inside an LTR app. The paragraph takes its direction
 * from its first strong character, so Start is the right edge for Hebrew and
 * the left for English. The Text must also span its slot ([Modifier.fillMaxWidth]):
 * a wrap-width Text is placed at the layout's start whatever its alignment.
 */
fun TextStyle.catalogueText(): TextStyle =
    merge(TextStyle(textDirection = TextDirection.Content, textAlign = TextAlign.Start))

/**
 * For a line under a catalogue title that may have no letters of its own (a
 * date, a duration): it sits on the title's edge. Only the alignment follows the
 * title; the line keeps its own direction, because an RTL paragraph would
 * reorder "17:10 - 18.12.26" into "18.12.26 - 17:10".
 */
fun TextStyle.catalogueText(followTitle: String): TextStyle = merge(
    TextStyle(
        textDirection = TextDirection.Content,
        textAlign = if (startsRightToLeft(followTitle)) TextAlign.Right else TextAlign.Start,
    )
)

/** Whether the first strong (letter) character of [text] is right-to-left, as the Unicode bidi algorithm decides a paragraph. */
internal fun startsRightToLeft(text: String): Boolean {
    for (ch in text) {
        when (Character.getDirectionality(ch)) {
            Character.DIRECTIONALITY_RIGHT_TO_LEFT,
            Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> return true
            Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return false
        }
    }
    return false
}

/** One screen's worth of catalogue data on its way in. */
@Immutable
sealed interface Loadable<out T> {
    data object Loading : Loadable<Nothing>
    data class Ready<T>(val value: T) : Loadable<T>
    data class Failed(val error: VodError) : Loadable<Nothing>
}

fun <T> VodResult<T>.toLoadable(): Loadable<T> = when (this) {
    is VodResult.Ok -> Loadable.Ready(value)
    is VodResult.Failed -> Loadable.Failed(error)
}

fun VodError.messageRes(): Int = when (this) {
    VodError.Network -> R.string.vod_error_network
    VodError.Blocked -> R.string.vod_error_blocked
    VodError.Parse -> R.string.vod_error_parse
    VodError.Unplayable -> R.string.vod_error_unplayable
    VodError.Disabled -> R.string.vod_error_disabled
}

/**
 * Catalogue objects travel between Activities as JSON extras. They are small
 * (a title, a key, an image URL), and the receiving screen needs the whole
 * object to ask for the next level, not an id to look up.
 */
internal object VodExtras {
    private val json = Json { ignoreUnknownKeys = true }

    fun <T> put(intent: Intent, name: String, serializer: KSerializer<T>, value: T): Intent =
        intent.putExtra(name, json.encodeToString(serializer, value))

    fun <T> get(intent: Intent, name: String, serializer: KSerializer<T>): T? =
        intent.getStringExtra(name)?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }
}
