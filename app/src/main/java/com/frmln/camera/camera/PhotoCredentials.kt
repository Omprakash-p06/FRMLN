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
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.spec.ECGenParameterSpec
import java.util.Date

internal object PhotoCredentials {
    private const val ALIAS = "frmln.photo.v1"
    private const val DAY = 86400000L
    private var expires = 0L
    private var pem = ""

    private fun generate(strong: Boolean) {
        val spec =
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256).setIsStrongBoxBacked(strong).build()
        KeyPairGenerator.getInstance("EC", "AndroidKeyStore").apply { initialize(spec) }.generateKeyPair()
    }

    private fun certificate(): String {
        val now = System.currentTimeMillis()
        if (expires > now + 10 * DAY)return pem
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!store.containsAlias(ALIAS))runCatching { generate(true) }.getOrElse { generate(false) }
        val key = store.getKey(ALIAS, null) as java.security.PrivateKey
        val pub = store.getCertificate(ALIAS).publicKey
        val name = X500Name("CN=FRMLN Local Capture,O=FRMLN")
        val cert =
            JcaX509v3CertificateBuilder(
                name,
                BigInteger.valueOf(now),
                Date(now - 60000),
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

    private fun definition(
        file: File,
        s: CameraUiState,
    ): String {
        val agent = JSONObject().put("name", "FRMLN").put("version", BuildConfig.VERSION_NAME)
        val created =
            JSONObject().put("action", "c2pa.created")
                .put("digitalSourceType", "http://cv.iptc.org/newscodes/digitalsourcetype/digitalCapture")
        val actions = JSONArray().put(created)
        if (file.extension == "jpg") {
            val details = JSONObject().put("frmln.look", s.look.name).put("frmln.ratio", s.ratio.label)
            if (s.cube != null && s.mix > 0) {
                details.put(
                    "frmln.lut",
                    JSONObject().put("title", s.cube.title).put("sha256", s.lutId),
                ).put("frmln.lutMix", s.mix)
            }
            actions.put(JSONObject().put("action", "c2pa.adjustedColor").put("parameters", details))
        }
        val assertion = JSONObject().put("label", "c2pa.actions.v2").put("data", JSONObject().put("actions", actions))
        return JSONObject().put("claim_generator_info", JSONArray().put(agent)).put("title", file.name)
            .put("assertions", JSONArray().put(assertion)).toString()
    }

    @Synchronized
    fun sign(
        file: File,
        state: CameraUiState,
    ): C2paBadgeStatus {
        val dst = File(file.parentFile, "signed-" + file.name)
        try {
            val cert = certificate()
            val strong = android.os.Build.VERSION.SDK_INT >= 31 && CertificateManager.isKeyStrongBoxBacked(ALIAS)
            KeyStoreSigner.createSigner(SigningAlgorithm.ES256, cert, ALIAS, null).use { signer ->
                Builder.fromJson(definition(file, state)).use { builder ->
                    embed(builder, signer, file, dst)
                }
            }
            check(valid(dst)) { "Invalid signed output" }
            check(dst.renameTo(file))
            return if (strong)C2paBadgeStatus.STRONGBOX_LOCAL else C2paBadgeStatus.KEYSTORE_LOCAL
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
}
