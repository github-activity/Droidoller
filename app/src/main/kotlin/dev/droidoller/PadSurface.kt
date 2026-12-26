package dev.droidoller

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import dev.droidoller.core.AimSide
import dev.droidoller.core.Button
import dev.droidoller.core.Control
import dev.droidoller.core.ControlBounds
import dev.droidoller.core.ControlKind
import dev.droidoller.core.InputState
import dev.droidoller.core.PointerRouter
import dev.droidoller.core.Profile
import dev.droidoller.core.StickCue
import dev.droidoller.core.StickFeedbackSettings
import dev.droidoller.core.Vec
import dev.droidoller.core.bounds
import dev.droidoller.core.wideButton
import dev.droidoller.core.snapControlCenter
import kotlin.math.ceil
import kotlin.math.hypot

enum class SurfaceMode { GAME, TEST, PREVIEW, EDIT }

class PadSurface(context: Context) : View(context) {
    var profile: Profile? = null
        set(value) {
            if (field != value) {
                field = value
                buttonSubtexts = null
                testRouter?.cancel()
                if (value != null) testInput?.setProfile(value)
                exclusions()
                invalidate()
            }
        }
    var input: InputState? = null
    var router: PointerRouter? = null
    var mode = SurfaceMode.PREVIEW
        set(value) {
            if (field == value) return
            if (field == SurfaceMode.TEST) testRouter?.cancel()
            if (field == SurfaceMode.EDIT) {
                dragId = MotionEvent.INVALID_POINTER_ID
                pinchId = MotionEvent.INVALID_POINTER_ID
                dragControl = null
            }
            field = value
            buttonSubtexts = null
            pressVisuals.clear()
            centerFlashId = null
            exclusions()
            invalidate()
        }
    var selected: String? = null
    var guideHighlight: String? = null
    var measureInput = false
    var showMouseAim = true
    var stickFeedback: StickFeedbackSettings? = null
    var onStickCue: (StickCue) -> Unit = {}
    var gridDp = 0
    var gridHaptics = false
    var animate = true
    var onPress: (Control) -> Unit = {}
    var onSelect: (String?) -> Unit = {}
    var onMove: (String, Float, Float) -> Unit = { _, _, _ -> }
    var onResize: (String, Float) -> Unit = { _, _ -> }
    var onDragEnd: (Boolean) -> Unit = {}

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val caps = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val monospace = Typeface.create("monospace", Typeface.NORMAL)
    private val pressVisuals = mutableMapOf<String, PressVisual>()
    private val screenLocation = IntArray(2)
    private var testInput: InputState? = null
    private var testRouter: PointerRouter? = null
    private var dragId = MotionEvent.INVALID_POINTER_ID
    private var dragControl: String? = null
    private var dragOffset = Vec()
    private var dragStart = Vec()
    private var dragMoved = false
    private var snappedCenter: Vec? = null
    private var lastGridTick = -1L
    private var pinchId = MotionEvent.INVALID_POINTER_ID
    private var pinchDistance = 0f
    private var pinchSize = 0f
    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var frameNeeded = false
    private var centerFlashId: String? = null
    private var centerFlashUntil = 0L
    private var buttonSubtexts: List<ButtonSubtext>? = null

    private data class PressVisual(var active: Boolean, var since: Long)
    private data class MeasuredSubtext(val text: String, val fontSize: Float, val size: SubtextSize)
    private data class ButtonSubtext(val text: String, val bounds: LabelBounds, val size: Float, val color: Int)

    init {
        paint.textAlign = Paint.Align.CENTER
        isFocusable = false
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        buttonSubtexts = null
        exclusions()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) testRouter?.cancel()
        invalidate()
    }

    override fun onDetachedFromWindow() {
        if (mode == SurfaceMode.GAME) router?.cancel()
        testRouter?.cancel()
        super.onDetachedFromWindow()
    }

    private fun exclusions() {
        if (Build.VERSION.SDK_INT < 29 || width <= 0 || height <= 0) return
        if (mode != SurfaceMode.GAME) {
            systemGestureExclusionRects = emptyList()
            return
        }
        val band = (24 * density).toInt()
        val limit = (180 * density).toInt()
        systemGestureExclusionRects = profile?.controls.orEmpty().mapNotNull { control ->
            val b = control.bounds(width.toFloat(), height.toFloat())
            val nearLeft = b.x - b.radius < band
            val nearRight = b.x + b.radius > width - band
            if (control.hidden || (!nearLeft && !nearRight)) null
            else Rect(if (nearLeft) 0 else width - band,
                (b.y - minOf(b.radius, limit / 2f)).toInt(),
                if (nearLeft) band else width, (b.y + minOf(b.radius, limit / 2f)).toInt())
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (gridDp > 0 && mode == SurfaceMode.EDIT) drawGrid(canvas)
        val layout = profile ?: return
        val now = SystemClock.uptimeMillis()
        val playingInput = if (mode == SurfaceMode.TEST) testInput else if (mode == SurfaceMode.GAME) input else null
        val playingRouter = if (mode == SurfaceMode.TEST) testRouter else if (mode == SurfaceMode.GAME) router else null
        val held = playingInput?.heldButtons ?: 0
        if (showMouseAim && layout.mouseAim.side != AimSide.OFF) {
            drawAimArea(canvas, layout.mouseAim.side, playingRouter?.aiming == true)
        }
        frameNeeded = false
        for (control in layout.controls) {
            if (control.hidden && mode != SurfaceMode.EDIT) continue
            val bounds = control.bounds(width.toFloat(), height.toFloat())
            val raw = playingInput?.physical(control.id)
            val origin = if (raw != null && control.stick.floating) playingRouter?.origin(control.id) else null
            if (origin != null) getLocationOnScreen(screenLocation)
            val drawX = if (origin == null) bounds.x else origin.x - screenLocation[0]
            val drawY = if (origin == null) bounds.y else origin.y - screenLocation[1]
            val binding = control.desktopBinding
            val pressed = raw != null || when (control.kind) {
                ControlKind.BUTTON -> when {
                    binding != null -> playingInput?.desktop?.buttons?.holds(binding) == true
                    control.tapToHold -> playingInput?.isLatched(control) == true
                    control.macro != null -> playingRouter?.isHeld(control.id) == true
                    else -> held and control.button.bit != 0
                }
                ControlKind.DPAD -> held and DPAD_MASK != 0
                ControlKind.THUMB_REST -> playingRouter?.isHeld(control.id) == true
                else -> false
            }
            val fade = pressedAmount(control, pressed, now)
            val opacity = if (control.hidden) .22f else control.opacity
            val layer = if (opacity < .99f) canvas.saveLayerAlpha(
                drawX - bounds.radius * 2f, drawY - bounds.radius * 2f,
                drawX + bounds.radius * 2f, drawY + bounds.radius * 2f, (opacity * 255).toInt(),
            ) else -1
            when (control.kind) {
                ControlKind.BUTTON -> drawButton(canvas, bounds, control, layout, fade)
                ControlKind.THUMB_REST -> drawThumbRest(canvas, bounds, control, fade)
                ControlKind.STICK -> drawStick(canvas, bounds, control, raw, drawX, drawY, fade)
                ControlKind.DPAD -> drawDpad(canvas, bounds, control, held)
            }
            if (layer >= 0) canvas.restoreToCount(layer)
            if (guideHighlight == control.id || (this.selected == control.id && mode == SurfaceMode.EDIT)) {
                circle(canvas, bounds.x, bounds.y, bounds.radius + 4 * density, ACCENT, 1.5f * density)
            }
            if (raw != null && control.id == centerFlashId && now < centerFlashUntil) {
                val alpha = if (animate) ((centerFlashUntil - now) * 255 / 160).toInt().coerceIn(45, 255) else 220
                circle(canvas, drawX, drawY, bounds.radius * .40f,
                    (ACCENT and 0x00ffffff) or (alpha shl 24), 2f * density)
                if (animate) frameNeeded = true
            }
        }
        val subtexts = buttonSubtexts ?: layoutButtonSubtexts(layout).also { buttonSubtexts = it }
        for (label in subtexts) {
            text(canvas, label.text, label.bounds.centerX, label.bounds.centerY, label.size, label.color, Float.POSITIVE_INFINITY)
        }
        if (frameNeeded) postInvalidateOnAnimation()
    }

    private fun layoutButtonSubtexts(layout: Profile): List<ButtonSubtext> {
        if (layout.controls.none { it.kind == ControlKind.BUTTON && it.subtext.isNotBlank() }) return emptyList()
        val inset = density
        val area = LabelBounds(inset, inset, width - inset, height - inset)
        val maxTextWidth = minOf(width * .32f, 160 * density)
        if (maxTextWidth <= 0f) return emptyList()
        val controls = layout.controls.filter { !it.hidden || mode == SurfaceMode.EDIT }
        val footprints = controls.associateWith { control ->
            val b = control.bounds(width.toFloat(), height.toFloat())
            val wide = control.kind == ControlKind.BUTTON && control.buttonLabel(layout.labels).length > 2
            val halfWidth = (if (wide) b.wideButtonHalfWidth else b.radius * .90f) + density * .5f
            val halfHeight = (if (wide) b.wideButtonHalfHeight else b.radius * .90f) + density * .5f
            val shadow = if (control.kind == ControlKind.BUTTON) b.radius * .045f else 0f
            LabelBounds(b.x - halfWidth, b.y - halfHeight, b.x + halfWidth, b.y + halfHeight + shadow)
        }
        val occupied = footprints.values.toMutableList()
        labelPaint.typeface = monospace
        for (control in controls) {
            if ((control.kind != ControlKind.STICK && control.kind != ControlKind.DPAD) || control.label.isBlank()) continue
            val b = control.bounds(width.toFloat(), height.toFloat())
            if (b.radius < 17 * density) continue
            labelPaint.textSize = captionSize(b)
            val halfWidth = minOf(labelPaint.measureText(control.label), b.radius * 2.25f) / 2f
            val halfHeight = (labelPaint.descent() - labelPaint.ascent()) / 2f
            occupied += LabelBounds.centered(b.x, captionY(b, labelPaint.textSize), halfWidth, halfHeight)
        }

        labelPaint.typeface = caps
        val gap = 2.5f * density
        val smallest = 9f * density
        return buildList {
            for (control in controls) {
                if (control.kind != ControlKind.BUTTON || control.subtext.isBlank()) continue
                val preferred = (control.bounds(width.toFloat(), height.toFloat()).radius * .24f)
                    .coerceIn(smallest, 13f * density)
                val choices = listOf(preferred, smallest).distinct().mapNotNull { size ->
                    labelPaint.textSize = size
                    val text = TextUtils.ellipsize(control.subtext.trim(), labelPaint, maxTextWidth, TextUtils.TruncateAt.END)
                        .toString()
                    if (text.isEmpty()) null else MeasuredSubtext(text, size,
                        SubtextSize(labelPaint.measureText(text) + 2f * density, labelPaint.descent() - labelPaint.ascent()))
                }
                val slot = placeButtonSubtext(footprints.getValue(control), area, choices.map { it.size }, gap, occupied)
                    ?: continue
                val text = choices[slot.sizeIndex]
                occupied += slot.bounds
                add(ButtonSubtext(text.text, slot.bounds, text.fontSize,
                    if (control.hidden) blend(MUTED, Color.BLACK, .55f) else MUTED))
            }
        }
    }

    private fun drawAimArea(canvas: Canvas, side: AimSide, active: Boolean) {
        val half = width / 2f
        val inset = 4f * density
        val x = if (side == AimSide.LEFT) half / 2f else half * 1.5f
        val color = blend(EDGE, ACCENT, if (active) .62f else .22f)
        val midY = height / 2f
        roundRect(canvas, x, midY, (half / 2f - inset).coerceAtLeast(0f),
            (midY - inset).coerceAtLeast(0f), 10f * density, color, density)
        if (mode == SurfaceMode.EDIT) {
            text(canvas, "Mouse aim", x, 15f * density, 10f * density, MUTED, half - inset * 2f)
        }
    }

    private fun pressedAmount(control: Control, pressed: Boolean, now: Long): Float {
        if (!animate || (mode != SurfaceMode.GAME && mode != SurfaceMode.TEST)) return if (pressed) 1f else 0f
        val previous = pressVisuals.getOrPut(control.id) { PressVisual(false, now - 120) }
        if (previous.active != pressed) {
            previous.active = pressed
            previous.since = now
        }
        if (pressed) return 1f
        val amount = (1f - (now - previous.since) / 95f).coerceIn(0f, 1f)
        if (amount > 0f) frameNeeded = true
        return amount
    }

    private fun drawGrid(canvas: Canvas) {
        paint.color = 0xff172128.toInt()
        paint.strokeWidth = density
        val step = gridDp * density
        val cx = width * .5f
        val cy = height * .5f
        var x = cx - ceil(cx / step) * step
        var y = cy - ceil(cy / step) * step
        while (x < width) {
            canvas.drawLine(x, 0f, x, height.toFloat(), paint)
            x += step
        }
        while (y < height) {
            canvas.drawLine(0f, y, width.toFloat(), y, paint)
            y += step
        }
        if (dragControl != null && dragMoved && pinchId == MotionEvent.INVALID_POINTER_ID) {
            snappedCenter?.let {
                paint.color = 0xff458481.toInt()
                canvas.drawLine(it.x, 0f, it.x, height.toFloat(), paint)
                canvas.drawLine(0f, it.y, width.toFloat(), it.y, paint)
            }
        }
    }

    private fun drawButton(canvas: Canvas, b: ControlBounds, c: Control, profile: Profile, fade: Float) {
        val r = b.radius
        val label = c.buttonLabel(profile.labels)
        val compact = label.length <= 2
        val visualRadius = r * (.90f - fade * .065f)
        val horizontal = if (compact) visualRadius else b.wideButtonHalfWidth
        val vertical = if (compact) visualRadius else b.wideButtonHalfHeight - r * fade * .04f
        val corner = vertical * if (compact) 1f else .48f
        roundRect(canvas, b.x, b.y + r * .045f, horizontal, vertical, corner, 0xff070b0e.toInt())
        val fill = blend(c.color, 0xff63bab5.toInt(), fade)
        roundRect(canvas, b.x, b.y, horizontal, vertical, corner, fill)
        roundRect(canvas, b.x, b.y, horizontal, vertical, corner, blend(EDGE, ACCENT, fade), density)
        val ink = if (Color.luminance(fill) > .21f) 0xff092226.toInt() else TEXT
        val volume = when (c.volumeKeys.size) {
            0 -> null
            1 -> c.volumeKeys.first().badge
            else -> "Vol ±"
        }
        if (volume == null) {
            text(canvas, label, b.x, b.y, r * if (compact) .73f else .42f, ink, horizontal * 1.72f)
        } else {
            text(canvas, label, b.x, b.y - vertical * .23f, r * if (compact) .57f else .40f, ink, horizontal * 1.62f)
            text(canvas, volume, b.x, b.y + vertical * .42f, r * .24f, ink, horizontal * 1.48f)
        }
    }

    private fun drawThumbRest(canvas: Canvas, b: ControlBounds, control: Control, fade: Float) {
        val radius = b.radius * (.90f - fade * .035f)
        circle(canvas, b.x, b.y, radius, blend(control.color, ACCENT, fade * .18f))
        circle(canvas, b.x, b.y, radius, blend(EDGE, ACCENT, fade * .55f), density)
        if (control.label.isBlank()) {
            for (dot in -1..1) {
                circle(canvas, b.x + dot * radius * .22f, b.y, radius * .05f, blend(EDGE, ACCENT, .42f))
            }
        } else {
            text(canvas, control.label, b.x, b.y, radius * .42f, TEXT, radius * 1.65f)
        }
    }

    private fun drawStick(canvas: Canvas, b: ControlBounds, c: Control, raw: Vec?, x: Float, y: Float, fade: Float) {
        val r = b.radius * .90f
        circle(canvas, x, y, r, 0xff0b1015.toInt())
        circle(canvas, x, y, r, blend(EDGE, ACCENT, fade * .66f), density)
        circle(canvas, x, y, r * .73f, 0xff1e2b35.toInt(), density)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = density
        paint.color = 0xff445460.toInt()
        for (direction in -1..1 step 2) {
            canvas.drawLine(x + r * .78f * direction, y, x + r * .91f * direction, y, paint)
            canvas.drawLine(x, y + r * .78f * direction, x, y + r * .91f * direction, paint)
        }
        paint.style = Paint.Style.FILL
        val length = maxOf(1f, hypot(raw?.x ?: 0f, raw?.y ?: 0f))
        val nx = x + (raw?.x ?: 0f) / length * r * .66f
        val ny = y - (raw?.y ?: 0f) / length * r * .66f
        val cap = r * .36f
        circle(canvas, nx, ny + r * .055f, cap, 0xff050709.toInt())
        circle(canvas, nx, ny, cap, blend(c.color, 0xff527e7c.toInt(), fade))
        circle(canvas, nx, ny, cap, blend(0xff435560.toInt(), ACCENT, fade), density)
        circle(canvas, nx, ny, cap * .72f, 0xff93a8b2.toInt(), density * .65f)
        circle(canvas, nx, ny, r * .047f, blend(0xff93a8b2.toInt(), ACCENT, fade))
        drawControlLabel(canvas, b, c.label)
    }

    private fun drawDpad(canvas: Canvas, b: ControlBounds, c: Control, mask: Int) {
        val r = b.radius
        circle(canvas, b.x, b.y, r * .90f, 0xff0b1015.toInt())
        circle(canvas, b.x, b.y, r * .90f, EDGE, density)
        roundRect(canvas, b.x, b.y, r * .77f, r * .27f, r * .12f, c.color)
        roundRect(canvas, b.x, b.y, r * .27f, r * .77f, r * .12f, c.color)
        for ((button, position) in DIRECTIONS) {
            val x = b.x + position.x * r * .50f
            val y = b.y + position.y * r * .50f
            val pressed = mask and button.bit != 0
            if (pressed) roundRect(canvas, x, y, r * .24f, r * .24f, r * .09f, 0xff63bab5.toInt())
            text(canvas, button.label(dev.droidoller.core.Labels.NINTENDO), x, y, r * .27f,
                if (pressed) 0xff092226.toInt() else TEXT, r * .42f)
        }
        circle(canvas, b.x, b.y, r * .10f, EDGE, density)
        drawControlLabel(canvas, b, c.label)
    }

    private fun drawControlLabel(canvas: Canvas, b: ControlBounds, label: String) {
        if (label.isBlank() || b.radius < 17 * density) return
        val size = captionSize(b)
        text(canvas, label, b.x, captionY(b, size), size, MUTED, b.radius * 2.25f, true)
    }

    private fun captionSize(b: ControlBounds) = maxOf(10 * density, b.radius * .23f)

    private fun captionY(b: ControlBounds, size: Float) =
        (b.y + b.radius + size * .20f).coerceAtMost(height - size * .60f)

    private fun circle(canvas: Canvas, x: Float, y: Float, r: Float, color: Int, stroke: Float = 0f) {
        style(color, stroke)
        canvas.drawCircle(x, y, r, paint)
    }

    private fun roundRect(canvas: Canvas, x: Float, y: Float, w: Float, h: Float, rounding: Float,
        color: Int, stroke: Float = 0f) {
        rect.set(x - w, y - h, x + w, y + h)
        style(color, stroke)
        canvas.drawRoundRect(rect, rounding, rounding, paint)
    }

    private fun style(color: Int, stroke: Float) {
        paint.color = color
        paint.style = if (stroke == 0f) Paint.Style.FILL else Paint.Style.STROKE
        paint.strokeWidth = stroke
    }

    private fun text(canvas: Canvas, label: String, x: Float, y: Float, size: Float, color: Int,
        maxWidth: Float, mono: Boolean = false) {
        style(color, 0f)
        paint.typeface = if (mono) monospace else caps
        paint.textSize = size
        val width = paint.measureText(label)
        if (width > maxWidth) paint.textSize = size * maxWidth / width
        canvas.drawText(label, x, y - (paint.ascent() + paint.descent()) / 2f, paint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (mode == SurfaceMode.PREVIEW) return false
        val index = event.actionIndex
        val id = event.getPointerId(index)
        val x = event.getX(index)
        val y = event.getY(index)
        if (mode == SurfaceMode.EDIT) return edit(event, id, x, y)
        if (mode == SurfaceMode.TEST && testInput == null) createTestInput(profile ?: return false)
        val inputRouter = (if (mode == SurfaceMode.TEST) testRouter else router) ?: return false
        val inputState = (if (mode == SurfaceMode.TEST) testInput else input) ?: return false
        inputRouter.resize(width.toFloat(), height.toFloat())
        val action = event.actionMasked
        if (mode == SurfaceMode.GAME && action == MotionEvent.ACTION_DOWN) requestUnbufferedDispatch(event)
        // The View can move during a gesture. All pointers share its coordinate translation.
        val offsetX = event.rawX - event.x
        val offsetY = event.rawY - event.y
        var pressed: Control? = null
        inputRouter.stickFeedback = stickFeedback
        inputState.frame(if (measureInput && event.actionMasked != MotionEvent.ACTION_CANCEL) event.eventTime else -1) {
            if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_POINTER_DOWN ||
                action == MotionEvent.ACTION_POINTER_UP) {
                for (i in 0 until event.pointerCount) {
                    if (action != MotionEvent.ACTION_MOVE && i == index) continue
                    val entered = inputRouter.move(event.getPointerId(i), event.getX(i), event.getY(i),
                        event.getPressure(i), offsetX, offsetY)
                    if (entered != null) pressed = entered
                }
            }
            when (action) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN ->
                    pressed = inputRouter.down(id, x, y, event.getPressure(index), width.toFloat(), height.toFloat(),
                        offsetX, offsetY) ?: pressed
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                    if (Build.VERSION.SDK_INT >= 33 && event.flags and MotionEvent.FLAG_CANCELED != 0) {
                        inputRouter.cancelPointer(id)
                    } else {
                        if (inputRouter.isAiming(id)) inputRouter.move(id, x, y, event.getPressure(index), offsetX, offsetY)
                        inputRouter.up(id)
                    }
                }
                MotionEvent.ACTION_CANCEL -> inputRouter.cancelTouches()
            }
        }
        if (mode == SurfaceMode.TEST && action == MotionEvent.ACTION_DOWN && inputRouter.isTracking(id)) {
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        pressed?.takeIf { it.kind != ControlKind.DPAD || inputState.heldButtons and DPAD_MASK != 0 }?.let(onPress)
        inputRouter.takeStickCue()?.let { feedback ->
            if (feedback.cue == StickCue.CENTER && stickFeedback?.visualCenter == true) {
                centerFlashId = feedback.controlId
                centerFlashUntil = SystemClock.uptimeMillis() + 160
                if (!animate) postInvalidateDelayed(160)
            }
            onStickCue(feedback.cue)
        }
        if (action == MotionEvent.ACTION_UP) performClick()
        postInvalidateOnAnimation()
        return true
    }

    private fun createTestInput(profile: Profile) {
        val state = InputState(profile)
        testInput = state
        testRouter = PointerRouter(state) { delay, action ->
            val task = Runnable {
                action()
                postInvalidateOnAnimation()
            }
            postDelayed(task, delay)
            val cancel: () -> Unit = { removeCallbacks(task) }
            cancel
        }
    }

    private fun edit(event: MotionEvent, id: Int, x: Float, y: Float): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hit = profile?.controls?.asReversed()?.firstOrNull {
                    it.bounds(width.toFloat(), height.toFloat()).contains(x, y, it.wideButton)
                }
                dragControl = hit?.id
                dragId = if (hit != null) id else MotionEvent.INVALID_POINTER_ID
                pinchId = MotionEvent.INVALID_POINTER_ID
                dragStart = Vec(x, y)
                dragMoved = false
                snappedCenter = null
                onSelect(dragControl)
                if (hit != null) {
                    val bounds = hit.bounds(width.toFloat(), height.toFloat())
                    dragOffset = Vec(x - bounds.x, y - bounds.y)
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                val first = event.findPointerIndex(dragId)
                val selected = profile?.controls?.firstOrNull { it.id == dragControl }
                if (first >= 0 && selected != null && pinchId == MotionEvent.INVALID_POINTER_ID) {
                    pinchDistance = hypot(x - event.getX(first), y - event.getY(first)).coerceAtLeast(touchSlop)
                    pinchSize = selected.size
                    pinchId = id
                    dragMoved = true
                }
            }
            MotionEvent.ACTION_MOVE -> updateEditorGesture(event)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                val cancelled = event.actionMasked == MotionEvent.ACTION_CANCEL ||
                    (Build.VERSION.SDK_INT >= 33 && event.flags and MotionEvent.FLAG_CANCELED != 0)
                if (id == dragId || id == pinchId || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                    if (!cancelled) updateEditorGesture(event)
                    onDragEnd(cancelled)
                    dragId = MotionEvent.INVALID_POINTER_ID
                    pinchId = MotionEvent.INVALID_POINTER_ID
                    dragControl = null
                    snappedCenter = null
                    invalidate()
                    if (!cancelled) performClick()
                }
            }
        }
        return true
    }

    private fun updateEditorGesture(event: MotionEvent) {
        val control = dragControl ?: return
        val first = event.findPointerIndex(dragId)
        if (first < 0) return
        val x = event.getX(first)
        val y = event.getY(first)
        val second = event.findPointerIndex(pinchId)
        if (second >= 0) {
            val distance = hypot(x - event.getX(second), y - event.getY(second))
            onResize(control, (pinchSize * distance / pinchDistance).coerceIn(.035f, .28f))
        } else if (dragMoved || hypot(x - dragStart.x, y - dragStart.y) >= touchSlop) {
            dragMoved = true
            moveControl(control, x - dragOffset.x, y - dragOffset.y)
        }
    }

    private fun moveControl(id: String, x: Float, y: Float) {
        val control = profile?.controls?.firstOrNull { it.id == id } ?: return
        val bounds = control.bounds(width.toFloat(), height.toFloat())
        val step = gridDp * density
        val center = Vec(snapControlCenter(x, width.toFloat(), bounds.radius, step),
            snapControlCenter(y, height.toFloat(), bounds.radius, step))
        if (step > 0f && center != snappedCenter) {
            snappedCenter = center
            val now = SystemClock.uptimeMillis()
            if (gridHaptics && now - lastGridTick >= 35) {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                lastGridTick = now
            }
        }
        onMove(id, center.x / width, center.y / height)
        invalidate()
    }

    override fun performClick(): Boolean = super.performClick()

    companion object {
        private val ACCENT = 0xff80dfdc.toInt()
        private val EDGE = 0xff31424d.toInt()
        private val TEXT = 0xffe7f2f4.toInt()
        private val MUTED = 0xffb3c7ce.toInt()
        private val DIRECTIONS = listOf(Button.LEFT to Vec(-1f, 0f), Button.RIGHT to Vec(1f, 0f),
            Button.UP to Vec(0f, -1f), Button.DOWN to Vec(0f, 1f))
        private val DPAD_MASK = DIRECTIONS.fold(0) { mask, pair -> mask or pair.first.bit }

        private fun blend(from: Int, to: Int, fraction: Float): Int {
            if (fraction == 0f) return from
            val inv = 1f - fraction
            return Color.rgb((Color.red(from) * inv + Color.red(to) * fraction).toInt(),
                (Color.green(from) * inv + Color.green(to) * fraction).toInt(),
                (Color.blue(from) * inv + Color.blue(to) * fraction).toInt())
        }
    }
}
