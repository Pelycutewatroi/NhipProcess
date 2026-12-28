package vn.nhip

import android.content.*
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.util.LruCache
import android.view.*
import android.widget.*
import androidx.core.content.ContextCompat
import androidx.core.view.setPadding
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.recyclerview.widget.*
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.*
import java.util.Locale

fun Context.dp(n:Int)=(n*resources.displayMetrics.density).toInt()
fun Context.label(size:Int=14,bold:Boolean=false)=TextView(this).apply {
    textSize=size.toFloat()
    typeface=font(if(bold) R.font.bvp_semibold else R.font.bvp_regular)
    setTextColor(color(R.color.ink))
    includeFontPadding=false
}
enum class Tone { PLAIN, ACCENT, DANGER, GHOST }
fun Context.button(caption:String,tone:Tone=Tone.PLAIN,click:()->Unit)=MaterialButton(this).apply {
    text=caption; isAllCaps=false; letterSpacing=0f
    typeface=font(R.font.bvp_semibold)
    textSize=13f
    val fill=color(when(tone) { Tone.ACCENT -> R.color.accent; Tone.GHOST -> android.R.color.transparent; else -> R.color.surface2 })
    val ink=color(when(tone) { Tone.ACCENT -> R.color.on_accent; Tone.DANGER -> R.color.danger; Tone.GHOST -> R.color.accent; else -> R.color.ink })
    backgroundTintList=ColorStateList.valueOf(fill)
    setTextColor(ink)
    iconTint=ColorStateList.valueOf(ink)
    rippleColor=ColorStateList.valueOf(ink and 0x00ffffff or 0x22000000)
    cornerRadius=dp(16)
    insetTop=0; insetBottom=0
    minHeight=dp(48); minimumHeight=dp(48); minWidth=0; minimumWidth=0
    setPadding(dp(12),dp(6),dp(12),dp(6))
    iconPadding=dp(6); iconGravity=MaterialButton.ICON_GRAVITY_TEXT_START
    stateListAnimator=null
    if(tone!=Tone.GHOST) {
        backgroundTintList=null
        // A tinted button keeps its full colour; the milky sheen of neutral glass washed it out.
        background=if(tone==Tone.ACCENT) frosted(fill,16,true) else frosted(color(R.color.glass_fill),16)
    }
    setOnClickListener { click() }
    bouncy()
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
        val title=main.label(15,true)
        val pkg=main.label(12).apply { setTextColor(main.color(R.color.sub)) }
        val stats=main.label(12).apply { setLineSpacing(main.dp(2).toFloat(),1f) }
        val icon=ImageView(main)
        val act=main.label(12,true).apply {
            gravity=Gravity.CENTER
            minHeight=main.dp(40)
            minWidth=main.dp(56)
            setPadding(main.dp(12),0,main.dp(12),0)
            setTextColor(main.color(R.color.accent))
            background=main.frosted(androidx.core.graphics.ColorUtils.setAlphaComponent(main.color(R.color.accent_soft),200),14)
            bouncy(.86f)
        }
        var job:Job?=null
        init {
            line.layoutParams=RecyclerView.LayoutParams(-1,-2).apply { setMargins(main.dp(12),main.dp(4),main.dp(12),main.dp(4)) }
            line.setPadding(main.dp(12),main.dp(12),main.dp(12),main.dp(12))
            line.addView(icon,main.dp(42),main.dp(42))
            line.weight(main.column().apply {
                setPadding(main.dp(12),0,main.dp(8),0)
                addView(title)
                addView(pkg,LinearLayout.LayoutParams(-1,-2).apply { topMargin=main.dp(3) })
                addView(stats,LinearLayout.LayoutParams(-1,-2).apply { topMargin=main.dp(5) })
            })
            line.addView(act,LinearLayout.LayoutParams(-2,-2))
            line.bouncy(.975f)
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
            val picked=multi && a.pkg in selected
            line.background=main.tappable(main.color(if(picked) R.color.accent_soft else R.color.surface),20,
                main.color(if(picked) R.color.accent else R.color.stroke))
            line.isSelected=picked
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
                icon.scaleX=.7f;icon.scaleY=.7f
                icon.spring(DynamicAnimation.SCALE_X,1f,500f,.35f);icon.spring(DynamicAnimation.SCALE_Y,1f,500f,.35f)
                main.updateBatch()
            }
            act.setOnClickListener { if(multi) toggle() else main.confirm(listOf(a.pkg),if(restore)Action.RESTORE else Action.STOP) }
            line.setOnClickListener { if(multi) toggle() else main.detail(row,line) }
            line.setOnLongClickListener { main.copyText(a.pkg); true }
        }
    }
    override fun onCreateViewHolder(parent:ViewGroup,type:Int)=Holder(main.horizontal())
    override fun onBindViewHolder(h:Holder,pos:Int)=h.bind(getItem(pos),false)
    override fun onBindViewHolder(h:Holder,pos:Int,payloads:MutableList<Any>)=h.bind(getItem(pos),payloads.isNotEmpty())
    override fun onViewRecycled(holder:Holder) {
        holder.job?.cancel()
        holder.line.scaleX=1f;holder.line.scaleY=1f;holder.line.alpha=1f
    }
}
