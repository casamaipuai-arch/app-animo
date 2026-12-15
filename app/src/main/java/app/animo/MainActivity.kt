package app.animo

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableIntStateOf
import androidx.lifecycle.lifecycleScope
import app.animo.collect.LocationTracking
import app.animo.collect.Reminders
import app.animo.collect.TrackerService
import app.animo.logic.Aggregator
import app.animo.ui.AnimoApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val tab = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tab.intValue = intent.getIntExtra(EXTRA_TAB, 0)
        setContent { AnimoApp(tab) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasExtra(EXTRA_TAB)) tab.intValue = intent.getIntExtra(EXTRA_TAB, 0)
    }

    override fun onResume() {
        super.onResume()
        TrackerService.start(this, fromUi = true)
        LocationTracking.start(this)
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching { Aggregator.computeRecent(this@MainActivity, days = 7) }
            runCatching { Reminders.ensure(this@MainActivity) }
        }
    }

    companion object {
        const val EXTRA_TAB = "tab"
    }
}
