package cn.partialy.pm.audioeffect

import cn.partialy.pm.audioeffect.dsp.DspEngine
import cn.partialy.pm.audioeffect.dsp.stage.ReverbStage
import cn.partialy.pm.audioeffect.migration.AudioEffectsMigrationV2
import cn.partialy.pm.audioeffect.model.*
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import kotlin.math.abs

class DspMvpTest {
    private fun impulse(rate: Int, channels: Int, config: ReverbConfig): DoubleArray {
        val stage = ReverbStage(rate,channels)
        stage.configure(config)
        val frame = DoubleArray(channels)
        return DoubleArray(rate*channels) { i ->
            val ch = i%channels
            if(ch==0) {
                frame.fill(if(i==0) .7 else 0.0)
                stage.process(frame)
            }
            frame[ch]
        }
    }

    @Test fun allRoomsProduceFiniteDistinctTails() {
        for(rate in listOf(44100,48000,96000,192000)) {
            val rooms=ReverbMode.entries.filter { it!=ReverbMode.NONE }.map { mode ->
                impulse(rate,2,ReverbConfig(mode,1000,20,350))
            }
            for(samples in rooms) {
                assertTrue(samples.all { it.isFinite() && abs(it)<=1.0 })
                assertTrue(samples.drop(2).any { abs(it)>1e-5 })
                assertTrue((2 until samples.size step 2).any { abs(samples[it]-samples[it+1])>1e-5 })
            }
            assertEquals(rooms.size,rooms.map { it.contentHashCode() }.distinct().size)
        }
    }

    @Test fun bypassAndPredelayAndDamping() {
        val base=ReverbConfig(ReverbMode.HALL,1000,0,350)
        val dry=impulse(48000,1,base.copy(wet=0))
        assertEquals(.7,dry[0],0.0)
        assertTrue(dry.drop(1).all { it==0.0 })
        assertArrayEquals(dry,impulse(48000,1,base.copy(mode=ReverbMode.NONE)),0.0)
        val early=impulse(48000,1,base)
        val late=impulse(48000,1,base.copy(preDelayMs=60))
        val firstEarly=early.indices.first { it>0 && abs(early[it])>1e-8 }
        val firstLate=late.indices.first { it>0 && abs(late[it])>1e-8 }
        assertEquals(2880,firstLate-firstEarly)
        assertFalse(early.contentEquals(impulse(48000,1,base.copy(damping=900))))
    }

    @Test fun engineTailAndFlushAndBypass() {
        val engine=DspEngine(48000,2)
        val config=DspConfig(enabled=true,reverb=ReverbConfig(ReverbMode.HALL,1000,0,350))
        val snap=DspSnapshot(1,config)
        engine.reset(snap)
        fun process(b: ByteArray): ByteArray {
            val output=ByteBuffer.allocate(b.size)
            engine.process(ByteBuffer.wrap(b),output)
            assertEquals(b.size,output.position())
            return output.array()
        }
        val input=ByteArray(4).apply { this[1]=80; this[3]=80 }
        process(input)
        assertTrue(process(ByteArray(48000*4)).any { it!=0.toByte() })
        engine.reset(snap)
        assertTrue(process(ByteArray(48000*4)).all { it==0.toByte() })
        engine.update(snap.copy(revision=2,abBypass=true))
        process(ByteArray(4800*4))
        assertTrue(engine.isBypassed)
        assertArrayEquals(input,process(input))
    }

    @Test fun presetsHaveStableIdsAndRoundTripFullConfig() {
        val presets=AudioEffectsMigrationV2.builtIns()
        assertEquals(10,presets.size)
        assertEquals(presets.size,presets.map { it.id }.distinct().size)
        for(p in DspMvpPresets.builtIns()) {
            val s=DspConfigNormalizer.normalizeState(AudioEffectsStateV2(config=p.config.copy(enabled=true),selectedPresetId=p.id))
            assertEquals(p.id,s.selectedPresetId)
            val encoded=Json.encodeToString(AudioEffectsStateV2.serializer(),s)
            assertEquals(s,Json.decodeFromString(AudioEffectsStateV2.serializer(),encoded))
        }
    }
}
