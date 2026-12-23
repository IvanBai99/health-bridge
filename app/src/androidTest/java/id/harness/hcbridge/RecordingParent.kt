package id.harness.hcbridge
import android.content.Context
import android.view.MotionEvent
import android.widget.FrameLayout
class RecordingParent(context: Context) : FrameLayout(context) {
    var calls = 0
        private set
    var lastDisallow = false
        private set

    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        calls++
        lastDisallow = disallowIntercept
        super.requestDisallowInterceptTouchEvent(disallowIntercept)
    }

    fun reset() {
        calls = 0
        lastDisallow = false
    }

    fun event(action: Int, x: Float, y: Float): MotionEvent {
        val t = android.os.SystemClock.uptimeMillis()
        return MotionEvent.obtain(t, t, action, x, y, 0)
    }
}
