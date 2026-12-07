package cn.partialy.pm.audioeffect.dsp.stage

import cn.partialy.pm.audioeffect.dsp.DelayLine
import cn.partialy.pm.audioeffect.model.SpatialConfig
import kotlin.math.*

class SpatialStage(private val rate: Int, c: SpatialConfig) {
    private var c = c
    private val sideDelay = DelayLine(rate,1.2)
    private val crossL = DelayLine(rate,.28)
    private val crossR = DelayLine(rate,.28)
    private val depthL = DelayLine(rate,4.7)
    private val depthR = DelayLine(rate,4.7)
    private var sideGain = 1+c.width*.0008
    private var center = c.centerRetention*.01
    private var compensation = 1/(1+(sideGain-1)*.38)
    private var protectAlpha = 1-exp(-2*PI*c.bassProtectHz/rate)
    private val crossAlpha = 1-exp(-2*PI*720/rate)
    private var cross = c.crossfeed*.00028
    private var depth = c.depth*.0002
    private var rotationStep = 2*PI*(.2+1.6*c.rotation/100)/rate
    private var rotSin = sin(rotationStep)
    private var rotCos = cos(rotationStep)
    private var phaseSin = 0.0
    private var phaseCos = 1.0
    private var lowSide = 0.0
    private var lowL = 0.0
    private var lowR = 0.0
    fun configure(next: SpatialConfig) {
        c = next
        sideGain = 1+c.width*.0008
        center = c.centerRetention*.01
        compensation = 1/(1+(sideGain-1)*.38)
        protectAlpha = 1-exp(-2*PI*c.bassProtectHz/rate)
        cross = c.crossfeed*.00028
        depth = c.depth*.0002
        rotationStep = 2*PI*(.2+1.6*c.rotation/100)/rate
        rotSin = sin(rotationStep)
        rotCos = cos(rotationStep)
        reset()
    }
    fun process(frame: DoubleArray) {
        if (c == NEUTRAL) return
        var l = frame[0]; var r = frame[1]
        if(cross > 0) {
            lowL += crossAlpha*(l-lowL); lowR += crossAlpha*(r-lowR)
            crossL.push(lowL); crossR.push(lowR)
            l = (l+cross*crossR.read(rate*.00028))/(1+cross)
            r = (r+cross*crossL.read(rate*.00028))/(1+cross)
        }
        val mid = (l+r)*.5*center
        val side = (l-r)*.5
        var protected = 0.0
        if(c.bassProtectHz > 0) { lowSide += protectAlpha*(side-lowSide); protected = lowSide }
        val high = side-protected
        sideDelay.push(high)
        val widened = if(c.spatialDelayUs == 0) high else
            high*.65+sideDelay.read(rate*c.spatialDelayUs/1_000_000.0)*.35
        val s = protected+widened*sideGain
        l = (mid+s)*compensation; r = (mid-s)*compensation
        if(depth > 0) {
            depthL.push(l); depthR.push(r)
            l = (l+depth*depthR.read(rate*.0036))/(1+depth)
            r = (r+depth*depthL.read(rate*.0047))/(1+depth)
        }
        if(c.rotation > 0) {
            val pan = phaseSin*.35
            l *= 1-pan.coerceAtLeast(0.0); r *= 1+pan.coerceAtMost(0.0)
            val nextSin = phaseSin*rotCos+phaseCos*rotSin
            phaseCos = phaseCos*rotCos-phaseSin*rotSin; phaseSin = nextSin
        }
        frame[0] = l; frame[1] = r
    }
    fun reset() {
        sideDelay.reset(); crossL.reset(); crossR.reset(); depthL.reset(); depthR.reset()
        lowSide = 0.0; lowL = 0.0; lowR = 0.0; phaseSin = 0.0; phaseCos = 1.0
    }
    companion object { private val NEUTRAL = SpatialConfig() }
}
