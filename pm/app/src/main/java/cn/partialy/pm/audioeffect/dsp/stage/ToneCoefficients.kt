package cn.partialy.pm.audioeffect.dsp.stage

import cn.partialy.pm.audioeffect.dsp.*
import cn.partialy.pm.audioeffect.model.*
import kotlin.math.*

/** 统一线性滤波链，避免多个高架滤波器重复叠加。 */
object ToneCoefficients {
    fun build(c: DspConfig, rate: Int): List<BiquadCoefficients> {
        val result = DspCoefficientFactory.peq(c.peq, rate).toMutableList()
        fun compensation(vararg frequencies: Double): Double {
            val peak = frequencies.filter { it < rate*.475 }.maxOfOrNull {
                FrequencyResponse.gainDb(result,it,rate)
            } ?: 0.0
            return (1-peak.coerceAtLeast(0.0)/14).coerceIn(.5,1.0)
        }
        val low = compensation(40.0,60.0,100.0,170.0,235.0)
        val vocal = compensation(1000.0,2750.0,3150.0,4000.0)
        val high = compensation(6200.0,8000.0,11500.0,16000.0)
        fun add(hz: Double, gain: Double, q: Double, type: FilterType = FilterType.PEAK) {
            val coeff = DspCoefficientFactory.band(PeqBand(hz,gain,q,filterType=type),rate)
            if (coeff != BiquadCoefficients.IDENTITY) result.add(coeff)
        }
        val t = c.tone
        val b = t.bassBoost/1000.0; val p = t.bassPunch/1000.0
        val v = t.vocalClarity/1000.0; val w = t.analogWarmth/1000.0
        val f = t.bassFrequencyHz.toDouble()
        add(f*1.05,5*b*low+if(c.output.equalLoudnessEnabled) 3.0 else 0.0,1.056,FilterType.LOW_SHELF)
        add((f*1.32).coerceIn(52.0,138.0),4*p*low,1.28)
        add(235.0,-min(1.9,1.3*b+.8*p),1.4)
        add(3150.0,2.4*t.transientAttack/1000*vocal,1.45)
        add(265.0,-1.6*v,1.2)
        add(2750.0,4*v*vocal,1.08)
        add(6200.0,-min(4.0,3.4*t.deEsser/1000+.6*v),2.2)
        add(170.0,2.8*w*low,.85)
        add(350.0,1.8*w,1.05)
        add(11500.0,(2.2*v+4.2*t.trebleAir/1000)*high-1.8*w+
            if(c.output.equalLoudnessEnabled) 2.4 else 0.0,.96,FilterType.HIGH_SHELF)
        return result
    }
}
