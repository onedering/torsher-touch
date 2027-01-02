package app.torsher.androidtv

import android.view.View
import android.widget.FrameLayout

/** Optional spatial presentation. The activity retains one player, session and navigation stack. */
internal interface Headset {
    val presenting: Boolean
    fun navigation(select: (TouchAction) -> Unit): View
    fun highlight(route: String)
    fun bind(layer: FrameLayout, catalog: NativeCatalog, open: (String) -> Unit)
    fun unbind()
    fun beginSource(web: android.webkit.WebView?, fileName: String, catalogFile: VrCatalogFile?)
    fun videoFormat(width: Int, height: Int, stereoMode: Int, projectionData: ByteArray?)
    fun videoChanged(active: Boolean)
    fun frameVisible(visible: Boolean)
    fun aspectChanged(aspect: Float?)
    fun consumeBack(): Boolean
}
