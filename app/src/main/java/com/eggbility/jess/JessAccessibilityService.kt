package com.eggbility.jess

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Reads the screen accessibility tree and performs taps, long-presses, typing,
 * scrolling and global actions (back / home / recents) for the assistant.
 *
 * Action methods may block briefly while a gesture completes. Call them from a
 * background thread, not from the main thread.
 */
class JessAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: JessAccessibilityService? = null
            private set

        fun isConnected(): Boolean = instance != null
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var hudView: TextView? = null
    private val hideHud = Runnable {
        try {
            hudView?.visibility = View.GONE
        } catch (e: Exception) {
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        removeHud()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        removeHud()
        super.onDestroy()
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Screen is read on demand, not on every event.
    }

    private fun root(): AccessibilityNodeInfo? = try {
        rootInActiveWindow
    } catch (e: Exception) {
        null
    }

    fun currentPackage(): String = try {
        root()?.packageName?.toString() ?: ""
    } catch (e: Exception) {
        ""
    }

    /** Short text summary of the visible screen for the model. */
    fun describeScreen(): Pair<String, List<String>> {
        val r = root() ?: return "" to emptyList()
        val out = ArrayList<String>()
        try {
            collectLines(r, out, 0)
        } catch (e: Exception) {
        }
        return currentPackage() to out.take(50)
    }

    private fun collectLines(n: AccessibilityNodeInfo?, out: MutableList<String>, depth: Int) {
        if (n == null || out.size > 120 || depth > 30) return
        val pass = try {
            n.isPassword
        } catch (e: Exception) {
            false
        }
        val text = if (pass) "\u2022\u2022\u2022\u2022" else n.text?.toString()?.trim().orEmpty()
        val desc = n.contentDescription?.toString()?.trim().orEmpty()
        val hint = try {
            n.hintText?.toString()?.trim().orEmpty()
        } catch (e: Exception) {
            ""
        }
        val label = listOf(text, desc, hint).filter { it.isNotEmpty() }.distinct().joinToString(" / ")
        val flags = ArrayList<String>()
        if (n.isClickable) flags.add("clickable")
        if (n.isLongClickable) flags.add("long-click")
        if (n.isEditable) flags.add("editable")
        if (n.isFocused) flags.add("focused")
        if (n.isCheckable) flags.add(if (n.isChecked) "checked" else "unchecked")
        if (label.isNotEmpty()) {
            out.add("- " + label + if (flags.isEmpty()) "" else " [" + flags.joinToString(",") + "]")
        }
        for (i in 0 until n.childCount) {
            collectLines(n.getChild(i), out, depth + 1)
        }
    }

    private fun allNodes(): List<AccessibilityNodeInfo> {
        val r = root() ?: return emptyList()
        val out = ArrayList<AccessibilityNodeInfo>()
        try {
            collectNodes(r, out, 0)
        } catch (e: Exception) {
        }
        return out
    }

    private fun collectNodes(n: AccessibilityNodeInfo?, out: MutableList<AccessibilityNodeInfo>, depth: Int) {
        if (n == null || out.size > 400 || depth > 35) return
        out.add(n)
        for (i in 0 until n.childCount) {
            collectNodes(n.getChild(i), out, depth + 1)
        }
    }

    private fun labelsOf(n: AccessibilityNodeInfo): List<String> {
        val list = ArrayList<String>()
        n.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { list.add(it) }
        n.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { list.add(it) }
        try {
            n.hintText?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { list.add(it) }
        } catch (e: Exception) {
        }
        return list
    }

    private fun screenRect(): Rect {
        val dm = resources.displayMetrics
        return Rect(0, 0, dm.widthPixels, dm.heightPixels)
    }

    private fun visibleRect(n: AccessibilityNodeInfo): Rect? {
        val r = Rect()
        val ok = try {
            n.getBoundsInScreen(r)
            true
        } catch (e: Exception) {
            false
        }
        if (!ok || r.width() <= 0 || r.height() <= 0) return null
        if (!Rect.intersects(screenRect(), r)) return null
        return r
    }

    private fun isVisibleOnScreen(n: AccessibilityNodeInfo): Boolean {
        val visible = try {
            n.isVisibleToUser
        } catch (e: Exception) {
            true
        }
        if (!visible) return false
        return visibleRect(n) != null
    }

    /** Best visible matching node: exact label beats partial, clickable beats not clickable. */
    fun findNode(query: String): AccessibilityNodeInfo? {
        val q = query.lowercase().trim()
        if (q.isEmpty()) return null
        var best: AccessibilityNodeInfo? = null
        var bestScore = Int.MAX_VALUE
        for (n in allNodes()) {
            if (!isVisibleOnScreen(n)) continue
            val rect = visibleRect(n) ?: continue
            for (l in labelsOf(n)) {
                val low = l.lowercase().trim()
                val base = when {
                    low == q -> 1
                    low.startsWith(q) -> 2
                    low.contains(q) -> 3
                    q.length >= 5 && low.length >= 5 && low.contains(q.take(5)) -> 4
                    else -> 0
                }
                if (base == 0) continue
                val clickable = clickableTarget(n).isClickable
                // Prefer clickable targets, then higher on screen.
                val score = base * 100 + (if (clickable) 0 else 20) + (rect.top / 200).coerceIn(0, 19)
                if (score < bestScore) {
                    bestScore = score
                    best = n
                }
            }
        }
        return best
    }

    private fun clickableTarget(n: AccessibilityNodeInfo): AccessibilityNodeInfo {
        var cur: AccessibilityNodeInfo? = n
        var depth = 0
        while (cur != null && depth < 6) {
            if (cur.isClickable) return cur
            cur = cur.parent
            depth++
        }
        return n
    }

    /** Dispatches a tap or long-press and waits for the gesture result callback. */
    private fun gestureAt(x: Float, y: Float, durationMs: Long): Boolean {
        val latch = CountDownLatch(1)
        val completed = AtomicBoolean(false)
        val posted = mainHandler.post {
            try {
                val path = Path()
                path.moveTo(x, y)
                val stroke = GestureDescription.StrokeDescription(path, 0, durationMs)
                val gesture = GestureDescription.Builder().addStroke(stroke).build()
                val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        completed.set(true)
                        latch.countDown()
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        latch.countDown()
                    }
                }, null)
                if (!dispatched) latch.countDown()
            } catch (e: Exception) {
                latch.countDown()
            }
        }
        if (!posted) return false
        return try {
            latch.await(1200, TimeUnit.MILLISECONDS)
            completed.get()
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    fun clickByText(query: String): Boolean {
        val node = findNode(query) ?: return false
        return clickNode(node)
    }

    private fun clickNode(node: AccessibilityNodeInfo): Boolean {
        val target = clickableTarget(node)
        val ok = try {
            target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        } catch (e: Exception) {
            false
        }
        if (ok) return true
        val r = visibleRect(target) ?: return false
        return gestureAt(r.exactCenterX(), r.exactCenterY(), 60)
    }

    fun longPressByText(query: String): Boolean {
        val node = findNode(query) ?: return false
        return longPressNode(node)
    }

    private fun longPressNode(node: AccessibilityNodeInfo): Boolean {
        val target = clickableTarget(node)
        val ok = try {
            target.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)
        } catch (e: Exception) {
            false
        }
        if (ok) return true
        val r = visibleRect(target) ?: return false
        return gestureAt(r.exactCenterX(), r.exactCenterY(), 750)
    }

    /**
     * Adds text to the focused (or first visible) editable field. If the field already has
     * text, the new text is appended at the end. Returns true only after the text is verified.
     */
    fun typeText(text: String): Boolean {
        val r = root() ?: return false
        val editable = findEditable(r, requireFocused = true)
            ?: findEditable(r, requireFocused = false)
            ?: return false
        if (!isVisibleOnScreen(editable)) return false
        return try {
            val existing = editable.text?.toString().orEmpty()
            val combined = if (existing.isEmpty()) text else existing + text
            editable.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            val args = Bundle()
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, combined)
            val ok = editable.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            if (!ok) return false
            val now = root()
            val check = findEditable(now, requireFocused = true) ?: findEditable(now, requireFocused = false)
            val got = check?.text?.toString().orEmpty()
            got == combined || (text.isNotEmpty() && got.contains(text))
        } catch (e: Exception) {
            false
        }
    }

    private fun findEditable(n: AccessibilityNodeInfo?, requireFocused: Boolean): AccessibilityNodeInfo? {
        if (n == null) return null
        if (n.isEditable && (!requireFocused || n.isFocused) && isVisibleOnScreen(n)) return n
        for (i in 0 until n.childCount) {
            val found = findEditable(n.getChild(i), requireFocused)
            if (found != null) return found
        }
        return null
    }

    fun scroll(forward: Boolean): Boolean {
        val r = root() ?: return false
        val target = findScrollable(r) ?: r
        return try {
            target.performAction(
                if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            )
        } catch (e: Exception) {
            false
        }
    }

    private fun findScrollable(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (n == null) return null
        if (n.isScrollable) return n
        for (i in 0 until n.childCount) {
            val found = findScrollable(n.getChild(i))
            if (found != null) return found
        }
        return null
    }

    fun globalBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun globalHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)
    fun globalRecents(): Boolean = performGlobalAction(GLOBAL_ACTION_RECENTS)

    /** Small step label shown on screen while Didi boi works in "watch" mode. */
    fun showHud(text: String) {
        mainHandler.post {
            try {
                if (hudView == null) {
                    val tv = TextView(this)
                    tv.setTextColor(Color.WHITE)
                    tv.setBackgroundColor(Color.parseColor("#DD111827"))
                    tv.textSize = 13f
                    val pad = dp(10)
                    tv.setPadding(pad, pad / 2, pad, pad / 2)
                    val wm = getSystemService(WINDOW_SERVICE) as WindowManager
                    val lp = WindowManager.LayoutParams(
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        WindowManager.LayoutParams.WRAP_CONTENT,
                        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                        PixelFormat.TRANSLUCENT
                    )
                    lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    lp.y = dp(120)
                    wm.addView(tv, lp)
                    hudView = tv
                }
                hudView?.text = "\u25B6 $text"
                hudView?.visibility = View.VISIBLE
                mainHandler.removeCallbacks(hideHud)
                mainHandler.postDelayed(hideHud, 1800)
            } catch (e: Exception) {
            }
        }
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun removeHud() {
        try {
            mainHandler.removeCallbacks(hideHud)
            hudView?.let {
                val wm = getSystemService(WINDOW_SERVICE) as WindowManager
                wm.removeView(it)
            }
        } catch (e: Exception) {
        }
        hudView = null
    }
}
