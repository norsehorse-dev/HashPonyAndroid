package com.hashpony.android.hash

import android.content.Context
import android.net.Uri
import android.system.Os
import android.system.OsConstants
import com.android.apksig.ApkVerifier
import com.android.apksig.apk.ApkFormatException
import com.android.apksig.util.DataSources
import com.hashpony.core.Hex
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.security.MessageDigest

/** What is known about an APK's signature. Null on a file means it isn't an APK. */
sealed interface ApkSignerState {
    data object Reading : ApkSignerState

    /**
     * The signature verifies. [signers] holds the SHA-256 of each signing
     * certificate; [lineage] holds every certificate in the key rotation
     * history, and is empty when the APK carries none.
     */
    data class Verified(val signers: Set<String>, val lineage: Set<String>) : ApkSignerState

    /** Unsigned, tampered with, or not an APK at all. */
    data object Invalid : ApkSignerState

    /** The file could not be read. Says nothing about the signature. */
    data object Unreadable : ApkSignerState
}

enum class SignerMatch { SAME, ROTATED, DIFFERENT }

/**
 * Reads who signed an APK, using apksig, the verifier behind apksigner.
 * A certificate is only reported once the signature over the file checks out,
 * so a certificate copied onto a modified APK is never shown as a match.
 */
object ApkSigners {

    fun isApk(name: String): Boolean = name.endsWith(".apk", ignoreCase = true)

    fun read(context: Context, uri: Uri): ApkSignerState = try {
        val direct = context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            // apksig needs random access. Local files give a seekable
            // descriptor; some providers hand back a pipe.
            val seekable = runCatching { Os.lseek(pfd.fileDescriptor, 0, OsConstants.SEEK_SET) }.isSuccess
            if (!seekable) null
            else FileInputStream(pfd.fileDescriptor).use { stream ->
                verify(ApkVerifier.Builder(DataSources.asDataSource(stream.channel)))
            }
        }
        direct ?: readViaCopy(context, uri)
    } catch (e: IOException) {
        ApkSignerState.Unreadable
    } catch (e: SecurityException) {
        ApkSignerState.Unreadable
    } catch (e: Exception) {
        ApkSignerState.Invalid
    }

    fun match(a: ApkSignerState.Verified, b: ApkSignerState.Verified): SignerMatch = when {
        a.signers == b.signers -> SignerMatch.SAME
        a.lineage.containsAll(b.signers) || b.lineage.containsAll(a.signers) -> SignerMatch.ROTATED
        else -> SignerMatch.DIFFERENT
    }

    /** For descriptors that can't seek: verify a private copy, then remove it. */
    private fun readViaCopy(context: Context, uri: Uri): ApkSignerState {
        val copy = File.createTempFile("signer", ".apk", context.cacheDir)
        try {
            val input = context.contentResolver.openInputStream(uri) ?: return ApkSignerState.Unreadable
            input.use { source -> copy.outputStream().use { source.copyTo(it) } }
            return verify(ApkVerifier.Builder(copy))
        } finally {
            copy.delete()
        }
    }

    private fun verify(builder: ApkVerifier.Builder): ApkSignerState {
        val result = try {
            builder.build().verify()
        } catch (e: ApkFormatException) {
            return ApkSignerState.Invalid
        }
        if (!result.isVerified) return ApkSignerState.Invalid
        val signers = result.signerCertificates.map { fingerprint(it.encoded) }.toSet()
        if (signers.isEmpty()) return ApkSignerState.Invalid
        val lineage = result.signingCertificateLineage?.certificatesInLineage
            ?.map { fingerprint(it.encoded) }?.toSet().orEmpty()
        return ApkSignerState.Verified(signers, lineage)
    }

    private fun fingerprint(der: ByteArray): String =
        Hex.encode(MessageDigest.getInstance("SHA-256").digest(der), false)
}
