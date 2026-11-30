package androidx.compose.material3

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.shape.Shape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp

/* Mirrors Material3 1.3.x: these APIs are still annotated experimental upstream. */
@RequiresOptIn(level = RequiresOptIn.Level.ERROR)
@Retention(AnnotationRetention.BINARY)
annotation class ExperimentalMaterial3Api

class ColorScheme(
    val primary: Color = Color.Black, val onPrimary: Color = Color.Black,
    val primaryContainer: Color = Color.Black, val onPrimaryContainer: Color = Color.Black,
    val inversePrimary: Color = Color.Black,
    val secondary: Color = Color.Black, val onSecondary: Color = Color.Black,
    val secondaryContainer: Color = Color.Black, val onSecondaryContainer: Color = Color.Black,
    val tertiary: Color = Color.Black, val onTertiary: Color = Color.Black,
    val tertiaryContainer: Color = Color.Black, val onTertiaryContainer: Color = Color.Black,
    val background: Color = Color.Black, val onBackground: Color = Color.Black,
    val surface: Color = Color.Black, val onSurface: Color = Color.Black,
    val surfaceVariant: Color = Color.Black, val onSurfaceVariant: Color = Color.Black,
    val surfaceTint: Color = Color.Black,
    val inverseSurface: Color = Color.Black, val inverseOnSurface: Color = Color.Black,
    val error: Color = Color.Black, val onError: Color = Color.Black,
    val errorContainer: Color = Color.Black, val onErrorContainer: Color = Color.Black,
    val outline: Color = Color.Black, val outlineVariant: Color = Color.Black,
    val scrim: Color = Color.Black,
    val surfaceBright: Color = Color.Black, val surfaceContainer: Color = Color.Black,
    val surfaceContainerHigh: Color = Color.Black, val surfaceContainerHighest: Color = Color.Black,
    val surfaceContainerLow: Color = Color.Black, val surfaceContainerLowest: Color = Color.Black,
)

fun darkColorScheme(
    primary: Color = Color.Black, onPrimary: Color = Color.Black,
    primaryContainer: Color = Color.Black, onPrimaryContainer: Color = Color.Black,
    inversePrimary: Color = Color.Black,
    secondary: Color = Color.Black, onSecondary: Color = Color.Black,
    secondaryContainer: Color = Color.Black, onSecondaryContainer: Color = Color.Black,
    tertiary: Color = Color.Black, onTertiary: Color = Color.Black,
    tertiaryContainer: Color = Color.Black, onTertiaryContainer: Color = Color.Black,
    background: Color = Color.Black, onBackground: Color = Color.Black,
    surface: Color = Color.Black, onSurface: Color = Color.Black,
    surfaceVariant: Color = Color.Black, onSurfaceVariant: Color = Color.Black,
    surfaceTint: Color = Color.Black,
    inverseSurface: Color = Color.Black, inverseOnSurface: Color = Color.Black,
    error: Color = Color.Black, onError: Color = Color.Black,
    errorContainer: Color = Color.Black, onErrorContainer: Color = Color.Black,
    outline: Color = Color.Black, outlineVariant: Color = Color.Black,
    scrim: Color = Color.Black,
    surfaceBright: Color = Color.Black, surfaceContainer: Color = Color.Black,
    surfaceContainerHigh: Color = Color.Black, surfaceContainerHighest: Color = Color.Black,
    surfaceContainerLow: Color = Color.Black, surfaceContainerLowest: Color = Color.Black,
): ColorScheme = ColorScheme()

fun lightColorScheme(
    primary: Color = Color.Black, onPrimary: Color = Color.Black,
    primaryContainer: Color = Color.Black, onPrimaryContainer: Color = Color.Black,
    inversePrimary: Color = Color.Black,
    secondary: Color = Color.Black, onSecondary: Color = Color.Black,
    secondaryContainer: Color = Color.Black, onSecondaryContainer: Color = Color.Black,
    tertiary: Color = Color.Black, onTertiary: Color = Color.Black,
    tertiaryContainer: Color = Color.Black, onTertiaryContainer: Color = Color.Black,
    background: Color = Color.Black, onBackground: Color = Color.Black,
    surface: Color = Color.Black, onSurface: Color = Color.Black,
    surfaceVariant: Color = Color.Black, onSurfaceVariant: Color = Color.Black,
    surfaceTint: Color = Color.Black,
    inverseSurface: Color = Color.Black, inverseOnSurface: Color = Color.Black,
    error: Color = Color.Black, onError: Color = Color.Black,
    errorContainer: Color = Color.Black, onErrorContainer: Color = Color.Black,
    outline: Color = Color.Black, outlineVariant: Color = Color.Black,
    scrim: Color = Color.Black,
    surfaceBright: Color = Color.Black, surfaceContainer: Color = Color.Black,
    surfaceContainerHigh: Color = Color.Black, surfaceContainerHighest: Color = Color.Black,
    surfaceContainerLow: Color = Color.Black, surfaceContainerLowest: Color = Color.Black,
): ColorScheme = ColorScheme()

class Shapes

class Typography(
    val displayLarge: TextStyle = TextStyle(), val displayMedium: TextStyle = TextStyle(), val displaySmall: TextStyle = TextStyle(),
    val headlineLarge: TextStyle = TextStyle(), val headlineMedium: TextStyle = TextStyle(), val headlineSmall: TextStyle = TextStyle(),
    val titleLarge: TextStyle = TextStyle(), val titleMedium: TextStyle = TextStyle(), val titleSmall: TextStyle = TextStyle(),
    val bodyLarge: TextStyle = TextStyle(), val bodyMedium: TextStyle = TextStyle(), val bodySmall: TextStyle = TextStyle(),
    val labelLarge: TextStyle = TextStyle(), val labelMedium: TextStyle = TextStyle(), val labelSmall: TextStyle = TextStyle(),
)

object MaterialTheme {
    val colorScheme: ColorScheme @Composable get() = ColorScheme()
    val typography: Typography @Composable get() = Typography()
    val shapes: Shapes @Composable get() = Shapes()
}

@Composable
fun MaterialTheme(
    colorScheme: ColorScheme = ColorScheme(),
    typography: Typography = Typography(),
    shapes: Shapes = Shapes(),
    content: Function0<Unit>,
) {}

@Composable
fun Text(
    text: String,
    modifier: Modifier = Modifier.INSTANCE,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: androidx.compose.ui.text.font.FontStyle? = null,
    fontWeight: androidx.compose.ui.text.font.FontWeight? = null,
    fontFamily: androidx.compose.ui.text.font.FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: Any? = null,
    textAlign: androidx.compose.ui.text.style.TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: androidx.compose.ui.text.style.TextOverflow = androidx.compose.ui.text.style.TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: Any? = null,
    style: TextStyle? = null,
) {}

@Composable
fun Icon(
    imageVector: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier.INSTANCE,
    tint: Color = Color.Unspecified,
) {}

class IconButtonColors

object IconButtonDefaults {
    @Composable
    fun iconButtonColors(
        containerColor: Color = Color.Black,
        contentColor: Color = Color.Black,
        disabledContainerColor: Color = Color.Black,
        disabledContentColor: Color = Color.Black,
    ): IconButtonColors = IconButtonColors()
}

@Composable
fun IconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier.INSTANCE,
    enabled: Boolean = true,
    colors: IconButtonColors = IconButtonColors(),
    interactionSource: Any? = null,
    content: Function0<Unit>,
) {}

@Composable
fun CircularProgressIndicator(
    progress: () -> Float,
    modifier: Modifier = Modifier.INSTANCE,
    color: Color = Color.Black,
    trackColor: Color = Color.Black,
    strokeWidth: Dp = 4.dp,
) {}

@Composable
fun CircularProgressIndicator(
    modifier: Modifier = Modifier.INSTANCE,
    color: Color = Color.Black,
    strokeWidth: Dp = 4.dp,
    trackColor: Color = Color.Black,
    strokeCap: StrokeCap = StrokeCap.Butt,
) {}

@Composable
fun LinearProgressIndicator(
    progress: () -> Float,
    modifier: Modifier = Modifier.INSTANCE,
    color: Color = Color.Black,
    trackColor: Color = Color.Black,
) {}

@Composable
fun LinearProgressIndicator(
    modifier: Modifier = Modifier.INSTANCE,
    color: Color = Color.Black,
    trackColor: Color = Color.Black,
    strokeCap: StrokeCap = StrokeCap.Butt,
    gapSize: Dp = 0.dp,
) {}

class SwitchColors

@Composable
fun Switch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier.INSTANCE,
    colors: SwitchColors = SwitchColors(),
) {}

object SwitchDefaults {
    @Composable
    fun colors(
        checkedThumbColor: Color = Color.Black,
        checkedTrackColor: Color = Color.Black,
        uncheckedThumbColor: Color = Color.Black,
        uncheckedTrackColor: Color = Color.Black,
        uncheckedBorderColor: Color = Color.Black,
    ): SwitchColors = SwitchColors()
}

class TextButtonColors

@Composable
fun TextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier.INSTANCE,
    enabled: Boolean = true,
    shape: Shape? = null,
    colors: TextButtonColors? = null,
    elevation: Any? = null,
    border: BorderStroke? = null,
    contentPadding: PaddingValues? = null,
    interactionSource: Any? = null,
    content: RowScope.() -> Unit,
) {}

@Composable
fun AlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: Function0<Unit>,
    modifier: Modifier = Modifier.INSTANCE,
    dismissButton: (Function0<Unit>)? = null,
    icon: (Function0<Unit>)? = null,
    title: (Function0<Unit>)? = null,
    text: (Function0<Unit>)? = null,
    shape: Shape? = null,
    containerColor: Color = Color.Black,
    iconContentColor: Color = Color.Black,
    titleContentColor: Color = Color.Black,
    textContentColor: Color = Color.Black,
    tonalElevation: Dp = 0.dp,
) {}

class TextFieldColors

@Composable
fun OutlinedTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier.INSTANCE,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle? = null,
    label: (Function0<Unit>)? = null,
    placeholder: (Function0<Unit>)? = null,
    leadingIcon: (Function0<Unit>)? = null,
    trailingIcon: (Function0<Unit>)? = null,
    prefix: (Function0<Unit>)? = null,
    suffix: (Function0<Unit>)? = null,
    supportingText: (Function0<Unit>)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    interactionSource: Any? = null,
    shape: Shape? = null,
    colors: TextFieldColors = TextFieldColors(),
) {}

object OutlinedTextFieldDefaults {
    @Composable
    fun colors(
        focusedTextColor: Color = Color.Black,
        unfocusedTextColor: Color = Color.Black,
        disabledTextColor: Color = Color.Black,
        errorTextColor: Color = Color.Black,
        focusedContainerColor: Color = Color.Black,
        unfocusedContainerColor: Color = Color.Black,
        disabledContainerColor: Color = Color.Black,
        errorContainerColor: Color = Color.Black,
        cursorColor: Color = Color.Black,
        errorCursorColor: Color = Color.Black,
        selectionColors: Any? = null,
        focusedBorderColor: Color = Color.Black,
        unfocusedBorderColor: Color = Color.Black,
        disabledBorderColor: Color = Color.Black,
        errorBorderColor: Color = Color.Black,
        focusedLeadingIconColor: Color = Color.Black,
        unfocusedLeadingIconColor: Color = Color.Black,
        disabledLeadingIconColor: Color = Color.Black,
        errorLeadingIconColor: Color = Color.Black,
        focusedTrailingIconColor: Color = Color.Black,
        unfocusedTrailingIconColor: Color = Color.Black,
        disabledTrailingIconColor: Color = Color.Black,
        errorTrailingIconColor: Color = Color.Black,
        focusedLabelColor: Color = Color.Black,
        unfocusedLabelColor: Color = Color.Black,
        disabledLabelColor: Color = Color.Black,
        errorLabelColor: Color = Color.Black,
        focusedPlaceholderColor: Color = Color.Black,
        unfocusedPlaceholderColor: Color = Color.Black,
        disabledPlaceholderColor: Color = Color.Black,
        errorPlaceholderColor: Color = Color.Black,
        focusedSupportingTextColor: Color = Color.Black,
        unfocusedSupportingTextColor: Color = Color.Black,
        disabledSupportingTextColor: Color = Color.Black,
        errorSupportingTextColor: Color = Color.Black,
    ): TextFieldColors = TextFieldColors()

    @Composable
    fun contentColors(
        focusedTextColor: Color = Color.Black,
        unfocusedTextColor: Color = Color.Black,
        disabledTextColor: Color = Color.Black,
        errorTextColor: Color = Color.Black,
        focusedContainerColor: Color = Color.Black,
        unfocusedContainerColor: Color = Color.Black,
        disabledContainerColor: Color = Color.Black,
        errorContainerColor: Color = Color.Black,
        cursorColor: Color = Color.Black,
        errorCursorColor: Color = Color.Black,
        selectionColors: Any? = null,
        focusedBorderColor: Color = Color.Black,
        unfocusedBorderColor: Color = Color.Black,
        disabledBorderColor: Color = Color.Black,
        errorBorderColor: Color = Color.Black,
        focusedLeadingIconColor: Color = Color.Black,
        unfocusedLeadingIconColor: Color = Color.Black,
        disabledLeadingIconColor: Color = Color.Black,
        errorLeadingIconColor: Color = Color.Black,
        focusedTrailingIconColor: Color = Color.Black,
        unfocusedTrailingIconColor: Color = Color.Black,
        disabledTrailingIconColor: Color = Color.Black,
        errorTrailingIconColor: Color = Color.Black,
        focusedLabelColor: Color = Color.Black,
        unfocusedLabelColor: Color = Color.Black,
        disabledLabelColor: Color = Color.Black,
        errorLabelColor: Color = Color.Black,
        focusedPlaceholderColor: Color = Color.Black,
        unfocusedPlaceholderColor: Color = Color.Black,
        disabledPlaceholderColor: Color = Color.Black,
        errorPlaceholderColor: Color = Color.Black,
        focusedSupportingTextColor: Color = Color.Black,
        unfocusedSupportingTextColor: Color = Color.Black,
        disabledSupportingTextColor: Color = Color.Black,
        errorSupportingTextColor: Color = Color.Black,
    ): TextFieldColors = TextFieldColors()
}

@Composable
fun DropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier.INSTANCE,
    offset: Any? = null,
    scrollState: Any? = null,
    properties: Any? = null,
    content: ColumnScope.() -> Unit,
) {}

@Composable
fun DropdownMenuItem(
    text: Function0<Unit>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier.INSTANCE,
    leadingIcon: (Function0<Unit>)? = null,
    trailingIcon: (Function0<Unit>)? = null,
    enabled: Boolean = true,
    colors: Any? = null,
    contentPadding: PaddingValues? = null,
    interactionSource: Any? = null,
) {}
