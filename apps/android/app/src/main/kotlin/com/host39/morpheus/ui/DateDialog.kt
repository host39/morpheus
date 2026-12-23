package com.host39.morpheus.ui

import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/** Picks one day that is not after [newest]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateDialog(
    day: LocalDate,
    newest: LocalDate,
    onPick: (LocalDate) -> Unit,
    onClose: () -> Unit,
) {
    val state =
        rememberDatePickerState(
            initialSelectedDateMillis = toPickerMs(day),
            selectableDates = DaysUntil(newest),
        )
    DatePickerDialog(
        onDismissRequest = onClose,
        confirmButton = {
            TextButton(
                onClick = {
                    state.selectedDateMillis?.let { onPick(toPickedDay(it)) }
                    onClose()
                },
                enabled = state.selectedDateMillis != null,
            ) {
                Text("Pick")
            }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    ) {
        DatePicker(state)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
data class DaysUntil(val newest: LocalDate) : SelectableDates {
    override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= toPickerMs(newest)

    override fun isSelectableYear(year: Int) = year <= newest.year
}

/** The picker counts a day as the milliseconds of its start in UTC. */
fun toPickerMs(day: LocalDate): Long = TimeUnit.DAYS.toMillis(day.toEpochDay())

fun toPickedDay(ms: Long): LocalDate = LocalDate.ofEpochDay(TimeUnit.MILLISECONDS.toDays(ms))
