package jp.local.smbvideo.domain

internal inline fun isBlankThumbnailFrame(width: Int, height: Int, rgbAt: (Int, Int) -> Int): Boolean {
    var dark = 0
    var white = 0
    var sampled = 0
    for (y in 0 until height step 16) for (x in 0 until width step 16) {
        val rgb = rgbAt(x, y)
        val red = (rgb shr 16) and 255
        val green = (rgb shr 8) and 255
        val blue = rgb and 255
        val brightness = red * 0.2126 +
            green * 0.7152 + blue * 0.0722
        if (brightness < 20) dark++
        if (red >= 245 && green >= 245 && blue >= 245) white++
        sampled++
    }
    return sampled > 0 && maxOf(dark, white) * 100 >= sampled * 95
}
