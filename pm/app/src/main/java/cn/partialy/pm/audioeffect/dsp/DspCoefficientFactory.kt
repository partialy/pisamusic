package cn.partialy.pm.audioeffect.dsp

import cn.partialy.pm.audioeffect.model.*
import kotlin.math.*

object DspCoefficientFactory {
    private val identity = BiquadCoefficients.IDENTITY
    fun band(b: PeqBand, rate: Int): BiquadCoefficients {
        if (!b.enabled || rate <= 0 || !b.frequencyHz.isFinite() || !b.q.isFinite() ||
            !b.gainDb.isFinite() || b.frequencyHz <= 0 || b.frequencyHz > rate * .475 || b.q <= 0) return identity
        val w = 2 * PI * b.frequencyHz / rate
        val c = cos(w); val s = sin(w); val alpha = s / (2 * b.q)
        val a = 10.0.pow(b.gainDb / 40)
        val n = BiquadCoefficients.Companion
        return when (b.filterType) {
            FilterType.PEAK -> if (b.gainDb == 0.0) identity else
                n.normalized(1+alpha*a,-2*c,1-alpha*a,1+alpha/a,-2*c,1-alpha/a)
            FilterType.NOTCH -> n.normalized(1.0,-2*c,1.0,1+alpha,-2*c,1-alpha)
            FilterType.BAND_PASS -> n.normalized(alpha,0.0,-alpha,1+alpha,-2*c,1-alpha)
            FilterType.LOW_SHELF, FilterType.HIGH_SHELF -> {
                if (b.gainDb == 0.0) return identity
                val slope = (b.q / 1.2).coerceIn(.25,1.0)
                val beta = sqrt(a) * s * sqrt((a+1/a)*(1/slope-1)+2)
                val ap = a+1; val am = a-1
                if (b.filterType == FilterType.LOW_SHELF)
                    n.normalized(a*(ap-am*c+beta),2*a*(am-ap*c),a*(ap-am*c-beta),
                        ap+am*c+beta,-2*(am+ap*c),ap+am*c-beta)
                else n.normalized(a*(ap+am*c+beta),-2*a*(am+ap*c),a*(ap+am*c-beta),
                    ap-am*c+beta,2*(am-ap*c),ap-am*c-beta)
            }
        }
    }

    fun pass(hz: Double, rate: Int, highPass: Boolean): BiquadCoefficients {
        if (rate <= 0 || !hz.isFinite() || hz <= 0 || hz > rate * .475) return identity
        val w = 2*PI*hz/rate; val c = cos(w); val alpha = sin(w)/(2*.7071067811865476)
        val b = if (highPass) (1+c)/2 else (1-c)/2
        return BiquadCoefficients.normalized(b,if(highPass) -2*b else 2*b,b,1+alpha,-2*c,1-alpha)
    }

    fun peq(p: PeqConfig, rate: Int): List<BiquadCoefficients> = buildList {
        if (p.hpfEnabled) add(pass(p.hpfHz,rate,true))
        if (p.lpfEnabled) add(pass(p.lpfHz,rate,false))
        p.bands.forEach { add(band(it,rate)) }
    }.filter { it != identity }
}
