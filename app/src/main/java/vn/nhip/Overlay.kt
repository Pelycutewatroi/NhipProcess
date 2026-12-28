package vn.nhip

import android.graphics.Rect
import android.graphics.Bitmap
import android.graphics.Canvas
import android.widget.ImageView
import android.view.inputmethod.InputMethodManager
import androidx.core.view.doOnPreDraw
import androidx.dynamicanimation.animation.SpringForce
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.FloatValueHolder
import android.view.ViewOutlineProvider
import android.graphics.Outline
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.dynamicanimation.animation.DynamicAnimation
import kotlin.math.max

/** UNFOLD: panel morphs out of its button. DROP: menu. GROW: card morphs out of a row. POP: centered question. */
enum class Enter { UNFOLD, DROP, GROW, POP }

fun View.screenRect():Rect {
    val at=IntArray(2)
    getLocationOnScreen(at)
    return Rect(at[0],at[1],at[0]+width,at[1]+height)
}

/**
 * A window drawn inside the activity. A separate dialog window had to create a surface and blur the
 * screen behind it on every frame, which made the opening stall; here the backdrop is blurred once.
 */
class Overlay(private val host:AppCompatActivity,private val enter:Enter,anchor:View?=null) {
    companion object {
        /** True while a window is moving; the tab bar then keeps its last frost instead of redrawing it. */
        var busy=false
            private set
        private var open=0
    }
    private val source=anchor?.takeIf { it.isAttachedToWindow }
    private val from=source?.screenRect()
    private var progress=0f
    private var finished=false
    private var morph:SpringAnimation?=null
    private val shape=Rect()
    private var corner=0f
    private val root=FrameLayout(host)
    private val scrim=ImageView(host).apply { scaleType=ImageView.ScaleType.FIT_XY }
    val card=FrameLayout(host)
    private var closing=false
    private var under:View?=null
    var onClosed:(()->Unit)?=null
    /** Runs once the window has settled, for work that would stall the opening. */
    var onOpened:(()->Unit)?=null
    private val back=object:OnBackPressedCallback(true) {
        override fun handleOnBackPressed() { dismiss() }
    }

    fun content(view:View) {
        card.removeAllViews()
        card.addView(view)
    }

    fun show() {
        val parent=host.findViewById<ViewGroup>(android.R.id.content)
        val below=parent.getChildAt(0)
        under=below
        host.currentFocus?.let { focus ->
            WindowCompat.getInsetsController(host.window,focus).hide(WindowInsetsCompat.Type.ime())
            focus.clearFocus()
        }
        val frosted=below?.let { backdrop(it) }
        if(frosted!=null) scrim.setImageBitmap(frosted) else scrim.setBackgroundColor(host.color(R.color.scrim))
        val radius=if(enter==Enter.DROP) 20 else 28
        card.background=host.rounded(host.color(if(frosted!=null) R.color.glass_blur else R.color.glass),radius,host.color(R.color.stroke))
        card.clipToOutline=true
        card.elevation=host.dp(10).toFloat()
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
        ViewCompat.setOnApplyWindowInsetsListener(frame) { v,insets ->
            val pad=insets.getInsets(WindowInsetsCompat.Type.systemBars() or
                WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            v.setPadding(pad.left,pad.top,pad.right,pad.bottom)
            insets
        }
        root.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v:View) {}
            override fun onViewDetachedFromWindow(v:View) {
                // The activity may tear the window down mid animation.
                busy=false
                open=max(0,open-1)
                if(open==0) under?.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                source?.alpha=1f
            }
        })
        busy=true
        open++
        below?.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        card.alpha=0f
        scrim.alpha=0f
        parent.addView(root,ViewGroup.LayoutParams(-1,-1))
        host.onBackPressedDispatcher.addCallback(host,back)
        ViewCompat.requestApplyInsets(root)
        card.doOnPreDraw {
            if(enter==Enter.DROP) { place(screen.widthPixels,screen.heightPixels);card.post { animateIn() } }
            else animateIn()
        }
        scrim.animate().alpha(1f).setDuration(220).withLayer().start()
    }

    /** One small blurred and dimmed picture of the screen, stretched back over it. */
    private fun backdrop(view:View):Bitmap?=runCatching {
        val scale=8
        val bitmap=Bitmap.createBitmap(max(1,view.width/scale),max(1,view.height/scale),Bitmap.Config.ARGB_8888)
        val canvas=Canvas(bitmap)
        canvas.drawColor(host.color(R.color.bg))
        canvas.save()
        canvas.scale(1f/scale,1f/scale)
        view.draw(canvas)
        canvas.restore()
        soften(bitmap,2)
        canvas.drawColor(host.color(R.color.scrim))
        bitmap
    }.getOrNull()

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
        if(!motionOn()) { opened();return }
        if(morphs()) { openMorph();return }
        val here=card.screenRect()
        val x=(from?.exactCenterX()?:here.exactCenterX())-here.left
        val y=(from?.exactCenterY()?:here.exactCenterY())-here.top
        when(enter) {
            Enter.UNFOLD,Enter.GROW -> Unit
            Enter.DROP -> {
                card.pivotX=x.coerceIn(0f,card.width.toFloat())
                card.pivotY=if(y<0) 0f else card.height.toFloat()
                pop(.45f,620f,.62f)
                card.alpha=0f
                card.animate().alpha(1f).setDuration(90).start()
                stagger()
                opened()
            }
            Enter.POP -> {
                card.pivotX=card.width/2f;card.pivotY=card.height.toFloat()
                card.cameraDistance=host.dp(8000).toFloat()
                card.rotationX=-16f
                card.translationY=host.dp(28).toFloat()
                card.spring(DynamicAnimation.ROTATION_X,0f,300f,.45f)
                card.spring(DynamicAnimation.TRANSLATION_Y,0f,340f,.55f)
                pop(.82f,420f,.48f)
                opened()
            }
        }
    }
    private fun opened() { busy=false;onOpened?.also { onOpened=null }?.invoke() }
    /** Draw the content once into a texture while it moves instead of on every frame. */
    private fun cache(on:Boolean) {
        card.getChildAt(0)?.setLayerType(if(on) View.LAYER_TYPE_HARDWARE else View.LAYER_TYPE_NONE,null)
    }
    private fun morphs()=enter==Enter.UNFOLD || enter==Enter.GROW

    /**
     * Container morph: the window starts with the size, place and roundness of whatever was tapped
     * and springs out to its own. Without a source it rises from the bottom edge.
     */
    private fun openMorph() {
        val here=card.screenRect()
        val start=from?:Rect(here.centerX()-host.dp(80),here.bottom-host.dp(56),here.centerX()+host.dp(80),here.bottom)
        val width=start.width().coerceIn(host.dp(48),card.width)
        val height=start.height().coerceIn(host.dp(40),card.height)
        val dx=start.exactCenterX()-here.exactCenterX()
        val dy=start.exactCenterY()-here.exactCenterY()
        val round=minOf(height/2f,host.dp(28).toFloat())
        val rest=host.dp(28).toFloat()
        card.outlineProvider=object:ViewOutlineProvider() {
            override fun getOutline(view:View,outline:Outline) { outline.setRoundRect(shape,corner) }
        }
        val holder=FloatValueHolder(0f)
        morph=SpringAnimation(holder).apply {
            spring=SpringForce(1000f).setStiffness(260f).setDampingRatio(.74f)
            minimumVisibleChange=1f
            addUpdateListener { _,value,_ ->
                progress=value/1000f
                val q=progress.coerceIn(0f,1f)
                val w=width+(card.width-width)*q
                val h=height+(card.height-height)*q
                shape.set(((card.width-w)/2).toInt(),((card.height-h)/2).toInt(),
                    ((card.width+w)/2).toInt(),((card.height+h)/2).toInt())
                corner=round+(rest-round)*q
                card.invalidateOutline()
                // Unclamped position lets the whole window overshoot and settle.
                card.translationX=dx*(1f-progress)
                card.translationY=dy*(1f-progress)
                val grow=1f+maxOf(0f,progress-1f)*.25f
                card.scaleX=grow;card.scaleY=grow
                reveal(q)
                if(closing) {
                    card.alpha=(q/.35f).coerceIn(0f,1f)
                    scrim.alpha=q
                    if(q<=.04f) root.post { finish() }
                }
            }
            addEndListener { _,canceled,_,_ ->
                if(canceled) return@addEndListener
                if(closing) finish() else {
                    card.outlineProvider=ViewOutlineProvider.BACKGROUND
                    reveal(1f)
                    cache(false)
                    opened()
                }
            }
        }
        shape.set((card.width-width)/2,(card.height-height)/2,(card.width+width)/2,(card.height+height)/2)
        corner=round
        card.translationX=dx;card.translationY=dy
        reveal(0f)
        source?.alpha=0f
        cache(true)
        morph?.animateToFinalPosition(1000f)
    }

    /** Content fades and settles into place while the window is still opening. */
    private fun reveal(q:Float) {
        val content=card.getChildAt(0)?:return
        val shown=((q-.15f)/.6f).coerceIn(0f,1f)
        content.alpha=shown
        content.scaleX=.9f+.1f*shown;content.scaleY=.9f+.1f*shown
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

    fun dismiss() {
        if(closing) return
        closing=true
        back.remove()
        busy=true
        card.windowToken?.let { host.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(it,0) }
        if(!root.isAttachedToWindow || !motionOn() || host.isDestroyed) { finish();return }
        val running=morph
        if(morphs() && running!=null) {
            // Fold back into the source, carrying whatever speed the window still has.
            card.outlineProvider=object:ViewOutlineProvider() {
                override fun getOutline(view:View,outline:Outline) { outline.setRoundRect(shape,corner) }
            }
            cache(true)
            running.spring.setStiffness(420f).setDampingRatio(.95f)
            running.animateToFinalPosition(0f)
            return
        }
        scrim.animate().alpha(0f).setDuration(170).withLayer().start()
        val scale=if(enter==Enter.DROP) .6f else .9f
        card.animate().scaleX(scale).scaleY(scale).alpha(0f)
            .translationY(0f)
            .setInterpolator(AccelerateInterpolator()).setDuration(160).withEndAction { finish() }.start()
    }
    private fun finish() {
        if(finished) return
        finished=true
        morph?.cancel()
        source?.let { view ->
            if(view.alpha==0f) {
                view.alpha=1f
                // The source gives a small squash as the window lands back into it.
                if(motionOn()) {
                    view.scaleX=1.08f;view.scaleY=.92f
                    view.spring(DynamicAnimation.SCALE_X,1f,500f,.4f)
                    view.spring(DynamicAnimation.SCALE_Y,1f,500f,.4f)
                }
            }
        }
        back.remove()
        busy=false
        (root.parent as? ViewGroup)?.removeView(root)
        onClosed?.invoke()
    }
}

/** Box blur, twice in each direction, on an opaque picture. */
private fun soften(bitmap:Bitmap,radius:Int) {
    val w=bitmap.width;val h=bitmap.height
    val a=IntArray(w*h);val b=IntArray(w*h)
    bitmap.getPixels(a,0,w,0,0,w,h)
    fun pass(from:IntArray,to:IntArray,length:Int,lines:Int,step:Int,stride:Int) {
        val span=radius*2+1
        for(line in 0 until lines) {
            val start=line*stride
            var r=0;var g=0;var bl=0
            for(i in -radius..radius) {
                val c=from[start+i.coerceIn(0,length-1)*step]
                r+=c shr 16 and 255;g+=c shr 8 and 255;bl+=c and 255
            }
            for(i in 0 until length) {
                to[start+i*step]=(255 shl 24) or (r/span shl 16) or (g/span shl 8) or (bl/span)
                val add=from[start+minOf(i+radius+1,length-1)*step]
                val drop=from[start+maxOf(i-radius,0)*step]
                r+=(add shr 16 and 255)-(drop shr 16 and 255)
                g+=(add shr 8 and 255)-(drop shr 8 and 255)
                bl+=(add and 255)-(drop and 255)
            }
        }
    }
    repeat(2) { pass(a,b,w,h,1,w);pass(b,a,h,w,w,1) }
    bitmap.setPixels(a,0,w,0,0,w,h)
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
