package com.thapp.gamebooster.ui.boost.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.thapp.gamebooster.R
import com.thapp.gamebooster.ui.boost.catalog.CatalogActionItem
import com.thapp.gamebooster.ui.boost.catalog.CatalogOption
import com.thapp.gamebooster.ui.design.ChoiceFlow
import com.thapp.gamebooster.ui.theme.TextSecondary
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

@Composable
@Suppress("FunctionNaming")
fun FunctionValueDialog(
item: CatalogActionItem,
options: List<CatalogOption>,
onDismiss: () -> Unit,
onSubmit: (String?) -> Unit,
) {
var selectedOption by rememberSaveable(item.number) {
mutableStateOf(options.firstOrNull()?.value.orEmpty())
}
var packageText by rememberSaveable(item.number) { mutableStateOf("") }

AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(item.title) },
    text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(item.mechanism, color = TextSecondary, style = MaterialTheme.typography.bodySmall)
            if (options.isNotEmpty()) {
                ChoiceFlow {
                    options.forEach { option ->
                        FilterChip(
                            selected = selectedOption == option.value,
                            onClick = { selectedOption = option.value },
                            label = { Text(option.label) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                }
            }
            if (item.descriptor.inputKind == "package") {
                OutlinedTextField(
                    value = packageText,
                    onValueChange = { packageText = it.trim() },
                    label = { Text(stringResource(R.string.ui_package_name)) },
                    placeholder = { Text(stringResource(R.string.ui_app_package_example)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    },
    confirmButton = {
        Button(
            onClick = {
                val value = when (item.descriptor.inputKind) {
                    "package" -> "${selectedOption.ifBlank { "add" }}:$packageText"
                    "overlay" -> "TOP_START|12|green"
                    else -> selectedOption.ifBlank { null }
                }
                onSubmit(value)
            },
            enabled = item.descriptor.inputKind != "package" || packageText.contains("."),
        ) {
            Text(stringResource(R.string.ui_action_apply_4ac3b3))
        }
    },
    dismissButton = {
        TextButton(onClick = onDismiss) {
            Text(stringResource(R.string.screen_cancel))
        }
    },
)
}
