package com.cbreader.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.LruCache
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.GridView
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import java.io.File
import java.util.concurrent.Executors
import kotlin.concurrent.thread

fun prefs(ctx: Context) = ctx.getSharedPreferences("library", Context.MODE_PRIVATE)

fun displayName(ctx: Context, uri: Uri): String =
    if (uri.scheme == "file") uri.lastPathSegment ?: "Comic"
    else runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull() ?: "Comic"

class LibraryActivity : Activity() {
    private val comics = ArrayList<Pair<Uri, String>>()
    private val thumbs = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    private val thumbWorker = Executors.newSingleThreadExecutor()
    private val thumbPending = HashSet<String>()
    private lateinit var grid: GridView
    private lateinit var adapter: BaseAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_library)
        grid = findViewById(R.id.grid)
        findViewById<View>(R.id.open).setOnClickListener {
            startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                    .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true),
                PICK,
            )
        }
        findViewById<View>(R.id.grant).setOnClickListener {
            startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
        }
        adapter = object : BaseAdapter() {
            override fun getCount() = comics.size
            override fun getItem(i: Int) = comics[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, convert: View?, parent: ViewGroup): View = bind(convert ?: layoutInflater.inflate(R.layout.item_comic, parent, false), comics[i])
        }
        grid.adapter = adapter
        grid.setOnItemClickListener { _, _, i, _ -> open(comics[i].first) }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val access = Environment.isExternalStorageManager()
        findViewById<View>(R.id.permission).visibility = if (access) View.GONE else View.VISIBLE
        val p = prefs(this)
        thread {
            val found = ArrayList<Pair<Uri, String>>()
            if (access) {
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).walkTopDown()
                    .filter { it.isFile && it.extension.lowercase() in COMIC_EXTENSIONS }
                    .mapTo(found) { Uri.fromFile(it) to it.name }
            }
            p.getStringSet("picked", emptySet())!!.map(Uri::parse).filter { u -> found.none { it.first == u } }
                .mapTo(found) { it to displayName(this, it) }
            // Recently read first, then A–Z.
            found.sortWith(compareByDescending<Pair<Uri, String>> { p.getLong("last:${it.first}", 0) }.thenComparator { a, b -> naturalCompare(a.second, b.second) })
            runOnUiThread {
                comics.clear()
                comics.addAll(found)
                adapter.notifyDataSetChanged()
                findViewById<View>(R.id.empty).visibility = if (found.isEmpty() && access) View.VISIBLE else View.GONE
            }
        }
    }

    private fun bind(v: View, comic: Pair<Uri, String>): View {
        val key = comic.first.toString()
        val p = prefs(this)
        v.findViewById<TextView>(R.id.name).text = comic.second.substringBeforeLast('.')
        val count = p.getInt("count:$key", 0)
        v.findViewById<ProgressBar>(R.id.progress).apply {
            visibility = if (count > 0) View.VISIBLE else View.INVISIBLE
            max = count
            progress = p.getInt("page:$key", 0) + 1
        }
        val cover = v.findViewById<ImageView>(R.id.cover)
        cover.clipToOutline = true
        if (grid.columnWidth > 0) cover.layoutParams.height = grid.columnWidth * 3 / 2
        val bmp = thumbs.get(key)
        cover.setImageBitmap(bmp)
        if (bmp == null) loadThumb(key, comic.first)
        return v
    }

    private fun loadThumb(key: String, uri: Uri) {
        if (!thumbPending.add(key)) return
        val file = File(cacheDir, "thumbs/${Integer.toHexString(key.hashCode())}.jpg")
        thumbWorker.execute {
            val bmp = runCatching {
                BitmapFactory.decodeFile(file.path) ?: openPageSource(this, uri).use { it.decode(0, 360, 540) }?.also { b ->
                    file.parentFile!!.mkdirs()
                    file.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                }
            }.getOrNull() ?: return@execute
            runOnUiThread { thumbs.put(key, bmp); adapter.notifyDataSetChanged() }
        }
    }

    private fun open(uri: Uri) = startActivity(Intent(this, ReaderActivity::class.java).setData(uri))

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PICK || resultCode != RESULT_OK || data == null) return
        val uris = data.clipData?.let { c -> (0 until c.itemCount).map { c.getItemAt(it).uri } } ?: listOfNotNull(data.data)
        val p = prefs(this)
        val picked = p.getStringSet("picked", emptySet())!!.toMutableSet()
        for (u in uris) {
            runCatching { contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            picked.add(u.toString())
        }
        p.edit().putStringSet("picked", picked).apply()
        if (uris.size == 1) open(uris[0])
    }

    override fun onDestroy() {
        super.onDestroy()
        thumbWorker.shutdownNow()
    }

    private companion object { const val PICK = 1 }
}
