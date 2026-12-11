package com.example.notewidget.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.notewidget.data.NoteDate
import com.example.notewidget.data.NoteFileManager
import com.example.notewidget.widget.WidgetUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val fileManager = NoteFileManager(app)
    private val fmt = NoteDate.formatter

    private var saveJob: Job? = null
    private var loadJob: Job? = null
    private var pending: Pair<String, String>? = null // (dátum, tartalom)

    var selectedDate by mutableStateOf(LocalDate.now())
        private set

    var currentContent by mutableStateOf("")
        private set

    /** Növekszik, ha a szerkesztőbe új tartalom került (másik nap vagy külső változás). */
    var editorKey by mutableStateOf(0)
        private set

    private var loadedDate: LocalDate? = null

    /** Igaz, amíg az új nap jegyzete töltődik (ekkor a szerkesztő csak olvasható). */
    var isLoading by mutableStateOf(false)
        private set

    init {
        load()
    }

    private suspend fun read(date: LocalDate): String =
        withContext(Dispatchers.IO) { fileManager.readNoteForDate(date.format(fmt)) }

    /**
     * A kiválasztott nap betöltése. Előbb elmenti a függő változtatást,
     * és ha közben új betöltés indul, a régit eldobja.
     */
    private fun load(debounceMs: Long = 0, showLoading: Boolean = true) {
        loadJob?.cancel()
        if (showLoading) isLoading = true
        val date = selectedDate
        loadJob = viewModelScope.launch {
            // Gyors váltásnál csak az utolsó nap töltődik be
            if (debounceMs > 0) delay(debounceMs)
            saveJob?.cancelAndJoin()
            flush()
            val text = read(date)
            if (date != loadedDate || text != currentContent) {
                currentContent = text
                loadedDate = date
                editorKey++ // új szövegmező készül az új tartalommal
            }
            isLoading = false
        }
    }

    /** Újraolvasás (pl. mappaválasztás vagy onResume után). */
    fun reload() = load(showLoading = false) // csendes frissítés: nincs villogás, ha nem változott a fájl

    fun selectDate(date: LocalDate) {
        if (date == selectedDate) return
        selectedDate = date // a kijelölés azonnal látszik
        load(debounceMs = 80)
    }

    fun updateContent(text: String) {
        currentContent = text
        pending = selectedDate.format(fmt) to text
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(500) // debounce: csak gépelés szünetében mentünk
            flush()
        }
    }

    /** Azonnali mentés (pl. az app háttérbe kerülésekor). */
    fun flushNow() {
        viewModelScope.launch { flush() }
    }

    private suspend fun flush() {
        val (date, text) = pending ?: return
        pending = null
        withContext(Dispatchers.IO + NonCancellable) {
            fileManager.saveNoteForDate(date, text)
            if (date == LocalDate.now().format(fmt)) {
                try {
                    WidgetUpdater.push(getApplication(), text)
                } catch (e: Exception) {
                    e.printStackTrace() // a widget hibája ne vigye el az appot
                }
            }
        }
    }
}
