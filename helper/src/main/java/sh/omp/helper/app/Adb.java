package sh.omp.helper.app;

import android.content.Context;
import android.os.Build;

import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.X509CertificateHolder;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Date;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import io.github.muntashirakon.adb.AbsAdbConnectionManager;
import io.github.muntashirakon.adb.AdbStream;
import io.github.muntashirakon.adb.android.AdbMdns;

/** The phone's own adb daemon, and the server started through it. The key never leaves this app. Blocking. */
final class Adb extends AbsAdbConnectionManager {

    private static final String LOOPBACK = "127.0.0.1";
    private static Adb instance;

    private final PrivateKey key;
    private final Certificate certificate;

    static synchronized Adb get(Context context) throws Exception {
        if (instance == null) {
            instance = new Adb(context.getApplicationContext());
        }
        return instance;
    }

    private Adb(Context context) throws Exception {
        setApi(Build.VERSION.SDK_INT);
        setTimeout(15, TimeUnit.SECONDS);
        setThrowOnUnauthorised(true);
        File keyFile = new File(context.getFilesDir(), "adb.key");
        File certificateFile = new File(context.getFilesDir(), "adb.cert");
        // The certificate is written last, so it marks a complete pair.
        if (certificateFile.exists()) {
            key = KeyFactory.getInstance("RSA")
                    .generatePrivate(new PKCS8EncodedKeySpec(Files.readAllBytes(keyFile.toPath())));
            certificate = CertificateFactory.getInstance("X.509")
                    .generateCertificate(new ByteArrayInputStream(Files.readAllBytes(certificateFile.toPath())));
        } else {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KeyPair pair = generator.generateKeyPair();
            key = pair.getPrivate();
            X500Name name = new X500Name("CN=omp-helper");
            long day = TimeUnit.DAYS.toMillis(1);
            long now = System.currentTimeMillis();
            X509CertificateHolder holder = new JcaX509v3CertificateBuilder(name, BigInteger.ONE,
                    new Date(now - day), new Date(now + 3650 * day), name, pair.getPublic())
                    .build(new JcaContentSignerBuilder("SHA256withRSA").build(key));
            byte[] encoded = holder.getEncoded();
            certificate = CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(encoded));
            Files.write(keyFile.toPath(), key.getEncoded());
            Files.write(certificateFile.toPath(), encoded);
        }
    }

    @Override
    protected PrivateKey getPrivateKey() {
        return key;
    }

    @Override
    protected Certificate getCertificate() {
        return certificate;
    }

    @Override
    protected String getDeviceName() {
        return "omp-helper";
    }

    /** Where this phone advertises the given adb service, or an exception after ten seconds. Only its own addresses are reported. */
    private static InetSocketAddress discover(Context context, @AdbMdns.ServiceType String type) throws Exception {
        CountDownLatch found = new CountDownLatch(1);
        AtomicReference<InetSocketAddress> at = new AtomicReference<>();
        AdbMdns mdns = new AdbMdns(context, type, (InetAddress address, int p) -> {
            if (p > 0) {
                at.set(new InetSocketAddress(address, p));
                found.countDown();
            }
        });
        mdns.start();
        try {
            if (!found.await(10, TimeUnit.SECONDS)) {
                throw new IOException("no _" + type + "._tcp service of this phone found by mDNS");
            }
        } finally {
            mdns.stop();
        }
        return at.get();
    }

    /** Loopback needs no local network permission, and nothing of this leaves the phone. */
    void pairHere(Context context, String code) throws Exception {
        pair(LOOPBACK, discover(context, AdbMdns.SERVICE_TYPE_TLS_PAIRING).getPort(), code);
    }

    /** Falls back to the phone's own Wi-Fi address, in case adb does not answer on loopback. That does not leave the phone either. */
    private boolean connectHere(InetSocketAddress at) throws Exception {
        try {
            return connect(LOOPBACK, at.getPort());
        } catch (IOException first) {
            disconnect();
            String host = at.getAddress().getHostAddress();
            try {
                return connect(host, at.getPort());
            } catch (IOException second) {
                throw new IOException(LOOPBACK + ": " + first + "\n" + host + ": " + second, second);
            }
        }
    }

    /** Starts the server as shell. Closing the stream ends it. */
    AdbStream serve(Context context) throws Exception {
        disconnect();
        if (!connectHere(discover(context, AdbMdns.SERVICE_TYPE_TLS_CONNECT))) {
            throw new IOException("adb connection was not established");
        }
        // "exec:" gives a raw stream, without a terminal echoing the commands.
        return openStream("exec:CLASSPATH='" + context.getApplicationInfo().sourceDir + "' app_process / sh.omp.helper.server.Main 2>/dev/null");
    }

    /** What is on this phone is forgotten; the phone still lists the key until the user removes it. */
    static synchronized void forget(Context context) {
        instance = null;
        new File(context.getFilesDir(), "adb.cert").delete();
        new File(context.getFilesDir(), "adb.key").delete();
    }
}
