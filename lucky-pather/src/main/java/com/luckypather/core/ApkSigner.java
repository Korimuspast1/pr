package com.luckypather.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/** APK Signature Scheme v2 (RSA PKCS#1 v1.5 + SHA-256), without external libraries. */
public final class ApkSigner {
    private static final int V2_ID = 0x7109871a;
    private static final int ALGORITHM = 0x0103;
    private static final int CHUNK = 1024 * 1024;
    private static final byte[] MAGIC = "APK Sig Block 42".getBytes(StandardCharsets.US_ASCII);
    private ApkSigner() {}

    public static void sign(File input, File output, KeyMaterial key) throws IOException {
        if (input.getCanonicalFile().equals(output.getCanonicalFile())) throw new IOException("Входной и выходной APK совпадают");
        try (RandomAccessFile source = new RandomAccessFile(input, "r")) {
            ZipInfo zip = ZipInfo.read(source);
            byte[] digest = contentDigest(source, zip);
            byte[] signedData = signedData(digest, key.certificate);
            Signature rsa = Signature.getInstance("SHA256withRSA");
            rsa.initSign(key.privateKey);
            rsa.update(signedData);
            byte[] signature = rsa.sign();
            byte[] signer = concat(lp(signedData), lp(lp(algorithmRecord(ALGORITHM, signature))), lp(key.publicKey.getEncoded()));
            byte[] value = lp(lp(signer));
            byte[] pair = concat(le64(4L + value.length), le32(V2_ID), value);
            long blockSize = 24L + pair.length;
            byte[] block = concat(le64(blockSize), pair, le64(blockSize), MAGIC);
            if (zip.centralOffset + block.length > 0xffffffffL) throw new IOException("APK слишком большой для ZIP32");
            try (FileOutputStream target = new FileOutputStream(output)) {
                copy(source, target, 0, zip.centralOffset);
                target.write(block);
                copy(source, target, zip.centralOffset, zip.eocdOffset - zip.centralOffset);
                source.seek(zip.eocdOffset);
                byte[] eocd = new byte[(int) (source.length() - zip.eocdOffset)];
                source.readFully(eocd);
                put32(eocd, 16, (int) (zip.centralOffset + block.length));
                target.write(eocd);
            }
        } catch (IOException e) { throw e; }
        catch (Exception e) { throw new IOException("Не удалось подписать APK: " + e.getMessage(), e); }
    }

    private static byte[] signedData(byte[] digest, byte[] certificate) throws IOException {
        return concat(lp(lp(algorithmRecord(ALGORITHM, digest))), lp(lp(certificate)), lp(new byte[0]));
    }

    private static byte[] algorithmRecord(int algorithm, byte[] value) throws IOException { return concat(le32(algorithm), lp(value)); }

    private static byte[] contentDigest(RandomAccessFile file, ZipInfo zip) throws IOException {
        try {
            MessageDigest chunks = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[CHUNK];
            int count = 0;
            ByteArrayOutputStream digests = new ByteArrayOutputStream();
            long[] offsets = {0, zip.centralOffset, zip.eocdOffset};
            long[] lengths = {zip.centralOffset, zip.eocdOffset - zip.centralOffset, file.length() - zip.eocdOffset};
            for (int region = 0; region < offsets.length; region++) {
                file.seek(offsets[region]);
                long left = lengths[region];
                while (left > 0) {
                    int size = (int) Math.min(left, buffer.length);
                    file.readFully(buffer, 0, size);
                    MessageDigest chunk = MessageDigest.getInstance("SHA-256");
                    chunk.update((byte) 0xa5); chunk.update(le32(size)); chunk.update(buffer, 0, size);
                    digests.write(chunk.digest()); count++; left -= size;
                }
            }
            chunks.update((byte) 0x5a); chunks.update(le32(count)); chunks.update(digests.toByteArray());
            return chunks.digest();
        } catch (java.security.NoSuchAlgorithmException e) { throw new IOException("SHA-256 недоступен", e); }
    }

    private static void copy(RandomAccessFile source, FileOutputStream target, long start, long length) throws IOException {
        source.seek(start);
        byte[] buffer = new byte[64 * 1024];
        while (length > 0) { int n = (int) Math.min(length, buffer.length); source.readFully(buffer, 0, n); target.write(buffer, 0, n); length -= n; }
    }

    private static final class ZipInfo {
        final int centralOffset, eocdOffset;
        ZipInfo(int centralOffset, int eocdOffset) { this.centralOffset = centralOffset; this.eocdOffset = eocdOffset; }
        static ZipInfo read(RandomAccessFile file) throws IOException {
            long length = file.length();
            if (length < 22 || length > Integer.MAX_VALUE) throw new IOException("Неподдерживаемый размер ZIP/APK");
            int max = (int) Math.min(65557, length);
            byte[] tail = new byte[max]; file.seek(length - max); file.readFully(tail);
            for (int i = tail.length - 22; i >= 0; i--) {
                if (tail[i] == 0x50 && tail[i + 1] == 0x4b && tail[i + 2] == 0x05 && tail[i + 3] == 0x06 && i + 22 + u16(tail, i + 20) == tail.length) {
                    int disk = u16(tail, i + 4), diskCd = u16(tail, i + 6), entries = u16(tail, i + 8), total = u16(tail, i + 10);
                    int cdSize = i32(tail, i + 12), cdOffset = i32(tail, i + 16);
                    int eocd = (int) (length - tail.length + i);
                    if (disk != 0 || diskCd != 0 || entries != total || entries == 0xffff || cdSize < 0 || cdOffset < 0 || cdOffset + (long) cdSize != eocd) throw new IOException("Неподдерживаемый ZIP (multi-disk/ZIP64 или неверный каталог)");
                    file.seek(cdOffset); if (file.readInt() != 0x504b0102) throw new IOException("Неверный центральный каталог ZIP");
                    return new ZipInfo(cdOffset, eocd);
                }
            }
            throw new IOException("Не найден конец ZIP/APK");
        }
    }

    private static int u16(byte[] b, int p) { return (b[p] & 255) | ((b[p + 1] & 255) << 8); }
    private static int i32(byte[] b, int p) { return (b[p] & 255) | ((b[p + 1] & 255) << 8) | ((b[p + 2] & 255) << 16) | ((b[p + 3] & 255) << 24); }
    private static void put32(byte[] b, int p, int v) { b[p] = (byte) v; b[p + 1] = (byte) (v >>> 8); b[p + 2] = (byte) (v >>> 16); b[p + 3] = (byte) (v >>> 24); }
    private static byte[] le32(int v) { return new byte[] {(byte) v, (byte) (v >>> 8), (byte) (v >>> 16), (byte) (v >>> 24)}; }
    private static byte[] le64(long v) { return new byte[] {(byte) v, (byte) (v >>> 8), (byte) (v >>> 16), (byte) (v >>> 24), (byte) (v >>> 32), (byte) (v >>> 40), (byte) (v >>> 48), (byte) (v >>> 56)}; }
    private static byte[] lp(byte[] data) throws IOException { return concat(le32(data.length), data); }
    private static byte[] concat(byte[]... parts) throws IOException { ByteArrayOutputStream out = new ByteArrayOutputStream(); for (byte[] part : parts) out.write(part); return out.toByteArray(); }

    public static final class KeyMaterial {
        public final PrivateKey privateKey;
        public final PublicKey publicKey;
        public final byte[] certificate;
        public KeyMaterial(PrivateKey privateKey, PublicKey publicKey, byte[] certificate) { this.privateKey = privateKey; this.publicKey = publicKey; this.certificate = certificate.clone(); }
        public String fingerprint() throws IOException { try { byte[] d = MessageDigest.getInstance("SHA-256").digest(certificate); StringBuilder out = new StringBuilder(); for (byte b : d) { if (out.length() != 0) out.append(':'); out.append(String.format(Locale.ROOT, "%02X", b & 255)); } return out.toString(); } catch (Exception e) { throw new IOException(e); } }
        public static synchronized KeyMaterial loadOrCreate(File directory) throws IOException {
            if (!directory.exists() && !directory.mkdirs()) throw new IOException("Не удалось создать каталог ключа");
            File privateFile = new File(directory, "signer.key"), certFile = new File(directory, "signer.crt");
            try {
                if (privateFile.exists() != certFile.exists()) throw new IOException("Неполная пара ключ/сертификат; восстановите оба файла или выберите другой каталог");
                if (privateFile.exists()) {
                    byte[] encoded = read(privateFile), cert = read(certFile);
                    PrivateKey privateKey = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(encoded));
                    X509Certificate certificate = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(cert));
                    PublicKey publicKey = certificate.getPublicKey();
                    if (!(privateKey instanceof RSAPrivateKey) || !(publicKey instanceof RSAPublicKey) || !((RSAPrivateKey) privateKey).getModulus().equals(((RSAPublicKey) publicKey).getModulus())) throw new IOException("Ключ и сертификат не совпадают");
                    certificate.checkValidity();
                    return new KeyMaterial(privateKey, publicKey, certificate.getEncoded());
                }
                KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA"); generator.initialize(2048, new SecureRandom());
                KeyPair pair = generator.generateKeyPair();
                byte[] cert = certificate(pair);
                X509Certificate parsed = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(cert));
                parsed.checkValidity();
                write(privateFile, pair.getPrivate().getEncoded()); write(certFile, cert);
                return new KeyMaterial(pair.getPrivate(), pair.getPublic(), cert);
            } catch (IOException e) { throw e; }
            catch (Exception e) { throw new IOException("Не удалось создать/прочитать ключ: " + e.getMessage(), e); }
        }
        private static byte[] read(File file) throws IOException { try (FileInputStream in = new FileInputStream(file)) { ByteArrayOutputStream out = new ByteArrayOutputStream(); byte[] buffer = new byte[4096]; int n; while ((n = in.read(buffer)) >= 0) out.write(buffer, 0, n); return out.toByteArray(); } }
        private static void write(File file, byte[] data) throws IOException { try (FileOutputStream out = new FileOutputStream(file)) { out.write(data); } file.setReadable(false, false); file.setWritable(false, false); file.setReadable(true, true); file.setWritable(true, true); }
    }

    private static byte[] certificate(KeyPair key) throws Exception {
        byte[] name = der(0x30, der(0x31, der(0x30, der(0x06, new byte[] {0x55, 0x04, 0x03}), der(0x0c, "Lucky Pather Local".getBytes(StandardCharsets.UTF_8)))));
        byte[] algorithm = der(0x30, der(0x06, new byte[] {0x2a, (byte) 0x86, 0x48, (byte) 0x86, (byte) 0xf7, 0x0d, 0x01, 0x01, 0x0b}), der(0x05, new byte[0]));
        long now = System.currentTimeMillis();
        byte[] validity = der(0x30, der(0x17, time(now - 86400000L, false).getBytes(StandardCharsets.US_ASCII)), der(0x18, time(now + 25L * 365 * 86400000L, true).getBytes(StandardCharsets.US_ASCII)));
        byte[] extensions = der(0xa3, der(0x30, der(0x30, der(0x06, new byte[] {0x55, 0x1d, 0x0f}), der(0x01, new byte[] {(byte) 0xff}), der(0x04, der(0x03, new byte[] {0x07, (byte) 0x80})))));
        byte[] tbs = der(0x30, der(0xa0, der(0x02, new byte[] {2})), der(0x02, positive(new BigInteger(120, new SecureRandom()))), algorithm, name, validity, name, key.getPublic().getEncoded(), extensions);
        Signature signature = Signature.getInstance("SHA256withRSA"); signature.initSign(key.getPrivate()); signature.update(tbs);
        return der(0x30, tbs, algorithm, der(0x03, concat(new byte[] {0}, signature.sign())));
    }

    private static String time(long millis, boolean generalized) { SimpleDateFormat format = new SimpleDateFormat(generalized ? "yyyyMMddHHmmss'Z'" : "yyMMddHHmmss'Z'", Locale.US); format.setTimeZone(TimeZone.getTimeZone("UTC")); return format.format(new Date(millis)); }
    private static byte[] positive(BigInteger number) { if (number.signum() == 0) return new byte[] {1}; byte[] bytes = number.toByteArray(); if ((bytes[0] & 0x80) != 0) return concatSafe(new byte[] {0}, bytes); return bytes; }
    private static byte[] concatSafe(byte[] a, byte[] b) { byte[] result = Arrays.copyOf(a, a.length + b.length); System.arraycopy(b, 0, result, a.length, b.length); return result; }
    private static byte[] der(int tag, byte[]... parts) throws IOException { byte[] content = concat(parts); ByteArrayOutputStream out = new ByteArrayOutputStream(); out.write(tag); if (content.length < 128) out.write(content.length); else { int n = 0; for (int v = content.length; v != 0; v >>>= 8) n++; out.write(0x80 | n); for (int i = n - 1; i >= 0; i--) out.write((content.length >>> (i * 8)) & 255); } out.write(content); return out.toByteArray(); }
}
