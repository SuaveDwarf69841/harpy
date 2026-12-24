package app.harpy

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.harpy.data.HarpyData
import app.harpy.data.HarpyDb
import app.harpy.feature.widget.NextUpWidget
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class HarpyViewModel(app: Application) : AndroidViewModel(app) {
    private val db = (app as HarpyApp).db

    /** Null only until the first load finishes. */
    val data: StateFlow<HarpyData?> = db.observe().stateIn(viewModelScope, SharingStarted.Eagerly, null)

    init {
        viewModelScope.launch {
            data.filterNotNull().distinctUntilChanged { a, b -> a.bookings == b.bookings && a.clients == b.clients }.collect { NextUpWidget.refresh(app, it) }
        }
    }

    /** Runs a write that outlives the screen, then calls [then] on the main thread with its result. */
    fun <T> write(then: (T) -> Unit = {}, block: suspend HarpyDb.() -> T) {
        viewModelScope.launch { then(db.block()) }
    }
}
