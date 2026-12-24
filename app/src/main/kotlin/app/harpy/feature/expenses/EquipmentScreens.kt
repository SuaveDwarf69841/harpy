package app.harpy.feature.expenses

import androidx.compose.runtime.Composable
import app.harpy.data.EquipmentKind
import app.harpy.ui.EmptyState
import app.harpy.ui.HarpyScope
import app.harpy.ui.Screen
import app.harpy.ui.ScrollBody

@Composable
fun HarpyScope.EquipmentScreen() = Screen("Equipment", ::back) { padding -> ScrollBody(padding) { EmptyState("Coming next", "") } }

/** [kind] starts off a new record. */
@Composable
fun HarpyScope.EditEquipmentScreen(id: Long, kind: EquipmentKind?) = Screen("Equipment", ::back) { padding -> ScrollBody(padding) { EmptyState("Coming next", "") } }
