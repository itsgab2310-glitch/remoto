package app.remoto.protocol.androidtv

import app.remoto.core.model.CredentialStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import java.util.concurrent.TimeUnit

/** The TLS client certificate + key this app presents to every Android TV. */
internal class ClientIdentity(val certificate: X509Certificate, val privateKey: PrivateKey) {
    val publicKey: RSAPublicKey get() = certificate.publicKey as RSAPublicKey

    companion object {
        private const val KEY_SIZE = 2048
        private val VALIDITY_MS = TimeUnit.DAYS.toMillis(20L * 365)
        private val CLOCK_SKEW_MS = TimeUnit.DAYS.toMillis(1)

        /** Generates a fresh self-signed RSA-2048 / SHA256withRSA certificate. */
        fun generate(commonName: String, random: SecureRandom = SecureRandom()): ClientIdentity {
            val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(KEY_SIZE, random) }.generateKeyPair()
            val name = X500Name("CN=$commonName")
            val now = System.currentTimeMillis()
            val builder = JcaX509v3CertificateBuilder(
                name,
                BigInteger(63, random).add(BigInteger.ONE),
                Date(now - CLOCK_SKEW_MS),
                Date(now + VALIDITY_MS),
                name,
                keyPair.public,
            )
            val signer = JcaContentSignerBuilder("SHA256withRSA").build(keyPair.private)
            val certificate = JcaX509CertificateConverter().getCertificate(builder.build(signer))
            return ClientIdentity(certificate, keyPair.private)
        }

        fun decode(certificateDer: ByteArray, privateKeyPkcs8: ByteArray): ClientIdentity {
            val certificate = CertificateFactory.getInstance("X.509")
                .generateCertificate(certificateDer.inputStream()) as X509Certificate
            val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(privateKeyPkcs8))
            return ClientIdentity(certificate, key)
        }
    }
}

/**
 * Loads the app-wide [ClientIdentity] from the [CredentialStore], generating and persisting it on
 * first use. The identity is shared by all TVs and cached in memory after the first load.
 */
internal class ClientIdentityStore(
    private val credentialStore: CredentialStore,
    private val commonName: String,
) {
    private val mutex = Mutex()

    @Volatile
    private var cached: ClientIdentity? = null

    /** The cache is dropped once the scope is wiped (the last Android TV was forgotten), so a stale identity is never reused. */
    suspend fun getOrCreate(): ClientIdentity = mutex.withLock {
        cached?.takeIf { credentialStore.get(CredentialKeys.SCOPE, CredentialKeys.CLIENT_CERT) != null }
            ?: (load() ?: create()).also { cached = it }
    }

    private suspend fun load(): ClientIdentity? {
        val cert = credentialStore.get(CredentialKeys.SCOPE, CredentialKeys.CLIENT_CERT) ?: return null
        val key = credentialStore.get(CredentialKeys.SCOPE, CredentialKeys.CLIENT_KEY) ?: return null
        // A corrupt entry is replaced by a new identity; the TVs then simply ask to pair again.
        return runCatching { ClientIdentity.decode(cert, key) }.getOrNull()
    }

    private suspend fun create(): ClientIdentity {
        val identity = ClientIdentity.generate(commonName)
        credentialStore.put(CredentialKeys.SCOPE, CredentialKeys.CLIENT_KEY, identity.privateKey.encoded)
        credentialStore.put(CredentialKeys.SCOPE, CredentialKeys.CLIENT_CERT, identity.certificate.encoded)
        return identity
    }
}

/** Where this adapter keeps its secrets in the [CredentialStore]. */
internal object CredentialKeys {
    /** Scope of the app-wide client identity. */
    const val SCOPE = "androidtv"
    const val CLIENT_CERT = "client_cert"
    const val CLIENT_KEY = "client_key"

    /** Key (inside [deviceScope]) of the SHA-256 fingerprint of the TV certificate pinned at pairing. */
    const val SERVER_FINGERPRINT = "server_cert_sha256"

    /** Per-TV scope, so the data layer can wipe a TV's secrets when the TV is deleted. */
    fun deviceScope(deviceId: String): String = "$SCOPE/$deviceId"
}
