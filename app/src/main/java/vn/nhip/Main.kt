package vn.nhip

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.text.InputType
import android.view.*
import android.view.animation.*
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.widget.TextViewCompat
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.*
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.*
import androidx.recyclerview.widget.*
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.button.MaterialButton
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import rikka.shizuku.Shizuku
import java.util.Locale

private const val NAV_SPACE=88
/** Actions that take an app out of the process list; their rows crumble into dust. */
private val KILLS=setOf(Action.STOP,Action.BACKGROUND,Action.STRICT,Action.DISABLE)

class Main:AppCompatActivity() {
    val app get()=application as Nhip
    private fun t(vi:String,en:String)=app.t(vi,en)
    private val adapter by lazy { Rows(this,lifecycleScope) }
    private lateinit var content:FrameLayout
    private lateinit var status:TextView
    private lateinit var summary:TextView
    private lateinit var history:TextView
    private lateinit var diagnostics:TextView
    private lateinit var ramValue:TextView
    private lateinit var ramBar:RamBar
    private lateinit var views:PillTabs
    private lateinit var nav:PillTabs
    private lateinit var batch:MaterialButton
    private lateinit var selectionBar:LinearLayout
    private lateinit var select:MaterialButton
    private lateinit var list:RecyclerView
    private val pages=ArrayList<View>()
    lateinit var pull:SwipeRefreshLayout
        private set
    private var reloadJob:Job?=null
    private var tab=0
    var multi=false
    private var query=""
    private var filter:Set<Facet> = Facet.defaults
    private var saved:Set<Facet>? = null
    private var view=ViewMode.RUNNING
    private val temporary=HashMap<ViewMode,Set<Facet>>()
    private lateinit var empty:TextView
    private var rowAnimator:RecyclerView.ItemAnimator?=null
    private lateinit var dust:Dust
    private val vanishing=HashSet<String>()
    private lateinit var filterButton:MaterialButton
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
    private fun failure(text:String) { ask(t("Không hoàn tất","Incomplete"),text,cancel=false) }
    private fun work(block:()->Unit) {
        lifecycleScope.launch {
            val error=withContext(Dispatchers.IO) { app.mutex.withLock { runCatching(block).exceptionOrNull() } }
            app.wake()
            if(error==null) window.decorView.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            else failure(error.message?:error.toString())
        }
    }
    override fun onCreate(state:Bundle?) {
        delegate.localNightMode=prefs.getInt("theme",AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        super.onCreate(state)
        filter=Facet.load(prefs.getStringSet("process_filters",null))
        saved=prefs.getStringSet("saved_filters",null)?.let { Facet.load(it) }
        WindowCompat.setDecorFitsSystemWindows(window,false)
        val frame=FrameLayout(this).apply { setBackgroundColor(color(R.color.bg)) }
        val root=column()
        frame.addView(root,FrameLayout.LayoutParams(-1,-1))
        ViewCompat.setOnApplyWindowInsetsListener(frame) { v,i ->
            val pad=i.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(pad.left,pad.top,pad.right,pad.bottom);i
        }
        root.addView(header(),LinearLayout.LayoutParams(-1,-2))
        content=FrameLayout(this)
        root.addView(content,LinearLayout.LayoutParams(-1,0,1f))
        pages.add(processesPage())
        pages.add(historyPage())
        pages.add(settingsPage())
        pages.forEach { content.addView(it,FrameLayout.LayoutParams(-1,-1));it.isVisible=false }
        tab=state?.getInt("tab")?:0
        pages[tab].isVisible=true
        app.history=tab==1
        nav=PillTabs(this,listOf(t("Tiến trình","Processes"),t("Lịch sử","History"),t("Cài đặt","Settings")),
            listOf(R.drawable.ic_tab_processes,R.drawable.ic_tab_history,R.drawable.ic_tab_settings),tab) { page(it) }
        nav.backdrop=content
        frame.addView(nav,FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM).apply { setMargins(dp(8),0,dp(8),dp(2)) })
        setContentView(frame)
        dust=Dust(this)
        findViewById<ViewGroup>(android.R.id.content).addView(dust,ViewGroup.LayoutParams(-1,-1))
        val light=resources.getBoolean(R.bool.light_bars)
        window.statusBarColor=color(android.R.color.transparent)
        window.navigationBarColor=color(R.color.bg)
        WindowCompat.getInsetsController(window,frame).apply {
            isAppearanceLightStatusBars=light
            isAppearanceLightNavigationBars=light
        }
        onBackPressedDispatcher.addCallback(this,object:OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    multi -> selectMode(false)
                    tab!=0 -> page(0)
                    view!=ViewMode.RUNNING -> show(ViewMode.RUNNING)
                    else -> { isEnabled=false;onBackPressedDispatcher.onBackPressed();isEnabled=true }
                }
            }
        })
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { app.screen.collect { render(it) } } }
    }
    override fun onSaveInstanceState(state:Bundle) { super.onSaveInstanceState(state);state.putInt("tab",tab) }

    private fun keepAlive() {
        if(getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) return
        runCatching { startActivity(Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            android.net.Uri.parse("package:$packageName"))) }
    }

    private fun header()=column().apply {
        setPadding(dp(20),dp(12),dp(16),dp(8))
        addView(label(24,true).apply {
            setText(R.string.app_name)
            letterSpacing=-.015f
            setOnClickListener { permission() }
        })
        status=label(12,true).apply {
            setPadding(dp(12),dp(8),dp(14),dp(8))
            minHeight=dp(36); gravity=Gravity.CENTER_VERTICAL
            compoundDrawablePadding=dp(8)
            background=frosted(color(R.color.glass_fill),18)
            setOnClickListener { if(app.recovery.paused) app.pause(false) else permission() }
            bouncy()
        }
        addView(status,LinearLayout.LayoutParams(-2,-2).apply { topMargin=dp(8) })
    }

    private fun processesPage():View {
        val page=column()
        val card=column().apply {
            setPadding(dp(16),dp(14),dp(16),dp(14))
            background=rounded(color(R.color.surface),22,color(R.color.stroke))
        }
        ramValue=label(20,true)
        card.addView(ramValue)
        ramBar=RamBar(this)
        card.addView(ramBar,LinearLayout.LayoutParams(-1,dp(7)).apply { topMargin=dp(10) })
        summary=label(12).apply { setTextColor(color(R.color.sub)) }
        card.addView(summary,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(9) })
        page.addView(card,LinearLayout.LayoutParams(-1,-2).apply { setMargins(dp(12),0,dp(12),dp(8)) })
        val search=EditText(this).apply {
            hint=t("Tìm tên, gói, PID, UID","Search name, package, PID, UID")
            isSingleLine=true; textSize=14f
            typeface=font(R.font.bvp_regular)
            setTextColor(color(R.color.ink)); setHintTextColor(color(R.color.sub))
            background=rounded(color(R.color.surface2),16)
            setPadding(dp(14),0,dp(14),0); minHeight=dp(48)
            compoundDrawablePadding=dp(10)
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_search,0,0,0)
            TextViewCompat.setCompoundDrawableTintList(this,ColorStateList.valueOf(color(R.color.sub)))
            doAfterTextChanged { query=it.toString().trim();render(app.screen.value) }
        }
        page.addView(search,LinearLayout.LayoutParams(-1,-2).apply { setMargins(dp(12),0,dp(12),dp(8)) })
        views=PillTabs(this,listOf(t("Đang chạy","Running"),t("Đã dừng","Stopped"),t("Quy tắc","Rules")),null) {
            show(ViewMode.entries[it])
        }
        page.addView(views,LinearLayout.LayoutParams(-1,-2).apply { setMargins(dp(6),-dp(6),dp(6),dp(2)) })
        val tools=horizontal().apply { setPadding(dp(12),0,dp(12),dp(6)) }
        fun tool(button:MaterialButton,last:Boolean=false) {
            // One line each: a narrow screen used to break "Select" in two.
            button.maxLines=1;button.iconPadding=if(button.text.isNullOrEmpty()) 0 else dp(4)
            button.setPadding(dp(6),dp(6),dp(6),dp(6))
            tools.addView(button,LinearLayout.LayoutParams(0,-2,1f).apply { if(!last) rightMargin=dp(8) })
        }
        filterButton=button(filterCaption()) {
            showFilters(filterButton,facets(),query,view,saved,::setFilters)
        }.apply { setIconResource(R.drawable.ic_filter) }
        tool(filterButton)
        tool(button(t("Xếp","Sort")) {}.apply {
            setIconResource(R.drawable.ic_sort)
            setOnClickListener { dropMenu(this,sorts(),sort) { sort=it;order=emptyMap();render(app.screen.value);list.scheduleLayoutAnimation() } }
        })
        select=button(t("Chọn","Select")) { selectMode(!multi) }.apply { setIconResource(R.drawable.ic_select) }
        tool(select)
        val more=button("") {}.apply {
            setIconResource(R.drawable.ic_more)
            iconPadding=0
            contentDescription=t("Thêm","More")
            setOnClickListener {
                dropMenu(this,listOf(t("Làm mới","Refresh"),t("Khôi phục hết","Restore all"),t("Tắt tự động","Auto off")),
                    danger=setOf(2)) { i ->
                    when(i) {
                        0 -> { app.packages.dirty=true;app.wake() }
                        1 -> restoreAll()
                        else -> allOff()
                    }
                }
            }
        }
        tools.addView(more,LinearLayout.LayoutParams(dp(52),-2).apply { leftMargin=dp(8) })
        page.addView(tools)
        empty=label(14).apply {
            gravity=Gravity.CENTER
            setTextColor(color(R.color.sub))
            setPadding(dp(32),dp(40),dp(32),dp(16))
            isVisible=false
        }
        list=RecyclerView(this).also {
            it.layoutManager=LinearLayoutManager(this)
            it.adapter=adapter
            it.clipToPadding=false
            it.setPadding(0,0,0,dp(NAV_SPACE))
            (it.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations=false
            it.itemAnimator?.apply { addDuration=220;removeDuration=160;moveDuration=280 }
            rowAnimator=it.itemAnimator
            it.layoutAnimation=LayoutAnimationController(AnimationSet(true).apply {
                addAnimation(TranslateAnimation(0f,0f,dp(28).toFloat(),0f))
                addAnimation(AlphaAnimation(0f,1f))
                duration=330
                interpolator=OvershootInterpolator(1.3f)
            },.08f)
        }
        pull=SwipeRefreshLayout(this).apply {
            setColorSchemeColors(color(R.color.accent))
            setProgressBackgroundColorSchemeColor(color(R.color.surface))
            addView(FrameLayout(this@Main).apply {
                addView(list)
                addView(empty,FrameLayout.LayoutParams(-1,-2,Gravity.TOP))
            })
            setOnChildScrollUpCallback { _,_ -> list.canScrollVertically(-1) }
            setOnRefreshListener {
                reloadJob=lifecycleScope.launch {
                    val started=SystemClock.elapsedRealtime()
                    try {
                        withContext(Dispatchers.IO) {
                            app.mutex.withLock {
                                app.packages.dirty=true
                                app.refreshAfterChange()
                            }
                        }
                        order=emptyMap()
                        render(app.screen.value)
                        // Make a fast refresh visible without delaying the updated rows.
                        delay(400L-(SystemClock.elapsedRealtime()-started))
                    } finally {
                        isRefreshing=false
                    }
                }
            }
        }
        page.addView(pull,LinearLayout.LayoutParams(-1,0,1f))
        batch=button("",Tone.ACCENT) { actionPicker() }
        selectionBar=horizontal().apply {
            setPadding(dp(12),dp(8),dp(12),dp(NAV_SPACE))
            weight(button(t("Chọn tất cả","Select all")) { selectAll() })
            addView(View(this@Main),dp(8),1)
            weight(batch)
            isVisible=false
        }
        page.addView(selectionBar)
        return page
    }

    private fun scrolling(box:LinearLayout)=ScrollView(this).apply {
        isFillViewport=false
        clipToPadding=false
        addView(box)
    }
    private fun section(box:LinearLayout,title:String?):LinearLayout {
        val card=column().apply {
            setPadding(dp(14),dp(14),dp(14),dp(8))
            background=rounded(color(R.color.surface),22,color(R.color.stroke))
        }
        if(title!=null) card.addView(label(13,true).apply { text=title;setTextColor(color(R.color.sub));setPadding(dp(4),0,0,dp(10)) })
        box.addView(card,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(10) })
        return card
    }
    private fun historyPage():View {
        val box=column().apply { setPadding(dp(12),0,dp(12),dp(NAV_SPACE)) }
        history=label(13).apply { setTextIsSelectable(true);setLineSpacing(dp(4).toFloat(),1f);setPadding(dp(4),0,dp(4),dp(8)) }
        section(box,t("Lịch sử thao tác","Action history")).addView(history)
        return scrolling(box)
    }
    private fun settingsPage():View {
        val box=column().apply { setPadding(dp(12),0,dp(12),dp(NAV_SPACE)) }
        settings(box)
        return scrolling(box)
    }

    private fun page(index:Int) {
        if(index==tab) return
        val direction=if(index>tab) 1 else -1
        val old=pages[tab]
        val next=pages[index]
        if(multi) selectMode(false)
        tab=index;app.history=index==1;app.wake()
        currentFocus?.clearFocus()
        nav.select(index)
        pages.forEach { it.animate().cancel();if(it!==old && it!==next) it.isVisible=false }
        next.isVisible=true
        if(motionOn()) {
            // Fade through: the old page is gone before the new one shows, so they never overlap.
            next.translationX=direction*dp(28).toFloat()
            next.scaleX=.93f;next.scaleY=.93f
            next.alpha=0f
            next.spring(DynamicAnimation.TRANSLATION_X,0f,340f,.66f)
            next.spring(DynamicAnimation.SCALE_X,1f,340f,.58f)
            next.spring(DynamicAnimation.SCALE_Y,1f,340f,.58f)
            next.animate().alpha(1f).setStartDelay(80).setDuration(180).start()
            old.animate().alpha(0f).scaleX(.97f).scaleY(.97f).setStartDelay(0).setDuration(80)
                .withEndAction { if(pages[tab]!==old) old.isVisible=false }.start()
        } else {
            next.translationX=0f;next.scaleX=1f;next.scaleY=1f;next.alpha=1f;old.isVisible=false
        }
        render(app.screen.value)
    }

    private fun facets()=temporary[view]?:view.preset(filter)
    private fun show(next:ViewMode) {
        if(next==view) return
        val direction=if(next.ordinal>view.ordinal) 1 else -1
        view=next
        views.select(next.ordinal)
        if(multi) selectMode(false)
        temporary.clear()
        order=emptyMap()
        filterButton.text=filterCaption()
        // Drop the old rows at once; a fading row would sit on top of the next view's content.
        list.itemAnimator=null
        adapter.submitList(null)
        empty.isVisible=false
        list.scrollToPosition(0)
        if(motionOn()) {
            pull.translationX=direction*dp(64).toFloat()
            pull.spring(DynamicAnimation.TRANSLATION_X,0f,320f,.62f)
        }
        list.scheduleLayoutAnimation()
        render(app.screen.value)
    }
    private fun selectMode(value:Boolean) {
        if(multi==value) return
        multi=value
        // The selection buttons take over the space kept clear for the tab bar.
        list.setPadding(0,0,0,dp(if(value) 8 else NAV_SPACE))
        adapter.selected.clear()
        updateBatch()
        adapter.notifyItemRangeChanged(0,adapter.itemCount,1)
        if(value) {
            selectionBar.translationY=dp(64).toFloat()
            selectionBar.spring(DynamicAnimation.TRANSLATION_Y,0f,420f,.55f)
        }
    }
    private fun selectAll() {
        val names=adapter.currentList.filter { it.app.canTarget(currentUser) }.map { it.app.pkg }
        if(adapter.selected.size==names.size) adapter.selected.clear() else adapter.selected.addAll(names)
        updateBatch()
        adapter.notifyItemRangeChanged(0,adapter.itemCount,1)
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
    private fun filterCaption()=t("Lọc","Filter")+if(facets()==view.preset(Facet.defaults)) "" else " •"
    private fun store(next:Set<Facet>,keep:Set<Facet>?) {
        filter=next;saved=keep
        prefs.edit().putStringSet("process_filters",next.map { it.name }.toSet())
            .putStringSet("saved_filters",keep?.map { it.name }?.toSet()).apply()
    }
    private fun refilter() {
        filterButton.text=filterCaption()
        order=emptyMap()
        if(multi) selectMode(false)
        list.scrollToPosition(0)
        list.scheduleLayoutAnimation()
        render(app.screen.value)
    }
    private fun setFilters(next:Set<Facet>) {
        if(view!=ViewMode.RUNNING) { temporary[view]=next;refilter();return }
        val before=filter
        store(next,rememberFilter(before,next,saved))
        refilter()
        if(next==Facet.defaults && before!=Facet.defaults) {
            Snackbar.make(content,t("Đã về mặc định","Defaults applied"),8000)
                .setAction(t("Hoàn tác","Undo")) { store(before,saved);refilter() }
                .setBackgroundTint(color(R.color.surface2)).setTextColor(color(R.color.ink))
                .setActionTextColor(color(R.color.accent)).setAnchorView(nav).show()
        }
    }
    private fun restoreAll() {
        confirm(app.screen.value.rows.filter { it.lock.isNotBlank() }.map { it.app.pkg },Action.RESTORE)
    }
    private fun sorts()=t("Tên|RAM|CPU|Số tiến trình|Trạng thái","Name|RAM|CPU|Processes|State").split("|")
    fun updateBatch() {
        select.text=if(multi)t("Hủy","Cancel") else t("Chọn","Select")
        selectionBar.isVisible=multi
        batch.text=t("Thao tác","Apply")+" (${adapter.selected.size})"
    }
    private fun render(s:Screen) {
        val link=app.remote.link
        status.text=app.status()+if(s.error.isBlank())"" else "\n⚠ "+s.error.take(140)
        val dot=rounded(color(when {
            link==Link.READY && s.error.isBlank() -> R.color.ok
            link==Link.OFF || link==Link.LOST || link==Link.MISSING -> R.color.danger
            else -> R.color.warn
        }),5).apply { setSize(dp(9),dp(9)) }
        status.setCompoundDrawablesRelativeWithIntrinsicBounds(dot,null,null,null)
        if(tab==1) { history.text=s.history.ifBlank { t("Chưa có thao tác","No actions") };return }
        if(tab==2) { diagnostics.text="${app.processes.diagnostics} • ${s.period}s\n${app.remote.capabilities}\n${app.warning}";return }
        val q=query
        val mode=view
        val f=facets()
        val order_=sort
        val frozen=order
        renderJob?.cancel()
        renderJob=lifecycleScope.launch {
            val rows=withContext(Dispatchers.Default) {
                val filtered=s.rows.filter { mode.accepts(it) && it.shown(f) && it.matches(q) }
                val sorted=when(order_) {
                    1 -> filtered.sortedByDescending { it.rss?:-1 }
                    2 -> filtered.sortedByDescending { it.cpu?:-1.0 }
                    3 -> filtered.sortedByDescending { it.processes.size }
                    4 -> filtered.sortedBy { it.processes.minOfOrNull { p->p.importance }?:Int.MAX_VALUE }
                    else -> filtered.sortedWith(compareBy<Row> { it.app.origin!=Origin.USER }.thenBy { it.app.label.lowercase(Locale.ROOT) })
                }
                if(order_ in 1..2 && frozen.isNotEmpty()) sorted.sortedBy { frozen[it.app.pkg]?:Int.MAX_VALUE } else sorted
            }
            if(order_ in 1..2 && frozen.isEmpty()) order=rows.mapIndexed { i,r->r.app.pkg to i }.toMap()
            val memory=s.ram.removeSuffix(" MiB").split(" / ").mapNotNull { it.toFloatOrNull() }
            if(memory.size==2 && memory[1]>0) {
                ramValue.text=t("RAM trống","Free RAM")+"  ${memory[0].toInt()} MiB"
                ramBar.show(1f-memory[0]/memory[1])
                ramBar.contentDescription=s.ram
            } else ramValue.text=t("RAM trống","Free RAM")+"  —"
            val caption=when {
                mode==ViewMode.STOPPED -> t("Đã dừng / tắt","Stopped / disabled")
                mode==ViewMode.RULES -> t("Có quy tắc","With rules")
                f==Facet.defaults -> t("App chạy nền","Background apps")
                else -> t("Kết quả","Results")
            }
            summary.text="$caption ${rows.size}  •  "+t("Quy tắc","Rules")+" ${s.locks}  •  ${s.period}s"
            val crumbling=vanishing.isNotEmpty() && crumble(rows)
            val appearing=rows.isEmpty() && !empty.isVisible
            empty.isVisible=rows.isEmpty()
            if(appearing && motionOn()) {
                empty.alpha=0f;empty.translationY=dp(24).toFloat()
                // The message waits until the last grains have left the space it takes.
                empty.animate().alpha(1f).setStartDelay(if(crumbling) 850L else 0L).setDuration(200).start()
                empty.spring(DynamicAnimation.TRANSLATION_Y,0f,320f,.5f)
            }
            if(rows.isEmpty()) empty.text=when {
                app.remote.link!=Link.READY -> t("Chạm trạng thái Shizuku để kết nối.","Tap the Shizuku status to connect.")
                s.error.isNotBlank() -> t("Không đọc được tiến trình.","Process list unavailable.")
                q.isNotBlank() || f!=mode.preset(Facet.defaults) -> t("Không có kết quả. Chạm Lọc để điều chỉnh.","No matches. Tap Filter to adjust.")
                mode==ViewMode.STOPPED -> t("Chưa có app nào bị dừng hoặc vô hiệu hóa.","No stopped or disabled apps.")
                mode==ViewMode.RULES -> t("Chưa có quy tắc nào.","No rules yet.")
                s.rows.any { it.activity==Facet.UNKNOWN && it.app.origin==Origin.USER } ->
                    t("Không rõ trạng thái nền. Chọn Có PID trong Lọc để xem.","Background state unavailable. Select Running in Filter.")
                else -> t("Không có app bên thứ ba đang chạy nền.","No third-party apps running in the background.")
            }
            if(multi && adapter.selected.retainAll(rows.mapTo(hashSetOf()) { it.app.pkg })) updateBatch()
            val first=adapter.itemCount==0 && rows.isNotEmpty()
            // Posted so the animator returns only after this list has been laid out.
            adapter.submitList(rows) { list.post { if(list.itemAnimator==null) list.itemAnimator=rowAnimator } }
            if(first) list.scheduleLayoutAnimation()
        }
    }
    /** Before the new list lands, turn the rows that are leaving because of a kill into dust. */
    private fun crumble(next:List<Row>):Boolean {
        val staying=next.mapTo(HashSet()) { it.app.pkg }
        var burst=false
        adapter.currentList.forEachIndexed { index,row ->
            val pkg=row.app.pkg
            if(pkg in staying || pkg !in vanishing) return@forEachIndexed
            vanishing.remove(pkg)
            val view=list.findViewHolderForAdapterPosition(index)?.itemView?:return@forEachIndexed
            if(tab==0 && dust.burst(view,list)) { view.alpha=0f;burst=true }
        }
        // The rows below wait for the dust before they close the gap.
        list.itemAnimator?.removeDuration=if(burst) 620L else 160L
        return burst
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
        dropMenu(batch,Action.entries.map { caption(it) },
            danger=setOf(Action.STRICT.ordinal,Action.DISABLE.ordinal)) { confirm(adapter.selected.toList(),Action.entries[it]) }
    }
    fun detail(r:Row,from:View) {
        val a=r.app
        val sheet=Overlay(this,Enter.GROW,from)
        val box=column().apply { setPadding(dp(18),dp(18),dp(18),dp(18)) }
        box.addView(horizontal().apply {
            val cached=adapter.icons.get("${a.pkg}:${a.stamp}")
            addView(ImageView(this@Main).apply {
                setImageDrawable(cached?.newDrawable(resources)?:this@Main.getDrawable(R.drawable.nhip))
            },dp(48),dp(48))
            weight(column().apply {
                setPadding(dp(14),0,0,0)
                addView(label(19,true).apply { text=a.label })
                addView(label(12).apply { text=a.pkg;setTextColor(color(R.color.sub));setTextIsSelectable(true) })
            })
        },LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(14) })
        fun add(view:View) { box.addView(view,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(8) }) }
        // Restore first when a rule exists, then stops, then the two heavy actions.
        for(action in Action.entries.sortedBy { if(it==Action.RESTORE) -1 else it.ordinal }) {
            if(!a.canTarget(currentUser) && !(r.lock.isNotEmpty() && action==Action.RESTORE)) continue
            if(r.lock.isBlank() && action in listOf(Action.RESTORE,Action.UNLOCK)) continue
            val tone=when(action) {
                Action.DISABLE,Action.STRICT -> Tone.DANGER
                Action.RESTORE -> Tone.ACCENT
                else -> Tone.PLAIN
            }
            add(button(caption(action),tone) { sheet.dismiss();confirm(listOf(a.pkg),action) })
        }
        if(a.origin!=Origin.OTHER) add(horizontal().apply {
            weight(button(t("Mở ứng dụng","Launch"),Tone.GHOST) { launch(a.pkg) })
            weight(button(t("Thông tin ứng dụng","App info"),Tone.GHOST) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:${a.pkg}")))
            })
        })
        add(label(12).apply {
            text="UID ${a.uid} • user ${a.uid/100000} • ${a.origin}\n"+
                (if(a.enabled)"Enabled" else "Disabled")+(if(a.stopped)" • Stopped" else "")+"  ${r.lock}\n"+
                r.processes.joinToString("\n") { "PID ${it.pid} • UID ${it.uid} • ${it.state}\n${it.name} • RSS ${it.rss.takeIf { n->n>=0 }?:"—"} KiB" }
            setTextColor(color(R.color.sub))
            setTextIsSelectable(true)
            setPadding(dp(12),dp(12),dp(12),dp(12))
            background=rounded(color(R.color.surface2),16)
        })
        if(r.partialRss) add(label(12).apply {
            text=t("≥ là tổng RAM tối thiểu vì có PID chưa đọc được.","≥ is a lower bound because some PIDs lack RAM data.")
        })
        sheet.content(ScrollView(this).apply { addView(box) })
        sheet.show()
    }
    fun confirm(names:List<String>,action:Action) {
        if(names.isEmpty())return
        val warning=when(action) {
            Action.DISABLE -> t("Không thể mở. Icon có thể mất. Thông báo, widget, đồng bộ, báo thức và tính năng phụ thuộc có thể ngừng.",
                "Launch blocked. Icon may disappear. Notifications, widgets, sync, alarms and dependent features may stop.")
            Action.LIMIT -> t("Đặt hai AppOps nền thành ignore. Không chặn mọi lần khởi chạy.","Set both background AppOps to ignore. Some launches remain possible.")
            Action.STRICT -> t("Dừng cả khi bạn mở app. Phụ thuộc giám sát. Có thể tạm mở khóa.","Stops even manual launches while monitored. Temporary unlock available.")
            Action.BACKGROUND -> t("Dừng ngay và chặn chạy nền. Bạn vẫn mở được; rời đi là bị dừng, tự bật lại cũng bị dừng ngay. Thông báo và cuộc gọi đến của app sẽ không tới.",
                "Stops now and blocks background work. You can still open it; it is stopped after you leave, and again at once if it restarts itself. Its notifications and incoming calls will not arrive.")
            Action.RESTORE -> t("Tắt tự động trước, kiểm tra xung đột rồi hoàn tác.","Turn off rules first, check for conflicts, then restore.")
            Action.UNLOCK -> t("Tạm bỏ qua tự dừng, giữ nguyên AppOps và trạng thái vô hiệu.","Pause auto-stop only. AppOps and disabled state stay unchanged.")
            else -> t("Có thể mở lại thủ công.","Manual relaunch is possible.")
        }
        val auto=action in listOf(Action.STRICT,Action.BACKGROUND)
        if(auto && Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) {
            requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS); return
        }
        val box=column()
        fun number(title:String,key:String,default:Int):EditText {
            val input=EditText(this).apply {
                inputType=InputType.TYPE_CLASS_NUMBER;setText(prefs.getInt(key,default).toString())
                setTextColor(color(R.color.ink))
            }
            box.addView(label().apply { text=title });box.addView(input);return input
        }
        val grace=if(action==Action.BACKGROUND)number(t("Chờ (giây)","Grace (s)"),"grace",15) else null
        val minutes=if(action==Action.UNLOCK)number(t("Phút","Minutes"),"minutes",10) else null
        val targets=names.toHashSet()
        val caution=app.screen.value.rows.any { row ->
            row.app.pkg in targets && (row.app.sensitive || row.processes.any { it.fgs || it.importance==125 })
        }
        val risk=if(caution && action !in listOf(Action.UNLOCK,Action.RESTORE))
            t("Có gói hệ thống, dịch vụ đang hoạt động hoặc UID dùng chung. Thao tác có thể ngắt kết nối, ảnh hưởng ứng dụng khác hoặc làm máy mất ổn định.",
              "System, active service or shared UID. This may interrupt connectivity, affect other apps or destabilize the device.")+"\n\n" else ""
        val text="$risk$warning\n"+t("Android 15 có thể hủy PendingIntent khi buộc dừng. Không thể phục hồi.","Android 15 can cancel PendingIntents on force stop. They cannot be restored.")+
            "\n\nUser $currentUser • ${names.size}\n"+names.take(12).joinToString("\n")
        ask(caption(action),text,box,caption(action),danger=action in listOf(Action.DISABLE,Action.STRICT)) {
                val g=grace?.text?.toString()?.toIntOrNull()?:15
                val m=minutes?.text?.toString()?.toIntOrNull()?:10
                // A new rule is useless while monitoring is paused or the system kills the monitor.
                if(auto) { if(app.recovery.paused) app.pause(false); keepAlive() }
                val cancel=action==Action.RESTORE || action==Action.UNLOCK
                if(cancel) app.recovery.cancelling.addAll(names)
                selectMode(false)
                if(action in KILLS) vanishing.addAll(names)
                app.scope.launch {
                    val errors=app.mutex.withLock {
                    val failures=mutableListOf<String>()
                    try {
                        for(name in names) {
                            if (!app.visible && action!=Action.RESTORE) {
                                failures.add(t("Đã dừng khi đóng giao diện","Stopped when UI closed"))
                                break
                            }
                            runCatching { app.perform(name,action,g,30,m) }.onFailure { failures.add("$name • ${it.message}") }
                        }
                    } finally { if(cancel)app.recovery.cancelling.removeAll(names.toSet()) }
                    failures
                    }
                    app.wake()
                    withContext(Dispatchers.Main) {
                        if(!isDestroyed && !isFinishing && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                            if(errors.isNotEmpty()) failure(errors.joinToString("\n"))
                        }
                        // A row that stayed in the list must not crumble on some later change.
                        window.decorView.postDelayed({ vanishing.removeAll(targets) },1500)
                    }
                }
        }
    }
    private fun allOff() {
        ask(t("Tắt mọi quy tắc tự động?","Disable all automatic rules?"),null,danger=true) { app.pause(true,true) }
    }
    private fun settings(box:LinearLayout) {
        fun LinearLayout.item(name:String,tone:Tone=Tone.PLAIN,click:()->Unit) {
            addView(button(name,tone,click),LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(6) })
        }
        section(box,t("Giao diện","Appearance")).apply {
            val modes=listOf(-1,1,2)
            val current=modes.indexOf(prefs.getInt("theme",-1)).coerceAtLeast(0)
            addView(PillTabs(this@Main,t("Hệ thống|Sáng|Tối","System|Light|Dark").split('|'),null,current) { i ->
                prefs.edit().putInt("theme",modes[i]).apply()
                postDelayed({ recreate() },320)
            },LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(8) })
            item("Tiếng Việt / English") { prefs.edit().putBoolean("en",!prefs.getBoolean("en",false)).apply();recreate() }
        }
        section(box,t("Kết nối","Connection")).apply {
            item(t("Kết nối / xin quyền Shizuku","Connect / request Shizuku"),Tone.ACCENT) { permission() }
            lateinit var backend:MaterialButton
            backend=button(t("Chọn backend","Backend")) {
                dropMenu(backend,listOf("Shizuku Binder","Shizuku polling","Rish")) { i ->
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
            addView(backend,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(6) })
            item(t("Nhập cặp Rish chính thức","Import official Rish pair")) { importer.launch(arrayOf("*/*")) }
            item(t("Kiểm tra Rish • id -u","Test Rish • id -u")) { work { app.remote.rish.verify() } }
        }
        section(box,t("Giám sát","Monitoring")).apply {
            item(t("Tạm dừng giám sát","Pause monitoring")) { app.pause(true) }
            item(t("Tiếp tục giám sát","Resume monitoring")) { app.pause(false) }
            item(t("Tắt tất cả quy tắc tự động","Stop all automatic rules"),Tone.DANGER) { allOff() }
        }
        section(box,t("Sao lưu & khôi phục","Backup & restore")).apply {
            item(t("Khôi phục tất cả thay đổi","Restore all changes")) { restoreAll() }
            item(t("Xuất sao lưu và lệnh ADB / Rish","Export backup and ADB / Rish commands")) { export.launch("${getString(R.string.app_name)}-recovery.txt") }
        }
        section(box,t("Chẩn đoán","Diagnostics")).apply {
            diagnostics=label(12).apply { setTextIsSelectable(true);setPadding(dp(4),0,dp(4),dp(10)) }
            addView(diagnostics)
            addView(label(12).apply {
                text=t("CPU 100% = một lõi. Tổng RSS có thể đếm trùng trang chia sẻ. — là chưa đo được. Quy tắc tự dừng phụ thuộc Shizuku và giám sát. Sau khởi động lại hãy bật lại Shizuku, giám sát tự chạy. ColorOS có thể hạn chế chạy nền và quyền shell. Kiểm tra pin, chạy nền và Permission Monitoring thủ công. Nếu Rish bị chặn, sao chép cặp chính thức vào HOME của Termux, chmod 400 rish_shizuku.dex rồi chạy",
                    "CPU 100% = one core. RSS sums can count shared pages twice. — means unavailable. Auto rules require monitoring and Shizuku. After a reboot start Shizuku again; monitoring resumes by itself. Check ColorOS battery, background access and Permission Monitoring manually. If blocked, copy both files to Termux HOME, chmod 400 rish_shizuku.dex then run")+
                    "\nRISH_APPLICATION_ID=com.termux sh ~/rish -c id"
                setTextColor(color(R.color.sub))
                setTextIsSelectable(true)
                setPadding(dp(4),0,dp(4),dp(8))
            })
        }
    }
}
