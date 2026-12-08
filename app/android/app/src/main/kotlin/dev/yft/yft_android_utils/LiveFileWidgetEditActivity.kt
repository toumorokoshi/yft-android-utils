package dev.yft.yft_android_utils

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Lightweight dialog-style overlay Activity for quick live editing of a file bound to a
 * [LiveFileWidgetProvider] widget, with debounced autosave, font-size controls, and a
 * markdown preview/edit toggle.
 */
class LiveFileWidgetEditActivity : Activity() {
    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private var widgetKind = LiveFileWidgetQuickAddActivity.KIND_LIVE
    private var targetUri: Uri? = null
    private var targetLineIndex: Int = -1
    private var fontSizeSp: Float = LiveFileContent.DEFAULT_FONT_SIZE_SP
    private var isPreviewMode = false
    private var isLoaded = false
    private var suppressTextEvents = false
    private var dirty = false
    private var pendingSaveRunnable: Runnable? = null

    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var fileNameView: TextView
    private lateinit var saveStatusView: TextView
    private lateinit var editField: EditText
    private lateinit var previewScroll: ScrollView
    private lateinit var previewContainer: LinearLayout
    private lateinit var toggleModeBtn: ImageButton

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.live_file_widget_edit)

        // Size the dialog window to ~92% width and ~75% height so it feels like a floating overlay.
        val metrics = resources.displayMetrics
        window?.setLayout(
            (metrics.widthPixels * 0.92f).toInt(),
            (metrics.heightPixels * 0.72f).toInt(),
        )
        window?.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
        )

        widgetId =
            intent?.getIntExtra(
                LiveFileWidgets.EXTRA_WIDGET_ID,
                AppWidgetManager.INVALID_APPWIDGET_ID,
            ) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        widgetKind =
            intent?.getStringExtra(LiveFileWidgetQuickAddActivity.EXTRA_WIDGET_KIND)
                ?: LiveFileWidgetQuickAddActivity.KIND_LIVE
        targetLineIndex = intent?.getIntExtra(LiveFileWidgets.EXTRA_LINE_INDEX, -1) ?: -1

        fileNameView = findViewById(R.id.edit_file_name)
        saveStatusView = findViewById(R.id.edit_save_status)
        editField = findViewById(R.id.edit_text_field)
        previewScroll = findViewById(R.id.edit_preview_scroll)
        previewContainer = findViewById(R.id.edit_preview_container)
        toggleModeBtn = findViewById(R.id.edit_toggle_mode_btn)

        findViewById<Button>(R.id.edit_font_dec_btn).setOnClickListener { adjustFontSize(-1f) }
        findViewById<Button>(R.id.edit_font_inc_btn).setOnClickListener { adjustFontSize(1f) }
        toggleModeBtn.setOnClickListener {
            isPreviewMode = !isPreviewMode
            syncModeUi()
        }
        findViewById<ImageButton>(R.id.edit_open_app_btn).setOnClickListener { openInFullApp() }
        findViewById<Button>(R.id.edit_done_btn).setOnClickListener {
            flushSave(updateWidget = true)
            finish()
        }

        editField.isEnabled = false
        editField.addTextChangedListener(
            object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

                override fun afterTextChanged(s: Editable?) {
                    if (suppressTextEvents || !isLoaded) return
                    dirty = true
                    saveStatusView.setText(R.string.live_file_edit_editing)
                    scheduleAutosave()
                }
            },
        )

        loadDocument()
    }

    override fun onPause() {
        super.onPause()
        flushSave(updateWidget = true)
    }

    override fun onDestroy() {
        pendingSaveRunnable?.let { mainHandler.removeCallbacks(it) }
        super.onDestroy()
    }

    private fun loadDocument() {
        val initialName: String
        val initialFontSizeSp: Float
        if (widgetKind == LiveFileWidgetQuickAddActivity.KIND_TODO) {
            val target = TodoListWidgets.find(this, widgetId)
            if (target == null) {
                saveStatusView.setText(R.string.live_file_edit_load_failed)
                return
            }
            initialName = target.name
            initialFontSizeSp = target.fontSizeSp
        } else {
            val target = LiveFileWidgets.find(this, widgetId)
            if (target == null) {
                saveStatusView.setText(R.string.live_file_edit_load_failed)
                return
            }
            initialName = target.name
            initialFontSizeSp = target.fontSizeSp
        }
        fileNameView.text = initialName
        fontSizeSp = initialFontSizeSp
        applyFontSize()

        val appContext = applicationContext
        val kind = widgetKind
        LiveFileWidgets.ioExecutor.execute {
            try {
                val resolvedPair: Pair<Uri, String>? =
                    if (kind == LiveFileWidgetQuickAddActivity.KIND_TODO) {
                        TodoListWidgets.find(appContext, widgetId)
                            ?.let { TodoListWidgets.resolveTarget(appContext, it) }
                            ?.let { it.uri to it.name }
                    } else {
                        LiveFileWidgets.find(appContext, widgetId)
                            ?.let { LiveFileWidgets.resolveTarget(appContext, it) }
                            ?.let { it.uri to it.name }
                    }
                if (resolvedPair == null) {
                    runOnUiThread {
                        if (!isFinishing && !isDestroyed) {
                            saveStatusView.setText(R.string.live_file_edit_load_failed)
                        }
                    }
                    return@execute
                }
                val (resolvedUri, resolvedName) = resolvedPair
                val text = Documents.read(appContext, resolvedUri)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    targetUri = resolvedUri
                    fileNameView.text = resolvedName
                    suppressTextEvents = true
                    editField.setText(text)
                    suppressTextEvents = false
                    editField.isEnabled = true
                    isLoaded = true
                    dirty = false
                    saveStatusView.setText(R.string.live_file_edit_saved)
                    moveCursorToLine(text, targetLineIndex)
                    editField.requestFocus()
                    if (isPreviewMode) renderPreview()
                }
            } catch (error: Exception) {
                Log.w(TAG, "failed to load file for widget $widgetId", error)
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        saveStatusView.setText(R.string.live_file_edit_load_failed)
                    }
                }
            }
        }
    }

    private fun moveCursorToLine(text: String, lineIndex: Int) {
        if (lineIndex <= 0) {
            editField.setSelection(text.length)
            return
        }
        var offset = 0
        var currentLine = 0
        while (currentLine < lineIndex && offset < text.length) {
            val nextNewline = text.indexOf('\n', offset)
            if (nextNewline < 0) {
                offset = text.length
                break
            }
            offset = nextNewline + 1
            currentLine++
        }
        editField.setSelection(offset.coerceIn(0, text.length))
    }

    private fun adjustFontSize(delta: Float) {
        fontSizeSp = LiveFileContent.clampFontSize(fontSizeSp + delta)
        applyFontSize()
        if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            val manager = AppWidgetManager.getInstance(applicationContext)
            if (widgetKind == LiveFileWidgetQuickAddActivity.KIND_TODO) {
                TodoListWidgets.updateFontSize(applicationContext, widgetId, fontSizeSp)
                TodoListWidgets.update(applicationContext, manager, widgetId)
            } else {
                LiveFileWidgets.updateFontSize(applicationContext, widgetId, fontSizeSp)
                LiveFileWidgets.update(applicationContext, manager, widgetId)
            }
        }
        if (isPreviewMode) renderPreview()
    }

    private fun applyFontSize() {
        editField.setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSizeSp)
    }

    private fun syncModeUi() {
        if (isPreviewMode) {
            editField.visibility = View.GONE
            previewScroll.visibility = View.VISIBLE
            toggleModeBtn.setImageResource(R.drawable.ic_live_edit)
            renderPreview()
        } else {
            previewScroll.visibility = View.GONE
            editField.visibility = View.VISIBLE
            toggleModeBtn.setImageResource(R.drawable.ic_live_preview)
            editField.requestFocus()
        }
    }

    private fun renderPreview() {
        previewContainer.removeAllViews()
        val text = editField.text?.toString() ?: ""
        val lines = LiveFileContent.splitLines(text)
        if (lines.isEmpty()) {
            val empty =
                TextView(this).apply {
                    setText(R.string.live_file_widget_empty)
                    setTextColor(Color.parseColor("#99FFFFFF"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSizeSp)
                }
            previewContainer.addView(empty)
            return
        }

        val density = resources.displayMetrics.density
        val checkboxSize = (20 * density).toInt()
        val rowPaddingV = (2 * density).toInt()
        val checkboxMarginEnd = (6 * density).toInt()

        for ((index, line) in lines.withIndex()) {
            val row =
                LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.TOP
                    setPadding(0, rowPaddingV, 0, rowPaddingV)
                }
            val checklist = LiveFileContent.parseChecklistLine(line)
            if (checklist != null) {
                val box =
                    ImageView(this).apply {
                        layoutParams =
                            LinearLayout.LayoutParams(checkboxSize, checkboxSize).apply {
                                marginEnd = checkboxMarginEnd
                            }
                        setImageResource(
                            if (checklist.checked) {
                                R.drawable.ic_checkbox_checked
                            } else {
                                R.drawable.ic_checkbox_unchecked
                            },
                        )
                        setOnClickListener {
                            val currentText = editField.text?.toString() ?: ""
                            val toggled = LiveFileContent.toggleChecklistLine(currentText, index)
                            if (toggled != currentText) {
                                suppressTextEvents = true
                                editField.setText(toggled)
                                suppressTextEvents = false
                                dirty = true
                                flushSave(updateWidget = true)
                                renderPreview()
                            }
                        }
                    }
                row.addView(box)
            }
            val textView =
                TextView(this).apply {
                    layoutParams =
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSizeSp)
                    setTextColor(
                        if (checklist?.checked == true) {
                            Color.parseColor("#80FFFFFF")
                        } else {
                            Color.parseColor("#F2FFFFFF")
                        },
                    )
                    this.text = LiveFileContent.formatPreviewLine(line)
                }
            row.addView(textView)
            previewContainer.addView(row)
        }
    }

    private fun scheduleAutosave() {
        pendingSaveRunnable?.let { mainHandler.removeCallbacks(it) }
        val runnable = Runnable { flushSave(updateWidget = true) }
        pendingSaveRunnable = runnable
        mainHandler.postDelayed(runnable, AUTOSAVE_DELAY_MS)
    }

    private fun flushSave(updateWidget: Boolean) {
        pendingSaveRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingSaveRunnable = null
        val uri = targetUri ?: return
        if (!isLoaded || !dirty) return
        val text = editField.text?.toString() ?: ""
        dirty = false
        saveStatusView.setText(R.string.live_file_edit_saving)
        val appContext = applicationContext
        LiveFileWidgets.ioExecutor.execute {
            try {
                Documents.write(appContext, uri, text)
                if (updateWidget) {
                    LiveFileWidgets.updateForUri(appContext, uri)
                    TodoListWidgets.updateForUri(appContext, uri)
                }
                runOnUiThread {
                    if (!isFinishing && !isDestroyed && !dirty) {
                        saveStatusView.setText(R.string.live_file_edit_saved)
                    }
                }
            } catch (error: Exception) {
                Log.w(TAG, "failed to save $uri", error)
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        dirty = true
                        saveStatusView.setText(R.string.live_file_edit_save_failed)
                    }
                }
            }
        }
    }

    private fun openInFullApp() {
        flushSave(updateWidget = true)
        val uri = targetUri ?: return
        val intent =
            Intent(this, MainActivity::class.java)
                .setAction(Documents.ACTION_OPEN)
                .setData(uri)
                .putExtra(MarkdownWidgets.EXTRA_WIDGET_ID, widgetId)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
        finish()
    }

    private companion object {
        const val TAG = "LiveFileWidgetEdit"
        const val AUTOSAVE_DELAY_MS = 750L
    }
}
