package de.gnos.mobile.ui

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink

/** Ein im Text gefundener Link; [start]/[end] sind Zeichenpositionen in der Vorlage. */
internal data class TextLink(val start: Int, val end: Int, val url: String)

private val URL_PATTERN = Regex(
    pattern = """(?:https?://|(?<![A-Za-z0-9])www\.)[A-Za-z0-9][^\s<>"']*""",
    option = RegexOption.IGNORE_CASE,
)

/**
 * Findet http(s)- und www-Adressen in einem Text. Satzzeichen und nicht
 * zugehoerige schliessende Klammern am Ende werden nicht als Link gewertet.
 */
internal fun findLinks(text: String): List<TextLink> {
    if (text.isEmpty()) return emptyList()
    val links = ArrayList<TextLink>()
    for (match in URL_PATTERN.findAll(text)) {
        var start = match.range.first
        var end = match.range.last + 1
        while (end > start && text[end - 1] in ".,;:!?\"'") end--
        while (end > start && text[end - 1] == ')') {
            val candidate = text.substring(start, end)
            if (candidate.count { it == '(' } >= candidate.count { it == ')' }) break
            end--
        }
        while (end > start && text[end - 1] in ".,;:!?\"'") end--
        val raw = text.substring(start, end)
        val hasScheme = raw.startsWith("http://", ignoreCase = true) ||
            raw.startsWith("https://", ignoreCase = true)
        val schemeEnd = if (hasScheme) raw.indexOf("://") + 3 else 0
        if (raw.length <= schemeEnd) continue
        val url = if (hasScheme) raw else "https://$raw"
        links.add(TextLink(start, end, url))
    }
    return links
}

/**
 * Text mit anklickbaren Links (Oeffnen im Browser). Links werden cyan
 * unterstrichen dargestellt; der uebrige Text bleibt unveraendert.
 */
@Composable
internal fun LinkedText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    linkColor: Color = HudAccent,
) {
    val links = remember(text) { findLinks(text) }
    if (links.isEmpty()) {
        Text(text = text, modifier = modifier, style = style, color = color)
        return
    }
    val annotated = remember(text, links, linkColor) {
        buildAnnotatedString {
            val linkStyle = TextLinkStyles(
                style = SpanStyle(
                    color = linkColor,
                    fontWeight = FontWeight.Medium,
                    textDecoration = TextDecoration.Underline,
                ),
            )
            var pos = 0
            for (link in links) {
                append(text.substring(pos, link.start))
                withLink(LinkAnnotation.Url(link.url, linkStyle)) {
                    append(text.substring(link.start, link.end))
                }
                pos = link.end
            }
            append(text.substring(pos))
        }
    }
    Text(text = annotated, modifier = modifier, style = style, color = color)
}
