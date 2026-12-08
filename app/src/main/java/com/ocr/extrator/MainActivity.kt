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
import android.view.ViewGroup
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
    private var bmp: Bitmap? = null
    private var loadToken = 0

    private val picker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) load(uri)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("ocr", Context.MODE_PRIVATE)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }
        hint = TextView(this).apply {
            text = "Abra uma imagem com \"Abrir com\" no gerenciador de arquivos, ou toque em \"Escolher imagem\"."
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(12), dp(12), dp(8))
        }
        root.addView(hint)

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
        root.addView(langRow)

        sv = SelectView(this)
        root.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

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
        root.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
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
        if (uri != null) load(uri)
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
                sv.setBitmap(b)
                hint.text = "Arraste o dedo sobre a imagem para marcar a zona do texto. Sem zona marcada, a imagem inteira é lida."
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
                finishAndRemoveTask()
            }
            .setNegativeButton("Fechar") { _, _ -> finishAndRemoveTask() }
            .show()
    }

    /** Imagem ajustada à tela, com um retângulo que se marca arrastando o dedo. */
    private class SelectView(ctx: Context) : View(ctx) {
        private var bmp: Bitmap? = null
        private val dst = RectF()
        private var sel: RectF? = null
        private var sx = 0f
        private var sy = 0f
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val dim = Paint().apply { color = 0xAA000000.toInt() }
        private val stroke = Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = 4f
            color = Color.parseColor("#FFC107")
        }

        fun setBitmap(b: Bitmap) {
            bmp = b
            sel = null
            layoutDst()
            invalidate()
        }

        fun clearSelection() {
            sel = null
            invalidate()
        }

        private fun layoutDst() {
            val b = bmp ?: return
            if (width == 0 || height == 0) return
            val s = minOf(width.toFloat() / b.width, height.toFloat() / b.height)
            val dw = b.width * s
            val dh = b.height * s
            dst.set((width - dw) / 2f, (height - dh) / 2f, (width + dw) / 2f, (height + dh) / 2f)
        }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            layoutDst()
            sel = null
        }

        override fun onDraw(c: Canvas) {
            val b = bmp ?: return
            c.drawBitmap(b, null, dst, paint)
            val s = sel ?: return
            c.drawRect(dst.left, dst.top, dst.right, s.top, dim)
            c.drawRect(dst.left, s.bottom, dst.right, dst.bottom, dim)
            c.drawRect(dst.left, s.top, s.left, s.bottom, dim)
            c.drawRect(s.right, s.top, dst.right, s.bottom, dim)
            c.drawRect(s, stroke)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (bmp == null) return true
            val x = e.x.coerceIn(dst.left, dst.right)
            val y = e.y.coerceIn(dst.top, dst.bottom)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    sx = x
                    sy = y
                    sel = RectF(x, y, x, y)
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE -> sel = RectF(minOf(sx, x), minOf(sy, y), maxOf(sx, x), maxOf(sy, y))
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val s = sel
                    if (s != null && (s.width() < 24f || s.height() < 24f)) sel = null
                }
            }
            invalidate()
            return true
        }

        /** Zona marcada em frações (0..1) da imagem; null = nenhuma zona marcada. */
        fun fraction(): RectF? {
            val s = sel ?: return null
            if (dst.width() <= 0f || dst.height() <= 0f) return null
            return RectF(
                (s.left - dst.left) / dst.width(), (s.top - dst.top) / dst.height(),
                (s.right - dst.left) / dst.width(), (s.bottom - dst.top) / dst.height()
            )
        }
    }
}
