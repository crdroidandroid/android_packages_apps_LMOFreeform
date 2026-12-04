/*
 * SPDX-FileCopyrightText: DerpFest AOSP
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-FileCopyrightText: 2026 kenway214
 * SPDX-License-Identifier: Apache-2.0
 */

package com.libremobileos.sidebar.ui.sidebar

import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.android.settingslib.spa.framework.compose.LocalNavController
import com.android.settingslib.spa.framework.compose.NavControllerWrapper
import com.android.settingslib.spa.widget.scaffold.SettingsScaffold
import com.libremobileos.sidebar.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SidebarCustomizationSettingsPage(
    sharedPrefs: SharedPreferences,
    onBack: () -> Unit = {},
    onSettingChanged: () -> Unit = {}
) {
    var transparency by remember { mutableStateOf(sharedPrefs.getFloat("slider_transparency", 0.80f)) }
    var sliderLength by remember { mutableStateOf(sharedPrefs.getInt("slider_length", 200)) }
    var sliderWidth by remember { mutableStateOf(sharedPrefs.getInt("slider_width", 100)) }
    var position by remember { mutableStateOf(sharedPrefs.getInt("sideline_position_x", 1)) }
    var columnCount by remember { mutableStateOf(sharedPrefs.getInt("sidebar_columns", 1)) }
    var iconSize by remember { mutableStateOf(sharedPrefs.getInt("sidebar_icon_size", 40)) }
    var iconPadding by remember { mutableStateOf(sharedPrefs.getInt("sidebar_icon_padding", 7)) }
    var columnSpacing by remember { mutableStateOf(sharedPrefs.getInt("sidebar_column_spacing", 4)) }
    var cornerRadius by remember { mutableStateOf(sharedPrefs.getFloat("sidebar_corner_radius", 24f)) }
    var backgroundTransparency by remember { mutableStateOf(sharedPrefs.getFloat("sidebar_background_transparency", 0.80f)) }
    var showShadow by remember { mutableStateOf(sharedPrefs.getBoolean("sidebar_show_shadow", true)) }
    var tapToOpen by remember { mutableStateOf(sharedPrefs.getBoolean("sidebar_tap_to_open", false)) }
    var swipeToOpen by remember { mutableStateOf(sharedPrefs.getBoolean("sidebar_swipe_to_open", true)) }
    var hideOnGameSpace by remember { mutableStateOf(sharedPrefs.getBoolean("sidebar_hide_on_gamespace", false)) }

    CompositionLocalProvider(LocalNavController provides remember {
        object : NavControllerWrapper {
            override fun navigate(route: String, popUpCurrent: Boolean) {}
            override fun navigateBack() { onBack() }
        }
    }) {
        SettingsScaffold(
            title = stringResource(R.string.sidebar_customization_title)
        ) { paddingValues ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .padding(horizontal = 16.dp)
            ) {
                // Slider Settings Section
                item {
                    Card(
                        shape = MaterialTheme.shapes.extraLarge,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 16.dp, bottom = 16.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.sidebar_section_slider),
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(bottom = 16.dp)
                            )
                            
                            // Transparency
                            Text(text = stringResource(R.string.sidebar_transparency_value, transparency))
                            Slider(
                                value = transparency,
                                onValueChange = { 
                                    transparency = it
                                    sharedPrefs.edit().putFloat("slider_transparency", transparency).apply()
                                    onSettingChanged()
                                },
                                valueRange = 0.1f..1.0f,
                                steps = 8,
                                modifier = Modifier.fillMaxWidth()
                            )
                            
                            Spacer(modifier = Modifier.height(16.dp))
                            
                            // Slider Length
                            Text(text = stringResource(R.string.sidebar_length_value, sliderLength))
                            Slider(
                                value = sliderLength.toFloat(),
                                onValueChange = { 
                                    sliderLength = it.toInt()
                                    sharedPrefs.edit().putInt("slider_length", sliderLength).apply()
                                    onSettingChanged()
                                },
                                valueRange = 100f..500f,
                                steps = 19,
                                modifier = Modifier.fillMaxWidth()
                            )
                            
                            Spacer(modifier = Modifier.height(16.dp))
                            
                            // Slider Width
                            Text(text = stringResource(R.string.sidebar_width_value, sliderWidth))
                            Slider(
                                value = sliderWidth.toFloat(),
                                onValueChange = { 
                                    sliderWidth = it.toInt()
                                    sharedPrefs.edit().putInt("slider_width", sliderWidth).apply()
                                    onSettingChanged()
                                },
                                valueRange = 20f..200f,
                                steps = 17,
                                modifier = Modifier.fillMaxWidth()
                            )
                            
                            Spacer(modifier = Modifier.height(16.dp))
                            
                            // Position
                            Text(
                                text = stringResource(R.string.sidebar_position_label),
                                modifier = Modifier.padding(bottom = 8.dp)
                            )
                            ConnectedChoiceRow(
                                options = listOf(
                                    stringResource(R.string.sidebar_left),
                                    stringResource(R.string.sidebar_right)
                                ),
                                selectedIndex = if (position == -1) 0 else 1,
                                onSelect = { index ->
                                    position = if (index == 0) -1 else 1
                                    sharedPrefs.edit().putInt("sideline_position_x", position).apply()
                                    onSettingChanged()
                                }
                            )
                        }
                    }
                }

                // Layout Settings Section
                item {
                    Card(
                        shape = MaterialTheme.shapes.extraLarge,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 16.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.sidebar_section_layout),
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(bottom = 16.dp)
                            )
                            
                            // Column Count
                            Text(
                                text = pluralStringResource(
                                    R.plurals.sidebar_columns_value, columnCount, columnCount
                                ),
                                modifier = Modifier.padding(bottom = 8.dp)
                            )

                            ConnectedChoiceRow(
                                options = (1..3).map {
                                    pluralStringResource(R.plurals.sidebar_columns_value, it, it)
                                },
                                selectedIndex = columnCount - 1,
                                onSelect = { index ->
                                    columnCount = index + 1
                                    sharedPrefs.edit().putInt("sidebar_columns", columnCount).apply()
                                    onSettingChanged()
                                }
                            )
                            
                            Spacer(modifier = Modifier.height(16.dp))
                            
                            // Icon Size
                            Text(text = stringResource(R.string.sidebar_icon_size_value, iconSize))
                            Slider(
                                value = iconSize.toFloat(),
                                onValueChange = { 
                                    iconSize = it.toInt()
                                    sharedPrefs.edit().putInt("sidebar_icon_size", iconSize).apply()
                                    onSettingChanged()
                                },
                                valueRange = 30f..80f,
                                steps = 9,
                                modifier = Modifier.fillMaxWidth()
                            )
                            
                            Spacer(modifier = Modifier.height(16.dp))
                            
                            // Icon Padding
                            Text(text = stringResource(R.string.sidebar_icon_padding_value, iconPadding))
                            Text(
                                text = stringResource(R.string.sidebar_icon_padding_summary),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(bottom = 4.dp)
                            )
                            Slider(
                                value = iconPadding.toFloat(),
                                onValueChange = { 
                                    iconPadding = it.toInt()
                                    sharedPrefs.edit().putInt("sidebar_icon_padding", iconPadding).apply()
                                    onSettingChanged()
                                },
                                valueRange = 4f..20f,
                                steps = 15,
                                modifier = Modifier.fillMaxWidth()
                            )
                            
                            Spacer(modifier = Modifier.height(16.dp))
                            
                            // Column Spacing
                            if (columnCount > 1) {
                                Text(text = stringResource(R.string.sidebar_column_spacing_value, columnSpacing))
                                Text(
                                    text = stringResource(R.string.sidebar_column_spacing_summary),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(bottom = 4.dp)
                                )
                                Slider(
                                    value = columnSpacing.toFloat(),
                                    onValueChange = { 
                                        columnSpacing = it.toInt()
                                        sharedPrefs.edit().putInt("sidebar_column_spacing", columnSpacing).apply()
                                        onSettingChanged()
                                    },
                                    valueRange = 1f..12f,
                                    steps = 10,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            
                            Spacer(modifier = Modifier.height(16.dp))
                            
                            // Corner Radius
                            Text(text = stringResource(R.string.sidebar_corner_radius_value, cornerRadius.toInt()))
                            Slider(
                                value = cornerRadius,
                                onValueChange = { 
                                    cornerRadius = it
                                    sharedPrefs.edit().putFloat("sidebar_corner_radius", cornerRadius).apply()
                                    onSettingChanged()
                                },
                                valueRange = 0f..32f,
                                steps = 15,
                                modifier = Modifier.fillMaxWidth()
                            )
                            
                            Spacer(modifier = Modifier.height(16.dp))
                            
                            // Background Transparency
                            Text(text = stringResource(R.string.sidebar_bg_transparency_value, backgroundTransparency))
                            Slider(
                                value = backgroundTransparency,
                                onValueChange = { 
                                    backgroundTransparency = it
                                    sharedPrefs.edit().putFloat("sidebar_background_transparency", backgroundTransparency).apply()
                                    onSettingChanged()
                                },
                                valueRange = 0.1f..1.0f,
                                steps = 8,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }

                // Visual Effects Section
                item {
                    Card(
                        shape = MaterialTheme.shapes.extraLarge,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 16.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.sidebar_section_visual),
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(bottom = 16.dp)
                            )
                            
                            // Shadow Toggle
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Switch(
                                    checked = showShadow,
                                    onCheckedChange = { 
                                        showShadow = it
                                        sharedPrefs.edit().putBoolean("sidebar_show_shadow", showShadow).apply()
                                        onSettingChanged()
                                    }
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column {
                                    Text(text = stringResource(R.string.sidebar_drop_shadow_title))
                                    Text(
                                        text = stringResource(R.string.sidebar_drop_shadow_summary),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                // Miscellaneous Section
                item {
                    Card(
                        shape = MaterialTheme.shapes.extraLarge,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 16.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.sidebar_section_miscellaneous),
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(bottom = 16.dp)
                            )
                            
                            // Tap to Open Toggle
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Switch(
                                    checked = tapToOpen,
                                    onCheckedChange = { 
                                        tapToOpen = it
                                        sharedPrefs.edit().putBoolean("sidebar_tap_to_open", tapToOpen).apply()
                                        onSettingChanged()
                                    }
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column {
                                    Text(text = stringResource(R.string.sidebar_tap_to_open_title))
                                    Text(
                                        text = stringResource(R.string.sidebar_tap_to_open_summary),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            // Swipe to Open Toggle
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Switch(
                                    checked = swipeToOpen,
                                    onCheckedChange = { 
                                        swipeToOpen = it
                                        sharedPrefs.edit().putBoolean("sidebar_swipe_to_open", swipeToOpen).apply()
                                        onSettingChanged()
                                    }
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column {
                                    Text(text = stringResource(R.string.sidebar_swipe_to_open_title))
                                    Text(
                                        text = stringResource(R.string.sidebar_swipe_to_open_summary),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            // Hide on GameSpace Toggle
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Switch(
                                    checked = hideOnGameSpace,
                                    onCheckedChange = { 
                                        hideOnGameSpace = it
                                        sharedPrefs.edit().putBoolean("sidebar_hide_on_gamespace", hideOnGameSpace).apply()
                                        onSettingChanged()
                                    }
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column {
                                    Text(text = stringResource(R.string.sidebar_hide_on_gamespace_title))
                                    Text(
                                        text = stringResource(R.string.sidebar_hide_on_gamespace_summary),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                // Reset Button
                item {
                    OutlinedButton(
                        onClick = {
                            // Reset to defaults
                            transparency = 0.80f
                            sliderLength = 200
                            sliderWidth = 100
                            position = 1
                            columnCount = 1
                            iconSize = 40
                            iconPadding = 7
                            columnSpacing = 4
                            cornerRadius = 24f
                            backgroundTransparency = 0.80f
                            showShadow = true
                            tapToOpen = false
                            swipeToOpen = true
                            hideOnGameSpace = false
                            
                            sharedPrefs.edit()
                                .putFloat("slider_transparency", transparency)
                                .putInt("slider_length", sliderLength)
                                .putInt("slider_width", sliderWidth)
                                .putInt("sideline_position_x", position)
                                .putInt("sidebar_columns", columnCount)
                                .putInt("sidebar_icon_size", iconSize)
                                .putInt("sidebar_icon_padding", iconPadding)
                                .putInt("sidebar_column_spacing", columnSpacing)
                                .putFloat("sidebar_corner_radius", cornerRadius)
                                .putFloat("sidebar_background_transparency", backgroundTransparency)
                                .putBoolean("sidebar_show_shadow", showShadow)
                                .putBoolean("sidebar_tap_to_open", tapToOpen)
                                .putBoolean("sidebar_swipe_to_open", swipeToOpen)
                                .putBoolean("sidebar_hide_on_gamespace", hideOnGameSpace)
                                .apply()
                            onSettingChanged()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 16.dp, bottom = 32.dp)
                    ) {
                        Text(stringResource(R.string.sidebar_reset_defaults))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ConnectedChoiceRow(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
    ) {
        options.forEachIndexed { index, label ->
            ToggleButton(
                checked = selectedIndex == index,
                onCheckedChange = { onSelect(index) },
                shapes = when (index) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                modifier = Modifier
                    .weight(1f)
                    .semantics { role = Role.RadioButton }
            ) {
                Text(text = label, maxLines = 1)
            }
        }
    }
}
