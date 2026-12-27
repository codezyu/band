package com.codezyu.band

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LauncherIconTest {
    private val ctx get()=InstrumentationRegistry.getInstrumentation().targetContext
    private val launcher get()=ctx.getDrawable(R.mipmap.ic_launcher) as AdaptiveIconDrawable

    private fun render(drawable:Drawable,size:Int):Bitmap {
        val image=Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888)
        drawable.mutate().setBounds(0,0,size,size)
        drawable.draw(Canvas(image))
        return image
    }

    private fun assertInsideSafeZone(image:Bitmap) {
        // 66dp circle within the 108dp adaptive layer, rendered at 4 pixels/dp.
        for(y in 0 until image.height) for(x in 0 until image.width) {
            if(Color.alpha(image.getPixel(x,y))<128) continue
            assertTrue((x-216)*(x-216)+(y-216)*(y-216)<=132*132)
        }
    }

    @Test fun spectrumKeepsItsColorsAndFitsTheLauncherSafeZone() {
        val image=render(launcher.foreground,432)
        assertInsideSafeZone(image)
        // Sample each bar away from overlaps on the horizontal center line.
        val hsv=FloatArray(3)
        for((x,hue) in listOf(141 to 155f..180f,191 to 181f..210f,241 to 211f..245f,291 to 246f..280f)){
            val pixel=image.getPixel(x,216)
            assertEquals(255,Color.alpha(pixel))
            Color.colorToHSV(pixel,hsv)
            assertTrue("Unexpected hue at $x: ${hsv[0]}",hsv[0] in hue)
        }
        assertEquals(255,Color.alpha(render(launcher.background,108).getPixel(54,54)))
    }

    private fun assertFourBars(image:Bitmap) {
        var bars=0
        var previous=false
        for(x in 0 until image.width){
            val visible=Color.alpha(image.getPixel(x,image.height/2))>=128
            if(visible && !previous) bars++
            previous=visible
        }
        assertEquals(4,bars)
    }

    @Test fun monochromeBarsStaySeparateOnTheLauncherAndInTheStatusBar() {
        assertFourBars(render(requireNotNull(ctx.getDrawable(R.drawable.brand_monochrome)),24))
        if(Build.VERSION.SDK_INT>=33) {
            val themed=render(requireNotNull(launcher.monochrome),432)
            assertInsideSafeZone(themed)
            assertFourBars(themed)
        }
    }
}
