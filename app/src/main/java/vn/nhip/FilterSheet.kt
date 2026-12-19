package vn.nhip

import android.view.ViewGroup
import android.widget.*
import androidx.core.view.setPadding
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import kotlinx.coroutines.*

fun Main.showFilters(initial:Set<Facet>,query:String,commit:(Set<Facet>)->Unit) {
    val sheet=BottomSheetDialog(this)
    val choices=initial.toMutableSet()
    val toggles=linkedMapOf<Facet,MaterialSwitch>()
    val header=column().apply { setPadding(dp(18),dp(8),dp(18),0) }
    val body=column().apply { setPadding(dp(18),0,dp(18),dp(12)) }
    val scroll=androidx.core.widget.NestedScrollView(this).apply { addView(body) }
    val footer=horizontal().apply { setPadding(dp(12),dp(4),dp(12),dp(12)) }
    val applyButton=MaterialButton(this).apply {
        isAllCaps=false
        setOnClickListener { commit(choices.toSet());sheet.dismiss() }
    }
    val count=label(14,true)
    var updating=false
    var preview:Job?=null
    fun refreshCount() {
        preview?.cancel()
        val current=choices.toSet()
        val rows=app.screen.value.rows
        preview=lifecycleScope.launch {
            val n=withContext(Dispatchers.Default) { rows.count { it.shown(current) && it.matches(query) } }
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
        weight(label(21,true).apply { text=app.t("Lọc tiến trình","Filter processes") })
        addView(count)
    })
    header.addView(label(12).apply {
        alpha=.76f
        text=app.t("Chọn nhiều mục trong từng nhóm. Vuốt xuống để hủy.","Select multiple options per group. Swipe down to cancel.")
    })
    val presets=horizontal().apply {
        addView(button(app.t("Tất cả","All")) { setChoices(Facet.all) })
        addView(button(app.t("Có quy tắc","With rules")) { setChoices(Facet.rules) })
        addView(button(app.t("Có PID","Running")) {
            setChoices(Facet.all-setOf(Facet.INACTIVE,Facet.REMOVED,Facet.NATIVE,Facet.UNKNOWN_OWNER))
        })
    }
    header.addView(HorizontalScrollView(this).apply { addView(presets); isHorizontalScrollBarEnabled=false })
    val names=app.t("Loại ứng dụng|Hoạt động|Trạng thái gói|Buộc dừng|Số tiến trình|UID|Tiến trình cô lập|Quy tắc|RAM · RSS|CPU · một lõi",
        "App type|Activity|Package state|Force stop|Process count|UID|Isolated processes|Rules|RAM · RSS|CPU · one core").split('|')
    for((id,items) in Facet.entries.groupBy { it.group }) {
        body.addView(horizontal().apply {
            weight(label(16,true).apply { text=names[id] })
            addView(button(app.t("Bật / tắt","Toggle")) {
                setChoices(if(items.all { it in choices }) choices-items.toSet() else choices+items)
            }.apply { textSize=12f })
        })
        for(key in items) {
            val sw=MaterialSwitch(this).apply {
                text=app.t(key.vi,key.en)
                textSize=15f
                switchPadding=dp(12)
                minHeight=dp(48)
                isChecked=key in choices
                setOnCheckedChangeListener { _,checked ->
                    if(!updating) {
                        if(checked) choices.add(key) else choices.remove(key)
                        refreshCount()
                    }
                }
            }
            toggles[key]=sw
            body.addView(sw,ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }
    footer.weight(button(app.t("Mặc định","Reset")) { setChoices(Facet.defaults); scroll.scrollTo(0,0) })
    applyButton.text=app.t("Áp dụng","Apply")
    footer.weight(applyButton)
    val panel=column().apply {
        addView(header)
        addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        addView(footer)
    }
    sheet.setContentView(panel)
    sheet.setOnDismissListener { preview?.cancel() }
    sheet.setOnShowListener {
        val container=sheet.findViewById<android.view.View>(com.google.android.material.R.id.design_bottom_sheet)
        container?.layoutParams?.height=(window.decorView.height*.91).toInt()
        container?.requestLayout()
        sheet.behavior.skipCollapsed=true
        sheet.behavior.state=BottomSheetBehavior.STATE_EXPANDED
    }
    refreshCount()
    sheet.show()
}
