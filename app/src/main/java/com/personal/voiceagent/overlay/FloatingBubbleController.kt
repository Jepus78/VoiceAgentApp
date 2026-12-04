package com.personal.voiceagent.overlay

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.personal.voiceagent.data.AssistantStatus
import com.personal.voiceagent.data.ChatMessage
import kotlin.math.abs

class FloatingBubbleController(
    private val context: Context,
    private val isLiveModeProvider: () -> Boolean,
    private val onBubbleMicClicked: () -> Unit,
    private val onChatTextSubmitted: (String) -> Unit
) {

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var bubbleView: FrameLayout? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var bubbleBackground: GradientDrawable? = null
    private var bubbleLabel: TextView? = null
    private var pulseAnimator: ObjectAnimator? = null

    private var chatPanelView: LinearLayout? = null
    private var chatMessagesContainer: LinearLayout? = null
    private var chatScrollView: ScrollView? = null
    private var chatStatusText: TextView? = null
    private var chatInput: EditText? = null
    private var chatMicBtn: Button? = null

    private var isChatVisible = false
    private var isCurrentlyMuted = false

    @SuppressLint("ClickableViewAccessibility")
    fun showBubble() {
        if (bubbleView != null) return
        if (!Settings.canDrawOverlays(context)) return

        val sizePx = dp(58)
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(colorForStatus(AssistantStatus.IDLE))
            setStroke(dp(2), Color.parseColor("#E2E8F0"))
        }
        bubbleBackground = bg

        val label = TextView(context).apply {
            text = if (isLiveModeProvider()) "LIVE" else "IA"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
        }
        bubbleLabel = label

        val container = FrameLayout(context).apply {
            background = bg
            elevation = dp(8).toFloat()
            addView(
                label,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
        }

        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16)
            y = dp(180)
        }

        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        var isDragging = false
        val dragThreshold = dp(10)

        container.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    isDragging = false
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > dragThreshold || abs(dy) > dragThreshold) {
                        isDragging = true
                    }
                    if (isDragging) {
                        params.x = initialX + dx
                        params.y = initialY + dy
                        windowManager.updateViewLayout(container, params)
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    if (!isDragging) {
                        toggleChatPanel()
                        if (!isLiveModeProvider()) {
                            onBubbleMicClicked()
                        }
                    }
                    true
                }

                else -> false
            }
        }

        bubbleView = container
        bubbleParams = params
        windowManager.addView(container, params)
    }

    fun updateStatus(status: AssistantStatus, detail: String) {
        bubbleLabel?.text = if (isLiveModeProvider()) {
            if (isCurrentlyMuted) "MUTE" else "LIVE"
        } else {
            "IA"
        }
        bubbleBackground?.setColor(
            if (isCurrentlyMuted && isLiveModeProvider()) Color.parseColor("#DC2626") else colorForStatus(status)
        )
        chatStatusText?.text = "Estado: $detail"

        if (status == AssistantStatus.IDLE) {
            stopPulse()
        } else {
            startPulse()
        }
    }

    fun updateMuted(muted: Boolean) {
        isCurrentlyMuted = muted
        if (isLiveModeProvider()) {
            bubbleLabel?.text = if (muted) "MUTE" else "LIVE"
            chatMicBtn?.text = if (muted) "Activar" else "Silenciar"
            chatMicBtn?.setBackgroundColor(
                Color.parseColor(if (muted) "#DC2626" else "#059669")
            )
        }
    }

    fun updateMessages(messages: List<ChatMessage>) {
        val container = chatMessagesContainer ?: return
        container.removeAllViews()

        if (messages.isEmpty()) {
            val emptyTv = TextView(context).apply {
                text = if (isLiveModeProvider()) {
                    "Llamada en vivo activa. Habla directamente o escribe una orden aquí."
                } else {
                    "Toca el micrófono o escribe una orden para empezar."
                }
                setTextColor(Color.parseColor("#94A3B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(4), dp(4), dp(4), dp(4))
            }
            container.addView(emptyTv)
        } else {
            messages.takeLast(12).forEach { msg ->
                val tv = TextView(context).apply {
                    text = if (msg.isUser) "Tú: ${msg.text}" else "Alice: ${msg.text}"
                    setTextColor(
                        if (msg.isUser) Color.parseColor("#38BDF8") else Color.parseColor("#F8FAFC")
                    )
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setPadding(dp(6), dp(4), dp(6), dp(6))
                }
                container.addView(tv)
            }
        }

        chatScrollView?.post {
            chatScrollView?.fullScroll(View.FOCUS_DOWN)
        }
    }

    fun toggleChatPanel() {
        if (isChatVisible) {
            hideChatPanel()
        } else {
            showChatPanel()
        }
    }

    private fun showChatPanel() {
        if (chatPanelView != null) return
        if (!Settings.canDrawOverlays(context)) return

        val panelBg = GradientDrawable().apply {
            setColor(Color.parseColor("#EE0F172A"))
            cornerRadius = dp(18).toFloat()
            setStroke(dp(1), Color.parseColor("#334155"))
        }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = panelBg
            setPadding(dp(14), dp(12), dp(14), dp(12))
            elevation = dp(10).toFloat()
        }

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val statusTv = TextView(context).apply {
            text = if (isLiveModeProvider()) "Llamada en Vivo (Gemini Live)" else "Asistente Autónomo"
            setTextColor(Color.parseColor("#E2E8F0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        chatStatusText = statusTv

        val closeBtn = Button(context).apply {
            text = "X"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { hideChatPanel() }
        }
        headerRow.addView(statusTv)
        headerRow.addView(closeBtn, LinearLayout.LayoutParams(dp(42), dp(36)))
        root.addView(headerRow)

        val msgContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        chatMessagesContainer = msgContainer

        val scroll = ScrollView(context).apply {
            addView(msgContainer)
        }
        chatScrollView = scroll
        root.addView(
            scroll,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(165)).apply {
                topMargin = dp(6)
                bottomMargin = dp(8)
            }
        )

        val inputRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val inputBg = GradientDrawable().apply {
            setColor(Color.parseColor("#1E293B"))
            cornerRadius = dp(10).toFloat()
        }

        val editText = EditText(context).apply {
            hint = "Escribe una orden..."
            setHintTextColor(Color.parseColor("#94A3B8"))
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            background = inputBg
            setPadding(dp(10), dp(8), dp(10), dp(8))
            imeOptions = EditorInfo.IME_ACTION_SEND
            setSingleLine(true)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        chatInput = editText

        val submitAction = {
            val text = editText.text?.toString()?.trim().orEmpty()
            if (text.isNotEmpty()) {
                editText.setText("")
                onChatTextSubmitted(text)
            }
        }

        editText.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                submitAction()
                true
            } else {
                false
            }
        }

        val sendBtn = Button(context).apply {
            text = "Enviar"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#0284C7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setOnClickListener { submitAction() }
        }

        val micBtn = Button(context).apply {
            text = if (isLiveModeProvider()) {
                if (isCurrentlyMuted) "Activar" else "Silenciar"
            } else {
                "Voz"
            }
            setTextColor(Color.WHITE)
            setBackgroundColor(
                Color.parseColor(if (isCurrentlyMuted && isLiveModeProvider()) "#DC2626" else "#059669")
            )
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setOnClickListener { onBubbleMicClicked() }
        }
        chatMicBtn = micBtn

        inputRow.addView(editText)
        inputRow.addView(
            sendBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)).apply {
                marginStart = dp(6)
            }
        )
        inputRow.addView(
            micBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)).apply {
                marginStart = dp(4)
            }
        )
        root.addView(inputRow)

        val panelParams = WindowManager.LayoutParams(
            dp(320),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(90)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }

        chatPanelView = root
        isChatVisible = true
        windowManager.addView(root, panelParams)
    }

    fun hideChatPanel() {
        chatPanelView?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
        chatPanelView = null
        chatMessagesContainer = null
        chatScrollView = null
        chatStatusText = null
        chatInput = null
        chatMicBtn = null
        isChatVisible = false
    }

    fun hideAll() {
        stopPulse()
        hideChatPanel()
        bubbleView?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
        bubbleView = null
        bubbleParams = null
        bubbleBackground = null
        bubbleLabel = null
    }

    private fun startPulse() {
        val target = bubbleView ?: return
        if (pulseAnimator?.isRunning == true) return
        val scaleX = PropertyValuesHolder.ofFloat(View.SCALE_X, 1.0f, 1.12f)
        val scaleY = PropertyValuesHolder.ofFloat(View.SCALE_Y, 1.0f, 1.12f)
        pulseAnimator = ObjectAnimator.ofPropertyValuesHolder(target, scaleX, scaleY).apply {
            duration = 650L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            start()
        }
    }

    private fun stopPulse() {
        pulseAnimator?.cancel()
        pulseAnimator = null
        bubbleView?.scaleX = 1.0f
        bubbleView?.scaleY = 1.0f
    }

    private fun colorForStatus(status: AssistantStatus): Int = when (status) {
        AssistantStatus.IDLE -> Color.parseColor("#475569")
        AssistantStatus.LISTENING -> Color.parseColor("#10B981")
        AssistantStatus.THINKING -> Color.parseColor("#8B5CF6")
        AssistantStatus.SPEAKING -> Color.parseColor("#0EA5E9")
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        context.resources.displayMetrics
    ).toInt()
}
