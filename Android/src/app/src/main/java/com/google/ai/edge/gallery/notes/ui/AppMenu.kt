/*
 * Copyright 2026 Lebi Raja
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.ai.edge.gallery.notes.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ListAlt
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.DrawerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.google.ai.edge.gallery.ui.home.SquareDrawerItem
import com.google.ai.edge.gallery.ui.theme.customColors
import kotlinx.coroutines.launch

enum class MenuItem(val label: String, val description: String, val icon: ImageVector) {
  NOTES("Notes", "Your recordings", Icons.Rounded.Mic),
  DIARY("Diary", "Your days in your own words", Icons.AutoMirrored.Rounded.MenuBook),
  VOICES("Voices", "Name the people you record", Icons.Rounded.RecordVoiceOver),
  SPEECH("Speech", "Transcription languages", Icons.Rounded.Translate),
  CHAT("AI chat", "All Edge Gallery features", Icons.Rounded.AutoAwesome),
  MODELS("Models", "Download and swap chat models", Icons.AutoMirrored.Rounded.ListAlt),
  SETTINGS("Settings", "Theme, tokens and licenses", Icons.Rounded.Settings),
}

/** The side menu shared by every home screen, so each one can reach all the others. */
@Composable
fun AppMenu(
  drawer: DrawerState,
  current: MenuItem,
  onPick: (MenuItem) -> Unit,
  gesturesEnabled: Boolean = true,
  content: @Composable () -> Unit,
) {
  val scope = rememberCoroutineScope()
  ModalNavigationDrawer(
    drawerState = drawer,
    gesturesEnabled = gesturesEnabled,
    drawerContent = {
      ModalDrawerSheet {
        Column(
          Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
          MenuItem.entries.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
              row.forEach { item ->
                val colors = MaterialTheme.customColors.taskBgGradientColors
                SquareDrawerItem(
                  label = item.label,
                  description = item.description,
                  icon = item.icon,
                  onClick = {
                    scope.launch {
                      // Leaving first would cut this short, and the menu would be open on return.
                      drawer.close()
                      if (item != current) onPick(item)
                    }
                  },
                  modifier =
                    Modifier.weight(1f)
                      .semantics { selected = item == current }
                      .then(
                        if (item != current) Modifier
                        else
                          Modifier.background(
                            MaterialTheme.colorScheme.surfaceContainerHigh,
                            RoundedCornerShape(24.dp),
                          )
                      ),
                  iconBrush = Brush.linearGradient(colors[item.ordinal % colors.size]),
                )
              }
              if (row.size == 1) Spacer(Modifier.weight(1f))
            }
          }
        }
      }
    },
  ) {
    content()
    // After the content, so the open menu gets the back press first.
    BackHandler(drawer.isOpen) { scope.launch { drawer.close() } }
  }
}
