package com.example.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Hand-drawn graphite inputs, dropdowns, checkboxes, radios, switches, sliders,
 * search boxes, and selectors for CTECS Pencil Art mode.
 */

@Composable
fun PencilOutlinedTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    singleLine: Boolean = true,
    enabled: Boolean = true,
    isError: Boolean = false,
    numeric: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null
) {
    val c = CtecsTheme.colors
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        singleLine = singleLine,
        isError = isError,
        label = label?.let {
            {
                Text(
                    it,
                    fontFamily = PencilHandFontFamily,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        placeholder = placeholder?.let {
            {
                Text(
                    it,
                    fontFamily = PencilHandFontFamily,
                    fontSize = 13.sp,
                    color = c.textMuted
                )
            }
        },
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        keyboardOptions = if (numeric && keyboardOptions == KeyboardOptions.Default) {
            KeyboardOptions(keyboardType = KeyboardType.Number)
        } else {
            keyboardOptions
        },
        keyboardActions = keyboardActions,
        shape = RoundedCornerShape(5.dp),
        textStyle = TextStyle(
            fontFamily = if (numeric) PencilNumeralFontFamily else PencilHandFontFamily,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = c.textPrimary
        ),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = c.surface,
            unfocusedContainerColor = c.secondarySurface.copy(alpha = 0.65f),
            disabledContainerColor = c.secondarySurface.copy(alpha = 0.35f),
            focusedBorderColor = c.accent,
            unfocusedBorderColor = c.outline,
            disabledBorderColor = c.subtleSeparator,
            errorBorderColor = c.error,
            focusedLabelColor = c.accent,
            unfocusedLabelColor = c.textSecondary,
            cursorColor = c.accent,
            focusedTextColor = c.textPrimary,
            unfocusedTextColor = c.textPrimary
        )
    )
}

@Composable
fun PencilTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    singleLine: Boolean = true,
    enabled: Boolean = true
) = PencilOutlinedTextField(
    value = value,
    onValueChange = onValueChange,
    modifier = modifier,
    label = label,
    placeholder = placeholder,
    singleLine = singleLine,
    enabled = enabled
)

@Composable
fun PencilNumberField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    keyboardOptions: KeyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    keyboardActions: KeyboardActions = KeyboardActions.Default
) = PencilOutlinedTextField(
    value = value,
    onValueChange = onValueChange,
    label = label,
    numeric = true,
    keyboardOptions = keyboardOptions,
    keyboardActions = keyboardActions,
    modifier = modifier
)

@Composable
fun PencilSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    PencilOutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = placeholder,
        singleLine = true,
        leadingIcon = {
            Icon(
                PencilArtActionIcons.Search,
                contentDescription = null,
                tint = c.textSecondary,
                modifier = Modifier.size(19.dp)
            )
        },
        trailingIcon = if (value.isNotEmpty()) {
            {
                PencilIconButton(
                    icon = PencilArtActionIcons.Clear,
                    contentDescription = "Clear",
                    onClick = { onValueChange("") },
                    tint = c.textSecondary,
                    iconSize = 18.dp
                )
            }
        } else {
            null
        },
        modifier = modifier.fillMaxWidth()
    )
}

@Composable
fun PencilDropdown(
    label: String,
    options: List<String>,
    selectedOption: String,
    onOptionSelected: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    var expanded by remember { mutableStateOf(false) }

    Box(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(c.surface)
                .pencilOutline(if (expanded) c.accent else c.outline, 1.05.dp, 5.dp)
                .clickable { expanded = true }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Text(label, color = c.textSecondary, fontFamily = PencilHandFontFamily, fontSize = 10.5.sp)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = selectedOption,
                    color = c.textPrimary,
                    fontFamily = PencilHandFontFamily,
                    fontSize = 13.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = PencilArtActionIcons.ChevronRight,
                    contentDescription = null,
                    tint = c.textSecondary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = c.surface
        ) {
            options.forEach { opt ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = opt,
                            color = if (opt == selectedOption) c.accent else c.textPrimary,
                            fontFamily = PencilHandFontFamily,
                            fontSize = 13.sp,
                            fontWeight = if (opt == selectedOption) FontWeight.Bold else FontWeight.Normal
                        )
                    },
                    onClick = {
                        expanded = false
                        onOptionSelected(opt)
                    }
                )
            }
        }
    }
}

@Composable
fun PencilCheckbox(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null
) {
    val c = CtecsTheme.colors
    Row(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .heightIn(min = 48.dp)
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Canvas(modifier = Modifier.size(22.dp)) {
            val s = size.minDimension
            val boxPath = Path().apply {
                moveTo(2f, 2.5f)
                lineTo(s - 2f, 2f)
                lineTo(s - 2.4f, s - 2f)
                lineTo(2.2f, s - 2.2f)
                close()
            }
            drawPath(
                boxPath,
                color = if (checked) c.accent else c.outline,
                style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            if (checked) {
                val tick = Path().apply {
                    moveTo(s * 0.22f, s * 0.54f)
                    lineTo(s * 0.44f, s * 0.76f)
                    lineTo(s * 0.80f, s * 0.28f)
                }
                drawPath(
                    tick,
                    color = c.accent,
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
        }
        if (!label.isNullOrBlank()) {
            Spacer(modifier = Modifier.width(8.dp))
            Text(label, color = c.textPrimary, fontFamily = PencilHandFontFamily, fontSize = 13.5.sp)
        }
    }
}

@Composable
fun PencilRadioButton(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null
) {
    val c = CtecsTheme.colors
    Row(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Canvas(modifier = Modifier.size(22.dp)) {
            val r = size.minDimension * 0.42f
            val center = Offset(size.width / 2f, size.height / 2f)
            drawCircle(
                color = if (selected) c.accent else c.outline,
                radius = r,
                center = center,
                style = Stroke(width = 1.55.dp.toPx())
            )
            if (selected) {
                drawCircle(color = c.accent, radius = r * 0.52f, center = center)
            }
        }
        if (!label.isNullOrBlank()) {
            Spacer(modifier = Modifier.width(8.dp))
            Text(label, color = c.textPrimary, fontFamily = PencilHandFontFamily, fontSize = 13.5.sp)
        }
    }
}

@Composable
fun PencilSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .size(width = 48.dp, height = 32.dp)
            .clickable { onCheckedChange(!checked) },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(width = 44.dp, height = 24.dp)) {
            val trackPath = Path().apply {
                val r = size.height / 2f
                moveTo(r, 2f)
                lineTo(size.width - r, 2f)
                quadraticTo(size.width - 2f, r, size.width - r, size.height - 2f)
                lineTo(r, size.height - 2f)
                quadraticTo(2f, r, r, 2f)
            }
            drawPath(
                trackPath,
                color = if (checked) c.accent.copy(alpha = 0.22f) else c.secondarySurface
            )
            drawPath(
                trackPath,
                color = if (checked) c.accent else c.outline,
                style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            val thumbX = if (checked) size.width - 12.dp.toPx() else 12.dp.toPx()
            drawCircle(
                color = if (checked) c.accent else c.textPrimary,
                radius = 7.dp.toPx(),
                center = Offset(thumbX, size.height / 2f)
            )
        }
    }
}

@Composable
fun PencilSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f
) {
    val c = CtecsTheme.colors
    Slider(
        value = value,
        onValueChange = onValueChange,
        valueRange = valueRange,
        modifier = modifier,
        colors = SliderDefaults.colors(
            thumbColor = c.accent,
            activeTrackColor = c.accent,
            inactiveTrackColor = c.outline.copy(alpha = 0.45f)
        )
    )
}

@Composable
fun PencilFilePickerButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector = PencilArtActionIcons.Upload
) = PencilOutlinedButton(
    text = label,
    icon = icon,
    onClick = onClick,
    modifier = modifier
)

@Composable
fun PencilTabSelector(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    Row(modifier = modifier.fillMaxWidth()) {
        tabs.forEachIndexed { idx, title ->
            val selected = idx == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .clickable { onSelect(idx) }
                    .then(
                        if (selected) {
                            Modifier.pencilUnderline(c.accent, strokeWidth = 2.dp, horizontalInset = 6.dp)
                        } else {
                            Modifier.pencilUnderline(c.subtleSeparator, strokeWidth = 0.8.dp, horizontalInset = 2.dp)
                        }
                    )
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = title,
                    color = if (selected) c.accent else c.textSecondary,
                    fontFamily = if (selected) PencilHeadingFontFamily else PencilHandFontFamily,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun PencilSegmentedSelector(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) = PencilSegmentedButton(options = options, selectedIndex = selectedIndex, onSelect = onSelect, modifier = modifier)
