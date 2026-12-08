package cn.partialy.pm.ui.player.theme.render.particle

/**
 * 固定容量粒子对象池（环境粒子硬上限 MAX_AMBIENT_PARTICLES = 120，零每帧对象分配与 GC 抖动）。
 */
class ParticlePool(
    capacity: Int = DEFAULT_CAPACITY,
) {
    class Particle {
        var active: Boolean = false
        var tier: Int = 0
        var baseX: Float = 0f
        var x: Float = 0f
        var y: Float = 0f
        var vx: Float = 0f
        var vy: Float = 0f
        var radius: Float = 2f
        var length: Float = 16f
        var speed: Float = 30f
        var swayAmp: Float = 10f
        var swayFreq: Float = 1f
        var phase: Float = 0f
        var age: Float = 0f
        var rotation: Float = 0f
        var rotationSpeed: Float = 0f
        var twinkleSpeed: Float = 1.5f
        var alpha: Float = 0.8f
        var colorArgb: Int = 0xFFFFFFFF.toInt()
    }

    val capacity: Int = capacity.coerceIn(1, MAX_AMBIENT_PARTICLES)
    val items: Array<Particle> = Array(this.capacity) { Particle() }

    var activeCount: Int = 0
        private set

    fun setActiveCount(requested: Int): Int {
        val clamped = requested.coerceIn(0, capacity)
        if (clamped < activeCount) {
            for (i in clamped until activeCount) {
                items[i].active = false
            }
        }
        activeCount = clamped
        return clamped
    }

    inline fun forEachActive(block: (index: Int, particle: Particle) -> Unit) {
        val count = activeCount
        for (i in 0 until count) {
            block(i, items[i])
        }
    }

    fun clear() {
        for (item in items) {
            item.active = false
        }
        activeCount = 0
    }

    companion object {
        const val MAX_AMBIENT_PARTICLES = 120
        const val DEFAULT_CAPACITY = 80
    }
}
