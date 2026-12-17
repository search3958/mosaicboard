package dev.mosaicboard.runtime

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Reads an app bundle from the APK assets (and other AssetManager sources). */
class AssetAppSource(
    private val assets: android.content.res.AssetManager,
) : AppSource {
    override fun exists(path: String): Boolean = try {
        assets.open(PathUtil.normalize(path)).close()
        true
    } catch (_: IOException) {
        false
    }

    override fun readText(path: String, missingCode: String, fileLabel: String): String {
        val normalized = PathUtil.normalize(path)
        return try {
            assets.open(normalized).use { String(it.readBytes(), Charsets.UTF_8) }
        } catch (err: IOException) {
            throw MosaicException(missingCode, "File not found: $fileLabel", file = fileLabel, cause = err)
        }
    }

    override fun readBytes(path: String): ByteArray? = try {
        assets.open(PathUtil.normalize(path)).use { it.readBytes() }
    } catch (_: IOException) {
        null
    }

    override fun list(dir: String): List<String> {
        val normalized = PathUtil.normalize(dir)
        val entries = assets.list(normalized) ?: return emptyList()
        return entries.sorted()
    }
}

/**
 * The Android implementation of the platform services.
 *
 * Package launching goes through the PackageManager, so an app that is missing
 * or invisible (Android 11+ package visibility) produces a clear error instead
 * of a crash. Declare the packages you intend to open in the host app manifest
 * with <queries> (see android/app/src/main/AndroidManifest.xml).
 */
class AndroidPlatform(
    private val context: Context,
    private val appSource: AppSource,
    private val appRoot: String,
) : MosaicPlatform {

    override val launcher: AppLauncherService = object : AppLauncherService {
        private val packageManager: PackageManager get() = context.packageManager

        override fun canOpenPackage(packageName: String): Boolean {
            val pkg = AppLaunchPolicy.validatePackage(packageName)
            return try {
                packageManager.getLaunchIntentForPackage(pkg) != null ||
                    packageManager.getPackageInfo(pkg, 0) != null
            } catch (_: PackageManager.NameNotFoundException) {
                false
            }
        }

        override fun openPackage(packageName: String) {
            val pkg = AppLaunchPolicy.validatePackage(packageName)
            val intent = packageManager.getLaunchIntentForPackage(pkg)
                ?: throw MosaicException(
                    ErrorCodes.UI_API_ERROR,
                    "AppLauncher.openPackage: \"$pkg\" is not installed, has no launcher activity, or is hidden by Android 11+ package visibility (add it to <queries>)",
                )
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            start(intent, "AppLauncher.openPackage($pkg)")
        }

        override fun openIntent(spec: IntentSpec) {
            val intent = when (spec.kind) {
                IntentSpec.Kind.MAIN -> packageManager.getLaunchIntentForPackage(spec.packageName!!)
                    ?: throw MosaicException(
                        ErrorCodes.UI_API_ERROR,
                        "AppLauncher.openIntent: \"${spec.packageName}\" is not installed or not visible to this app",
                    )
                IntentSpec.Kind.VIEW -> Intent(Intent.ACTION_VIEW, Uri.parse(spec.uri))
                IntentSpec.Kind.ACTION -> Intent(spec.action)
                IntentSpec.Kind.URI_STRING -> try {
                    Intent.parseUri(spec.uri, Intent.URI_INTENT_SCHEME)
                } catch (err: Exception) {
                    throw MosaicException(ErrorCodes.UI_API_ERROR, "AppLauncher.openIntent: ${err.message}", cause = err)
                }
            }
            spec.packageName?.let { intent.setPackage(it) }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            start(intent, "AppLauncher.openIntent(${spec.uri ?: spec.action ?: spec.packageName})")
        }

        override fun packageName(): String = context.packageName

        private fun start(intent: Intent, api: String) {
            try {
                context.startActivity(intent)
            } catch (err: android.content.ActivityNotFoundException) {
                throw MosaicException(
                    ErrorCodes.UI_API_ERROR,
                    "$api: no app on this device can handle that request",
                    cause = err,
                )
            } catch (err: SecurityException) {
                throw MosaicException(
                    ErrorCodes.UI_API_ERROR,
                    "$api: this app is not allowed to open that target (${err.message})",
                    cause = err,
                )
            }
        }
    }

    override val http: HttpTransport = object : HttpTransport {
        override fun get(url: String): String {
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 20_000
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/json, text/plain, */*")
                setRequestProperty("User-Agent", "mosaicboard-android/1.0")
            }
            try {
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
                if (status !in 200..299) throw IOException("HTTP $status")
                return body
            } finally {
                connection.disconnect()
            }
        }
    }

    override val clipboard: ClipboardService = object : ClipboardService {
        private val manager: ClipboardManager
            get() = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

        override fun write(text: String) {
            manager.setPrimaryClip(ClipData.newPlainText("mosaicboard", text))
        }

        override fun read(): String {
            val clip = manager.primaryClip ?: return ""
            if (clip.itemCount == 0) return ""
            return clip.getItemAt(0).coerceToText(context).toString()
        }
    }

    override val device: DeviceService = object : DeviceService {
        override fun batteryJson(): String {
            val manager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            val level = manager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
            val sticky = context.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val charging = sticky?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) == BatteryManager.BATTERY_STATUS_CHARGING ||
                sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            return Json.stringify(
                mapOf(
                    "supported" to (level >= 0),
                    "level" to if (level >= 0) level / 100.0 else null,
                    "charging" to charging,
                    "chargingTime" to null,
                    "dischargingTime" to null,
                ),
            )
        }

        override fun networkJson(): String {
            val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val network = manager?.activeNetwork
            val caps = network?.let { manager.getNetworkCapabilities(it) }
            val online = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            val type = when {
                caps == null -> "none"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
                else -> "unknown"
            }
            return Json.stringify(
                mapOf(
                    "online" to online,
                    "effectiveType" to type,
                    "downlink" to null,
                    "rtt" to null,
                    "saveData" to false,
                    "type" to type,
                ),
            )
        }

        override fun infoJson(): String {
            val metrics = context.resources.displayMetrics
            return Json.stringify(
                mapOf(
                    "userAgent" to "mosaicboard-android/1.0",
                    "platform" to "android",
                    "language" to Locale.getDefault().toLanguageTag(),
                    "screenWidth" to metrics.widthPixels,
                    "screenHeight" to metrics.heightPixels,
                    "viewportWidth" to metrics.widthPixels,
                    "viewportHeight" to metrics.heightPixels,
                    "devicePixelRatio" to metrics.density.toDouble(),
                    "timezone" to java.util.TimeZone.getDefault().id,
                ),
            )
        }
    }

    override val notifications: NotificationService = object : NotificationService {
        private val manager: NotificationManager
            get() = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        override fun permission(): String {
            if (Build.VERSION.SDK_INT < 33) return "granted"
            val granted = ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            return if (granted) "granted" else "default"
        }

        override fun requestPermission(onResult: (String) -> Unit) {
            // The host activity owns the runtime permission flow; report the
            // current state so the app can react without blocking Wren.
            onResult(permission())
        }

        override fun show(title: String, body: String) {
            if (Build.VERSION.SDK_INT >= 26) {
                manager.createNotificationChannel(
                    NotificationChannel("mosaicboard", "mosaicboard", NotificationManager.IMPORTANCE_DEFAULT),
                )
            }
            val notification = NotificationCompat.Builder(context, "mosaicboard")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(body)
                .setAutoCancel(true)
                .build()
            manager.notify((System.currentTimeMillis() % 100000).toInt(), notification)
        }
    }

    override val downloads: DownloadService = object : DownloadService {
        override fun saveText(filename: String, content: String, mimeType: String?): String? =
            write(filename, content.toByteArray(Charsets.UTF_8), mimeType ?: "text/plain")

        override fun saveUrl(url: String, filename: String?): String? {
            val resolved = if (Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(url)) {
                url
            } else {
                "$appRoot/${PathUtil.normalize(appRoot + "/" + url)}"
            }
            val bytes = if (resolved.startsWith("http")) {
                http.get(resolved).toByteArray(Charsets.UTF_8)
            } else {
                appSource.readBytes(resolved) ?: return null
            }
            val name = filename?.takeIf { it.isNotBlank() } ?: url.substringAfterLast('/').ifEmpty { "download" }
            return write(name, bytes, null)
        }

        private fun write(filename: String, bytes: ByteArray, mimeType: String?): String? {
            val safe = filename.replace(Regex("[^A-Za-z0-9._-]+"), "-").ifEmpty { "download" }
            return try {
                if (Build.VERSION.SDK_INT >= 29) {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, safe)
                        put(MediaStore.Downloads.MIME_TYPE, mimeType ?: "application/octet-stream")
                    }
                    val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    if (uri != null) {
                        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                        uri.toString()
                    } else {
                        null
                    }
                } else {
                    val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "")
                    val file = java.io.File(dir, safe)
                    file.writeBytes(bytes)
                    file.absolutePath
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    override val images: ImageService = object : ImageService {
        override fun load(path: String): Any? {
            val bytes = appSource.readBytes(path) ?: return null
            val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        }
    }

    override fun appUrl(): String = "app://${context.packageName}/"
}

// Small helper so the platform can log without pulling Android's Log into the runtime core.
private fun nowStamp(): String = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
