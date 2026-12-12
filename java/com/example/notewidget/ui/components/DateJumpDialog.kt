package com.example.notewidget.ui.components

import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.example.notewidget.R
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Havi naptár: a kiválasztott napra ugrik a szerkesztő. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateJumpDialog(
    initialDate: LocalDate,
    onDateChosen: (LocalDate) -> Unit,
    onDismiss: () -> Unit
) {
    // A Material naptár UTC-éjfélben adja a napot (ezredmásodpercben)
    val state = rememberDatePickerState(
        initialSelectedDateMillis = initialDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    )

    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    val millis = state.selectedDateMillis
                    if (millis != null) {
                        onDateChosen(Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate())
                    }
                    onDismiss()
                }
            ) {
                Text(stringResource(R.string.pick_ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.pick_cancel))
            }
        }
    ) {
        DatePicker(state = state)
    }
}
