package com.routepulse.driver.ui.screens

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.routepulse.driver.data.model.CustomerEntity
import com.routepulse.driver.data.model.CustomerStatus
import com.routepulse.driver.data.model.MainTab
import com.routepulse.driver.ui.strings.AppStrings
import com.routepulse.driver.ui.theme.AppColors
import com.routepulse.driver.ui.viewmodel.MainViewModel
import com.routepulse.driver.util.PhoneUtils
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@Composable
fun MainScreen(
    vm: MainViewModel,
    s: AppStrings,
    onOpenSettings: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val settings by vm.settings.collectAsState()
    val customers by vm.filteredCustomers.collectAsState()
    val allCustomers by vm.allCustomers.collectAsState()
    val stats by vm.summaryStats.collectAsState()
    val selectedTab by vm.selectedTab.collectAsState()
    val selectedRegion by vm.selectedRegion.collectAsState()
    val regionAttempt by vm.regionAttemptFilter.collectAsState()
    val noAnswerAttempt by vm.noAnswerAttemptFilter.collectAsState()
    val searchQuery by vm.searchQuery.collectAsState()
    val urgentOnly by vm.urgentOnly.collectAsState()
    val seq by vm.sequentialState.collectAsState()
    val selectedWorkDay by vm.selectedWorkDay.collectAsState()
    val availableWorkDays by vm.availableWorkDays.collectAsState()

    var showAddDialog by remember { mutableStateOf(false) }
    var showSummaryDialog by remember { mutableStateOf(false) }
    var showEmptyArchiveConfirm by remember { mutableStateOf(false) }
    var showWorkDayDialog by remember { mutableStateOf(false) }
    var confirmDeleteCustomer by remember { mutableStateOf<CustomerEntity?>(null) }
    var confirmIgnoreCustomer by remember { mutableStateOf<CustomerEntity?>(null) }
    var regionDialogCustomer by remember { mutableStateOf<CustomerEntity?>(null) }
    var noteDialogCustomer by remember { mutableStateOf<CustomerEntity?>(null) }
    var waDialogCustomer by remember { mutableStateOf<CustomerEntity?>(null) }

    LaunchedEffect(Unit) {
        vm.undoEvents.collectLatest { event ->
            val result = snackbarHostState.showSnackbar(
                message = event.message,
                actionLabel = s.undo,
                duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) {
                scope.launch { event.undoAction() }
            }
        }
    }

    val activeTotal = stats.activeTotal

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 10.dp)
        ) {
            // Compact Top Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${s.appName} ($activeTotal)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .clickable { showWorkDayDialog = true }
                        .padding(end = 2.dp)
                ) {
                    Text(
                        text = if (selectedWorkDay == com.routepulse.driver.util.DateUtils.currentWorkDayKey()) {
                            if (s.isArabic) "اليوم" else "Today"
                        } else selectedWorkDay.takeLast(5),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                    )
                }
                TextButton(
                    onClick = { showAddDialog = true },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(2.dp))
                    Text(s.addNumbers, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                IconButton(onClick = { showSummaryDialog = true }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.Assessment, contentDescription = s.summary, modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = onOpenSettings, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.Settings, contentDescription = s.settings, modifier = Modifier.size(20.dp))
                }
            }

            // Active Sequential Dial Banner
            if (seq.isActive) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = AppColors.CallBlue,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = s.sequentialActive(seq.currentIndex, seq.total, seq.currentPhone),
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = { vm.skipSequential() },
                            colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                        ) {
                            Icon(Icons.Default.SkipNext, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(s.skip, fontSize = 12.sp)
                        }
                        TextButton(
                            onClick = { vm.stopSequential() },
                            colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFFFECACA)),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                        ) {
                            Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(s.stop, fontSize = 12.sp)
                        }
                    }
                }
            }

            // Compact Search Bar
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { vm.updateSearchQuery(it) },
                placeholder = { Text(s.searchHint, fontSize = 13.sp) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { vm.updateSearchQuery("") }) {
                            Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            )

            Spacer(Modifier.height(6.dp))

            // Single Compact Main Tab Strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val tabs = listOf(
                    Triple(MainTab.ALL, s.tabAll, stats.activeTotal),
                    Triple(MainTab.REGIONS, s.tabRegions, allCustomers.count { it.region.isNotEmpty() && it.status != CustomerStatus.DELIVERED && it.status != CustomerStatus.DELETED }),
                    Triple(MainTab.NO_ANSWER, s.tabNoAnswer, stats.noAnswer),
                    Triple(MainTab.ANSWERED, s.tabAnswered, stats.answered),
                    Triple(MainTab.WAITING_LOCATION, s.tabWaitingLocation, stats.waitingLocation),
                    Triple(MainTab.MEETING, s.tabMeeting, stats.meeting),
                    Triple(MainTab.CANCELLED, s.tabCancelled, stats.cancelled),
                    Triple(MainTab.MAX_ATTEMPTS, s.tabMaxAttempts, stats.maxAttempts),
                    Triple(MainTab.REPEATED, if (s.isArabic) "عميل متكرر" else "Repeated", stats.repeated),
                    Triple(MainTab.ARCHIVE, s.tabArchive, stats.delivered + stats.deleted)
                )
                tabs.forEach { (tab, label, count) ->
                    CompactChip(
                        label = "$label ($count)",
                        selected = selectedTab == tab,
                        selectedColor = when (tab) { MainTab.ARCHIVE -> AppColors.DeliveredTeal; MainTab.REPEATED -> AppColors.UrgentAmber; else -> MaterialTheme.colorScheme.primary },
                        onClick = { vm.selectTab(tab) }
                    )
                }
            }

            // Secondary compact strip ONLY when Regions tab is active
            if (selectedTab == MainTab.REGIONS) {
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val activePool = allCustomers.filter {
                        it.status != CustomerStatus.DELIVERED &&
                            it.status != CustomerStatus.DELETED &&
                            !(settings.autoHideMaxAttempts && it.status == CustomerStatus.MAX_ATTEMPTS)
                    }
                    CompactChip(
                        label = "${s.tabAll} (${activePool.size})",
                        selected = selectedRegion.isEmpty(),
                        selectedColor = AppColors.RegionEmerald,
                        onClick = { vm.selectRegion("") }
                    )
                    settings.regions.forEach { region ->
                        val c = activePool.count { it.region == region }
                        CompactChip(
                            label = "$region ($c)",
                            selected = selectedRegion == region,
                            selectedColor = AppColors.RegionEmerald,
                            onClick = { vm.selectRegion(region) }
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    val regionItems = allCustomers.filter {
                        it.status != CustomerStatus.DELIVERED &&
                            it.status != CustomerStatus.DELETED &&
                            !(settings.autoHideMaxAttempts && it.status == CustomerStatus.MAX_ATTEMPTS) &&
                            (selectedRegion.isEmpty() || it.region == selectedRegion)
                    }
                    CompactSmallChip(
                        label = "${s.tabAll} (${regionItems.size})",
                        selected = regionAttempt == -1,
                        onClick = { vm.selectRegionAttempt(-1) }
                    )
                    CompactSmallChip(
                        label = "${s.notCalledYet} (${regionItems.count { it.attempts == 0 }})",
                        selected = regionAttempt == 0,
                        onClick = { vm.selectRegionAttempt(0) }
                    )
                    for (attempt in 1..settings.maxAttempts) {
                        val c = regionItems.count { it.attempts == attempt }
                        CompactSmallChip(
                            label = "${s.attempt} $attempt ($c)",
                            selected = regionAttempt == attempt,
                            onClick = { vm.selectRegionAttempt(attempt) }
                        )
                    }
                }
            }

            // Secondary compact strip ONLY when No Answer tab is active
            if (selectedTab == MainTab.NO_ANSWER) {
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    val noAnsPool = allCustomers.filter { it.status == CustomerStatus.NO_ANSWER }
                    CompactSmallChip(
                        label = "${s.tabAll} (${noAnsPool.size})",
                        selected = noAnswerAttempt == -1,
                        onClick = { vm.selectNoAnswerAttempt(-1) }
                    )
                    for (attempt in 1..settings.maxAttempts) {
                        val c = allCustomers.count {
                            it.attempts == attempt && (
                                it.status == CustomerStatus.NO_ANSWER ||
                                    (it.status == CustomerStatus.MAX_ATTEMPTS && !settings.autoHideMaxAttempts)
                                )
                        }
                        CompactSmallChip(
                            label = "${s.attempt} $attempt ($c)",
                            selected = noAnswerAttempt == attempt,
                            onClick = { vm.selectNoAnswerAttempt(attempt) }
                        )
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            // Action Bar: Sequential Call + Urgent + Audit + Count (scrollable on narrow screens)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (selectedTab == MainTab.ARCHIVE) {
                    OutlinedButton(
                        onClick = { showEmptyArchiveConfirm = true },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = AppColors.DangerRed),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.height(36.dp)
                    ) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(s.clearArchive, fontSize = 12.sp)
                    }
                } else {
                    Button(
                        onClick = {
                            if (seq.isActive) {
                                vm.stopSequential()
                            } else {
                                val label = if (selectedTab == MainTab.REGIONS && selectedRegion.isNotEmpty()) {
                                    selectedRegion
                                } else s.tabAll
                                vm.startSequentialCalling(label)
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (seq.isActive) AppColors.DangerRed else AppColors.CallBlue
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.height(36.dp)
                    ) {
                        Icon(
                            if (seq.isActive) Icons.Default.Stop else Icons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            if (seq.isActive) s.stop else s.sequentialCall,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                FilterChip(
                    selected = urgentOnly,
                    onClick = { vm.toggleUrgentFilter() },
                    label = { Text(s.urgent, fontSize = 12.sp, fontWeight = FontWeight.Bold) },
                    leadingIcon = {
                        Icon(
                            Icons.Default.Star,
                            contentDescription = null,
                            tint = if (urgentOnly) Color.Black else AppColors.UrgentAmber,
                            modifier = Modifier.size(15.dp)
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = AppColors.UrgentAmber,
                        selectedLabelColor = Color.Black
                    ),
                    modifier = Modifier.height(36.dp)
                )

                FilterChip(
                    selected = settings.isAuditMode,
                    onClick = { vm.toggleAuditMode() },
                    label = {
                        Text(
                            if (settings.isAuditMode) (if (s.isArabic) "⏹ إيقاف الجرد" else "⏹ Stop Audit")
                            else (if (s.isArabic) "بدء الجرد" else "Start Audit"),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = AppColors.RegionEmerald,
                        selectedLabelColor = Color.White
                    ),
                    modifier = Modifier.height(36.dp)
                )

                Spacer(Modifier.width(4.dp))

                Text(
                    text = "${s.countLabel}: ${customers.size}",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Customer Cards List (Fast keyed LazyColumn)
            if (customers.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = s.noItems,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    items(customers, key = { it.id }) { item ->
                        CustomerCard(
                            item = item,
                            s = s,
                            maxAttempts = settings.maxAttempts,
                            isArchiveTab = selectedTab == MainTab.ARCHIVE,
                            onCall = { PhoneUtils.placeCall(context, item.phone) },
                            onWhatsApp = { waDialogCustomer = item },
                            onToggleUrgent = { vm.toggleUrgent(item) },
                            onPickRegion = { regionDialogCustomer = item },
                            onEditNote = { noteDialogCustomer = item },
                            onClearNote = { vm.clearNote(item, s.noteClearedSnack) },
                            onMeeting = { vm.setStatus(item, CustomerStatus.MEETING) },
                            onLocation = { vm.setStatus(item, CustomerStatus.WAITING_LOCATION) },
                            onCancel = { vm.setStatus(item, CustomerStatus.CANCELLED_VERBAL, s.cancelledSnack) },
                            onDelivered = { vm.setStatus(item, CustomerStatus.DELIVERED, s.deliveredSnack) },
                            onDelete = { confirmDeleteCustomer = item },
                            onRestore = { vm.restoreFromArchive(item, s.restoredSnack) },
                            onDeleteForever = { vm.deleteForever(item) },
                            onIgnore = { confirmIgnoreCustomer = item }
                        )
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        AddNumbersDialog(
            s = s,
            regions = settings.regions,
            onDismiss = { showAddDialog = false },
            onAdd = { raw, region ->
                vm.addNumbersBulk(raw, region) { added ->
                    Toast.makeText(context, s.addedCountToast(added), Toast.LENGTH_SHORT).show()
                }
                showAddDialog = false
            }
        )
    }

    if (showSummaryDialog) {
        SummaryDialog(s = s, stats = stats, onDismiss = { showSummaryDialog = false })
    }

    if (showEmptyArchiveConfirm) {
        ConfirmEmptyArchiveDialog(
            isArabic = s.isArabic,
            onDismiss = { showEmptyArchiveConfirm = false },
            onConfirmed = { vm.emptyArchive() }
        )
    }

    if (showWorkDayDialog) {
        WorkDayPickerDialog(
            isArabic = s.isArabic,
            days = availableWorkDays,
            selectedDay = selectedWorkDay,
            workDayNotes = settings.workDayNotes,
            onSaveNote = { dayKey, note -> vm.saveWorkDayNote(dayKey, note) },
            onDismiss = { showWorkDayDialog = false },
            onSelect = { day -> vm.selectWorkDay(day) }
        )
    }

    confirmDeleteCustomer?.let { c ->
        ConfirmActionDialog(
            title = if (s.isArabic) "تأكيد الحذف" else "Confirm Delete",
            body = if (s.isArabic) "هل تريد نقل الرقم ${c.phone} إلى المحذوفات؟" else "Move ${c.phone} to Archive?",
            confirmText = s.delete,
            cancelText = s.cancel,
            onDismiss = { confirmDeleteCustomer = null },
            onConfirm = { vm.setStatus(c, CustomerStatus.DELETED, s.deletedSnack) }
        )
    }

    confirmIgnoreCustomer?.let { c ->
        ConfirmActionDialog(
            title = if (s.isArabic) "تأكيد التجاهل" else "Confirm Ignore",
            body = if (s.isArabic) "هل تريد تجاهل الرقم ${c.phone}؟ يمكنك إعادته لاحقاً من الإعدادات." else "Ignore ${c.phone}? You can restore it later in Settings.",
            confirmText = s.ignoreNumber,
            cancelText = s.cancel,
            onDismiss = { confirmIgnoreCustomer = null },
            onConfirm = { vm.ignoreNumber(c) }
        )
    }

    regionDialogCustomer?.let { c ->
        RegionPickerDialog(
            s = s,
            customer = c,
            regions = settings.regions,
            onDismiss = { regionDialogCustomer = null },
            onSelect = { region -> vm.assignRegion(c, region) }
        )
    }

    noteDialogCustomer?.let { c ->
        NoteEditorDialog(
            s = s,
            customer = c,
            onDismiss = { noteDialogCustomer = null },
            onSave = { note -> vm.saveNote(c, note) },
            onClear = { vm.clearNote(c, s.noteClearedSnack) }
        )
    }

    waDialogCustomer?.let { c ->
        WhatsAppScenarioDialog(
            s = s,
            phone = c.phone,
            scenarios = settings.whatsappScenarios,
            onDismiss = { waDialogCustomer = null },
            onPick = { sc -> PhoneUtils.openWhatsApp(context, c.phone, sc.message, settings.whatsappTarget) }
        )
    }
}

@Composable
private fun CompactChip(
    label: String,
    selected: Boolean,
    selectedColor: Color,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (selected) selectedColor else MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.clickable { onClick() }
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun CompactSmallChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier.clickable { onClick() }
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun CustomerCard(
    item: CustomerEntity,
    s: AppStrings,
    maxAttempts: Int,
    isArchiveTab: Boolean,
    onCall: () -> Unit,
    onWhatsApp: () -> Unit,
    onToggleUrgent: () -> Unit,
    onPickRegion: () -> Unit,
    onEditNote: () -> Unit,
    onClearNote: () -> Unit,
    onMeeting: () -> Unit,
    onLocation: () -> Unit,
    onCancel: () -> Unit,
    onDelivered: () -> Unit,
    onDelete: () -> Unit,
    onRestore: () -> Unit,
    onDeleteForever: () -> Unit,
    onIgnore: () -> Unit
) {
    val borderColor = when {
        item.isUrgent -> AppColors.UrgentAmber
        item.status == CustomerStatus.DELIVERED -> AppColors.DeliveredTeal
        item.status == CustomerStatus.ANSWERED -> AppColors.RegionEmerald.copy(alpha = 0.6f)
        item.status == CustomerStatus.CANCELLED_VERBAL -> AppColors.DangerRed.copy(alpha = 0.5f)
        else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
    }

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(if (item.isUrgent) 1.5.dp else 1.dp, borderColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // Top Row: Phone + Attempts/Answered Badges + Delete/Ignore icon
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = item.phone,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )

                if (item.answeredCount > 0) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = AppColors.RegionEmerald.copy(alpha = 0.2f),
                        modifier = Modifier.padding(end = 4.dp)
                    ) {
                        Text(
                            text = "${s.answeredBadge} (${item.answeredCount})",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppColors.RegionEmerald,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Text(
                        text = "${s.attempt} ${item.attempts}/$maxAttempts",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }

                if (!isArchiveTab) {
                    IconButton(onClick = onIgnore, modifier = Modifier.size(30.dp)) {
                        Icon(
                            Icons.Default.Block,
                            contentDescription = s.ignoreNumber,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = s.delete,
                            tint = AppColors.DangerRed.copy(alpha = 0.8f),
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
            }

            // Metadata row: Region + Last Call time
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (item.auditCallCount >= 2) {
                    Surface(
                        shape = RoundedCornerShape(5.dp),
                        color = AppColors.UrgentAmber.copy(alpha = 0.25f)
                    ) {
                        Text(
                            text = if (s.isArabic) "مكرر ${item.auditCallCount}×" else "Repeat ${item.auditCallCount}×",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppColors.UrgentAmber,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
                if (item.lastCallDirection == "INCOMING") {
                    Surface(
                        shape = RoundedCornerShape(5.dp),
                        color = AppColors.MeetingIndigo.copy(alpha = 0.2f)
                    ) {
                        Text(
                            text = if (s.isArabic) "وارد" else "Incoming",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppColors.MeetingIndigo,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
                val regionLabel = item.region.ifBlank { s.noRegion }
                Text(
                    text = "${s.region}: $regionLabel",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (item.region.isNotEmpty()) AppColors.RegionEmerald else MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (item.lastCallAt > 0L) {
                    Text(
                        text = "• ${s.lastCall}: ${PhoneUtils.formatTime(item.lastCallAt, s.isArabic)}",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Note box with one-tap Clear Note button
            if (item.note.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = item.note,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .weight(1f)
                                .clickable { onEditNote() }
                        )
                        IconButton(onClick = onClearNote, modifier = Modifier.size(24.dp)) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = s.clearNote,
                                tint = AppColors.DangerRed,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }
            }

            if (isArchiveTab) {
                // Restore / Delete Forever controls for delivered or deleted customers
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onRestore,
                        colors = ButtonDefaults.buttonColors(containerColor = AppColors.CallBlue),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp)
                    ) {
                        Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(s.restore, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = onDeleteForever,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = AppColors.DangerRed),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp)
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(s.deleteForever, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            } else {
                // Quick action pills row 1
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    CardPill(
                        label = s.urgent,
                        bg = if (item.isUrgent) AppColors.UrgentAmber else MaterialTheme.colorScheme.surfaceVariant,
                        fg = if (item.isUrgent) Color.Black else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                        onClick = onToggleUrgent
                    )
                    CardPill(
                        label = s.region,
                        bg = MaterialTheme.colorScheme.surfaceVariant,
                        fg = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                        onClick = onPickRegion
                    )
                    CardPill(
                        label = s.meeting,
                        bg = if (item.status == CustomerStatus.MEETING) AppColors.MeetingIndigo else MaterialTheme.colorScheme.surfaceVariant,
                        fg = if (item.status == CustomerStatus.MEETING) Color.White else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                        onClick = onMeeting
                    )
                    CardPill(
                        label = s.note,
                        bg = MaterialTheme.colorScheme.surfaceVariant,
                        fg = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                        onClick = onEditNote
                    )
                }

                // Quick action pills row 2
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    CardPill(
                        label = s.cancelled,
                        bg = if (item.status == CustomerStatus.CANCELLED_VERBAL) AppColors.DangerRed else MaterialTheme.colorScheme.surfaceVariant,
                        fg = if (item.status == CustomerStatus.CANCELLED_VERBAL) Color.White else AppColors.DangerRed,
                        modifier = Modifier.weight(1f),
                        onClick = onCancel
                    )
                    CardPill(
                        label = s.willSendLocation,
                        bg = if (item.status == CustomerStatus.WAITING_LOCATION) AppColors.CallBlue else MaterialTheme.colorScheme.surfaceVariant,
                        fg = if (item.status == CustomerStatus.WAITING_LOCATION) Color.White else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                        onClick = onLocation
                    )
                    CardPill(
                        label = s.delivered,
                        bg = AppColors.DeliveredTeal.copy(alpha = 0.2f),
                        fg = AppColors.DeliveredTeal,
                        modifier = Modifier.weight(1.2f),
                        onClick = onDelivered
                    )
                }

                // Primary Thumb Buttons: Call & WhatsApp
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onCall,
                        colors = ButtonDefaults.buttonColors(containerColor = AppColors.CallBlue),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                    ) {
                        Icon(Icons.Default.Call, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(s.call, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                    Button(
                        onClick = onWhatsApp,
                        colors = ButtonDefaults.buttonColors(containerColor = AppColors.WhatsAppGreen),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                    ) {
                        Icon(Icons.Default.Chat, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(s.whatsapp, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun CardPill(
    label: String,
    bg: Color,
    fg: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = bg,
        modifier = modifier
            .height(30.dp)
            .clickable { onClick() }
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 4.dp)) {
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
