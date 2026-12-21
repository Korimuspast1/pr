package androidx.compose.material3

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp

class ColorScheme(
    val primary: Color = Color.Black, val onPrimary: Color = Color.Black,
    val secondary: Color = Color.Black, val onSecondary: Color = Color.Black,
    val background: Color = Color.Black, val onBackground: Color = Color.Black,
    val surface: Color = Color.Black, val onSurface: Color = Color.Black,
    val surfaceVariant: Color = Color.Black, val onSurfaceVariant: Color = Color.Black,
    val outline: Color = Color.Black, val error: Color = Color.Black,
)

fun darkColorScheme(
    primary: Color = Color.Black, onPrimary: Color = Color.Black,
    secondary: Color = Color.Black, onSecondary: Color = Color.Black,
    background: Color = Color.Black, onBackground: Color = Color.Black,
    surface: Color = Color.Black, onSurface: Color = Color.Black,
    surfaceVariant: Color = Color.Black, onSurfaceVariant: Color = Color.Black,
    outline: Color = Color.Black, error: Color = Color.Black,
): ColorScheme = ColorScheme()

fun lightColorScheme(
    primary: Color = Color.Black, onPrimary: Color = Color.Black,
    background: Color = Color.Black, onBackground: Color = Color.Black,
    surface: Color = Color.Black, onSurface: Color = Color.Black,
    outline: Color = Color.Black, error: Color = Color.Black,
): ColorScheme = ColorScheme()

class Typography(
    val displayLarge: TextStyle = TextStyle(),
    val headlineMedium: TextStyle = TextStyle(),
    val titleLarge: TextStyle = TextStyle(),
    val titleMedium: TextStyle = TextStyle(),
    val bodyLarge: TextStyle = TextStyle(),
    val bodyMedium: TextStyle = TextStyle(),
    val labelLarge: TextStyle = TextStyle(),
    val labelSmall: TextStyle = TextStyle(),
)

object MaterialTheme {
    val colorScheme: ColorScheme @Composable get() = ColorScheme()
    val typography: Typography @Composable get() = Typography()
}

@Composable
fun MaterialTheme(
    colorScheme: ColorScheme = ColorScheme(),
    typography: Typography = Typography(),
    content: Function0<Unit>,
) {}

@Composable
fun Text(
    text: String,
    modifier: Modifier = Modifier.INSTANCE,
    style: TextStyle? = null,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontWeight: androidx.compose.ui.text.font.FontWeight? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    lineHeight: TextUnit = TextUnit.Unspecified,
    fontFamily: androidx.compose.ui.text.font.FontFamily? = null,
    textAlign: androidx.compose.ui.text.style.TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: androidx.compose.ui.text.style.TextOverflow = androidx.compose.ui.text.style.TextOverflow.Clip,
) {}

@Composable
fun Icon(
    imageVector: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier.INSTANCE,
    tint: Color = Color.Unspecified,
) {}

@Composable
fun IconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier.INSTANCE,
    enabled: Boolean = true,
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
fun CircularProgressIndicator(modifier: Modifier = Modifier.INSTANCE, color: Color = Color.Black) {}

@Composable
fun LinearProgressIndicator(
    progress: () -> Float,
    modifier: Modifier = Modifier.INSTANCE,
    color: Color = Color.Black,
    trackColor: Color = Color.Black,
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

@Composable
fun TextButton(onClick: () -> Unit, modifier: Modifier = Modifier.INSTANCE, content: @Composable () -> Unit = {}) {}

@Composable
fun AlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: Function0<Unit>,
    modifier: Modifier = Modifier.INSTANCE,
    dismissButton: (Function0<Unit>)? = null,
    title: (Function0<Unit>)? = null,
    text: (Function0<Unit>)? = null,
    containerColor: Color = Color.Black,
) {}

class TextFieldColors

@Composable
fun OutlinedTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier.INSTANCE,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: androidx.compose.ui.text.TextStyle? = null,
    label: (Function0<Unit>)? = null,
    placeholder: (Function0<Unit>)? = null,
    leadingIcon: (Function0<Unit>)? = null,
    trailingIcon: (Function0<Unit>)? = null,
    singleLine: Boolean = false,
    maxLines: Int = Int.MAX_VALUE,
    isError: Boolean = false,
    keyboardOptions: androidx.compose.foundation.text.KeyboardOptions = androidx.compose.foundation.text.KeyboardOptions(),
    shape: androidx.compose.foundation.shape.Shape = androidx.compose.foundation.shape.RoundedCornerShape(0.dp),
    colors: TextFieldColors = TextFieldColors(),
) {}

object OutlinedTextFieldDefaults {
    @Composable
    fun colors(
        focusedBorderColor: Color = Color.Black,
        unfocusedBorderColor: Color = Color.Black,
        disabledBorderColor: Color = Color.Black,
        errorBorderColor: Color = Color.Black,
        cursorColor: Color = Color.Black,
        focusedTextColor: Color = Color.Black,
        unfocusedTextColor: Color = Color.Black,
        disabledTextColor: Color = Color.Black,
        errorTextColor: Color = Color.Black,
        focusedLabelColor: Color = Color.Black,
        unfocusedLabelColor: Color = Color.Black,
    ): TextFieldColors = TextFieldColors()
}

@Composable
fun DropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier.INSTANCE,
    content: Function0<Unit>,
) {}

@Composable
fun DropdownMenuItem(
    text: Function0<Unit>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier.INSTANCE,
    leadingIcon: (Function0<Unit>)? = null,
) {}
