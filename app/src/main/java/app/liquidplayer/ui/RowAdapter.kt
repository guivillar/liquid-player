package app.liquidplayer.ui

import android.annotation.SuppressLint
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import app.liquidplayer.R
import app.liquidplayer.databinding.ItemRowBinding
import app.liquidplayer.library.Node

/** Linhas das listas da tela inicial. */
sealed class Row {
    data class Folder(val relPath: String, val name: String) : Row()
    data class Playlist(val node: Node, val name: String, val detail: String?) : Row()
    data class Track(
        val number: Int,
        val uri: Uri?,
        val relPath: String,
        val title: String,
        val subtitle: String,
        val durationMs: Long,
        /** Título e artista confiáveis (tags ou #EXTINF), usados na fila; nulos se só há o nome do arquivo. */
        val metaTitle: String? = null,
        val metaArtist: String? = null,
        val metaAlbum: String? = null,
        val missing: Boolean = false,
        val pending: Boolean = false,
    ) : Row()
}

class RowAdapter(private val onClick: (Row) -> Unit) : RecyclerView.Adapter<RowAdapter.VH>() {
    var rows: List<Row> = emptyList()
        private set
    var playingUri: String? = null
        @SuppressLint("NotifyDataSetChanged") set(value) {
            if (field != value) { field = value; notifyDataSetChanged() }
        }

    @SuppressLint("NotifyDataSetChanged")
    fun submit(list: List<Row>) { rows = list; notifyDataSetChanged() }

    fun replace(position: Int, row: Row) {
        if (position !in rows.indices) return
        rows = rows.toMutableList().also { it[position] = row }
        notifyItemChanged(position)
    }

    class VH(val b: ItemRowBinding) : RecyclerView.ViewHolder(b.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(ItemRowBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun getItemCount() = rows.size

    override fun onBindViewHolder(h: VH, position: Int) {
        val b = h.b
        val ctx = b.root.context
        val primary = ContextCompat.getColor(ctx, R.color.text_primary)
        val accent = ContextCompat.getColor(ctx, R.color.accent)
        b.root.alpha = 1f
        b.title.setTextColor(primary)
        when (val r = rows[position]) {
            is Row.Folder -> {
                show(b, icon = R.drawable.ic_folder)
                b.title.text = r.name
                b.subtitle.visibility = View.GONE
                b.trailing.text = ""
            }
            is Row.Playlist -> {
                show(b, icon = R.drawable.ic_playlist)
                b.title.text = r.name
                b.subtitle.text = r.detail ?: ""
                b.subtitle.visibility = if (r.detail.isNullOrEmpty()) View.GONE else View.VISIBLE
                b.trailing.text = ""
            }
            is Row.Track -> {
                val playing = r.uri != null && r.uri.toString() == playingUri
                if (playing) show(b, icon = R.drawable.ic_equalizer) else show(b, number = r.number.toString())
                b.title.text = r.title
                if (playing) b.title.setTextColor(accent)
                b.subtitle.text = when {
                    r.missing -> "não encontrada no pendrive"
                    else -> r.subtitle
                }
                b.subtitle.visibility = if (b.subtitle.text.isNullOrEmpty()) View.GONE else View.VISIBLE
                b.trailing.text = if (r.durationMs > 0) Formats.time(r.durationMs) else ""
                if (r.missing) b.root.alpha = 0.4f else if (r.pending) b.root.alpha = 0.7f
            }
        }
        b.root.setOnClickListener { rows.getOrNull(h.bindingAdapterPosition)?.let(onClick) }
    }

    private fun show(b: ItemRowBinding, icon: Int? = null, number: String? = null) {
        b.icon.visibility = if (icon != null) View.VISIBLE else View.GONE
        icon?.let { b.icon.setImageResource(it) }
        b.number.visibility = if (number != null) View.VISIBLE else View.GONE
        b.number.text = number ?: ""
    }
}
