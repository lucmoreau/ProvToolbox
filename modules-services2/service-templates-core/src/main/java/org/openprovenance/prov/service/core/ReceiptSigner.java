package org.openprovenance.prov.service.core;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.EdECPrivateKey;
import java.security.spec.NamedParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Signs the receipt of a record: a statement by this service that it stored that record, with that digest, for that
 * user, at that time. Whoever holds the receipt and the service's public key can check it without the service, and the
 * service cannot deny it.
 *
 * <p>A receipt is a JSON Web Signature in compact form (RFC 7515), signed with Ed25519, whose payload is
 * {@code {"iss", "record", "principal", "iat", "SHA3-512"}}: the service, the IRI of the record, the user (left out when
 * nobody is logged in), the time in seconds, and the digest of the record.
 *
 * <p>The private key belongs outside the database: whoever has both can forge a record and its receipt.
 */
public final class ReceiptSigner {
    public static final String ALGORITHM = "Ed25519";
    static final String TYPE = "prov-receipt+jwt";

    private static final int KEY_LENGTH = 32;
    private static final Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder decoder = Base64.getUrlDecoder();
    private static final ObjectMapper om = JsonMapper.builder().build();

    private final String issuer;
    private final PrivateKey privateKey;
    private final String header;
    private final Map<String, Object> keySet;

    /**
     * @param issuer     the IRI of the service
     * @param keyFile    its private key: Ed25519, PKCS#8, PEM, as {@code openssl genpkey -algorithm ed25519} writes it
     * @param retired    the public keys (PEM) of its former private keys, still published so that old receipts can be checked
     * @throws IllegalStateException if a key cannot be read, or is not an Ed25519 key
     */
    public ReceiptSigner(String issuer, Path keyFile, List<Path> retired) {
        this.issuer = issuer;
        try {
            this.privateKey = KeyFactory.getInstance(ALGORITHM).generatePrivate(new PKCS8EncodedKeySpec(pem(keyFile, "PRIVATE KEY")));
            PublicKey publicKey = publicKeyOf((EdECPrivateKey) privateKey);
            Map<String, Object> jwk = jwk(publicKey);
            List<Map<String, Object>> keys = new ArrayList<>(List.of(jwk));
            for (Path file : retired) {
                keys.add(jwk(KeyFactory.getInstance(ALGORITHM).generatePublic(new X509EncodedKeySpec(pem(file, "PUBLIC KEY")))));
            }
            this.keySet = Map.of("keys", List.copyOf(keys));
            Map<String, Object> head = new LinkedHashMap<>();
            head.put("alg", ALGORITHM);
            head.put("typ", TYPE);
            head.put("kid", jwk.get("kid"));
            this.header = encode(om.writeValueAsBytes(head));
            // the public key is derived from the private one: make sure that they match before signing anything
            verify(sign("self-test", null, "", Instant.EPOCH), keySet);
        } catch (IOException | GeneralSecurityException e) {
            throw new IllegalStateException("cannot sign receipts with the key " + keyFile + ": " + e, e);
        }
    }

    /**
     * The signer that a service's configuration asks for, null if it asks for none.
     *
     * @param key     the file of the private key, null or blank for none
     * @param retired the files of the retired public keys, separated as the paths of a class path, or null
     */
    static ReceiptSigner make(String issuer, String key, String retired) {
        if (key == null || key.isBlank()) return null;
        List<Path> files = retired == null ? List.of()
                : Arrays.stream(retired.split(File.pathSeparator)).map(String::trim).filter(s -> !s.isEmpty()).map(Path::of).toList();
        return new ReceiptSigner(issuer, Path.of(key.trim()), files);
    }

    /** The signed receipt of a record; {@code principal} is null when nobody is logged in. */
    public String sign(String record, String principal, String digest, Instant time) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("iss", issuer);
        payload.put("record", record);
        if (principal != null) payload.put("principal", principal);
        payload.put("iat", time.getEpochSecond());
        payload.put(TemplateQuery.SHA_3_512, digest);
        String signed = header + "." + encode(om.writeValueAsBytes(payload));
        try {
            Signature signature = Signature.getInstance(ALGORITHM);
            signature.initSign(privateKey);
            signature.update(signed.getBytes(StandardCharsets.US_ASCII));
            return signed + "." + encode(signature.sign());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("cannot sign the receipt of " + record, e);
        }
    }

    /** The public keys, current and retired, as a JSON Web Key Set (RFC 7517). */
    public Map<String, Object> keySet() {
        return keySet;
    }

    /**
     * Checks a receipt against a set of public keys that the caller trusts, and gives what it says.
     *
     * @throws GeneralSecurityException if it is not a receipt, or was not signed by one of these keys
     */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> verify(String receipt, Map<String, Object> keySet) throws GeneralSecurityException {
        try {
            String[] parts = receipt.split("\\.", -1);
            if (parts.length != 3) throw new GeneralSecurityException("not a receipt: " + parts.length + " part(s) instead of 3");
            Map<String, Object> head = om.readValue(decoder.decode(parts[0]), Map.class);
            if (!ALGORITHM.equals(head.get("alg")) || !TYPE.equals(head.get("typ"))) {
                throw new GeneralSecurityException("not a receipt: alg " + head.get("alg") + ", typ " + head.get("typ"));
            }
            for (Map<String, Object> jwk : (List<Map<String, Object>>) keySet.get("keys")) {
                if (!jwk.get("kid").equals(head.get("kid"))) continue;
                Signature signature = Signature.getInstance(ALGORITHM);
                signature.initVerify(publicKey((String) jwk.get("x")));
                signature.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
                if (!signature.verify(decoder.decode(parts[2]))) throw new GeneralSecurityException("the signature is not valid");
                return om.readValue(decoder.decode(parts[1]), Map.class);
            }
            throw new GeneralSecurityException("signed with an unknown key: " + head.get("kid"));
        } catch (IllegalArgumentException | JacksonException e) {
            throw new GeneralSecurityException("not a receipt: " + e.getMessage(), e);
        }
    }

    private static String encode(byte[] bytes) {
        return encoder.encodeToString(bytes);
    }

    private static byte[] pem(Path file, String type) throws IOException, GeneralSecurityException {
        String text = Files.readString(file);
        String begin = "-----BEGIN " + type + "-----", end = "-----END " + type + "-----";
        int from = text.indexOf(begin), to = text.indexOf(end);
        if (from < 0 || to < from) throw new GeneralSecurityException("no " + begin + " in " + file);
        try {
            return Base64.getMimeDecoder().decode(text.substring(from + begin.length(), to));
        } catch (IllegalArgumentException e) {
            throw new GeneralSecurityException("not a PEM file: " + file); // without the cause, which may quote the key
        }
    }

    /** Java has no direct way to get the public key: a key pair is generated whose random bytes are the private key. */
    private static PublicKey publicKeyOf(EdECPrivateKey key) throws GeneralSecurityException {
        byte[] seed = key.getBytes().orElseThrow(() -> new GeneralSecurityException("the private key cannot be read"));
        KeyPairGenerator generator = KeyPairGenerator.getInstance(ALGORITHM);
        generator.initialize(NamedParameterSpec.ED25519, new SecureRandom() {
            @Override
            public void nextBytes(byte[] bytes) {
                System.arraycopy(seed, 0, bytes, 0, bytes.length);
            }
        });
        return generator.generateKeyPair().getPublic();
    }

    /** The key as a JSON Web Key (RFC 8037), identified by its thumbprint (RFC 7638). */
    private static Map<String, Object> jwk(PublicKey key) throws GeneralSecurityException {
        byte[] encoded = key.getEncoded(); // a fixed prefix, then the key itself
        String x = encode(Arrays.copyOfRange(encoded, encoded.length - KEY_LENGTH, encoded.length));
        String canonical = "{\"crv\":\"" + ALGORITHM + "\",\"kty\":\"OKP\",\"x\":\"" + x + "\"}";
        Map<String, Object> jwk = new LinkedHashMap<>();
        jwk.put("kty", "OKP");
        jwk.put("crv", ALGORITHM);
        jwk.put("x", x);
        jwk.put("kid", encode(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.US_ASCII))));
        jwk.put("alg", ALGORITHM);
        jwk.put("use", "sig");
        return jwk;
    }

    private static final byte[] X509_PREFIX = {0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00};

    private static PublicKey publicKey(String x) throws GeneralSecurityException {
        byte[] raw = decoder.decode(x);
        if (raw.length != KEY_LENGTH) throw new GeneralSecurityException("not an " + ALGORITHM + " key");
        byte[] encoded = Arrays.copyOf(X509_PREFIX, X509_PREFIX.length + KEY_LENGTH);
        System.arraycopy(raw, 0, encoded, X509_PREFIX.length, KEY_LENGTH);
        return KeyFactory.getInstance(ALGORITHM).generatePublic(new X509EncodedKeySpec(encoded));
    }
}
