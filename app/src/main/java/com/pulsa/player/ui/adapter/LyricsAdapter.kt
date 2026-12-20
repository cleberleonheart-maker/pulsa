package com.pulsa.player.ui.adapter

import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.pulsa.player.R
import com.pulsa.player.sync.Karaoke
import com.pulsa.player.sync.Lyrics

/**
 * Letra sincronizada embutida na tela de reprodução: todas as linhas numa lista rolável,
 * com a linha atual em destaque e o karaokê **palavra-a-palavra** (item 126).
 *
 * Quando há tradução ([LyricsTranslator]), cada linha exibe o original em destaque e a
 * tradução embaixo, menor e sem karaokê.
 *
 * Só a linha que mudou é redesenhada ([setCurrent]/[setCursor] guardam o índice anterior),
 * porque o destaque é atualizado a cada tick de progresso (500 ms) e um
 * `notifyDataSetChanged` a cada tick mataria a rolagem suave.
 */
class LyricsAdapter(private val textScale: Float = 1f) : RecyclerView.Adapter<LyricsAdapter.VH>() {

    private val lines = mutableListOf<Lyrics.Line>()
    private val translations = mutableListOf<String>()
    private var current = -1
    private var cursor = 0f

    /**
     * Substitui as linhas e (opcionalmente) as traduções. As traduções alinham índice a
     * índice com as linhas: `translations[i]` é a tradução de `lines[i].text`.
     */
    fun submit(
        list: List<Lyrics.Line>,
        translations: List<String>? = null,
    ) {
        this.lines.clear()
        this.lines.addAll(list)
        this.translations.clear()
        if (translations != null) this.translations.addAll(translations)
        current = -1
        cursor = 0f
        notifyDataSetChanged()
    }

    fun setCurrent(idx: Int) {
        if (idx == current) return
        val old = current
        current = idx
        cursor = 0f
        if (old in lines.indices) notifyItemChanged(old)
        if (idx in lines.indices) notifyItemChanged(idx)
    }

    /** Fração já cantada da linha atual (0..1) — move o karaokê palavra-a-palavra. */
    fun setCursor(fraction: Float) {
        val f = fraction.coerceIn(0f, 1f)
        if (f == cursor) return
        cursor = f
        if (current in lines.indices) notifyItemChanged(current)
    }

    /** Tradução da linha em [position], ou vazia quando não há. */
    fun translationAt(position: Int): String =
        translations.getOrNull(position) ?: ""

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_lyric_line, parent, false)
        return VH(view as LinearLayout)
    }

    override fun getItemCount(): Int = lines.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        holder.bind(
            lines[position].text,
            translationAt(position),
            position == current,
            if (position == current) cursor else 0f,
            textScale
        )
    }

    class VH(private val container: LinearLayout) : RecyclerView.ViewHolder(container) {
        private val tvLine: TextView
        private val tvTranslation: TextView

        init {
            tvLine = container.findViewById(R.id.lyric_line)
            tvTranslation = container.findViewById(R.id.lyric_translation)
        }

        fun bind(
            text: String,
            translation: String,
            isCurrent: Boolean,
            fraction: Float,
            scale: Float,
        ) {
            val ctx = container.context
            val secondary = ContextCompat.getColor(ctx, R.color.text_secondary)
            val primary = ContextCompat.getColor(ctx, R.color.primary)

            // Linha original — com karaokê palavra-a-palavra quando é a corrente.
            val shown = text.ifBlank { "\u266A" }
            if (isCurrent) {
                val end = Karaoke.highlightEnd(shown, fraction).coerceIn(0, shown.length)
                val sp = SpannableString(shown)
                if (end > 0) {
                    sp.setSpan(
                        ForegroundColorSpan(primary), 0, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                    sp.setSpan(
                        StyleSpan(Typeface.BOLD), 0, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
                tvLine.text = sp
                tvLine.setTextColor(secondary)
            } else {
                tvLine.text = shown
                tvLine.setTextColor(secondary)
            }
            tvLine.alpha = if (isCurrent) 1f else 0.6f
            tvLine.setTypeface(null, if (isCurrent) Typeface.BOLD else Typeface.NORMAL)
            tvLine.textSize = (if (isCurrent) 18f else 16f) * scale

            // Linha traduzida — abaixo da original, sem karaokê, sempre visível quando há.
            if (translation.isNotBlank()) {
                tvTranslation.visibility = android.view.View.VISIBLE
                tvTranslation.text = translation
                tvTranslation.alpha = if (isCurrent) 0.9f else 0.5f
                tvTranslation.textSize = 13f * scale
            } else {
                tvTranslation.visibility = android.view.View.GONE
            }
        }
    }
}
