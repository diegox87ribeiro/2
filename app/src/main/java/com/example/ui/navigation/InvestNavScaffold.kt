package com.example.ui.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PermanentDrawerSheet
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.data.importexport.ImportParseResult
import com.example.data.local.ImportHistoryEntity
import com.example.domain.model.AssetClass
import com.example.domain.model.AssetDetailTab
import com.example.domain.model.ConsolidatedExecutiveReport
import com.example.domain.model.DataComGroup
import com.example.domain.model.FirestoreAssetAuditSummary
import com.example.domain.model.HhiRiskReport
import com.example.domain.model.MarketAsset
import com.example.domain.model.OperationType
import com.example.domain.model.OrderScreenshotRecognitionState
import com.example.domain.model.PortfolioItemView
import com.example.domain.model.PortfolioType
import com.example.ui.screens.AiAgentsScreen
import com.example.ui.screens.AlertsAndGoalsScreen
import com.example.ui.screens.AssetClassExplorerScreen
import com.example.ui.screens.AssetComparatorScreen
import com.example.ui.screens.AssetDetailScreen
import com.example.ui.screens.CryptoScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.DataComGroupDetailScreen
import com.example.ui.screens.DividendCalendarScreen
import com.example.ui.screens.FundamentalAnalysisScreen
import com.example.ui.screens.PortfolioClassDetailScreen
import com.example.ui.screens.PortfolioScreen
import com.example.ui.screens.ProfitChartSyncScreen
import com.example.ui.screens.RebalanceAdvisorScreen
import com.example.ui.screens.ReportsAndArchitectureScreen
import com.example.ui.screens.RiskHhiScreen
import com.example.ui.screens.SimulatorScreen
import com.example.ui.screens.TaxDarfScreen
import com.example.ui.screens.TechnicalAnalysisScreen
import com.example.ui.theme.DeepNavySurface
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.SubtleBorder
import com.example.ui.theme.TextSecondary
import com.example.ui.viewmodel.AiAgentsViewModel
import com.example.ui.viewmodel.AssetAuditRunState
import com.example.ui.viewmodel.CloudAssetAuditsUiState
import com.example.ui.viewmodel.CloudAssetsUiState
import com.example.ui.viewmodel.CloudReportsUiState
import com.example.ui.viewmodel.InvestDashboardState
import com.example.ui.viewmodel.InvestViewModel
import com.example.ui.viewmodel.SmartAlertsUiState
import kotlinx.coroutines.launch

@Composable
fun InvestAppRoot(
    viewModel: InvestViewModel = viewModel(),
    aiAgentsViewModel: AiAgentsViewModel = viewModel(),
    userDisplayName: String = "Investidor",
    onSignOut: () -> Unit = {},
    cloudReportsUiState: CloudReportsUiState = CloudReportsUiState.Success(emptyList()),
    isCloudSyncing: Boolean = false,
    cloudSyncMessage: String? = null,
    onClearCloudSyncMessage: () -> Unit = {},
    onSyncConsolidatedReport: (ConsolidatedExecutiveReport, HhiRiskReport, ImportHistoryEntity?, Int) -> Unit = { _, _, _, _ -> },
    cloudAssetsUiState: CloudAssetsUiState = CloudAssetsUiState.Success(emptyList()),
    assetAuditsUiState: CloudAssetAuditsUiState = CloudAssetAuditsUiState.Success(emptyList()),
    activeAuditRunState: AssetAuditRunState = AssetAuditRunState.Idle,
    isSyncingAssets: Boolean = false,
    onSyncAssetsToFirestore: (List<PortfolioItemView>, List<MarketAsset>) -> Unit = { _, _ -> },
    onRunGeminiAssetAudit: (String) -> Unit = {},
    onSelectSavedAudit: (FirestoreAssetAuditSummary) -> Unit = {},
    onDismissAuditState: () -> Unit = {}
) {
    val navController = rememberNavController()
    val state by viewModel.dashboardState.collectAsStateWithLifecycle()
    val smartAlertsState by viewModel.smartAlertsState.collectAsStateWithLifecycle()
    val selectedPortfolioType by viewModel.selectedPortfolioType.collectAsStateWithLifecycle()
    val importFeedback by viewModel.importFeedback.collectAsStateWithLifecycle()
    val pendingImportPreview by viewModel.pendingImportPreview.collectAsStateWithLifecycle()
    val orderScreenshotState by viewModel.orderScreenshotState.collectAsStateWithLifecycle()
    val statusBanner by viewModel.statusBannerMessage.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(statusBanner) {
        statusBanner?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusBanner()
        }
    }

    LaunchedEffect(cloudSyncMessage) {
        cloudSyncMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            onClearCloudSyncMessage()
        }
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route ?: InvestRoutes.ROUTE_DASHBOARD
    val isDataComGroupRoute = currentRoute == InvestRoutes.ROUTE_DATA_COM_GROUP || currentRoute.startsWith("data_com_grupo/")
    val isPortfolioClassRoute = currentRoute == InvestRoutes.ROUTE_PORTFOLIO_CLASS || currentRoute.startsWith("carteira_classe/")
    val isAssetDetailRoute = currentRoute == InvestRoutes.ROUTE_ASSET_DETAIL || currentRoute.startsWith("ativo_detalhe/")
    val activeDataComGroup = DataComGroup.entries.firstOrNull {
        it.code == navBackStackEntry?.arguments?.getString("groupCode")
    } ?: DataComGroup.G1
    val activePortfolioClass = AssetClass.entries.firstOrNull {
        it.name == navBackStackEntry?.arguments?.getString("assetClassName")
    } ?: AssetClass.ACOES_BR
    val activeAssetDetailTicker = navBackStackEntry?.arguments?.getString("ticker").orEmpty().uppercase()
    val currentModule = when {
        isDataComGroupRoute -> ALL_INVEST_MODULES.first { it.route == InvestRoutes.ROUTE_CALENDARIO }
        isPortfolioClassRoute || isAssetDetailRoute -> ALL_INVEST_MODULES.first { it.route == InvestRoutes.ROUTE_CARTEIRA }
        else -> ALL_INVEST_MODULES.firstOrNull { it.route == currentRoute } ?: ALL_INVEST_MODULES.first()
    }

    val navigateTo: (String) -> Unit = { route ->
        if (route != currentRoute) {
            navController.navigate(route) {
                popUpTo(InvestRoutes.ROUTE_DASHBOARD) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isExpanded = maxWidth >= 840.dp
        val isMedium = maxWidth in 600.dp..839.dp

        if (isExpanded) {
            PermanentNavigationDrawer(
                drawerContent = {
                    PermanentDrawerSheet(modifier = Modifier.width(272.dp), drawerContainerColor = DeepNavySurface) {
                        InvestSidebarContent(
                            currentRoute = currentRoute,
                            userDisplayName = userDisplayName,
                            onSelectModule = navigateTo,
                            onSignOut = onSignOut
                        )
                    }
                }
            ) {
                MainScaffoldBody(
                    currentModule = currentModule,
                    currentRoute = currentRoute,
                    isDataComGroupRoute = isDataComGroupRoute,
                    activeDataComGroup = activeDataComGroup,
                    isPortfolioClassRoute = isPortfolioClassRoute,
                    activePortfolioClass = activePortfolioClass,
                    isAssetDetailRoute = isAssetDetailRoute,
                    activeAssetDetailTicker = activeAssetDetailTicker,
                    showMenuButton = false,
                    showBottomBar = false,
                    showRail = false,
                    onOpenDrawer = {},
                    onNavigate = navigateTo,
                    snackbarHostState = snackbarHostState,
                    navController = navController,
                    viewModel = viewModel,
                    aiAgentsViewModel = aiAgentsViewModel,
                    state = state,
                    smartAlertsState = smartAlertsState,
                    selectedPortfolioType = selectedPortfolioType,
                    importFeedback = importFeedback,
                    pendingImportPreview = pendingImportPreview,
                    orderScreenshotState = orderScreenshotState,
                    cloudReportsUiState = cloudReportsUiState,
                    isCloudSyncing = isCloudSyncing,
                    onSyncConsolidatedReport = onSyncConsolidatedReport,
                    cloudAssetsUiState = cloudAssetsUiState,
                    assetAuditsUiState = assetAuditsUiState,
                    activeAuditRunState = activeAuditRunState,
                    isSyncingAssets = isSyncingAssets,
                    onSyncAssetsToFirestore = onSyncAssetsToFirestore,
                    onRunGeminiAssetAudit = onRunGeminiAssetAudit,
                    onSelectSavedAudit = onSelectSavedAudit,
                    onDismissAuditState = onDismissAuditState
                )
            }
        } else {
            val drawerState = rememberDrawerState(DrawerValue.Closed)
            val scope = rememberCoroutineScope()
            ModalNavigationDrawer(
                drawerState = drawerState,
                drawerContent = {
                    ModalDrawerSheet(modifier = Modifier.width(292.dp), drawerContainerColor = DeepNavySurface) {
                        InvestSidebarContent(
                            currentRoute = currentRoute,
                            userDisplayName = userDisplayName,
                            onSelectModule = { route ->
                                scope.launch { drawerState.close() }
                                navigateTo(route)
                            },
                            onSignOut = {
                                scope.launch { drawerState.close() }
                                onSignOut()
                            }
                        )
                    }
                }
            ) {
                MainScaffoldBody(
                    currentModule = currentModule,
                    currentRoute = currentRoute,
                    isDataComGroupRoute = isDataComGroupRoute,
                    activeDataComGroup = activeDataComGroup,
                    isPortfolioClassRoute = isPortfolioClassRoute,
                    activePortfolioClass = activePortfolioClass,
                    isAssetDetailRoute = isAssetDetailRoute,
                    activeAssetDetailTicker = activeAssetDetailTicker,
                    showMenuButton = true,
                    showBottomBar = !isMedium,
                    showRail = isMedium,
                    onOpenDrawer = { scope.launch { drawerState.open() } },
                    onNavigate = navigateTo,
                    snackbarHostState = snackbarHostState,
                    navController = navController,
                    viewModel = viewModel,
                    aiAgentsViewModel = aiAgentsViewModel,
                    state = state,
                    smartAlertsState = smartAlertsState,
                    selectedPortfolioType = selectedPortfolioType,
                    importFeedback = importFeedback,
                    pendingImportPreview = pendingImportPreview,
                    orderScreenshotState = orderScreenshotState,
                    cloudReportsUiState = cloudReportsUiState,
                    isCloudSyncing = isCloudSyncing,
                    onSyncConsolidatedReport = onSyncConsolidatedReport,
                    cloudAssetsUiState = cloudAssetsUiState,
                    assetAuditsUiState = assetAuditsUiState,
                    activeAuditRunState = activeAuditRunState,
                    isSyncingAssets = isSyncingAssets,
                    onSyncAssetsToFirestore = onSyncAssetsToFirestore,
                    onRunGeminiAssetAudit = onRunGeminiAssetAudit,
                    onSelectSavedAudit = onSelectSavedAudit,
                    onDismissAuditState = onDismissAuditState
                )
            }
        }
    }
}

@Composable
private fun InvestSidebarContent(
    currentRoute: String,
    userDisplayName: String,
    onSelectModule: (String) -> Unit,
    onSignOut: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxHeight()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 16.dp, horizontal = 12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(EmeraldContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Shield, contentDescription = "Logo INVEST AI", tint = EmeraldPrimary)
            }
            Spacer(Modifier.width(10.dp))
            Column {
                Text("INVEST AI", style = MaterialTheme.typography.titleLarge, color = EmeraldPrimary)
                Text(userDisplayName, style = MaterialTheme.typography.labelSmall, color = TextSecondary, maxLines = 1)
            }
        }
        Spacer(Modifier.height(10.dp))
        HorizontalDivider(color = SubtleBorder)
        Spacer(Modifier.height(8.dp))
        ModuleSection.entries.forEach { section ->
            Text(
                text = section.label.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
            )
            ALL_INVEST_MODULES.filter { it.section == section }.forEach { mod ->
                NavigationDrawerItem(
                    label = { Text("${mod.number}. ${mod.title}", style = MaterialTheme.typography.labelLarge) },
                    selected = currentRoute == mod.route,
                    onClick = { onSelectModule(mod.route) },
                    icon = { Icon(mod.icon, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    modifier = Modifier.padding(vertical = 2.dp).testTag("drawer_item_${mod.route}"),
                    colors = NavigationDrawerItemDefaults.colors(
                        selectedContainerColor = EmeraldContainer,
                        selectedIconColor = EmeraldPrimary,
                        selectedTextColor = EmeraldPrimary
                    )
                )
            }
            Spacer(Modifier.height(4.dp))
        }
        HorizontalDivider(color = SubtleBorder, modifier = Modifier.padding(vertical = 8.dp))
        OutlinedButton(
            onClick = onSignOut,
            modifier = Modifier.fillMaxWidth().testTag("sign_out_button")
        ) {
            Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Sair da Conta Google")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScaffoldBody(
    currentModule: InvestModuleDest,
    currentRoute: String,
    isDataComGroupRoute: Boolean,
    activeDataComGroup: DataComGroup,
    isPortfolioClassRoute: Boolean,
    activePortfolioClass: AssetClass,
    isAssetDetailRoute: Boolean,
    activeAssetDetailTicker: String,
    showMenuButton: Boolean,
    showBottomBar: Boolean,
    showRail: Boolean,
    onOpenDrawer: () -> Unit,
    onNavigate: (String) -> Unit,
    snackbarHostState: SnackbarHostState,
    navController: NavHostController,
    viewModel: InvestViewModel,
    aiAgentsViewModel: AiAgentsViewModel,
    state: InvestDashboardState,
    smartAlertsState: SmartAlertsUiState,
    selectedPortfolioType: PortfolioType,
    importFeedback: ImportParseResult?,
    pendingImportPreview: ImportParseResult?,
    orderScreenshotState: OrderScreenshotRecognitionState,
    cloudReportsUiState: CloudReportsUiState,
    isCloudSyncing: Boolean,
    onSyncConsolidatedReport: (ConsolidatedExecutiveReport, HhiRiskReport, ImportHistoryEntity?, Int) -> Unit,
    cloudAssetsUiState: CloudAssetsUiState,
    assetAuditsUiState: CloudAssetAuditsUiState,
    activeAuditRunState: AssetAuditRunState,
    isSyncingAssets: Boolean,
    onSyncAssetsToFirestore: (List<PortfolioItemView>, List<MarketAsset>) -> Unit,
    onRunGeminiAssetAudit: (String) -> Unit,
    onSelectSavedAudit: (FirestoreAssetAuditSummary) -> Unit,
    onDismissAuditState: () -> Unit
) {
    val isNestedDetailRoute = isDataComGroupRoute || isPortfolioClassRoute || isAssetDetailRoute
    Scaffold(
        containerColor = ObsidianBg,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = DeepNavySurface),
                navigationIcon = {
                    if (isNestedDetailRoute) {
                        IconButton(
                            onClick = { navController.popBackStack() },
                            modifier = Modifier.testTag("topbar_back_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Voltar")
                        }
                    } else if (showMenuButton) {
                        IconButton(onClick = onOpenDrawer, modifier = Modifier.testTag("open_drawer_button")) {
                            Icon(Icons.Default.Menu, contentDescription = "Abrir menu de módulos")
                        }
                    }
                },
                title = {
                    Column {
                        when {
                            isDataComGroupRoute -> {
                                Text("Grupo ${activeDataComGroup.code} • Datas-Com", style = MaterialTheme.typography.titleMedium)
                                Text("${activeDataComGroup.label} • Lista de Ativos", style = MaterialTheme.typography.labelSmall, color = EmeraldPrimary)
                            }
                            isPortfolioClassRoute -> {
                                Text(activePortfolioClass.label, style = MaterialTheme.typography.titleMedium)
                                Text("Carteira Real • Ativos da Classe", style = MaterialTheme.typography.labelSmall, color = EmeraldPrimary)
                            }
                            isAssetDetailRoute -> {
                                Text("Ativo • ${activeAssetDetailTicker.ifBlank { "Detalhes" }}", style = MaterialTheme.typography.titleMedium)
                                Text("Ordens, Cotações, Proventos & Preço Médio", style = MaterialTheme.typography.labelSmall, color = EmeraldPrimary)
                            }
                            else -> {
                                Text(currentModule.title, style = MaterialTheme.typography.titleMedium)
                                Text("INVEST AI • Módulo ${currentModule.number}/${ALL_INVEST_MODULES.size}", style = MaterialTheme.typography.labelSmall, color = EmeraldPrimary)
                            }
                        }
                    }
                },
                actions = {
                    val activeAlertsBadgeCount = smartAlertsState.swingAlerts.count { it.isEnabled } +
                        smartAlertsState.investmentGoals.count { it.isEnabled && !it.hasTriggered } +
                        state.priceTargetAlerts.count { it.isEnabled && !it.hasTriggered }
                    IconButton(
                        onClick = { onNavigate(InvestRoutes.ROUTE_ALERTAS) },
                        modifier = Modifier.size(48.dp).testTag("topbar_alerts_button")
                    ) {
                        BadgedBox(
                            badge = {
                                if (activeAlertsBadgeCount > 0) {
                                    Badge(containerColor = EmeraldPrimary) {
                                        Text(
                                            text = if (activeAlertsBadgeCount > 9) "9+" else "$activeAlertsBadgeCount",
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.NotificationsActive,
                                contentDescription = "Abrir central de alertas e metas",
                                tint = if (currentRoute == InvestRoutes.ROUTE_ALERTAS) EmeraldPrimary else TextSecondary
                            )
                        }
                    }
                    Surface(shape = RoundedCornerShape(8.dp), color = EmeraldContainer.copy(alpha = 0.6f), modifier = Modifier.padding(end = 12.dp)) {
                        Text("SOMENTE ANÁLISE", style = MaterialTheme.typography.labelSmall, color = EmeraldPrimary, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                    }
                }
            )
        },
        bottomBar = {
            if (showBottomBar) {
                NavigationBar(containerColor = DeepNavySurface, windowInsets = WindowInsets.navigationBars) {
                    BOTTOM_QUICK_MODULES.forEach { mod ->
                        NavigationBarItem(
                            selected = currentRoute == mod.route,
                            onClick = { onNavigate(mod.route) },
                            icon = { Icon(mod.icon, contentDescription = mod.shortTitle) },
                            label = {
                                Text(
                                    text = mod.shortTitle,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 10.sp,
                                        letterSpacing = 0.sp
                                    )
                                )
                            },
                            colors = NavigationBarItemDefaults.colors(selectedIconColor = EmeraldPrimary, selectedTextColor = EmeraldPrimary, indicatorColor = EmeraldContainer),
                            modifier = Modifier.testTag("bottom_nav_${mod.route}")
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Row(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            if (showRail) {
                NavigationRail(containerColor = DeepNavySurface) {
                    BOTTOM_QUICK_MODULES.forEach { mod ->
                        NavigationRailItem(
                            selected = currentRoute == mod.route,
                            onClick = { onNavigate(mod.route) },
                            icon = { Icon(mod.icon, contentDescription = mod.shortTitle) },
                            label = { Text(mod.shortTitle) },
                            colors = NavigationRailItemDefaults.colors(selectedIconColor = EmeraldPrimary, selectedTextColor = EmeraldPrimary, indicatorColor = EmeraldContainer),
                            modifier = Modifier.testTag("rail_nav_${mod.route}")
                        )
                    }
                }
            }

            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                NavHost(
                    navController = navController,
                    startDestination = InvestRoutes.ROUTE_DASHBOARD,
                    enterTransition = {
                        val dir = if (moduleIndexForRoute(targetState.destination.route) >= moduleIndexForRoute(initialState.destination.route)) {
                            AnimatedContentTransitionScope.SlideDirection.Start
                        } else {
                            AnimatedContentTransitionScope.SlideDirection.End
                        }
                        fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                            slideIntoContainer(dir, tween(240, easing = FastOutSlowInEasing)) { it / 6 }
                    },
                    exitTransition = {
                        val dir = if (moduleIndexForRoute(targetState.destination.route) >= moduleIndexForRoute(initialState.destination.route)) {
                            AnimatedContentTransitionScope.SlideDirection.Start
                        } else {
                            AnimatedContentTransitionScope.SlideDirection.End
                        }
                        fadeOut(tween(180)) +
                            slideOutOfContainer(dir, tween(220, easing = FastOutSlowInEasing)) { it / 10 }
                    },
                    popEnterTransition = {
                        fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                            slideIntoContainer(AnimatedContentTransitionScope.SlideDirection.End, tween(240, easing = FastOutSlowInEasing)) { it / 6 }
                    },
                    popExitTransition = {
                        fadeOut(tween(180)) +
                            slideOutOfContainer(AnimatedContentTransitionScope.SlideDirection.End, tween(220, easing = FastOutSlowInEasing)) { it / 10 }
                    }
                ) {
                    composable(InvestRoutes.ROUTE_DASHBOARD) {
                        DashboardScreen(
                            state = state,
                            onNavigate = onNavigate,
                            onLoadDemoPortfolio = viewModel::loadDemoRealPortfolio,
                            onOpenDataComGroup = { grp ->
                                navController.navigate(InvestRoutes.dataComGroupRoute(grp)) {
                                    launchSingleTop = true
                                }
                            },
                            onOpenPortfolioClass = { assetClass ->
                                navController.navigate(InvestRoutes.portfolioClassRoute(assetClass)) {
                                    launchSingleTop = true
                                }
                            },
                            onToggleHideBanners = viewModel::setHideInfoBanners,
                            onRecordDividend = { ticker, totalBrl, notes ->
                                viewModel.recordOperation(
                                    portfolioType = PortfolioType.REAL,
                                    ticker = ticker,
                                    operationType = OperationType.PROVENTO,
                                    quantity = 1.0,
                                    unitPrice = totalBrl,
                                    notes = notes.ifBlank { "Provento recebido" }
                                )
                            },
                            onQueryLiveQuote = viewModel::queryLiveAssetQuote
                        )
                    }
                    composable(InvestRoutes.ROUTE_CARTEIRA) {
                        PortfolioScreen(
                            state = state, selectedType = selectedPortfolioType, importFeedback = importFeedback, pendingImportPreview = pendingImportPreview,
                            onSelectType = viewModel::selectPortfolioType, onImportUri = viewModel::previewSpreadsheetImport,
                            onConfirmPendingImport = viewModel::confirmPendingImport, onDismissPendingImport = viewModel::dismissPendingImport,
                            onDismissImportFeedback = viewModel::clearImportFeedback, onBuildTemplateCsv = viewModel::buildStandardCsvTemplate,
                            onBuildQuickUpdateCsv = viewModel::buildQuickUpdateCsvTemplate,
                            onBuildPortfolioCsv = viewModel::buildPortfolioCsvExport, onNotify = viewModel::notifyMessage,
                            onLoadDemoReal = viewModel::loadDemoRealPortfolio, onClearPortfolio = viewModel::clearPortfolio,
                            onAddManualPosition = viewModel::addManualPosition, onUpdatePosition = viewModel::updatePosition,
                            onRecordOperation = viewModel::recordOperation,
                            onDeletePosition = viewModel::deletePosition, onUpdateCash = viewModel::updateCashBalance,
                            onOpenProfitChart = { onNavigate(InvestRoutes.ROUTE_PROFITCHART) },
                            onRefreshPortfolioLive = viewModel::refreshAndApplyLiveQuotesForPortfolio,
                            orderScreenshotState = orderScreenshotState,
                            onRecognizeOrderScreenshot = viewModel::recognizeOrderScreenshot,
                            onConfirmScreenshotOrders = viewModel::commitRecognizedScreenshotOrders,
                            onDismissScreenshotReview = viewModel::dismissOrderScreenshotReview,
                            onUpdateOperation = viewModel::updatePortfolioOperation,
                            onDeleteOperation = viewModel::deleteOperation,
                            onRestoreAuditEntry = viewModel::restoreFromAuditLog,
                            onOpenAssetDetail = { ticker, tab ->
                                navController.navigate(InvestRoutes.assetDetailRoute(ticker, tab)) {
                                    launchSingleTop = true
                                }
                            }
                        )
                    }
                    composable(InvestRoutes.ROUTE_ACOES_BR) {
                        AssetClassExplorerScreen(
                            assetClass = AssetClass.ACOES_BR,
                            allAssets = state.marketAssets,
                            liveLookupState = state.liveLookupState,
                            isLiveBatchRefreshing = state.isLiveBatchRefreshing,
                            onRefreshLiveAssets = viewModel::refreshLiveQuotesForTickers,
                            onQueryLiveQuote = viewModel::queryLiveAssetQuote
                        )
                    }
                    composable(InvestRoutes.ROUTE_FIIS) {
                        AssetClassExplorerScreen(
                            assetClass = AssetClass.FII,
                            allAssets = state.marketAssets,
                            liveLookupState = state.liveLookupState,
                            isLiveBatchRefreshing = state.isLiveBatchRefreshing,
                            onRefreshLiveAssets = viewModel::refreshLiveQuotesForTickers,
                            onQueryLiveQuote = viewModel::queryLiveAssetQuote
                        )
                    }
                    composable(InvestRoutes.ROUTE_FIAGROS) {
                        AssetClassExplorerScreen(
                            assetClass = AssetClass.FIAGRO,
                            allAssets = state.marketAssets,
                            liveLookupState = state.liveLookupState,
                            isLiveBatchRefreshing = state.isLiveBatchRefreshing,
                            onRefreshLiveAssets = viewModel::refreshLiveQuotesForTickers,
                            onQueryLiveQuote = viewModel::queryLiveAssetQuote
                        )
                    }
                    composable(InvestRoutes.ROUTE_ETFS) {
                        AssetClassExplorerScreen(
                            assetClass = AssetClass.ETF,
                            allAssets = state.marketAssets,
                            liveLookupState = state.liveLookupState,
                            isLiveBatchRefreshing = state.isLiveBatchRefreshing,
                            onRefreshLiveAssets = viewModel::refreshLiveQuotesForTickers,
                            onQueryLiveQuote = viewModel::queryLiveAssetQuote
                        )
                    }
                    composable(InvestRoutes.ROUTE_RENDA_FIXA) { AssetClassExplorerScreen(AssetClass.RENDA_FIXA, state.marketAssets) }
                    composable(InvestRoutes.ROUTE_CRIPTO) { CryptoScreen(state, viewModel::updateCryptoAllocations, viewModel::resetCryptoWallet) }
                    composable(InvestRoutes.ROUTE_CALENDARIO) {
                        val upcomingDividendRecognitionState by viewModel.upcomingDividendRecognitionState.collectAsStateWithLifecycle()
                        val dividendExplanationState by viewModel.dividendExplanationState.collectAsStateWithLifecycle()
                        DividendCalendarScreen(
                            state = state,
                            onOpenDataComGroup = { grp ->
                                navController.navigate(InvestRoutes.dataComGroupRoute(grp)) {
                                    launchSingleTop = true
                                }
                            },
                            onRecordDividend = { ticker, quantity, unitPrice, dateIso, notes ->
                                viewModel.recordOperation(
                                    portfolioType = PortfolioType.REAL,
                                    ticker = ticker,
                                    operationType = OperationType.PROVENTO,
                                    quantity = quantity,
                                    unitPrice = unitPrice,
                                    notes = notes.ifBlank { "Provento recebido" },
                                    dateIso = dateIso
                                )
                            },
                            onDeleteDividendOperation = viewModel::deleteOperation,
                            onUpdateDividendDateAlerts = viewModel::updateDividendDateAlertConfig,
                            onCheckDividendDateAlertsNow = viewModel::checkDividendDateAlertsNow,
                            onSendTestDividendDateAlert = viewModel::sendTestDividendDateNotification,
                            onSaveDividendEvent = viewModel::saveDividendEvent,
                            onTransitionDividendStatus = { eventId, draft, targetStatus ->
                                viewModel.transitionDividendStatus(eventId, draft, targetStatus)
                            },
                            onSoftDeleteDividendEvent = viewModel::softDeleteDividendEvent,
                            onRestoreDividendEvent = viewModel::restoreDividendEvent,
                            onRenameDividendTicker = viewModel::renameDividendTicker,
                            onRefreshDividendsNow = viewModel::refreshDividendsNow,
                            onRestoreAuditEntry = viewModel::restoreFromAuditLog,
                            onNotify = viewModel::notifyMessage,
                            upcomingDividendRecognitionState = upcomingDividendRecognitionState,
                            dividendExplanationState = dividendExplanationState,
                            onUpdateJcpIrrfRate = viewModel::updateJcpIrrfRatePercent,
                            onGenerateRadarProjections = viewModel::generateAndSaveRadarProjections,
                            onScanUpcomingDividendsPrint = viewModel::recognizeUpcomingDividendsScreenshot,
                            onCommitUpcomingDividends = viewModel::commitRecognizedUpcomingDividends,
                            onDismissUpcomingDividends = viewModel::dismissUpcomingDividendRecognition,
                            onExplainDividends = viewModel::explainDividendSnapshot,
                            onDismissDividendExplanation = viewModel::clearDividendExplanation
                        )
                    }
                    composable(
                        route = InvestRoutes.ROUTE_DATA_COM_GROUP,
                        arguments = listOf(navArgument("groupCode") { type = NavType.StringType })
                    ) { backStackEntry ->
                        val code = backStackEntry.arguments?.getString("groupCode")
                        val grp = DataComGroup.entries.firstOrNull { it.code == code } ?: DataComGroup.G1
                        DataComGroupDetailScreen(
                            group = grp,
                            state = state,
                            onSelectGroup = { nextGrp ->
                                navController.navigate(InvestRoutes.dataComGroupRoute(nextGrp)) {
                                    popUpTo(InvestRoutes.ROUTE_DATA_COM_GROUP) { inclusive = true }
                                    launchSingleTop = true
                                }
                            },
                            onBack = { navController.popBackStack() },
                            onOpenCarteira = { onNavigate(InvestRoutes.ROUTE_CARTEIRA) }
                        )
                    }
                    composable(
                        route = InvestRoutes.ROUTE_PORTFOLIO_CLASS,
                        arguments = listOf(navArgument("assetClassName") { type = NavType.StringType })
                    ) { backStackEntry ->
                        val clsName = backStackEntry.arguments?.getString("assetClassName")
                        val cls = AssetClass.entries.firstOrNull { it.name == clsName } ?: AssetClass.ACOES_BR
                        PortfolioClassDetailScreen(
                            assetClass = cls,
                            state = state,
                            onSelectClass = { nextClass ->
                                navController.navigate(InvestRoutes.portfolioClassRoute(nextClass)) {
                                    popUpTo(InvestRoutes.ROUTE_PORTFOLIO_CLASS) { inclusive = true }
                                    launchSingleTop = true
                                }
                            },
                            onUpdatePosition = viewModel::updatePosition,
                            onDeletePosition = viewModel::deletePosition,
                            onOpenCarteira = { onNavigate(InvestRoutes.ROUTE_CARTEIRA) },
                            onBack = { navController.popBackStack() }
                        )
                    }
                    composable(
                        route = InvestRoutes.ROUTE_ASSET_DETAIL,
                        arguments = listOf(
                            navArgument("ticker") { type = NavType.StringType },
                            navArgument("tab") { type = NavType.StringType }
                        )
                    ) { backStackEntry ->
                        val tkr = backStackEntry.arguments?.getString("ticker").orEmpty()
                        val tab = AssetDetailTab.fromCode(backStackEntry.arguments?.getString("tab"))
                        AssetDetailScreen(
                            ticker = tkr,
                            initialTab = tab,
                            state = state,
                            selectedPortfolioType = selectedPortfolioType,
                            onQueryLiveQuote = viewModel::queryLiveAssetQuote,
                            onUpdatePosition = viewModel::updatePosition,
                            onDeletePosition = viewModel::deletePosition,
                            onRecordOperation = viewModel::recordOperation,
                            onUpdateOperation = viewModel::updatePortfolioOperation,
                            onDeleteOperation = viewModel::deleteOperation,
                            onSaveDividendEvent = viewModel::saveDividendEvent,
                            onSoftDeleteDividendEvent = viewModel::softDeleteDividendEvent
                        )
                    }
                    composable(InvestRoutes.ROUTE_FUNDAMENTALISTA) {
                        FundamentalAnalysisScreen(
                            state = state,
                            onUpdateCriteria = viewModel::updateStrategyCriteria,
                            onQueryLiveQuote = viewModel::queryLiveAssetQuote,
                            onRefreshLiveBatch = viewModel::refreshLiveQuotesForTickers,
                            onApplyLiveQuoteToPortfolio = viewModel::applyLiveQuoteToPortfolio,
                            onCreatePriceAlert = viewModel::addPriceTargetAlert,
                            onTogglePriceAlert = viewModel::togglePriceTargetAlert,
                            onRearmPriceAlert = viewModel::rearmPriceTargetAlert,
                            onDeletePriceAlert = viewModel::deletePriceTargetAlert,
                            onCheckPriceAlertsNow = viewModel::checkPriceAlertsNow,
                            onNotificationPermissionGranted = viewModel::onNotificationPermissionGranted
                        )
                    }
                    composable(InvestRoutes.ROUTE_TECNICA) {
                        TechnicalAnalysisScreen(
                            state = state,
                            onQueryLiveQuote = viewModel::queryLiveAssetQuote,
                            onApplyLiveQuoteToPortfolio = viewModel::applyLiveQuoteToPortfolio,
                            onCreatePriceAlert = viewModel::addPriceTargetAlert,
                            onTogglePriceAlert = viewModel::togglePriceTargetAlert,
                            onRearmPriceAlert = viewModel::rearmPriceTargetAlert,
                            onDeletePriceAlert = viewModel::deletePriceTargetAlert,
                            onCheckPriceAlertsNow = viewModel::checkPriceAlertsNow,
                            onNotificationPermissionGranted = viewModel::onNotificationPermissionGranted
                        )
                    }
                    composable(InvestRoutes.ROUTE_RISCO_HHI) { RiskHhiScreen(state) }
                    composable(InvestRoutes.ROUTE_SIMULADOR) { SimulatorScreen(state, viewModel::simulatePortfolioScenario) }
                    composable(InvestRoutes.ROUTE_OPORTUNIDADES_IA) {
                        AiAgentsScreen(state = state, onSetConsent = viewModel::setAiPortfolioConsent, aiAgentsViewModel = aiAgentsViewModel)
                    }
                    composable(InvestRoutes.ROUTE_RELATORIOS) {
                        ReportsAndArchitectureScreen(
                            state = state,
                            reportText = viewModel.buildReportText(),
                            onSaveFutureIntegrations = viewModel::setFutureIntegrations,
                            aiAgentsViewModel = aiAgentsViewModel,
                            cloudReportsUiState = cloudReportsUiState,
                            isCloudSyncing = isCloudSyncing,
                            onSyncConsolidatedReport = onSyncConsolidatedReport,
                            cloudAssetsUiState = cloudAssetsUiState,
                            assetAuditsUiState = assetAuditsUiState,
                            activeAuditRunState = activeAuditRunState,
                            isSyncingAssets = isSyncingAssets,
                            onSyncAssetsToFirestore = {
                                onSyncAssetsToFirestore(state.realPositions, state.marketAssets)
                            },
                            onRunGeminiAssetAudit = onRunGeminiAssetAudit,
                            onSelectSavedAudit = onSelectSavedAudit,
                            onDismissAuditState = onDismissAuditState
                        )
                    }
                    composable(InvestRoutes.ROUTE_PROFITCHART) {
                        ProfitChartSyncScreen(
                            state = state,
                            onConnectAndSync = viewModel::connectAndSyncProfitChart,
                            onSyncNow = viewModel::syncProfitChartNow,
                            onImportExportedFile = viewModel::importProfitChartFile,
                            onDisconnect = viewModel::disconnectProfitChart,
                            orderScreenshotState = orderScreenshotState,
                            onRecognizeOrderScreenshot = viewModel::recognizeOrderScreenshot,
                            onConfirmScreenshotOrders = viewModel::commitRecognizedScreenshotOrders,
                            onDismissScreenshotReview = viewModel::dismissOrderScreenshotReview
                        )
                    }
                    composable(InvestRoutes.ROUTE_COMPARADOR) {
                        AssetComparatorScreen(
                            state = state,
                            onQueryLiveQuote = viewModel::queryLiveAssetQuote
                        )
                    }
                    composable(InvestRoutes.ROUTE_REBALANCEAMENTO) {
                        RebalanceAdvisorScreen(
                            state = state,
                            onSaveTargets = viewModel::saveRebalanceTargets
                        )
                    }
                    composable(InvestRoutes.ROUTE_IMPOSTO_DARF) {
                        TaxDarfScreen(
                            state = state,
                            onSaveCarryLoss = viewModel::saveTaxCarryLoss
                        )
                    }
                    composable(InvestRoutes.ROUTE_ALERTAS) {
                        AlertsAndGoalsScreen(
                            state = state,
                            smartState = smartAlertsState,
                            onCreateSwingAlert = viewModel::addSwingAlert,
                            onToggleSwingAlert = viewModel::toggleSwingAlert,
                            onResetSwingAlert = viewModel::resetSwingAlert,
                            onDeleteSwingAlert = viewModel::deleteSwingAlert,
                            onCreateInvestmentGoal = viewModel::addInvestmentGoal,
                            onToggleInvestmentGoal = viewModel::toggleInvestmentGoal,
                            onRearmInvestmentGoal = viewModel::rearmInvestmentGoal,
                            onDeleteInvestmentGoal = viewModel::deleteInvestmentGoal,
                            onCreatePriceAlert = viewModel::addPriceTargetAlert,
                            onTogglePriceAlert = viewModel::togglePriceTargetAlert,
                            onRearmPriceAlert = viewModel::rearmPriceTargetAlert,
                            onDeletePriceAlert = viewModel::deletePriceTargetAlert,
                            onCheckPriceAlertsNow = viewModel::checkPriceAlertsNow,
                            onCheckAllSmartAlertsNow = viewModel::checkAllSmartAlertsNow,
                            onSendTestNotification = viewModel::sendTestSmartNotification,
                            onClearAlertHistory = viewModel::clearAlertHistory,
                            onNotificationPermissionGranted = viewModel::onNotificationPermissionGranted
                        )
                    }
                }
            }
        }
    }
}
