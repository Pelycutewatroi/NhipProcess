package vn.nhip

import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewAnimationUtils
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.activity.ComponentDialog
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.dynamicanimation.animation.DynamicAnimation
import kotlin.math.hypot
import kotlin.math.max

/** UNFOLD: panel opens out of its button. DROP: menu. GROW: card from a row. POP: centered question. */
enum class Enter { UNFOLD, DROP, GROW, POP }

fun View.screenRect():Rect {
    val at=IntArray(2)
    getLocationOnScreen(at)
    return Rect(at[0],at[1],at[0]+width,at[1]+height)
}

class Overlay(private val host:AppCompatActivity,private val enter:Enter,anchor:View?=null):
    ComponentDialog(host,R.style.Overlay) {
    private val from=anchor?.takeIf { it.isAttachedToWindow }?.screenRect()
    private val root=FrameLayout(host)
    private val scrim=View(host).apply { setBackgroundColor(host.color(R.color.scrim)) }
    val card=FrameLayout(host)
    private var closing=false
    var onClosed:(()->Unit)?=null

    fun content(view:View) {
        card.removeAllViews()
        card.addView(view)
    }

    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        card.background=host.rounded(host.color(R.color.glass),if(enter==Enter.DROP) 20 else 28,host.color(R.color.stroke))
        card.clipToOutline=true
        card.elevation=host.dp(16).toFloat()
        card.isClickable=true
        root.addView(scrim,FrameLayout.LayoutParams(-1,-1))
        val frame=FrameLayout(host)
        root.addView(frame,FrameLayout.LayoutParams(-1,-1))
        val gap=host.dp(12)
        val screen=host.resources.displayMetrics
        val params=when(enter) {
            Enter.UNFOLD -> FrameLayout.LayoutParams(-1,-1).apply { setMargins(gap/2,host.dp(36),gap/2,gap/2) }
            Enter.DROP -> FrameLayout.LayoutParams(host.dp(236),-2,Gravity.TOP or Gravity.LEFT)
            else -> FrameLayout.LayoutParams(-1,-2,Gravity.CENTER).apply { setMargins(gap,gap,gap,gap) }
        }
        frame.addView(card,params)
        frame.setOnClickListener { dismiss() }
        setContentView(root,ViewGroup.LayoutParams(-1,-1))
        window?.let { w ->
            w.setLayout(-1,-1)
            WindowCompat.setDecorFitsSystemWindows(w,false)
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            val bars=host.resources.getBoolean(R.bool.light_bars)
            WindowCompat.getInsetsController(w,root).apply {
                isAppearanceLightStatusBars=bars
                isAppearanceLightNavigationBars=bars
            }
            // Frosted background where the device supports it; the scrim alone otherwise.
            if(Build.VERSION.SDK_INT>=31 && host.windowManager.isCrossWindowBlurEnabled) {
                w.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                w.attributes=w.attributes.apply { blurBehindRadius=host.dp(20) }
            }
        }
        ViewCompat.setOnApplyWindowInsetsListener(frame) { v,insets ->
            val pad=insets.getInsets(WindowInsetsCompat.Type.systemBars() or
                WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            v.setPadding(pad.left,pad.top,pad.right,pad.bottom)
            insets
        }
        onBackPressedDispatcher.addCallback(this,object:OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { dismiss() }
        })
        card.alpha=0f
        card.post {
            if(enter==Enter.DROP) place(screen.widthPixels,screen.heightPixels)
            card.post { animateIn() }
        }
        scrim.alpha=0f
        scrim.animate().alpha(1f).setDuration(220).start()
    }

    private fun place(screenWidth:Int,screenHeight:Int) {
        val anchor=from?:return
        val origin=IntArray(2)
        val parent=card.parent as View
        parent.getLocationOnScreen(origin)
        val gap=host.dp(8)
        val left=(anchor.right-card.width).coerceIn(gap,max(gap,screenWidth-card.width-gap))
        var top=anchor.bottom+gap-origin[1]
        if(top+card.height>parent.height-parent.paddingBottom) top=anchor.top-gap-origin[1]-card.height
        card.layoutParams=(card.layoutParams as FrameLayout.LayoutParams).apply {
            leftMargin=left-origin[0]-parent.paddingLeft
            topMargin=max(0,top-parent.paddingTop).coerceAtMost(screenHeight)
        }
    }

    private fun animateIn() {
        if(closing) return
        card.alpha=1f
        if(!motionOn()) return
        val here=card.screenRect()
        val x=(from?.exactCenterX()?:here.exactCenterX())-here.left
        val y=(from?.exactCenterY()?:here.exactCenterY())-here.top
        when(enter) {
            Enter.UNFOLD -> {
                val px=x.coerceIn(0f,card.width.toFloat())
                val py=y.coerceIn(0f,card.height.toFloat())
                card.pivotX=px;card.pivotY=py
                val reach=hypot(max(px,card.width-px),max(py,card.height-py))
                ViewAnimationUtils.createCircularReveal(card,px.toInt(),py.toInt(),host.dp(24).toFloat(),reach)
                    .setDuration(420).start()
                pop(.9f,360f,.6f)
                stagger()
            }
            Enter.DROP -> {
                card.pivotX=x.coerceIn(0f,card.width.toFloat())
                card.pivotY=if(y<0) 0f else card.height.toFloat()
                pop(.45f,620f,.62f)
                card.alpha=0f
                card.animate().alpha(1f).setDuration(90).start()
                stagger()
            }
            Enter.GROW -> {
                val start=from
                card.pivotX=card.width/2f;card.pivotY=card.height/2f
                if(start!=null) {
                    card.translationY=start.exactCenterY()-here.exactCenterY()
                    card.scaleY=(start.height().toFloat()/card.height).coerceIn(.12f,1f)
                    card.scaleX=.96f
                }
                card.spring(DynamicAnimation.TRANSLATION_Y,0f,330f,.72f)
                card.spring(DynamicAnimation.SCALE_X,1f,420f,.55f)
                card.spring(DynamicAnimation.SCALE_Y,1f,300f,.66f)
            }
            Enter.POP -> {
                card.pivotX=card.width/2f;card.pivotY=card.height.toFloat()
                card.cameraDistance=host.dp(8000).toFloat()
                card.rotationX=-16f
                card.translationY=host.dp(28).toFloat()
                card.spring(DynamicAnimation.ROTATION_X,0f,300f,.45f)
                card.spring(DynamicAnimation.TRANSLATION_Y,0f,340f,.55f)
                pop(.82f,420f,.48f)
            }
        }
    }
    private fun pop(start:Float,stiffness:Float,damping:Float) {
        card.scaleX=start;card.scaleY=start
        card.spring(DynamicAnimation.SCALE_X,1f,stiffness,damping)
        card.spring(DynamicAnimation.SCALE_Y,1f,stiffness,damping)
    }
    /** Cascade the first rows of a menu or panel. */
    private fun stagger() {
        var group=card.getChildAt(0) as? ViewGroup?:return
        if(group is ScrollView) group=group.getChildAt(0) as? ViewGroup?:return
        for(i in 0 until minOf(group.childCount,8)) {
            val child=group.getChildAt(i)
            child.alpha=0f
            child.translationY=host.dp(14).toFloat()
            child.animate().alpha(1f).setStartDelay(40L+i*28L).setDuration(180).start()
            child.postDelayed({ child.spring(DynamicAnimation.TRANSLATION_Y,0f,420f,.55f) },40L+i*28L)
        }
    }

    override fun dismiss() {
        if(closing) return
        closing=true
        if(!isShowing || !motionOn() || host.isDestroyed) { finish();return }
        scrim.animate().alpha(0f).setDuration(170).start()
        val scale=when(enter) { Enter.DROP -> .6f; Enter.UNFOLD -> .88f; else -> .9f }
        card.animate().scaleX(scale).scaleY(scale).alpha(0f)
            .translationY(if(enter==Enter.UNFOLD) host.dp(40).toFloat() else 0f)
            .setInterpolator(AccelerateInterpolator()).setDuration(160).withEndAction { finish() }.start()
    }
    private fun finish() {
        if(!host.isDestroyed) super.dismiss()
        onClosed?.invoke()
    }
}

/** A short anchored menu. */
fun AppCompatActivity.dropMenu(anchor:View,items:List<String>,checked:Int=-1,danger:Set<Int> =emptySet(),pick:(Int)->Unit) {
    val overlay=Overlay(this,Enter.DROP,anchor)
    val box=column().apply { setPadding(dp(8),dp(8),dp(8),dp(8)) }
    items.forEachIndexed { index,name ->
        box.addView(label(15,index==checked).apply {
            text=if(index==checked) "$name   ✓" else name
            gravity=Gravity.CENTER_VERTICAL
            minHeight=dp(48)
            setPadding(dp(14),dp(6),dp(14),dp(6))
            setTextColor(color(if(index in danger) R.color.danger else if(index==checked) R.color.accent else R.color.ink))
            background=tappable(0,14)
            isClickable=true
            setOnClickListener { overlay.dismiss();pick(index) }
        },LinearLayout.LayoutParams(-1,-2))
    }
    overlay.content(ScrollView(this).apply { addView(box) })
    overlay.show()
}

/** Centered question or notice with scrollable body and two buttons. */
fun AppCompatActivity.ask(title:String,message:String?,extra:View?=null,positive:String="OK",
                          cancel:Boolean=true,danger:Boolean=false,accept:()->Unit={}) {
    val overlay=Overlay(this,Enter.POP)
    val box=column().apply { setPadding(dp(20),dp(20),dp(20),dp(16)) }
    box.addView(label(19,true).apply { text=title })
    val body=column()
    if(message!=null) body.addView(label(14).apply {
        text=message
        setTextColor(color(R.color.sub))
        setPadding(0,dp(10),0,dp(8))
    })
    if(extra!=null) body.addView(extra)
    box.addView(ScrollView(this).apply { addView(body) },LinearLayout.LayoutParams(-1,-2,1f))
    val buttons=horizontal().apply { setPadding(0,dp(12),0,0) }
    if(cancel) {
        buttons.weight(button(getString(android.R.string.cancel),Tone.PLAIN) { overlay.dismiss() })
        buttons.addView(View(this),dp(10),1)
    }
    buttons.weight(button(positive,if(danger) Tone.DANGER else Tone.ACCENT) { overlay.dismiss();accept() })
    box.addView(buttons)
    overlay.content(box)
    overlay.show()
}
