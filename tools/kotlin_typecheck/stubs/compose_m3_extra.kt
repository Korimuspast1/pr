package androidx.compose.material3

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.shape.Shape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/* Scaffold, TopAppBar, Card, Button, FilterChip, Snackbar, NavigationBar, HorizontalDivider. */

class ScaffoldState

@Composable
fun Scaffold(
    modifier: Modifier = Modifier.INSTANCE,
    scaffoldState: ScaffoldState = ScaffoldState(),
    containerColor: Color = Color.Black,
    contentColor: Color = Color.Black,
    topBar: Function0<Unit> = {},
    bottomBar: Function0<Unit> = {},
    snackbarHost: Function0<Unit> = {},
    floatingActionButton: Function0<Unit> = {},
    content: (PaddingValues) -> Unit,
) {}

class TopAppBarColors

object TopAppBarDefaults {
    @Composable
    fun topAppBarColors(
        containerColor: Color = Color.Black,
        scrolledContainerColor: Color = Color.Black,
        navigationIconContentColor: Color = Color.Black,
        titleContentColor: Color = Color.Black,
        actionIconContentColor: Color = Color.Black,
    ): TopAppBarColors = TopAppBarColors()

    @Composable
    fun centerAlignedTopAppBarColors(
        containerColor: Color = Color.Black,
        scrolledContainerColor: Color = Color.Black,
        navigationIconContentColor: Color = Color.Black,
        titleContentColor: Color = Color.Black,
        actionIconContentColor: Color = Color.Black,
    ): TopAppBarColors = TopAppBarColors()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TopAppBar(
    title: Function0<Unit>,
    modifier: Modifier = Modifier.INSTANCE,
    navigationIcon: Function0<Unit> = {},
    actions: RowScope.() -> Unit = {},
    colors: TopAppBarColors = TopAppBarColors(),
) {}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CenterAlignedTopAppBar(
    title: Function0<Unit>,
    modifier: Modifier = Modifier.INSTANCE,
    navigationIcon: Function0<Unit> = {},
    actions: RowScope.() -> Unit = {},
    colors: TopAppBarColors = TopAppBarColors(),
) {}

class CardColors

object CardDefaults {
    @Composable
    fun cardColors(
        containerColor: Color = Color.Black,
        contentColor: Color = Color.Black,
        disabledContainerColor: Color = Color.Black,
        disabledContentColor: Color = Color.Black,
    ): CardColors = CardColors()

    @Composable
    fun elevatedCardColors(
        containerColor: Color = Color.Black,
        contentColor: Color = Color.Black,
        disabledContainerColor: Color = Color.Black,
        disabledContentColor: Color = Color.Black,
    ): CardColors = CardColors()

    @Composable
    fun outlinedCardColors(
        containerColor: Color = Color.Black,
        contentColor: Color = Color.Black,
        disabledContainerColor: Color = Color.Black,
        disabledContentColor: Color = Color.Black,
    ): CardColors = CardColors()
}

@Composable
fun Card(
    onClick: () -> Unit,
    modifier: Modifier = Modifier.INSTANCE,
    shape: Shape? = null,
    colors: CardColors = CardColors(),
    elevation: Any? = null,
    border: BorderStroke? = null,
    interactionSource: Any? = null,
    content: ColumnScope.() -> Unit,
) {}

@Composable
fun Card(
    modifier: Modifier = Modifier.INSTANCE,
    shape: Shape? = null,
    colors: CardColors = CardColors(),
    elevation: Any? = null,
    border: BorderStroke? = null,
    content: ColumnScope.() -> Unit,
) {}

class ButtonColors

object ButtonDefaults {
    @Composable
    fun buttonColors(
        containerColor: Color = Color.Black,
        contentColor: Color = Color.Black,
        disabledContainerColor: Color = Color.Black,
        disabledContentColor: Color = Color.Black,
    ): ButtonColors = ButtonColors()

    @Composable
    fun outlinedButtonColors(
        containerColor: Color = Color.Black,
        contentColor: Color = Color.Black,
        disabledContainerColor: Color = Color.Black,
        disabledContentColor: Color = Color.Black,
    ): ButtonColors = ButtonColors()

    @Composable
    fun textButtonColors(
        containerColor: Color = Color.Black,
        contentColor: Color = Color.Black,
        disabledContainerColor: Color = Color.Black,
        disabledContentColor: Color = Color.Black,
    ): ButtonColors = ButtonColors()

    @Composable
    fun elevatedButtonColors(
        containerColor: Color = Color.Black,
        contentColor: Color = Color.Black,
        disabledContainerColor: Color = Color.Black,
        disabledContentColor: Color = Color.Black,
    ): ButtonColors = ButtonColors()
}

@Composable
fun Button(
    onClick: () -> Unit,
    modifier: Modifier = Modifier.INSTANCE,
    enabled: Boolean = true,
    shape: Shape? = null,
    colors: ButtonColors = ButtonColors(),
    elevation: Any? = null,
    border: BorderStroke? = null,
    contentPadding: PaddingValues? = null,
    interactionSource: Any? = null,
    content: RowScope.() -> Unit,
) {}

@Composable
fun OutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier.INSTANCE,
    enabled: Boolean = true,
    shape: Shape? = null,
    colors: ButtonColors = ButtonColors(),
    elevation: Any? = null,
    border: BorderStroke? = null,
    contentPadding: PaddingValues? = null,
    interactionSource: Any? = null,
    content: RowScope.() -> Unit,
) {}

@Composable
fun ElevatedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier.INSTANCE,
    enabled: Boolean = true,
    shape: Shape? = null,
    colors: ButtonColors = ButtonColors(),
    elevation: Any? = null,
    border: BorderStroke? = null,
    contentPadding: PaddingValues? = null,
    interactionSource: Any? = null,
    content: RowScope.() -> Unit,
) {}

class FilterChipColors

object FilterChipDefaults {
    @Composable
    fun filterChipColors(
        containerColor: Color = Color.Black,
        labelColor: Color = Color.Black,
        iconColor: Color = Color.Black,
        selectedContainerColor: Color = Color.Black,
        selectedLabelColor: Color = Color.Black,
        selectedLeadingIconColor: Color = Color.Black,
        disabledContainerColor: Color = Color.Black,
        disabledLabelColor: Color = Color.Black,
        disabledLeadingIconColor: Color = Color.Black,
    ): FilterChipColors = FilterChipColors()

    @Composable
    fun filterChipBorder(
        enabled: Boolean,
        selected: Boolean,
        borderColor: Color = Color.Black,
        selectedBorderColor: Color = Color.Black,
        disabledBorderColor: Color = Color.Black,
        disabledSelectedBorderColor: Color = Color.Black,
        errorBorderColor: Color = Color.Black,
        errorSelectedBorderColor: Color = Color.Black,
        borderWidth: Dp = 1.dp,
        selectedBorderWidth: Dp = 1.dp,
    ): BorderStroke = BorderStroke(1.dp, Color.Black)
}

@Composable
fun FilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: Function0<Unit>,
    modifier: Modifier = Modifier.INSTANCE,
    enabled: Boolean = true,
    leadingIcon: (Function0<Unit>)? = null,
    trailingIcon: (Function0<Unit>)? = null,
    shape: Shape? = null,
    colors: FilterChipColors = FilterChipColors(),
    border: BorderStroke? = null,
    interactionSource: Any? = null,
) {}

class SnackbarHostState {
    suspend fun showSnackbar(
        message: String,
        actionLabel: String? = null,
        withDismissAction: Boolean = true,
        duration: Any? = null,
    ): Any? = null
}

@Composable
fun rememberSnackbarHostState(): SnackbarHostState = remember { SnackbarHostState() }

@Composable
fun SnackbarHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier.INSTANCE,
    snackbar: (Any) -> Unit = {},
) {}

@Composable
fun Snackbar(
    modifier: Modifier = Modifier.INSTANCE,
    action: Function0<Unit> = {},
    content: Function0<Unit>,
) {}

class NavigationBarItemColors

object NavigationBarItemDefaults {
    @Composable
    fun colors(
        selectedIconColor: Color = Color.Black,
        selectedTextColor: Color = Color.Black,
        unselectedIconColor: Color = Color.Black,
        unselectedTextColor: Color = Color.Black,
        disabledSelectedIconColor: Color = Color.Black,
        disabledSelectedTextColor: Color = Color.Black,
        disabledUnselectedIconColor: Color = Color.Black,
        disabledUnselectedTextColor: Color = Color.Black,
        indicatorColor: Color = Color.Black,
        disabledIndicatorColor: Color = Color.Black,
    ): NavigationBarItemColors = NavigationBarItemColors()
}

@Composable
fun NavigationBar(
    modifier: Modifier = Modifier.INSTANCE,
    containerColor: Color = Color.Black,
    contentColor: Color = Color.Black,
    tonalElevation: Dp = 0.dp,
    content: RowScope.() -> Unit,
) {}

@Composable
fun NavigationBarItem(
    selected: Boolean,
    onClick: () -> Unit,
    icon: Function0<Unit>,
    modifier: Modifier = Modifier.INSTANCE,
    enabled: Boolean = true,
    label: Function0<Unit> = {},
    alwaysShowLabel: Boolean = true,
    colors: NavigationBarItemColors = NavigationBarItemColors(),
    interactionSource: Any? = null,
) {}

@Composable
fun HorizontalDivider(
    modifier: Modifier = Modifier.INSTANCE,
    thickness: Dp = 1.dp,
    color: Color = Color.Black,
) {}
