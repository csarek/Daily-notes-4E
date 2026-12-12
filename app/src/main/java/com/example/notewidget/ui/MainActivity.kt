package com.example.notewidget.ui

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.sp
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.delay
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.notewidget.R
import com.example.notewidget.data.NoteFileManager
import com.example.notewidget.ui.components.CompactWeekCalendar
import com.example.notewidget.ui.components.DateJumpDialog
import com.example.notewidget.ui.components.NoteEditorScreen
import com.example.notewidget.widget.WidgetRefreshWorker

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WidgetRefreshWorker.schedule(applicationContext)
        setContent {
            MaterialTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    val context = LocalContext.current
                    val fileManager = remember { NoteFileManager(context) }
                    var hasRoot by remember { mutableStateOf(fileManager.hasValidRoot()) }

                    CrashReportDialog()

                    if (!hasRoot) {
                        FolderSelectorScreen(fileManager) {
                            hasRoot = true
                            viewModel.reload()
                        }
                    } else {
                        MainScreen(viewModel)
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Ha közben más app módosította a fájlt
        viewModel.reload()
    }

    override fun onStop() {
        super.onStop()
        viewModel.flushNow()
    }
}

@Composable
fun FolderSelectorScreen(fileManager: NoteFileManager, onFolderSelected: () -> Unit) {
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        uri?.let {
            fileManager.saveRootUri(it)
            onFolderSelected()
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            stringResource(R.string.folder_prompt),
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(modifier = Modifier.height(16.dp))
        Button(onClick = { launcher.launch(null) }) {
            Text(stringResource(R.string.folder_button))
        }
    }
}

@Composable
fun MainScreen(viewModel: MainViewModel) {
    val focusManager = LocalFocusManager.current

    // A szövegmező cseréje (másik nap, kívülről módosult fájl) előtt elengedjük a fókuszt,
    // és csak egy kis szünet után építjük újra a mezőt. Élő beviteli munkamenet alatt
    // a Compose szövegmezője összeomolhat.
    var showPicker by remember { mutableStateOf(false) }
    var shownKey by remember { mutableStateOf(viewModel.editorKey) }
    LaunchedEffect(viewModel.editorKey) {
        if (viewModel.editorKey != shownKey) {
            focusManager.clearFocus(force = true)
            delay(150)
            shownKey = viewModel.editorKey
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        CompactWeekCalendar(
            selectedDate = viewModel.selectedDate,
            onDateSelected = {
                focusManager.clearFocus() // váltás előtt elengedjük a szövegmezőt
                viewModel.selectDate(it)
            }
        )

        Spacer(modifier = Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.date_label, viewModel.selectedDate.toString()),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = {
                    focusManager.clearFocus()
                    viewModel.selectDate(LocalDate.now())
                },
                contentPadding = PaddingValues(horizontal = 12.dp)
            ) {
                Text(stringResource(R.string.today_button))
            }
            OutlinedButton(
                onClick = { showPicker = true },
                contentPadding = PaddingValues(horizontal = 14.dp)
            ) {
                Text(stringResource(R.string.calendar_button))
            }
        }

        if (showPicker) {
            DateJumpDialog(
                initialDate = viewModel.selectedDate,
                onDateChosen = { date ->
                    focusManager.clearFocus()
                    viewModel.selectDate(date)
                },
                onDismiss = { showPicker = false }
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Box(modifier = Modifier.weight(1f)) {
            key(shownKey) {
                NoteEditorScreen(
                    content = viewModel.currentContent,
                    onContentChanged = { viewModel.updateContent(it) },
                    readOnly = viewModel.isLoading || shownKey != viewModel.editorKey
                )
            }
        }
    }
}

/** Ha az előző futás összeomlott, megmutatja a hibaszöveget (másolható). */
@Composable
fun CrashReportDialog() {
    val context = LocalContext.current
    val file = remember { File(context.filesDir, "last_crash.txt") }
    var report by remember { mutableStateOf(loadReport(context, file)) }
    val clipboard = LocalClipboardManager.current

    report?.let { text ->
        AlertDialog(
            onDismissRequest = {
                file.delete()
                report = null
            },
            title = { Text(stringResource(R.string.crash_title)) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    SelectionContainer { Text(text, fontSize = 11.sp) }
                }
            },
            confirmButton = {
                TextButton(onClick = { clipboard.setText(AnnotatedString(text)) }) {
                    Text(stringResource(R.string.crash_copy))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    file.delete()
                    report = null
                }) {
                    Text(stringResource(R.string.crash_close))
                }
            }
        )
    }
}

/** Előbb a saját hibanaplót nézi, ha nincs, a rendszer által jelzett kilépési okot (Android 11+). */
private fun loadReport(context: Context, file: File): String? {
    if (file.exists()) return file.readText().take(3000)
    if (Build.VERSION.SDK_INT >= 30) return exitReport(context)
    return null
}

private fun exitReport(context: Context): String? {
    return try {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val prefs = context.getSharedPreferences("note_prefs", Context.MODE_PRIVATE)
        val lastShown = prefs.getLong("last_exit_shown", 0L)
        val bad = setOf(
            ApplicationExitInfo.REASON_ANR,
            ApplicationExitInfo.REASON_CRASH,
            ApplicationExitInfo.REASON_CRASH_NATIVE,
            ApplicationExitInfo.REASON_LOW_MEMORY,
            ApplicationExitInfo.REASON_SIGNALED,
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
            ApplicationExitInfo.REASON_INITIALIZATION_FAILURE,
            ApplicationExitInfo.REASON_DEPENDENCY_DIED
        )
        val info = am.getHistoricalProcessExitReasons(context.packageName, 0, 10)
            .firstOrNull { it.reason in bad && it.timestamp > lastShown }
            ?: return null
        prefs.edit().putLong("last_exit_shown", info.timestamp).apply()

        val name = when (info.reason) {
            ApplicationExitInfo.REASON_ANR -> "ANR (app not responding)"
            ApplicationExitInfo.REASON_CRASH -> "CRASH (java exception)"
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
            ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
            ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED (killed by system)"
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE"
            ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INITIALIZATION_FAILURE"
            else -> "OTHER (${info.reason})"
        }
        val sb = StringBuilder()
        sb.append("System exit info\n")
        sb.append("Reason: ").append(name).append('\n')
        sb.append("Description: ").append(info.description).append('\n')
        sb.append("Time: ").append(java.util.Date(info.timestamp)).append('\n')
        if (info.reason == ApplicationExitInfo.REASON_ANR) {
            try {
                info.traceInputStream?.use { sb.append('\n').append(it.bufferedReader().readText().take(2500)) }
            } catch (_: Exception) {
            }
        }
        sb.toString().take(3000)
    } catch (e: Exception) {
        null
    }
}
