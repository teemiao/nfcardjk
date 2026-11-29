package com.example

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Nfc
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.nfc.NfcManager
import com.example.ui.screens.CardDetailScreen
import com.example.ui.screens.CardsScreen
import com.example.ui.screens.MifareScreen
import com.example.ui.screens.ScanScreen
import com.example.ui.screens.ToolsScreen
import com.example.ui.screens.WriteScreen
import com.example.ui.theme.NfCardTheme
import com.example.viewmodel.NfCardViewModel
import com.example.viewmodel.NfcOperationMode
import kotlinx.coroutines.launch

private const val ROUTE_SCAN = "scan"
private const val ROUTE_WRITE = "write"
private const val ROUTE_MIFARE = "mifare"
private const val ROUTE_CARDS = "cards"
private const val ROUTE_TOOLS = "tools"
private const val ROUTE_CARD_DETAIL = "card_detail/{uid}"

private data class TopNavItem(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

private val TOP_NAV_ITEMS = listOf(
    TopNavItem(ROUTE_SCAN, R.string.nav_scan, Icons.Filled.Nfc, Icons.Outlined.Nfc),
    TopNavItem(ROUTE_WRITE, R.string.nav_write, Icons.Filled.EditNote, Icons.Outlined.EditNote),
    TopNavItem(ROUTE_MIFARE, R.string.nav_mifare, Icons.Filled.Memory, Icons.Outlined.Memory),
    TopNavItem(ROUTE_CARDS, R.string.nav_cards, Icons.Filled.CreditCard, Icons.Outlined.CreditCard),
    TopNavItem(ROUTE_TOOLS, R.string.nav_tools, Icons.Filled.Build, Icons.Outlined.Build)
)

class MainActivity : ComponentActivity() {

    private val viewModel: NfCardViewModel by viewModels()
    private lateinit var nfcManager: NfcManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        nfcManager = NfcManager(
            activity = this,
            onTagDetected = { tag -> viewModel.onTagDiscovered(tag) },
            onHardwareStateChanged = { state, caps -> viewModel.syncHardwareState(state, caps) }
        )
        lifecycle.addObserver(nfcManager)
        nfcManager.handleIntent(intent)

        setContent {
            NfCardTheme {
                NfCardApp(
                    viewModel = viewModel,
                    onOpenNfcSettings = { nfcManager.openNfcSettings() },
                    onSkipNdefCheckChanged = { skip -> nfcManager.setSkipNdefCheck(skip) }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        nfcManager.handleIntent(intent)
    }
}

@Composable
private fun NfCardApp(
    viewModel: NfCardViewModel,
    onOpenNfcSettings: () -> Unit,
    onSkipNdefCheckChanged: (Boolean) -> Unit
) {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val isTopLevelRoute = currentRoute in setOf(ROUTE_SCAN, ROUTE_WRITE, ROUTE_MIFARE, ROUTE_CARDS, ROUTE_TOOLS)

    val operationMode by viewModel.operationMode.collectAsStateWithLifecycle()
    LaunchedEffect(operationMode) {
        val shouldSkipNdef = operationMode == NfcOperationMode.MIFARE_READ_DUMP ||
            operationMode == NfcOperationMode.MIFARE_WRITE_DUMP ||
            operationMode == NfcOperationMode.APDU_CONSOLE
        onSkipNdefCheckChanged(shouldSkipNdef)
    }

    val hardwareState by viewModel.hardwareState.collectAsStateWithLifecycle()
    val capabilities by viewModel.hardwareCapabilities.collectAsStateWithLifecycle()
    val scanUiState by viewModel.scanUiState.collectAsStateWithLifecycle()
    val writeUiState by viewModel.writeUiState.collectAsStateWithLifecycle()
    val mifareUiState by viewModel.mifareUiState.collectAsStateWithLifecycle()
    val mifareDumps by viewModel.mifareDumps.collectAsStateWithLifecycle()
    val allCards by viewModel.allCards.collectAsStateWithLifecycle()
    val filteredCards by viewModel.filteredCards.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val selectedFilter by viewModel.selectedFilter.collectAsStateWithLifecycle()
    val uidInput by viewModel.uidInput.collectAsStateWithLifecycle()
    val uidResult by viewModel.uidConversionResult.collectAsStateWithLifecycle()
    val apduState by viewModel.apduConsoleState.collectAsStateWithLifecycle()

    val showMessage: (String) -> Unit = { msg ->
        scope.launch {
            snackbarHostState.showSnackbar(msg)
        }
    }

    val navigateToTopLevel: (String) -> Unit = { route ->
        if (route != ROUTE_WRITE) viewModel.cancelNdefWrite()
        if (route != ROUTE_MIFARE) viewModel.cancelMifareOperation()
        if (route != ROUTE_TOOLS) viewModel.cancelApduConsole()
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    val openCardDetail: (String) -> Unit = { uid ->
        navController.navigate("card_detail/${Uri.encode(uid)}")
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (isTopLevelRoute && !useNavRail) {
                    NavigationBar {
                        TOP_NAV_ITEMS.forEach { item ->
                            val selected = currentRoute == item.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateToTopLevel(item.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = stringResource(item.labelRes)
                                    )
                                },
                                label = { Text(stringResource(item.labelRes)) },
                                modifier = Modifier.testTag("nav_${item.route}")
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (isTopLevelRoute && useNavRail) {
                    NavigationRail {
                        TOP_NAV_ITEMS.forEach { item ->
                            val selected = currentRoute == item.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateToTopLevel(item.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = stringResource(item.labelRes)
                                    )
                                },
                                label = { Text(stringResource(item.labelRes)) },
                                modifier = Modifier.testTag("nav_rail_${item.route}")
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = ROUTE_SCAN,
                    modifier = Modifier.weight(1f)
                ) {
                    composable(ROUTE_SCAN) {
                        ScanScreen(
                            hardwareState = hardwareState,
                            scanUiState = scanUiState,
                            recentCards = allCards,
                            onOpenNfcSettings = onOpenNfcSettings,
                            onOpenCardDetail = openCardDetail,
                            onToggleFavorite = viewModel::toggleFavorite,
                            onShowMessage = showMessage
                        )
                    }
                    composable(ROUTE_WRITE) {
                        WriteScreen(
                            hardwareState = hardwareState,
                            writeState = writeUiState,
                            onUpdateWriteState = viewModel::updateWriteState,
                            onArmWrite = viewModel::armNdefWrite,
                            onCancelWrite = viewModel::cancelNdefWrite,
                            onDismissResult = viewModel::dismissWriteResult,
                            onOpenNfcSettings = onOpenNfcSettings
                        )
                    }
                    composable(ROUTE_MIFARE) {
                        MifareScreen(
                            hardwareState = hardwareState,
                            mifareState = mifareUiState,
                            dumps = mifareDumps,
                            onUpdateKeysText = viewModel::updateMifareKeysText,
                            onToggleDefaultKeys = viewModel::toggleMifareDefaultKeys,
                            onToggleFastRead = viewModel::toggleMifareFastRead,
                            onArmRead = viewModel::armMifareRead,
                            onArmWrite = viewModel::armMifareWrite,
                            onCancelOperation = viewModel::cancelMifareOperation,
                            onSelectDump = viewModel::selectMifareDump,
                            onSetWriteBlock0 = viewModel::setMifareWriteBlock0,
                            onSetWriteTrailers = viewModel::setMifareWriteTrailers,
                            onImportMct = viewModel::importMctDumpText,
                            onRenameDump = viewModel::renameMifareDump,
                            onUpdateBlockHex = viewModel::updateMifareBlockHex,
                            onDeleteDump = viewModel::deleteMifareDump,
                            onDismissStatus = viewModel::dismissMifareStatus,
                            onOpenNfcSettings = onOpenNfcSettings,
                            onShowMessage = showMessage
                        )
                    }
                    composable(ROUTE_CARDS) {
                        CardsScreen(
                            cards = filteredCards,
                            searchQuery = searchQuery,
                            selectedFilter = selectedFilter,
                            onSearchChange = viewModel::updateSearchQuery,
                            onFilterChange = viewModel::updateFilter,
                            onOpenCardDetail = openCardDetail,
                            onToggleFavorite = viewModel::toggleFavorite
                        )
                    }
                    composable(ROUTE_TOOLS) {
                        ToolsScreen(
                            hardwareState = hardwareState,
                            capabilities = capabilities,
                            recentCards = allCards,
                            uidInput = uidInput,
                            uidResult = uidResult,
                            apduState = apduState,
                            onUidInputChange = viewModel::updateUidConverterInput,
                            onApduInputChange = viewModel::updateApduCommandInput,
                            onAppendApduPreset = viewModel::appendApduPreset,
                            onArmApdu = viewModel::armApduConsole,
                            onCancelApdu = viewModel::cancelApduConsole,
                            onClearApduLogs = viewModel::clearApduLogs,
                            onOpenNfcSettings = onOpenNfcSettings,
                            onShowMessage = showMessage
                        )
                    }
                    composable(
                        route = ROUTE_CARD_DETAIL,
                        arguments = listOf(navArgument("uid") { type = NavType.StringType })
                    ) { entry ->
                        val uid = Uri.decode(entry.arguments?.getString("uid").orEmpty())
                        val card by viewModel.observeCardDetail(uid)
                            .collectAsStateWithLifecycle(initialValue = null)
                        val transactions by viewModel.observeCardTransactions(uid)
                            .collectAsStateWithLifecycle(initialValue = emptyList())
                        CardDetailScreen(
                            card = card,
                            transactions = transactions,
                            onBack = { navController.popBackStack() },
                            onToggleFavorite = viewModel::toggleFavorite,
                            onUpdateAliasAndNotes = viewModel::updateCardAliasAndNotes,
                            onDeleteCard = viewModel::deleteCard,
                            onShowMessage = showMessage
                        )
                    }
                }
            }
        }
    }
}
