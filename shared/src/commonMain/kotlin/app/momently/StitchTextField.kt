package app.momently

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

@Composable
internal fun stitchFieldColors(): TextFieldColors {
    val colors = MaterialTheme.colorScheme
    return OutlinedTextFieldDefaults.colors(
        unfocusedContainerColor = colors.surfaceContainerLowest,
        focusedContainerColor = colors.surfaceContainerLowest,
        disabledContainerColor = colors.surfaceContainerLow,
        errorContainerColor = colors.surfaceContainerLowest,
        unfocusedBorderColor = colors.outlineVariant,
        focusedBorderColor = colors.primary,
        disabledBorderColor = colors.outlineVariant,
        errorBorderColor = colors.error,
        unfocusedLabelColor = colors.onSurfaceVariant,
        focusedLabelColor = colors.primary,
        disabledLabelColor = colors.onSurface.copy(alpha = .38f),
        disabledTextColor = colors.onSurface.copy(alpha = .38f),
        errorLabelColor = colors.error,
        cursorColor = colors.primary,
        errorCursorColor = colors.error,
    )
}

// Keep the Material editing node, floating label, and supporting text together for IME and accessibility.
@Composable
internal fun StitchTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: @Composable () -> Unit,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    singleLine: Boolean = false,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    isError: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    supportingText: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        readOnly = readOnly,
        label = { ProvideTextStyle(MaterialTheme.typography.labelMedium, label) },
        placeholder = placeholder,
        leadingIcon = leadingIcon,
        supportingText = supportingText,
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        isError = isError,
        keyboardOptions = keyboardOptions,
        shape = PanelShape,
        textStyle = MaterialTheme.typography.bodyMedium,
        colors = stitchFieldColors(),
    )
}
