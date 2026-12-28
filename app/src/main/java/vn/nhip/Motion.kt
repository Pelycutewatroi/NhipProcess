package vn.nhip

import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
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

/** Frosted glass: a translucent body, a sheen from above and a rim that catches the light. */
class Frosted(context:Context,fill:Int,private val radius:Float,solid:Boolean=false):Drawable() {
    private val body=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=fill }
    private val sheen=Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style=Paint.Style.STROKE;strokeWidth=context.resources.displayMetrics.density*1.2f
    }
    private val lit=intArrayOf(context.color(if(solid) R.color.sheen_solid else R.color.sheen),0,context.color(R.color.shade))
    private val edge=intArrayOf(context.color(if(solid) R.color.edge_solid else R.color.edge_top),
        context.color(R.color.edge_side),context.color(R.color.edge_bottom))
    private val box=RectF()
    private var dim=255
    override fun onBoundsChange(bounds:Rect) {
        box.set(bounds);box.inset(rim.strokeWidth/2,rim.strokeWidth/2)
        sheen.shader=LinearGradient(0f,box.top,0f,box.bottom,lit,floatArrayOf(0f,.55f,1f),Shader.TileMode.CLAMP)
        rim.shader=LinearGradient(0f,box.top,0f,box.bottom,edge,floatArrayOf(0f,.5f,1f),Shader.TileMode.CLAMP)
    }
    override fun draw(canvas:Canvas) {
        val r=minOf(radius,box.height()/2)
        val save=if(dim<255) canvas.saveLayerAlpha(box,dim) else -1
        canvas.drawRoundRect(box,r,r,body)
        canvas.drawRoundRect(box,r,r,sheen)
        canvas.drawRoundRect(box,r,r,rim)
        if(save>=0) canvas.restoreToCount(save)
    }
    override fun isStateful()=true
    override fun onStateChange(state:IntArray):Boolean {
        val next=if(android.R.attr.state_enabled in state) 255 else 110
        if(next==dim) return false
        dim=next;invalidateSelf();return true
    }
    override fun setAlpha(alpha:Int) {}
    override fun setColorFilter(filter:ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity()=PixelFormat.TRANSLUCENT
}
fun Context.frosted(fill:Int,radius:Int,solid:Boolean=false)=RippleDrawable(
    ColorStateList.valueOf(color(R.color.ink) and 0x00ffffff or 0x1f000000),
    Frosted(this,fill,dp(radius).toFloat(),solid),rounded(-1,radius))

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
