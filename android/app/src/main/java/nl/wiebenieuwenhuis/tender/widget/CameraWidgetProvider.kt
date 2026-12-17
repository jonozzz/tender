package nl.wiebenieuwenhuis.tender.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** The camera widget. Android asks for an update every 30 minutes at most; the app also asks when it is left. */
class CameraWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        CameraWidgets.debug("provider onUpdate: ids=${appWidgetIds.toList()}")
        // At once from the last picture kept, so a widget is never empty while the network answers.
        appWidgetIds.forEach { CameraWidgets.render(context, it) }
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                coroutineScope { appWidgetIds.map { async { CameraWidgets.refresh(context, it) } }.awaitAll() }
            } finally {
                CameraWidgets.debug("provider onUpdate: finished")
                pending.finish()
            }
        }
    }

    override fun onAppWidgetOptionsChanged(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        CameraWidgets.debug("provider optionsChanged: id=$appWidgetId")
        CameraWidgets.render(context, appWidgetId)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        appWidgetIds.forEach { CameraWidgets.forget(context, it) }
    }

    companion object {
        /** Fetches a new picture for these widgets (all of them by default). */
        fun refresh(context: Context, ids: IntArray = CameraWidgets.ids(context)) {
            if (ids.isEmpty()) return
            CameraWidgets.debug("refresh requested for ${ids.toList()}")
            context.sendBroadcast(
                Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE).setClass(context, CameraWidgetProvider::class.java)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids),
            )
        }
    }
}
