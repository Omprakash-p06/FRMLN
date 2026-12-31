@file:Suppress("MagicNumber")

package com.frmln.camera.camera

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.frmln.camera.BuildConfig
import com.frmln.camera.ui.C2paBadgeStatus
import com.frmln.camera.ui.CameraUiState
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.contentauth.c2pa.Builder
import org.contentauth.c2pa.CertificateManager
import org.contentauth.c2pa.FileStream
import org.contentauth.c2pa.KeyStoreSigner
import org.contentauth.c2pa.Reader
import org.contentauth.c2pa.SigningAlgorithm
import org.json.JSONObject
import java.io.File
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.spec.ECGenParameterSpec
import java.util.Date

internal object PhotoCredentials {
    private const val ALIAS = "frmln.photo.v1"
    private const val DAY = 86_400_000L
    private const val RENEWAL_WINDOW_DAYS = 10L
    private var expires = 0L
    private var pem = ""

    private fun generate(strong: Boolean) {
        val spec =
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setIsStrongBoxBacked(strong)
                .build()
        KeyPairGenerator.getInstance("EC", "AndroidKeyStore").apply { initialize(spec) }.generateKeyPair()
    }

    private fun certificate(): String {
        val now = System.currentTimeMillis()
        if (expires > now + RENEWAL_WINDOW_DAYS * DAY && pem.isNotBlank()) return pem
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!store.containsAlias(ALIAS)) runCatching { generate(true) }.getOrElse { generate(false) }
        val key = store.getKey(ALIAS, null) as java.security.PrivateKey
        val pub = store.getCertificate(ALIAS).publicKey
        val name = X500Name("CN=FRMLN Local Capture,O=FRMLN")
        val cert =
            JcaX509v3CertificateBuilder(
                name,
                BigInteger.valueOf(now),
                Date(now - 60_000L),
                Date(now + 365 * DAY),
                name,
                pub,
            )
        val util = JcaX509ExtensionUtils()
        cert.addExtension(Extension.basicConstraints, true, BasicConstraints(false))
        cert.addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.digitalSignature))
        cert.addExtension(Extension.extendedKeyUsage, false, ExtendedKeyUsage(KeyPurposeId.id_kp_emailProtection))
        cert.addExtension(Extension.authorityKeyIdentifier, false, util.createAuthorityKeyIdentifier(pub))
        cert.addExtension(Extension.subjectKeyIdentifier, false, util.createSubjectKeyIdentifier(pub))
        val der = cert.build(JcaContentSignerBuilder("SHA256withECDSA").build(key)).encoded
        val body = Base64.encodeToString(der, Base64.NO_WRAP).chunked(64).joinToString("\n")
        pem = "-----BEGIN CERTIFICATE-----\n$body\n-----END CERTIFICATE-----\n"
        expires = now + 365 * DAY
        return pem
    }

    @Synchronized
    fun sign(
        file: File,
        state: CameraUiState,
        aebOffset: Int? = null,
        combinedRawJpg: Boolean = false,
        exif: Map<String, String> = emptyMap(),
    ): C2paBadgeStatus {
        val spec =
            C2paManifestBuilder.fromState(
                fileName = file.name,
                isJpeg = file.extension.equals("jpg", ignoreCase = true),
                state = state,
                aebOffset = aebOffset,
                combinedRawJpg = combinedRawJpg,
            ).copy(exif = exif)
        return signWithJson(file, C2paManifestBuilder.buildJson(spec))
    }

    @Synchronized
    fun signCombinedMaster(
        file: File,
        lookName: String,
        ratioLabel: String,
    ): C2paBadgeStatus {
        val spec =
            C2paManifestBuilder.ManifestSpec(
                fileName = file.name,
                isJpeg = true,
                lookName = lookName,
                ratioLabel = ratioLabel,
                combinedRawJpg = true,
            )
        return signWithJson(file, C2paManifestBuilder.buildJson(spec))
    }

    internal fun signWithJson(
        file: File,
        manifestJson: String,
    ): C2paBadgeStatus {
        val dst = File(file.parentFile, "signed-" + file.name)
        try {
            val cert = certificate()
            val strong = android.os.Build.VERSION.SDK_INT >= 31 && CertificateManager.isKeyStrongBoxBacked(ALIAS)
            val tsaUrl = BuildConfig.FRMLN_C2PA_TSA_URL.takeIf { it.isNotBlank() }
            KeyStoreSigner.createSigner(SigningAlgorithm.ES256, cert, ALIAS, tsaUrl).use { signer ->
                Builder.fromJson(manifestJson).use { builder ->
                    embed(builder, signer, file, dst)
                }
            }
            check(valid(dst)) { "Invalid signed output" }
            check(dst.renameTo(file))
            return if (strong) C2paBadgeStatus.STRONGBOX_LOCAL else C2paBadgeStatus.KEYSTORE_LOCAL
        } finally {
            dst.delete()
        }
    }

    private fun embed(
        builder: Builder,
        signer: org.contentauth.c2pa.Signer,
        file: File,
        dst: File,
    ) {
        FileStream(file, FileStream.Mode.READ).use { input ->
            FileStream(dst, FileStream.Mode.READ_WRITE).use { output ->
                builder.sign(file.extension, input, output, signer)
            }
        }
    }

    fun valid(file: File): Boolean =
        FileStream(file, FileStream.Mode.READ).use { input ->
            Reader.fromStream(file.extension, input).use { reader ->
                val result = JSONObject(reader.json())
                result.has("active_manifest") && result.optString("validation_state") in setOf("Valid", "Trusted")
            }
        }

    /**
     * Reads the C2PA claim generator + signer common name from a verified file so JPG/DNG pairs
     * can be confirmed to originate from the same FRMLN signing identity before merging.
     */
    fun signerIdentity(file: File): String? =
        runCatching {
            FileStream(file, FileStream.Mode.READ).use { input ->
                Reader.fromStream(file.extension, input).use { reader ->
                    val root = JSONObject(reader.json())
                    val state = root.optString("validation_state")
                    val activeId = root.optString("active_manifest")
                    if (state !in setOf("Valid", "Trusted") || activeId.isBlank()) return@use null
                    val manifest = root.optJSONObject("manifests")?.optJSONObject(activeId) ?: return@use null
                    val sig = manifest.optJSONObject("signature_info")
                    val issuer = sig?.optString("issuer").orEmpty()
                    val gen = manifest.optString("claim_generator").ifBlank { "FRMLN" }
                    "$gen|$issuer"
                }
            }
        }.getOrNull()
}
