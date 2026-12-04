package design.specimo.snapshot

/**
 * Composables of Compose itself (runtime, ui, foundation, material, material3) that show up between an app's own
 * composable and the layout node it ends in. A name here is never reported as a component. A name that is missing is
 * harmless: component names only matter when specimo.components.json lists them under "types".
 */
internal val FRAMEWORK_COMPOSABLES: Set<String> = """
AlertDialog AndroidView AnimatedContent AnimatedVisibility AssistChip Badge BadgedBox BasicAlertDialog BasicText
BasicTextField BottomAppBar BottomSheetScaffold Box BoxWithConstraints Button Canvas Card CenterAlignedTopAppBar Checkbox
Column ComposeNode CompositionLocalProvider Content Crossfade DatePicker Dialog DisableSelection Divider DropdownMenu
DropdownMenuItem ElevatedButton ElevatedCard ExposedDropdownMenuBox ExtendedFloatingActionButton FilledIconButton
FilledTonalButton FilterChip FloatingActionButton FlowColumn FlowRow HorizontalDivider HorizontalPager Icon IconButton
IconToggleButton Image InputChip LargeTopAppBar Layout LazyColumn LazyHorizontalGrid LazyLayout LazyRow
LazyVerticalGrid LazyVerticalStaggeredGrid LinearProgressIndicator CircularProgressIndicator ListItem MaterialTheme
MediumTopAppBar ModalBottomSheet ModalNavigationDrawer MultiMeasureLayout NavigationBar NavigationBarItem
NavigationDrawerItem NavigationRail NavigationRailItem OutlinedButton OutlinedCard OutlinedTextField PlainTooltip Popup
PrimaryTabRow ProvideAndroidCompositionLocals ProvideCommonCompositionLocals ProvideContentColorTextStyle
ProvideTextStyle PullToRefreshBox RadioButton ReusableComposeNode ReusableContent ReusableContentHost Row Scaffold
ScrollableTabRow SearchBar SecondaryTabRow SelectionContainer Slider SnackbarHost Snackbar Spacer SubcomposeLayout
SuggestionChip Surface Switch Tab TabRow Text TextButton TextField TimePicker TooltipBox TopAppBar TriStateCheckbox
VerticalDivider VerticalPager
""".split(Regex("\\s+")).filter { it.isNotEmpty() }.toSortedSet()

/**
 * Packages of the framework. The composition records the package a composable is called from, so a call made from one
 * of these is the framework's own plumbing (the Surface inside a Button), never an app's component.
 */
internal val FRAMEWORK_PACKAGES = listOf(
    "androidx.compose.runtime", "androidx.compose.runtime.saveable", "androidx.compose.ui", "androidx.compose.ui.layout",
    "androidx.compose.ui.platform", "androidx.compose.ui.viewinterop", "androidx.compose.ui.window", "androidx.compose.ui.test",
    "androidx.compose.ui.test.junit4", "androidx.compose.animation", "androidx.compose.animation.core",
    "androidx.compose.foundation", "androidx.compose.foundation.layout", "androidx.compose.foundation.lazy",
    "androidx.compose.foundation.lazy.grid", "androidx.compose.foundation.lazy.layout", "androidx.compose.foundation.lazy.staggeredgrid",
    "androidx.compose.foundation.pager", "androidx.compose.foundation.text", "androidx.compose.foundation.text.selection",
    "androidx.compose.foundation.text.input.internal", "androidx.compose.foundation.gestures", "androidx.compose.foundation.selection",
    "androidx.compose.material", "androidx.compose.material.ripple", "androidx.compose.material3", "androidx.compose.material3.internal",
    "androidx.compose.material3.pulltorefresh", "androidx.activity.compose", "androidx.navigation.compose", "androidx.lifecycle.compose",
    "androidx.lifecycle.viewmodel.compose",
)

/** The hash the Compose compiler stores for a package name. */
internal fun packageHash(name: String): Int = Math.abs(name.fold(0) { h, c -> h * 31 + c.code })
internal val FRAMEWORK_PACKAGE_HASHES: Set<Int> = FRAMEWORK_PACKAGES.map(::packageHash).toSet()
