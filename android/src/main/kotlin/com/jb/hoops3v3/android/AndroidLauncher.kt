package com.jb.hoops3v3.android

import android.os.Bundle
import com.badlogic.gdx.backends.android.AndroidApplication
import com.badlogic.gdx.backends.android.AndroidApplicationConfiguration
import com.jb.hoops3v3.HoopsGame

class AndroidLauncher : AndroidApplication() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val config = AndroidApplicationConfiguration().apply {
            useGL30 = true
            useImmersiveMode = true
            useWakelock = true
            useAccelerometer = false
            useCompass = false
            useGyroscope = false
            r = 8
            g = 8
            b = 8
            a = 8
            depth = 24
            numSamples = 4
        }
        initialize(HoopsGame(), config)
    }
}
