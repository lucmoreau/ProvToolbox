package org.openprovenance.prov.service.core;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/** A signed receipt says what was stored, and cannot be changed, forged, or signed with another key. */
public class ReceiptSignerTest {
    static final String SERVICE = "http://localhost/plot/provapi", RECORD = SERVICE + "/template/t/5", DIGEST = "f69a4e91";
    static final Instant TIME = Instant.parse("2026-12-22T15:40:00Z");

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();
    private ReceiptSigner signer;

    @Before
    public void setUp() throws Exception {
        signer = new ReceiptSigner(SERVICE, privateKey("one", pair()), List.of());
    }

    static KeyPair pair() throws GeneralSecurityException {
        return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
    }

    Path pem(String name, String type, byte[] bytes) throws Exception {
        return Files.writeString(folder.getRoot().toPath().resolve(name),
                "-----BEGIN " + type + "-----\n" + Base64.getEncoder().encodeToString(bytes) + "\n-----END " + type + "-----\n");
    }

    Path privateKey(String name, KeyPair pair) throws Exception {
        return pem(name + ".pem", "PRIVATE KEY", pair.getPrivate().getEncoded());
    }

    static void refused(String why, String receipt, Map<String, Object> keys) {
        assertTrue(assertThrows(GeneralSecurityException.class, () -> ReceiptSigner.verify(receipt, keys)).getMessage().contains(why));
    }

    @Test
    public void aReceiptSaysWhatWasStored() throws Exception {
        Map<String, Object> says = ReceiptSigner.verify(signer.sign(RECORD, "luc", DIGEST, TIME), signer.keySet());
        assertEquals(Map.of("iss", SERVICE, "record", RECORD, "principal", "luc", "iat", 1797954000, "SHA3-512", DIGEST), says);
    }

    @Test
    public void withoutALoginItNamesNobody() throws Exception {
        assertFalse(ReceiptSigner.verify(signer.sign(RECORD, null, DIGEST, TIME), signer.keySet()).containsKey("principal"));
    }

    @Test
    public void aUsersNameCannotAddToTheReceipt() throws Exception {
        String name = "x\",\"record\":\"other";
        Map<String, Object> says = ReceiptSigner.verify(signer.sign(RECORD, name, DIGEST, TIME), signer.keySet());
        assertEquals(name, says.get("principal"));
        assertEquals(RECORD, says.get("record"));
    }

    @Test
    public void aChangedReceiptIsRefused() {
        String[] parts = signer.sign(RECORD, "luc", DIGEST, TIME).split("\\.");
        String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8).replace(DIGEST, "00000000");
        String changed = Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        refused("not valid", parts[0] + "." + changed + "." + parts[2], signer.keySet());
    }

    @Test
    public void aReceiptWithoutASignatureIsRefused() {
        String[] parts = signer.sign(RECORD, "luc", DIGEST, TIME).split("\\.");
        String none = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"alg\":\"none\",\"typ\":\"prov-receipt+jwt\"}".getBytes(StandardCharsets.UTF_8));
        refused("alg none", none + "." + parts[1] + ".", signer.keySet());
        refused("part(s)", parts[0] + "." + parts[1], signer.keySet());
        refused("not a receipt", "a.b.c", signer.keySet());
    }

    @Test
    public void anotherKeyIsRefused() throws Exception {
        ReceiptSigner forger = new ReceiptSigner(SERVICE, privateKey("two", pair()), List.of());
        refused("unknown key", forger.sign(RECORD, "luc", DIGEST, TIME), signer.keySet());
    }

    @Test
    public void aRetiredKeyStillChecksItsReceipts() throws Exception {
        KeyPair former = pair();
        String old = new ReceiptSigner(SERVICE, privateKey("former", former), List.of()).sign(RECORD, "luc", DIGEST, TIME);
        ReceiptSigner now = new ReceiptSigner(SERVICE, privateKey("now", pair()), List.of(pem("former.pub", "PUBLIC KEY", former.getPublic().getEncoded())));
        assertEquals(RECORD, ReceiptSigner.verify(old, now.keySet()).get("record"));
        assertEquals(2, ((List<?>) now.keySet().get("keys")).size());
    }

    @Test
    public void thePublishedKeysDoNotHoldThePrivateOne() {
        for (Object key : (List<?>) signer.keySet().get("keys")) assertFalse(((Map<?, ?>) key).containsKey("d"));
    }

    @Test
    public void aKeyThatCannotBeUsedIsRefused() throws Exception {
        assertThrows(IllegalStateException.class, () -> new ReceiptSigner(SERVICE, Path.of("absent.pem"), List.of()));
        KeyPairGenerator rsa = KeyPairGenerator.getInstance("RSA");
        rsa.initialize(2048);
        Path other = privateKey("rsa", rsa.generateKeyPair());
        assertThrows(IllegalStateException.class, () -> new ReceiptSigner(SERVICE, other, List.of()));
    }

    @Test
    public void withoutAKeyThereIsNoSigner() {
        assertNull(ReceiptSigner.make(SERVICE, null, null));
        assertNull(ReceiptSigner.make(SERVICE, " ", null));
    }
}
