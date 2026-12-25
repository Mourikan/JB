package com.jb.hoops3v3.android

import android.graphics.Color
import android.graphics.Typeface
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.os.Bundle
import android.util.Log
import android.widget.ScrollView
import android.widget.TextView
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Input
import com.badlogic.gdx.backends.android.AndroidApplication
import com.badlogic.gdx.backends.android.AndroidApplicationConfiguration
import com.jb.hoops3v3.CrashGuard
import com.jb.hoops3v3.HoopsGame

class AndroidLauncher : AndroidApplication() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            initialize(CrashGuard(HoopsGame()), configuration())
            // Registra un callback de la ventana: tiene que hacerse en el hilo de interfaz, no en create(), que corre en el hilo GL.
            Gdx.input.setCatchKey(Input.Keys.BACK, true)
        } catch (t: Throwable) {
            showCrash(t)
        }
    }

    /** Todos los shaders son GLSL ES 1.00: basta un contexto ES 2.0, disponible en cualquier dispositivo. */
    private fun configuration() = AndroidApplicationConfiguration().apply {
        useGL30 = false
        useImmersiveMode = true
        useWakelock = true
        useAccelerometer = false
        useCompass = false
        useGyroscope = false
        r = 8
        g = 8
        b = 8
        a = 8
        depth = if (supports(24, 0)) 24 else 16
        numSamples = if (supports(depth, 2)) 2 else 0
    }

    /** Pregunta a EGL antes de crear la superficie: nunca se pide una configuración que el dispositivo no ofrezca. */
    private fun supports(depth: Int, samples: Int): Boolean = try {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        val wanted = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_DEPTH_SIZE, depth, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_SAMPLE_BUFFERS, if (samples > 0) 1 else 0, EGL14.EGL_SAMPLES, samples, EGL14.EGL_NONE
        )
        val found = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        EGL14.eglInitialize(display, version, 0, version, 1) &&
            EGL14.eglChooseConfig(display, wanted, 0, found, 0, 1, count, 0) && count[0] > 0
    } catch (t: Throwable) {
        Log.w(TAG, "Consulta EGL fallida", t)
        false
    }

    /** Fallo anterior al hilo GL (por ejemplo una librería nativa que no carga): se muestra con vistas de Android. */
    private fun showCrash(t: Throwable) {
        Log.e(TAG, "Arranque fallido", t)
        val text = TextView(this).apply {
            setText("STREET HOOPS 3v3\n\n${Log.getStackTraceString(t)}")
            setTextColor(Color.WHITE)
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setPadding(48, 48, 48, 48)
            setTextIsSelectable(true)
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.rgb(150, 12, 24))
            addView(text)
        })
    }

    private companion object {
        const val TAG = "StreetHoops"
    }
}
