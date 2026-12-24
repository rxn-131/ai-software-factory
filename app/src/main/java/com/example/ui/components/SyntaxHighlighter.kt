package com.example.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import com.example.ui.theme.Amber400
import com.example.ui.theme.Cyan400
import com.example.ui.theme.Emerald400
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.Violet400

class CodeSyntaxVisualTransformation(private val language: String) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        return TransformedText(
            text = highlightCode(text.text, language),
            offsetMapping = OffsetMapping.Identity
        )
    }
}

fun highlightCode(code: String, language: String): AnnotatedString {
    if (code.length > 25_000) {
        return AnnotatedString(code)
    }
    return buildAnnotatedString {
        append(code)
        addStyle(SpanStyle(color = TextPrimary), 0, code.length)

        val keywordPattern = when (language.lowercase()) {
            "kotlin" -> """\b(package|import|class|interface|object|fun|val|var|if|else|when|for|while|return|suspend|override|private|public|data|sealed|enum|true|false|null)\b"""
            "javascript", "jsx", "typescript", "tsx" -> """\b(import|export|from|default|function|const|let|var|return|if|else|for|while|switch|case|break|async|await|try|catch|class|extends|new|typeof|true|false|null|undefined)\b"""
            "css" -> """\b(display|grid|flex|color|background|border|padding|margin|font-size|font-family|border-radius|width|height|min-height|max-width|align-items|justify-content|gap|position|transition|cursor)\b"""
            else -> """\b(true|false|null)\b"""
        }

        // Keywords
        Regex(keywordPattern).findAll(code).forEach { m ->
            addStyle(SpanStyle(color = Violet400, fontWeight = FontWeight.Medium), m.range.first, m.range.last + 1)
        }

        // HTML / XML tags
        if (language.lowercase() in listOf("html", "xml", "jsx", "tsx")) {
            Regex("""</?[a-zA-Z0-9-]+>?""").findAll(code).forEach { m ->
                addStyle(SpanStyle(color = Cyan400), m.range.first, m.range.last + 1)
            }
        }

        // Numbers
        Regex("""\b\d+(\.\d+)?(px|rem|em|%|dp|sp)?\b""").findAll(code).forEach { m ->
            addStyle(SpanStyle(color = Amber400), m.range.first, m.range.last + 1)
        }

        // Strings
        Regex(""""([^"\\]|\\.)*"|'([^'\\]|\\.)*'|`([^`\\]|\\.)*`""").findAll(code).forEach { m ->
            addStyle(SpanStyle(color = Emerald400), m.range.first, m.range.last + 1)
        }

        // Comments (last so comments override inner tokens)
        Regex("""//[^\n]*|/\*[\s\S]*?\*/|<!--[\s\S]*?-->""").findAll(code).forEach { m ->
            addStyle(SpanStyle(color = TextMuted), m.range.first, m.range.last + 1)
        }
    }
}
