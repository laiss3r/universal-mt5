package com.universalmt5.app.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.universalmt5.app.ui.theme.UmtColors

/**
 * A text field that shows search-style suggestions as you type. Tapping a suggestion fills the
 * field; typing any other value is always allowed (suggestions are a convenience, not a constraint).
 *
 * @param suggestions the full candidate list; [filter] narrows it by the current text.
 * @param filter returns matching suggestions for the current query (defaults to contains-match).
 */
@Composable
fun SuggestionTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    suggestions: List<String>,
    modifier: Modifier = Modifier,
    supportingText: String? = null,
    maxSuggestions: Int = 6,
    filter: (query: String, candidates: List<String>) -> List<String> = ::defaultFilter,
) {
    var focused by remember { mutableStateOf(false) }
    val matches = remember(value, suggestions, focused) {
        if (!focused) emptyList() else filter(value, suggestions).take(maxSuggestions)
    }

    Box(modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = value,
            onValueChange = {
                onValueChange(it)
                focused = true
            },
            label = { Text(label) },
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { focused = it.isFocused },
            singleLine = true,
            supportingText = supportingText?.let { { Text(it) } },
            shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = UmtColors.Brand,
                unfocusedBorderColor = UmtColors.Border,
                focusedLabelColor = UmtColors.Brand,
                cursorColor = UmtColors.Brand,
                errorBorderColor = UmtColors.Loss,
            ),
        )

        DropdownMenu(
            expanded = matches.isNotEmpty(),
            onDismissRequest = { focused = false },
            shape = RectangleShape,
            containerColor = UmtColors.SurfaceHigh,
        ) {
            Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                matches.forEach { suggestion ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                suggestion,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        onClick = {
                            onValueChange(suggestion)
                            focused = false
                        },
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
        }
    }
}

/** Case-insensitive contains-match that de-prioritises an exact (already-typed) value. */
fun defaultFilter(query: String, candidates: List<String>): List<String> {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return candidates
    val starts = candidates.filter { it.lowercase().startsWith(q) }
    val contains = candidates.filter { !it.lowercase().startsWith(q) && it.lowercase().contains(q) }
    return (starts + contains).filter { !it.equals(query, ignoreCase = true) }
}
