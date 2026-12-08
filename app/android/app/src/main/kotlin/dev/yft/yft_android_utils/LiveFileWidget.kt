package dev.yft.yft_android_utils

import android.app.Activity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.SpannableString
import android.text.Spanned
import android.text.style.TypefaceSpan
import android.util.Log
import android.util.TypedValue
import android.view.View
import android.widget.Button
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import android.widget.SeekBar
import android.widget.TextView
import java.util.concurrent.Executors

/** Storage, rendering, and pinning for the resizable live file editor widget. */
object LiveFileWidgets {
    private const val PREFERENCES = "live_file_widgets"
    private const val PIN_WINDOW_MILLIS = 60_000L
    const val MAX_LISTED_FILES = 20_000

    const val ACTION_REFRESH = "dev.yft.yft_android_utils.action.LIVE_WIDGET_REFRESH"
    const val ACTION_TOGGLE_MODE = "dev.yft.yft_android_utils.action.LIVE_WIDGET_TOGGLE_MODE"
    const val ACTION_ROW_CLICK = "dev.yft.yft_android_utils.action.LIVE_WIDGET_ROW_CLICK"

    const val EXTRA_NAME = "dev.yft.yft_android_utils.extra.LIVE_NAME"
    const val EXTRA_WIDGET_ID = "dev.yft.yft_android_utils.extra.LIVE_WIDGET_ID"
    const val EXTRA_TREE_URI = "dev.yft.yft_android_utils.extra.LIVE_TREE_URI"
    const val EXTRA_PATH = "dev.yft.yft_android_utils.extra.LIVE_PATH"
    const val EXTRA_ROW_ACTION = "dev.yft.yft_android_utils.extra.LIVE_ROW_ACTION"
    const val EXTRA_LINE_INDEX = "dev.yft.yft_android_utils.extra.LIVE_LINE_INDEX"

    const val ROW_ACTION_EDIT = "edit"
    const val ROW_ACTION_TOGGLE_CHECKBOX = "toggle_checkbox"

    val ioExecutor = Executors.newSingleThreadExecutor()

    data class Target(
        val widgetId: Int,
        val uri: Uri,
        val name: String,
        val treeUri: Uri?,
        val path: String?,
        val fontSizeSp: Float,
        val viewMode: LiveFileViewMode,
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
        fontSizeSp: Float? = null,
        viewMode: LiveFileViewMode? = null,
    ) {
        val prefs = preferences(context)
        val existingFont = prefs.getFloat("font_$widgetId", LiveFileContent.DEFAULT_FONT_SIZE_SP)
        val existingMode = LiveFileViewMode.fromKey(prefs.getString("mode_$widgetId", null))
        val editor =
            prefs
                .edit()
                .putString("uri_$widgetId", uri.toString())
                .putString("name_$widgetId", name)
                .putFloat(
                    "font_$widgetId",
                    LiveFileContent.clampFontSize(fontSizeSp ?: existingFont),
                )
                .putString("mode_$widgetId", (viewMode ?: existingMode).key)
        if (treeUri != null && path != null) {
            editor.putString("tree_uri_$widgetId", treeUri.toString())
            editor.putString("path_$widgetId", path)
        } else {
            editor.remove("tree_uri_$widgetId").remove("path_$widgetId")
        }
        editor.apply()
    }

    fun updateFontSize(context: Context, widgetId: Int, fontSizeSp: Float) {
        preferences(context)
            .edit()
            .putFloat("font_$widgetId", LiveFileContent.clampFontSize(fontSizeSp))
            .apply()
    }

    fun toggleViewMode(context: Context, widgetId: Int): LiveFileViewMode {
        val target = find(context, widgetId) ?: return LiveFileViewMode.PREVIEW
        val next = target.viewMode.toggled()
        preferences(context).edit().putString("mode_$widgetId", next.key).apply()
        return next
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
        val fontSize = prefs.getFloat("font_$widgetId", LiveFileContent.DEFAULT_FONT_SIZE_SP)
        val viewMode = LiveFileViewMode.fromKey(prefs.getString("mode_$widgetId", null))
        return Target(
            widgetId = widgetId,
            uri = Uri.parse(uriString),
            name = name,
            treeUri = treeUriString?.let { Uri.parse(it) },
            path = path,
            fontSizeSp = LiveFileContent.clampFontSize(fontSize),
            viewMode = viewMode,
        )
    }

    fun allWidgetIds(context: Context): IntArray =
        AppWidgetManager.getInstance(context)
            .getAppWidgetIds(ComponentName(context, LiveFileWidgetProvider::class.java))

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
            fontSizeSp = target.fontSizeSp,
            viewMode = target.viewMode,
        )
        return target.copy(uri = resolved, name = name)
    }

    fun markPinned(context: Context, widgetId: Int) {
        preferences(context).edit().putLong("pinned_$widgetId", System.currentTimeMillis()).apply()
    }

    fun consumeRecentPin(context: Context, widgetId: Int): Boolean {
        val prefs = preferences(context)
        val pinnedAt = prefs.getLong("pinned_$widgetId", 0L)
        prefs.edit().remove("pinned_$widgetId").apply()
        return System.currentTimeMillis() - pinnedAt < PIN_WINDOW_MILLIS
    }

    fun requestPin(
        context: Context,
        uri: Uri,
        name: String,
        treeUri: Uri? = null,
        path: String? = null,
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        val manager = AppWidgetManager.getInstance(context)
        if (!manager.isRequestPinAppWidgetSupported) return false
        val callback =
            Intent(context, LiveFileWidgetPinnedReceiver::class.java)
                .setData(uri)
                .putExtra(EXTRA_NAME, name)
        if (treeUri != null && path != null) {
            callback.putExtra(EXTRA_TREE_URI, treeUri.toString()).putExtra(EXTRA_PATH, path)
        }
        var flags = PendingIntent.FLAG_UPDATE_CURRENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) flags = flags or PendingIntent.FLAG_MUTABLE
        val pinned = PendingIntent.getBroadcast(context, uri.hashCode() + 1, callback, flags)
        return manager.requestPinAppWidget(
            ComponentName(context, LiveFileWidgetProvider::class.java),
            null,
            pinned,
        )
    }

    fun remove(context: Context, widgetIds: IntArray) {
        val editor = preferences(context).edit()
        widgetIds.forEach {
            editor
                .remove("uri_$it")
                .remove("name_$it")
                .remove("pinned_$it")
                .remove("tree_uri_$it")
                .remove("path_$it")
                .remove("font_$it")
                .remove("mode_$it")
        }
        editor.apply()
    }

    fun update(context: Context, manager: AppWidgetManager, widgetId: Int) {
        val target = find(context, widgetId)
        val title = target?.name ?: context.getString(R.string.markdown_widget_unset)
        val mode = target?.viewMode ?: LiveFileViewMode.PREVIEW

        val serviceIntent =
            Intent(context, LiveFileWidgetService::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
            }

        val editIntent =
            Intent(context, LiveFileWidgetEditActivity::class.java).apply {
                putExtra(EXTRA_WIDGET_ID, widgetId)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        val editPendingIntent =
            PendingIntent.getActivity(
                context,
                widgetId * 10 + 1,
                editIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        val modeIntent =
            Intent(context, LiveFileWidgetProvider::class.java).apply {
                action = ACTION_TOGGLE_MODE
                putExtra(EXTRA_WIDGET_ID, widgetId)
            }
        val modePendingIntent =
            PendingIntent.getBroadcast(
                context,
                widgetId * 10 + 2,
                modeIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        val refreshIntent =
            Intent(context, LiveFileWidgetProvider::class.java).apply {
                action = ACTION_REFRESH
                putExtra(EXTRA_WIDGET_ID, widgetId)
            }
        val refreshPendingIntent =
            PendingIntent.getBroadcast(
                context,
                widgetId * 10 + 3,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        val openAppIntent =
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (target != null) {
            openAppIntent
                .setAction(Documents.ACTION_OPEN)
                .setData(target.uri)
                .putExtra(MarkdownWidgets.EXTRA_WIDGET_ID, widgetId)
        }
        val openAppPendingIntent =
            PendingIntent.getActivity(
                context,
                widgetId * 10 + 4,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        val rowTemplateIntent =
            Intent(context, LiveFileWidgetProvider::class.java).apply {
                action = ACTION_ROW_CLICK
                putExtra(EXTRA_WIDGET_ID, widgetId)
            }
        var rowTemplateFlags = PendingIntent.FLAG_UPDATE_CURRENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            rowTemplateFlags = rowTemplateFlags or PendingIntent.FLAG_MUTABLE
        }
        val rowTemplatePendingIntent =
            PendingIntent.getBroadcast(
                context,
                widgetId * 10 + 5,
                rowTemplateIntent,
                rowTemplateFlags,
            )

        val quickAddIntent =
            Intent(context, LiveFileWidgetQuickAddActivity::class.java).apply {
                putExtra(EXTRA_WIDGET_ID, widgetId)
                putExtra(
                    LiveFileWidgetQuickAddActivity.EXTRA_WIDGET_KIND,
                    LiveFileWidgetQuickAddActivity.KIND_LIVE,
                )
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        val quickAddPendingIntent =
            PendingIntent.getActivity(
                context,
                widgetId * 10 + 6,
                quickAddIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        val views =
            RemoteViews(context.packageName, R.layout.live_file_widget).apply {
                setTextViewText(R.id.live_file_widget_title, title)
                setImageViewResource(
                    R.id.live_file_widget_mode_btn,
                    if (mode == LiveFileViewMode.PREVIEW) {
                        R.drawable.ic_live_edit
                    } else {
                        R.drawable.ic_live_preview
                    },
                )
                setOnClickPendingIntent(R.id.live_file_widget_title, editPendingIntent)
                setOnClickPendingIntent(R.id.live_file_widget_add_btn, quickAddPendingIntent)
                setOnClickPendingIntent(R.id.live_file_widget_mode_btn, modePendingIntent)
                setOnClickPendingIntent(R.id.live_file_widget_refresh_btn, refreshPendingIntent)
                setOnClickPendingIntent(R.id.live_file_widget_open_btn, openAppPendingIntent)
                setOnClickPendingIntent(R.id.live_file_widget_empty, editPendingIntent)
                setRemoteAdapter(R.id.live_file_widget_list, serviceIntent)
                setEmptyView(R.id.live_file_widget_list, R.id.live_file_widget_empty)
                setPendingIntentTemplate(R.id.live_file_widget_list, rowTemplatePendingIntent)
            }
        manager.updateAppWidget(widgetId, views)
        manager.notifyAppWidgetViewDataChanged(widgetId, R.id.live_file_widget_list)
    }

    /** Refreshes all live file widgets bound to [uri]. */
    fun updateForUri(context: Context, uri: Uri) {
        Documents.recordWrite(uri)
        val manager = AppWidgetManager.getInstance(context)
        val targetUri = uri.toString()
        for (widgetId in allWidgetIds(context)) {
            val target = find(context, widgetId) ?: continue
            if (target.uri.toString() == targetUri) {
                update(context, manager, widgetId)
            }
        }
    }
}

/** Resizable home screen widget displaying live file contents with inline checklist toggling. */
class LiveFileWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, widgetIds: IntArray) {
        widgetIds.forEach { LiveFileWidgets.update(context, manager, it) }
    }

    override fun onDeleted(context: Context, widgetIds: IntArray) {
        LiveFileWidgets.remove(context, widgetIds)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val widgetId =
            intent.getIntExtra(
                LiveFileWidgets.EXTRA_WIDGET_ID,
                AppWidgetManager.INVALID_APPWIDGET_ID,
            )
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return

        when (intent.action) {
            LiveFileWidgets.ACTION_REFRESH -> {
                LiveFileWidgets.update(context, AppWidgetManager.getInstance(context), widgetId)
            }
            LiveFileWidgets.ACTION_TOGGLE_MODE -> {
                LiveFileWidgets.toggleViewMode(context, widgetId)
                LiveFileWidgets.update(context, AppWidgetManager.getInstance(context), widgetId)
            }
            LiveFileWidgets.ACTION_ROW_CLICK -> {
                val rowAction =
                    intent.getStringExtra(LiveFileWidgets.EXTRA_ROW_ACTION)
                        ?: LiveFileWidgets.ROW_ACTION_EDIT
                val lineIndex = intent.getIntExtra(LiveFileWidgets.EXTRA_LINE_INDEX, -1)
                if (rowAction == LiveFileWidgets.ROW_ACTION_TOGGLE_CHECKBOX && lineIndex >= 0) {
                    val pending = goAsync()
                    val appContext = context.applicationContext
                    LiveFileWidgets.ioExecutor.execute {
                        try {
                            val target = LiveFileWidgets.find(appContext, widgetId)
                            val resolved =
                                target?.let { LiveFileWidgets.resolveTarget(appContext, it) }
                            if (resolved != null) {
                                val current = Documents.read(appContext, resolved.uri)
                                val updated = LiveFileContent.toggleChecklistLine(current, lineIndex)
                                if (updated != current) {
                                    Documents.write(appContext, resolved.uri, updated)
                                    LiveFileWidgets.updateForUri(appContext, resolved.uri)
                                    TodoListWidgets.updateForUri(appContext, resolved.uri)
                                }
                            }
                        } catch (error: Exception) {
                            Log.w(TAG, "failed to toggle checklist on widget $widgetId", error)
                        } finally {
                            pending.finish()
                        }
                    }
                } else {
                    val editIntent =
                        Intent(context, LiveFileWidgetEditActivity::class.java).apply {
                            putExtra(LiveFileWidgets.EXTRA_WIDGET_ID, widgetId)
                            if (lineIndex >= 0) {
                                putExtra(LiveFileWidgets.EXTRA_LINE_INDEX, lineIndex)
                            }
                            addFlags(
                                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP,
                            )
                        }
                    context.startActivity(editIntent)
                }
            }
        }
    }

    private companion object {
        const val TAG = "LiveFileWidget"
    }
}

/** Supplies scrollable file lines to [LiveFileWidgetProvider]. */
class LiveFileWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory {
        val widgetId =
            intent.getIntExtra(
                AppWidgetManager.EXTRA_APPWIDGET_ID,
                AppWidgetManager.INVALID_APPWIDGET_ID,
            )
        return LiveFileRemoteViewsFactory(applicationContext, widgetId)
    }
}

private class LiveFileRemoteViewsFactory(
    private val context: Context,
    private val widgetId: Int,
) : RemoteViewsService.RemoteViewsFactory {
    private var lines: List<String> = emptyList()
    private var fontSizeSp: Float = LiveFileContent.DEFAULT_FONT_SIZE_SP
    private var viewMode: LiveFileViewMode = LiveFileViewMode.PREVIEW
    private var loadError: String? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val observerLock = Any()
    private var observedUri: Uri? = null
    private var contentObserver: ContentObserver? = null
    private var pendingRefreshRunnable: Runnable? = null
    private var destroyed = false

    override fun onCreate() {}

    override fun onDataSetChanged() {
        val target = LiveFileWidgets.find(context, widgetId)
        if (target == null) {
            unregisterObserver()
            lines = emptyList()
            loadError = context.getString(R.string.live_file_widget_error)
            return
        }
        fontSizeSp = target.fontSizeSp
        viewMode = target.viewMode
        try {
            val resolved = LiveFileWidgets.resolveTarget(context, target)
            if (resolved == null) {
                unregisterObserver()
                lines = emptyList()
                loadError = context.getString(R.string.live_file_widget_error)
                return
            }
            ensureObserver(resolved.uri)
            val text = Documents.read(context, resolved.uri)
            lines = LiveFileContent.splitLines(text)
            loadError = null
        } catch (error: Exception) {
            Log.w(TAG, "failed to read widget $widgetId", error)
            lines = emptyList()
            loadError = context.getString(R.string.live_file_widget_error)
        }
    }

    override fun onDestroy() {
        synchronized(observerLock) {
            destroyed = true
            unregisterObserverLocked()
        }
        lines = emptyList()
    }

    private fun ensureObserver(uri: Uri) {
        synchronized(observerLock) {
            if (destroyed) return
            if (observedUri == uri && contentObserver != null) return
            unregisterObserverLocked()
            val observer =
                object : ContentObserver(mainHandler) {
                    override fun onChange(selfChange: Boolean) {
                        onDocumentChanged(selfChange, uri)
                    }
                }
            try {
                context.contentResolver.registerContentObserver(uri, false, observer)
                observedUri = uri
                contentObserver = observer
            } catch (error: SecurityException) {
                Log.w(TAG, "cannot observe $uri", error)
            } catch (error: IllegalArgumentException) {
                Log.w(TAG, "cannot observe $uri", error)
            }
        }
    }

    private fun unregisterObserver() {
        synchronized(observerLock) {
            unregisterObserverLocked()
        }
    }

    private fun unregisterObserverLocked() {
        pendingRefreshRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingRefreshRunnable = null
        val observer = contentObserver
        contentObserver = null
        observedUri = null
        if (observer != null) {
            try {
                context.contentResolver.unregisterContentObserver(observer)
            } catch (error: SecurityException) {
                Log.w(TAG, "failed to unregister observer for widget $widgetId", error)
            } catch (error: IllegalArgumentException) {
                Log.w(TAG, "failed to unregister observer for widget $widgetId", error)
            }
        }
    }

    private fun onDocumentChanged(selfChange: Boolean, uri: Uri) {
        if (selfChange || Documents.isRecentWrite(uri, SELF_WRITE_COOLDOWN_MS)) return
        synchronized(observerLock) {
            if (destroyed || observedUri != uri) return
            pendingRefreshRunnable?.let { mainHandler.removeCallbacks(it) }
            val runnable = Runnable {
                synchronized(observerLock) {
                    if (destroyed || observedUri != uri) return@Runnable
                    pendingRefreshRunnable = null
                }
                try {
                    AppWidgetManager.getInstance(context)
                        .notifyAppWidgetViewDataChanged(widgetId, R.id.live_file_widget_list)
                } catch (error: Exception) {
                    Log.w(TAG, "failed to notify widget $widgetId of external change", error)
                }
            }
            pendingRefreshRunnable = runnable
            mainHandler.postDelayed(runnable, OBSERVER_DEBOUNCE_MS)
        }
    }

    override fun getCount(): Int = if (loadError != null) 1 else lines.size

    override fun getViewAt(position: Int): RemoteViews {
        val row = RemoteViews(context.packageName, R.layout.live_file_widget_row)
        if (loadError != null) {
            row.setViewVisibility(R.id.live_file_row_checkbox, View.GONE)
            row.setTextViewText(R.id.live_file_row_text, loadError)
            row.setTextViewTextSize(R.id.live_file_row_text, TypedValue.COMPLEX_UNIT_SP, fontSizeSp)
            row.setTextColor(R.id.live_file_row_text, Color.parseColor("#FFFF8A80"))
            row.setOnClickFillInIntent(
                R.id.live_file_row_root,
                Intent().putExtra(LiveFileWidgets.EXTRA_ROW_ACTION, LiveFileWidgets.ROW_ACTION_EDIT),
            )
            return row
        }

        val line = lines.getOrElse(position) { "" }
        row.setTextViewTextSize(R.id.live_file_row_text, TypedValue.COMPLEX_UNIT_SP, fontSizeSp)

        val editFillIn =
            Intent()
                .putExtra(LiveFileWidgets.EXTRA_ROW_ACTION, LiveFileWidgets.ROW_ACTION_EDIT)
                .putExtra(LiveFileWidgets.EXTRA_LINE_INDEX, position)

        if (viewMode == LiveFileViewMode.PREVIEW) {
            val checklist = LiveFileContent.parseChecklistLine(line)
            if (checklist != null) {
                row.setViewVisibility(R.id.live_file_row_checkbox, View.VISIBLE)
                row.setImageViewResource(
                    R.id.live_file_row_checkbox,
                    if (checklist.checked) {
                        R.drawable.ic_checkbox_checked
                    } else {
                        R.drawable.ic_checkbox_unchecked
                    },
                )
                row.setTextColor(
                    R.id.live_file_row_text,
                    if (checklist.checked) Color.parseColor("#80FFFFFF") else Color.parseColor("#F2FFFFFF"),
                )
                val toggleFillIn =
                    Intent()
                        .putExtra(
                            LiveFileWidgets.EXTRA_ROW_ACTION,
                            LiveFileWidgets.ROW_ACTION_TOGGLE_CHECKBOX,
                        )
                        .putExtra(LiveFileWidgets.EXTRA_LINE_INDEX, position)
                row.setOnClickFillInIntent(R.id.live_file_row_checkbox, toggleFillIn)
                row.setOnClickFillInIntent(R.id.live_file_row_text, editFillIn)
            } else {
                row.setViewVisibility(R.id.live_file_row_checkbox, View.GONE)
                row.setTextColor(R.id.live_file_row_text, Color.parseColor("#F2FFFFFF"))
                row.setOnClickFillInIntent(R.id.live_file_row_root, editFillIn)
            }
            row.setTextViewText(R.id.live_file_row_text, LiveFileContent.formatPreviewLine(line))
        } else {
            row.setViewVisibility(R.id.live_file_row_checkbox, View.GONE)
            row.setTextColor(R.id.live_file_row_text, Color.parseColor("#F2FFFFFF"))
            val mono =
                SpannableString(line).apply {
                    setSpan(
                        TypefaceSpan("monospace"),
                        0,
                        length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
            row.setTextViewText(R.id.live_file_row_text, mono)
            row.setOnClickFillInIntent(R.id.live_file_row_root, editFillIn)
        }
        return row
    }

    override fun getLoadingView(): RemoteViews? = null

    override fun getViewTypeCount(): Int = 1

    override fun getItemId(position: Int): Long = position.toLong()

    override fun hasStableIds(): Boolean = false

    private companion object {
        const val TAG = "LiveFileWidget"
        const val OBSERVER_DEBOUNCE_MS = 400L
        const val SELF_WRITE_COOLDOWN_MS = 1_200L
    }
}

/** Binds the file to a live file widget pinned from the editor's toolbar. */
class LiveFileWidgetPinnedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val widgetId =
            intent.getIntExtra(
                AppWidgetManager.EXTRA_APPWIDGET_ID,
                AppWidgetManager.INVALID_APPWIDGET_ID,
            )
        val uri = intent.data
        val name = intent.getStringExtra(LiveFileWidgets.EXTRA_NAME)
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID || uri == null || name == null) return
        val treeUri = intent.getStringExtra(LiveFileWidgets.EXTRA_TREE_URI)?.let { Uri.parse(it) }
        val path = intent.getStringExtra(LiveFileWidgets.EXTRA_PATH)
        LiveFileWidgets.save(context, widgetId, uri, name, treeUri, path)
        LiveFileWidgets.markPinned(context, widgetId)
        LiveFileWidgets.update(context, AppWidgetManager.getInstance(context), widgetId)
    }
}

/**
 * Configures a live file widget: picks a file (if not yet bound), font size, and default view mode.
 */
class LiveFileWidgetConfigureActivity : Activity() {
    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private var selectedUri: Uri? = null
    private var selectedName: String? = null
    private var selectedTreeUri: Uri? = null
    private var selectedPath: String? = null
    private var fontSizeSp: Float = LiveFileContent.DEFAULT_FONT_SIZE_SP
    private var viewMode: LiveFileViewMode = LiveFileViewMode.PREVIEW

    private lateinit var fileNameView: TextView
    private lateinit var pickFileButton: Button
    private lateinit var fontSizeLabel: TextView
    private lateinit var fontSizeSeek: SeekBar
    private lateinit var fontPreview: TextView
    private lateinit var modeGroup: RadioGroup
    private lateinit var modePreviewRadio: RadioButton
    private lateinit var modeRawRadio: RadioButton
    private lateinit var saveButton: Button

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
        if (LiveFileWidgets.consumeRecentPin(this, widgetId)) {
            finishConfigured()
            return
        }

        setContentView(R.layout.live_file_widget_configure)
        fileNameView = findViewById(R.id.config_file_name)
        pickFileButton = findViewById(R.id.config_pick_file_btn)
        fontSizeLabel = findViewById(R.id.config_font_size_label)
        fontSizeSeek = findViewById(R.id.config_font_size_seek)
        fontPreview = findViewById(R.id.config_font_preview)
        modeGroup = findViewById(R.id.config_mode_group)
        modePreviewRadio = findViewById(R.id.config_mode_preview)
        modeRawRadio = findViewById(R.id.config_mode_raw)
        saveButton = findViewById(R.id.config_save_btn)

        val existing = LiveFileWidgets.find(this, widgetId)
        if (existing != null) {
            selectedUri = existing.uri
            selectedName = existing.name
            selectedTreeUri = existing.treeUri
            selectedPath = existing.path
            fontSizeSp = existing.fontSizeSp
            viewMode = existing.viewMode
        }

        fontSizeSeek.max =
            (LiveFileContent.MAX_FONT_SIZE_SP - LiveFileContent.MIN_FONT_SIZE_SP).toInt()
        fontSizeSeek.progress = (fontSizeSp - LiveFileContent.MIN_FONT_SIZE_SP).toInt()
        fontSizeSeek.setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    fontSizeSp = LiveFileContent.MIN_FONT_SIZE_SP + progress
                    syncUi()
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {}

                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            },
        )

        if (viewMode == LiveFileViewMode.RAW) {
            modeRawRadio.isChecked = true
        } else {
            modePreviewRadio.isChecked = true
        }
        modeGroup.setOnCheckedChangeListener { _, checkedId ->
            viewMode =
                if (checkedId == R.id.config_mode_raw) {
                    LiveFileViewMode.RAW
                } else {
                    LiveFileViewMode.PREVIEW
                }
        }

        pickFileButton.setOnClickListener {
            startActivityForResult(Documents.openIntent(), REQUEST_PICK)
        }
        findViewById<Button>(R.id.config_cancel_btn).setOnClickListener { finish() }
        saveButton.setOnClickListener { saveAndFinish() }

        syncUi()

        if (savedInstanceState == null && existing == null) {
            startActivityForResult(Documents.openIntent(), REQUEST_PICK)
        }
    }

    private fun syncUi() {
        val hasFile = selectedUri != null
        fileNameView.text = selectedName ?: getString(R.string.markdown_widget_unset)
        pickFileButton.setText(
            if (hasFile) R.string.live_file_config_change_file else R.string.live_file_config_pick_file,
        )
        saveButton.isEnabled = hasFile
        val spInt = fontSizeSp.toInt()
        fontSizeLabel.text = getString(R.string.live_file_config_font_size, spInt)
        fontPreview.setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSizeSp)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode == REQUEST_PICK && resultCode == RESULT_OK && uri != null) {
            val appContext = applicationContext
            LiveFileWidgets.ioExecutor.execute {
                try {
                    Documents.persist(appContext, uri)
                    val name = Documents.displayName(appContext, uri)
                    val location =
                        Documents.resolveTreePath(
                            appContext,
                            uri,
                            LiveFileWidgets.MAX_LISTED_FILES,
                        )
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        selectedUri = uri
                        selectedName = name
                        selectedTreeUri = location?.first
                        selectedPath = location?.second
                        syncUi()
                    }
                } catch (error: SecurityException) {
                    Log.w(TAG, "no write access to $uri", error)
                }
            }
        } else if (requestCode == REQUEST_PICK && selectedUri == null) {
            finish()
        }
    }

    private fun saveAndFinish() {
        val uri = selectedUri ?: return
        val name = selectedName ?: getString(R.string.markdown_widget_unset)
        LiveFileWidgets.save(
            context = applicationContext,
            widgetId = widgetId,
            uri = uri,
            name = name,
            treeUri = selectedTreeUri,
            path = selectedPath,
            fontSizeSp = fontSizeSp,
            viewMode = viewMode,
        )
        LiveFileWidgets.update(
            applicationContext,
            AppWidgetManager.getInstance(applicationContext),
            widgetId,
        )
        finishConfigured()
    }

    private fun finishConfigured() {
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        finish()
    }

    private companion object {
        const val TAG = "LiveFileWidgetConfig"
        const val REQUEST_PICK = 1
    }
}
