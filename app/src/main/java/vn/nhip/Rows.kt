package vn.nhip

import android.content.*
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.util.LruCache
import android.view.*
import android.widget.*
import androidx.core.content.ContextCompat
import androidx.core.view.setPadding
import androidx.recyclerview.widget.*
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.*
import java.util.Locale

fun Context.dp(n:Int)=(n*resources.displayMetrics.density).toInt()
fun Context.label(size:Int=14,bold:Boolean=false)=TextView(this).apply {
    textSize=size.toFloat()
    if (bold) typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
}
fun Context.button(caption:String,click:()->Unit)=MaterialButton(this,null,
    com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
    text=caption; isAllCaps=false; setOnClickListener { click() }
}
fun Context.column()=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
fun LinearLayout.weight(view:View) { addView(view,LinearLayout.LayoutParams(0,-2,1f)) }
fun Context.horizontal()=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL }
fun Context.copyText(value:String) {
    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("package",value))
    Toast.makeText(this,value,Toast.LENGTH_SHORT).show()
}
class Rows(val main:Main,val scope:CoroutineScope):androidx.recyclerview.widget.ListAdapter<Row,Rows.Holder>(object:DiffUtil.ItemCallback<Row>() {
    override fun areItemsTheSame(a:Row,b:Row)=a.app.pkg==b.app.pkg
    override fun areContentsTheSame(a:Row,b:Row)=a==b
    override fun getChangePayload(a:Row,b:Row):Any?=if(a.app==b.app) 1 else null
}) {
    private val app=main.app
    val selected=linkedSetOf<String>()
    val icons=LruCache<String,Drawable.ConstantState>(48)
    private val loader=Dispatchers.IO.limitedParallelism(2)
    inner class Holder(val line:LinearLayout):RecyclerView.ViewHolder(line) {
        val title=main.label(16,true)
        val pkg=main.label(12).apply { alpha=.68f }
        val stats=main.label(12)
        val icon=ImageView(main)
        val act=main.label(13,true).apply {
            gravity=Gravity.CENTER
            minHeight=main.dp(48)
            minWidth=main.dp(48)
            setTextColor(android.graphics.Color.rgb(0,140,125))
            setBackgroundResource(android.R.drawable.list_selector_background)
        }
        var job:Job?=null
        init {
            line.setPadding(main.dp(12),main.dp(8),main.dp(8),main.dp(8))
            line.addView(icon,main.dp(40),main.dp(40))
            line.weight(main.column().apply {
                setPadding(main.dp(10),0,main.dp(4),0)
                addView(title);addView(pkg);addView(stats)
            })
            act.apply { setPadding(main.dp(10),0,main.dp(10),0); textSize=12f }
            line.addView(act)
        }
        fun bind(row:Row,partial:Boolean) {
            val a=row.app
            if(!partial) {
                job?.cancel()
                title.maxLines=1
                title.ellipsize=android.text.TextUtils.TruncateAt.END
                pkg.maxLines=1
                pkg.ellipsize=android.text.TextUtils.TruncateAt.MIDDLE
                title.text=a.label
                pkg.text=if (a.pkg.startsWith("#")) "PID ${row.processes.first().pid} • UID ${a.uid}" else a.pkg
                val key="${a.pkg}:${a.stamp}"
                val cached=icons.get(key)
                icon.setImageDrawable(cached?.newDrawable(main.resources)?:ContextCompat.getDrawable(main,R.drawable.nhip))
                if(cached==null && a.origin!=Origin.OTHER) job=scope.launch {
                    delay(90)
                    val drawable=withContext(loader) { runCatching { main.packageManager.getApplicationIcon(a.pkg) }.getOrNull() }
                    drawable?.constantState?.let { icons.put(key,it) }
                    if(drawable!=null) icon.setImageDrawable(drawable)
                }
                pkg.setOnLongClickListener { main.copyText(a.pkg); true }
            }
            val state=when(row.activity) {
                Facet.INACTIVE -> if(a.stopped) app.t("Đã dừng","Stopped") else app.t("Không chạy","Inactive")
                Facet.UNKNOWN -> "?"
                else -> app.t(row.activity.vi,row.activity.en)
            }
            val rss=row.rss?.let {
                val size=if(it<1024) "$it KiB" else "${it/1024} MiB"
                if(row.partialRss) "≥$size" else size
            }?:"—"
            val cpu=row.cpu?.let { String.format(Locale.ROOT,"%.1f%%",it) }?:"—"
            stats.text=buildString {
                append(if(!a.enabled) "Disabled" else state)
                if(row.lock.isNotBlank()) append("  ${row.lock}")
                if(row.processes.isNotEmpty()) append("\n×${row.processes.size}  RSS $rss  CPU $cpu")
            }
            val multi=main.multi
            val restore=row.lock.isNotEmpty() && (row.processes.isEmpty() || !a.canTarget(currentUser))
            act.visibility=if(!a.canTarget(currentUser) && !restore) View.GONE else View.VISIBLE
            act.text=when {
                multi -> if(a.pkg in selected) "✓" else "○"
                restore -> app.t("Khôi phục","Restore")
                else -> app.t("Dừng","Stop")
            }
            fun toggle() {
                if(!a.canTarget(currentUser) && !restore) return
                if(!selected.add(a.pkg)) selected.remove(a.pkg)
                if(bindingAdapterPosition>=0) notifyItemChanged(bindingAdapterPosition,1)
                main.updateBatch()
            }
            act.setOnClickListener { if(multi) toggle() else main.confirm(listOf(a.pkg),if(restore)Action.RESTORE else Action.STOP) }
            line.setOnClickListener { if(multi) toggle() else main.detail(row) }
            line.setOnLongClickListener { main.copyText(a.pkg); true }
        }
    }
    override fun onCreateViewHolder(parent:ViewGroup,type:Int)=Holder(main.horizontal())
    override fun onBindViewHolder(h:Holder,pos:Int)=h.bind(getItem(pos),false)
    override fun onBindViewHolder(h:Holder,pos:Int,payloads:MutableList<Any>)=h.bind(getItem(pos),payloads.isNotEmpty())
    override fun onViewRecycled(holder:Holder) { holder.job?.cancel() }
}
