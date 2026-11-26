package com.diws.appcloner.core.signer

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.android.apksig.ApkSigner
import com.android.apksig.ApkVerifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Phase 5: Manages a local PKCS12 signing keystore, signs modified APKs
 * (base + splits) using Google's official [ApkSigner] (v1/v2/v3), and validates
 * the resulting APKs with [ApkVerifier].
 */
class ApkSignerManager(private val context: Context) {

    data class KeystoreInfo(
        val path: String,
        val alias: String,
        val sha256Fingerprint: String,
        val subject: String,
        val validUntil: String
    )

    data class SigningVerification(
        val isVerified: Boolean,
        val v1Verified: Boolean,
        val v2Verified: Boolean,
        val v3Verified: Boolean,
        val clonedCertSha256: String,
        val originalCertSha256: String?,
        val errors: List<String>
    )

    sealed interface SigningResult {
        data class Success(
            val signedBaseApk: File,
            val signedSplitApks: List<File>,
            val verification: SigningVerification
        ) : SigningResult

        data class Failed(
            val reason: String,
            val cause: Throwable? = null
        ) : SigningResult
    }

    private fun getKeystoreFile(): File {
        val dir = File(context.filesDir, "keystore")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, KEYSTORE_FILE_NAME)
    }

    /**
     * Loads the local signing keypair, or generates a fresh 2048-bit RSA
     * self-signed certificate and saves it as a PKCS12 keystore.
     */
    suspend fun ensureKeystore(): KeystoreInfo = withContext(Dispatchers.IO) {
        val (_, cert) = loadOrCreateKeyMaterial()
        KeystoreInfo(
            path = getKeystoreFile().absolutePath,
            alias = KEY_ALIAS,
            sha256Fingerprint = sha256Fingerprint(cert),
            subject = cert.subjectX500Principal.name,
            validUntil = SimpleDateFormat("dd MMM yyyy", Locale.US).format(cert.notAfter)
        )
    }

    /**
     * Deletes the existing keystore and generates a brand new signing key.
     */
    suspend fun regenerateKeystore(): KeystoreInfo = withContext(Dispatchers.IO) {
        val file = getKeystoreFile()
        if (file.exists()) file.delete()
        ensureKeystore()
    }

    /**
     * Signs [unsignedBaseApk] and all [unsignedSplitApks] with the local key,
     * verifies each output with [ApkVerifier], and compares the certificate
     * against [originalPackageName].
     */
    suspend fun signAndVerify(
        workDir: File,
        unsignedBaseApk: File,
        unsignedSplitApks: List<File>,
        minSdkVersion: Int,
        originalPackageName: String,
        onStatus: (String) -> Unit = {}
    ): SigningResult = withContext(Dispatchers.IO) {
        try {
            val signedDir = File(workDir, "signed")
            if (signedDir.exists()) signedDir.deleteRecursively()
            signedDir.mkdirs()

            onStatus("Loading local signing key…")
            val (privateKey, cert) = loadOrCreateKeyMaterial()
            val signerConfig = ApkSigner.SignerConfig.Builder(
                KEY_ALIAS,
                privateKey,
                listOf(cert)
            ).build()

            val effectiveMinSdk = minSdkVersion.coerceAtLeast(21)

            // Sign base APK
            onStatus("Signing base.apk (v1 + v2 + v3)…")
            val signedBase = File(signedDir, "base.apk")
            signSingleApk(unsignedBaseApk, signedBase, signerConfig, effectiveMinSdk)

            // Sign split APKs with the exact same certificate
            val signedSplits = mutableListOf<File>()
            unsignedSplitApks.forEachIndexed { idx, split ->
                onStatus("Signing split ${idx + 1}/${unsignedSplitApks.size}: ${split.name}…")
                val outSplit = File(signedDir, split.name)
                signSingleApk(split, outSplit, signerConfig, effectiveMinSdk)
                signedSplits += outSplit
            }

            // Validate base APK + splits (split APKs omit <uses-sdk>, so pass effectiveMinSdk)
            onStatus("Validating APK signatures…")
            val baseResult = ApkVerifier.Builder(signedBase)
                .setMinCheckedPlatformVersion(effectiveMinSdk)
                .build()
                .verify()
            val allErrors = baseResult.allErrors.map { it.toString() }.toMutableList()

            var allSplitsOk = true
            for (split in signedSplits) {
                val splitRes = ApkVerifier.Builder(split)
                    .setMinCheckedPlatformVersion(effectiveMinSdk)
                    .build()
                    .verify()
                if (!splitRes.isVerified) {
                    allSplitsOk = false
                    allErrors += splitRes.allErrors.map { "${split.name}: $it" }
                }
            }

            val verified = baseResult.isVerified && allSplitsOk
            val verification = SigningVerification(
                isVerified = verified,
                v1Verified = baseResult.isVerifiedUsingV1Scheme,
                v2Verified = baseResult.isVerifiedUsingV2Scheme,
                v3Verified = baseResult.isVerifiedUsingV3Scheme,
                clonedCertSha256 = sha256Fingerprint(cert),
                originalCertSha256 = getInstalledCertSha256(originalPackageName),
                errors = allErrors
            )

            if (!verified) {
                return@withContext SigningResult.Failed(
                    "APK signature verification failed: ${allErrors.joinToString("; ")}"
                )
            }

            SigningResult.Success(
                signedBaseApk = signedBase,
                signedSplitApks = signedSplits,
                verification = verification
            )
        } catch (e: Exception) {
            SigningResult.Failed("APK signing failed: ${e.message}", e)
        }
    }

    private fun signSingleApk(
        inputApk: File,
        outputApk: File,
        signerConfig: ApkSigner.SignerConfig,
        minSdkVersion: Int
    ) {
        ApkSigner.Builder(listOf(signerConfig))
            .setInputApk(inputApk)
            .setOutputApk(outputApk)
            .setMinSdkVersion(minSdkVersion)
            .setV1SigningEnabled(true)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(true)
            .build()
            .sign()
    }

    private fun loadOrCreateKeyMaterial(): Pair<PrivateKey, X509Certificate> {
        val ksFile = getKeystoreFile()
        val ks = KeyStore.getInstance("PKCS12")
        val password = KEYSTORE_PASSWORD.toCharArray()

        if (ksFile.exists()) {
            FileInputStream(ksFile).use { ks.load(it, password) }
            val key = ks.getKey(KEY_ALIAS, password) as PrivateKey
            val cert = ks.getCertificate(KEY_ALIAS) as X509Certificate
            return key to cert
        }

        // Generate 2048-bit RSA keypair & self-signed X.509v3 certificate
        val keyGen = KeyPairGenerator.getInstance("RSA")
        keyGen.initialize(2048, SecureRandom())
        val keyPair = keyGen.generateKeyPair()
        val cert = generateSelfSignedX509Cert(keyPair)

        ks.load(null, null)
        ks.setKeyEntry(KEY_ALIAS, keyPair.private, password, arrayOf(cert))
        FileOutputStream(ksFile).use { ks.store(it, password) }

        return keyPair.private to cert
    }

    private fun getInstalledCertSha256(packageName: String): String? {
        return try {
            val pm = context.packageManager
            val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            }
            val sig = pkgInfo.signingInfo?.apkContentsSigners?.firstOrNull() ?: return null
            val digest = MessageDigest.getInstance("SHA-256").digest(sig.toByteArray())
            digest.joinToString(":") { "%02X".format(it) }
        } catch (_: Exception) {
            null
        }
    }

    private fun sha256Fingerprint(cert: X509Certificate): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
        return digest.joinToString(":") { "%02X".format(it) }
    }

    /**
     * Generates a valid DER-encoded self-signed X.509v3 certificate using only
     * standard `java.security.*` APIs (no `sun.security.*` or BouncyCastle needed).
     */
    private fun generateSelfSignedX509Cert(keyPair: KeyPair): X509Certificate {
        val now = System.currentTimeMillis()
        val notBefore = Date(now - 24L * 60 * 60 * 1000)
        // 25 years validity
        val notAfter = Date(now + 25L * 365 * 24 * 60 * 60 * 1000)

        // OID 1.2.840.113549.1.1.11 = sha256WithRSAEncryption
        val sha256WithRsaAlgId = derSequence(
            byteArrayOf(
                0x06, 0x09, 0x2A, 0x86.toByte(), 0x48, 0x86.toByte(),
                0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B,
                0x05, 0x00 // NULL params
            )
        )

        // Subject / Issuer: CN=AppCloner, O=Personal
        val nameDer = derSequence(
            derSet(derSequence(oidCommonName(), derUtf8String("AppCloner"))),
            derSet(derSequence(oidOrganization(), derUtf8String("Personal")))
        )

        val serial = BigInteger(64, SecureRandom()).abs().let {
            if (it == BigInteger.ZERO) BigInteger.ONE else it
        }

        val tbsCertificate = derSequence(
            // [0] EXPLICIT Version v3 (2)
            derExplicitTag(0, derInteger(BigInteger.valueOf(2))),
            // Serial number
            derInteger(serial),
            // Signature algorithm
            sha256WithRsaAlgId,
            // Issuer
            nameDer,
            // Validity
            derSequence(derGeneralizedTime(notBefore), derGeneralizedTime(notAfter)),
            // Subject
            nameDer,
            // SubjectPublicKeyInfo (already valid DER from JCA)
            keyPair.public.encoded
        )

        val signer = Signature.getInstance("SHA256withRSA")
        signer.initSign(keyPair.private)
        signer.update(tbsCertificate)
        val sigBytes = signer.sign()

        val fullCertDer = derSequence(
            tbsCertificate,
            sha256WithRsaAlgId,
            derBitString(sigBytes)
        )

        val factory = CertificateFactory.getInstance("X.509")
        return factory.generateCertificate(ByteArrayInputStream(fullCertDer)) as X509Certificate
    }

    // ── Minimal ASN.1 DER helpers ────────────────────────────────────

    private fun derSequence(vararg items: ByteArray): ByteArray = derTag(0x30, concat(*items))
    private fun derSet(vararg items: ByteArray): ByteArray = derTag(0x31, concat(*items))
    private fun derExplicitTag(tagNumber: Int, content: ByteArray): ByteArray =
        derTag(0xA0 or tagNumber, content)

    private fun derInteger(value: BigInteger): ByteArray = derTag(0x02, value.toByteArray())
    private fun derUtf8String(text: String): ByteArray = derTag(0x0C, text.toByteArray(Charsets.UTF_8))

    private fun derBitString(bytes: ByteArray): ByteArray {
        val content = ByteArray(bytes.size + 1)
        content[0] = 0x00 // 0 unused bits
        System.arraycopy(bytes, 0, content, 1, bytes.size)
        return derTag(0x03, content)
    }

    private fun derGeneralizedTime(date: Date): ByteArray {
        val fmt = SimpleDateFormat("yyyyMMddHHmmss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return derTag(0x18, fmt.format(date).toByteArray(Charsets.US_ASCII))
    }

    private fun oidCommonName(): ByteArray = byteArrayOf(0x06, 0x03, 0x55, 0x04, 0x03)
    private fun oidOrganization(): ByteArray = byteArrayOf(0x06, 0x03, 0x55, 0x04, 0x0A)

    private fun derTag(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val len = content.size
        when {
            len < 128 -> out.write(len)
            len < 256 -> {
                out.write(0x81)
                out.write(len)
            }
            else -> {
                out.write(0x82)
                out.write((len shr 8) and 0xFF)
                out.write(len and 0xFF)
            }
        }
        out.write(content)
        return out.toByteArray()
    }

    private fun concat(vararg arrays: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        arrays.forEach { out.write(it) }
        return out.toByteArray()
    }

    companion object {
        private const val KEYSTORE_FILE_NAME = "cloner_signing.p12"
        private const val KEY_ALIAS = "appcloner"
        private const val KEYSTORE_PASSWORD = "appcloner_local_key"
    }
}
