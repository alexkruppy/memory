package com.enterprise.memory.ai.gigachat;

import com.enterprise.memory.domain.error.MemoryException;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import java.io.InputStream;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Строит {@link SSLContext} для обращения к GigaChat. По умолчанию доверяет
 * российскому корневому CA (Ministry of Digital Development) в дополнение к
 * системным сертификатам; при {@code insecure=true} проверка отключается.
 */
final class GigaChatTls {

    private GigaChatTls() {
    }

    static SSLContext sslContext(String caResource, boolean insecure) {
        try {
            TrustManager[] managers;
            if (insecure) {
                managers = new TrustManager[]{TRUST_ALL};
            } else {
                managers = new TrustManager[]{
                        new CompositeTrustManager(new X509TrustManager[]{systemTrustManager(), caTrustManager(caResource)})
                };
            }
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, managers, new SecureRandom());
            return context;
        } catch (Exception e) {
            throw new MemoryException("GIGACHAT_TLS_INIT_FAILED",
                    "Не удалось инициализировать TLS для GigaChat: " + e.getMessage(), e, false);
        }
    }

    private static X509TrustManager caTrustManager(String caResource) throws Exception {
        CertificateFactory factory = CertificateFactory.getInstance("X.509");
        KeyStore keyStore = KeyStore.getInstance(KeyStore.getDefaultType());
        keyStore.load(null, null);
        try (InputStream in = GigaChatTls.class.getClassLoader().getResourceAsStream(caResource)) {
            if (in == null) {
                throw new IllegalStateException("Ресурс CA не найден в classpath: " + caResource);
            }
            Collection<? extends Certificate> certificates = factory.generateCertificates(in);
            int index = 0;
            for (Certificate certificate : certificates) {
                keyStore.setCertificateEntry("ru-ca-" + index++, certificate);
            }
        }
        return firstX509(TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()), keyStore);
    }

    private static X509TrustManager systemTrustManager() throws Exception {
        return firstX509(TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()), null);
    }

    private static X509TrustManager firstX509(TrustManagerFactory factory, KeyStore keyStore) throws Exception {
        factory.init(keyStore);
        for (TrustManager manager : factory.getTrustManagers()) {
            if (manager instanceof X509TrustManager x509) {
                return x509;
            }
        }
        throw new IllegalStateException("X509TrustManager не найден");
    }

    private static final X509TrustManager TRUST_ALL = new X509TrustManager() {
        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) {
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) {
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    };

    private record CompositeTrustManager(X509TrustManager[] delegates) implements X509TrustManager {

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            check(chain, authType);
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            check(chain, authType);
        }

        private void check(X509Certificate[] chain, String authType) throws CertificateException {
            CertificateException last = null;
            for (X509TrustManager delegate : delegates) {
                try {
                    delegate.checkServerTrusted(chain, authType);
                    return;
                } catch (CertificateException e) {
                    last = e;
                }
            }
            if (last != null) {
                throw last;
            }
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            List<X509Certificate> all = new ArrayList<>();
            for (X509TrustManager delegate : delegates) {
                all.addAll(List.of(delegate.getAcceptedIssuers()));
            }
            return all.toArray(new X509Certificate[0]);
        }
    }
}
