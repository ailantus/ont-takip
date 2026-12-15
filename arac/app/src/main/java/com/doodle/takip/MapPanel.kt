package com.doodle.takip

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.io.File

// Doodle renkleri
object DoodleColors {
    const val INK = 0xFF2B2B2B.toInt()
    const val CORAL = 0xFFFF6B6B.toInt()
    const val GREEN = 0xFF3ECF8E.toInt()
    const val BLUE = 0xFF4D96FF.toInt()
    const val YELLOW = 0xFFFFD93D.toInt()
}

/** Çizgi roman/pin görünümlü işaretçi için bitmap üretir. */
fun pinBitmap(context: Context, color: Int, symbol: String): Bitmap {
    val density = context.resources.displayMetrics.density
    val size = (56 * density).toInt()
    val bmp = Bitmap.createBitmap(size, (size * 1.02f).toInt(), Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val cx = size / 2f
    val cy = size * 0.42f
    val r = size * 0.34f

    // Kuyruk
    val tail = Path().apply {
        moveTo(cx - r * 0.55f, cy + r * 0.55f)
        lineTo(cx + r * 0.55f, cy + r * 0.55f)
        lineTo(cx, cy + r * 1.75f)
        close()
    }
    val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        this.color = DoodleColors.INK
    }
    val offset = 2.2f * density
    c.save()
    c.translate(offset, offset)
    c.drawPath(tail, inkPaint)
    c.drawCircle(cx, cy, r, inkPaint)
    c.restore()

    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        this.color = color
    }
    c.drawPath(tail, fillPaint)
    c.drawCircle(cx, cy, r, fillPaint)

    val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.4f * density
        this.color = DoodleColors.INK
    }
    c.drawPath(tail, strokePaint)
    c.drawCircle(cx, cy, r, strokePaint)

    // Beyaz iç kısım + sembol
    c.drawCircle(cx, cy, r * 0.52f, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.WHITE })
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = DoodleColors.INK
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
        textSize = r * 0.62f
    }
    val fm = textPaint.fontMetrics
    c.drawText(symbol, cx, cy - (fm.ascent + fm.descent) / 2, textPaint)
    return bmp
}

fun dotBitmap(context: Context): Bitmap {
    val density = context.resources.displayMetrics.density
    val size = (44 * density).toInt()
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val center = size / 2f
    val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = DoodleColors.INK }
    c.drawCircle(center, center, size * 0.34f, ink)
    c.drawCircle(center, center, size * 0.30f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = DoodleColors.BLUE })
    c.drawCircle(center, center, size * 0.13f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
    return bmp
}

class MapRefs(
    val mapView: MapView,
    val haloLine: Polyline,
    val doodleLine: Polyline,
    val startMarker: Marker,
    val endMarker: Marker,
    val currentMarker: Marker,
    val friendMarkers: MutableMap<String, Marker> = mutableMapOf(),
    val animators: MutableMap<String, android.animation.ValueAnimator> = mutableMapOf(),
    val animTargets: MutableMap<String, GeoPoint> = mutableMapOf(),
    val fenceCircle: org.osmdroid.views.overlay.Polygon
)

private val FriendPalette = listOf(
    0xFF9B5DE5.toInt(), 0xFFF15BB5.toInt(), 0xFF00BBF9.toInt(),
    0xFF00F5D4.toInt(), 0xFFFF9F1C.toInt(), 0xFF4361EE.toInt()
)

fun friendColorForId(id: String): Int =
    FriendPalette[kotlin.math.abs(id.hashCode()) % FriendPalette.size]

/**
 * OpenStreetMap (osmdroid) haritası + doodle rotası.
 * [points] canlı/sergilenen rotadır, [current] anlık konumdur.
 */
@Composable
fun DoodleMap(
    modifier: Modifier = Modifier,
    points: List<TrackPoint>,
    current: TrackPoint?,
    isTracking: Boolean,
    follow: Boolean,
    fitTrackId: String?,
    centerRequest: Int,
    zoomDelta: Int,
    friends: List<Friend> = emptyList(),
    focusPoint: TrackPoint? = null,
    focusTick: Int = 0,
    focusZoom: Double = 17.5,
    fenceCenter: GeoPoint? = null,
    fenceRadiusM: Double = 0.0
) {
    val context = LocalContext.current
    // Snapshot state yerine düz tutucular: AndroidView update bloğu içinde state yazmak
    // sonsuz yeniden-derleme döngüsüne (ANR) yol açar.
    val refsHolder = remember { object { var refs: MapRefs? = null } }
    val viewHolder = remember { object { var lastFitId: String? = null; var lastCenterReq = 0; var lastFocusTick = 0; var centeredOnce = false } }

    DisposableEffect(Unit) {
        onDispose {
            refsHolder.refs?.mapView?.onDetach()
        }
    }

    // Rotayı, alt panel ve sağ butonların altında kalmayacak şekilde sığdırır:
    // güney kenarı özellikle genişletilir.
    fun fitRoute(mv: MapView, pts: List<GeoPoint>) {
        try {
            val b0 = BoundingBox.fromGeoPoints(pts)
            val latR = (b0.latNorth - b0.latSouth).coerceAtLeast(0.0005)
            val lonR = (b0.lonEast - b0.lonWest).coerceAtLeast(0.0005)
            val bb = BoundingBox(
                b0.latNorth + latR * 0.20,
                b0.lonEast + lonR * 0.20,
                b0.latSouth - latR * 0.60,
                b0.lonWest - lonR * 0.20
            )
            mv.zoomToBoundingBox(bb, true, 48)
        } catch (_: Exception) {
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            // osmdroid yapılandırması (anahtar gerekmez)
            Configuration.getInstance().userAgentValue = ctx.packageName
            Configuration.getInstance().osmdroidTileCache = File(ctx.cacheDir, "osmdroid").apply { mkdirs() }

            // MapView doğrudan AndroidView'e değil, MATCH_PARENT'lı bir kapsayıcıya konur.
            // (Aksi halde osmdroid, Compose içinde yanlış boyut/konumla karoları çizebiliyor.)
            val container = FrameLayout(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                clipChildren = true
            }
            val mv = MapView(ctx).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                setTileSource(TileSourceFactory.MAPNIK)
                setMultiTouchControls(true)
                setBuiltInZoomControls(false)
                minZoomLevel = 3.0
                maxZoomLevel = 19.0
                controller.setZoom(17.0)
                // Açılışta kendi konumundan başla (yoksa İstanbul varsayılanı)
                val startPt = focusPoint?.let { GeoPoint(it.lat, it.lon) } ?: friends.firstOrNull { it.code == "vehicle" }?.let { GeoPoint(it.lat, it.lon) } ?: current?.let { GeoPoint(it.lat, it.lon) } ?: GeoPoint(41.0082, 28.9784)
                controller.setCenter(startPt)
            }
            container.addView(mv)
            // İlk karede görünüm boyutu 0 olabilir; layout sonrası rota sığdırma burada denenir.
            container.post {
                val fid = fitTrackId
                if (fid != null && points.size >= 2 && mv.width > 100) {
                    viewHolder.lastFitId = fid
                    fitRoute(mv, points.map { GeoPoint(it.lat, it.lon) })
                } else if (mv.zoomLevel < 17.0) {
                    mv.controller.setZoom(17.0)
                }
            }

            val density = ctx.resources.displayMetrics.density

            val haloLine = Polyline(mv).apply {
                paint.apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 10f * density
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                    color = Color.WHITE
                    alpha = 210
                    isAntiAlias = true
                }
            }
            val doodleLine = Polyline(mv).apply {
                paint.apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 5.5f * density
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                    color = DoodleColors.CORAL
                    pathEffect = DashPathEffect(floatArrayOf(16f * density, 10f * density), 0f)
                    isAntiAlias = true
                }
            }

            fun makeMarker(icon: Bitmap, title: String): Marker {
                return Marker(mv).apply {
                    this.icon = BitmapDrawable(ctx.resources, icon)
                    this.title = title
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                    position = GeoPoint(0.0, 0.0)
                }
            }

            val startMarker = makeMarker(pinBitmap(ctx, DoodleColors.GREEN, "▶"), "Başlangıç")
            val endMarker = makeMarker(pinBitmap(ctx, DoodleColors.CORAL, "■"), "Bitiş")
            val currentMarker = Marker(mv).apply {
                icon = BitmapDrawable(ctx.resources, dotBitmap(ctx))
                title = "Ben"
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                position = GeoPoint(41.0082, 28.9784)
            }

            mv.overlayManager.add(haloLine)
            mv.overlayManager.add(doodleLine)
            mv.overlayManager.add(startMarker)
            mv.overlayManager.add(endMarker)
            mv.overlayManager.add(currentMarker)

            val fenceCircle = org.osmdroid.views.overlay.Polygon(mv).apply {
                setFillColor(Color.argb(38, 255, 107, 107))
                setStrokeColor(DoodleColors.CORAL)
                setStrokeWidth(3f * density)
                setVisible(false)
            }
            mv.overlayManager.add(fenceCircle)

            refsHolder.refs = MapRefs(mv, haloLine, doodleLine, startMarker, endMarker, currentMarker, fenceCircle = fenceCircle)
            container
        },
        update = { _ ->
            val r = refsHolder.refs ?: return@AndroidView
            val mv = r.mapView
            val geoPoints = points.map { GeoPoint(it.lat, it.lon) }
            r.haloLine.setPoints(geoPoints)
            r.doodleLine.setPoints(geoPoints)

            if (geoPoints.isNotEmpty()) {
                r.startMarker.position = geoPoints.first()
                r.startMarker.setVisible(fitTrackId != null || points.size > 1)
                val last = geoPoints.last()
                if (isTracking && current != null) {
                    r.currentMarker.position = GeoPoint(current.lat, current.lon)
                    r.currentMarker.setVisible(true)
                    r.endMarker.setVisible(false)
                } else {
                    r.currentMarker.position = last
                    r.currentMarker.setVisible(fitTrackId == null)
                    r.endMarker.position = last
                    r.endMarker.setVisible(points.size > 1)
                }
            } else if (current != null) {
                r.startMarker.setVisible(false)
                r.endMarker.setVisible(false)
                r.currentMarker.position = GeoPoint(current.lat, current.lon)
                r.currentMarker.setVisible(true)
            } else {
                r.startMarker.setVisible(false)
                r.endMarker.setVisible(false)
                r.currentMarker.setVisible(false)
            }

            // Arkadaş pinlerini senkronla: yeni arkadaş = yeni işaretçi, giden = kaldır
            run {
                val seenIds = mutableSetOf<String>()
                for (f in friends) {
                    seenIds.add(f.id)
                    var m = r.friendMarkers[f.id]
                    if (m == null) {
                        val initial = if (f.code == "vehicle") "🚗" else (f.name.trim().firstOrNull()?.uppercase()?.toString() ?: "?")
                        m = Marker(mv).apply {
                            icon = BitmapDrawable(mv.resources, pinBitmap(mv.context, friendColorForId(f.id), initial))
                            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                            mv.overlayManager.add(this)
                            setOnMarkerClickListener { mm, _ ->
                                mm.showInfoWindow()
                                mv.controller.animateTo(mm.position)
                                true
                            }
                        }
                        r.friendMarkers[f.id] = m
                    }
                    val target = GeoPoint(f.lat, f.lon)
                    val curPos = m.position
                    val dArr = FloatArray(1)
                    android.location.Location.distanceBetween(curPos.latitude, curPos.longitude, target.latitude, target.longitude, dArr)
                    val prevAnimTarget = r.animTargets[f.id]
                    val targetChanged = if (prevAnimTarget == null) true else {
                        val ta = FloatArray(1)
                        android.location.Location.distanceBetween(prevAnimTarget.latitude, prevAnimTarget.longitude, target.latitude, target.longitude, ta)
                        ta[0] > 2f
                    }
                    if (dArr[0] > 1f && (targetChanged || r.animators[f.id]?.isRunning != true)) {
                        // Yumuşak kaydırma: pin yeni konuma ışınlanmaz, kayarak ilerler (kamera de eşlik eder)
                        r.animators[f.id]?.cancel()
                        r.animTargets[f.id] = target
                        val startLat = curPos.latitude
                        val startLon = curPos.longitude
                        val animator = android.animation.ValueAnimator.ofFloat(0f, 1f)
                        animator.duration = 1200
                        animator.interpolator = android.view.animation.LinearInterpolator()
                        animator.addUpdateListener { anim ->
                            val t = anim.animatedValue as Float
                            val lat2 = startLat + (target.latitude - startLat) * t
                            val lon2 = startLon + (target.longitude - startLon) * t
                            m.position = GeoPoint(lat2, lon2)
                            val fp = focusPoint
                            if (fp != null && kotlin.math.abs(fp.lat - target.latitude) < 0.000001 && kotlin.math.abs(fp.lon - target.longitude) < 0.000001) {
                                mv.controller.setCenter(GeoPoint(lat2, lon2))
                            }
                            mv.invalidate()
                        }
                        animator.start()
                        r.animators[f.id] = animator
                    }
                    val stale = System.currentTimeMillis() - f.receivedMs > 5 * 60 * 1000
                    val desiredTitle = when {
                        f.code == "vehicle" && f.vehicleStatus.isNotBlank() -> "${f.name} • ${f.vehicleStatus}"
                        stale -> "${f.name} (son konum)"
                        else -> f.name
                    }
                    if (m.title != desiredTitle) {
                        val initial = if (f.code == "vehicle") "🚗" else (f.name.trim().firstOrNull()?.uppercase()?.toString() ?: "?")
                        m.icon = BitmapDrawable(mv.resources, pinBitmap(mv.context, friendColorForId(f.id), initial))
                        m.title = desiredTitle
                    }
                    m.snippet = listOfNotNull(
                        f.vehicleStatus.ifBlank { null },
                        if (f.vehicleMoving && f.vehicleSpeedKmh >= 1.0) String.format(java.util.Locale("tr", "TR"), "%.1f", f.vehicleSpeedKmh) + " km/sa" else null,
                        fmtCoord(f.lat) + ", " + fmtCoord(f.lon)
                    ).joinToString(" • ")
                    m.setVisible(true)
                }
                val staleIds = r.friendMarkers.keys.filter { it !in seenIds }
                for (id in staleIds) {
                    r.animators.remove(id)?.cancel()
                    r.animTargets.remove(id)
                    r.friendMarkers.remove(id)?.let { mv.overlayManager.remove(it) }
                }
            }

            // Çember (alan) gösterimi
            r.fenceCircle.setVisible(fenceCenter != null && fenceRadiusM > 0)
            if (fenceCenter != null && fenceRadiusM > 0) {
                r.fenceCircle.setPoints(org.osmdroid.views.overlay.Polygon.pointsAsCircle(fenceCenter, fenceRadiusM))
            }

            val focusPending = focusTick != viewHolder.lastFocusTick && focusTick > 0

            // Uygulama açılışında ilk konum geldiğinde kendi konumuna ortala (takip başlamasa da)
            // Arkadaş odağı istenmişse onu ezme: önce açılış ortalaması, sonra arkadaş odağı
            if (!focusPending && fitTrackId == null && current != null && !viewHolder.centeredOnce && focusPoint == null && friends.none { it.code == "vehicle" }) {
                viewHolder.centeredOnce = true
                mv.controller.setCenter(GeoPoint(current.lat, current.lon))
                if (mv.zoomLevel < 17.0) mv.controller.setZoom(17.5)
            }

            // Arkadaşa odaklanma: yumuşak kaydırma; 25 m ölü bölgede takılmayı önle, zoom'u her seferinde sıfırlama
            if (focusPending) {
                viewHolder.lastFocusTick = focusTick
                viewHolder.centeredOnce = true
                focusPoint?.let {
                    val target = GeoPoint(it.lat, it.lon)
                    val center = mv.mapCenter
                    val res = FloatArray(1)
                    android.location.Location.distanceBetween(center.latitude, center.longitude, target.latitude, target.longitude, res)
                    val animatingToTarget = r.animTargets.values.any { at ->
                        val dd = FloatArray(1)
                        android.location.Location.distanceBetween(at.latitude, at.longitude, target.latitude, target.longitude, dd)
                        dd[0] < 5f
                    }
                    if (res[0] > 25f && !animatingToTarget) {
                        mv.controller.animateTo(target)
                    }
                    if (kotlin.math.abs(mv.zoomLevel - focusZoom) > 0.3) {
                        mv.controller.setZoom(focusZoom)
                    }
                }
            }

            // Geçmiş rotası seçildiğinde rotaya sığdır
            if (fitTrackId != null && fitTrackId != viewHolder.lastFitId && geoPoints.size >= 2 && mv.width > 100 && mv.height > 100) {
                viewHolder.lastFitId = fitTrackId
                fitRoute(mv, geoPoints)
            }

            // "Konumum" butonu
            if (centerRequest != viewHolder.lastCenterReq && centerRequest > 0) {
                viewHolder.lastCenterReq = centerRequest
                val target = current ?: points.lastOrNull()
                if (target != null) {
                    mv.controller.animateTo(GeoPoint(target.lat, target.lon))
                    if (mv.zoomLevel < 17.0) mv.controller.setZoom(17.5)
                }
            }

            if (zoomDelta != 0) {
                // zoomDelta yalnızca tetikleyici; değeri update içinde bir kez uygula
                // (delta işareti üst katmanda anlık olay olarak gönderilir, burada state'e yazılmaz)
            }

            if (follow && isTracking && current != null && fitTrackId == null && !focusPending) {
                mv.controller.animateTo(GeoPoint(current.lat, current.lon))
            }
            mv.invalidate()
        }
    )

    // Yakınlaştırma butonları için ayrı etki
    androidx.compose.runtime.LaunchedEffect(zoomDelta) {
        if (zoomDelta > 0) refsHolder.refs?.mapView?.controller?.zoomIn()
        else if (zoomDelta < 0) refsHolder.refs?.mapView?.controller?.zoomOut()
    }
}
