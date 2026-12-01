package com.ai.playtv.support.image

import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Looper
import android.widget.ImageView
import com.ai.playtv.base.diagnostics.DiagnosticEvent
import com.ai.playtv.base.diagnostics.DiagnosticLevel
import com.ai.playtv.base.diagnostics.DiagnosticLog
import com.ai.playtv.support.R
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.HttpException
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.load.resource.bitmap.CenterCrop
import com.bumptech.glide.load.resource.bitmap.FitCenter
import com.bumptech.glide.load.resource.bitmap.RoundedCorners
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.RequestOptions
import com.bumptech.glide.request.target.Target
import com.bumptech.glide.signature.ObjectKey
import java.io.File

/** Main-thread image binding. The target's Glide request is replaced on every bind and cleared on recycle. */
object ImageLoader {
    fun load(view: ImageView, url: String?, options: ImageLoadOptions = ImageLoadOptions(),
        listener: ((ImageLoadResult) -> Unit)? = null) {
        if (url.isNullOrBlank()) { clear(view); view.setImageResource(options.fallbackRes); listener?.let { notifySafely(it, ImageLoadResult.Empty) }; return }
        val uri = Uri.parse(url)
        if (uri.host.isNullOrBlank() || !(uri.scheme.equals("https", true) ||
                options.allowCleartext && uri.scheme.equals("http", true))) {
            clear(view); view.setImageResource(options.errorRes); listener?.let { notifySafely(it, ImageLoadResult.Failure("unsupported_source")) }; return
        }
        bind(view, url, options, null, listener)
    }

    fun loadFile(view: ImageView, file: File, options: ImageLoadOptions, fallback: ByteArray? = null,
        listener: ((ImageLoadResult) -> Unit)? = null) = bind(view, file, options, fallback, listener)

    fun loadBitmap(view: ImageView, bitmap: Bitmap, options: ImageLoadOptions,
        listener: ((ImageLoadResult) -> Unit)? = null) = bind(view, bitmap, options, null, listener)

    fun loadBytes(view: ImageView, bytes: ByteArray, options: ImageLoadOptions,
        listener: ((ImageLoadResult) -> Unit)? = null) = bind(view, bytes, options, null, listener)

    private fun bind(view: ImageView, source: Any, options: ImageLoadOptions, fallback: ByteArray?,
        listener: ((ImageLoadResult) -> Unit)?) {
        checkMainThread()
        val token = Any()
        view.setTag(R.id.support_image_request_token, token)
        // In-memory objects lack a persistent Glide source identity across processes.
        val cacheOnDisk = options.cacheEnabled && source !is Bitmap && source !is ByteArray
        var request = RequestOptions().placeholder(resource(view, options.placeholderRes))
            .error(resource(view, options.errorRes))
            .fallback(resource(view, options.fallbackRes))
            .skipMemoryCache(!options.cacheEnabled)
            .diskCacheStrategy(if (cacheOnDisk) DiskCacheStrategy.AUTOMATIC else DiskCacheStrategy.NONE)
        val scale = when (options.scale) {
            ImageLoadOptions.Scale.CENTER_CROP -> CenterCrop()
            ImageLoadOptions.Scale.FIT_CENTER -> FitCenter()
        }
        request = when {
            options.circleCrop -> request.circleCrop()
            options.cornerRadiusPx > 0 -> request.transform(scale, RoundedCorners(options.cornerRadiusPx))
            else -> request.transform(scale)
        }
        if (options.widthPx != null && options.heightPx != null) request = request.override(options.widthPx, options.heightPx)
        val manager = Glide.with(view)
        val builder = manager.load(source).apply(request)
        options.cacheScope?.let { builder.signature(ObjectKey(it)) }
        val targetListener = object : RequestListener<Drawable> {
            override fun onLoadFailed(e: GlideException?, model: Any?, target: Target<Drawable>, isFirstResource: Boolean): Boolean {
                val status = e?.rootCauses?.filterIsInstance<HttpException>()?.firstOrNull()?.statusCode
                DiagnosticLog.write(DiagnosticLevel.WARN, DiagnosticEvent("image", "load", "failed",
                    statusCode = status, errorType = "decode_or_transport"))
                if (view.getTag(R.id.support_image_request_token) === token)
                    listener?.let { notifySafely(it, ImageLoadResult.Failure("decode_or_transport", status)) }
                return false
            }
            override fun onResourceReady(resource: Drawable, model: Any, target: Target<Drawable>?,
                dataSource: DataSource, isFirstResource: Boolean): Boolean {
                if (view.getTag(R.id.support_image_request_token) === token)
                    listener?.let { notifySafely(it, ImageLoadResult.Success) }
                return false
            }
        }
        if (fallback != null) {
            val fallbackRequest = manager.load(fallback).apply(request.clone().diskCacheStrategy(DiskCacheStrategy.NONE))
                .listener(targetListener)
            builder.thumbnail(fallbackRequest).error(fallbackRequest.clone())
        }
        builder.listener(targetListener).into(view)
    }

    fun clear(view: ImageView) {
        checkMainThread()
        view.setTag(R.id.support_image_request_token, null)
        Glide.with(view.context.applicationContext).clear(view)
        view.setImageDrawable(null)
    }

    private fun resource(view: ImageView, id: Int): Drawable? =
        if (id == 0) null else view.context.getDrawable(id)

    private fun notifySafely(listener: (ImageLoadResult) -> Unit, result: ImageLoadResult) {
        try { listener(result) } catch (error: Exception) {
            DiagnosticLog.write(DiagnosticLevel.WARN, DiagnosticEvent("image", "listener", "failed", errorType = error.javaClass.simpleName))
        }
    }

    private fun checkMainThread() = check(Looper.myLooper() == Looper.getMainLooper()) { "ImageLoader must run on main thread" }
}

data class ImageLoadOptions(
    val placeholderRes: Int = 0,
    val errorRes: Int = 0,
    val fallbackRes: Int = 0,
    val scale: Scale = Scale.CENTER_CROP,
    val circleCrop: Boolean = false,
    val cornerRadiusPx: Int = 0,
    val widthPx: Int? = null,
    val heightPx: Int? = null,
    val cacheEnabled: Boolean = true,
    val cacheScope: String? = null,
    val allowCleartext: Boolean = false,
) {
    enum class Scale { CENTER_CROP, FIT_CENTER }
    init {
        require(cornerRadiusPx >= 0 && !(circleCrop && cornerRadiusPx > 0))
        require((widthPx == null && heightPx == null) ||
            (widthPx != null && heightPx != null && widthPx > 0 && heightPx > 0))
    }
}

sealed interface ImageLoadResult {
    data object Empty : ImageLoadResult
    data object Success : ImageLoadResult
    data class Failure(val category: String, val statusCode: Int? = null) : ImageLoadResult
}
