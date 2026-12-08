package dev.yft.yft_android_utils

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView

/**
 * Lightweight dialog-style overlay Activity that inserts a single item (optionally formatted as a
 * `- [ ] ` checklist task) at the top of a bound markdown file (below any leading headers) without
 * loading the full document into an editor, then refreshes any [LiveFileWidgetProvider] widgets
 * bound to that file.
 */
class LiveFileWidgetQuickAddActivity : Activity() {
    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private var widgetKind = KIND_LIVE
    private var isNoteMode = false
    private var isSubmitting = false

    private lateinit var fileNameView: TextView
    private lateinit var statusView: TextView
    private lateinit var inputField: EditText
    private lateinit var checklistCheckbox: CheckBox
    private lateinit var submitButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.live_file_widget_quick_add)

        val metrics = resources.displayMetrics
        window?.setLayout(
            (metrics.widthPixels * 0.92f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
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
        widgetKind = intent?.getStringExtra(EXTRA_WIDGET_KIND) ?: KIND_LIVE
        isNoteMode = intent?.getBooleanExtra(EXTRA_IS_NOTE, false) ?: false

        fileNameView = findViewById(R.id.quick_add_file_name)
        statusView = findViewById(R.id.quick_add_status)
        inputField = findViewById(R.id.quick_add_input)
        checklistCheckbox = findViewById(R.id.quick_add_checklist)
        submitButton = findViewById(R.id.quick_add_submit_btn)

        if (isNoteMode) {
            checklistCheckbox.visibility = View.GONE
            inputField.setHint(R.string.todo_list_quick_note_hint)
            inputField.isSingleLine = false
            inputField.maxLines = 5
            inputField.inputType =
                InputType.TYPE_CLASS_TEXT or
                    InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                    InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }

        findViewById<Button>(R.id.quick_add_cancel_btn).setOnClickListener { finish() }
        submitButton.setOnClickListener { submit() }

        val targetName =
            when (widgetKind) {
                KIND_QUICK -> QuickChecklistWidgets.find(this, widgetId)?.name
                KIND_TODO -> TodoListWidgets.find(this, widgetId)?.name
                else -> LiveFileWidgets.find(this, widgetId)?.name
            }

        if (targetName == null) {
            fileNameView.setText(R.string.markdown_widget_unset)
            showStatus(R.string.live_file_edit_load_failed)
            inputField.isEnabled = false
            checklistCheckbox.isEnabled = false
            submitButton.isEnabled = false
            return
        }

        fileNameView.text = targetName
        submitButton.isEnabled = false

        inputField.addTextChangedListener(
            object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

                override fun afterTextChanged(s: Editable?) {
                    submitButton.isEnabled = !isSubmitting && s?.isNotBlank() == true
                }
            },
        )
        inputField.setOnEditorActionListener { _, actionId, event ->
            if (isNoteMode) return@setOnEditorActionListener false
            val isSubmitAction =
                actionId == EditorInfo.IME_ACTION_DONE ||
                    actionId == EditorInfo.IME_ACTION_SEND ||
                    (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            if (isSubmitAction) {
                if (inputField.text?.isNotBlank() == true) {
                    submit()
                }
                true
            } else {
                false
            }
        }
        inputField.requestFocus()
    }

    private fun submit() {
        if (isSubmitting) return
        val item = inputField.text?.toString()?.trim().orEmpty()
        if (item.isEmpty()) return
        val asChecklist = checklistCheckbox.isChecked

        isSubmitting = true
        setControlsEnabled(false)
        showStatus(R.string.live_file_edit_saving)

        val appContext = applicationContext
        val targetWidgetId = widgetId
        val targetKind = widgetKind
        val noteMode = isNoteMode
        LiveFileWidgets.ioExecutor.execute {
            try {
                val resolvedUri =
                    when (targetKind) {
                        KIND_QUICK ->
                            QuickChecklistWidgets.find(appContext, targetWidgetId)
                                ?.let { QuickChecklistWidgets.resolveTarget(appContext, it)?.uri }
                        KIND_TODO ->
                            TodoListWidgets.find(appContext, targetWidgetId)
                                ?.let { TodoListWidgets.resolveTarget(appContext, it)?.uri }
                        else ->
                            LiveFileWidgets.find(appContext, targetWidgetId)
                                ?.let { LiveFileWidgets.resolveTarget(appContext, it)?.uri }
                    }
                if (resolvedUri == null) {
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        isSubmitting = false
                        setControlsEnabled(true)
                        showStatus(R.string.live_file_edit_load_failed)
                    }
                    return@execute
                }
                val current = Documents.read(appContext, resolvedUri)
                val updated =
                    if (noteMode) {
                        TodoListContent.appendNote(current, item)
                    } else {
                        LiveFileContent.insertLine(current, item, asChecklist)
                    }
                Documents.write(appContext, resolvedUri, updated)
                LiveFileWidgets.updateForUri(appContext, resolvedUri)
                TodoListWidgets.updateForUri(appContext, resolvedUri)
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) finish()
                }
            } catch (error: Exception) {
                Log.w(TAG, "failed to quick-add item for widget $targetWidgetId", error)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    isSubmitting = false
                    setControlsEnabled(true)
                    showStatus(R.string.live_file_edit_save_failed)
                }
            }
        }
    }

    private fun setControlsEnabled(enabled: Boolean) {
        inputField.isEnabled = enabled
        checklistCheckbox.isEnabled = enabled
        submitButton.isEnabled = enabled && inputField.text?.isNotBlank() == true
    }

    private fun showStatus(resId: Int) {
        statusView.setText(resId)
        statusView.visibility = View.VISIBLE
    }

    companion object {
        const val EXTRA_WIDGET_KIND = "dev.yft.yft_android_utils.extra.QUICK_ADD_KIND"
        const val EXTRA_IS_NOTE = "dev.yft.yft_android_utils.extra.QUICK_ADD_IS_NOTE"
        const val KIND_LIVE = "live"
        const val KIND_QUICK = "quick"
        const val KIND_TODO = "todo"
        private const val TAG = "LiveFileWidgetQuickAdd"
    }
}
