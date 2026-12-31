package vasyl.titles.overlay

import android.annotation.SuppressLint
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import vasyl.titles.AppPrefs
import vasyl.titles.NotificationListener
import vasyl.titles.R

/**
 * "Place on the screen": the editor of the caption's place, see [OverlayPlacementView]. It covers
 * the whole screen with the system bars hidden, and the title itself stays hidden meanwhile.
 */
class OverlayPlacementActivity : AppCompatActivity() {

    private lateinit var canvas: OverlayPlacementView

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        // At once, unless the system brought this screen back in a new process.
        AppPrefs.whenLoaded { if (!isDestroyed) showEditor() }
    }

    private fun showEditor() {
        setContentView(R.layout.activity_overlay_placement)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }

        canvas = findViewById(R.id.placement_canvas)
        val bar = findViewById<View>(R.id.placement_bar)
        canvas.onDoubleTapBeside = { bar.visibility = if (bar.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
        ViewCompat.setOnApplyWindowInsetsListener(bar) { view, insets ->
            val sides = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(sides.left, view.paddingTop, sides.right, sides.bottom)
            insets
        }

        repeatWhileHeld(findViewById(R.id.placement_left)) { canvas.step(-1, 0) }
        repeatWhileHeld(findViewById(R.id.placement_up)) { canvas.step(0, -1) }
        repeatWhileHeld(findViewById(R.id.placement_down)) { canvas.step(0, 1) }
        repeatWhileHeld(findViewById(R.id.placement_right)) { canvas.step(1, 0) }
        findViewById<View>(R.id.placement_default).setOnClickListener {
            OverlayStyle.resetPosition(this, AppPrefs.main(this))
            canvas.reload()
        }
        findViewById<View>(R.id.placement_confirm).setOnClickListener { finish() }
    }

    override fun onResume() {
        super.onResume()
        NotificationListener.setPlacementEditorOpen(true)
    }

    override fun onPause() {
        NotificationListener.setPlacementEditorOpen(false)
        super.onPause()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::canvas.isInitialized) canvas.post { canvas.reload() } // the other orientation has a place of its own
    }

    /** One pixel per press; held down, it goes on. */
    @SuppressLint("ClickableViewAccessibility") // the click itself stays a click
    private fun repeatWhileHeld(button: View, step: () -> Unit) {
        val again = object : Runnable {
            override fun run() {
                step()
                button.postDelayed(this, REPEAT_MS)
            }
        }
        button.setOnClickListener { step() }
        button.setOnLongClickListener {
            button.post(again)
            true
        }
        button.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                button.removeCallbacks(again)
            }
            false
        }
    }

    private companion object {
        val REPEAT_MS = (ViewConfiguration.getKeyRepeatDelay() / 2).toLong().coerceAtLeast(16L)
    }
}
