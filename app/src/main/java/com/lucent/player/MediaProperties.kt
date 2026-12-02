@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.lucent.player

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.location.Address
import android.location.Geocoder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import android.text.format.Formatter
import android.util.Xml
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.DateFormat
import java.text.DecimalFormat
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Date
import java.util.Locale
import org.xmlpull.v1.XmlPullParser
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

internal data class MediaDetails(
    val width: Int = 0,
    val height: Int = 0,
    val place: String? = null,
    val album: String? = null,
    val taken: String? = null,
    val camera: String? = null,
    val lens: String? = null,
    val exposure: List<Pair<String, String>> = emptyList(),
)

private fun dateLabel(time: Long, precise: Boolean = false): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, if (precise) DateFormat.MEDIUM else DateFormat.SHORT).format(Date(time))

internal fun readMediaDetails(context: Context, item: LocalMedia): MediaDetails {
    val uri = Uri.parse(item.url)
    if (!isMediaItem(uri)) return MediaDetails()
    val resolver = context.contentResolver
    val visual = item.image || item.video
    val modern = Build.VERSION.SDK_INT >= 29
    val columns = buildList {
        add(if (modern) MediaColumns.RELATIVE_PATH else MediaColumns.DATA)
        if (visual) addAll(listOf(MediaColumns.WIDTH, MediaColumns.HEIGHT))
        if (visual && modern) add(MediaColumns.BUCKET_DISPLAY_NAME)
    }.toTypedArray()
    val indexed = runCatching {
        resolver.query(uri, columns, null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val path = cursor.getString(0)?.takeIf(String::isNotBlank)
            val folder = if (modern) path?.trimEnd('/') else path?.substringBeforeLast('/', "")
            val storage = if (modern && MediaStore.getVolumeName(uri) != MediaStore.VOLUME_EXTERNAL_PRIMARY) "外置存储" else "手机存储"
            val bucket = if (visual && modern) cursor.getString(3)?.takeIf(String::isNotBlank) else null
            MediaDetails(
                width = if (visual) cursor.getInt(1) else 0,
                height = if (visual) cursor.getInt(2) else 0,
                place = folder?.let { if (modern) "$storage/$it/" else "$it/" },
                album = if (visual) bucket ?: folder?.substringAfterLast('/')?.takeIf(String::isNotBlank) else null,
                taken = item.takenAt?.let(::dateLabel),
            )
        }
    }.getOrNull() ?: MediaDetails(taken = item.takenAt?.let(::dateLabel))
    if (!item.image) return indexed

    val exif = readPhotoExif(context, uri)
    val bounds = if (indexed.width > 0 && indexed.height > 0) null else runCatching {
        BitmapFactory.Options().apply {
            inJustDecodeBounds = true
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, this) }
        }
    }.getOrNull()
    val width = indexed.width.takeIf { it > 0 } ?: bounds?.outWidth ?: 0
    val height = indexed.height.takeIf { it > 0 } ?: bounds?.outHeight ?: 0
    if (exif == null) return indexed.copy(width = width, height = height)
    val xmp = captureXmp(exif.getAttributeBytes(ExifInterface.TAG_XMP))
    fun tag(vararg names: String) = names.firstNotNullOfOrNull { name ->
        photoMetadataText(exif.getAttribute(name)) ?: photoMetadataText(xmp[name])
    }
    fun number(vararg names: String) = names.firstNotNullOfOrNull { name ->
        exif.getAttributeDouble(name, Double.NaN).takeIf(Double::isFinite) ?: photoRational(xmp[name])
    }
    val make = tag(ExifInterface.TAG_MAKE)
    val model = tag(ExifInterface.TAG_MODEL)
    val camera = if (model == null) make else if (make == null || model.startsWith(make, ignoreCase = true)) model else "$make $model"
    val decimal = DecimalFormat("0.##")
    val taken = tag(ExifInterface.TAG_DATETIME_ORIGINAL)?.let {
        runCatching {
            LocalDateTime.parse(it, DateTimeFormatter.ofPattern("uuuu:MM:dd HH:mm:ss", Locale.ROOT))
                .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT))
        }.getOrNull()
    } ?: indexed.taken
    val lens = tag(ExifInterface.TAG_LENS_MODEL, "Lens") ?: lensFocalRange(tag(ExifInterface.TAG_LENS_SPECIFICATION), decimal)
    return indexed.copy(width = width, height = height, taken = taken, camera = camera,
        lens = lens,
        exposure = buildList {
            tag(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, ExifInterface.TAG_ISO_SPEED,
                ExifInterface.TAG_RECOMMENDED_EXPOSURE_INDEX, ExifInterface.TAG_STANDARD_OUTPUT_SENSITIVITY)
                ?.takeIf { it.substringBefore(',').toIntOrNull()?.let { value -> value > 0 } == true }?.let { add("ISO" to it) }
            number(ExifInterface.TAG_EXPOSURE_BIAS_VALUE)?.let { add("曝光补偿" to (decimal.format(it) + " EV")) }
            (number(ExifInterface.TAG_EXPOSURE_TIME)?.takeIf { it > 0 }
                ?: number(ExifInterface.TAG_SHUTTER_SPEED_VALUE)?.let { 2.0.pow(-it) })
                ?.takeIf { it.isFinite() && it > 0 }?.let { add("快门" to shutterLabel(it)) }
            (number(ExifInterface.TAG_F_NUMBER)?.takeIf { it > 0 }
                ?: number(ExifInterface.TAG_APERTURE_VALUE)?.let { 2.0.pow(it / 2) })
                ?.takeIf { it.isFinite() && it > 0 }?.let { add("光圈" to ("ƒ/" + decimal.format(it))) }
            number(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, "FocalLengthIn35mmFilm")?.takeIf { it > 0 }
                ?.let { add("35 mm 等效焦距" to (decimal.format(it) + " mm")) }
            number(ExifInterface.TAG_FOCAL_LENGTH)?.takeIf { it > 0 }?.let { add("焦距" to (decimal.format(it) + " mm")) }
            exif.getAttributeInt(ExifInterface.TAG_FLASH, -1).takeIf { it >= 0 }
                ?.let { add("闪光灯" to if (it and 1 == 1) "已闪光" else "未闪光") }
            number(ExifInterface.TAG_DIGITAL_ZOOM_RATIO)?.takeIf { it > 1.0 }?.let { add("数码变焦" to (decimal.format(it) + "×")) }
        },
    )
}

private fun readPhotoExif(context: Context, uri: Uri): ExifInterface? {
    val resolver = context.contentResolver
    return runCatching { resolver.openFileDescriptor(uri, "r")?.use { ExifInterface(it.fileDescriptor) } }.getOrNull()
        ?: runCatching { resolver.openInputStream(uri)?.use(::ExifInterface) }.getOrNull()
}

private fun photoMetadataText(value: String?): String? = value?.trim()
    ?.takeIf { it.isNotEmpty() && !it.equals("unknown", true) && it != "-" }

private fun photoRational(value: String?): Double? {
    val numerator = value?.substringBefore('/')?.trim()?.toDoubleOrNull() ?: return null
    val denominator = value.substringAfter('/', "1").trim().toDoubleOrNull() ?: return null
    return (numerator / denominator).takeIf(Double::isFinite)
}

private fun lensFocalRange(value: String?, decimal: DecimalFormat): String? {
    val limits = value?.split(',') ?: return null
    val min = photoRational(limits.firstOrNull())?.takeIf { it > 0 } ?: return null
    val max = photoRational(limits.getOrNull(1))?.takeIf { it > min }
    return decimal.format(min) + (max?.let { "–" + decimal.format(it) }.orEmpty()) + " mm"
}

internal fun captureXmp(bytes: ByteArray?): Map<String, String> {
    if (bytes == null || bytes.size > 256 * 1024) return emptyMap()
    val fields = setOf("Make", "Model", "Lens", "LensModel", "LensSpecification", "PhotographicSensitivity", "ISOSpeed",
        "FNumber", "ApertureValue", "ExposureTime", "ShutterSpeedValue", "ExposureBiasValue", "FocalLength", "FocalLengthIn35mmFilm")
    return buildMap {
        runCatching {
            val parser = Xml.newPullParser()
            bytes.inputStream().use { input ->
                parser.setInput(input, null)
                var field: String? = null
                var event = parser.eventType
                while (event != XmlPullParser.END_DOCUMENT) {
                    when (event) {
                        XmlPullParser.START_TAG -> {
                            for (index in 0 until parser.attributeCount) {
                                val key = parser.getAttributeName(index).substringAfter(':')
                                if (key in fields) put(key, parser.getAttributeValue(index))
                            }
                            field = parser.name.substringAfter(':').takeIf { it in fields }
                        }
                        XmlPullParser.TEXT -> field?.let { put(it, parser.text) }
                        XmlPullParser.END_TAG -> field = null
                    }
                    event = parser.next()
                }
            }
        }
    }
}

internal fun shutterLabel(seconds: Double): String {
    if (seconds in 0.000001..0.5) {
        val reciprocal = 1 / seconds
        val rounded = reciprocal.roundToInt()
        if (abs(reciprocal - rounded) < reciprocal * .01) return "1/$rounded s"
    }
    return DecimalFormat("0.######").format(seconds) + " s"
}

private fun formatName(item: LocalMedia): String = when (item.mimeType.lowercase(Locale.ROOT)) {
    "image/jpeg" -> "JPEG"
    "image/heic" -> "HEIC"
    else -> item.name.substringAfterLast('.', "").uppercase(Locale.ROOT).ifBlank {
        item.mimeType.substringAfter('/').takeUnless { it == "octet-stream" }?.uppercase(Locale.ROOT) ?: "未知格式"
    }
}

@Composable
internal fun FilePropertiesDialog(media: List<LocalMedia>, prefs: AlbumPreferences, onDismiss: () -> Unit) {
    val item = media.singleOrNull()
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(if (item == null) "已选 " + media.size + " 个文件" else "文件属性") },
        text = {
            if (item != null) MediaProperties(item, prefs, Modifier.heightIn(max = 500.dp))
            else LazyColumn(Modifier.heightIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                items(media, key = { it.url }) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(it.name, style = MaterialTheme.typography.titleSmall)
                        FileSummary(it, null)
                        modifiedTimestamp(it)?.let { time -> PropertyValue("修改时间", dateLabel(time, precise = true)) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } })
}

@Composable
internal fun MediaProperties(
    item: LocalMedia, prefs: AlbumPreferences, modifier: Modifier = Modifier, inPlayer: Boolean = false,
    listState: LazyListState = rememberLazyListState(),
) {
    val context = LocalContext.current
    val location = if (item.image) rememberPhotoLocation(item, prefs) else null
    val details by produceState<MediaDetails?>(null, item) {
        value = null
        value = withContext(Dispatchers.IO) { readMediaDetails(context, item) }
    }
    val inCameraSection = inPlayer && details?.let {
        it.camera != null || it.lens != null || it.exposure.isNotEmpty()
    } == true
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        val sidePadding = 20.dp + (maxWidth - 680.dp).coerceAtLeast(0.dp) / 2
        // Even a short metadata list must start nested scroll from the empty panel area.
        val listModifier = if (inPlayer) Modifier.fillMaxSize() else Modifier.widthIn(max = 680.dp).fillMaxWidth()
        LazyColumn(listModifier, state = listState,
            contentPadding = if (inPlayer) PaddingValues(start = sidePadding, end = sidePadding, top = 18.dp, bottom = 22.dp) else PaddingValues(bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    val taken = details?.taken ?: item.takenAt?.let(::dateLabel)
                    Text(if (inPlayer && taken != null) taken else item.name,
                        Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                    if (inPlayer && taken != null) Text(item.name, style = MaterialTheme.typography.bodyLarge)
                    if (!inCameraSection) FileSummary(item, details)
                    if (inPlayer && location != null) PropertyValue("拍摄位置", location)
                }
            }
            if (details == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            details?.let { attributes ->
                if (item.image) item {
                    HorizontalDivider()
                    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("拍摄信息", Modifier.semantics { heading() },
                            style = MaterialTheme.typography.titleMedium)
                        attributes.camera?.let { PropertyValue("拍摄机型", it) }
                        attributes.lens?.let { PropertyValue("镜头", it) }
                        if (inCameraSection) FileSummary(item, attributes)
                        if (attributes.exposure.isNotEmpty()) {
                            Surface(shape = RoundedCornerShape(16.dp), color = if (inPlayer)
                                MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerHighest) {
                                FlowRow(Modifier.fillMaxWidth().padding(12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    attributes.exposure.forEach { (label, measurement) -> PropertyValue(label, measurement) }
                                }
                            }
                        } else if (attributes.camera == null && attributes.lens == null)
                            Text("此照片没有可读取的拍摄参数。", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                item {
                    HorizontalDivider()
                    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (!inPlayer) attributes.taken?.let { PropertyValue("拍摄时间", it) }
                        modifiedTimestamp(item)?.let { PropertyValue("修改时间", dateLabel(it, precise = true)) }
                        attributes.place?.let { PropertyValue("存储位置", it) }
                        attributes.album?.let { PropertyValue("所属图集", it) }
                        if (!inPlayer && location != null) PropertyValue("拍摄位置", location)
                    }
                }
            }
        }
    }
}

@Composable
private fun FileSummary(item: LocalMedia, details: MediaDetails?) {
    val context = LocalContext.current
    val size = item.version.split('|').getOrNull(2)?.toLongOrNull()
    val summary = buildList {
        if (details != null && details.width > 0 && details.height > 0) {
            if (item.image) add(DecimalFormat("0.#").format(details.width.toLong() * details.height / 1_000_000.0) + " MP")
            add("${details.width} × ${details.height}")
        }
        size?.let { add(Formatter.formatFileSize(context, it)) }
        add(formatName(item))
    }
    Text(summary.joinToString("  ·  "), style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun PropertyValue(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun rememberPhotoLocation(item: LocalMedia, prefs: AlbumPreferences): String? {
    val context = LocalContext.current
    val granted = {
        Build.VERSION.SDK_INT < 29 || context.checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED
    }
    var allowed by remember(item.url) { mutableStateOf(granted()) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = it
    }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, item.url) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) allowed = granted()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(item.url) {
        if (!allowed && !prefs.photoLocationPermissionRequested) {
            prefs.photoLocationPermissionRequested = true
            permission.launch(Manifest.permission.ACCESS_MEDIA_LOCATION)
        }
    }
    val result by produceState<String?>(null, item.url, item.version, allowed) {
        value = if (allowed) "正在读取…" else null
        if (allowed) value = withContext(Dispatchers.IO) { photoLocation(context, Uri.parse(item.url)) }
    }
    return result
}

@Suppress("DEPRECATION")
private suspend fun photoLocation(context: Context, uri: Uri): String? {
    if (!isMediaItem(uri, "images")) return null
    val gps = runCatching {
        readPhotoExif(context, photoOriginal(context, uri))?.latLong
    }.getOrNull() ?: return null
    val latitude = gps[0]
    val longitude = gps[1]
    if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null
    val address = if (!Geocoder.isPresent()) null else try {
        val geocoder = Geocoder(context)
        val places = if (Build.VERSION.SDK_INT >= 33) withTimeoutOrNull(5_000) {
            suspendCancellableCoroutine<List<Address>> { continuation ->
                geocoder.getFromLocation(latitude, longitude, 1, object : Geocoder.GeocodeListener {
                    override fun onGeocode(addresses: MutableList<Address>) {
                        if (continuation.isActive) continuation.resume(addresses)
                    }

                    override fun onError(errorMessage: String?) {
                        if (continuation.isActive) continuation.resume(emptyList())
                    }
                })
            }
        } else geocoder.getFromLocation(latitude, longitude, 1)
        places?.firstOrNull()?.getAddressLine(0)
    } catch (cancelled: CancellationException) { throw cancelled }
    catch (_: Exception) { null }
    return address ?: String.format(Locale.ROOT, "%.5f, %.5f", latitude, longitude)
}
