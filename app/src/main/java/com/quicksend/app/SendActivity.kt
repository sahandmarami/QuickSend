package com.quicksend.app

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.ChipGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class SendActivity : AppCompatActivity() {

    private val allItems = mutableListOf<MediaItem>()
    private val visibleItems = mutableListOf<MediaItem>()
    private val selectedIds = LinkedHashSet<String>()
    private lateinit var adapter: FileAdapter
    private lateinit var txtSummary: TextView
    private lateinit var btnContinue: Button
    private var filter: String = "all"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_send)

        txtSummary = findViewById(R.id.txtSummary)
        btnContinue = findViewById(R.id.btnContinue)
        adapter = FileAdapter()
        val recycler = findViewById<RecyclerView>(R.id.recyclerFiles)
        recycler.layoutManager = GridLayoutManager(this, 3)
        recycler.adapter = adapter

        findViewById<ImageView>(R.id.btnBack).setOnClickListener { finish() }
        btnContinue.setOnClickListener { continueToTransfer() }
        updateSummary()

        findViewById<ChipGroup>(R.id.chipGroup).setOnCheckedStateChangeListener { _, checkedIds ->
            filter = when (checkedIds.firstOrNull()) {
                R.id.chipImages -> "image"
                R.id.chipVideos -> "video"
                R.id.chipAudio -> "audio"
                R.id.chipApps -> "app"
                else -> "all"
            }
            applyFilter()
        }

        load()
    }

    private fun load() {
        lifecycleScope.launch {
            val media = withContext(Dispatchers.IO) { MediaStoreHelper.loadAll(contentResolver) }
            val apps = withContext(Dispatchers.IO) { AppListHelper.loadInstalled(this@SendActivity) }
            allItems.clear()
            allItems.addAll(media)
            allItems.addAll(apps)
            applyFilter()
        }
    }

    private fun applyFilter() {
        visibleItems.clear()
        if (filter == "all") {
            visibleItems.addAll(allItems)
        } else {
            visibleItems.addAll(allItems.filter { it.kind == filter })
        }
        adapter.notifyDataSetChanged()
    }

    private fun updateSummary() {
        val count = selectedIds.size
        var total = 0L
        for (item in allItems) if (selectedIds.contains(item.id)) total += item.size
        txtSummary.text =
            if (count == 0) getString(R.string.nothing_selected)
            else getString(R.string.selected_summary, count, humanSize(total))
        btnContinue.isEnabled = count > 0
    }

    private fun continueToTransfer() {
        val arr = JSONArray()
        var skipped = 0
        for (item in allItems) {
            if (!selectedIds.contains(item.id)) continue
            val path = item.filePath
            if (path.isNullOrBlank()) { skipped++; continue }
            arr.put(
                JSONObject()
                    .put("name", item.name)
                    .put("size", item.size)
                    .put("mime", item.mime)
                    .put("kind", item.kind)
                    .put("path", path)
            )
        }
        if (arr.length() == 0) {
            Toast.makeText(this, R.string.nothing_selected, Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(this, TransferActivity::class.java)
        intent.putExtra(TransferActivity.EXTRA_MODE, TransferActivity.MODE_SEND)
        intent.putExtra(TransferActivity.EXTRA_FILES_JSON, arr.toString())
        startActivity(intent)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    inner class FileAdapter : RecyclerView.Adapter<FileAdapter.VH>() {

        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val card: MaterialCardView = v.findViewById(R.id.cardFile)
            val img: ImageView = v.findViewById(R.id.imgThumb)
            val name: TextView = v.findViewById(R.id.txtName)
            val size: TextView = v.findViewById(R.id.txtSize)
            val check: ImageView = v.findViewById(R.id.imgCheck)
            val sel: View = v.findViewById(R.id.viewSelected)
        }

        override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): VH =
            VH(layoutInflater.inflate(R.layout.item_file, parent, false))

        override fun getItemCount(): Int = visibleItems.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = visibleItems[position]
            holder.name.text = item.name
            holder.size.text = humanSize(item.size)

            when (item.kind) {
                "image", "video" -> {
                    holder.img.setPadding(0, 0, 0, 0)
                    holder.img.scaleType = ImageView.ScaleType.CENTER_CROP
                    holder.img.setColorFilter(null)
                    holder.img.background = null
                    holder.img.load(item.contentUri) {
                        crossfade(true)
                        placeholder(ColorDrawable(Color.parseColor("#232C46")))
                    }
                }
                "audio" -> {
                    val p = dp(26)
                    holder.img.setPadding(p, p, p, p)
                    holder.img.scaleType = ImageView.ScaleType.CENTER_INSIDE
                    holder.img.background = ContextCompat.getDrawable(this@SendActivity, R.drawable.bg_icon_circle)
                    holder.img.setImageResource(R.drawable.ic_music)
                    holder.img.setColorFilter(ContextCompat.getColor(this@SendActivity, R.color.primary))
                }
                else -> { // app
                    val p = dp(12)
                    holder.img.setPadding(p, p, p, p)
                    holder.img.scaleType = ImageView.ScaleType.CENTER_INSIDE
                    holder.img.background = null
                    if (item.icon != null) {
                        holder.img.setImageDrawable(item.icon)
                        holder.img.setColorFilter(null)
                    } else {
                        holder.img.setImageResource(R.drawable.ic_app)
                        holder.img.setColorFilter(ContextCompat.getColor(this@SendActivity, R.color.primary))
                    }
                }
            }

            val isSel = selectedIds.contains(item.id)
            holder.sel.visibility = if (isSel) View.VISIBLE else View.GONE
            holder.check.visibility = if (isSel) View.VISIBLE else View.GONE
            holder.card.strokeColor =
                if (isSel) ContextCompat.getColor(this@SendActivity, R.color.primary)
                else Color.TRANSPARENT

            holder.itemView.setOnClickListener {
                if (selectedIds.contains(item.id)) selectedIds.remove(item.id) else selectedIds.add(item.id)
                notifyItemChanged(position)
                updateSummary()
            }
        }
    }
}
