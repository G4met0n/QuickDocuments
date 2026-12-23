package com.meatproxy.quickdocuments

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.meatproxy.quickdocuments.core.model.AppThemeMode
import com.meatproxy.quickdocuments.core.model.UserPreferences
import com.meatproxy.quickdocuments.ui.browser.DeviceBrowserScreen
import com.meatproxy.quickdocuments.ui.browser.DeviceBrowserViewModel
import com.meatproxy.quickdocuments.ui.library.LibraryScreen
import com.meatproxy.quickdocuments.ui.library.LibraryViewModel
import com.meatproxy.quickdocuments.ui.reader.ReaderScreen
import com.meatproxy.quickdocuments.ui.reader.ReaderViewModel
import com.meatproxy.quickdocuments.ui.scanner.CameraScanScreen
import com.meatproxy.quickdocuments.ui.scanner.ScanEditScreen
import com.meatproxy.quickdocuments.ui.scanner.ScanExportScreen
import com.meatproxy.quickdocuments.ui.scanner.ScannerViewModel
import com.meatproxy.quickdocuments.ui.settings.SettingsScreen
import com.meatproxy.quickdocuments.ui.theme.QuickDocumentsTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val pendingOpenDocId = MutableStateFlow<Long?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)

        val container = (application as QuickDocumentsApplication).container

        setContent {
            val prefs by container.preferencesRepository.preferences
                .collectAsStateWithLifecycle(initialValue = UserPreferences())
            val incomingDocId by pendingOpenDocId.collectAsStateWithLifecycle()

            LaunchedEffect(prefs.appTheme) {
                val isLight = prefs.appTheme == AppThemeMode.WHITE
                enableEdgeToEdge(
                    statusBarStyle = if (isLight) {
                        SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (isLight) {
                        SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    }
                )
            }

            QuickDocumentsTheme(themeMode = prefs.appTheme) {
                QuickDocumentsNavHost(
                    container = container,
                    incomingDocId = incomingDocId,
                    onConsumeIncomingDocId = { pendingOpenDocId.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            else -> null
        }

        if (uri != null) {
            val container = (application as QuickDocumentsApplication).container
            lifecycleScope.launch {
                container.importUri(uri, intent.type).onSuccess { docId ->
                    pendingOpenDocId.value = docId
                }
            }
        }
    }
}

private object Routes {
    const val LIBRARY = "library"
    const val DEVICE_BROWSER = "device_browser"
    const val SETTINGS = "settings"
    const val READER = "reader/{docId}"
    const val SCAN_GRAPH = "scan_graph"
    const val SCAN_CAMERA = "scan_camera"
    const val SCAN_EDIT = "scan_edit"
    const val SCAN_EXPORT = "scan_export"

    fun reader(docId: Long) = "reader/$docId"
}

@Composable
private fun QuickDocumentsNavHost(
    container: AppContainer,
    incomingDocId: Long?,
    onConsumeIncomingDocId: () -> Unit
) {
    val navController = rememberNavController()

    LaunchedEffect(incomingDocId) {
        if (incomingDocId != null) {
            navController.navigate(Routes.reader(incomingDocId)) {
                launchSingleTop = true
            }
            onConsumeIncomingDocId()
        }
    }

    NavHost(navController = navController, startDestination = Routes.LIBRARY) {
        composable(Routes.LIBRARY) {
            val libraryVm: LibraryViewModel = viewModel(factory = LibraryViewModel.factory(container))
            LibraryScreen(
                container = container,
                viewModel = libraryVm,
                onOpenDocument = { docId -> navController.navigate(Routes.reader(docId)) },
                onBrowseDevice = { navController.navigate(Routes.DEVICE_BROWSER) },
                onStartScan = { navController.navigate(Routes.SCAN_GRAPH) },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) }
            )
        }

        composable(Routes.DEVICE_BROWSER) {
            val browserVm: DeviceBrowserViewModel = viewModel(factory = DeviceBrowserViewModel.factory(container))
            DeviceBrowserScreen(
                container = container,
                viewModel = browserVm,
                onOpenDocument = { docId -> navController.navigate(Routes.reader(docId)) },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                onBack = { navController.popBackStack() }
            )
        }

        composable(Routes.SETTINGS) {
            SettingsScreen(
                container = container,
                onBack = { navController.popBackStack() }
            )
        }

        composable(
            route = Routes.READER,
            arguments = listOf(navArgument("docId") { type = NavType.LongType })
        ) { entry ->
            val docId = entry.arguments?.getLong("docId") ?: return@composable
            val readerVm: ReaderViewModel = viewModel(
                key = "reader_$docId",
                factory = ReaderViewModel.factory(container, docId)
            )
            ReaderScreen(
                container = container,
                viewModel = readerVm,
                onBack = { navController.popBackStack() }
            )
        }

        navigation(startDestination = Routes.SCAN_CAMERA, route = Routes.SCAN_GRAPH) {
            composable(Routes.SCAN_CAMERA) { backStackEntry ->
                val parentEntry = remember(backStackEntry) {
                    navController.getBackStackEntry(Routes.SCAN_GRAPH)
                }
                val scanVm: ScannerViewModel = viewModel(
                    viewModelStoreOwner = parentEntry,
                    factory = ScannerViewModel.factory(container)
                )
                CameraScanScreen(
                    viewModel = scanVm,
                    onBack = { navController.popBackStack() },
                    onReviewSession = { navController.navigate(Routes.SCAN_EDIT) }
                )
            }

            composable(Routes.SCAN_EDIT) { backStackEntry ->
                val parentEntry = remember(backStackEntry) {
                    navController.getBackStackEntry(Routes.SCAN_GRAPH)
                }
                val scanVm: ScannerViewModel = viewModel(
                    viewModelStoreOwner = parentEntry,
                    factory = ScannerViewModel.factory(container)
                )
                ScanEditScreen(
                    viewModel = scanVm,
                    onAddMorePages = { navController.popBackStack(Routes.SCAN_CAMERA, inclusive = false) },
                    onProceedToExport = { navController.navigate(Routes.SCAN_EXPORT) },
                    onBack = { navController.popBackStack() }
                )
            }

            composable(Routes.SCAN_EXPORT) { backStackEntry ->
                val parentEntry = remember(backStackEntry) {
                    navController.getBackStackEntry(Routes.SCAN_GRAPH)
                }
                val scanVm: ScannerViewModel = viewModel(
                    viewModelStoreOwner = parentEntry,
                    factory = ScannerViewModel.factory(container)
                )
                ScanExportScreen(
                    container = container,
                    viewModel = scanVm,
                    onBack = { navController.popBackStack() },
                    onOpenExportedDocument = { docId ->
                        navController.navigate(Routes.reader(docId)) {
                            popUpTo(Routes.LIBRARY) { inclusive = false }
                        }
                    },
                    onFinishToLibrary = {
                        navController.popBackStack(Routes.LIBRARY, inclusive = false)
                    }
                )
            }
        }
    }
}
