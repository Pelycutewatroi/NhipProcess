package vn.nhip

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.lifecycle.lifecycleScope
import com.google.android.material.materialswitch.MaterialSwitch
import kotlinx.coroutines.*

fun Main.showFilters(anchor:View,initial:Set<Facet>,query:String,view:ViewMode,saved:Set<Facet>?,commit:(Set<Facet>)->Unit) {
    val overlay=Overlay(this,Enter.UNFOLD,anchor)
    val choices=initial.toMutableSet()
    val toggles=linkedMapOf<Facet,MaterialSwitch>()
    val header=column().apply { setPadding(dp(18),dp(14),dp(14),dp(6)) }
    val body=column().apply { setPadding(dp(12),dp(4),dp(12),dp(12)) }
    val scroll=androidx.core.widget.NestedScrollView(this).apply { addView(body) }
    val footer=horizontal().apply { setPadding(dp(14),dp(10),dp(14),dp(14)) }
    val count=label(13,true).apply { setTextColor(color(R.color.accent)) }
    var updating=false
    var preview:Job?=null
    fun refreshCount() {
        preview?.cancel()
        val current=choices.toSet()
        val rows=app.screen.value.rows
        preview=lifecycleScope.launch {
            val n=withContext(Dispatchers.Default) { rows.count { view.accepts(it) && it.shown(current) && it.matches(query) } }
            count.text="$n "+app.t("kết quả","results")
        }
    }
    fun setChoices(next:Set<Facet>) {
        updating=true
        choices.clear(); choices.addAll(next)
        toggles.forEach { (key,sw)-> sw.isChecked=key in choices }
        updating=false
        refreshCount()
    }
    header.addView(horizontal().apply {
        weight(column().apply {
            addView(label(20,true).apply { text=app.t("Lọc tiến trình","Filter processes") })
            addView(count,LinearLayout.LayoutParams(-2,-2).apply { topMargin=dp(5) })
        })
        addView(button("✕") { overlay.dismiss() }.apply { contentDescription=app.t("Đóng","Close") },dp(48),dp(48))
    })
    val presets=horizontal().apply {
        fun chip(name:String,choose:()->Set<Facet>) {
            addView(button(name) { setChoices(choose()) },LinearLayout.LayoutParams(-2,-2).apply { rightMargin=dp(8) })
        }
        if(view==ViewMode.RUNNING && saved!=null) chip(app.t("Cấu hình của tôi","My filter")) { saved }
        chip(app.t("Tất cả","All")) { Facet.all }
        chip(app.t("Có PID","Running")) {
            Facet.all-setOf(Facet.INACTIVE,Facet.REMOVED,Facet.NATIVE,Facet.UNKNOWN_OWNER)
        }
    }
    header.addView(HorizontalScrollView(this).apply { addView(presets); isHorizontalScrollBarEnabled=false },
        LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(10) })
    val names=app.t("Loại ứng dụng|Hoạt động|Trạng thái gói|Buộc dừng|Số tiến trình|UID|Tiến trình cô lập|Quy tắc|RAM · RSS|CPU · một lõi",
        "App type|Activity|Package state|Force stop|Process count|UID|Isolated processes|Rules|RAM · RSS|CPU · one core").split('|')
    fun addGroup(id:Int,items:List<Facet>) {
        val group=column().apply {
            setPadding(dp(14),dp(4),dp(10),dp(6))
            background=rounded(color(R.color.surface),20,color(R.color.stroke))
        }
        group.addView(horizontal().apply {
            weight(label(14,true).apply { text=names[id];setTextColor(color(R.color.sub)) })
            addView(button(app.t("Bật / tắt","Toggle"),Tone.GHOST) {
                setChoices(if(items.all { it in choices }) choices-items.toSet() else choices+items)
            }.apply { textSize=12f })
        })
        for(key in items) {
            val sw=MaterialSwitch(this).apply {
                text=app.t(key.vi,key.en)
                textSize=14f
                typeface=font(R.font.bvp_regular)
                setTextColor(color(R.color.ink))
                switchPadding=dp(12)
                minHeight=dp(48)
                gravity=Gravity.CENTER_VERTICAL
                isChecked=key in choices
                setOnCheckedChangeListener { _,checked ->
                    if(!updating) {
                        if(checked) choices.add(key) else choices.remove(key)
                        refreshCount()
                    }
                }
            }
            toggles[key]=sw
            group.addView(sw,ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        body.addView(group,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(10) })
    }
    // Only what fits the screen is built before opening; the rest follows once the window has landed.
    val groups=Facet.entries.groupBy { it.group }.entries.toList()
    groups.take(2).forEach { addGroup(it.key,it.value) }
    overlay.onOpened={ groups.drop(2).forEach { addGroup(it.key,it.value) } }
    footer.weight(button(app.t("Mặc định","Reset")) { setChoices(view.preset(Facet.defaults)); scroll.scrollTo(0,0) })
    footer.addView(View(this),dp(10),1)
    footer.weight(button(app.t("Áp dụng","Apply"),Tone.ACCENT) { commit(choices.toSet());overlay.dismiss() })
    overlay.content(column().apply {
        addView(header)
        addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        addView(footer)
    })
    overlay.onClosed={ preview?.cancel() }
    refreshCount()
    overlay.show()
}
