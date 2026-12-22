package com.host39.morpheus.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun ScreenTitle(title: String, detail: String, action: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineLarge,
            )
            Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        action()
    }
}

@Composable
fun Panel(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val clicks =
        if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)
    Surface(
        modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).then(clicks),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}

@Composable
fun PrimaryButton(
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Button(onClick, modifier.heightIn(min = 52.dp), enabled, MaterialTheme.shapes.large) {
        Text(label, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun SecondaryButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    OutlinedButton(
        onClick,
        modifier.heightIn(min = 52.dp),
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Text(label, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** A choice that can be on or off. [description] tells screen readers more than the label. */
@Composable
fun Pill(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    description: String = label,
    role: Role = Role.RadioButton,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier
            .minimumInteractiveComponentSize()
            .clip(CircleShape)
            .selectable(selected, role = role, onClick = onClick)
            .semantics { contentDescription = description },
        shape = CircleShape,
        color = if (selected) colors.primary else colors.surface,
        contentColor = if (selected) colors.onPrimary else colors.onSurface,
        border = BorderStroke(1.dp, if (selected) colors.primary else colors.outlineVariant),
    ) {
        Text(
            label,
            Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

/** A bar that switches between a few views. */
@Composable
fun <Value> Segments(
    options: List<Value>,
    selected: Value,
    label: (Value) -> String,
    modifier: Modifier = Modifier,
    role: Role = Role.RadioButton,
    onSelect: (Value) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier, shape = CircleShape, color = colors.surfaceContainer) {
        Row(
            Modifier.fillMaxWidth().padding(6.dp).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            options.forEach { option ->
                val active = option == selected
                Surface(
                    Modifier.weight(1f).clip(CircleShape).selectable(active, role = role) {
                        onSelect(option)
                    },
                    color = if (active) colors.secondaryContainer else Color.Transparent,
                    contentColor = if (active) colors.onSecondaryContainer else colors.onSurface,
                ) {
                    Box(Modifier.padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                        Text(label(option))
                    }
                }
            }
        }
    }
}

/** A number with its name below. */
@Composable
fun Tile(value: String, name: String, modifier: Modifier) {
    Panel(modifier.semantics(mergeDescendants = true) {}) {
        Column {
            Text(value, style = MaterialTheme.typography.titleLarge)
            Text(
                name,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/** One of several values, with the name above them. */
@Composable
fun <Value> Choice(
    name: String,
    options: List<Value>,
    selected: Value,
    label: (Value) -> String,
    onSelect: (Value) -> Unit,
) {
    Column {
        Text(name)
        FlowRow(
            Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { option ->
                Pill(label(option), option == selected, description = "$name ${label(option)}") {
                    onSelect(option)
                }
            }
        }
    }
}

/** A value with buttons that lower and raise it. [name] tells screen readers what changes. */
@Composable
fun Stepper(name: String, value: String, onStep: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        StepButton("−", "$name Earlier Or Less") { onStep(-1) }
        Text(value, Modifier.padding(horizontal = 12.dp), fontWeight = FontWeight.SemiBold)
        StepButton("+", "$name Later Or More") { onStep(1) }
    }
}

@Composable
fun StepButton(sign: String, description: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick,
        Modifier.semantics { contentDescription = description },
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Text(sign, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
fun SettingRow(label: String, control: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f))
        control()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BottomSheet(
    title: String,
    save: String,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
    cancel: String? = "Cancel",
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismiss,
        sheetState =
            rememberBottomSheetState(
                SheetValue.Hidden,
                setOf(SheetValue.Hidden, SheetValue.Expanded),
            ),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            Modifier.padding(horizontal = 20.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                title,
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineSmall,
            )
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = content,
            )
            Row(
                Modifier.padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (cancel != null) SecondaryButton(cancel, Modifier.weight(1f), onDismiss)
                PrimaryButton(save, Modifier.weight(1f)) {
                    onSave()
                    onDismiss()
                }
            }
        }
    }
}

/** Name of a group of settings. */
@Composable
fun GroupTitle(text: String) {
    Text(
        text,
        Modifier.padding(top = 8.dp).semantics { heading() },
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontWeight = FontWeight.SemiBold,
    )
}

/** Small print below a setting. */
@Composable
fun Hint(text: String) {
    Text(
        text,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall,
    )
}
