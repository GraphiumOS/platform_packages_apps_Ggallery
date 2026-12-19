package com.graphium.gallery.data.security

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.graphium.gallery.data.local.GalleryDao
import com.graphium.gallery.data.local.VaultMediaEntity
import com.graphium.gallery.data.model.MediaItem
import com.graphium.gallery.data.model.MediaType
import com.graphium.gallery.data.model.VaultMediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed AES-256-GCM encrypted offline Private Vault stored in app-private storage.
 * Zero network, zero cloud keys — all keys live exclusively inside AndroidKeyStore.
 */
class PrivateVaultManager(
    private val context: Context,
    private val dao: GalleryDao
) {
    private val vaultDir: File by lazy {
        File(context.filesDir, "private_vault_enc").apply { mkdirs() }
    }

    private val tempDecryptDir: File by lazy {
        File(context.cacheDir, "vault_preview_tmp").apply { mkdirs() }
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGen.init(spec)
        return keyGen.generateKey()
    }

    private fun encryptBytesToFile(plainBytes: ByteArray, destFile: File) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val cipherText = cipher.doFinal(plainBytes)

        FileOutputStream(destFile).use { out ->
            out.write(iv.size)
            out.write(iv)
            out.write(cipherText)
        }
    }

    private fun decryptFileToBytes(encFile: File): ByteArray? {
        if (!encFile.exists()) return null
        return runCatching {
            FileInputStream(encFile).use { input ->
                val ivLength = input.read()
                if (ivLength <= 0 || ivLength > 32) return null
                val iv = ByteArray(ivLength)
                if (input.read(iv) != ivLength) return null
                val cipherBytes = input.readBytes()
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(128, iv))
                cipher.doFinal(cipherBytes)
            }
        }.getOrNull()
    }

    suspend fun lockItemToVault(
        item: MediaItem,
        customAlbumIds: List<Long> = emptyList()
    ): VaultMediaItem? = withContext(Dispatchers.IO) {
        runCatching {
            val rawBytes = context.contentResolver.openInputStream(item.contentUri)?.use { it.readBytes() }
                ?: return@withContext null

            val fileId = UUID.randomUUID().toString()
            val encFileName = "$fileId.gvault"
            encryptBytesToFile(rawBytes, File(vaultDir, encFileName))

            // Generate & encrypt small thumbnail for fast vault grid rendering
            val thumbBytes = generateThumbnailBytes(item)
            val thumbName = if (thumbBytes != null) {
                val name = "${fileId}_thumb.gvault"
                encryptBytesToFile(thumbBytes, File(vaultDir, name))
                name
            } else {
                null
            }

            val entity = VaultMediaEntity(
                encryptedFileName = encFileName,
                thumbnailFileName = thumbName,
                originalDisplayName = item.displayName,
                mimeType = item.mimeType,
                mediaType = item.mediaType.name,
                width = item.width,
                height = item.height,
                durationMs = item.durationMs,
                dateTakenMs = item.effectiveTimestampMs,
                sizeBytes = item.sizeBytes,
                originalRelativePath = item.relativePath,
                originalBucketName = item.bucketName,
                originalDateModifiedSec = item.dateModifiedSec,
                originalCustomAlbumIdsCsv = customAlbumIds.joinToString(","),
                wasFavorite = item.isFavorite
            )
            val insertedId = dao.insertVaultMedia(entity)
            entity.copy(id = insertedId).toModel()
        }.getOrNull()
    }

    private fun generateThumbnailBytes(item: MediaItem): ByteArray? {
        return runCatching {
            val bitmap: Bitmap? = if (item.isVideo) {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(context, item.contentUri)
                    retriever.getFrameAtTime(0L)
                } finally {
                    retriever.release()
                }
            } else {
                val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                context.contentResolver.openInputStream(item.contentUri)?.use {
                    BitmapFactory.decodeStream(it, null, opts)
                }
            }
            if (bitmap == null) return null
            val maxDim = 320
            val scale = minOf(maxDim.toFloat() / bitmap.width, maxDim.toFloat() / bitmap.height, 1f)
            val scaled = Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1),
                true
            )
            val baos = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 82, baos)
            if (scaled != bitmap) scaled.recycle()
            bitmap.recycle()
            baos.toByteArray()
        }.getOrNull()
    }

    suspend fun decryptThumbnailBitmap(item: VaultMediaItem): Bitmap? = withContext(Dispatchers.IO) {
        val fileName = item.thumbnailFileName ?: item.encryptedFileName
        val bytes = decryptFileToBytes(File(vaultDir, fileName)) ?: return@withContext null
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }

    suspend fun decryptToTempFile(item: VaultMediaItem): File? = withContext(Dispatchers.IO) {
        val bytes = decryptFileToBytes(File(vaultDir, item.encryptedFileName)) ?: return@withContext null
        val outFile = File(tempDecryptDir, "${item.id}_${item.originalDisplayName}")
        FileOutputStream(outFile).use { it.write(bytes) }
        outFile
    }

    suspend fun unlockItemBackToGallery(item: VaultMediaItem): Uri? = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = decryptFileToBytes(File(vaultDir, item.encryptedFileName))
                ?: return@withContext null
            val isVid = item.mediaType == MediaType.VIDEO
            val collection = if (isVid) {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            val dir = if (isVid) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
            val targetRelPath = when {
                item.originalRelativePath.isNotBlank() -> item.originalRelativePath
                item.originalBucketName.isNotBlank() -> "$dir/${item.originalBucketName}"
                else -> "$dir/GraphiumOS Unlocked"
            }
            val preservedModSec = if (item.originalDateModifiedSec > 0L) {
                item.originalDateModifiedSec
            } else {
                item.dateTakenMs / 1000L
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, item.originalDisplayName)
                put(MediaStore.MediaColumns.MIME_TYPE, item.mimeType)
                if (item.dateTakenMs > 0L) {
                    put(MediaStore.MediaColumns.DATE_TAKEN, item.dateTakenMs)
                }
                if (preservedModSec > 0L) {
                    put(MediaStore.MediaColumns.DATE_MODIFIED, preservedModSec)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.MediaColumns.RELATIVE_PATH, targetRelPath)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            }
            val destUri = context.contentResolver.insert(collection, values) ?: return@withContext null
            context.contentResolver.openOutputStream(destUri)?.use { it.write(bytes) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val finalize = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                    if (item.dateTakenMs > 0L) {
                        put(MediaStore.MediaColumns.DATE_TAKEN, item.dateTakenMs)
                    }
                    if (preservedModSec > 0L) {
                        put(MediaStore.MediaColumns.DATE_MODIFIED, preservedModSec)
                    }
                }
                context.contentResolver.update(destUri, finalize, null, null)
            }
            deleteVaultItem(item)
            destUri
        }.getOrNull()
    }

    suspend fun deleteVaultItem(item: VaultMediaItem) = withContext(Dispatchers.IO) {
        File(vaultDir, item.encryptedFileName).delete()
        item.thumbnailFileName?.let { File(vaultDir, it).delete() }
        dao.deleteVaultMedia(item.id)
    }

    fun clearTempDecryptedCache() {
        tempDecryptDir.listFiles()?.forEach { it.delete() }
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "graphium_photos_private_vault_aes256"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"

        fun authenticate(
            activity: FragmentActivity,
            title: String = "Unlock Private Vault",
            subtitle: String = "Authenticate with biometrics or device credential",
            onSuccess: () -> Unit,
            onError: (String) -> Unit
        ) {
            val authenticators = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            } else {
                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            }

            val biometricManager = BiometricManager.from(activity)
            val canAuth = biometricManager.canAuthenticate(authenticators)
            if (canAuth != BiometricManager.BIOMETRIC_SUCCESS) {
                // Device has no screen lock / biometric enrolled — allow direct access with notice
                onSuccess()
                return
            }

            val executor = ContextCompat.getMainExecutor(activity)
            val prompt = BiometricPrompt(
                activity,
                executor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        onSuccess()
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        if (errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                            errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON
                        ) {
                            onError(errString.toString())
                        }
                    }
                }
            )

            val promptInfo = BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setSubtitle(subtitle)
                .setAllowedAuthenticators(authenticators)
                .build()

            prompt.authenticate(promptInfo)
        }
    }
}

fun VaultMediaEntity.toModel(): VaultMediaItem = VaultMediaItem(
    id = id,
    encryptedFileName = encryptedFileName,
    thumbnailFileName = thumbnailFileName,
    originalDisplayName = originalDisplayName,
    mimeType = mimeType,
    mediaType = runCatching { MediaType.valueOf(mediaType) }.getOrDefault(MediaType.IMAGE),
    width = width,
    height = height,
    durationMs = durationMs,
    dateTakenMs = dateTakenMs,
    addedAtMs = addedAtMs,
    sizeBytes = sizeBytes,
    originalRelativePath = originalRelativePath,
    originalBucketName = originalBucketName,
    originalDateModifiedSec = originalDateModifiedSec,
    originalCustomAlbumIdsCsv = originalCustomAlbumIdsCsv,
    wasFavorite = wasFavorite
)
