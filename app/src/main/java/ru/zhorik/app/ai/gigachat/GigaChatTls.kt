package ru.zhorik.app.ai.gigachat

import android.content.Context
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.Certificate
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * GigaChat использует сертификаты Минцифры, которых нет в хранилище Android.
 * Мы НЕ отключаем проверку: доверяем системным сертификатам плюс сертификатам из assets/certs.
 * Фабрика применяется только к соединениям с GigaChat, а не ко всему приложению.
 */
object GigaChatTls {
    private const val CERT_DIR = "certs"

    private fun loadBundled(context: Context): List<Certificate> {
        val names = context.assets.list(CERT_DIR).orEmpty().filter { name ->
            val lower = name.lowercase()
            lower.endsWith(".crt") || lower.endsWith(".pem") || lower.endsWith(".cer")
        }
        val factory = CertificateFactory.getInstance("X.509")
        val result = mutableListOf<Certificate>()
        for (name in names) {
            context.assets.open("$CERT_DIR/$name").use { stream ->
                result.addAll(factory.generateCertificates(stream))
            }
        }
        return result
    }

    /** Сколько сертификатов Минцифры лежит в приложении (для диагностики в настройках). */
    fun bundledCertCount(context: Context): Int =
        try {
            loadBundled(context).size
        } catch (e: Exception) {
            0
        }

    fun socketFactory(context: Context): SSLSocketFactory {
        val system = trustManager(null)
        val bundled = loadBundled(context)
        val extra = if (bundled.isEmpty()) {
            null
        } else {
            val store = KeyStore.getInstance(KeyStore.getDefaultType())
            store.load(null, null)
            bundled.forEachIndexed { index, cert -> store.setCertificateEntry("zhorik-ca-$index", cert) }
            trustManager(store)
        }
        val sslContext = SSLContext.getInstance("TLS")
        sslContext.init(null, arrayOf<TrustManager>(CompositeTrustManager(system, extra)), null)
        return sslContext.socketFactory
    }

    private fun trustManager(store: KeyStore?): X509TrustManager {
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(store)
        return factory.trustManagers.filterIsInstance<X509TrustManager>().first()
    }

    private class CompositeTrustManager(
        private val primary: X509TrustManager,
        private val secondary: X509TrustManager?,
    ) : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
            primary.checkClientTrusted(chain, authType)
        }

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            try {
                primary.checkServerTrusted(chain, authType)
            } catch (e: CertificateException) {
                if (secondary == null) throw e
                secondary.checkServerTrusted(chain, authType)
            }
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> =
            primary.acceptedIssuers + (secondary?.acceptedIssuers ?: emptyArray())
    }
}
