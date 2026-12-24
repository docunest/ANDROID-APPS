package com.docunest.dock.home

/**
 * YouTube paused every video 0.2 s after each play (car, 2026-12-24). Beside the map our browser covers about a quarter of the
 * screen; from `outerWidth`/`outerHeight` YouTube's page takes that for Android's floating picture-in-picture window
 * (player.getVisibilityState() = 7), which it pauses without Premium. The video is in a normal page, so the page is told the
 * whole screen. The `resize` makes YouTube look again if it already decided. Safe to run more than once.
 */
object YouTubeWindow {
    const val JS = "(function(){if(window.__whole)return;window.__whole=1;" +
        "Object.defineProperty(window,'outerWidth',{configurable:true,get:function(){return screen.width}});" +
        "Object.defineProperty(window,'outerHeight',{configurable:true,get:function(){return screen.height}});" +
        "window.dispatchEvent(new Event('resize'))})()"

    fun has(url: String?): Boolean {
        val host = runCatching { java.net.URI(url.orEmpty().substringBefore('?').substringBefore('#')).host }.getOrNull() ?: return false
        return host == "youtube.com" || host.endsWith(".youtube.com")
    }
}
