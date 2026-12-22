package com.example.data.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageException
import com.google.firebase.storage.StorageMetadata
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

private const val TAG = "ProfilePhotoManager"

/**
 * Compresses selected profile images and uploads them to Firebase Storage so all
 * authorized room members load the real cloud HTTPS URL (never a local file path).
 */
class ProfilePhotoManager(
    private val context: Context,
    private val storage: FirebaseStorage = FirebaseStorage.getInstance()
) {
    suspend fun uploadProfilePhoto(uid: String, imageUri: Uri): Result<String> =
        withContext(Dispatchers.IO) {
            try {
                require(uid.isNotBlank()) { "Sign in before uploading a profile photo." }
                val bytes = compressImage(imageUri)
                    ?: return@withContext Result.failure(IllegalArgumentException("Could not read selected image."))

                val objectPath = "avatars/$uid/profile_${System.currentTimeMillis()}.jpg"
                val ref = storage.reference.child(objectPath)
                val metadata = StorageMetadata.Builder()
                    .setContentType("image/jpeg")
                    .setCacheControl("public, max-age=86400")
                    .build()

                ref.putBytes(bytes, metadata).await()
                val downloadUrl = ref.downloadUrl.await().toString()
                Result.success(downloadUrl)
            } catch (e: CancellationException) {
                throw e
            } catch (e: StorageException) {
                Log.e(TAG, "Firebase Storage upload failed (code=${e.errorCode}): ${e.message}", e)
                val friendly = when (e.errorCode) {
                    StorageException.ERROR_BUCKET_NOT_FOUND,
                    StorageException.ERROR_PROJECT_NOT_FOUND ->
                        "Firebase Storage bucket is not enabled yet. Enable Storage in the Firebase Console."
                    StorageException.ERROR_NOT_AUTHORIZED,
                    StorageException.ERROR_NOT_AUTHENTICATED ->
                        "Storage permission denied. Deploy storage.rules in the Firebase Console."
                    else -> e.localizedMessage ?: "Photo upload failed. Please retry."
                }
                Result.failure(IllegalStateException(friendly, e))
            } catch (e: Exception) {
                Log.e(TAG, "Photo upload error", e)
                Result.failure(e)
            }
        }

    private fun compressImage(uri: Uri): ByteArray? {
        val resolver = context.applicationContext.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val maxDim = 512
        var sampleSize = 1
        while (bounds.outWidth / sampleSize > maxDim * 2 || bounds.outHeight / sampleSize > maxDim * 2) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: return null

        val scale = maxDim.toFloat() / max(decoded.width, decoded.height).toFloat()
        val finalBitmap = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                decoded,
                (decoded.width * scale).roundToInt().coerceAtLeast(1),
                (decoded.height * scale).roundToInt().coerceAtLeast(1),
                true
            ).also {
                if (it != decoded) decoded.recycle()
            }
        } else decoded

        return ByteArrayOutputStream().use { out ->
            finalBitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
            finalBitmap.recycle()
            out.toByteArray()
        }
    }
}
