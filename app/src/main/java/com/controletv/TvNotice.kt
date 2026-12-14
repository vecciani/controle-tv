package com.controletv

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.RingtoneManager
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

/**
 * Avisos por cima de qualquer app (Netflix, Stremio, jogos): um cartão de vidro que desliza no
 * canto de cima da tela e some sozinho. Desenhado pelo serviço de acessibilidade ([HomeWatcher]),
 * que pode pôr janelas por cima de tudo sem pedir outra permissão. Sem o serviço, vira um toast.
 * Um aviso de cada vez; os outros esperam na fila.
 */
object TvNotice {
    data class Notice(val title: String, val text: String, val kind: String, val seconds: Int, val sound: Boolean)

    private val main = Handler(Looper.getMainLooper())
    private val pending = ArrayDeque<Notice>()
    private var showing: View? = null
    private val SMOOTH = PathInterpolator(0.2f, 0.85f, 0.25f, 1f)

    /** kind: "message", "music", "timer" ou "bell" (escolhe o ícone). */
    fun show(context: Context, title: String, text: String, kind: String = "message", seconds: Int = 8, sound: Boolean = false) {
        val n = Notice(title.trim().take(60), text.trim().take(200), kind, seconds.coerceIn(3, 60), sound)
        if (n.title.isEmpty() && n.text.isEmpty()) return
        main.post {
            pending.addLast(n)
            if (showing == null) next(context.applicationContext)
        }
    }

    private fun next(context: Context) {
        val n = pending.removeFirstOrNull() ?: return
        if (n.sound) runCatching {
            RingtoneManager.getRingtone(context, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))?.play()
        }
        val service = HomeWatcher.instance
        if (service == null) {
            Toast.makeText(context, listOf(n.title, n.text).filter { it.isNotEmpty() }.joinToString(": "), Toast.LENGTH_LONG).show()
            main.postDelayed({ next(context) }, 3_500)
            return
        }
        val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val unit = service.resources.displayMetrics.widthPixels / 100f
        fun u(p: Float) = (unit * p).toInt()
        val card = build(service, n, ::u)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = u(2.5f)
            y = u(2.2f)
        }
        val added = runCatching { wm.addView(card, params) }.isSuccess
        if (!added) {
            Toast.makeText(context, "${n.title}: ${n.text}", Toast.LENGTH_LONG).show()
            main.postDelayed({ next(context) }, 3_500)
            return
        }
        showing = card
        card.alpha = 0f
        card.translationX = u(6f).toFloat()
        card.scaleX = 0.96f
        card.scaleY = 0.96f
        card.animate().alpha(1f).translationX(0f).scaleX(1f).scaleY(1f).setDuration(480).setInterpolator(SMOOTH).start()
        main.postDelayed({
            card.animate().alpha(0f).translationX(u(4f).toFloat()).setDuration(380).setInterpolator(SMOOTH).withEndAction {
                runCatching { wm.removeView(card) }
                showing = null
                main.postDelayed({ next(context) }, 250)
            }.start()
        }, n.seconds * 1000L)
    }

    private fun build(context: Context, n: Notice, u: (Float) -> Int): View {
        val inter = runCatching { Typeface.createFromAsset(context.assets, "fonts/inter_semibold.ttf") }.getOrNull()
        val interBold = runCatching { Typeface.createFromAsset(context.assets, "fonts/inter_bold.ttf") }.getOrNull()
        val px = context.resources.displayMetrics.scaledDensity
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(u(1.1f), u(1.0f), u(1.8f), u(1.0f))
            // Vidro sem blur (Android 9): camadas de luz sobre o grafite
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xF0303038.toInt(), 0xF01C1C22.toInt())).apply {
                cornerRadius = u(1.6f).toFloat()
                setStroke(maxOf(1, u(0.07f)), 0x33FFFFFF)
            }
            elevation = u(1.5f).toFloat()
            addView(ImageView(context).apply {
                setImageResource(when (n.kind) {
                    "music" -> R.drawable.ic_m_music
                    "timer" -> R.drawable.ic_t_timer
                    "bell" -> R.drawable.ic_n_bell
                    else -> R.drawable.ic_n_message
                })
                imageTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
                setPadding(u(0.75f), u(0.75f), u(0.75f), u(0.75f))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0x26FFFFFF)
                }
            }, LinearLayout.LayoutParams(u(3.6f), u(3.6f)).apply { rightMargin = u(1.1f) })
            val texts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            if (n.title.isNotEmpty()) texts.addView(TextView(context).apply {
                text = n.title
                typeface = interBold ?: Typeface.DEFAULT_BOLD
                textSize = unitSp(u, px, 1.15f)
                setTextColor(0xFFF5F5F7.toInt())
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = u(27f)
            })
            if (n.text.isNotEmpty()) texts.addView(TextView(context).apply {
                text = n.text
                typeface = inter ?: Typeface.DEFAULT
                textSize = unitSp(u, px, if (n.title.isEmpty()) 1.15f else 0.95f)
                setTextColor(if (n.title.isEmpty()) 0xFFF5F5F7.toInt() else 0xCCF5F5F7.toInt())
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = u(27f)
            })
            texts.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            addView(texts)
        }
    }

    private fun unitSp(u: (Float) -> Int, scaledDensity: Float, percent: Float) = u(percent) / scaledDensity
}

/** Timers pelo celular ("avise em 10 min: pizza no forno"): o aviso aparece na TV, com som. */
object TvTimers {
    data class Timer(val id: Long, val label: String, val endsAt: Long)

    private val main = Handler(Looper.getMainLooper())
    private val timers = ArrayList<Timer>()
    private var nextId = 1L

    fun add(context: Context, minutes: Double, label: String): Timer {
        if (minutes <= 0 || minutes > 24 * 60) throw IllegalArgumentException("Tempo inválido")
        val t = Timer(nextId++, label.trim().take(60).ifEmpty { "Timer" }, System.currentTimeMillis() + (minutes * 60_000).toLong())
        synchronized(timers) { timers += t }
        val app = context.applicationContext
        main.postDelayed({
            val still = synchronized(timers) { timers.remove(t) }
            if (still) TvNotice.show(app, "Acabou o tempo", t.label, "timer", seconds = 25, sound = true)
        }, t.endsAt - System.currentTimeMillis())
        TvNotice.show(app, "Timer ligado", "${t.label} · ${label(minutes)}", "timer", seconds = 5)
        return t
    }

    fun cancel(id: Long) = synchronized(timers) { timers.removeAll { it.id == id } }

    fun json(): JSONArray = JSONArray(synchronized(timers) { timers.toList() }.map {
        JSONObject().put("id", it.id).put("label", it.label).put("endsAt", it.endsAt)
            .put("left", (it.endsAt - System.currentTimeMillis()).coerceAtLeast(0))
    })

    private fun label(minutes: Double): String {
        val m = minutes.toLong()
        return when {
            m >= 60 && m % 60 == 0L -> "${m / 60} h"
            m >= 60 -> "${m / 60} h ${m % 60} min"
            m >= 1 -> "$m min"
            else -> "${(minutes * 60).toLong()} s"
        }
    }
}
