package com.ocr.extrator

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ScaleGestureDetector
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.exifinterface.media.ExifInterface
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/**
 * OCR-extrator: recebe uma imagem ("Abrir com" no gerenciador de arquivos, ou "Compartilhar"), a pessoa marca a zona
 * do texto, escolhe o idioma e toca em "Extrair texto". O texto reconhecido pode ser copiado para colar em outro aplicativo.
 * Reconhecimento feito no próprio aparelho (ML Kit, modelos dentro do aplicativo): não precisa de internet.
 */
class MainActivity : AppCompatActivity() {

    // o reconhecedor trabalha por alfabeto: o "latim" serve a português, inglês, espanhol, francês, alemão, italiano etc.
    private val langs = listOf(
        "latin" to "Latim (português, inglês, espanhol, francês, alemão, italiano…)",
        "zh" to "Chinês",
        "ja" to "Japonês",
        "ko" to "Coreano",
        "hi" to "Devanágari (hindi, marati, nepalês…)"
    )

    private lateinit var sv: SelectView
    private lateinit var hint: TextView
    private lateinit var spinner: Spinner
    private lateinit var extractBtn: Button
    private lateinit var clearBtn: Button
    private lateinit var pickBtn: Button
    private lateinit var topBar: LinearLayout
    private lateinit var bottomBar: LinearLayout
    private var uiVisible = true
    private var external = false // aberto por outro programa (Gerenciador de arquivos, Galeria…): fecha após copiar
    private var bmp: Bitmap? = null
    private var loadToken = 0

    private val picker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) load(uri)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("ocr", Context.MODE_PRIVATE)

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        sv = SelectView(this)
        sv.onTap = { setUiVisible(!uiVisible) }
        root.addView(sv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // barra de cima: instruções e idioma (some com um toque na tela)
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xCC000000.toInt())
        }
        hint = TextView(this).apply {
            text = "Abra uma imagem com \"Abrir com\" no gerenciador de arquivos, ou toque em \"Escolher imagem\"."
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(12), dp(12), dp(8))
        }
        topBar.addView(hint)

        val langRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(12), dp(4))
        }
        langRow.addView(TextView(this).apply {
            text = "Idioma:"
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(0, 0, dp(8), 0)
        })
        spinner = Spinner(this)
        val ad = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, langs.map { it.second })
        spinner.adapter = ad
        spinner.setSelection(langs.indexOfFirst { it.first == prefs.getString("lang", "latin") }.coerceAtLeast(0))
        spinner.setBackgroundColor(Color.parseColor("#DDDDDD"))
        langRow.addView(spinner, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(langRow)
        root.addView(topBar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        // barra de baixo: três botões e, abaixo, seis botões pequenos e quadrados (também somem com um toque)
        bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xCC000000.toInt())
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun btn(t: String, f: () -> Unit) = Button(this).apply {
            text = t
            isAllCaps = false
            textSize = 14f
            gravity = Gravity.CENTER
            minLines = 2 // os três botões: mesma largura, mesma altura e o nome em duas linhas
            maxLines = 2
            setOnClickListener { f() }
            row.addView(this, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        pickBtn = btn("Escolher\nimagem") { picker.launch("image/*") }
        clearBtn = btn("Limpar\nzona") { sv.clearSelection() }
        extractBtn = btn("Extrair\ntexto") { extract() }
        bottomBar.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, dp(4))
        }
        fun small(t: String, kind: Int = 0, f: () -> Unit) = SymbolButton(this, kind).apply {
            text = t
            isAllCaps = false
            textSize = 20f
            gravity = Gravity.CENTER
            minWidth = 0
            minHeight = 0
            minimumWidth = 0
            minimumHeight = 0
            setPadding(0, 0, 0, 0)
            setOnClickListener { f() }
            row2.addView(this, LinearLayout.LayoutParams(dp(42), dp(42)).apply { setMargins(dp(3), 0, dp(3), 0) })
        }
        small("\u2190") { sv.panBy(-sv.width * 0.05f, 0f) } // a imagem vai para a esquerda
        small("\u2191") { sv.panBy(0f, -sv.height * 0.05f) }
        small("", SymbolButton.MINUS) { sv.zoomBy(1f / 1.25f) }
        small("", SymbolButton.CENTER) { sv.recenter() }.contentDescription = "Centralizar"
        small("", SymbolButton.PLUS) { sv.zoomBy(1.25f) }
        small("\u2193") { sv.panBy(0f, sv.height * 0.05f) }
        small("\u2192") { sv.panBy(sv.width * 0.05f, 0f) }  // a imagem vai para a direita
        bottomBar.addView(row2, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(bottomBar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        setContentView(root)
        updateButtons()

        handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    @Suppress("DEPRECATION")
    private fun handle(intent: Intent?) {
        intent ?: return
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_SEND -> intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
            Intent.ACTION_VIEW -> intent.data
            else -> null
        }
        if (uri != null) {
            external = true
            load(uri)
        } else if (intent.action == Intent.ACTION_MAIN) {
            external = false
        }
    }

    private fun setUiVisible(v: Boolean) {
        uiVisible = v
        val vis = if (v) View.VISIBLE else View.GONE
        topBar.visibility = vis
        bottomBar.visibility = vis
    }

    private fun updateButtons() {
        val has = bmp != null
        extractBtn.isEnabled = has
        clearBtn.isEnabled = has
    }

    private fun load(uri: Uri) {
        val token = ++loadToken
        hint.text = "Abrindo a imagem…"
        Thread {
            val b = try { decode(uri) } catch (_: Throwable) { null }
            runOnUiThread {
                if (token != loadToken) return@runOnUiThread
                if (b == null) {
                    Toast.makeText(this, "Não foi possível abrir a imagem.", Toast.LENGTH_LONG).show()
                    hint.text = "Não foi possível abrir a imagem. Escolha outra."
                    return@runOnUiThread
                }
                bmp = b
                hint.text = "Arraste o dedo sobre a imagem para marcar a zona do texto. Sem zona marcada, a imagem inteira é lida. Toque na tela para ocultar os botões."
                // espera as barras terem a altura final para ajustar a imagem entre elas
                sv.post { sv.setBitmap(b, if (uiVisible) topBar.height else 0, if (uiVisible) bottomBar.height else 0) }
                updateButtons()
            }
        }.start()
    }

    /** Abre a imagem (no máximo ~4096 px de lado), já girada conforme a orientação gravada pela câmera. */
    private fun decode(uri: Uri): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        var sample = 1
        while (o.outWidth / sample > 4096 || o.outHeight / sample > 4096 ||
            (o.outWidth / sample).toLong() * (o.outHeight / sample) > 12_000_000L) sample *= 2
        val o2 = BitmapFactory.Options().apply { inSampleSize = sample }
        var b = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o2) } ?: return null
        val orientation = try {
            contentResolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Throwable) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
        }
        if (!m.isIdentity) {
            val r = Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
            if (r !== b) b.recycle()
            b = r
        }
        return b
    }

    private fun recognizer(code: String): TextRecognizer = when (code) {
        "zh" -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        "ja" -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
        "ko" -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
        "hi" -> TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
        else -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private fun extract() {
        val src = bmp ?: return
        val lang = langs[spinner.selectedItemPosition.coerceIn(0, langs.size - 1)].first
        getSharedPreferences("ocr", Context.MODE_PRIVATE).edit().putString("lang", lang).apply()
        val fr = sv.fraction() // null = imagem inteira
        val wait = AlertDialog.Builder(this).setMessage("Lendo o texto…").setCancelable(false).show()
        Thread {
            var text = ""
            var err: String? = null
            try {
                val l = ((fr?.left ?: 0f) * src.width).toInt().coerceIn(0, src.width - 1)
                val t = ((fr?.top ?: 0f) * src.height).toInt().coerceIn(0, src.height - 1)
                val r = ((fr?.right ?: 1f) * src.width).toInt().coerceIn(l + 1, src.width)
                val b = ((fr?.bottom ?: 1f) * src.height).toInt().coerceIn(t + 1, src.height)
                val crop = Bitmap.createBitmap(src, l, t, r - l, b - t)
                // zona pequena: amplia um pouco (o reconhecimento lê melhor letras maiores)
                val big = maxOf(crop.width, crop.height)
                val k = if (big < 800) minOf(3f, 800f / big) else 1f
                val w = (crop.width * k).toInt().coerceAtLeast(8)
                val h = (crop.height * k).toInt().coerceAtLeast(8)
                // pano branco: PNG com fundo transparente
                val flat = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                Canvas(flat).apply {
                    drawColor(Color.WHITE)
                    drawBitmap(crop, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
                }
                val rec = recognizer(lang)
                try {
                    text = Tasks.await(rec.process(InputImage.fromBitmap(flat, 0))).text
                } finally {
                    rec.close()
                }
            } catch (e: Throwable) {
                err = e.message ?: e.toString()
            }
            runOnUiThread {
                try { wait.dismiss() } catch (_: Throwable) {}
                if (err != null) {
                    Toast.makeText(this, "Falhou: $err", Toast.LENGTH_LONG).show()
                } else {
                    showResult(text.trim())
                }
            }
        }.start()
    }

    private fun showResult(text: String) {
        if (text.isEmpty()) {
            AlertDialog.Builder(this).setTitle("Extrair texto")
                .setMessage("Nenhum texto foi encontrado. Tente marcar só a zona do texto, ou escolher outro idioma.")
                .setPositiveButton("OK", null).show()
            return
        }
        val input = EditText(this).apply {
            setText(text)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setHorizontallyScrolling(false)
            minLines = 6
            maxLines = 16
            gravity = Gravity.TOP or Gravity.START
            setTextIsSelectable(true)
        }
        val box = LinearLayout(this).apply {
            setPadding(dp(16), dp(8), dp(16), 0)
            addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        AlertDialog.Builder(this)
            .setTitle("Texto reconhecido")
            .setView(box)
            .setPositiveButton("Copiar") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("OCR", input.text.toString()))
                Toast.makeText(this, "Texto copiado. Cole em outro aplicativo.", Toast.LENGTH_LONG).show()
                if (external) finishAndRemoveTask() // aberto pelo atalho: continua aberto para outra extração
            }
            .setNegativeButton("Fechar") { _, _ -> if (external) finishAndRemoveTask() } // pelo atalho: só fecha a janela
            .show()
    }

    /** Botão quadrado cujo símbolo (−, +, ⊙) é desenhado exatamente no centro, sem depender da fonte. */
    private class SymbolButton(ctx: Context, private val kind: Int) : Button(ctx) {
        companion object { const val MINUS = 1; const val PLUS = 2; const val CENTER = 3 }
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; strokeCap = Paint.Cap.SQUARE }

        override fun onDraw(c: Canvas) {
            super.onDraw(c)
            if (kind == 0) return
            val d = resources.displayMetrics.density
            val cx = width / 2f
            val cy = height / 2f
            p.style = Paint.Style.STROKE
            p.strokeWidth = 2.5f * d
            when (kind) {
                MINUS -> c.drawLine(cx - 8 * d, cy, cx + 8 * d, cy, p)
                PLUS -> {
                    c.drawLine(cx - 8 * d, cy, cx + 8 * d, cy, p)
                    c.drawLine(cx, cy - 8 * d, cx, cy + 8 * d, p)
                }
                CENTER -> {
                    p.strokeWidth = 2f * d
                    c.drawCircle(cx, cy, 9 * d, p)
                    p.style = Paint.Style.FILL
                    c.drawCircle(cx, cy, 3 * d, p)
                }
            }
        }
    }

    /** Imagem com zoom e deslocamento; a zona se marca arrastando o dedo e fica guardada em frações da imagem. */
    private class SelectView(ctx: Context) : View(ctx) {
        private var bmp: Bitmap? = null
        private val dst = RectF()
        private var selF: RectF? = null
        private var scale = 1f
        private var fit = 1f
        private var tx = 0f
        private var ty = 0f
        private var insetTop = 0
        private var insetBottom = 0
        private var downX = 0f
        private var downY = 0f
        private var dragging = false
        private var pinching = false
        private var selBackup: RectF? = null
        private var pfx = 0f
        private var pfy = 0f
        private val scaleDet = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(d: ScaleGestureDetector): Boolean {
                pfx = d.focusX
                pfy = d.focusY
                return true
            }

            override fun onScale(d: ScaleGestureDetector): Boolean {
                // a pinça também acompanha o movimento dos dedos
                tx += d.focusX - pfx
                ty += d.focusY - pfy
                pfx = d.focusX
                pfy = d.focusY
                zoomAt(d.scaleFactor, d.focusX, d.focusY)
                return true
            }
        }).apply { isQuickScaleEnabled = false }
        private var moving = false // arrasto que começou dentro da zona: desloca a zona inteira
        private var lastX = 0f
        private var lastY = 0f
        private var ax = 0f
        private var ay = 0f
        private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
        private val margin = 48f * ctx.resources.displayMetrics.density
        var onTap: (() -> Unit)? = null
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val dim = Paint().apply { color = 0xAA000000.toInt() }
        private val stroke = Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = 4f
            color = Color.parseColor("#FFC107")
        }

        fun setBitmap(b: Bitmap, top: Int, bottom: Int) {
            bmp = b
            selF = null
            insetTop = top
            insetBottom = bottom
            fitToView()
        }

        fun clearSelection() {
            selF = null
            invalidate()
        }

        private fun fitToView() {
            val b = bmp ?: return
            if (width == 0 || height == 0) return
            var availH = height - insetTop - insetBottom
            var top = insetTop
            if (availH < height / 3) { availH = height; top = 0 }
            val s = minOf(width.toFloat() / b.width, availH.toFloat() / b.height)
            fit = s
            scale = s
            tx = (width - b.width * s) / 2f
            ty = top + (availH - b.height * s) / 2f
            invalidate()
        }

        private fun clampPan() {
            val b = bmp ?: return
            val iw = b.width * scale
            val ih = b.height * scale
            tx = tx.coerceIn(margin - iw, width - margin)
            ty = ty.coerceIn(margin - ih, height - margin)
        }

        /** Zoom em torno do centro da tela (f > 1 aproxima, f < 1 afasta). */
        fun zoomBy(f: Float) = zoomAt(f, width / 2f, height / 2f)

        /** Zoom em torno de um ponto da tela (usado pela pinça). */
        private fun zoomAt(f: Float, cx: Float, cy: Float) {
            if (bmp == null) return
            val ns = (scale * f).coerceIn(fit * 0.2f, fit * 12f)
            val k = ns / scale
            tx = cx - (cx - tx) * k
            ty = cy - (cy - ty) * k
            scale = ns
            clampPan()
            invalidate()
        }

        /** Volta a imagem à posição e ao tamanho de quando foi aberta. */
        fun recenter() = fitToView()

        /** Desloca a imagem (dx > 0: para a direita; dy > 0: para baixo). */
        fun panBy(dx: Float, dy: Float) {
            if (bmp == null) return
            tx += dx
            ty += dy
            clampPan()
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            fitToView()
        }

        private fun updateDst() {
            val b = bmp ?: return
            dst.set(tx, ty, tx + b.width * scale, ty + b.height * scale)
        }

        override fun onDraw(c: Canvas) {
            val b = bmp ?: return
            updateDst()
            c.drawBitmap(b, null, dst, paint)
            val f = selF ?: return
            val s = RectF(
                dst.left + f.left * dst.width(), dst.top + f.top * dst.height(),
                dst.left + f.right * dst.width(), dst.top + f.bottom * dst.height()
            )
            c.drawRect(dst.left, dst.top, dst.right, s.top, dim)
            c.drawRect(dst.left, s.bottom, dst.right, dst.bottom, dim)
            c.drawRect(dst.left, s.top, s.left, s.bottom, dim)
            c.drawRect(s.right, s.top, dst.right, s.bottom, dim)
            c.drawRect(s, stroke)
        }

        private fun fx(x: Float) = if (dst.width() > 0f) ((x - dst.left) / dst.width()).coerceIn(0f, 1f) else 0f
        private fun fy(y: Float) = if (dst.height() > 0f) ((y - dst.top) / dst.height()).coerceIn(0f, 1f) else 0f

        override fun onTouchEvent(e: MotionEvent): Boolean {
            updateDst()
            scaleDet.onTouchEvent(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_POINTER_DOWN -> {
                    // segundo dedo: é pinça; desfaz a zona que o primeiro dedo começava a marcar
                    if (dragging && !moving) selF = selBackup?.let { RectF(it) }
                    pinching = true
                    dragging = false
                    moving = false
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_DOWN -> {
                    pinching = false
                    selBackup = selF?.let { RectF(it) }
                    downX = e.x
                    downY = e.y
                    dragging = false
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (bmp != null && !pinching) {
                        if (!dragging && Math.hypot((e.x - downX).toDouble(), (e.y - downY).toDouble()) > slop) {
                            dragging = true
                            val f0 = selF
                            moving = f0 != null &&
                                fx(downX) in f0.left..f0.right && fy(downY) in f0.top..f0.bottom &&
                                downX >= dst.left && downX <= dst.right && downY >= dst.top && downY <= dst.bottom
                            lastX = downX
                            lastY = downY
                            ax = fx(downX)
                            ay = fy(downY)
                        }
                        if (dragging && moving) {
                            val f = selF
                            if (f != null && dst.width() > 0f && dst.height() > 0f) {
                                val dx = ((e.x - lastX) / dst.width()).coerceIn(-f.left, 1f - f.right)
                                val dy = ((e.y - lastY) / dst.height()).coerceIn(-f.top, 1f - f.bottom)
                                f.offset(dx, dy)
                            }
                            lastX = e.x
                            lastY = e.y
                            invalidate()
                        } else if (dragging) {
                            val x = fx(e.x)
                            val y = fy(e.y)
                            selF = RectF(minOf(ax, x), minOf(ay, y), maxOf(ax, x), maxOf(ay, y))
                            invalidate()
                        }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (pinching) {
                        pinching = false
                    } else if (dragging) {
                        val f = selF
                        if (!moving && f != null && (f.width() * dst.width() < 24f || f.height() * dst.height() < 24f)) selF = null
                        invalidate()
                    } else {
                        onTap?.invoke() // toque simples: oculta ou mostra os botões
                    }
                    dragging = false
                    moving = false
                }
                MotionEvent.ACTION_CANCEL -> { dragging = false; moving = false }
            }
            return true
        }

        /** Zona marcada em frações (0..1) da imagem; null = nenhuma zona marcada. */
        fun fraction(): RectF? = selF?.let { RectF(it) }
    }
}
