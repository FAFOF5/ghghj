package com.routepulse.driver.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.routepulse.driver.data.model.CustomerEntity
import com.routepulse.driver.data.model.WhatsAppScenario
import com.routepulse.driver.ui.strings.AppStrings
import com.routepulse.driver.ui.theme.AppColors
import com.routepulse.driver.ui.viewmodel.SummaryStats

@Composable
fun AddNumbersDialog(
    s: AppStrings,
    regions: List<String>,
    onDismiss: () -> Unit,
    onAdd: (text: String, region: String) -> Unit
) {
    var text by remember { mutableStateOf("") }
    var selectedRegion by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.addNumbersTitle, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = { Text(s.addNumbersHint) },
                    minLines = 4,
                    maxLines = 7,
                    modifier = Modifier.fillMaxWidth()
                )
                if (regions.isNotEmpty()) {
                    Text(
                        text = s.chooseRegion,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    LazyColumn(modifier = Modifier.height(110.dp)) {
                        item {
                            RegionOptionRow(
                                label = s.noRegion,
                                selected = selectedRegion.isEmpty(),
                                onClick = { selectedRegion = "" }
                            )
                        }
                        items(regions) { r ->
                            RegionOptionRow(
                                label = r,
                                selected = selectedRegion == r,
                                onClick = { selectedRegion = r }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (text.isNotBlank()) onAdd(text, selectedRegion)
                }
            ) { Text(s.save) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(s.cancel) }
        }
    )
}

@Composable
private fun RegionOptionRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clickable { onClick() },
        shape = RoundedCornerShape(10.dp),
        color = if (selected) AppColors.RegionEmerald.copy(alpha = 0.2f)
        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Default.LocationOn,
                contentDescription = null,
                tint = if (selected) AppColors.RegionEmerald else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(8.dp))
            Text(
                label,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
fun RegionPickerDialog(
    s: AppStrings,
    customer: CustomerEntity,
    regions: List<String>,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${s.chooseRegion} • ${customer.phone}", fontWeight = FontWeight.Bold) },
        text = {
            LazyColumn(modifier = Modifier.fillMaxWidth()) {
                item {
                    RegionOptionRow(
                        label = s.noRegion,
                        selected = customer.region.isEmpty(),
                        onClick = {
                            onSelect("")
                            onDismiss()
                        }
                    )
                }
                items(regions) { region ->
                    RegionOptionRow(
                        label = region,
                        selected = customer.region == region,
                        onClick = {
                            onSelect(region)
                            onDismiss()
                        }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(s.close) }
        }
    )
}

@Composable
fun NoteEditorDialog(
    s: AppStrings,
    customer: CustomerEntity,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    onClear: () -> Unit
) {
    var noteText by remember(customer.id) { mutableStateOf(customer.note) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${s.editNoteTitle} • ${customer.phone}", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it },
                    placeholder = { Text(s.addNote) },
                    minLines = 3,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth()
                )
                if (noteText.isNotEmpty() || customer.note.isNotEmpty()) {
                    OutlinedButton(
                        onClick = {
                            noteText = ""
                            onClear()
                            onDismiss()
                        },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = AppColors.DangerRed),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(s.clearNote)
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                onSave(noteText)
                onDismiss()
            }) { Text(s.save) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(s.cancel) }
        }
    )
}

@Composable
fun WhatsAppScenarioDialog(
    s: AppStrings,
    phone: String,
    scenarios: List<WhatsAppScenario>,
    onDismiss: () -> Unit,
    onPick: (WhatsAppScenario) -> Unit
) {
    val activeScenarios = scenarios.filter { it.message.isNotBlank() || it.title.isNotBlank() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${s.whatsappScenarios} • $phone", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                activeScenarios.forEach { sc ->
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onPick(sc)
                                onDismiss()
                            },
                        shape = RoundedCornerShape(12.dp),
                        color = AppColors.WhatsAppGreen.copy(alpha = 0.14f)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                "${sc.id}. ${sc.title}",
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (sc.message.isNotBlank()) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    sc.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(s.close) }
        }
    )
}

@Composable
fun SummaryDialog(
    s: AppStrings,
    stats: SummaryStats,
    onDismiss: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val summaryText = buildString {
        appendLine(s.summaryTitle)
        appendLine("${s.activeCount}: ${stats.activeTotal}")
        appendLine("${s.tabNoAnswer}: ${stats.noAnswer}")
        appendLine("${s.tabAnswered}: ${stats.answered}")
        appendLine("${s.tabWaitingLocation}: ${stats.waitingLocation}")
        appendLine("${s.tabMeeting}: ${stats.meeting}")
        appendLine("${s.tabCancelled}: ${stats.cancelled}")
        appendLine("${s.tabMaxAttempts}: ${stats.maxAttempts}")
        appendLine("${s.deliveredCount}: ${stats.delivered}")
        appendLine("${s.deletedCount}: ${stats.deleted}")
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.summaryTitle, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                StatRow(s.activeCount, stats.activeTotal, MaterialTheme.colorScheme.primary)
                StatRow(s.tabNoAnswer, stats.noAnswer, AppColors.UrgentAmber)
                StatRow(s.tabAnswered, stats.answered, AppColors.RegionEmerald)
                StatRow(s.tabWaitingLocation, stats.waitingLocation, AppColors.CallBlue)
                StatRow(s.tabMeeting, stats.meeting, AppColors.MeetingIndigo)
                StatRow(s.tabCancelled, stats.cancelled, AppColors.DangerRed)
                StatRow(s.tabMaxAttempts, stats.maxAttempts, MaterialTheme.colorScheme.onSurfaceVariant)
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                StatRow(s.deliveredCount, stats.delivered, AppColors.DeliveredTeal)
                StatRow(s.deletedCount, stats.deleted, Color.Gray)
            }
        },
        confirmButton = {
            Button(onClick = {
                clipboard.setText(AnnotatedString(summaryText))
                onDismiss()
            }) {
                Icon(Icons.Default.ContentCopy, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(s.copySummary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(s.close) }
        }
    )
}

@Composable
private fun StatRow(label: String, value: Int, color: Color) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = MaterialTheme.colorScheme.onSurface)
        Text(
            value.toString(),
            fontWeight = FontWeight.Bold,
            color = color
        )
    }
}


@Composable
fun ConfirmEmptyArchiveDialog(
    isArabic: Boolean,
    onDismiss: () -> Unit,
    onConfirmed: () -> Unit
) {
    var typed by remember { mutableStateOf("") }
    val isMatch = typed.trim().equals("YES", ignoreCase = true)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (isArabic) "تأكيد تفريغ المحذوفات" else "Confirm Empty Archive",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (isArabic) "لتفريغ المحذوفات والمسلمة لهذا اليوم نهائياً، اكتب كلمة YES بالأسفل:"
                    else "To permanently empty today's archive, type YES below:"
                )
                OutlinedTextField(
                    value = typed,
                    onValueChange = { typed = it },
                    placeholder = { Text("YES") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                enabled = isMatch,
                colors = ButtonDefaults.buttonColors(containerColor = AppColors.DangerRed),
                onClick = {
                    onConfirmed()
                    onDismiss()
                }
            ) {
                Text(if (isArabic) "تفريغ نهائي" else "Empty Now")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(if (isArabic) "إلغاء" else "Cancel")
            }
        }
    )
}

@Composable
fun WorkDayPickerDialog(
    isArabic: Boolean,
    days: List<String>,
    selectedDay: String,
    workDayNotes: Map<String, String> = emptyMap(),
    onSaveNote: (String, String) -> Unit = { _, _ -> },
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit
) {
    var search by remember { mutableStateOf("") }
    var editingDay by remember { mutableStateOf<String?>(null) }
    var noteDraft by remember { mutableStateOf("") }

    val filteredDays = days.filter { day ->
        val q = search.trim().lowercase()
        val label = com.routepulse.driver.util.DateUtils.formatWorkDayLabel(day, isArabic).lowercase()
        val note = (workDayNotes[day] ?: "").lowercase()
        q.isEmpty() || day.contains(q) || label.contains(q) || note.contains(q)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (isArabic) "اختر يوم العمل" else "Select Work Day",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = {
                        Text(if (isArabic) "بحث بالتاريخ أو ملاحظة اليوم..." else "Search date or day note...")
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyColumn(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(filteredDays) { day ->
                        val label = com.routepulse.driver.util.DateUtils.formatWorkDayLabel(day, isArabic)
                        val note = workDayNotes[day].orEmpty()
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSelect(day)
                                    onDismiss()
                                },
                            shape = RoundedCornerShape(10.dp),
                            color = if (day == selectedDay) AppColors.RegionEmerald.copy(alpha = 0.2f)
                            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = label,
                                        fontWeight = if (day == selectedDay) FontWeight.Bold else FontWeight.Medium,
                                        color = if (day == selectedDay) AppColors.RegionEmerald
                                        else MaterialTheme.colorScheme.onSurface
                                    )
                                    TextButton(
                                        onClick = {
                                            editingDay = day
                                            noteDraft = note
                                        },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                    ) {
                                        Text(
                                            if (note.isNotEmpty()) (if (isArabic) "تعديل ملاحظة" else "Edit note")
                                            else (if (isArabic) "+ ملاحظة" else "+ Note"),
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                                if (note.isNotEmpty()) {
                                    Text(
                                        text = note,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(if (isArabic) "إغلاق" else "Close")
            }
        }
    )

    editingDay?.let { dayKey ->
        AlertDialog(
            onDismissRequest = { editingDay = null },
            title = {
                Text(
                    if (isArabic) "ملاحظة يوم $dayKey" else "Note for $dayKey",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                OutlinedTextField(
                    value = noteDraft,
                    onValueChange = { noteDraft = it },
                    placeholder = {
                        Text(if (isArabic) "مثال: يوم ضغط - 140 شحنة..." else "Example: busy day...")
                    },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    onSaveNote(dayKey, noteDraft)
                    editingDay = null
                }) { Text(if (isArabic) "حفظ" else "Save") }
            },
            dismissButton = {
                TextButton(onClick = { editingDay = null }) {
                    Text(if (isArabic) "إلغاء" else "Cancel")
                }
            }
        )
    }
}

@Composable
fun ConfirmActionDialog(
    title: String,
    body: String,
    confirmText: String,
    cancelText: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = { Text(body) },
        confirmButton = {
            Button(
                colors = ButtonDefaults.buttonColors(containerColor = AppColors.DangerRed),
                onClick = {
                    onConfirm()
                    onDismiss()
                }
            ) { Text(confirmText) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(cancelText) }
        }
    )
}
