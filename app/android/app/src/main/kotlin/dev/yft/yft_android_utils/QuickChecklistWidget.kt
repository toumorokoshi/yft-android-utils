package dev.yft.yft_android_utils

import android.app.Activity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.RemoteViews

/** Storage and rendering for the 1x1 quick checklist item widget. */
object QuickChecklistWidgets {
    private const val PREFERENCES = "quick_checklist_widgets"
    const val MAX_LISTED_FILES = 20_000

    data class Target(
        val widgetId: Int,
        val uri: Uri,
        val name: String,
        val treeUri: Uri?,
        val path: String?,
    )

    private fun preferences(context: Context) =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    fun save(
        context: Context,
        widgetId: Int,
        uri: Uri,
        name: String,
        treeUri: Uri? = null,
        path: String? = null,
    ) {
        val editor =
            preferences(context)
                .edit()
                .putString("uri_$widgetId", uri.toString())
                .putString("name_$widgetId", name)
        if (treeUri != null && path != null) {
            editor.putString("tree_uri_$widgetId", treeUri.toString())
            editor.putString("path_$widgetId", path)
        } else {
            editor.remove("tree_uri_$widgetId").remove("path_$widgetId")
        }
        editor.apply()
    }

    fun find(context: Context, widgetId: Int): Target? {
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return null
        val prefs = preferences(context)
        val uriString = prefs.getString("uri_$widgetId", null) ?: return null
        val name =
            prefs.getString("name_$widgetId", null)
                ?: context.getString(R.string.markdown_widget_unset)
        val treeUriString = prefs.getString("tree_uri_$widgetId", null)
        val path = prefs.getString("path_$widgetId", null)
        return Target(
            widgetId = widgetId,
            uri = Uri.parse(uriString),
            name = name,
            treeUri = treeUriString?.let { Uri.parse(it) },
            path = path,
        )
    }

    /**
     * Resolves a readable/writable URI for [target], falling back to its Quick Open root folder
     * if another app replaced the file and changed its document URI.
     */
    fun resolveTarget(context: Context, target: Target): Target? {
        val resolved =
            Documents.resolveValidUri(context, target.uri, target.treeUri, target.path)
                ?: return null
        if (resolved == target.uri) return target
        val name = Documents.displayName(context, resolved)
        save(
            context = context,
            widgetId = target.widgetId,
            uri = resolved,
            name = name,
            treeUri = target.treeUri,
            path = target.path,
        )
        return target.copy(uri = resolved, name = name)
    }

    fun remove(context: Context, widgetIds: IntArray) {
        val editor = preferences(context).edit()
        widgetIds.forEach {
            editor
                .remove("uri_$it")
                .remove("name_$it")
                .remove("tree_uri_$it")
                .remove("path_$it")
        }
        editor.apply()
    }

    /** Draws the 1x1 widget and wires its tap to [LiveFileWidgetQuickAddActivity]. */
    fun update(context: Context, manager: AppWidgetManager, widgetId: Int) {
        val target = find(context, widgetId)
        val name = target?.name ?: context.getString(R.string.markdown_widget_unset)
        val tapIntent =
            if (target != null) {
                Intent(context, LiveFileWidgetQuickAddActivity::class.java)
                    .putExtra(LiveFileWidgets.EXTRA_WIDGET_ID, widgetId)
                    .putExtra(
                        LiveFileWidgetQuickAddActivity.EXTRA_WIDGET_KIND,
                        LiveFileWidgetQuickAddActivity.KIND_QUICK,
                    )
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            } else {
                Intent(context, QuickChecklistWidgetConfigureActivity::class.java)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        val tap =
            PendingIntent.getActivity(
                context,
                widgetId,
                tapIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val views =
            RemoteViews(context.packageName, R.layout.quick_checklist_widget).apply {
                setTextViewText(R.id.quick_checklist_widget_name, name)
                setOnClickPendingIntent(R.id.quick_checklist_widget_root, tap)
            }
        manager.updateAppWidget(widgetId, views)
    }
}

/** A 1x1 home screen widget that opens the quick-add dialog for a bound markdown file. */
class QuickChecklistWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, widgetIds: IntArray) {
        widgetIds.forEach { QuickChecklistWidgets.update(context, manager, it) }
    }

    override fun onDeleted(context: Context, widgetIds: IntArray) {
        QuickChecklistWidgets.remove(context, widgetIds)
    }
}

/**
 * Launched by the home screen when a quick checklist widget is placed (or reconfigured): shows the
 * system file picker and binds the chosen file to the widget. Cancelling removes the widget.
 */
class QuickChecklistWidgetConfigureActivity : Activity() {
    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)
        widgetId =
            intent?.getIntExtra(
                AppWidgetManager.EXTRA_APPWIDGET_ID,
                AppWidgetManager.INVALID_APPWIDGET_ID,
            ) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        if (savedInstanceState == null) {
            startActivityForResult(Documents.openIntent(), REQUEST_PICK)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode == REQUEST_PICK && resultCode == RESULT_OK && uri != null) {
            val appContext = applicationContext
            val targetWidgetId = widgetId
            LiveFileWidgets.ioExecutor.execute {
                var configured = false
                try {
                    Documents.persist(appContext, uri)
                    val name = Documents.displayName(appContext, uri)
                    val location =
                        Documents.resolveTreePath(
                            appContext,
                            uri,
                            QuickChecklistWidgets.MAX_LISTED_FILES,
                        )
                    QuickChecklistWidgets.save(
                        appContext,
                        targetWidgetId,
                        uri,
                        name,
                        location?.first,
                        location?.second,
                    )
                    QuickChecklistWidgets.update(
                        appContext,
                        AppWidgetManager.getInstance(appContext),
                        targetWidgetId,
                    )
                    configured = true
                } catch (error: SecurityException) {
                    Log.w(TAG, "no write access to $uri", error)
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (configured) finishConfigured() else finish()
                }
            }
            return
        }
        finish()
    }

    private fun finishConfigured() {
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        finish()
    }

    private companion object {
        const val TAG = "QuickChecklistWidget"
        const val REQUEST_PICK = 1
    }
}
