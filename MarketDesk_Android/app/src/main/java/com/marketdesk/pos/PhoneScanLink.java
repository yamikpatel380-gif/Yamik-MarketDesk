package com.marketdesk.pos;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Locale;
import java.util.regex.Pattern;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import org.json.JSONObject;

final class PhoneScanLink {
    static final String PREFIX = "ymdscan://";
    private static final Pattern PAIR = Pattern.compile(
            "ymdscan://([0-9]{1,3})[.]([0-9]{1,3})[.]([0-9]{1,3})[.]([0-9]{1,3}):([0-9]{1,5})/([A-Fa-f0-9]{64})/([A-Fa-f0-9]{64})");
    private final InetAddress address;
    private final int port;
    private final String token;
    private final byte[] pin;

    record Reply(boolean ok, String message) {}

    private PhoneScanLink(InetAddress address, int port, String token, byte[] pin) {
        this.address = address;
        this.port = port;
        this.token = token;
        this.pin = pin;
    }

    static PhoneScanLink parse(String code) {
        var match = PAIR.matcher(code == null ? "" : code.trim());
        if (!match.matches()) throw new IllegalArgumentException("Scan the pairing QR displayed by Yamik MarketDesk on Windows.");
        try {
            byte[] ip = new byte[4];
            for (int i = 0; i < ip.length; i++) {
                int part = Integer.parseInt(match.group(i + 1));
                if (part > 255) throw new IllegalArgumentException();
                ip[i] = (byte) part;
            }
            int first = ip[0] & 255, second = ip[1] & 255;
            InetAddress host = InetAddress.getByAddress(ip);
            int port = Integer.parseInt(match.group(5));
            boolean privateNetwork = first == 10 || first == 172 && second >= 16 && second <= 31
                    || first == 192 && second == 168;
            if (!privateNetwork || port < 1 || port > 65535) throw new IllegalArgumentException();
            String hash = match.group(7).toUpperCase(Locale.ROOT);
            byte[] fingerprint = new byte[32];
            for (int i = 0; i < fingerprint.length; i++)
                fingerprint[i] = (byte) Integer.parseInt(hash.substring(2 * i, 2 * i + 2), 16);
            return new PhoneScanLink(host, port, match.group(6), fingerprint);
        } catch (Exception error) {
            throw new IllegalArgumentException("The pairing QR does not contain a valid local Windows connection.");
        }
    }

    Reply check() throws Exception { return send(null); }

    Reply scan(String barcode) throws Exception {
        if (barcode == null || barcode.trim().isEmpty() || barcode.length() > 1024 || barcode.startsWith(PREFIX))
            throw new IllegalArgumentException("Scan a product barcode or Customer Card.");
        return send(barcode);
    }

    private Reply send(String barcode) throws Exception {
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, new TrustManager[]{new X509TrustManager() {
            @Override public void checkClientTrusted(X509Certificate[] chain, String type) throws CertificateException {
                throw new CertificateException("Unexpected client certificate.");
            }

            @Override public void checkServerTrusted(X509Certificate[] chain, String type) throws CertificateException {
                if (chain == null || chain.length == 0) throw new CertificateException("Missing Windows certificate.");
                chain[0].checkValidity();
                try {
                    byte[] digest = MessageDigest.getInstance("SHA-256").digest(chain[0].getEncoded());
                    if (!MessageDigest.isEqual(pin, digest)) throw new CertificateException("Windows certificate does not match the pairing QR.");
                } catch (java.security.NoSuchAlgorithmException error) { throw new CertificateException(error); }
            }

            @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        }}, null);
        try (Socket connection = new Socket()) {
            connection.connect(new InetSocketAddress(address, port), 3_000);
            connection.setSoTimeout(5_000);
            try (SSLSocket tls = (SSLSocket) context.getSocketFactory()
                    .createSocket(connection, address.getHostAddress(), port, true)) {
                tls.setSoTimeout(5_000);
                tls.startHandshake();
                JSONObject request = Json.obj("token", token);
                if (barcode != null) request.put("barcode", barcode);
                byte[] bytes = request.toString().getBytes(StandardCharsets.UTF_8);
                var output = new DataOutputStream(tls.getOutputStream());
                output.writeShort(bytes.length);
                output.write(bytes);
                output.flush();
                var input = new DataInputStream(tls.getInputStream());
                int size = input.readUnsignedShort();
                if (size < 2 || size > 2048) throw new IOException("Invalid Windows reply.");
                byte[] answer = new byte[size];
                input.readFully(answer);
                JSONObject response = new JSONObject(new String(answer, StandardCharsets.UTF_8));
                return new Reply(response.getBoolean("ok"), response.getString("message"));
            }
        }
    }
}
