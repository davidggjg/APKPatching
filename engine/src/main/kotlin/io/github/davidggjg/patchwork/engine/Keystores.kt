package io.github.davidggjg.patchwork.engine

import app.morphe.patcher.apk.ApkSigner
import app.morphe.patcher.apk.ApkUtils
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.Date
import java.util.concurrent.TimeUnit

/**
 * The key every patched app is signed with. Android only updates an app in place when the signature
 * stays the same, so there is one key for all of them, kept for good and carried along in backups.
 */
object Keystores {
    private const val SIGNER = "Patchwork"
    private val VALIDITY_MS = TimeUnit.DAYS.toMillis(365L * 50)

    /** Creates the key if there is none yet. */
    fun ensure(ref: KeystoreRef) {
        val file = File(ref.file)
        if (file.exists()) return
        val pair = ApkSigner.newPrivateKeyCertificatePair(SIGNER, Date(System.currentTimeMillis() + VALIDITY_MS))
        // Moved into place whole, as half a keystore would lock the user out of their own apps
        val staged = File(file.path + ".tmp")
        staged.outputStream().use { ApkSigner.writeKeyStore(it, ref.password, mapOf(ref.alias to pair)) }
        check(staged.renameTo(file)) { "Cannot save the signing key" }
    }

    /** The SHA-256 of the certificate as lowercase hex. */
    fun fingerprint(ref: KeystoreRef): String = sha256(pair(ref).certificate)

    /**
     * Finds the signing key in a keystore of the user, of whichever tool it came from.
     *
     * @throws IllegalArgumentException If the password or the file is wrong.
     */
    fun import(input: InputStream, password: String, target: KeystoreRef) {
        val bytes = input.readBytes()
        val candidates = listOf(password, null).distinct()
        val store = candidates.firstNotNullOfOrNull { candidate ->
            runCatching { ApkSigner.readKeyStore(bytes.inputStream(), candidate) }.getOrNull()
        }
        requireNotNull(store) { "Wrong password or not a keystore" }
        val alias = store.aliases().toList().firstOrNull { store.isKeyEntry(it) }
        requireNotNull(alias) { "The keystore holds no key" }
        val pair = ApkSigner.readPrivateKeyCertificatePair(store, alias, password)
        val staged = File(target.file + ".tmp")
        staged.outputStream().use { ApkSigner.writeKeyStore(it, target.password, mapOf(target.alias to pair)) }
        check(staged.renameTo(File(target.file))) { "Cannot save the signing key" }
    }

    /** The key as a PKCS12 file that opens with [password]. */
    fun export(ref: KeystoreRef, password: String): ByteArray = java.io.ByteArrayOutputStream().also {
        ApkSigner.writeKeyStore(it, password, mapOf(ref.alias to pair(ref)))
    }.toByteArray()

    internal fun sign(input: File, output: File, ref: KeystoreRef) {
        ensure(ref)
        output.delete()
        ApkSigner.newApkSigner(SIGNER, pair(ref)).signApk(input, output)
    }

    /** The certificates of a file whose signature holds, by SHA-256, or null if it cannot be told. */
    fun certificatesOf(apk: File, sdk: Int): Set<String>? =
        ApkUtils.verifiedSigningCertificates(apk, sdk)?.mapTo(LinkedHashSet(), ::sha256)

    private fun pair(ref: KeystoreRef) = File(ref.file).inputStream().use { input ->
        ApkSigner.readPrivateKeyCertificatePair(ApkSigner.readKeyStore(input, ref.password), ref.alias, ref.password)
    }

    private fun sha256(certificate: X509Certificate) =
        MessageDigest.getInstance("SHA-256").digest(certificate.encoded).joinToString("") { "%02x".format(it) }
}
