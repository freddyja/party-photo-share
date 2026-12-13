package com.freddyja.partyphotoshare.data

import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Locale

data class FolderInfo(
    val bucketId: String,
    val name: String,
    val count: Int,
    val coverUri: Uri?,
    val latestDateAddedSec: Long,
)

data class PhotoInfo(
    val id: Long,
    val name: String,
    val dateAddedSec: Long,
    val sizeBytes: Long,
    val mimeType: String,
    val uri: Uri,
)

/** An open photo stream plus its byte length (-1 when unknown). */
class PhotoStream(val input: InputStream, val length: Long)

/** Reads gallery folders and photos from MediaStore.Images. */
class MediaRepository(context: Context) {
    private val appContext = context.applicationContext
    private val resolver get() = appContext.contentResolver

    val collection: Uri =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }

    private val photoProjection = arrayOf(
        MediaStore.Images.Media._ID,
        MediaStore.Images.Media.DISPLAY_NAME,
        MediaStore.Images.Media.DATE_ADDED,
        MediaStore.Images.Media.SIZE,
        MediaStore.Images.Media.MIME_TYPE,
    )

    fun photoUri(id: Long): Uri = ContentUris.withAppendedId(collection, id)

    /** All image folders (buckets) with photo count and newest photo as cover. */
    fun queryFolders(): List<FolderInfo> {
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.BUCKET_ID,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Images.Media.DATE_ADDED,
        )
        val buckets = LinkedHashMap<String, MutableBucket>()
        resolver.query(
            collection,
            projection,
            null,
            null,
            "${MediaStore.Images.Media.DATE_ADDED} DESC",
        )?.use { c ->
            val idCol = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val bucketCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_ID)
            val nameCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
            val dateCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
            while (c.moveToNext()) {
                val bucketId = c.getString(bucketCol) ?: continue
                val existing = buckets[bucketId]
                if (existing == null) {
                    buckets[bucketId] = MutableBucket(
                        bucketId = bucketId,
                        name = c.getString(nameCol)?.takeIf { it.isNotBlank() } ?: "Unnamed folder",
                        coverUri = photoUri(c.getLong(idCol)),
                        latest = c.getLong(dateCol),
                    )
                } else {
                    existing.count++
                }
            }
        }
        return buckets.values
            .map { FolderInfo(it.bucketId, it.name, it.count, it.coverUri, it.latest) }
            .sortedWith(compareBy<FolderInfo> { folderRank(it.name) }.thenByDescending { it.latestDateAddedSec })
    }

    /** Live list of photos in one folder, newest first. */
    fun queryPhotos(bucketId: String): List<PhotoInfo> {
        val result = ArrayList<PhotoInfo>()
        resolver.query(
            collection,
            photoProjection,
            "${MediaStore.Images.Media.BUCKET_ID} = ?",
            arrayOf(bucketId),
            "${MediaStore.Images.Media.DATE_ADDED} DESC, ${MediaStore.Images.Media._ID} DESC",
        )?.use { c -> while (c.moveToNext()) result += readPhoto(c) }
        return result
    }

    fun countPhotos(bucketId: String): Int =
        resolver.query(
            collection,
            arrayOf(MediaStore.Images.Media._ID),
            "${MediaStore.Images.Media.BUCKET_ID} = ?",
            arrayOf(bucketId),
            null,
        )?.use { it.count } ?: 0

    /** Returns the photo only if it belongs to the shared folder. */
    fun findPhotoInBucket(id: Long, bucketId: String): PhotoInfo? =
        resolver.query(
            collection,
            photoProjection,
            "${MediaStore.Images.Media._ID} = ? AND ${MediaStore.Images.Media.BUCKET_ID} = ?",
            arrayOf(id.toString(), bucketId),
            null,
        )?.use { c -> if (c.moveToFirst()) readPhoto(c) else null }

    fun openPhoto(photo: PhotoInfo): PhotoStream? {
        val afd = resolver.openAssetFileDescriptor(photo.uri, "r") ?: return null
        return PhotoStream(afd.createInputStream(), afd.length)
    }

    /** Small JPEG thumbnail bytes for the guest grid. */
    fun loadThumbnailJpeg(photo: PhotoInfo, sizePx: Int = 384): ByteArray? {
        val bitmap: Bitmap = (
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    resolver.loadThumbnail(photo.uri, Size(sizePx, sizePx), null)
                } else {
                    decodeSampled(photo.uri, sizePx)
                }
            } catch (e: Exception) {
                try { decodeSampled(photo.uri, sizePx) } catch (e2: Exception) { null }
            }
            ) ?: return null
        return ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
            out.toByteArray()
        }
    }

    private fun decodeSampled(uri: Uri, target: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val boundsStream = resolver.openInputStream(uri) ?: return null
        boundsStream.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= target && bounds.outHeight / (sample * 2) >= target) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val stream = resolver.openInputStream(uri) ?: return null
        return stream.use { BitmapFactory.decodeStream(it, null, opts) }
    }

    private fun readPhoto(c: Cursor): PhotoInfo {
        val id = c.getLong(c.getColumnIndexOrThrow(MediaStore.Images.Media._ID))
        val name = c.getString(c.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME))
            ?.takeIf { it.isNotBlank() } ?: "photo_${id}.jpg"
        return PhotoInfo(
            id = id,
            name = name,
            dateAddedSec = c.getLong(c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)),
            sizeBytes = c.getLong(c.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)),
            mimeType = c.getString(c.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE)) ?: "image/jpeg",
            uri = photoUri(id),
        )
    }

    private fun folderRank(name: String): Int = when (name.lowercase(Locale.US)) {
        "camera" -> 0
        "screenshots" -> 1
        "download", "downloads" -> 2
        else -> 3
    }

    private class MutableBucket(val bucketId: String, val name: String, val coverUri: Uri, val latest: Long) {
        var count = 1
    }
}
