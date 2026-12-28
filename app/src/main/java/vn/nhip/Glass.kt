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
        uniform float2 size;
        uniform float lift;
        uniform float dp;
        uniform float dark;

        float sdf(float2 p) {
            float r=min(halfSize.x,halfSize.y);
            float2 q=abs(p)-halfSize+r;
            return length(max(q,0.0))+min(max(q.x,q.y),0.0)-r;
        }

        half4 main(float2 xy) {
            float2 p=xy-center;
            float d=sdf(p);
            half4 base=content.eval(xy);
            // Soft shadow under the glass, faded before the view edge so it never shows a box.
            float border=min(min(xy.x,xy.y),min(size.x-xy.x,size.y-xy.y));
            float below=sdf(p-float2(0.0,(2.0+1.5*lift)*dp));
            float shade=(1.0-smoothstep(-4.0*dp,(6.0+3.0*lift)*dp,below))*mix(0.17,0.42,dark)
                *(1.0+0.35*lift)*clamp(border/(4.0*dp),0.0,1.0);
            half4 outside=half4(base.rgb*(1.0-shade),base.a+shade*(1.0-base.a));
            if(d>0.75) return outside;
            float2 n=normalize(float2(
                sdf(p+float2(1.0,0.0))-sdf(p-float2(1.0,0.0)),
                sdf(p+float2(0.0,1.0))-sdf(p-float2(0.0,1.0)))+float2(0.0001,0.0001));
            // Convex profile: flat in the middle, bending hard towards the edge.
            float r=min(halfSize.x,halfSize.y);
            float slope=clamp(1.0+d/(r*0.8),0.0,1.0);
            float bend=slope*slope*slope;
            float2 src=center+p/(1.04+0.12*lift)+n*bend*(8.0+5.0*lift)*dp;
            src=clamp(src,float2(0.5,0.5),size-float2(0.5,0.5));
            float2 split=n*bend*(1.0+0.6*lift)*dp;
            half4 g=content.eval(src);
            half4 ahead=content.eval(src+split);
            half4 behind=content.eval(src-split);
            float solid=step(0.98,min(g.a,min(ahead.a,behind.a)));
            half4 c=half4(mix(g.r,ahead.r,solid),g.g,mix(g.b,behind.b,solid),g.a);
            float down=clamp(0.5+0.5*p.y/halfSize.y,0.0,1.0);
            c.rgb*=1.0-(1.0-dark)*0.05*down;
            float veil=mix(0.15,0.02,down)*mix(1.0,0.7,dark)+0.03*lift;
            c=c*(1.0-veil)+half4(veil);
            // Light from the top left: shaded far side, bright rim on both, a bloom on the near one.
            float facing=dot(n,float2(-0.45,-0.89));
            float inner=(1.0-smoothstep(0.0,11.0*dp,-d))*max(-facing,0.0);
            c.rgb*=1.0-inner*mix(0.11,0.22,dark);
            float rim=1.0-smoothstep(0.0,1.8*dp,-d);
            float glint=pow(max(facing,0.0),2.0)+0.7*pow(max(-facing,0.0),3.0);
            float light=clamp(rim*(mix(0.30,0.14,dark)+0.68*glint),0.0,1.0);
            c=c*(1.0-light)+half4(light);
            float bloom=(1.0-smoothstep(0.0,9.0*dp,-d))*pow(max(facing,0.0),3.0)*mix(0.35,0.16,dark);
            c=c*(1.0-bloom)+half4(bloom);
            float hair=(1.0-smoothstep(0.0,1.2*dp,abs(d)))*(1.0-dark)*0.17;
            c.rgb*=1.0-hair;
            return mix(outside,c,clamp(0.5-d,0.0,1.0));
        }
    """)
    fun effect(x:Float,y:Float,halfWidth:Float,halfHeight:Float,width:Float,height:Float,
               lift:Float,dp:Float,dark:Boolean):RenderEffect {
        shader.setFloatUniform("center",x,y)
        shader.setFloatUniform("halfSize",halfWidth,halfHeight)
        shader.setFloatUniform("size",width,height)
        shader.setFloatUniform("lift",lift)
        shader.setFloatUniform("dp",dp)
        shader.setFloatUniform("dark",if(dark) 1f else 0f)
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
    private val dark=ColorUtils.calculateLuminance(context.color(R.color.bg))<.5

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
            val half=halfWidth()
            val tall=halfHeight()
            pillBox.set(centerX()-half,centerY()-tall,centerX()+half,centerY()+tall)
            // With the shader the pill is glass at rest too: only a faint tint, the shader draws the rim.
            val shaded=lens!=null && canvas.isHardwareAccelerated
            pillFill.alpha=if(shaded) 90 else (255*(.45f+.55f*rest)).roundToInt()
            canvas.drawRoundRect(pillBox,tall,tall,pillFill)
            if(!shaded) canvas.drawRoundRect(pillBox,tall,tall,pillRim)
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
        if(Build.VERSION.SDK_INT>=31 && isShown && !Overlay.busy) frost?.record()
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
    /** Touch only swells the pill; its material stays the same. */
    private fun halfWidth()=(cell()/2f+6*dp*lift)*stretchX()
    private fun halfHeight()=(row.height/2f+5*dp*lift)*stretchY()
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
        raise.spring.setStiffness(if(value>0f) 900f else 320f).setDampingRatio(if(value>0f) .5f else .45f)
        raise.animateToFinalPosition(value)
    }
    private fun redraw() {
        stage.invalidate()
        val cell=cell()
        if(Build.VERSION.SDK_INT>=33) {
            val glass=lens
            stage.setRenderEffect(if(glass==null || cell<=0f || stage.width==0) null else
                glass.effect(centerX(),centerY(),halfWidth(),halfHeight(),stage.width.toFloat(),stage.height.toFloat(),
                    lift.coerceIn(0f,1.3f),dp,dark))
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
