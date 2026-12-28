package vn.nhip

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.graphics.ColorUtils
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Turns a row into thousands of grains that come loose from left to right and drift away.
 * The part the sweep has not reached yet is still the sharp picture of the row.
 */
class Dust(context:Context):View(context) {
    private val dp=resources.displayMetrics.density
    private val bursts=ArrayList<Burst>()
    private val paint=Paint().apply { color=-1 }
    private val haze=context.color(R.color.dust)

    private class Burst(val picture:Bitmap,val x:Float,val y:Float,val clip:Rect,val cell:Float,
                        val grains:Int,val columns:Int) {
        val px=FloatArray(grains);val py=FloatArray(grains);val color=IntArray(grains)
        val delay=FloatArray(grains);val driftX=FloatArray(grains);val driftY=FloatArray(grains)
        val phase=FloatArray(grains)
        var count=0
        var time=0f
        // Six corners of x and y per grain; drawVertices wants one colour slot per float.
        val corners=FloatArray(grains*12);val tints=IntArray(grains*12)
    }

    /** Takes the picture of [row] now; the caller hides the row afterwards. False when nothing was drawn. */
    fun burst(row:View,bounds:View):Boolean {
        if(!motionOn() || row.width<=0 || row.height<=0 || !row.isAttachedToWindow || width==0) return false
        val picture=runCatching {
            Bitmap.createBitmap(row.width,row.height,Bitmap.Config.ARGB_8888).also { row.draw(Canvas(it)) }
        }.getOrNull()?:return false
        val here=IntArray(2);getLocationInWindow(here)
        val at=IntArray(2);row.getLocationInWindow(at)
        val limit=IntArray(2);bounds.getLocationInWindow(limit)
        val x=(at[0]-here[0]).toFloat();val y=(at[1]-here[1]).toFloat()
        val clip=Rect(limit[0]-here[0],limit[1]-here[1],limit[0]-here[0]+bounds.width,limit[1]-here[1]+bounds.height)
        // About 2.5 dp a grain, coarser only for unusually tall rows.
        var cell=max(3f,2.5f*dp)
        while((picture.width/cell)*(picture.height/cell)>MAX_GRAINS) cell*=1.15f
        val columns=ceil(picture.width/cell).toInt();val lines=ceil(picture.height/cell).toInt()
        val burst=Burst(picture,x,y,clip,cell,columns*lines,columns)
        val random=Random(row.width*31+y.toInt())
        for(column in 0 until columns) for(line in 0 until lines) {
            val sx=min(picture.width-1,(column*cell+cell/2).toInt())
            val sy=min(picture.height-1,(line*cell+cell/2).toInt())
            val c=picture.getPixel(sx,sy)
            if((c ushr 24)<12) continue
            val i=burst.count++
            burst.px[i]=column*cell;burst.py[i]=line*cell;burst.color[i]=c
            burst.delay[i]=column.toFloat()/columns*SWEEP+random.nextFloat()*SCATTER
            burst.driftX[i]=(random.nextFloat()*70f-20f)*dp
            burst.driftY[i]=-(random.nextFloat()*random.nextFloat()*90f+8f)*dp+random.nextFloat()*22f*dp
            burst.phase[i]=random.nextFloat()*6.28f
        }
        bursts.add(burst)
        bringToFront()
        ValueAnimator.ofFloat(0f,1f).apply {
            duration=DURATION
            interpolator=LinearInterpolator()
            addUpdateListener { burst.time=it.animatedValue as Float;invalidate() }
            addListener(object:AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation:Animator) { bursts.remove(burst);invalidate() }
            })
            start()
        }
        return true
    }

    override fun onDraw(canvas:Canvas) {
        for(burst in bursts) {
            val time=burst.time
            // Columns the sweep has not touched stay as the original, crisp picture.
            val whole=(ceil(time/SWEEP*burst.columns).toInt().coerceIn(0,burst.columns)*burst.cell)
            if(whole<burst.picture.width) {
                val save=canvas.save()
                canvas.clipRect(burst.clip)
                canvas.clipRect(burst.x+whole,burst.y,burst.x+burst.picture.width,burst.y+burst.picture.height)
                canvas.drawBitmap(burst.picture,burst.x,burst.y,null)
                canvas.restoreToCount(save)
            }
            var v=0
            for(i in 0 until burst.count) {
                if(burst.px[i]>=whole) continue
                val t=((time-burst.delay[i])/LIFE).coerceIn(0f,1f)
                if(t>=1f) continue
                val fade=(1f-t)*(1f-t*.35f)
                val sway=sin(burst.phase[i]+t*7f)*6f*dp*t
                val size=burst.cell*(1f-.62f*t)
                val left=burst.x+burst.px[i]+burst.driftX[i]*t+34f*dp*t*t+sway
                val top=burst.y+burst.py[i]+burst.driftY[i]*t*(1.5f-.5f*t)
                val base=burst.color[i]
                // Grains greyen as they leave, so a white card stays visible on a light page.
                val mixed=ColorUtils.blendARGB(base or (255 shl 24),haze,min(1f,t*1.6f))
                val color=(mixed and 0x00ffffff) or (((base ushr 24)*fade).toInt() shl 24)
                val right=left+size;val bottom=top+size
                val c=burst.corners
                burst.tints.fill(color,v,v+12)
                c[v]=left;c[v+1]=top;c[v+2]=right;c[v+3]=top;c[v+4]=right;c[v+5]=bottom
                c[v+6]=left;c[v+7]=top;c[v+8]=right;c[v+9]=bottom;c[v+10]=left;c[v+11]=bottom
                v+=12
            }
            if(v>0) canvas.drawVertices(Canvas.VertexMode.TRIANGLES,v,burst.corners,0,null,0,
                burst.tints,0,null,0,0,paint)
        }
    }

    override fun onDetachedFromWindow() { bursts.clear();super.onDetachedFromWindow() }

    private companion object {
        const val DURATION=1300L
        /** Fractions of the whole run: how long the sweep takes, its raggedness, one grain's flight. */
        const val SWEEP=.40f
        const val SCATTER=.12f
        const val LIFE=.48f
        const val MAX_GRAINS=9000
    }
}
