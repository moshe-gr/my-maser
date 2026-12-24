package com.example.mymaser.gui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.example.mymaser.R
import com.example.mymaser.gui.ScreenTypes
import com.example.mymaser.gui.theme.MaserMotion

/** The app bar: back over the add form, settings everywhere else. */
@Composable
internal fun MainTopBar(
    title: String,
    onForm: Boolean,
    scrollBehavior: TopAppBarScrollBehavior,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit
) {
    CenterAlignedTopAppBar(
        scrollBehavior = scrollBehavior,
        colors = topBarColors(),
        title = { Text(title) },
        navigationIcon = {
            if (onForm) {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.back)
                    )
                }
            }
        },
        actions = {
            if (!onForm) {
                IconButton(onClick = onOpenSettings) {
                    Icon(
                        Icons.Filled.Settings,
                        contentDescription = stringResource(R.string.settings)
                    )
                }
            }
        }
    )
}

/** Blends into the screen until something scrolls under it. */
@Composable
internal fun topBarColors(): TopAppBarColors = TopAppBarDefaults.topAppBarColors(
    containerColor = MaterialTheme.colorScheme.background,
    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer
)

@Composable
internal fun MainBottomBar(
    visible: Boolean,
    current: ScreenTypes,
    onSelect: (ScreenTypes) -> Unit
) {
    AnimatedVisibility(visible = visible, enter = MaserMotion.expand, exit = MaserMotion.collapse) {
        ShortNavigationBar {
            ScreenTypes.entries.forEach { screen ->
                val selected = current == screen
                ShortNavigationBarItem(
                    selected = selected,
                    onClick = { onSelect(screen) },
                    icon = {
                        Icon(
                            imageVector = if (selected) screen.selectedIcon else screen.icon,
                            contentDescription = null
                        )
                    },
                    label = { Text(stringResource(screen.label)) }
                )
            }
        }
    }
}

@Composable
internal fun AddEntryButton(visible: Boolean, onClick: () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        enter = scaleIn() + fadeIn(),
        exit = scaleOut() + fadeOut()
    ) {
        ExtendedFloatingActionButton(
            onClick = onClick,
            icon = { Icon(Icons.Filled.Add, contentDescription = null) },
            text = { Text(stringResource(R.string.add_entry)) }
        )
    }
}
