package cn.partialy.pm.ui.splash

import org.junit.Assert.assertEquals
import org.junit.Test

class SplashGreetingPolicyTest {

    @Test
    fun `24小时全部映射到正确的5档问候时段`() {
        val expected = mapOf(
            0 to SplashGreetingPolicy.TimeSlot.LateNight,
            1 to SplashGreetingPolicy.TimeSlot.LateNight,
            2 to SplashGreetingPolicy.TimeSlot.LateNight,
            3 to SplashGreetingPolicy.TimeSlot.LateNight,
            4 to SplashGreetingPolicy.TimeSlot.LateNight,
            5 to SplashGreetingPolicy.TimeSlot.Morning,
            6 to SplashGreetingPolicy.TimeSlot.Morning,
            7 to SplashGreetingPolicy.TimeSlot.Morning,
            8 to SplashGreetingPolicy.TimeSlot.Morning,
            9 to SplashGreetingPolicy.TimeSlot.Morning,
            10 to SplashGreetingPolicy.TimeSlot.Morning,
            11 to SplashGreetingPolicy.TimeSlot.Noon,
            12 to SplashGreetingPolicy.TimeSlot.Noon,
            13 to SplashGreetingPolicy.TimeSlot.Noon,
            14 to SplashGreetingPolicy.TimeSlot.Afternoon,
            15 to SplashGreetingPolicy.TimeSlot.Afternoon,
            16 to SplashGreetingPolicy.TimeSlot.Afternoon,
            17 to SplashGreetingPolicy.TimeSlot.Afternoon,
            18 to SplashGreetingPolicy.TimeSlot.Evening,
            19 to SplashGreetingPolicy.TimeSlot.Evening,
            20 to SplashGreetingPolicy.TimeSlot.Evening,
            21 to SplashGreetingPolicy.TimeSlot.Evening,
            22 to SplashGreetingPolicy.TimeSlot.Evening,
            23 to SplashGreetingPolicy.TimeSlot.LateNight,
        )

        for (hour in 0..23) {
            assertEquals("hour=$hour", expected.getValue(hour), SplashGreetingPolicy.slotForHour(hour))
        }
    }
}
