package vn.nhip

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.RequiresApi
import androidx.core.graphics.ColorUtils
import androidx.core.widget.TextViewCompat
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/** Magnifies and refracts whatever lies inside a moving capsule. */
@RequiresApi(33)
private class Lens {
    private val shader=RuntimeShader("""
        uniform shader content;
        uniform float2 center;
        uniform float2 halfSize;
        uniform float lift;
        uniform float dp;

        float sdf(float2 p) {
            float r=min(halfSize.x,halfSize.y);
            float2 q=abs(p)-halfSize+r;
            return length(max(q,0.0))+min(max(q.x,q.y),0.0)-r;
        }

        half4 main(float2 xy) {
            float2 p=xy-center;
            float d=sdf(p);
            half4 base=content.eval(xy);
            if(d>0.5) {
                float shade=exp(-d/(5.0*dp))*0.18*lift;
                return base+half4(0.0,0.0,0.0,shade)*(1.0-base.a);
            }
            float2 n=normalize(float2(
                sdf(p+float2(1.0,0.0))-sdf(p-float2(1.0,0.0)),
                sdf(p+float2(0.0,1.0))-sdf(p-float2(0.0,1.0)))+float2(0.0001,0.0001));
            float r=min(halfSize.x,halfSize.y);
            float depth=clamp(-d/(r*0.7),0.0,1.0);
            float bend=pow(1.0-depth,2.4)*lift;
            float2 src=center+p/(1.0+0.15*lift)+n*bend*12.0*dp;
            float2 split=n*bend*1.2*dp;
            half4 g=content.eval(src);
            half4 ahead=content.eval(src+split);
            half4 behind=content.eval(src-split);
            float solid=step(0.98,min(g.a,min(ahead.a,behind.a)));
            half4 c=half4(mix(g.r,ahead.r,solid),g.g,mix(g.b,behind.b,solid),g.a);
            float veil=0.05*lift;
            c=c*(1.0-veil)+half4(veil);
            float rim=smoothstep(2.2*dp,0.0,-d);
            float spec=pow(abs(dot(n,normalize(float2(-0.45,-0.9)))),3.0);
            float light=rim*(0.18+0.62*spec)*lift;
            c=c*(1.0-light)+half4(light);
            return mix(base,c,clamp(0.5-d,0.0,1.0));
        }
    """)
    fun effect(x:Float,y:Float,halfWidth:Float,halfHeight:Float,lift:Float,dp:Float):RenderEffect {
        shader.setFloatUniform("center",x,y)
        shader.setFloatUniform("halfSize",halfWidth,halfHeight)
        shader.setFloatUniform("lift",lift)
        shader.setFloatUniform("dp",dp)
        return RenderEffect.createRuntimeShaderEffect(shader,"content")
    }
}

/** A blurred copy of the view behind the bar, redrawn with every frame of the window. */
@RequiresApi(31)
private class Frost(private val source:View,private val host:View,blur:Float,private val base:Int) {
    private val node=RenderNode("frost")
    private val here=IntArray(2)
    private val there=IntArray(2)
    init { node.setRenderEffect(RenderEffect.createBlurEffect(blur,blur,Shader.TileMode.CLAMP)) }
    fun record() {
        if(host.width==0 || host.height==0 || !source.isAttachedToWindow) return
        host.getLocationInWindow(here)
        source.getLocationInWindow(there)
        node.setPosition(0,0,host.width,host.height)
        val canvas=node.beginRecording()
        try {
            canvas.drawColor(base)
            canvas.translate((there[0]-here[0]).toFloat(),(there[1]-here[1]).toFloat())
            source.draw(canvas)
        } finally {
            node.endRecording()
        }
    }
    fun draw(canvas:Canvas) { if(node.hasDisplayList()) canvas.drawRenderNode(node) }
}

/**
 * Liquid glass tab bar. The selection rests as a soft capsule; on touch or travel it lifts into a
 * lens that can be dragged across the tabs, stretches with its speed and settles with a wobble.
 */
@SuppressLint("ViewConstructor")
class PillTabs(context:Context,labels:List<String>,icons:List<Int>?,selectedAtStart:Int=0,
               private val onSelect:(Int)->Unit):FrameLayout(context) {
    private val dp=resources.displayMetrics.density
    private val bleed=context.dp(6)
    private val inset=context.dp(4)
    private val row=LinearLayout(context)
    private val items=ArrayList<TextView>()
    private val tints=IntArray(labels.size)
    var selected=selectedAtStart
        private set
    private var position=selectedAtStart.toFloat()
    private var velocity=0f
    private var lift=0f
    private var touching=false
    private var dragging=false
    private var downX=0f
    private var hover=selectedAtStart
    private val slop=ViewConfiguration.get(context).scaledTouchSlop
    private val lens=if(Build.VERSION.SDK_INT>=33) Lens() else null
    private var frost:Frost?=null

    /** The view that shows through the bar. */
    var backdrop:View?=null
        set(value) {
            field=value
            frost=if(value!=null && Build.VERSION.SDK_INT>=31)
                Frost(value,stage,24*dp,context.color(R.color.bg)) else null
            stage.invalidate()
        }

    private val travel=FloatValueHolder(selectedAtStart.toFloat())
    private val move=SpringAnimation(travel).apply {
        spring=SpringForce(selectedAtStart.toFloat())
        minimumVisibleChange=.002f
        addUpdateListener { _,value,speed -> position=value;velocity=speed;follow() }
        addEndListener { _,_,_,_ -> velocity=0f;follow() }
    }
    private val rise=FloatValueHolder()
    private var riseTarget=0f
    private val raise=SpringAnimation(rise).apply {
        spring=SpringForce(0f)
        minimumVisibleChange=.004f
        addUpdateListener { _,value,_ -> lift=value;redraw() }
    }

    private val barBox=RectF()
    private val pillBox=RectF()
    private val barPath=Path()
    private val barFill=Paint(Paint.ANTI_ALIAS_FLAG)
    private val barRim=Paint(Paint.ANTI_ALIAS_FLAG).apply { style=Paint.Style.STROKE;strokeWidth=dp }
    private val pillFill=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=context.color(R.color.pill) }
    private val pillRim=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style=Paint.Style.STROKE;strokeWidth=dp;color=context.color(R.color.stroke)
    }
    private val floating=icons!=null

    private val stage=object:FrameLayout(context) {
        init { setWillNotDraw(false) }
        override fun onSizeChanged(w:Int,h:Int,oldW:Int,oldH:Int) {
            super.onSizeChanged(w,h,oldW,oldH)
            barBox.set(bleed.toFloat(),bleed.toFloat(),(w-bleed).toFloat(),(h-bleed).toFloat())
            barPath.reset()
            val radius=barBox.height()/2f
            barPath.addRoundRect(barBox,radius,radius,Path.Direction.CW)
            barRim.shader=LinearGradient(0f,barBox.top,0f,barBox.bottom,
                context.color(R.color.rim_top),context.color(R.color.rim_bottom),Shader.TileMode.CLAMP)
        }
        override fun onDraw(canvas:Canvas) {
            val radius=barBox.height()/2f
            val glass=frost
            barFill.color=context.color(if(floating) R.color.bar_solid else R.color.surface2)
            if(Build.VERSION.SDK_INT>=31 && glass!=null && canvas.isHardwareAccelerated) {
                val save=canvas.save()
                canvas.clipPath(barPath)
                glass.draw(canvas)
                canvas.restoreToCount(save)
                barFill.color=context.color(R.color.bar_glass)
            }
            canvas.drawRoundRect(barBox,radius,radius,barFill)
            canvas.drawRoundRect(barBox,radius,radius,barRim)
            val cell=cell()
            if(cell<=0f) return
            val rest=(1f-lift).coerceIn(0f,1f)
            val half=cell/2f*stretchX()
            val tall=row.height/2f*stretchY()
            pillBox.set(centerX()-half,centerY()-tall,centerX()+half,centerY()+tall)
            pillFill.alpha=(255*(.1f+.9f*rest)).roundToInt()
            pillRim.alpha=(255*rest).roundToInt()
            canvas.drawRoundRect(pillBox,tall,tall,pillFill)
            canvas.drawRoundRect(pillBox,tall,tall,pillRim)
        }
    }

    init {
        clipChildren=false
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
                // Touch is handled by the bar; this serves accessibility and keyboards.
                setOnClickListener { choose(index) }
            }
            items.add(item)
            row.addView(item,LinearLayout.LayoutParams(0,LayoutParams.WRAP_CONTENT,1f))
        }
        stage.addView(row,LayoutParams(LayoutParams.MATCH_PARENT,LayoutParams.WRAP_CONTENT).apply {
            setMargins(bleed+inset,bleed+inset,bleed+inset,bleed+inset)
        })
        addView(stage,LayoutParams(LayoutParams.MATCH_PARENT,LayoutParams.WRAP_CONTENT))
        tint()
    }

    private val refresh=ViewTreeObserver.OnPreDrawListener {
        if(Build.VERSION.SDK_INT>=31 && isShown) frost?.record()
        true
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow();viewTreeObserver.addOnPreDrawListener(refresh) }
    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(refresh)
        move.cancel();raise.cancel()
        position=selected.toFloat();travel.value=position;velocity=0f;lift=0f;rise.value=0f;riseTarget=0f;touching=false
        super.onDetachedFromWindow()
    }
    override fun onLayout(changed:Boolean,left:Int,top:Int,right:Int,bottom:Int) {
        super.onLayout(changed,left,top,right,bottom)
        redraw()
    }

    private fun cell()=if(items.isEmpty()) 0f else row.width.toFloat()/items.size
    private fun centerX()=row.left+cell()*(position+.5f)
    private fun centerY()=row.top+row.height/2f
    private fun squash()=min(abs(velocity)*.034f,.26f)
    private fun stretchX()=1f+squash()
    private fun stretchY()=1f-squash()*.45f

    private fun follow() {
        // Stay lifted while a finger is down or the lens is still some way from home.
        val want=if(touching || abs(position-move.spring.finalPosition)>.14f) 1f else 0f
        liftTo(want)
        tint()
        redraw()
    }
    private fun liftTo(value:Float) {
        if(value==riseTarget) return
        riseTarget=value
        raise.spring.setStiffness(if(value>0f) 900f else 320f).setDampingRatio(if(value>0f) .72f else .5f)
        raise.animateToFinalPosition(value)
    }
    private fun redraw() {
        stage.invalidate()
        val cell=cell()
        if(Build.VERSION.SDK_INT>=33) {
            val glass=lens
            stage.setRenderEffect(if(glass==null || lift<.01f || cell<=0f) null else {
                val halfWidth=(cell/2f+4*dp*lift)*stretchX()
                val halfHeight=(row.height/2f+8*dp*lift)*stretchY()
                glass.effect(centerX(),centerY(),halfWidth,halfHeight,lift.coerceIn(0f,1.15f),dp)
            })
        } else items.forEachIndexed { index,item ->
            val scale=1f+.12f*lift*(1f-abs(index-position)).coerceIn(0f,1f)
            item.scaleX=scale;item.scaleY=scale
        }
    }
    /** Colour follows the lens continuously rather than jumping on selection. */
    private fun tint() {
        val idle=context.color(R.color.sub)
        val active=context.color(if(floating) R.color.accent else R.color.ink)
        items.forEachIndexed { index,item ->
            val color=ColorUtils.blendARGB(idle,active,(1f-abs(index-position)).coerceIn(0f,1f))
            item.isSelected=index==selected
            if(color!=tints[index]) {
                tints[index]=color
                item.setTextColor(color)
                TextViewCompat.setCompoundDrawableTintList(item,ColorStateList.valueOf(color))
            }
        }
    }
    private fun glide(to:Float,stiffness:Float,damping:Float) {
        if(!ValueAnimator.areAnimatorsEnabled() || row.width==0) {
            move.cancel();raise.cancel()
            move.spring.finalPosition=to;travel.value=to;position=to;velocity=0f
            lift=0f;rise.value=0f;riseTarget=0f
            tint();redraw()
            return
        }
        move.spring.setStiffness(stiffness).setDampingRatio(damping)
        move.animateToFinalPosition(to)
        follow()
    }

    fun select(index:Int) {
        if(index==selected) return
        selected=index
        hover=index
        tint()
        glide(index.toFloat(),300f,.68f)
    }
    private fun choose(index:Int) {
        if(index==selected) { glide(index.toFloat(),360f,.6f);return }
        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        select(index)
        onSelect(index)
    }

    private fun under(x:Float)=((x-row.left)/cell()-.5f).coerceIn(0f,items.size-1f)

    override fun onInterceptTouchEvent(event:MotionEvent)=true
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event:MotionEvent):Boolean {
        if(cell()<=0f) return false
        when(event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touching=true;dragging=false;downX=event.x
                hover=under(event.x).roundToInt()
                glide(hover.toFloat(),340f,.66f)
            }
            MotionEvent.ACTION_MOVE -> {
                if(!dragging && abs(event.x-downX)>slop) {
                    dragging=true
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                if(dragging) {
                    val at=under(event.x)
                    if(at.roundToInt()!=hover) {
                        hover=at.roundToInt()
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                    glide(at,900f,.82f)
                }
            }
            MotionEvent.ACTION_UP -> {
                touching=false
                choose(under(event.x).roundToInt())
            }
            MotionEvent.ACTION_CANCEL -> {
                touching=false
                glide(selected.toFloat(),300f,.7f)
            }
        }
        return true
    }
}
