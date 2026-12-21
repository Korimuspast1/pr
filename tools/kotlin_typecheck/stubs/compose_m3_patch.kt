package androidx.compose.material3

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// ---- Surface ----
@Composable
fun Surface(
    modifier: Modifier = Modifier.INSTANCE,
    shape: Shape = androidx.compose.foundation.shape.RoundedCornerShape(0.dp),
    color: Color = Color.Black,
    contentColor: Color = Color.Black,
    tonalElevation: Dp = 0.dp,
    shadowElevation: Dp = 0.dp,
    border: BorderStroke? = null,
    content: @Composable () -> Unit,
) {}

// ---- Scaffold ----
@Composable
fun Scaffold(
    modifier: Modifier = Modifier.INSTANCE,
    topBar: @Composable () -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    floatingActionButton: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {}

// ---- Button ----
class ButtonColors

object ButtonDefaults {
    fun buttonColors(
        containerColor: Color = Color.Black,
        contentColor: Color = Color.Black,
        disabledContainerColor: Color = Color.Black,
        disabledContentColor: Color = Color.Black,
    ): ButtonColors = ButtonColors()

    fun outlinedButtonColors(
        containerColor: Color = Color.Transparent,
        contentColor: Color = Color.Black,
        disabledContainerColor: Color = Color.Transparent,
        disabledContentColor: Color = Color.Black,
    ): ButtonColors = ButtonColors()

    fun textButtonColors(
        contentColor: Color = Color.Black,
        containerColor: Color = Color.Transparent,
        disabledContentColor: Color = Color.Black,
        disabledContainerColor: Color = Color.Transparent,
    ): ButtonColors = ButtonColors()
}
@Composable
fun Button(
    onClick: () -> Unit,
    modifier: Modifier = Modifier.INSTANCE,
    enabled: Boolean = true,
    shape: Shape = androidx.compose.foundation.shape.RoundedCornerShape(0.dp),
    colors: ButtonColors = ButtonColors(),
    elevation: ButtonElevation? = null,
    content: @Composable RowScope.() -> Unit,
) {}

// ---- Cards ----
@Composable
fun Card(
    onClick: () -> Unit = {},
    modifier: Modifier = Modifier.INSTANCE,
    shape: Shape = androidx.compose.foundation.shape.RoundedCornerShape(0.dp),
    colors: CardColors = CardColors(),
    elevation: CardElevation? = null,
    border: BorderStroke? = null,
    content: @Composable ColumnScope.() -> Unit,
) {}

@Composable
fun OutlinedCard(
    onClick: () -> Unit = {},
    modifier: Modifier = Modifier.INSTANCE,
    shape: Shape = androidx.compose.foundation.shape.RoundedCornerShape(0.dp),
    colors: CardColors = CardColors(),
    border: BorderStroke? = null,
    content: @Composable ColumnScope.() -> Unit,
) {}

class CardColors
class ButtonElevation
class CardElevation
object ElevatedCardDefaults
object CardDefaults {
    @Composable fun elevatedCardColors(containerColor: Color = Color.Black): CardColors = CardColors()
    @Composable fun cardColors(containerColor: Color = Color.Black): CardColors = CardColors()
    @Composable fun outlinedCardColors(containerColor: Color = Color.Black): CardColors = CardColors()
}

// ---- Dividers ----
@Composable
fun HorizontalDivider(
    modifier: Modifier = Modifier.INSTANCE,
    thickness: Dp = 1.dp,
    color: Color = Color.Black,
) {}

@Composable
fun Divider(
    modifier: Modifier = Modifier.INSTANCE,
    thickness: Dp = 1.dp,
    color: Color = Color.Black,
) {}

// ---- Checkbox ----
class CheckboxColors
@Composable
fun Checkbox(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier.INSTANCE,
    enabled: Boolean = true,
    colors: CheckboxColors = CheckboxColors(),
) {}

// ---- Slider (value-based overload; progress-lambda overload lives in base stub) ----
class SliderColors

@Composable
fun Slider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier.INSTANCE,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
    colors: SliderColors = SliderColors(),
) {}

object SliderDefaults {
    @Composable fun colors(thumbColor: Color = Color.Black, activeTrackColor: Color = Color.Black): SliderColors = SliderColors()
}

// ---- Badge / FAB ----
@Composable
fun BadgedBox(
    badge: @Composable () -> Unit = {},
    modifier: Modifier = Modifier.INSTANCE,
    content: @Composable () -> Unit,
) {}

@Composable
fun FloatingActionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier.INSTANCE,
    shape: Shape = androidx.compose.foundation.shape.RoundedCornerShape(0.dp),
    containerColor: Color = Color.Black,
    contentColor: Color = Color.Black,
    content: @Composable () -> Unit,
) {}

// ---- Tabs ----
object TabRowDefaults
@Composable
fun TabRow(
    selectedTabIndex: Int,
    modifier: Modifier = Modifier.INSTANCE,
    content: @Composable () -> Unit,
) {}

@Composable
fun Tab(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier.INSTANCE,
    text: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
) {}

// ---- TextField (plain) ----
@Composable
fun TextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier.INSTANCE,
    singleLine: Boolean = false,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    colors: TextFieldColors = TextFieldColors(),
) {}

// ---- TopAppBar ----
class TopAppBarColors
@Composable
fun TopAppBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier.INSTANCE,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    colors: TopAppBarColors = TopAppBarColors(),
) {}

@Composable
fun CenterAlignedTopAppBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier.INSTANCE,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
) {}

object TopAppBarDefaults

// ---- Snackbar ----
class SnackbarHostState
@Composable
fun SnackbarHost(hostState: SnackbarHostState, modifier: Modifier = Modifier.INSTANCE) {}
suspend fun SnackbarHostState.showSnackbar(message: String): String = ""

// ---- AssistChip ----
@Composable
fun AssistChip(
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier.INSTANCE,
    leadingIcon: (@Composable () -> Unit)? = null,
) {}

// ---- NavigationBar (bottom) ----
@Composable
fun NavigationBar(
    modifier: Modifier = Modifier.INSTANCE,
    content: @Composable RowScope.() -> Unit,
) {}

@Composable
fun NavigationBarItem(
    selected: Boolean,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
    modifier: Modifier = Modifier.INSTANCE,
    label: (@Composable () -> Unit)? = null,
    alwaysShowLabel: Boolean = true,
) {}

// ---- ExposedDropdownMenuBox ----
class ExposedDropdownMenuBoxScope
@Composable
fun ExposedDropdownMenuBox(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier.INSTANCE,
    content: @Composable ExposedDropdownMenuBoxScope.() -> Unit,
) {}

// ---- ExposedDropdownMenu ----
fun Modifier.menuAnchor(): Modifier = this

@Composable
fun ExposedDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier.INSTANCE,
    content: @Composable ColumnScope.() -> Unit,
) {}

object ExposedDropdownMenuDefaults {
    fun TrailingIcon(expanded: Boolean): Unit = Unit
}

// ---- ModalNavigationDrawer ----
@Composable
fun ModalNavigationDrawer(
    drawerContent: @Composable () -> Unit,
    modifier: Modifier = Modifier.INSTANCE,
    content: @Composable () -> Unit,
) {}

// ---- OutlinedButton ----
@Composable
fun OutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier.INSTANCE,
    enabled: Boolean = true,
    shape: Shape = androidx.compose.foundation.shape.RoundedCornerShape(0.dp),
    colors: ButtonColors = ButtonColors(),
    content: @Composable RowScope.() -> Unit,
) {}

// ---- ExperimentalMaterial3Api ----
annotation class ExperimentalMaterial3Api
