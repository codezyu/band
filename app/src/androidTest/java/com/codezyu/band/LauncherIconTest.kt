package com.codezyu.band

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LauncherIconTest {
    @Test fun heartFitsTheLauncherSafeZone() {
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val launcher=ctx.getDrawable(R.mipmap.ic_launcher) as AdaptiveIconDrawable
        if(Build.VERSION.SDK_INT>=33) assertNotNull(launcher.monochrome)
        val layer=launcher.foreground.mutate()
        val image=Bitmap.createBitmap(432,432,Bitmap.Config.ARGB_8888)
        layer.setBounds(0,0,432,432)
        layer.draw(Canvas(image))
        var warm=0
        var cool=0
        for(y in 0 until 432) for(x in 0 until 432){
            val pixel=image.getPixel(x,y)
            if(Color.alpha(pixel)<128) continue
            // Android adaptive icon safe circle: diameter 66 out of 108 dp.
            assertTrue((x-216)*(x-216)+(y-216)*(y-216)<=132*132)
            if(Color.red(pixel)>Color.blue(pixel))warm++ else cool++
        }
        assertTrue(warm>8000)
        assertTrue(cool>8000)
    }
}
