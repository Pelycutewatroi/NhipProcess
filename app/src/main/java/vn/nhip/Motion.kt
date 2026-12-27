package vn.nhip

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.widget.TextViewCompat
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce

fun Context.color(id:Int)=ContextCompat.getColor(this,id)
fun Context.font(id:Int)=ResourcesCompat.getFont(this,id)
fun motionOn()=ValueAnimator.areAnimatorsEnabled()

/** One reusable spring per view property, so a new target keeps the current velocity. */
fun View.spring(property:DynamicAnimation.ViewProperty,to:Float,stiffness:Float=420f,damping:Float=.66f) {
    @Suppress("UNCHECKED_CAST")
    val springs=getTag(R.id.springs) as? HashMap<DynamicAnimation.ViewProperty,SpringAnimation>
        ?: HashMap<DynamicAnimation.ViewProperty,SpringAnimation>().also { setTag(R.id.springs,it) }
    val animation=springs.getOrPut(property) { SpringAnimation(this,property) }
    if(!motionOn()) { animation.cancel();property.setValue(this,to);return }
    animation.spring=SpringForce(to).setStiffness(stiffness).setDampingRatio(damping)
    animation.start()
}

/** Squash on touch, elastic release. Never consumes the event. */
@SuppressLint("ClickableViewAccessibility")
fun View.bouncy(depth:Float=.94f) {
    setOnTouchListener { view,event ->
        when(event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                view.spring(DynamicAnimation.SCALE_X,depth,900f,.85f)
                view.spring(DynamicAnimation.SCALE_Y,depth,900f,.85f)
            }
            MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL -> {
                view.spring(DynamicAnimation.SCALE_X,1f,380f,.38f)
                view.spring(DynamicAnimation.SCALE_Y,1f,380f,.38f)
            }
        }
        false
    }
}

fun Context.rounded(fill:Int,radius:Int,stroke:Int=0)=GradientDrawable().apply {
    setColor(fill)
    cornerRadius=dp(radius).toFloat()
    if(stroke!=0) setStroke(dp(1),stroke)
}
fun Context.tappable(fill:Int,radius:Int,stroke:Int=0)=RippleDrawable(
    ColorStateList.valueOf(color(R.color.ink) and 0x00ffffff or 0x1f000000),
    rounded(fill,radius,stroke),rounded(-1,radius))

/** Segmented control whose pill travels, stretches and settles behind the selected tab. */
class PillTabs(context:Context,labels:List<String>,icons:List<Int>?,selectedAtStart:Int=0,
               private val onSelect:(Int)->Unit):FrameLayout(context) {
    private val pill=View(context)
    private val row=LinearLayout(context)
    private val items=ArrayList<TextView>()
    var selected=selectedAtStart
        private set
    init {
        val radius=if(icons==null) 16 else 26
        background=context.rounded(context.color(R.color.surface2),radius)
        setPadding(context.dp(4),context.dp(4),context.dp(4),context.dp(4))
        pill.background=context.rounded(context.color(R.color.surface),radius-4,context.color(R.color.stroke))
        pill.elevation=context.dp(1).toFloat()
        addView(pill,LayoutParams(0,0))
        labels.forEachIndexed { index,name ->
            val item=TextView(context).apply {
                text=name
                textSize=if(icons==null) 13f else 12f
                typeface=context.font(R.font.bvp_semibold)
                gravity=Gravity.CENTER
                minHeight=context.dp(if(icons==null) 40 else 56)
                isClickable=true
                isFocusable=true
                if(icons!=null) {
                    setPadding(0,context.dp(7),0,context.dp(6))
                    setCompoundDrawablesRelativeWithIntrinsicBounds(0,icons[index],0,0)
                }
                setOnClickListener { if(index!=selected) { select(index);onSelect(index) } }
                bouncy(.9f)
            }
            items.add(item)
            row.addView(item,LinearLayout.LayoutParams(0,LayoutParams.WRAP_CONTENT,1f))
        }
        // The row must sit above the raised pill, or the selected label disappears behind it.
        row.elevation=context.dp(2).toFloat()
        row.outlineProvider=null
        addView(row,LayoutParams(LayoutParams.MATCH_PARENT,LayoutParams.WRAP_CONTENT))
        row.addOnLayoutChangeListener { _,left,top,right,bottom,oldLeft,oldTop,oldRight,oldBottom ->
            if(right-left!=oldRight-oldLeft || bottom-top!=oldBottom-oldTop) post {
                pill.layoutParams=LayoutParams((right-left)/items.size,bottom-top)
                pill.translationX=(selected*((right-left)/items.size)).toFloat()
            }
        }
        paint()
    }
    private fun paint() {
        items.forEachIndexed { index,item ->
            val tint=context.color(if(index==selected) R.color.ink else R.color.sub)
            item.setTextColor(tint)
            item.isSelected=index==selected
            TextViewCompat.setCompoundDrawableTintList(item,ColorStateList.valueOf(tint))
        }
    }
    fun select(index:Int) {
        if(index==selected) return
        selected=index
        paint()
        if(pill.width==0) return
        pill.scaleX=if(motionOn()) 1.22f else 1f
        pill.scaleY=if(motionOn()) .86f else 1f
        pill.spring(DynamicAnimation.TRANSLATION_X,(index*pill.width).toFloat(),380f,.64f)
        pill.spring(DynamicAnimation.SCALE_X,1f,260f,.42f)
        pill.spring(DynamicAnimation.SCALE_Y,1f,260f,.42f)
        items[index].apply {
            translationY=if(motionOn()) context.dp(5).toFloat() else 0f
            spring(DynamicAnimation.TRANSLATION_Y,0f,520f,.34f)
        }
    }
}

/** Used RAM as a bar that eases into its new value. */
class RamBar(context:Context):View(context) {
    private val track=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=context.color(R.color.surface2) }
    private val fill=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=context.color(R.color.accent) }
    private val box=RectF()
    private var shown=0f
    private var target=0f
    private var running:ValueAnimator?=null
    fun show(fraction:Float) {
        val next=fraction.coerceIn(0f,1f)
        if(kotlin.math.abs(next-target)<.005f) return
        target=next
        running?.cancel()
        running=ValueAnimator.ofFloat(shown,next).apply {
            duration=650
            interpolator=OvershootInterpolator(1.4f)
            addUpdateListener { shown=it.animatedValue as Float;invalidate() }
            start()
        }
    }
    override fun onDraw(canvas:Canvas) {
        val radius=height/2f
        box.set(0f,0f,width.toFloat(),height.toFloat())
        canvas.drawRoundRect(box,radius,radius,track)
        box.right=(width*shown).coerceIn(0f,width.toFloat())
        canvas.drawRoundRect(box,radius,radius,fill)
    }
    override fun onDetachedFromWindow() { running?.cancel();shown=target;super.onDetachedFromWindow() }
}
