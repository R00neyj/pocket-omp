package sh.omp.helper.app;

import android.content.Context;
import android.os.Build;

import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.X509CertificateHolder;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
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
import java.util.concurrent.atomic.AtomicInteger;

import io.github.muntashirakon.adb.AbsAdbConnectionManager;
import io.github.muntashirakon.adb.AdbStream;
import io.github.muntashirakon.adb.android.AdbMdns;

/** The phone's own adb daemon, and the server started through it. Blocking: not for the main thread. */
final class Adb extends AbsAdbConnectionManager {

    private static Adb instance;

    private final PrivateKey key;
    private final Certificate certificate;
    private AdbStream server;
    private BufferedReader replies;
    private OutputStream commands;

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

    /** Port this phone advertises for the given adb service, or an exception after ten seconds. */
    static int discover(Context context, @AdbMdns.ServiceType String type) throws Exception {
        CountDownLatch found = new CountDownLatch(1);
        AtomicInteger port = new AtomicInteger(-1);
        AdbMdns mdns = new AdbMdns(context, type, (InetAddress address, int p) -> {
            if (p > 0) {
                port.set(p);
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
        return port.get();
    }

    /** port 0 looks it up. Loopback needs no local network permission. */
    void pairLocal(Context context, int port, String code) throws Exception {
        if (port == 0) {
            port = discover(context, AdbMdns.SERVICE_TYPE_TLS_PAIRING);
        }
        Log.line("pairing on port " + port);
        pair("127.0.0.1", port, code);
    }

    synchronized void connectAndServe(Context context, int port) throws Exception {
        stopServer();
        disconnect();
        if (port == 0) {
            port = discover(context, AdbMdns.SERVICE_TYPE_TLS_CONNECT);
        }
        Log.line("connecting to port " + port);
        if (!connect("127.0.0.1", port)) {
            throw new IOException("adb connection was not established");
        }
        String apk = context.getApplicationInfo().sourceDir;
        // "exec:" gives a raw stream, without a terminal echoing the commands.
        server = openStream("exec:CLASSPATH='" + apk + "' app_process / sh.omp.helper.server.Main serve");
        replies = new BufferedReader(new InputStreamReader(server.openInputStream(), StandardCharsets.UTF_8));
        commands = server.openOutputStream();
    }

    synchronized JSONObject send(String command) throws IOException, JSONException {
        if (server == null) {
            throw new IOException("the server is not running, press Connect");
        }
        commands.write((command + "\n").getBytes(StandardCharsets.UTF_8));
        commands.flush();
        String line;
        while ((line = replies.readLine()) != null) {
            if (line.startsWith("{")) {
                return new JSONObject(line);
            }
            Log.line("server: " + line);
        }
        stopServer();
        throw new IOException("the server ended");
    }

    private void stopServer() {
        if (server != null) {
            try {
                server.close();
            } catch (IOException e) {
                Log.error("closing the server stream", e);
            }
            server = null;
        }
    }
}
