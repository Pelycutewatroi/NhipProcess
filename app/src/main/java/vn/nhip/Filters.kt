package vn.nhip

enum class Facet(val group:Int,val vi:String,val en:String,val initial:Boolean=true) {
    USER(0,"Ứng dụng bên thứ ba","Third-party apps"),
    SYSTEM(0,"Ứng dụng hệ thống","System apps",false),
    UPDATED(0,"Hệ thống đã cập nhật","Updated system apps",false),
    SELF_APP(0,"Task Manager","Task Manager",false),
    NATIVE(0,"Tiến trình native","Native processes",false),
    UNKNOWN_OWNER(0,"Chưa rõ ứng dụng sở hữu","Unidentified processes",false),
    REMOVED(0,"Gói đã gỡ còn quy tắc","Missing packages with rules",false),

    BG(1,"Chạy nền","Background"),
    FGS(1,"Dịch vụ tiền cảnh (FGS)","Foreground services"),
    TOP(1,"Đang ở tiền cảnh","Foreground apps",false),
    VISIBLE(1,"Đang hiển thị","Visible apps",false),
    CACHED(1,"Chỉ còn trong bộ nhớ đệm","Cached only",false),
    UNKNOWN(1,"Có PID, chưa rõ trạng thái","PID with unknown state",false),
    INACTIVE(1,"Không có tiến trình","No running process",false),

    ENABLED(2,"Đang bật","Enabled"),
    DISABLED(2,"Đã vô hiệu hóa","Disabled"),
    STOPPED(3,"Đã buộc dừng","Force-stopped"),
    NORMAL(3,"Không bị buộc dừng","Not force-stopped"),
    ONE(4,"Một tiến trình","Single process"),
    MULTIPLE(4,"Nhiều tiến trình","Multiple processes"),
    SHARED(5,"UID dùng chung","Shared UID"),
    PRIVATE(5,"UID riêng","Dedicated UID"),
    ISOLATED(6,"Có tiến trình cô lập","Has isolated processes"),
    REGULAR(6,"Không có tiến trình cô lập","No isolated processes"),

    NO_RULE(7,"Không có quy tắc","No rule"),
    LIMIT(7,"Hạn chế nền (AppOps)","AppOps restriction"),
    AUTO(7,"Tự dừng sau khi rời","Stop after leaving"),
    STRICT(7,"Chặn nghiêm ngặt","Strict stop"),
    DISABLE(7,"Vô hiệu hóa bằng Task Manager","Disabled by Task Manager"),
    PAUSED(7,"Tạm mở khóa","Temporarily unlocked"),

    RAM_SMALL(8,"Dưới 50 MiB","Below 50 MiB"),
    RAM_MEDIUM(8,"50 đến dưới 200 MiB","50 to under 200 MiB"),
    RAM_LARGE(8,"200 đến dưới 500 MiB","200 to under 500 MiB"),
    RAM_HUGE(8,"Từ 500 MiB","500 MiB and above"),
    RAM_PART(8,"Chỉ đo được một phần","Partial measurement"),
    RAM_NONE(8,"Chưa đo được RAM","RAM unavailable"),
    IDLE(9,"CPU 0%","CPU 0%"),
    LOW(9,"CPU trên 0% đến dưới 5%","CPU above 0% to under 5%"),
    HIGH(9,"CPU từ 5%","CPU 5% and above"),
    CPU_NONE(9,"Chưa đo được CPU","CPU unavailable");

    companion object {
        val all=entries.toSet()
        val defaults=all.filterTo(linkedSetOf()) { it.initial }
        val rules=all-setOf(NO_RULE,NATIVE,UNKNOWN_OWNER)
        fun load(saved:Set<String>?)=if(saved==null) defaults else all.filterTo(linkedSetOf()) { it.name in saved }
    }
}

fun Row.shown(options:Set<Facet>):Boolean {
    val source=when {
        stale -> Facet.REMOVED
        app.pkg==SELF -> Facet.SELF_APP
        app.origin==Origin.OTHER -> if(app.uid%100000<10000) Facet.NATIVE else Facet.UNKNOWN_OWNER
        app.origin==Origin.UPDATED -> Facet.UPDATED
        app.origin==Origin.SYSTEM -> Facet.SYSTEM
        else -> Facet.USER
    }
    if(source !in options) return false
    if(tags.isEmpty()) {
        if(Facet.NO_RULE !in options && lock.isEmpty()) return false
    } else if(tags.none { it in options }) return false
    if(stale) return true
    if(app.origin!=Origin.OTHER) {
        if(activity !in options) return false
        if((if(app.enabled) Facet.ENABLED else Facet.DISABLED) !in options) return false
        if((if(app.stopped && processes.isEmpty()) Facet.STOPPED else Facet.NORMAL) !in options) return false
        if((if(app.shared) Facet.SHARED else Facet.PRIVATE) !in options) return false
    }
    if(processes.isEmpty()) return true
    if((if(processes.size==1) Facet.ONE else Facet.MULTIPLE) !in options) return false
    if((if(processes.any { it.uid%100000 in 90000..99999 }) Facet.ISOLATED else Facet.REGULAR) !in options) return false
    val memory=rss
    val ramGroup=when {
        memory==null -> Facet.RAM_NONE
        partialRss -> Facet.RAM_PART
        memory<50*1024 -> Facet.RAM_SMALL
        memory<200*1024 -> Facet.RAM_MEDIUM
        memory<500*1024 -> Facet.RAM_LARGE
        else -> Facet.RAM_HUGE
    }
    val usage=cpu
    val cpuGroup=when {
        usage==null -> Facet.CPU_NONE
        usage==0.0 -> Facet.IDLE
        usage<5 -> Facet.LOW
        else -> Facet.HIGH
    }
    return ramGroup in options && cpuGroup in options
}

/** Temporary views over the process list. Switching never overwrites the saved filter. */
enum class ViewMode {
    RUNNING, STOPPED, RULES;
    fun preset(saved:Set<Facet>):Set<Facet> = when(this) {
        RUNNING -> saved
        STOPPED -> Facet.all-setOf(Facet.SYSTEM,Facet.UPDATED,Facet.SELF_APP,Facet.NATIVE,Facet.UNKNOWN_OWNER)
        RULES -> Facet.rules
    }
    fun accepts(row:Row) = when(this) {
        RUNNING -> true
        STOPPED -> !row.stale && row.app.origin!=Origin.OTHER && (!row.app.enabled || row.app.stopped && row.processes.isEmpty())
        RULES -> row.stale || row.lock.isNotEmpty()
    }
}

/** The custom filter worth keeping, so that applying the defaults never destroys it. */
fun rememberFilter(current:Set<Facet>,next:Set<Facet>,saved:Set<Facet>?):Set<Facet>? = when {
    next!=Facet.defaults -> next.toSet()
    current!=Facet.defaults -> current.toSet()
    else -> saved
}
