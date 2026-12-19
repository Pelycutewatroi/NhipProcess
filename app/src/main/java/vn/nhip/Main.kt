package vn.nhip

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.text.InputType
import android.view.*
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.*
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.*
import androidx.recyclerview.widget.*
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import rikka.shizuku.Shizuku
import java.util.Locale

class Main:AppCompatActivity() {
    val app get()=application as Nhip
    private fun t(vi:String,en:String)=app.t(vi,en)
    private val adapter by lazy { Rows(this,lifecycleScope) }
    private lateinit var content:LinearLayout
    private lateinit var status:TextView
    private lateinit var summary:TextView
    private lateinit var tools:LinearLayout
    private lateinit var batch:TextView
    private lateinit var select:TextView
    private lateinit var list:RecyclerView
    private var tab=0
    var multi=false
    private var query=""
    private var filter=0
    private var sort=0
    private var order=emptyMap<String,Int>()
    private var renderJob:Job?=null
    private val prefs get()=app.prefs
    private val requestNotifications=registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if(!it) message(t("Chưa cấp thông báo","Notifications denied"))
    }
    private val export=registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if(uri!=null) work {
            val text=app.db.export()
            contentResolver.openOutputStream(uri,"wt")!!.bufferedWriter().use { it.write(text) }
        }
    }
    private val importer=registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if(uris.isNotEmpty()) work {
            app.remote.rish.importPair(uris)
            app.remote.rish.verify()
        }
    }
    private fun message(s:String) { Toast.makeText(this,s,Toast.LENGTH_LONG).show() }
    private fun work(block:()->Unit) {
        lifecycleScope.launch {
            val error=withContext(Dispatchers.IO) { app.mutex.withLock { runCatching(block).exceptionOrNull() } }
            app.wake()
            if(error==null) message("✓") else MaterialAlertDialogBuilder(this@Main)
                .setTitle(t("Không hoàn tất","Incomplete")).setMessage(error.message?:error.toString())
                .setPositiveButton("OK",null).show()
        }
    }
    override fun onCreate(state:Bundle?) {
        delegate.localNightMode=prefs.getInt("theme",AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        super.onCreate(state)
        val root=column()
        ViewCompat.setOnApplyWindowInsetsListener(root) { v,i ->
            val pad=i.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(pad.left,pad.top,pad.right,pad.bottom);i
        }
        val title=label(20,true).apply {
            setText(R.string.app_name)
            setPadding(dp(16),dp(8),dp(12),0)
            setOnClickListener { permission() }
        }
        root.addView(title)
        status=label(14).apply {
            setPadding(dp(16),0,dp(12),0)
            setOnClickListener { permission() }
            minHeight=dp(48); gravity=Gravity.CENTER_VERTICAL
        }
        root.addView(status)
        content=column()
        root.addView(content,LinearLayout.LayoutParams(-1,0,1f))
        val nav=BottomNavigationView(this).apply {
            labelVisibilityMode=com.google.android.material.navigation.NavigationBarView.LABEL_VISIBILITY_LABELED
            val icons=listOf(android.R.drawable.ic_menu_sort_by_size,android.R.drawable.ic_lock_lock,
                android.R.drawable.ic_menu_recent_history,android.R.drawable.ic_menu_preferences)
            listOf(t("Tiến trình","Processes"),t("Quy tắc","Rules"),t("Lịch sử","History"),t("Cài đặt","Settings"))
                .forEachIndexed { i,name -> menu.add(0,100+i,i,name).setIcon(icons[i]) }
            setOnItemSelectedListener { page(it.itemId-100); true }
        }
        root.addView(nav)
        setContentView(root)
        val light=resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK != android.content.res.Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window,root).isAppearanceLightStatusBars=light
        page(0)
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { app.screen.collect { render(it) } } }
    }
    override fun onStart() {
        super.onStart()
        app.visible=true;app.packages.dirty=true;app.wake()
    }
    override fun onStop() {
        renderJob?.cancel()
        adapter.submitList(emptyList())
        adapter.icons.evictAll()
        app.visible=false;app.wake();super.onStop() }
    override fun onTrimMemory(level:Int) { super.onTrimMemory(level);adapter.icons.evictAll() }
    private fun permission() {
        when(app.remote.link) {
            Link.ACCESS,Link.DENIED -> lifecycleScope.launch(Dispatchers.IO) { runCatching { Shizuku.requestPermission(31) } }
            Link.OFF,Link.LOST,Link.MISSING -> launch(MANAGER)
            else -> { app.packages.dirty=true;app.wake() }
        }
    }
    private fun launch(pkg:String) {
        val intent=packageManager.getLaunchIntentForPackage(pkg)
        if(intent==null) message(t("Không thể mở","Cannot open")) else runCatching { startActivity(intent) }
    }
    private fun filters()=t("Tất cả|Đang chạy|Cached|Tiền cảnh|Chạy nền|Bị khóa|Bảo vệ|Bên thứ ba|Hệ thống|Native / chưa rõ",
        "All|Running|Cached|Foreground|Background|Locked|Protected|Third party|System|Native / unknown").split("|")
    private fun sorts()=t("Tên|RAM|CPU|Số tiến trình|Trạng thái","Name|RAM|CPU|Processes|State").split("|")
    private fun page(index:Int) {
        tab=index;app.history=index==2;app.wake()
        renderJob?.cancel()
        if(::list.isInitialized) list.adapter=null
        content.removeAllViews()
        query="";filter=0;multi=false;adapter.selected.clear();order=emptyMap()
        if(index<=1) {
            summary=label(13).apply { setPadding(dp(16),0,dp(16),dp(4)) }
            content.addView(summary)
            val search=EditText(this).apply {
                hint=t("Tìm tên, gói, PID, UID","Search name, package, PID, UID")
                isSingleLine=true; textSize=15f
                setPadding(dp(16),0,dp(12),0); minHeight=dp(48)
                doAfterTextChanged { query=it.toString().trim();render(app.screen.value) }
            }
            content.addView(search)
            tools=horizontal().apply { setPadding(dp(8),0,dp(8),0) }
            val filterButton=button(filters()[0]) {}
            filterButton.setOnClickListener {
                choose(filters()) { filter=it;filterButton.text=filters()[it];order=emptyMap();render(app.screen.value) }
            }
            tools.addView(filterButton)
            tools.addView(button(t("Xếp","Sort")) { choose(sorts()) { sort=it;order=emptyMap();render(app.screen.value) } })
            select=button(t("Chọn","Select")) {
                multi=!multi;adapter.selected.clear();updateBatch()
                adapter.notifyItemRangeChanged(0,adapter.itemCount,1)
            }
            tools.addView(select)
            batch=button("") { actionPicker() }
            tools.addView(batch)
            if(index==1) {
                tools.addView(button(t("Khôi phục hết","Restore all")) {
                    confirm(app.screen.value.rows.filter { it.lock.isNotBlank() }.map { it.app.pkg },Action.RESTORE)
                })
                tools.addView(button(t("Tắt tự động","Auto off")) { allOff() })
            }
            updateBatch()
            content.addView(HorizontalScrollView(this).apply { addView(tools);isHorizontalScrollBarEnabled=false })
            list=RecyclerView(this).also {
                it.layoutManager=LinearLayoutManager(this)
                it.adapter=adapter
                (it.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations=false
                it.itemAnimator?.apply { addDuration=180;removeDuration=180;moveDuration=180 }
            }
            content.addView(list,LinearLayout.LayoutParams(-1,0,1f))
        } else {
            val box=column().apply { setPadding(dp(16),dp(4),dp(16),dp(24)) }
            content.addView(ScrollView(this).apply { addView(box) })
            summary=label(14).apply { setTextIsSelectable(true) }
            box.addView(summary)
            if(index==3) settings(box)
        }
        render(app.screen.value)
    }
    fun updateBatch() {
        select.text=if(multi)t("Hủy","Cancel") else t("Chọn","Select")
        batch.isVisible=multi
        batch.text=t("Thao tác","Apply")+" (${adapter.selected.size})"
    }
    private fun render(s:Screen) {
        status.text=app.status()+if(s.error.isBlank())"" else "\n⚠ "+s.error.take(140)
        if(tab==2) { summary.text=s.history.ifBlank { t("Chưa có thao tác","No actions") };return }
        if(tab==3) { summary.text="${app.processes.diagnostics} • ${s.period}s\n${app.remote.capabilities}\n${app.warning}";return }
        val q=query
        val f=filter
        val mode=sort
        val saved=order
        val locked=tab==1
        val running=s.rows.count { it.app.origin!=Origin.OTHER && it.processes.isNotEmpty() }
        summary.text=t("RAM trống","Available RAM")+" ${s.ram}\n"+t("Đang chạy","Running")+" ${if(app.remote.link==Link.READY && s.error.isBlank()) running else "—"}   •   "+t("Khóa","Locked")+" ${s.locks}   •   ${s.period}s"
        renderJob?.cancel()
        renderJob=lifecycleScope.launch {
            val rows=withContext(Dispatchers.Default) {
                val filtered=s.rows.filter { (!locked || it.lock.isNotEmpty()) && it.filter(f) && it.matches(q) &&
                    (it.app.origin!=Origin.OTHER || f==9 || q.isNotEmpty() || it.lock.isNotEmpty()) }
                val sorted=when(mode) {
                    1 -> filtered.sortedByDescending { it.rss?:-1 }
                    2 -> filtered.sortedByDescending { it.cpu?:-1.0 }
                    3 -> filtered.sortedByDescending { it.processes.size }
                    4 -> filtered.sortedBy { it.processes.minOfOrNull { p->p.importance }?:Int.MAX_VALUE }
                    else -> filtered.sortedWith(compareBy<Row> { it.app.origin!=Origin.USER }.thenBy { it.app.label.lowercase(Locale.ROOT) })
                }
                if(mode in 1..2 && saved.isNotEmpty()) sorted.sortedBy { saved[it.app.pkg]?:Int.MAX_VALUE } else sorted
            }
            if(mode in 1..2 && saved.isEmpty()) order=rows.mapIndexed { i,r->r.app.pkg to i }.toMap()
            adapter.submitList(rows)
        }
    }
    private fun choose(names:List<String>,apply:(Int)->Unit) {
        MaterialAlertDialogBuilder(this).setItems(names.toTypedArray()) { _,i -> apply(i) }.show()
    }
    private fun caption(a:Action)=when(a) {
        Action.STOP -> t("Dừng một lần","Force stop once")
        Action.LIMIT -> t("Hạn chế chạy nền","Restrict background")
        Action.BACKGROUND -> t("Tự dừng sau khi rời","Stop after leaving")
        Action.STRICT -> t("Chặn nghiêm ngặt","Strict stop")
        Action.DISABLE -> t("Vô hiệu hóa hoàn toàn","Disable for user")
        Action.UNLOCK -> t("Tạm mở khóa","Temporary unlock")
        Action.RESTORE -> t("Khôi phục","Restore")
    }
    private fun actionPicker() {
        if(adapter.selected.isEmpty()) return
        choose(Action.entries.map { caption(it) }) { confirm(adapter.selected.toList(),Action.entries[it]) }
    }
    fun detail(r:Row) {
        val a=r.app
        val sheet=BottomSheetDialog(this)
        val box=column().apply { setPadding(dp(20),dp(16),dp(20),dp(36)) }
        box.addView(label(20,true).apply { text=a.label })
        box.addView(label().apply {
            text="${a.pkg}\nUID ${a.uid} • user ${a.uid/100000} • ${a.origin}\n"+
                (if(a.enabled)"Enabled" else "Disabled")+(if(a.stopped)" • Stopped" else "")+"  ${r.lock}\n"+
                r.processes.joinToString("\n") { "PID ${it.pid} • UID ${it.uid} • ${it.state}\n${it.name} • RSS ${it.rss.takeIf { n->n>=0 }?:"—"} KiB" }
            setTextIsSelectable(true)
        })
        if(a.blocked) box.addView(label(16,true).apply { text=t("Được bảo vệ • chỉ đọc","Protected • read only") })
        for(action in Action.entries) {
            if(a.blocked && !(r.lock.isNotEmpty() && action==Action.RESTORE)) continue
            if(r.lock.isBlank() && action in listOf(Action.RESTORE,Action.UNLOCK)) continue
            box.addView(button(caption(action)) { sheet.dismiss();confirm(listOf(a.pkg),action) }.apply {
                if(action==Action.DISABLE || action==Action.STRICT) setTextColor(Color.rgb(200,65,55))
            })
        }
        if(a.origin!=Origin.OTHER) {
            box.addView(button(t("Mở ứng dụng","Launch")) { launch(a.pkg) })
            box.addView(button(t("Thông tin ứng dụng","App info")) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:${a.pkg}")))
            })
        }
        sheet.setContentView(ScrollView(this).apply { addView(box) })
        sheet.show()
    }
    fun confirm(names:List<String>,action:Action) {
        if(names.isEmpty())return
        val warning=when(action) {
            Action.DISABLE -> t("Không thể mở. Icon có thể mất. Thông báo, widget, đồng bộ, báo thức và tính năng phụ thuộc có thể ngừng.",
                "Launch blocked. Icon may disappear. Notifications, widgets, sync, alarms and dependent features may stop.")
            Action.LIMIT -> t("Đặt hai AppOps nền thành ignore. Không chặn mọi lần khởi chạy.","Set both background AppOps to ignore. Some launches remain possible.")
            Action.STRICT -> t("Dừng cả khi bạn mở app. Phụ thuộc giám sát. Có thể tạm mở khóa.","Stops even manual launches while monitored. Temporary unlock available.")
            Action.BACKGROUND -> t("Dừng ngay rồi theo dõi. Cho mở, dừng sau khi rời.","Stop now, allow launch, then stop after leaving.")
            Action.RESTORE -> t("Tắt tự động trước, kiểm tra xung đột rồi hoàn tác.","Turn off rules first, check for conflicts, then restore.")
            Action.UNLOCK -> t("Tạm bỏ qua tự dừng, giữ nguyên AppOps và trạng thái vô hiệu.","Pause auto-stop only. AppOps and disabled state stay unchanged.")
            else -> t("Có thể mở lại thủ công.","Manual relaunch is possible.")
        }
        val auto=action in listOf(Action.STRICT,Action.BACKGROUND)
        if(auto && Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) {
            requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS); return
        }
        val box=column().apply { setPadding(dp(20),0,dp(20),0) }
        fun number(title:String,key:String,default:Int):EditText {
            val input=EditText(this).apply {
                inputType=InputType.TYPE_CLASS_NUMBER;setText(prefs.getInt(key,default).toString())
            }
            box.addView(label().apply { text=title });box.addView(input);return input
        }
        val grace=if(action==Action.BACKGROUND)number(t("Chờ (giây)","Grace (s)"),"grace",15) else null
        val cooldown=if(auto)number("Cooldown (s)","cool",30) else null
        val minutes=if(action==Action.UNLOCK)number(t("Phút","Minutes"),"minutes",10) else null
        val text="$warning\n"+t("Android 15 có thể hủy PendingIntent khi buộc dừng. Không thể phục hồi.","Android 15 can cancel PendingIntents on force stop. They cannot be restored.")+
            "\n\nUser $currentUser • ${names.size}\n"+names.take(12).joinToString("\n")
        MaterialAlertDialogBuilder(this).setTitle(caption(action)).setMessage(text).setView(box)
            .setNegativeButton(android.R.string.cancel,null).setPositiveButton(caption(action)) { _,_ ->
                val g=grace?.text?.toString()?.toIntOrNull()?:15
                val cool=cooldown?.text?.toString()?.toIntOrNull()?:30
                val m=minutes?.text?.toString()?.toIntOrNull()?:10
                val cancel=action==Action.RESTORE || action==Action.UNLOCK
                if(cancel) app.recovery.cancelling.addAll(names)
                if (multi) {
                    multi=false
                    adapter.selected.clear()
                    updateBatch()
                    adapter.notifyItemRangeChanged(0,adapter.itemCount,1)
                }
                app.scope.launch {
                    val errors=app.mutex.withLock {
                    val failures=mutableListOf<String>()
                    try {
                        for(name in names) {
                            if (!app.visible && action!=Action.RESTORE) {
                                failures.add(t("Đã dừng khi đóng giao diện","Stopped when UI closed"))
                                break
                            }
                            runCatching { app.recovery.act(name,action,g,cool,m) }.onFailure { failures.add("$name • ${it.message}") }
                        }
                    } finally { if(cancel)app.recovery.cancelling.removeAll(names.toSet()) }
                    failures
                    }
                    app.wake()
                    withContext(Dispatchers.Main) {
                        if(!isDestroyed && !isFinishing && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                            if(errors.isEmpty()) message("✓") else MaterialAlertDialogBuilder(this@Main)
                                .setTitle(t("Không hoàn tất","Incomplete")).setMessage(errors.joinToString("\n"))
                                .setPositiveButton("OK",null).show()
                        }
                    }
                }
            }.show()
    }
    private fun allOff() {
        MaterialAlertDialogBuilder(this).setTitle(t("Tắt mọi quy tắc tự động?","Disable all automatic rules?"))
            .setPositiveButton("OK") { _,_ -> app.pause(true,true) }.setNegativeButton(android.R.string.cancel,null).show()
    }
    private fun settings(box:LinearLayout) {
        fun item(name:String,click:()->Unit) { box.addView(button(name,click)) }
        item(t("Kết nối / xin quyền Shizuku","Connect / request Shizuku")) { permission() }
        item(t("Tạm dừng giám sát","Pause monitoring")) { app.pause(true) }
        item(t("Tiếp tục giám sát","Resume monitoring")) { app.pause(false) }
        item(t("Tắt tất cả quy tắc tự động","Stop all automatic rules")) { allOff() }
        item(t("Xuất sao lưu và lệnh ADB / Rish","Export backup and ADB / Rish commands")) { export.launch("${getString(R.string.app_name)}-recovery.txt") }
        item(t("Nhập cặp Rish chính thức","Import official Rish pair")) { importer.launch(arrayOf("*/*")) }
        item(t("Kiểm tra Rish • id -u","Test Rish • id -u")) { work { app.remote.rish.verify() } }
        item(t("Chọn backend","Backend")) {
            choose(listOf("Shizuku Binder","Shizuku polling","Rish")) { i ->
                work {
                    if(i==2) {
                        check(app.db.records().none { it.rule.mode.isNotEmpty() }) { "Auto rules" }
                        app.remote.rish.verify()
                    }
                    app.remote.close()
                    app.remote.useRish=i==2
                    prefs.edit().putBoolean("rish",i==2).putBoolean("poll",i==1).commit()
                }
            }
        }
        item(t("Giao diện","Appearance")) {
            choose(t("Hệ thống|Sáng|Tối","System|Light|Dark").split('|')) { i ->
                prefs.edit().putInt("theme",listOf(-1,1,2)[i]).apply();recreate()
            }
        }
        item("Tiếng Việt / English") { prefs.edit().putBoolean("en",!prefs.getBoolean("en",false)).apply();recreate() }
        box.addView(label().apply {
            text=t("CPU 100% = một lõi. Tổng RSS có thể đếm trùng trang chia sẻ. — là chưa đo được. Quy tắc tự dừng phụ thuộc Shizuku và giám sát. Sau khởi động lại hãy mở cả hai. ColorOS có thể hạn chế chạy nền và quyền shell. Kiểm tra pin, chạy nền và Permission Monitoring thủ công. Nếu Rish bị chặn, sao chép cặp chính thức vào HOME của Termux, chmod 400 rish_shizuku.dex rồi chạy",
                "CPU 100% = one core. RSS sums can count shared pages twice. — means unavailable. Auto rules require monitoring and Shizuku. Reopen both after reboot. Check ColorOS battery, background access and Permission Monitoring manually. If blocked, copy both files to Termux HOME, chmod 400 rish_shizuku.dex then run")+
                "\nRISH_APPLICATION_ID=com.termux sh ~/rish -c id"
            setTextIsSelectable(true)
        })
    }
}
