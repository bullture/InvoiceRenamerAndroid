package com.personal.invoicekeeper

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

enum class Tab(val label: String, val icon: ImageVector) {
    SCAN(Texts.tabScan, AppIcons.Qr),
    RECEIPTS(Texts.tabReceipts, AppIcons.Receipt),
    INVOICES(Texts.tabInvoices, AppIcons.Folder),
}

/**
 * Single activity. Scan is the start screen; Receipts and Invoices (the PDF renamer) are tabs.
 * Notifications open the Receipts tab via [EXTRA_TAB].
 */
class MainActivity : ComponentActivity() {

    companion object {
        const val EXTRA_TAB = "tab"
    }

    private val tab = mutableStateOf(Tab.SCAN)

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        PDFBoxResourceLoader.init(applicationContext)
        tab.value = savedInstanceState?.getString(EXTRA_TAB)?.let { runCatching { Tab.valueOf(it) }.getOrNull() }
            ?: tabFrom(intent) ?: Tab.SCAN

        Notifier.ensureChannel(this)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        // re-queue lookups that were pending when the app was last closed
        lifecycleScope.launch(Dispatchers.IO) { Receipts.resumePending(applicationContext) }

        setContent {
            AppTheme {
                AppRoot(current = tab.value, onSelect = { tab.value = it })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        tabFrom(intent)?.let { tab.value = it }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(EXTRA_TAB, tab.value.name)
    }

    private fun tabFrom(i: Intent?): Tab? = i?.getStringExtra(EXTRA_TAB)?.let { runCatching { Tab.valueOf(it) }.getOrNull() }
}

@Composable
fun AppRoot(current: Tab, onSelect: (Tab) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val dao = remember { AppDb.get(ctx).dao() }
    val receipts by dao.observeAll().collectAsState(initial = emptyList())
    val rules by dao.observeRules().collectAsState(initial = emptyList())
    val ruleMap = remember(rules) { rules.associateBy { it.ico } }

    // Insets: the bottom bar handles the navigation bar, each screen's top bar the status bar.
    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            NavigationBar {
                for (t in Tab.values()) {
                    NavigationBarItem(
                        selected = current == t,
                        onClick = { onSelect(t) },
                        icon = { Icon(t.icon, contentDescription = null) },
                        label = { Text(t.label) },
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (current) {
                Tab.SCAN -> ScanScreen(receipts, ruleMap, onOpenReceipts = { onSelect(Tab.RECEIPTS) })
                Tab.RECEIPTS -> ReceiptsScreen(receipts, ruleMap)
                Tab.INVOICES -> InvoicesScreen()
            }
        }
    }
}
